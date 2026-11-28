package ru.arc.radio

import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import ru.arc.ARC
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.core.Tasks
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import java.util.logging.Level

private const val FRAME_NANOS = 20_000_000L
private const val MAX_DENIED_BATCHES = 5

/** Paper owns audience reconciliation. Two bounded audio lanes own file reads, encoding and delivery. */
internal class RadioPlayback(private val plugin: ARC, private val voice: RadioVoice) : Listener {
    private val scheduler = Tasks.scheduler
    private val trackDirectory = plugin.dataPath.resolve("radio-tracks")
    private val tracks = RadioTracks(trackDirectory)
    private val libraryImport = RadioLibraryImport(trackDirectory)
    private val importWorker = BoundedAsyncExecutor("arc-radio-import", capacity = 1)
    private val worker = BoundedAsyncExecutor("arc-radio", threads = 2, capacity = 2)
    private val closed = AtomicBoolean(false)
    private val mute = mutableSetOf<UUID>()
    @Volatile private var incoming = RadioInbox()
    private var network: RadioNetwork? = null
    private var active: Transmission? = null
    @Volatile private var remoteChannels = emptyMap<UUID, RadioVoiceChannel>()
    private val audienceTask = scheduler.runTimer(1, 1, Runnable(::refreshAudience))
    private var catalogGeneration = 0L
    private var importing = false

    var settings = RadioSettings(false, emptySet(), 128, 35)
        private set
    var trackIds: List<String> = emptyList()
        private set
    val enabled: Boolean get() = settings.enabled

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        worker.execute {
            val pacer = RadioPacer()
            while (!closed.get()) {
                val channels = remoteChannels
                val inbox = incoming
                if (channels.isNotEmpty()) inbox.poll(System.nanoTime()).forEach { frame ->
                    try {
                        channels[frame.id]?.send(frame.opus)
                    } catch (failure: Exception) {
                        // One bad native channel must not kill the shared receiver lane.
                        if (inbox.fail(frame.id)) plugin.logger.log(Level.WARNING, "ArcRadio receiver could not send an audio frame", failure)
                    }
                }
                pacer.waitForNext()
            }
        }
    }

    fun configure(next: RadioSettings) {
        stop()
        // A new topic resets lost send acknowledgements. An old callback can only mutate its retired inbox.
        network?.close()
        network = null
        closeRemoteChannels()
        val inbox = RadioInbox()
        incoming = inbox
        val origin = ARC.serverName
        val redis = ARC.redisManager
        if (next.enabled && origin != null && origin in next.servers && redis != null) {
            try {
                network = RadioNetwork(redis, origin, next.servers, { source, batch ->
                    if (!closed.get()) inbox.offer(source, batch, System.nanoTime(), System.currentTimeMillis())
                }) { failure ->
                    plugin.logger.log(Level.WARNING, "ArcRadio Redis dispatch failed", failure)
                }
            } catch (failure: Exception) {
                plugin.logger.log(Level.WARNING, "ArcRadio could not open the network subscription", failure)
            }
        }
        settings = next
        val generation = ++catalogGeneration
        if (!next.enabled) {
            trackIds = emptyList()
            return
        }
        // Startup and /arc reload run after config preparation; catalog listing stays off Paper.
        plugin.backgroundOwner().submit(tracks::ids).whenComplete { ids, failure ->
            onPaper {
                if (generation == catalogGeneration) {
                    if (failure == null) trackIds = ids
                    else plugin.logger.log(Level.WARNING, "ArcRadio could not list local tracks", failure)
                }
            }
        }
    }

    fun isBroadcasting(): Boolean = active != null

    fun download(url: String, onResult: (Result<String>) -> Unit) {
        if (!enabled) return onResult(Result.failure(RadioImportException("Радио недоступно.")))
        if (importing) return onResult(Result.failure(RadioImportException("На этом сервере уже загружается трек.")))
        importing = true
        val generation = catalogGeneration
        importWorker.submit { libraryImport.import(url) to tracks.ids() }.whenComplete { loaded, failure ->
            onPaper {
                importing = false
                when {
                    failure != null -> {
                        val reason = (failure as? java.util.concurrent.CompletionException)?.cause ?: failure
                        val safe = reason as? RadioImportException ?: RadioImportException("Не удалось сохранить или подготовить трек.")
                        plugin.logger.warning("ArcRadio import failed · ${reason.javaClass.simpleName}")
                        onResult(Result.failure(safe))
                    }
                    generation != catalogGeneration -> {
                        if (enabled) trackIds = loaded.second
                        onResult(Result.failure(RadioImportException("Трек загружен. Откройте радио заново.")))
                    }
                    else -> {
                        trackIds = loaded.second
                        onResult(Result.success(loaded.first))
                    }
                }
            }
        }
    }

    fun play(track: String, scope: RadioScope, onResult: (String) -> Unit) {
        if (!enabled || !voice.ready) return onResult("Радио недоступно. Simple Voice Chat ещё не готов.")
        if (track !in trackIds) return onResult("Трек не найден. Доступные треки — /arc radio list.")
        if (active != null) return onResult("На этом сервере уже идёт эфир. Остановите его через /arc radio stop.")
        val localServer = ARC.serverName
        if (scope is RadioScope.World && plugin.server.getWorld(scope.id) == null) return onResult("Мир не загружен.")
        if (scope is RadioScope.Radius && (scope.blocks !in 1..settings.maxRadius || plugin.server.getPlayer(scope.dj) == null)) {
            return onResult("Проверьте радиус и подключение ведущего.")
        }
        if (scope is RadioScope.Server && scope.id != localServer && scope.id !in settings.servers) {
            return onResult("Такого сервера нет в настройках радио.")
        }
        val remote = if (scope.networkRoute(localServer)) {
            val transport = network
            if (transport == null || ARC.redisManager?.isSubscriptionActive() != true) {
                return onResult("Сетевой эфир недоступен. Проверьте Redis и ID этого сервера.")
            }
            transport
        } else null
        val id = UUID.randomUUID()
        val local = if (scope !is RadioScope.Server || scope.id == localServer) {
            voice.channel(id) ?: return onResult("Simple Voice Chat не открыл канал радио.")
        } else null
        val stream = Transmission(id, track, scope, local)
        active = stream
        refreshAudience()
        val volume = settings.volume
        worker.submit { broadcast(stream, volume, remote) { onPaper { if (active === stream) onResult(it) } } }
            .whenComplete { _, failure ->
                onPaper {
                    if (active !== stream) return@onPaper
                    stop()
                    if (failure != null) {
                        plugin.logger.log(Level.WARNING, "ArcRadio stopped track ${stream.track}", failure)
                        onResult("Эфир остановлен. Проверьте формат WAV и журнал ArcRadio.")
                    }
                }
            }
    }

    fun stop(): Boolean {
        val stream = active ?: return false
        active = null
        stream.cancelled.set(true)
        stream.local?.close()
        return true
    }

    fun setMuted(player: UUID, muted: Boolean) {
        if (muted) mute.add(player) else mute.remove(player)
        refreshAudience()
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val id = event.player.uniqueId
        mute.remove(id)
        if ((active?.scope as? RadioScope.Radius)?.dj == id) stop()
    }

    fun status(): List<String> = buildList {
        active?.let { add("${it.track} · ${it.scope.description()}") }
        incoming.stations(System.nanoTime()).forEach { add("${it.track} · эфир с ${it.origin}") }
    }

    fun close(): CompletableFuture<Unit> {
        closed.set(true)
        audienceTask.cancel()
        HandlerList.unregisterAll(this)
        stop()
        closeRemoteChannels()
        network?.close()
        network = null
        voice.close()
        return CompletableFuture.allOf(worker.closeAsync(), importWorker.closeAsync()).thenApply { Unit }
    }

    private fun refreshAudience() {
        if (!enabled || closed.get()) return
        val stations = incoming.stations(System.nanoTime()).sortedBy(IncomingRadio::origin)
        val stream = active
        if (stations.isEmpty() && stream == null) {
            closeRemoteChannels()
            return
        }
        val players = plugin.server.onlinePlayers.map { player ->
            val location = player.location
            RadioListener(player.uniqueId, player.world.uid, location.x, location.y, location.z)
        }
        val localAudience = stream?.scope?.localAudience(ARC.serverName, players).orEmpty() - mute
        stream?.local?.updateTargets(localAudience)
        if (stream?.scope is RadioScope.Radius && players.none { it.id == stream.scope.dj }) stop()
        // A local broadcast takes precedence for its listeners. A player hears at most one station.
        val audience = players.mapTo(linkedSetOf(), RadioListener::id) - mute - localAudience
        val selected = stations.firstOrNull()
        val existing = remoteChannels
        if (selected == null || !voice.ready) {
            closeRemoteChannels()
            return
        }
        val channel = existing[selected.id] ?: voice.channel(UUID.randomUUID()) ?: return
        channel.updateTargets(audience)
        if (existing[selected.id] == null) {
            remoteChannels = mapOf(selected.id to channel)
            existing.values.forEach(RadioVoiceChannel::close)
        }
    }

    private fun closeRemoteChannels() {
        val retired = remoteChannels
        remoteChannels = emptyMap()
        retired.values.forEach(RadioVoiceChannel::close)
    }

    private fun onPaper(action: () -> Unit) {
        if (!closed.get()) scheduler.runSync(Runnable { if (!closed.get()) action() })
    }

    private fun broadcast(stream: Transmission, volume: Int, remote: RadioNetwork?, status: (String) -> Unit) {
        val route = (stream.scope as? RadioScope.Server)?.id
        var published = 0L
        var denied = 0
        val pending = ArrayList<ByteArray>(RadioBatchCodec.MAX_FRAMES)
        val cancelled = stream.cancelled
        val pacer = RadioPacer()

        fun publish(): Boolean {
            if (pending.isEmpty() || remote == null) return true
            val batch = RadioBatch(stream.id, route, stream.track, published, System.currentTimeMillis(), pending.toList())
            val accepted = remote.publish(batch)
            published += pending.size
            pending.clear()
            return accepted
        }

        try {
            tracks.open(stream.track).use { track ->
                checkNotNull(voice.encoder()) { "Simple Voice Chat encoder is unavailable" }.use { encoder ->
                    if (cancelled.get()) return
                    var samples = checkNotNull(track.nextFrame()) { "Radio track is empty" }
                    status("Эфир запущен · ${stream.track} · ${stream.scope.description()}")
                    plugin.logger.info("ArcRadio started ${stream.track} · ${stream.scope.description()}")
                    while (!closed.get() && !cancelled.get()) {
                        if (volume != 100) for (i in samples.indices) samples[i] = (samples[i] * volume / 100).toShort()
                        val opus = encoder.encode(samples)
                        if (opus.isEmpty() || cancelled.get()) break
                        stream.local?.send(opus)
                        if (remote != null) {
                            pending.add(opus)
                            if (pending.size == RadioBatchCodec.MAX_FRAMES) {
                                denied = if (publish()) 0 else denied + 1
                                if (denied >= MAX_DENIED_BATCHES) {
                                    status("Redis не подтвердил эфир. После восстановления выполните /arc reload.")
                                    return
                                }
                            }
                        }
                        pacer.waitForNext()
                        if (closed.get() || cancelled.get()) break
                        samples = track.nextFrame() ?: break
                    }
                    if (!closed.get() && !cancelled.get()) publish()
                }
            }
        } finally {
            if (remote != null && published > 0 && cancelled.get() && !closed.get()) {
                remote.publish(RadioBatch(stream.id, route, stream.track, published, System.currentTimeMillis(), emptyList()))
            }
        }
    }

    private class Transmission(val id: UUID, val track: String, val scope: RadioScope, val local: RadioVoiceChannel?) {
        val cancelled = AtomicBoolean(false)
    }
}

private class RadioPacer {
    private var deadline = System.nanoTime()

    fun waitForNext() {
        val now = System.nanoTime()
        deadline = if (now - deadline >= FRAME_NANOS) now + FRAME_NANOS else deadline + FRAME_NANOS
        var remaining = deadline - now
        while (remaining > 0 && !Thread.currentThread().isInterrupted) {
            LockSupport.parkNanos(remaining)
            remaining = deadline - System.nanoTime()
        }
    }
}

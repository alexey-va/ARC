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
private const val LIVE_TRACK = "live-radio"

/** Paper owns audience reconciliation. Two bounded audio lanes own file reads, encoding and delivery. */
internal class RadioPlayback(private val plugin: ARC, private val voice: RadioVoice) : Listener {
    private val scheduler = Tasks.scheduler
    private val trackDirectory = plugin.dataPath.resolve("radio-tracks")
    private val tracks = RadioTracks(trackDirectory)
    private val libraryImport = RadioLibraryImport(trackDirectory)
    private val favorites = RadioStations(trackDirectory)
    private val importWorker = BoundedAsyncExecutor("arc-radio-import", capacity = 4)
    private val worker = BoundedAsyncExecutor("arc-radio", threads = 2, capacity = 2)
    private val closed = AtomicBoolean(false)
    private val mute = mutableSetOf<UUID>()
    @Volatile private var incoming = RadioInbox()
    private var network: RadioNetwork? = null
    private var active: Transmission? = null
    @Volatile private var remoteChannels = emptyMap<UUID, RadioVoiceChannel>()
    private val audienceTask = scheduler.runTimer(1, 1, Runnable(::refreshAudience))
    private val catalogTask = scheduler.runTimer(60, 60, Runnable(::refreshCatalog))
    private var catalogPending = false
    private var catalogError = false
    private var catalogGeneration = 0L
    private var importing = false

    var settings = RadioSettings(false, emptySet(), 128, 35)
        private set
    var trackIds: List<String> = emptyList()
        private set
    var stations: List<RadioStation> = emptyList()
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
        catalogGeneration++
        if (!enabled) {
            trackIds = emptyList()
            stations = emptyList()
        } else refreshCatalog()
    }

    // The catalog is shared by multiple JVMs. Serialize snapshots and edits, including local imports.
    private fun refreshCatalog() {
        if (!enabled || catalogPending || closed.get()) return
        val generation = catalogGeneration
        catalogPending = true
        importWorker.submit { tracks.ids() to runCatching { favorites.list() } }.whenComplete { snapshot, failure ->
            onPaper {
                catalogPending = false
                if (generation != catalogGeneration) return@onPaper refreshCatalog()
                if (failure == null) {
                    trackIds = snapshot.first
                    snapshot.second.onSuccess { stations = it }
                }
                val error = failure ?: snapshot.second.exceptionOrNull()
                if (error != null && !catalogError) {
                    plugin.logger.warning("ArcRadio catalog refresh failed · ${error.javaClass.simpleName}")
                }
                catalogError = error != null
            }
        }
    }

    fun editStations(onResult: (Result<Unit>) -> Unit, edit: RadioStations.() -> Unit) {
        if (!enabled) return onResult(Result.failure(RadioImportException("Радио недоступно.")))
        val generation = catalogGeneration
        importWorker.submit {
            favorites.edit()
            favorites.list()
        }.whenComplete { updated, failure ->
            onPaper {
                if (failure == null) {
                    if (generation == catalogGeneration) stations = updated
                    onResult(Result.success(Unit))
                } else {
                    val error = failure as? RadioImportException ?: RadioImportException("Не удалось обновить избранное.")
                    onResult(Result.failure(error))
                }
            }
        }
    }

    fun broadcastId(): UUID? = active?.id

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
        if (track !in trackIds) return onResult("Трек не найден. Доступные треки — /arc radio list.")
        start(track, track, scope, null, onResult)
    }

    fun stream(url: String, name: String?, scope: RadioScope, onResult: (String) -> Unit) {
        if (name != null && stations.none { it.name == name && it.url == url }) {
            return onResult("Станция изменилась. Выберите её заново.")
        }
        try {
            RadioDownload.validateUrl(url)
        } catch (error: RadioImportException) {
            return onResult(error.message ?: "Проверьте ссылку на поток.")
        }
        // Keep private URLs and arbitrary display names out of the existing ASCII Redis protocol.
        start(LIVE_TRACK, name ?: "Прямой эфир", scope, RadioLiveSource { RadioStream(url) }, onResult)
    }

    private fun start(
        track: String, label: String, scope: RadioScope, live: RadioLiveSource?, onResult: (String) -> Unit,
    ) {
        if (!enabled || !voice.ready) return onResult("Радио недоступно. Simple Voice Chat ещё не готов.")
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
        val stream = Transmission(id, track, label, scope, local, live)
        active = stream
        refreshAudience()
        val volume = settings.volume
        worker.submit {
            broadcast(stream, volume, remote) {
                onPaper {
                    if (active === stream) {
                        onResult("Эфир запущен · ${stream.label} · ${scope.description()}")
                    }
                }
            }
        }.whenComplete { _, failure ->
            onPaper {
                if (active !== stream) return@onPaper
                stop()
                if (failure != null) {
                    val message = (failure as? RadioImportException)?.message
                        ?: if (live != null) "Не удалось воспроизвести поток MP3."
                        else "Проверьте WAV и журнал ArcRadio."
                    plugin.logger.warning("ArcRadio stopped ${stream.track} · ${failure.javaClass.simpleName}")
                    onResult(message)
                }
            }
        }
    }

    fun stop(): Boolean {
        val stream = active ?: return false
        active = null
        stream.cancelled.set(true)
        stream.live?.close()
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
        active?.let {
            val prefix = when (it.live?.state) {
                RadioLiveSource.State.CONNECTING -> "Подключение · "
                RadioLiveSource.State.RECONNECTING -> "Переподключение · "
                else -> if (it.live != null && it.label == "Прямой эфир") "" else "В эфире · "
            }
            add("${prefix}${it.label} · ${it.scope.description()}")
        }
        incoming.stations(System.nanoTime()).forEach {
            val label = if (it.track == LIVE_TRACK) "Прямой эфир" else it.track
            add("$label · эфир с ${it.origin}")
        }
    }

    fun close(): CompletableFuture<Unit> {
        closed.set(true)
        audienceTask.cancel()
        catalogTask.cancel()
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

    private fun broadcast(stream: Transmission, volume: Int, remote: RadioNetwork?, started: () -> Unit) {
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
            checkNotNull(voice.encoder()) { "Simple Voice Chat encoder is unavailable" }.use { encoder ->
                var first = true
                fun send(samples: ShortArray) {
                    if (cancelled.get()) return
                    if (volume != 100) for (i in samples.indices) samples[i] = (samples[i] * volume / 100).toShort()
                    val opus = encoder.encode(samples)
                    check(opus.isNotEmpty()) { "Empty radio packet" }
                    if (cancelled.get()) return
                    stream.local?.send(opus)
                    if (remote != null) {
                        pending.add(opus)
                        if (pending.size == RadioBatchCodec.MAX_FRAMES) {
                            denied = if (publish()) 0 else denied + 1
                            if (denied >= MAX_DENIED_BATCHES) throw RadioImportException("Сбой Redis. После восстановления — /arc reload.")
                        }
                    }
                    if (first) {
                        first = false
                        started()
                        plugin.logger.info("ArcRadio started ${stream.track} · ${stream.scope.description()}")
                    }
                    pacer.waitForNext()
                }

                if (stream.live != null) stream.live.read(::send)
                else tracks.open(stream.track).use { track ->
                    while (!cancelled.get()) send(track.nextFrame() ?: break)
                    check(!first || cancelled.get()) { "Radio track is empty" }
                }
                if (!cancelled.get()) publish()
            }
        } finally {
            if (remote != null && published > 0 && cancelled.get() && !closed.get()) {
                remote.publish(RadioBatch(stream.id, route, stream.track, published, System.currentTimeMillis(), emptyList()))
            }
        }
    }

    private class Transmission(
        val id: UUID, val track: String, val label: String, val scope: RadioScope,
        val local: RadioVoiceChannel?, val live: RadioLiveSource?,
    ) {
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

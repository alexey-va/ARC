package ru.arc.radio

import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.core.Tasks
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import java.util.logging.Level

private const val FRAME_NANOS = 20_000_000L
private const val MAX_DENIED_BATCHES = 5
private const val LIVE_TRACK = "live-radio"

private const val FARM_TRACK = "valley_comes_alive"
private const val FARM_PREFIX = "farm_"
private const val FARM_METADATA = "arcfarms-radio-track"

/** Paper owns audiences. The receiver, presenter and local farm loop each have one bounded audio lane. */
internal class RadioPlayback(private val plugin: Plugin, private val voice: RadioVoice) : Listener {
    private val scheduler = Tasks.scheduler
    private val trackDirectory = plugin.dataPath.resolve("radio-tracks")
    private val tracks = RadioTracks(trackDirectory)
    private val libraryImport = RadioLibraryImport(trackDirectory)
    private val favorites = RadioStations(trackDirectory)
    private val importWorker = BoundedAsyncExecutor("arc-radio-import", capacity = 4)
    private val worker = BoundedAsyncExecutor("arc-radio", threads = 3, capacity = 2)
    private val bar = RadioBarPlayback(plugin, voice)
    private val closed = AtomicBoolean(false)
    private val mute = mutableSetOf<UUID>()
    @Volatile private var incoming = RadioInbox()
    private var network: RadioNetwork? = null
    private var active: Transmission? = null
    private var farm: Transmission? = null
    @Volatile private var farmPlaylist = emptyList<String>()
    private var farmTargets = emptySet<UUID>()
    private var farmScanTicks = 0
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
        private set(value) {
            field = value
            // ArcFarms keeps the original metadata marker. Publish a sorted snapshot for the audio worker.
            farmPlaylist = buildList {
                if (FARM_TRACK in value) add(FARM_TRACK)
                value.filterTo(this) { it.startsWith(FARM_PREFIX) && it != FARM_PREFIX }
            }
        }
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
        stopFarm()
        bar.reset()
        farmScanTicks = 0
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
        stream.close()
        return true
    }

    fun setMuted(player: UUID, muted: Boolean) {
        if (muted) mute.add(player) else mute.remove(player)
        refreshAudience()
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val id = event.player.uniqueId
        bar.onQuit(id)
        mute.remove(id)
        if (id in farmTargets) setFarmTargets(farmTargets - id)
        if ((active?.scope as? RadioScope.Radius)?.dj == id) stop()
    }

    fun status(): List<String> = buildList {
        active?.let {
            val prefix = when (it.live?.state) {
                RadioLiveSource.State.CONNECTING -> "Подключение · "
                RadioLiveSource.State.RECONNECTING -> "Переподключение · "
                else -> if (it.live != null && it.label == "Прямой эфир") "" else "В эфире · "
            }
            add("${prefix}${it.label} · ${checkNotNull(it.scope).description()}")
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
        stopFarm()
        val barDrain = bar.close()
        closeRemoteChannels()
        network?.close()
        network = null
        voice.close()
        return CompletableFuture.allOf(worker.closeAsync(), importWorker.closeAsync(), barDrain).thenApply { Unit }
    }

    private fun refreshAudience() {
        if (!enabled || closed.get()) return
        val barAudience = bar.readyAudience(mute, settings.volume)
        refreshSharedAudiences(barAudience)
        bar.activate(barAudience)
    }

    private fun refreshSharedAudiences(barAudience: Set<UUID>) {
        val stations = incoming.stations(System.nanoTime()).sortedBy(IncomingRadio::origin)
        val stream = active
        if (stations.isEmpty() && stream == null) {
            closeRemoteChannels()
            return refreshFarm(barAudience)
        }
        val players = plugin.server.onlinePlayers.map { player ->
            val location = player.location
            RadioListener(player.uniqueId, player.world.uid, location.x, location.y, location.z)
        }
        val localListeners = stream?.scope?.localAudience(ARC.serverName, players).orEmpty() - mute
        val listenersWithPriority = if (barAudience.isEmpty()) localListeners else localListeners + barAudience
        // A personal bar track takes only its guest. Presenter feeds retain priority over the farm.
        val selected = stations.firstOrNull()
        if (selected == null) refreshFarm(listenersWithPriority) else stopFarm()
        stream?.local?.updateTargets(if (barAudience.isEmpty()) localListeners else localListeners - barAudience)
        if (stream?.scope is RadioScope.Radius && players.none { it.id == stream.scope.dj }) stop()
        if (selected == null || !voice.ready) return closeRemoteChannels()
        val audience = players.mapTo(linkedSetOf(), RadioListener::id) - mute - listenersWithPriority
        val existing = remoteChannels
        val channel = existing[selected.id] ?: voice.channel(UUID.randomUUID()) ?: return
        channel.updateTargets(audience)
        if (existing[selected.id] == null) {
            remoteChannels = mapOf(selected.id to channel)
            existing.values.forEach(RadioVoiceChannel::close)
        }
    }

    private fun refreshFarm(excluded: Set<UUID>) {
        // Discover newcomers twice a second. Recheck current listeners each tick for raids and exits.
        val discover = --farmScanTicks <= 0
        if (!discover && farm == null) return
        if (discover) farmScanTicks = 10
        if (!voice.ready || farmPlaylist.isEmpty() ||
            !plugin.server.pluginManager.isPluginEnabled("ArcFarms")
        ) return stopFarm()
        val candidates = if (discover) plugin.server.onlinePlayers else farmTargets.mapNotNull(plugin.server::getPlayer)
        val audience = buildSet {
            for (player in candidates) {
                val id = player.uniqueId
                if (id in mute || id in excluded || !player.hasMetadata(FARM_METADATA)) continue
                val marked = player.getMetadata(FARM_METADATA).any {
                    val owner = it.owningPlugin
                    owner?.name == "ArcFarms" && owner.isEnabled && it.asString() == FARM_TRACK
                }
                if (marked && voice.canListen(id)) add(id)
            }
        }
        setFarmTargets(audience)
    }

    private fun setFarmTargets(audience: Set<UUID>) {
        if (audience.isEmpty()) return stopFarm()
        val current = farm?.local
        if (current != null && current.active) {
            farmTargets = audience
            current.updateTargets(audience)
            return
        }
        stopFarm()
        val firstTrack = farmPlaylist.firstOrNull() ?: return
        val id = UUID.randomUUID()
        val channel = voice.channel(id) ?: return
        val stream = Transmission(id, firstTrack, local = channel)
        channel.updateTargets(audience)
        farmTargets = audience
        farm = stream
        val volume = settings.volume
        worker.submit { broadcast(stream, volume, remote = null) }.whenComplete { _, failure ->
            onPaper {
                if (farm !== stream) return@onPaper
                stopFarm()
                if (failure != null) {
                    farmScanTicks = 20 * 60
                    plugin.logger.warning("ArcRadio stopped farm playback · ${failure.javaClass.simpleName}")
                }
            }
        }
    }

    private fun stopFarm() {
        farm?.close()
        farm = null
        farmTargets = emptySet()
    }

    private fun closeRemoteChannels() {
        val retired = remoteChannels
        remoteChannels = emptyMap()
        retired.values.forEach(RadioVoiceChannel::close)
    }

    private fun onPaper(action: () -> Unit) {
        if (!closed.get()) scheduler.runSync(Runnable { if (!closed.get()) action() })
    }

    private fun broadcast(stream: Transmission, volume: Int, remote: RadioNetwork?, started: () -> Unit = {}) {
        if (stream.cancelled.get()) return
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
                    val opus = encoder.encodeFrame(samples, volume)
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
                        stream.scope?.let { plugin.logger.info("ArcRadio started ${stream.track} · ${it.description()}") }
                    }
                    pacer.waitForNext()
                }

                fun play(id: String) {
                    tracks.open(id).use { track ->
                        var played = false
                        while (!cancelled.get()) {
                            send(track.nextFrame() ?: break)
                            played = true
                        }
                        if (!played && !cancelled.get()) throw IOException("Radio track is empty")
                    }
                }

                when {
                    stream.live != null -> stream.live.read(::send)
                    stream.scope != null -> play(stream.track)
                    else -> rotateFarm(stream, ::play)
                }
                if (!cancelled.get()) publish()
            }
        } finally {
            if (remote != null && published > 0 && cancelled.get() && !closed.get()) {
                remote.publish(RadioBatch(stream.id, route, stream.track, published, System.currentTimeMillis(), emptyList()))
            }
        }
    }

    private fun rotateFarm(stream: Transmission, play: (String) -> Unit) {
        var id = stream.track
        var failures = 0
        val warned = mutableSetOf<String>()
        while (!stream.cancelled.get()) {
            try {
                play(id)
                failures = 0
            } catch (failure: IOException) {
                // A broken WAV must not silence the other tracks. Back off if a full turn failed.
                if (++failures >= farmPlaylist.size) throw failure
                if (warned.add(id)) plugin.logger.warning("ArcRadio skipped $id · ${failure.javaClass.simpleName}")
            }
            val playlist = farmPlaylist
            if (playlist.isEmpty()) return
            id = playlist[(playlist.indexOf(id) + 1) % playlist.size]
        }
    }

    private class Transmission(
        val id: UUID, val track: String, val label: String = track,
        /** No presenter scope for the local background loop. */
        val scope: RadioScope? = null, val local: RadioVoiceChannel?, val live: RadioLiveSource? = null,
    ) {
        val cancelled = AtomicBoolean(false)

        fun close() {
            cancelled.set(true)
            live?.close()
            local?.close()
        }
    }
}

internal class RadioPacer {
    private var deadline = System.nanoTime()

    fun reset() {
        deadline = System.nanoTime()
    }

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

package ru.arc.radio

import org.bukkit.entity.Player
import org.bukkit.metadata.FixedMetadataValue
import org.bukkit.plugin.Plugin
import ru.arc.core.BoundedAsyncExecutor
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

private const val BAR_PLUGIN = "ArcCasino"
private const val BAR_METADATA = "arc_casino_bar_music"
private const val BAR_SESSION = "femme-soule"
private const val BAR_PAUSED = "femme-soule-paused"
private const val BAR_FILE = "bar.mp3"
private const val BAR_SCAN_TICKS = 10
private const val BAR_RETRY_TICKS = 20 * 30
private const val FRAME_SAMPLES = 960

/** Paper owns one guest. File I/O and Opus run on a separate lane from the public and farm feeds. */
internal class RadioBarPlayback(private val plugin: Plugin, private val voice: RadioVoice) {
    private val worker = BoundedAsyncExecutor("arc-radio-bar", capacity = 1)
    private var current: Guest? = null
    private var playing = CompletableFuture.completedFuture(Unit)
    private var scanTicks = 0
    private var reportedFailure = false

    fun readyAudience(muted: Set<UUID>, volume: Int): Set<UUID> {
        val guest = current
        if (guest != null) {
            val player = plugin.server.getPlayer(guest.player)
            val marker = player?.let { barMarker(it, guest.casino) }
            val retain = voice.ready && guest.channel.active &&
                (marker == BAR_PAUSED || marker == BAR_SESSION && canListen(guest.player, muted))
            if (!retain) {
                stop()
            } else if (playing.isDone) {
                stop()
                val reason = if (playing.isCompletedExceptionally) playing.exceptionNow().javaClass.simpleName else "End of playback"
                retryLater(reason)
                return emptySet()
            } else if (marker == BAR_PAUSED) {
                guest.pause()
                return emptySet()
            } else {
                return if (guest.primed.get()) guest.audience else emptySet()
            }
        }
        // A superseded guest detaches immediately. Wait for its decoder to drain before starting the next one.
        if (!voice.ready || !playing.isDone || --scanTicks > 0) return emptySet()
        scanTicks = BAR_SCAN_TICKS
        val casino = plugin.server.pluginManager.getPlugin(BAR_PLUGIN)?.takeIf { it.isEnabled } ?: return emptySet()
        val player = plugin.server.onlinePlayers.firstOrNull {
            barMarker(it, casino) == BAR_SESSION && canListen(it.uniqueId, muted)
        } ?: return emptySet()
        val channel = voice.channel(UUID.randomUUID())
        if (channel == null) {
            retryLater("Voice channel unavailable")
            return emptySet()
        }
        val next = Guest(player.uniqueId, casino, channel)
        val path = casino.dataPath.resolve(BAR_FILE)
        current = next
        playing = worker.submit { play(next, path, volume) }
        return emptySet()
    }

    /** Admit the primed guest only after the other feeds have removed it from their audiences. */
    fun activate(audience: Set<UUID>) {
        if (audience.isEmpty()) return
        current?.resume()
        reportedFailure = false
    }

    fun onQuit(player: UUID) {
        if (current?.player == player) stop()
    }

    fun reset() {
        stop()
        reportedFailure = false
    }

    fun close(): CompletableFuture<Unit> {
        stop()
        return worker.closeAsync()
    }

    private fun stop() {
        val guest = current
        current = null
        scanTicks = 0
        guest?.close()
    }

    private fun retryLater(reason: String) {
        scanTicks = BAR_RETRY_TICKS
        if (!reportedFailure) plugin.logger.fine("ArcRadio could not play the private ArcCasino bar track · $reason")
        reportedFailure = true
    }

    private fun canListen(player: UUID, muted: Set<UUID>) = player !in muted && voice.canListen(player)

    private fun barMarker(player: Player, casino: Plugin): String? {
        if (!player.isOnline || !casino.isEnabled || !player.hasMetadata(BAR_METADATA)) return null
        return player.getMetadata(BAR_METADATA).firstOrNull {
            it is FixedMetadataValue && it.owningPlugin === casino
        }?.asString()
    }

    private fun play(guest: Guest, path: Path, volume: Int) {
        if (guest.cancelled.get()) return
        val bytes = ByteArray(FRAME_SAMPLES * Short.SIZE_BYTES)
        val samples = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN).asShortBuffer()
        val pacer = RadioPacer()
        var playbackEpoch = 0L
        checkNotNull(voice.encoder()) { "Simple Voice Chat encoder is unavailable" }.use { encoder ->
            while (!guest.cancelled.get()) {
                var played = false
                RadioAudioImport.openLocalMp3(path, guest.cancelled::get).use { audio ->
                    while (!guest.cancelled.get()) {
                        val read = audio.readNBytes(bytes, 0, bytes.size)
                        if (read == 0 || guest.cancelled.get()) break
                        if (read < bytes.size) bytes.fill(0, read)
                        val frame = ShortArray(FRAME_SAMPLES).also { samples.get(0, it) }
                        val opus = encoder.encodeFrame(frame, volume)
                        guest.primed.set(true)
                        val epoch = guest.reserveFrame() ?: return
                        try {
                            if (guest.cancelled.get()) return
                            if (epoch != playbackEpoch) {
                                pacer.reset()
                                playbackEpoch = epoch
                            }
                            guest.channel.send(opus)
                        } finally {
                            guest.releaseFrame()
                        }
                        played = true
                        pacer.waitForNext()
                    }
                }
                if (!played && !guest.cancelled.get()) throw IOException("Radio bar track has no PCM frames")
            }
        }
    }

    private class Guest(val player: UUID, val casino: Plugin, val channel: RadioVoiceChannel) {
        val audience = setOf(player)
        val primed = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        private val gate = Object()
        private var targetsInstalled = false // Paper only
        private var running = false
        private var epoch = 0L
        private var frameInFlight = false

        fun pause() {
            val safeToDetach = synchronized(gate) {
                running = false
                !frameInFlight
            }
            // Let an admitted packet finish before detaching. Future packets wait with their decoder position intact.
            if (safeToDetach && targetsInstalled) {
                channel.updateTargets(emptySet())
                targetsInstalled = false
            }
        }

        fun resume() {
            if (!targetsInstalled) {
                channel.updateTargets(audience)
                targetsInstalled = true
            }
            synchronized(gate) {
                if (!running) {
                    running = true
                    epoch++
                    gate.notifyAll()
                }
            }
        }

        // The monitor covers admission only. Audio I/O and channel sends never hold it.
        fun reserveFrame(): Long? = synchronized(gate) {
            while (!running && !cancelled.get()) gate.wait()
            if (cancelled.get()) return@synchronized null
            frameInFlight = true
            epoch
        }

        fun releaseFrame() = synchronized(gate) { frameInFlight = false }

        fun close() {
            cancelled.set(true)
            synchronized(gate) { gate.notifyAll() }
            channel.close()
        }
    }
}

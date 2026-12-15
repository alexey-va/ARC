package ru.arc.radio

import de.maxhenkel.voicechat.api.BukkitVoicechatService
import de.maxhenkel.voicechat.api.VoicechatConnection
import de.maxhenkel.voicechat.api.VoicechatPlugin
import de.maxhenkel.voicechat.api.VoicechatServerApi
import de.maxhenkel.voicechat.api.audiochannel.StaticAudioChannel
import de.maxhenkel.voicechat.api.events.EventRegistration
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent
import de.maxhenkel.voicechat.api.opus.OpusEncoder
import de.maxhenkel.voicechat.api.opus.OpusEncoderMode
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

private const val CATEGORY = "arc_radio"
private const val PCM_FRAME_SAMPLES = 960

internal fun registerRadioVoiceAdapter(plugin: JavaPlugin): RadioVoice? {
    val service = plugin.server.servicesManager.load(BukkitVoicechatService::class.java) ?: return null
    return RadioVoiceAdapter().also(service::registerPlugin)
}

private class RadioVoiceAdapter : RadioVoice, VoicechatPlugin {
    @Volatile
    private var api: VoicechatServerApi? = null
    private var closed = false

    override val ready: Boolean get() = api != null

    override fun canListen(id: UUID): Boolean =
        api?.getConnectionOf(id)?.let { it.isConnected && !it.isDisabled } == true

    override fun getPluginId(): String = CATEGORY

    override fun registerEvents(registration: EventRegistration) {
        registration.registerEvent(VoicechatServerStartedEvent::class.java) { start(it.voicechat) }
        registration.registerEvent(VoicechatServerStoppedEvent::class.java) { stop() }
    }

    @Synchronized
    private fun start(voicechat: VoicechatServerApi) {
        if (closed || api != null) return
        val category = voicechat.volumeCategoryBuilder().setId(CATEGORY).setName("Радио").build()
        voicechat.registerVolumeCategory(category)
        api = voicechat
    }

    @Synchronized
    private fun stop() {
        api = null
    }

    override fun encoder(): RadioEncoder? = api?.createEncoder(OpusEncoderMode.AUDIO)?.let(::VoiceEncoder)

    @Synchronized
    override fun channel(id: UUID): RadioVoiceChannel? {
        val voicechat = api ?: return null
        val channel = voicechat.createStaticAudioChannel(id) ?: return null
        channel.category = CATEGORY
        channel.setBypassGroupIsolation(true)
        return VoiceChannel(voicechat, channel, Tasks.scheduler) { api === voicechat }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val voicechat = api
        api = null
        // The public service keeps startup registrations until Simple Voice Chat stops.
        voicechat?.unregisterVolumeCategory(CATEGORY)
    }
}

private class VoiceEncoder(private val encoder: OpusEncoder) : RadioEncoder {
    override fun encode(samples: ShortArray): ByteArray {
        require(samples.size == PCM_FRAME_SAMPLES) { "Simple Voice Chat expects $PCM_FRAME_SAMPLES samples per frame" }
        return encoder.encode(samples)
    }

    override fun close() = encoder.close()
}

private class VoiceChannel(
    private val api: VoicechatServerApi,
    private val channel: StaticAudioChannel,
    private val scheduler: TaskScheduler,
    private val isActive: () -> Boolean,
) : RadioVoiceChannel {
    private val desiredTargets = AtomicReference<Map<UUID, VoicechatConnection>?>(emptyMap())
    private var appliedTargets = emptyMap<UUID, VoicechatConnection>()

    override val active: Boolean get() = isActive() && desiredTargets.get() != null

    override fun updateTargets(players: Set<UUID>) {
        val previous = desiredTargets.get() ?: return
        if (!isActive() || players == previous.keys) return
        val next = buildMap {
            for (id in players) {
                val connection = previous[id] ?: api.getConnectionOf(id) ?: continue
                put(id, connection)
            }
        }
        if (previous.keys != next.keys) desiredTargets.compareAndSet(previous, next)
    }

    @Synchronized
    override fun send(opus: ByteArray) {
        val next = desiredTargets.get() ?: return
        if (!isActive() || channel.isClosed || opus.isEmpty()) return
        // SVC holds its target monitor during UDP delivery. Only workers touch the native target set.
        if (next !== appliedTargets) {
            appliedTargets.forEach { (id, connection) -> if (id !in next) channel.removeTarget(connection) }
            next.forEach { (id, connection) -> if (id !in appliedTargets) channel.addTarget(connection) }
            appliedTargets = next
        }
        // The native audio player uses this same send on its audio thread. SVC checks mute and listen permission.
        if (next.isNotEmpty() && desiredTargets.get() === next) channel.send(opus)
    }

    override fun close() {
        if (desiredTargets.getAndSet(null) == null) return
        try {
            scheduler.runAsync(::flush)
        } catch (_: IllegalPluginAccessException) {
            // During plugin shutdown Paper may reject the flush. Voice chat closes the client connections.
        }
    }

    @Synchronized
    private fun flush() {
        try {
            if (appliedTargets.isNotEmpty() && isActive() && !channel.isClosed) channel.flush()
        } finally {
            channel.clearTargets()
            appliedTargets = emptyMap()
        }
    }
}

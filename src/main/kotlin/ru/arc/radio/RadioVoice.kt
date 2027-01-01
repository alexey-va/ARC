package ru.arc.radio

import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID
import java.util.logging.Level

/** Attach and close on the Paper thread. Callers own the returned encoders and channels. */
internal interface RadioVoice : AutoCloseable {
    val ready: Boolean
    fun canListen(id: UUID): Boolean
    fun encoder(): RadioEncoder?
    /** Create on Paper with a fresh channel ID for each playback. */
    fun channel(id: UUID): RadioVoiceChannel?
}

/** Owned by one audio worker. Every frame contains 960 mono PCM samples at 48 kHz. */
internal interface RadioEncoder : AutoCloseable {
    fun encode(samples: ShortArray): ByteArray
}

internal fun RadioEncoder.encodeFrame(samples: ShortArray, volume: Int): ByteArray {
    if (volume != 100) for (index in samples.indices) samples[index] = (samples[index] * volume / 100).toShort()
    return encode(samples).also { check(it.isNotEmpty()) { "Empty radio packet" } }
}

/** Update targets on Paper. Closing stops new frames and retires the client stream asynchronously. */
internal interface RadioVoiceChannel : AutoCloseable {
    val active: Boolean
    fun updateTargets(players: Set<UUID>)
    fun send(opus: ByteArray)
}

/** Simple Voice Chat gathers addons at startup. Attach during ARC enable and keep the adapter across feature reloads. */
internal fun attachRadioVoice(plugin: JavaPlugin): RadioVoice? {
    if (!plugin.server.pluginManager.isPluginEnabled("voicechat")) return null

    return try {
        Class.forName("de.maxhenkel.voicechat.api.BukkitVoicechatService", false, plugin.javaClass.classLoader)
        registerRadioVoiceAdapter(plugin)
    } catch (error: ClassNotFoundException) {
        plugin.logger.log(Level.WARNING, "ArcRadio could not find the Simple Voice Chat API", error)
        null
    } catch (error: LinkageError) {
        plugin.logger.log(Level.WARNING, "ArcRadio could not link the Simple Voice Chat API", error)
        null
    } catch (error: RuntimeException) {
        plugin.logger.log(Level.WARNING, "ArcRadio could not register with Simple Voice Chat", error)
        null
    }
}

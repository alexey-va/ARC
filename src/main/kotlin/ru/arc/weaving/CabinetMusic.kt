package ru.arc.weaving

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.protocol.item.jukebox.JukeboxSongs
import com.github.retrooper.packetevents.protocol.player.User
import com.github.retrooper.packetevents.util.Vector3i
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEffect
import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import java.util.UUID
import kotlin.math.ceil

/** Native jukebox level events are keyed by block position, even for two copies of the same song. */
internal class CabinetMusic(private val plugin: Plugin, private val tasks: LifecycleTaskScope) : AutoCloseable {
    private class Playback {
        val listeners = mutableListOf<UUID>()
        var expiry: ScheduledTask? = null
    }

    private val playing = mutableMapOf<Block, Playback>()

    fun toggle(player: Player, barrel: Barrel) {
        val base = barrel.block
        if (stop(base)) return player.hint("Патефон остановлен")
        val song = barrel.inventory.contents.firstNotNullOfOrNull {
            it?.getData(DataComponentTypes.JUKEBOX_PLAYABLE)?.jukeboxSong()
        } ?: return player.hint("Положи пластинку в ящик патефона")
        val track = song.key.toString()
        val at = base.location.toCenterLocation()
        val pos = Vector3i(base.x, base.y, base.z)
        val current = Playback()
        // Vanilla leaves one second after the track. Retire only this play, never a later restart.
        current.expiry = tasks.runLater(ceil(song.lengthInSeconds * 20.0).toLong() + 20) {
            if (playing[base] === current) stop(base)
        } ?: return player.hint("Патефон пока недоступен")
        playing[base] = current
        fun play(listener: Player): Boolean {
            val user = PacketEvents.getAPI().playerManager.getUser(listener) ?: return false
            val id = user.songId(track) ?: return false
            user.sendPacket(WrapperPlayServerEffect(PLAY_JUKEBOX_SONG, pos, id, false))
            current.listeners += listener.uniqueId
            return true
        }
        if (!play(player)) {
            stop(base)
            return player.hint("Не удалось воспроизвести пластинку")
        }
        for (listener in base.world.getNearbyPlayers(at, 16.0)) {
            if (listener != player && listener.location.distanceSquared(at) <= 256.0) play(listener)
        }
        player.sendActionBar(Component.text("Патефон · ", NamedTextColor.GOLD).append(song.description))
    }

    // Read the synchronized registry for this connection. The item ID and static song order are unrelated.
    private fun User.songId(key: String): Int? {
        val version = packetVersion
        val songs = getRegistry(JukeboxSongs.getRegistry().registryKey, version) ?: return null
        val song = songs.getByName(key) ?: return null
        return songs.getId(song, version).takeIf { it >= 0 }
    }

    fun stop(base: Block): Boolean {
        val current = playing.remove(base) ?: return false
        current.expiry?.cancel()
        val pos = Vector3i(base.x, base.y, base.z)
        for (id in current.listeners) {
            val listener = plugin.server.getPlayer(id) ?: continue
            if (listener.world != base.world) continue
            val user = PacketEvents.getAPI().playerManager.getUser(listener) ?: continue
            user.sendPacket(WrapperPlayServerEffect(STOP_JUKEBOX_SONG, pos, 0, false))
        }
        return true
    }

    override fun close() = playing.keys.toList().forEach(::stop)

    private fun Player.hint(message: String) = sendActionBar(Component.text(message, NamedTextColor.GOLD))

    private companion object {
        const val PLAY_JUKEBOX_SONG = 1010
        const val STOP_JUKEBOX_SONG = 1011
    }
}

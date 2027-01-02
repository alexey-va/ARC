package ru.arc.garden

import net.william278.husksync.HuskSync
import net.william278.husksync.api.BukkitHuskSyncAPI
import net.william278.husksync.data.Data
import net.william278.husksync.data.Identifier
import net.william278.husksync.data.Serializer
import net.william278.husksync.data.UserDataHolder
import net.william278.husksync.event.BukkitSyncCompleteEvent
import net.william278.husksync.user.BukkitUser
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.logging.Level

/** The only optional HuskSync linkage. Its snapshot workers see immutable strings, never a Player. */
internal class BrewBuzzSync(
    private val plugin: Plugin,
    private val sync: Plugin,
) : BrewBuzzStore, Listener {
    private class Session(val player: Player, var complete: Boolean)

    private val api: BukkitHuskSyncAPI = BukkitHuskSyncAPI.getInstance()
    private val sessions = mutableMapOf<UUID, Session>()
    private val pending = mutableSetOf<UUID>()
    private var warned = false
    // Reuse both directions of the codec after reload, including its original payload class loader.
    private val codec = api.getDataSerializer(KEY).orElseGet {
        api.registerDataSerializer(KEY, Codec)
        Codec
    }

    init {
        for (player in plugin.server.onlinePlayers) {
            val complete = access { !api.getUser(player).isLocked } ?: continue
            sessions[player.uniqueId] = Session(player, complete)
            if (complete) pending += player.uniqueId
        }
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun joining(event: PlayerJoinEvent) {
        val player = event.player
        val id = player.uniqueId
        sessions.remove(id)
        pending.remove(id)
        // A missing component in the incoming snapshot must not revive the last connection's dose.
        access {
            api.getUser(player).customDataStore.remove(KEY)
            sessions[id] = Session(player, false)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun completed(event: BukkitSyncCompleteEvent) {
        val player = (event.user as? BukkitUser)?.player ?: return
        val session = sessions[player.uniqueId] ?: return
        if (session.player !== player || !current(player)) return
        session.complete = true
        pending += player.uniqueId
    }

    @EventHandler
    fun quit(event: PlayerQuitEvent) {
        val id = event.player.uniqueId
        if (sessions[id]?.player !== event.player) return
        sessions.remove(id)
        pending.remove(id)
    }

    // HuskSync unlocks after its completion event. Reuse the cellar's five-tick presentation loop.
    override fun restorePending(restore: (Player) -> Unit) {
        if (pending.isEmpty()) return
        for (id in pending.toList()) {
            val player = sessions[id]?.player
            if (player == null || !current(player)) {
                pending.remove(id)
            } else if (access { !api.getUser(player).isLocked } == true) {
                pending.remove(id)
                restore(player)
            }
        }
    }

    override fun inventoryReady(player: Player) = access { unlocked(player) != null } == true

    override fun read(player: Player, now: Long): BrewBuzzState? = access {
        val user = unlocked(player) ?: return@access null
        val stored = user.customDataStore[KEY] ?: return@access BrewBuzzState()
        val raw = codec.serialize(stored)
        if (raw.length > 128) return@access null
        val fields = raw.split('|', limit = 3)
        if (fields.size != 3 || fields[0] != "1" || fields[1] != "0" && fields[1] != "1") return@access null
        val dose = if (fields[2].isEmpty()) null else {
            val saved = BrewBuzzDose.decode(fields[2], now, allowExpired = true) ?: return@access null
            saved.takeIf { it.until > now }
        }
        BrewBuzzState(dose, fields[1] == "1")
    }

    override fun save(player: Player, state: BrewBuzzState): Boolean = access {
        val user = unlocked(player) ?: return@access false
        val raw = "1|${if (state.quiet) 1 else 0}|${state.dose?.encode().orEmpty()}"
        user.customDataStore[KEY] = codec.deserialize(raw)
        true
    } == true

    private fun current(player: Player) = player.isOnline && plugin.server.getPlayer(player.uniqueId) === player

    private fun unlocked(player: Player): BukkitUser? {
        val session = sessions[player.uniqueId] ?: return null
        if (session.player !== player || !session.complete || !current(player)) return null
        val user: BukkitUser = api.getUser(player)
        return if (user.isLocked) null else user
    }

    private inline fun <T> access(block: () -> T): T? {
        if (!sync.isEnabled) return null
        return try {
            block()
        } catch (failure: Exception) {
            warn(failure)
            null
        } catch (failure: LinkageError) {
            warn(failure)
            null
        }
    }

    private fun warn(failure: Throwable) {
        if (!warned) plugin.logger.log(Level.WARNING, "Could not synchronize brew effects", failure)
        warned = true
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        sessions.clear()
        pending.clear()
    }

    private class Payload(val raw: String) : Data {
        override fun apply(holder: UserDataHolder, plugin: HuskSync) {
            holder.customDataStore[KEY] = this
        }
    }

    private object Codec : Serializer<Data> {
        override fun serialize(value: Data): String = (value as Payload).raw
        override fun deserialize(value: String): Data = Payload(value)
    }

    private companion object {
        val KEY: Identifier = Identifier.from("arcgarden", "brew_buzz")
    }
}

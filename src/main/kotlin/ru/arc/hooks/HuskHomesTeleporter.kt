package ru.arc.hooks

import net.william278.huskhomes.api.HuskHomesAPI
import net.william278.huskhomes.position.Position
import net.william278.huskhomes.position.World as HuskWorld
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player
import ru.arc.common.ServerLocation
import ru.arc.util.Logging.error

/** Shared native teleport entry point; does not install gameplay listeners. */
object HuskHomesTeleporter {
    /** ARC turns timed teleports into walk-in portals. Both routes use native HuskHomes server transfers. */
    @JvmOverloads
    fun teleport(player: Player, destination: ServerLocation, viaPortal: Boolean = true): Boolean {
        val serverName = destination.server?.takeIf { it.isNotBlank() } ?: return false
        val worldName = destination.world?.takeIf { it.isNotBlank() } ?: return false
        if (listOf(destination.x, destination.y, destination.z, destination.yaw.toDouble(), destination.pitch.toDouble()).any { !it.isFinite() }) return false
        return runCatching {
            val api = HuskHomesAPI.getInstance()
            val user = api.adaptUser(player)
            val target = Bukkit.getWorld(worldName)?.let { world ->
                val location = Location(world, destination.x, destination.y, destination.z, destination.yaw, destination.pitch)
                api.adaptPosition(location, serverName)
            } ?: Position.at(
                destination.x,
                destination.y,
                destination.z,
                destination.yaw,
                destination.pitch,
                HuskWorld.from(worldName),
                serverName,
            )
            val builder = api.teleportBuilder(user).target(target)
            val teleport = if (viaPortal) builder.toTimedTeleport() else builder.toTeleport()
            teleport.execute()
            true
        }.onFailure { failure ->
            error("Could not start HuskHomes teleport for {} to {}", player.name, destination, failure)
        }.getOrDefault(false)
    }

}

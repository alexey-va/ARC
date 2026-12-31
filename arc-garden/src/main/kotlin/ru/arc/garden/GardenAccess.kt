package ru.arc.garden

import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldguard.WorldGuard
import com.sk89q.worldguard.bukkit.WorldGuardPlugin
import com.sk89q.worldguard.protection.flags.Flags as RegionFlags
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags as LandFlags
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.paper.protection.PaperBlockProtection
import java.util.concurrent.CancellationException

/** Check each affected cell on the Paper thread, including neighbours and vertical subareas. */
internal object GardenAccess {
    private var protections: List<GardenProtection>? = null

    fun install(owner: Plugin) {
        protections = listOf(
            GardenProtection(owner, "Lands", "me.angeschossen.lands.api.LandsIntegration") { GardenLands(owner) },
            GardenProtection(owner, "WorldGuard", "com.sk89q.worldguard.WorldGuard") { GardenWorldGuard() },
        )
    }

    // CustomCrops used PLACE for right clicks (including picking) and BREAK for removal.
    fun allowed(player: Player, at: Location) = allowed(player, at, breaking = false)
    fun allowedBreak(player: Player, at: Location) = allowed(player, at, breaking = true)

    private fun allowed(player: Player, at: Location, breaking: Boolean): Boolean {
        if (!Bukkit.isPrimaryThread() || !at.isWorldLoaded) return false
        val world = at.world ?: return false
        if (world !== player.world || !world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        if (PaperBlockProtection.isProtected(world.uid, at.blockX, at.blockY, at.blockZ)) return false
        return protections?.all { it.allowed(player, at, breaking) } == true
    }
}

internal fun interface GardenClaim {
    fun allowed(player: Player, at: Location, breaking: Boolean): Boolean
}

/** An absent plugin is optional. Once detected, losing it must never open up its claims. */
internal class GardenProtection(
    private val owner: Plugin,
    private val name: String,
    private val api: String,
    private val bind: () -> GardenClaim,
) : GardenClaim {
    private var detected = false
    private var active: Plugin? = null
    private var claim: GardenClaim? = null
    private var warned = false

    init { refresh() }

    override fun allowed(player: Player, at: Location, breaking: Boolean): Boolean {
        refresh()
        val current = claim ?: return !detected
        return guarded { current.allowed(player, at, breaking) } == true
    }

    private fun refresh() {
        val plugin = owner.server.pluginManager.getPlugin(name)
        if (plugin != null) detected = true
        if (plugin?.isEnabled != true) {
            active = null
            claim = null
            if (detected) unavailable("plugin disabled or missing")
        } else if (active !== plugin) {
            active = plugin
            claim = guarded {
                Class.forName(api, false, GardenAccess::class.java.classLoader)
                bind()
            }
        }
    }

    private inline fun <T> guarded(query: () -> T): T? {
        try {
            return query().also { warned = false }
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is InterruptedException) throw failure
            unavailable(failure.javaClass.simpleName)
        } catch (failure: LinkageError) {
            unavailable(failure.javaClass.simpleName)
        }
        return null
    }

    private fun unavailable(reason: String) {
        if (!warned) owner.logger.warning("Garden edits blocked: $name claim check unavailable ($reason)")
        warned = true
    }
}

private class GardenLands(owner: Plugin) : GardenClaim {
    private val integration = LandsIntegration.of(owner)

    override fun allowed(player: Player, at: Location, breaking: Boolean): Boolean {
        // Both garden worlds are claim worlds. A missing world is not confirmation of wilderness.
        val world = integration.getWorld(at.world) ?: return false
        return world.hasRoleFlag(player.uniqueId, at, if (breaking) LandFlags.BLOCK_BREAK else LandFlags.BLOCK_PLACE)
    }
}

private class GardenWorldGuard : GardenClaim {
    override fun allowed(player: Player, at: Location, breaking: Boolean): Boolean {
        val platform = WorldGuard.getInstance().platform
        val user = WorldGuardPlugin.inst().wrapPlayer(player)
        if (platform.sessionManager.hasBypass(user, BukkitAdapter.adapt(player.world))) return true
        val query = platform.regionContainer?.createQuery() ?: return false
        val flag = if (breaking) RegionFlags.BLOCK_BREAK else RegionFlags.BLOCK_PLACE
        return query.testBuild(BukkitAdapter.adapt(at), user, flag)
    }
}

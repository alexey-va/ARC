package ru.arc.meteor

import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.enchanting.isEnchantmentWorldCacheGround
import java.util.concurrent.CancellationException
import java.util.logging.Level
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

internal data class MeteorSite(val base: Location, val spawns: List<Location>)

/** Main-thread reads only. The caller owns the encounter and any tickets after selection. */
internal class MeteorSites(
    private val plugin: Plugin,
    private val bindLands: (Plugin, Plugin) -> MeteorSiteProtection = ::meteorLandsProtection,
    private val worldGuard: MeteorSiteProtection = MeteorSiteProtection { world, x, z ->
        MeteorWorldGuardProtection.unclaimed(world, x, z)
    },
    private val placed: (Block) -> Boolean = { com.willfp.eco.util.BlockUtils.isPlayerPlaced(it) },
) {
    private var landsProvider: Plugin? = null
    private var lands: MeteorSiteProtection? = null
    private var requireWorldGuard = plugin.server.pluginManager.getPlugin("WorldGuard") != null
    private var warning: String? = null

    fun choose(players: List<Player>): MeteorSite? = checked(null) {
        if (players.isEmpty()) return@checked null
        repeat(24) {
            val player = players.random()
            if (!player.isOnline || player.isDead) return@repeat
            val origin = player.location
            val world = origin.world ?: return@repeat
            val maxDistance = minOf(130, world.viewDistance * 16, world.simulationDistance * 16)
            if (maxDistance < 58) return@repeat
            // Leave room for the 3-block local search and rounding to the centre of a block.
            val distance = Random.nextDouble(54.0, maxDistance.toDouble() - 3.75)
            val angle = Random.nextDouble(2 * PI)
            val x = floor(origin.x + cos(angle) * distance).toInt()
            val z = floor(origin.z + sin(angle) * distance).toInt()
            inspect(world, x, z)?.let { return@checked it }
        }
        null
    }

    fun safe(site: MeteorSite): Boolean = checked(false) {
        val base = site.base
        val world = base.world ?: return@checked false
        site == inspect(world, base.blockX, base.blockZ, site)
    }

    /** Moving guards can jump. Check the current chunk, not a second landing pad at their feet. */
    fun clear(at: Location): Boolean = checked(false) {
        val world = at.world ?: return@checked false
        at.x.isFinite() && at.y.isFinite() && at.z.isFinite() && at.blockY in world.minHeight until world.maxHeight &&
            available(world, at.blockX, at.blockZ, 0)
    }

    private fun inBounds(world: World, x: Int, z: Int, radius: Int): Boolean {
        val spawn = world.spawnLocation
        val exclusion = maxOf(16, plugin.server.spawnRadius) + radius
        if (abs(x - spawn.blockX) <= exclusion && abs(z - spawn.blockZ) <= exclusion) return false
        val border = world.worldBorder
        // Opposite corners enclose the entire axis-aligned combat square.
        return border.isInside(Location(world, x + .5 - radius, 0.0, z + .5 - radius)) &&
            border.isInside(Location(world, x + .5 + radius, 0.0, z + .5 + radius))
    }

    private fun available(world: World, x: Int, z: Int, radius: Int): Boolean {
        if (plugin.server.getWorld(world.uid) !== world || !inBounds(world, x, z, radius)) return false
        val chunksX = ((x - radius) shr 4)..((x + radius) shr 4)
        val chunksZ = ((z - radius) shr 4)..((z + radius) shr 4)
        for (cx in chunksX) for (cz in chunksZ) if (!world.isChunkLoaded(cx, cz)) return false

        val manager = plugin.server.pluginManager
        val wg = manager.getPlugin("WorldGuard")
        if (wg != null) requireWorldGuard = true
        if (requireWorldGuard && wg?.isEnabled != true) return unavailable("WorldGuard")
        val provider = manager.getPlugin("Lands")
        if (provider?.isEnabled != true) {
            lands = null
            landsProvider = null
            return unavailable("Lands")
        }
        if (provider !== landsProvider) {
            landsProvider = provider
            lands = null
            lands = bindLands(plugin, provider)
        }
        val wilderness = lands?.unclaimed(world, chunksX, chunksZ) ?: return unavailable("Lands claim index")
        if (!wilderness) return false
        if (wg != null) {
            val free = worldGuard.unclaimed(world, chunksX, chunksZ) ?: return unavailable("WorldGuard regions")
            if (!free) return false
        }
        if (!manager.isPluginEnabled("eco")) return unavailable("eco placement markers")
        for (cx in chunksX) for (cz in chunksZ) if (!world.isChunkLoaded(cx, cz)) return false
        return true
    }

    private fun inspect(world: World, seedX: Int, seedZ: Int, previous: MeteorSite? = null): MeteorSite? {
        if (!available(world, seedX, seedZ, 16)) return null
        // The entire 3x3 chunk footprint is loaded and protected. Work synchronously until the eco check.
        // A tuft of grass in the middle shouldn't discard an otherwise suitable clearing.
        val patch = ArrayList<Block>(81)
        val base = CENTRES.firstNotNullOfOrNull { (dx, dz) ->
            val x = seedX + dx
            val z = seedZ + dz
            if (dx != 0 || dz != 0) {
                if (previous != null || (x shr 4) != (seedX shr 4) || (z shr 4) != (seedZ shr 4) ||
                    !inBounds(world, x, z, 16)) return@firstNotNullOfOrNull null
            }
            patch.clear()
            flatCentre(world, x, z, patch)
        } ?: return null
        val x = base.blockX
        val z = base.blockZ
        val level = base.blockY - 1
        val open = IntArray(81) { Int.MIN_VALUE }
        fun index(dx: Int, dz: Int) = (dx + 4) * 9 + dz + 4
        for ((dx, dz) in OUTER_COLUMNS) {
            val bx = x + dx
            val bz = z + dz
            val top = world.getHighestBlockYAt(bx, bz, HeightMap.WORLD_SURFACE)
            if (top < world.minHeight || top >= world.maxHeight) return null
            val surface = world.getBlockAt(bx, top, bz)
            val cover = when (surface.type) {
                Material.SHORT_GRASS, Material.FERN, Material.LEAF_LITTER, Material.SNOW, Material.WILDFLOWERS,
                Material.PINK_PETALS, Material.DANDELION, Material.POPPY, Material.OXEYE_DAISY,
                Material.CORNFLOWER, Material.AZURE_BLUET -> 1
                Material.TALL_GRASS, Material.LARGE_FERN -> 2
                else -> 0
            }
            val y = top - cover
            if (y < world.minHeight || abs(y - level) > 1 || y + 3 >= world.maxHeight) return null
            val ground = if (cover == 0) surface else world.getBlockAt(bx, y, bz)
            if (!isEnchantmentWorldCacheGround(ground.type)) return null
            patch += ground
            if (cover == 0) open[index(dx, dz)] = y + 1
        }

        fun position(dx: Int, dz: Int): Location? {
            val y = open[index(dx, dz)]
            if (y == Int.MIN_VALUE) return null
            for (dy in 0..2) if (world.getBlockAt(x + dx, y + dy, z + dz).type != Material.AIR) return null
            return Location(world, x + dx + .5, y.toDouble(), z + dz + .5)
        }

        val spawns = DIRECTIONS.mapIndexed { i, (dx, dz) ->
            OFFSETS.firstNotNullOfOrNull { (forward, side) ->
                position(dx * forward - dz * side, dz * forward + dx * side)
                    ?.takeIf { previous == null || it == previous.spawns.getOrNull(i) }
            } ?: return null
        }
        if (patch.any(placed)) return null
        warning = null
        return MeteorSite(base, spawns)
    }

    private fun flatCentre(world: World, x: Int, z: Int, patch: MutableList<Block>): Location? {
        val level = world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE)
        if (level < world.minHeight || level + 3 >= world.maxHeight) return null
        // WORLD_SURFACE includes plants, roofs and fluids. Never descend beneath any obstruction.
        for (dx in -1..1) for (dz in -1..1) {
            if (world.getHighestBlockYAt(x + dx, z + dz, HeightMap.WORLD_SURFACE) != level) return null
            val ground = world.getBlockAt(x + dx, level, z + dz)
            if (!isEnchantmentWorldCacheGround(ground.type)) return null
            patch += ground
        }
        for (dy in 1..3) if (world.getBlockAt(x, level + dy, z).type != Material.AIR) return null
        return Location(world, x + .5, level + 1.0, z + .5)
    }

    private inline fun <T> checked(rejected: T, read: () -> T): T {
        if (!plugin.server.isPrimaryThread) return rejected
        try {
            return read()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: InterruptedException) {
            throw failure
        } catch (failure: Exception) {
            unavailable("terrain or protection lookup", failure)
        } catch (failure: LinkageError) {
            unavailable("protection API", failure)
        }
        return rejected
    }

    private fun unavailable(capability: String, failure: Throwable? = null): Boolean {
        if (warning != capability) {
            warning = capability
            plugin.logger.log(Level.WARNING, "Meteor site rejected. Cannot verify $capability", failure)
        }
        return false
    }

    private companion object {
        val CENTRES = listOf(0 to 0, 3 to 0, 0 to 3, -3 to 0, 0 to -3)
        val OUTER_COLUMNS = (-4..4).flatMap { x -> (-4..4).map { z -> x to z } }
            .filter { (x, z) -> abs(x) > 1 || abs(z) > 1 }
        val DIRECTIONS = listOf(1 to 0, 0 to 1, -1 to 0, 0 to -1)
        val OFFSETS = listOf(4 to 0, 3 to 0, 4 to 1, 4 to -1, 3 to 1, 3 to -1)
    }
}

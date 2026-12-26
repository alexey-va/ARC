package ru.arc.graves

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block

/** Bounded owning-thread searches in already loaded chunks. */
internal object GraveDestinations {
    private val hazards = setOf(Material.LAVA, Material.FIRE, Material.SOUL_FIRE, Material.CACTUS,
        Material.MAGMA_BLOCK, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.POWDER_SNOW,
        Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE, Material.WATER)

    private const val PLACEMENT_RADIUS = 4
    private class Offset(val x: Int, val y: Int, val z: Int)

    // The origin comes first. At equal block distance prefer the original column.
    private val placementOffsets = buildList {
        val range = -PLACEMENT_RADIUS..PLACEMENT_RADIUS
        for (x in range) for (y in range) for (z in range) add(Offset(x, y, z))
    }.sortedWith(compareBy<Offset> { it.x * it.x + it.y * it.y + it.z * it.z }
        .thenBy { it.x * it.x + it.z * it.z })

    fun placement(death: Location, lastSafe: Location?, occupied: Set<Long> = emptySet()): Location? {
        val world = death.world
        val x = death.blockX; val y = death.blockY; val z = death.blockZ
        val target = Location(world, 0.0, 0.0, 0.0)
        for (offset in placementOffsets) {
            target.x = x + offset.x + .5
            target.y = (y + offset.y).toDouble()
            target.z = z + offset.z + .5
            if (safe(target) && target.blockKey() !in occupied) return target
        }
        return lastSafe?.takeIf { it.world.uid == world.uid && it.distanceSquared(death) <= 128.0 * 128.0 &&
            safe(it) && it.blockKey() !in occupied }
    }

    private fun Location.blockKey(): Long = Block.getBlockKey(blockX, blockY, blockZ)

    fun nearby(world: World, x: Int, y: Int, z: Int): Location? {
        if (!world.isChunkLoaded(x shr 4, z shr 4)) return null
        // Include the surface for void/lava deaths, without scanning/generating adjacent chunks.
        val ys = ((y - 4)..(y + 4)).sortedBy { kotlin.math.abs(it - y) }
        for (feet in ys.distinct()) {
            if (feet <= world.minHeight || feet + 1 >= world.maxHeight) continue
            val target = Location(world, x + .5, feet.toDouble(), z + .5)
            if (safe(target)) return target
        }
        return null
    }

    /** Visiting a tomb must not put the player inside its client barrier column. */
    fun visit(world: World, x: Int, y: Int, z: Int, occupiedColumns: Set<Pair<Int, Int>> = emptySet()): Location? {
        if (!world.isChunkLoaded(x shr 4, z shr 4)) return null
        for (radius in 1..2) for (dx in -radius..radius) for (dz in -radius..radius) {
            if (kotlin.math.abs(dx) + kotlin.math.abs(dz) != radius || (x + dx to z + dz) in occupiedColumns) continue
            nearby(world, x + dx, y, z + dz)?.let { return it }
        }
        return null
    }

    fun safe(target: Location): Boolean {
        val world = target.world
        val x = target.blockX; val y = target.blockY; val z = target.blockZ
        if (!world.isChunkLoaded(x shr 4, z shr 4) || y <= world.minHeight || y + 1 >= world.maxHeight ||
            !world.worldBorder.isInside(target) || (world.environment == World.Environment.NETHER && y >= 128)) return false
        val ground = world.getBlockAt(x, y - 1, z)
        val groundType = ground.type
        if (groundType in hazards || !groundType.isSolid) return false
        val lower = world.getBlockAt(x, y, z)
        if (lower.type in hazards || !lower.isPassable) return false
        val upper = world.getBlockAt(x, y + 1, z)
        return upper.type !in hazards && upper.isPassable && ground.boundingBox.height >= .99
    }
}

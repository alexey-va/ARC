package ru.arc.landsui

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.entity.Player
import kotlin.math.floor

internal data class RegionCorner(val point: RegionPoint, val y: Int)

/** Either button may start the selection or move just its own corner. Y is for the preview only. */
internal data class RegionSelection(val first: RegionCorner? = null, val second: RegionCorner? = null) {
    fun place(corner: RegionCorner, left: Boolean): RegionSelection =
        if (left) copy(first = corner) else copy(second = corner)

    val anchor: RegionCorner? get() = first ?: second

    fun box(): RegionBox? = if (first != null && second != null) RegionBox.between(first.point, second.point) else null

    fun preview(target: RegionCorner?): RegionBox? =
        box() ?: anchor?.let { corner -> target?.let { RegionBox.between(corner.point, it.point) } }
}

/** Matches ArcBuilder's selector. Resolve the same loaded, in-border voxel for cursor and input. */
internal fun regionToolTarget(player: Player): RegionCorner? {
    val world = player.world
    val eye = player.eyeLocation
    val direction = eye.direction
    if (eye.world != world || !eye.x.isFinite() || !eye.y.isFinite() || !eye.z.isFinite() ||
        !direction.lengthSquared().isFinite() || direction.lengthSquared() < 1e-12) return null
    val end = eye.clone().add(direction.clone().normalize().multiply(5.0))
    fun chunks(a: Double, b: Double) =
        (floor(minOf(a, b) - 1e-5).toInt() shr 4)..(floor(maxOf(a, b) + 1e-5).toInt() shr 4)
    for (x in chunks(eye.x, end.x)) for (z in chunks(eye.z, end.z)) {
        if (!world.isChunkLoaded(x, z)) return null
    }
    val hit = world.rayTraceBlocks(eye, direction, 5.0, FluidCollisionMode.NEVER, false)
    val block = hit?.hitBlock
    val air = player.isSneaking
    val at = if (block == null) {
        if (!air) return null
        end
    } else {
        val face = if (air) hit.hitBlockFace ?: return null else null
        Location(world, (block.x + (face?.modX ?: 0)).toDouble(), (block.y + (face?.modY ?: 0)).toDouble(),
            (block.z + (face?.modZ ?: 0)).toDouble())
    }
    val x = at.blockX
    val y = at.blockY
    val z = at.blockZ
    if (y !in world.minHeight until world.maxHeight || !world.isChunkLoaded(x shr 4, z shr 4) ||
        !world.worldBorder.isInside(Location(world, x + .5, y + .5, z + .5)) ||
        (air && !world.getBlockAt(x, y, z).type.isAir)) return null
    return RegionCorner(RegionPoint(x, z), y)
}

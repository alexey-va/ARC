package ru.arc.drawers

import org.bukkit.FluidCollisionMode
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Barrel
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import kotlin.math.abs

private const val SLOT_OFFSET = 0.2265625f
internal const val DRAWER_ICON_DEPTH = 0.050f

/** The point is in world coordinates on the front of a horizontally facing barrel. */
internal fun slotAt(block: Block, front: BlockFace, point: Vector, layout: DrawerLayout): Int {
    val right = frontX(block, front, point)
    val bottom = point.y - block.y <= 0.5
    return when (layout) {
        DrawerLayout.DISK -> error("A disk has no barrel face")
        DrawerLayout.ONE -> 0
        DrawerLayout.TWO -> if (bottom) 1 else 0
        DrawerLayout.FOUR -> (if (bottom) 2 else 0) + (if (right >= 0.0) 1 else 0)
    }
}

/** Coordinates on the lid from the front, x right of center and y above the barrel's base. */
internal fun DrawerLayout.slotCenterX(slot: Int): Float =
    if (this != DrawerLayout.FOUR) 0f else if (slot % 2 == 0) -SLOT_OFFSET else SLOT_OFFSET

internal fun DrawerLayout.slotCenterY(slot: Int): Float = when (this) {
    DrawerLayout.DISK -> error("A disk has no barrel face")
    DrawerLayout.ONE -> 0.5f
    DrawerLayout.TWO -> if (slot == 0) 0.5f + SLOT_OFFSET else 0.5f - SLOT_OFFSET
    DrawerLayout.FOUR -> if (slot < 2) 0.5f + SLOT_OFFSET else 0.5f - SLOT_OFFSET
}

internal val DrawerLayout.iconSize: Float get() = if (this == DrawerLayout.ONE) 0.49f else 0.30f

internal fun Drawer.iconCenterY(slot: Int): Float =
    layout.slotCenterY(slot) + if (!showCounts) 0f else if (layout == DrawerLayout.ONE) 0.09f else 0.055f

internal fun Player.drawerReach(): Double = getAttribute(Attribute.BLOCK_INTERACTION_RANGE)?.value ?: 0.0

internal fun Drawer.itemUnderCrosshair(player: Player, block: Block): ItemStack? {
    val front = (block.blockData as Barrel).facing
    val reach = player.drawerReach()
    if (front.modY != 0 || reach <= 0.0) return null
    val eye = player.eyeLocation
    val direction = eye.direction
    val hit = eye.world.rayTraceBlocks(eye, direction, reach, FluidCollisionMode.NEVER) ?: return null
    if (hit.hitBlock != block || hit.hitBlockFace != front) return null
    return itemAtFront(block, front, hit.hitPosition, direction)
}

/** Use the rendered icon's square at its own depth, including for a view at an angle to the barrel. */
internal fun Drawer.itemAtFront(block: Block, front: BlockFace, hit: Vector, direction: Vector): ItemStack? {
    val normal = direction.x * front.modX + direction.z * front.modZ
    if (normal >= 0.0) return null
    val point = hit.clone().add(direction.clone().multiply(DRAWER_ICON_DEPTH / normal))
    val slot = slotAt(block, front, point, layout)
    val half = layout.iconSize / 2
    if (abs(frontX(block, front, point) - layout.slotCenterX(slot)) > half ||
        abs(point.y - block.y - iconCenterY(slot)) > half) return null
    return slots[slot].sample?.item
}

private fun frontX(block: Block, front: BlockFace, point: Vector): Double =
    (point.x - block.x - 0.5) * front.modZ - (point.z - block.z - 0.5) * front.modX

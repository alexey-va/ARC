package ru.arc.garden

import org.bukkit.Material
import org.bukkit.block.BlockFace

/** Project the back of the unit in front of this one onto our local X axis. */
internal fun wallReturnSide(front: BlockFace, adjacentFront: BlockFace) =
    front.modX * adjacentFront.modZ - front.modZ * adjacentFront.modX

internal data class WallReturn(val side: Int, val board: Boolean)

private fun KitchenWall.openShelf() = this == KitchenWall.HERBS || this == KitchenWall.SPICES

internal fun BrewModule.wallReturnTo(next: BrewModule?): WallReturn? {
    if (next == null || fittings.wall == KitchenWall.NONE || next.fittings.wall == KitchenWall.NONE) return null
    val side = wallReturnSide(front, next.front)
    if (side == 0) return null
    return WallReturn(side, fittings.wall.openShelf() && next.fittings.wall.openShelf())
}

/** Fill the inside turn only. Stop at our own cell boundary and meet the adjoining half-depth rails. */
internal fun BrewSceneBuilder.wallReturn(side: Int, board: Boolean = false) {
    if (side == 0) return
    block("wall-turn-cornice", Material.DARK_OAK_PLANKS, side * .231f, 2.949f, .264f, .518f, .078f, .472f)
    block("wall-turn-sill", Material.SPRUCE_PLANKS, side * .244f, 2.088f, .251f, .492f, .076f, .498f)
    if (board) block("wall-turn-board", Material.SPRUCE_PLANKS, side * .199f, 2.49f, .249f, .394f, .06f, .502f)
}

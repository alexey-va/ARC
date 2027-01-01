package ru.arc.garden

import org.bukkit.block.BlockFace
import java.util.ArrayDeque

internal const val MAX_RUN = 24
internal val brewFaces = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)
internal fun BrewCell.adjacent(face: BlockFace) = move(face.modX, face.modZ)

/** A bounded, horizontal pipe run. Only registered, loaded and permitted modules enter the search. */
internal fun brewLine(origin: BrewCell, passable: (BrewCell) -> Boolean): Map<BrewCell, BrewCell> {
    if (!passable(origin)) return emptyMap()
    val parents = linkedMapOf(origin to origin)
    val queue = ArrayDeque<BrewCell>()
    queue.add(origin)
    while (queue.isNotEmpty()) {
        val cell = queue.removeFirst()
        for (face in brewFaces) {
            val neighbor = cell.adjacent(face)
            if (neighbor in parents || !passable(neighbor)) continue
            parents[neighbor] = cell
            if (parents.size > MAX_RUN) return parents
            queue.add(neighbor)
        }
    }
    return parents
}

internal fun Map<BrewCell, BrewCell>.pipePath(end: BrewCell): List<BrewCell> {
    if (end !in this) return emptyList()
    val path = mutableListOf(end)
    var at = end
    while (true) {
        val before = getValue(at)
        if (before == at) return path.asReversed()
        path += before
        at = before
    }
}

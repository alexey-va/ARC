package ru.arc.weaving

import java.util.UUID
import kotlin.math.floor

/**
 * Discover from the viewers, never by walking the loaded furniture. Every four ticks each
 * nearby player contributes at most nine chunks. Spread the resulting work across four ticks.
 * A crowded hall rotates fairly at the limit, an empty district costs no simulation slots.
 */
internal class ExhibitAudience<T : Any> {
    private data class Cell(val world: UUID, val x: Int, val z: Int)
    private data class Anchor(val cell: Cell, val x: Double, val y: Double, val z: Double)
    private val cells = mutableMapOf<Cell, MutableMap<T, Anchor>>()
    private val anchors = mutableMapOf<T, Anchor>()
    private val active = LinkedHashSet<T>()
    private val seen = LinkedHashSet<T>()
    private var remaining = 0
    private var slice = 0

    fun attach(value: T, world: UUID, x: Int, y: Int, z: Int) {
        detach(value)
        val cell = Cell(world, x shr 4, z shr 4)
        val anchor = Anchor(cell, x + .5, y + 1.0, z + .5)
        cells.getOrPut(cell) { mutableMapOf() }[value] = anchor
        anchors[value] = anchor
    }

    fun detach(value: T) {
        val anchor = anchors.remove(value) ?: return
        val bucket = cells.getValue(anchor.cell)
        bucket.remove(value)
        if (bucket.isEmpty()) cells.remove(anchor.cell)
        seen.remove(value)
        if (active.remove(value)) remaining = minOf(remaining, active.size)
    }

    // A user can join a booth and teleport away between two viewer scans.
    fun touched(value: T) {
        if (value in anchors) active.add(value)
    }

    fun observe(world: UUID, x: Double, y: Double, z: Double) {
        val cx = floor(x).toInt() shr 4
        val cz = floor(z).toInt() shr 4
        for (i in cx - 1..cx + 1) for (j in cz - 1..cz + 1) {
            val candidates = cells[Cell(world, i, j)] ?: continue
            for ((value, anchor) in candidates) {
                val dx = anchor.x - x
                val dy = anchor.y - y
                val dz = anchor.z - z
                if (dx * dx + dy * dy + dz * dz <= 144.0) seen.add(value)
            }
        }
    }

    fun schedule(): List<T> {
        val sleeping = active.filterNot(seen::contains)
        active.retainAll(seen)
        active.addAll(seen)
        seen.clear()
        remaining = active.size
        slice = minOf(32, (remaining + 3) / 4)
        return sleeping
    }

    private fun next(): T? {
        if (remaining <= 0 || active.isEmpty()) return null
        val value = active.first()
        active.addLast(value)
        remaining--
        return value
    }

    fun visit(action: (T) -> Unit) {
        repeat(slice) { action(next() ?: return) }
    }

    fun clear() {
        anchors.clear()
        cells.clear()
        active.clear()
        seen.clear()
        remaining = 0
    }
}

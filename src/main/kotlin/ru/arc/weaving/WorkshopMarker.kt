package ru.arc.weaving

import org.bukkit.DyeColor
import org.bukkit.Material
import org.joml.Matrix3f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

internal val workshopModels = LoomType.entries.associateWith(::LoomDisplayModel)

private const val DEPTH = .092f
private const val GAP = .015
private val WorkshopTarget.edge get() = minOf(.156f, size.toFloat() / 2)

internal fun WorkshopTarget.marker() = LoomDisplayPart(
    "contact", Material.GOLD_BLOCK, 0f, 0f, 0f, edge, edge, DEPTH, roll = (PI / 4).toFloat(),
)

/** Resolve once per playable step. Input, outline and sparks share the same centre in machine space. */
internal fun WorkshopTarget.frontContact(type: LoomType, pose: WorkshopPose): WorkshopTarget {
    val radius = edge / sqrt(2.0)
    val fitting = type == LoomType.ASSEMBLY && this != AssemblyBench.lock
    val aboveDeck = AssemblyBench.DECK + radius + GAP
    val height = when {
        type == LoomType.PRESS -> y + .03 // Keep the bottom tip above the handwheel.
        fitting -> maxOf(y, aboveDeck)
        else -> y
    }
    val model = workshopModels.getValue(type)
    val parts = model.frame + model.moving(DyeColor.WHITE, pose)
    fun at(right: Double, h: Double) = copy(x = right, y = h, z = frontOf(parts, right, h, radius) + DEPTH / 2 + GAP)
    val contact = at(x, height)
    if (!fitting || contact.z - z <= size / 2) return contact

    // A projecting rim (e.g. the goblet's) can hide a recessed handle. Stay on the handle
    // by trying its lower outer half before moving past the original interaction box.
    val lower = at(x + sign(x) * radius / 2, maxOf(aboveDeck, height - radius / 2))
    return if (lower.z < contact.z) lower else contact
}

private fun WorkshopTarget.frontOf(parts: List<LoomDisplayPart>, right: Double, height: Double, radius: Double): Double {
    val rotation = Matrix3f()
    val axis = Vector3f()
    val half = Vector3f()
    fun extent(i: Int) = rotation.getRow(i, axis).absolute().dot(half)
    var front = z
    // Include previously fitted pieces and neighbouring hardware, e.g. a handle proud of a drawer.
    for (part in parts) {
        if (part.key.startsWith("fit-")) continue
        val dx = right - part.x
        val dy = height - part.y
        rotation.rotationYXZ(part.yaw, part.tilt, part.roll)
        half.set(part.width, part.height, part.depth).mul(.5f)
        val gapX = (abs(dx) - extent(0)).coerceAtLeast(0.0)
        val gapY = (abs(dy) - extent(1)).coerceAtLeast(0.0)
        if (gapX + gapY > radius) continue

        // Clip the front bound to the sloping faces under the diamond. Using the full depth
        // of a tilted warp thread would move the top peg's marker all the way to the lower beam.
        var face = extent(2).toDouble()
        for (i in 0..2) {
            rotation.getColumn(i, axis)
            if (abs(axis.z) < 1e-6f) continue
            val reach = half[i] + radius * maxOf(abs(axis.x), abs(axis.y))
            val offset = dx * axis.x + dy * axis.y
            face = minOf(face, (reach - offset * sign(axis.z)) / abs(axis.z))
        }
        front = maxOf(front, part.z + face)
    }
    return front
}

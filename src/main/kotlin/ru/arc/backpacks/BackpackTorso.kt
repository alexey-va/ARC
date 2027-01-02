package ru.arc.backpacks

import org.bukkit.Location
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Paper can keep the same bodyYaw through an entire walk. Reconstruct the client torso from
 * successive feet positions, following LivingEntity.tick / tickHeadTurn (Minecraft 26.3).
 * Keep the unrounded angle here: the display suppresses tiny changes independently.
 */
internal class BackpackTorso {
    private var last: Location? = null
    private var yaw = 0f
    private var nativeYaw = 0f
    private var swingTick: Int? = null

    fun reset() {
        last = null
        swingTick = null
    }

    fun swing(tick: Int) {
        swingTick = tick
    }

    fun sample(feet: Location, bodyYaw: Float, blocking: Boolean, tick: Int): Float {
        val prior = last
        last = feet
        val wasAligned = abs(Location.normalizeYaw(yaw - nativeYaw)) < .35f
        nativeYaw = bodyYaw
        if (prior == null) {
            yaw = bodyYaw
            return yaw
        }

        val dx = feet.x - prior.x
        val dz = feet.z - prior.z
        val head = Location.normalizeYaw(feet.yaw)
        val walking = dx * dx + dz * dz > .0025000002
        val swinging = swingTick?.let { tick - it in 0 until 6 } == true
        if (swinging || walking) {
            val direction = if (swinging) head else Math.toDegrees(atan2(dz, dx)).toFloat() - 90f
            // Walking backwards keeps the chest facing forward.
            val target = if (abs(Location.normalizeYaw(head - direction)) > 95f) direction - 180f else direction
            yaw += Location.normalizeYaw(target - yaw) * .3f
        } else if (wasAligned) {
            yaw = bodyYaw
            return yaw
        }
        // Once the angles diverge, returning to Paper on the first idle tick would undo the walk.
        val limit = if (blocking) 15f else 50f
        val twist = Location.normalizeYaw(head - yaw)
        yaw = Location.normalizeYaw(yaw + twist - twist.coerceIn(-limit, limit))
        return yaw
    }
}

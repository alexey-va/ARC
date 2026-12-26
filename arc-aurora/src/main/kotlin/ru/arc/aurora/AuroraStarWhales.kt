package ru.arc.aurora

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A pair of humpbacks bank their flukes towards us. The calf follows a beat behind the surfacing adult. */
internal object AuroraStarWhales : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val BODY = 26
    private const val DIPPER = 2 * BODY
    private const val CALF_STARS = DIPPER + 16
    private const val PLUME = CALF_STARS + 3

    override fun partCount(shape: AuroraShape) = PLUME + 17

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val calf = index in BODY until DIPPER || index in CALF_STARS until PLUME
        val cycle = TURN * t
        val stroke = if (calf) 4 * cycle - 1.35 else 3 * cycle
        val rise = if (calf) cycle - 0.67 else cycle
        val size = if (calf) 0.421 else 1.0
        val x = if (calf) -0.735 + 0.089 * sin(cycle - 1.62) else 0.085 + 0.115 * sin(cycle - 1.03)
        val y = if (calf) -0.592 - 0.062 * cos(rise) + 0.016 * sin(2 * cycle)
            else 0.032 - 0.10 * cos(rise) + 0.018 * sin(stroke)
        val z = if (calf) 0.32 + 0.066 * sin(rise) else -0.09 + 0.053 * sin(rise)
        val roll = (if (calf) 0.14 else 0.088) * sin(rise) + 0.024 * sin(stroke)
        val local = when (index) {
            in 0 until DIPPER -> whale(index % BODY, calf, stroke)
            in DIPPER until CALF_STARS -> constellation(index - DIPPER, cycle)
            in CALF_STARS until PLUME -> star(index - CALF_STARS, cycle, calf = true)
            else -> fountain(index - PLUME, t)
        }
        val p = local.center
        local.rotation.rotateLocalZ(roll.toFloat())
        return local.copy(center = AuroraOffset(x + size * (p.x * cos(roll) - p.y * sin(roll)),
            y + size * (p.y * cos(roll) + p.x * sin(roll)), z + size * p.z), scale = local.scale.mul(size.toFloat()))
    }

    private fun whale(slot: Int, calf: Boolean, stroke: Double): AuroraMiniaturePart {
        val blue = if (calf) Material.LAPIS_BLOCK else Material.BLUE_CONCRETE
        val ridge = if (calf) Material.LIGHT_BLUE_CONCRETE else Material.LAPIS_BLOCK
        val ice = Material.LIGHT_BLUE_WOOL
        val white = Material.SNOW_BLOCK
        when (slot) {
            0 -> return storyPart(blue, 0.245, 0.072, 0.0, 1.25, 0.432, 0.612)
            1 -> return storyPart(ridge, 0.23, 0.277, 0.0, 1.05, 0.134, 0.508)
            2 -> return storyPart(blue, 0.91, 0.057, 0.0, 0.356, 0.331, 0.541)
            3 -> return storyPart(blue, 1.083, 0.009, 0.0, 0.150, 0.222, 0.416)
            4 -> return storyPart(blue, -0.417, 0.055, 0.0, 0.478, 0.334, 0.478, -0.064)
            5 -> return storyPart(ice, -0.165, -0.132, 0.0, 0.651, 0.121, 0.457, -0.127)
            6 -> return storyPart(white, 0.581, -0.158, 0.0, 1.069, 0.112, 0.529)
            7 -> return storyPart(white, 0.379, -0.229, 0.0, 1.083, 0.107, 0.451)
            8 -> return storyPart(Material.BLACK_CONCRETE, 0.956, -0.106, 0.020, 0.385, 0.029, 0.596)
            9 -> return storyPart(Material.BLACK_CONCRETE, 0.746, -0.091, 0.313, 0.089, 0.029, 0.022, -0.36)
            10 -> return storyPart(ice, 0.600, 0.011, 0.309, 0.146, 0.142, 0.028)
            11 -> return storyPart(Material.BLACK_CONCRETE, 0.608, 0.017, 0.329, 0.116, 0.115, 0.023)
            12 -> return storyPart(white, 0.631, 0.041, 0.346, 0.043, 0.043, 0.018)
            13 -> return storyPart(ridge, -0.403, 0.248, 0.0, 0.184, 0.095, 0.119, -0.55)
            14, 15, 16 -> {
                // Both pectorals pivot at the chest. The near one sweeps across the white belly.
                val angle = 0.605 + 0.17 * cos(stroke - 0.4)
                val u = cos(angle)
                val v = sin(angle)
                if (slot == 16) return storyPart(ridge, 0.27 - 0.16 * u, -0.095 - 0.28 * v, -0.385,
                    0.48, 0.105, 0.14, angle + 0.26, -0.38)
                val tip = slot == 15
                val reach = if (tip) 0.452 else 0.201
                return storyPart(if (tip) ice else ridge, 0.255 - reach * u, -0.061 - reach * v,
                    0.32 + 0.31 * reach, if (tip) 0.170 else 0.441, if (tip) 0.077 else 0.148,
                    if (tip) 0.082 else 0.117, angle, 0.3)
            }
            23, 24, 25 -> return storyPart(ice, 0.505 + 0.135 * (slot - 23), -0.226, 0.232,
                0.026, 0.106, 0.022, -0.41)
        }

        // Carry the second joint and the split tail on the first joint, with a delayed downstroke.
        val root = 0.19 + 0.23 * sin(stroke - 0.8)
        val bend = 0.34 + 0.42 * sin(stroke - 1.52)
        val jointX = -0.56 - 0.248 * cos(root)
        val jointY = 0.061 + 0.248 * sin(root)
        val forkX = jointX - 0.213 * cos(bend)
        val forkY = jointY + 0.213 * sin(bend)
        if (slot == 17) return storyPart(blue, (jointX - 0.56) / 2, (jointY + 0.061) / 2, 0.0,
            0.334, 0.227, 0.315, -root)
        if (slot == 18) return storyPart(ridge, (jointX + forkX) / 2, (jointY + forkY) / 2, 0.0,
            0.291, 0.137, 0.201, -bend)
        val side = if (slot < 21) 1.0 else -1.0
        val tip = slot % 2 == 0
        val sweep = 0.27 + 0.25 * sin(stroke - 2.15) + side * 0.77
        val arm = if (tip) 0.226 else 0.132
        val blade = if (tip) 0.093 else 0.0
        val angle = if (tip) sweep - side * 0.30 else sweep
        return storyPart(if (tip) ice else blue, forkX - arm * cos(sweep) - blade * cos(angle),
            forkY + arm * sin(sweep) + blade * sin(angle), -side * (arm + blade) * 0.71,
            if (tip) 0.217 else 0.374, if (tip) 0.083 else 0.157, if (tip) 0.080 else 0.128, -angle, -side * 0.616)
    }

    // The last four stars close the bowl of the Dipper. The calf carries just its three-star handle.
    private val stars = arrayOf(-0.299 to 0.134, -0.171 to 0.205, -0.023 to 0.181, 0.086 to 0.102,
        0.159 to 0.041, 0.377 to 0.074, 0.398 to 0.216)

    private fun star(i: Int, cycle: Double, calf: Boolean = false): AuroraMiniaturePart {
        val (x, y) = stars[i]
        val size = (if (calf) 0.066 else 0.045) + 0.009 * sin(3 * cycle - i * 0.92)
        return storyPart(if (i % 3 == 0) Material.GOLD_BLOCK else Material.SEA_LANTERN,
            x, y, 0.335, size, size, 0.031, PI / 4)
    }

    private fun constellation(slot: Int, cycle: Double): AuroraMiniaturePart {
        if (slot < 7) return star(slot, cycle)
        if (slot >= 14) {
            val (x, y) = stars[if (slot == 14) 0 else 6]
            return storyPart(Material.OCHRE_FROGLIGHT, x, y, 0.339, 0.018, 0.107 + 0.024 * sin(3 * cycle), 0.022)
        }
        val i = slot - 7
        val (x, y) = stars[i]
        val (xx, yy) = stars[if (i == 6) 3 else i + 1]
        return storyPart(Material.LIGHT_BLUE_CONCRETE, (x + xx) / 2, (y + yy) / 2, 0.316,
            hypot(xx - x, yy - y), 0.013, 0.014, atan2(yy - y, xx - x))
    }

    private fun fountain(slot: Int, t: Double): AuroraMiniaturePart {
        val lift = storyBeat(t, 0.332, 0.397) - storyBeat(t, 0.569, 0.638)
        val height = 0.144 * lift
        if (slot < 2) {
            val core = slot == 0
            return storyPart(if (core) Material.SEA_LANTERN else Material.LIGHT_BLUE_WOOL,
                0.519, 0.344 + height / 2, if (core) 0.037 else 0.0,
                (if (core) 0.026 else 0.066) * lift, height, 0.059 * lift)
        }
        // Three staggered parabolic fans. Each leading star splits into two rays at its apex.
        val arm = (slot - 2) / 5 - 1
        val ray = (slot - 2) % 5
        val rank = minOf(ray, 3)
        val delay = 0.013 * (arm + 1)
        val fly = storyBeat(t - delay, 0.364, 0.521)
        val fall = storyBeat(t - delay, 0.545, 0.719)
        val age = fly * (rank + 1) / 4.0 + fall * (1.0 - rank * 0.18)
        val show = storyBeat(t - delay, 0.363 + 0.010 * rank, 0.411 + 0.010 * rank) *
            (1 - storyBeat(t - delay, 0.585 + 0.020 * rank, 0.662 + 0.020 * rank))
        val x = 0.519 + (0.454 * arm + 0.039) * age
        val y = 0.488 + (if (arm == 0) 0.228 else 0.167) * age * (2.43 - 1.45 * age) - 0.225 * fall
        val size = show * (0.043 + 0.009 * cos(TURN * 5 * t + rank + arm))
        val leading = ray >= 3
        val material = if (leading) Material.OCHRE_FROGLIGHT else if (ray == 1) Material.GOLD_BLOCK else Material.SEA_LANTERN
        return storyPart(material, x, y, 0.015 + 0.022 * arm + 0.007 * ray,
            if (leading) size * (if (ray == 3) 2.26 else 0.64) else size,
            if (leading) size * (if (ray == 4) 2.78 else 0.64) else size, size,
            if (leading) 0.13 * sin(TURN * 3 * t + arm) else PI / 4)
    }
}

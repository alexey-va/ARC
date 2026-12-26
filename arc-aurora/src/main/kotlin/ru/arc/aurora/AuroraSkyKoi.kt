package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A kohaku leads two smaller koi around a shallow oval. The gold one breaches on the far pass. */
internal object AuroraSkyKoi : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val PARTS = 27
    private const val DROPS = 7
    private const val LANDING = 0.750

    private data class Koi(val size: Double, val lag: Double, val lane: Double, val strokes: Int,
        val skin: Material, val spot: Material, val fin: Material, val rim: Material)

    private val school = listOf(
        Koi(1.0, 0.0, -0.09, 10, Material.SNOW_BLOCK, Material.RED_CONCRETE, Material.WHITE_WOOL, Material.ORANGE_CONCRETE),
        Koi(0.65, 1.05, 0.456, 12, Material.YELLOW_CONCRETE, Material.ORANGE_CONCRETE, Material.WHITE_WOOL, Material.GOLD_BLOCK),
        Koi(0.54, 1.66, -0.675, 13, Material.BLACKSTONE, Material.GOLD_BLOCK, Material.ORANGE_CONCRETE, Material.YELLOW_CONCRETE),
    )

    override fun partCount(shape: AuroraShape) = school.size * PARTS + DROPS

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val fish = index / PARTS
        if (fish == school.size) return splash(index % PARTS, t)
        val koi = school[fish]
        val slot = index % PARTS
        val phase = TURN * t - koi.lag
        val stroke = TURN * koi.strokes * t - koi.lag
        val flight = if (fish == 1) ((t - 0.584) / (LANDING - 0.584)).coerceIn(0.0, 1.0) else 0.0
        val rise = sin(PI * flight)
        val x = 1.04 * sin(phase)
        val y = koi.lane + 0.048 * sin(phase * 2.0) + 0.029 * sin(phase * 3.0) + 0.256 * rise * rise
        val z = 0.30 * cos(phase)
        val tilt = 0.115 * cos(phase * 2.0) + 0.04 * cos(stroke) + 0.55 * sin(TURN * flight)
        val bank = 0.21 * sin(phase) + 0.10 * cos(stroke)
        val size = koi.size.toFloat()

        // Each joint follows the previous one through the turn, with a stroke travelling towards the fork.
        fun facing(angle: Double, sweep: Double, incline: Double) =
            Quaternionf().rotationY((atan2(0.50 * sin(angle), cos(angle)) + sweep).toFloat())
                .rotateZ(incline.toFloat()).rotateX(bank.toFloat())

        var pose = facing(phase, 0.055 * sin(stroke), tilt)
        val pivot = Vector3f()
        fun piece(material: Material, dx: Double, dy: Double, dz: Double, w: Double, h: Double, d: Double,
            roll: Double = 0.0, yaw: Double = 0.0, pitch: Double = 0.0): AuroraMiniaturePart {
            val p = pose.transform(Vector3f(dx.toFloat(), dy.toFloat(), dz.toFloat())).add(pivot).mul(size)
            val rotation = Quaternionf(pose).rotateZ(roll.toFloat()).rotateY(yaw.toFloat()).rotateX(pitch.toFloat())
            return AuroraMiniaturePart(material, AuroraOffset(x + p.x, y + p.y, z + p.z), rotation,
                Vector3f(w.toFloat(), h.toFloat(), d.toFloat()).mul(size))
        }

        val side = if (slot % 2 == 0) 1.0 else -1.0
        when (slot) {
            0 -> return piece(koi.skin, 0.047, 0.0, 0.0, 0.43, 0.354, 0.310)
            1 -> return piece(koi.skin, 0.325, -0.005, 0.0, 0.25, 0.285, 0.277)
            2 -> return piece(koi.skin, 0.459, -0.038, 0.0, 0.15, 0.18, 0.214)
            3 -> return piece(koi.fin, 0.101, -0.151, 0.0, 0.358, 0.084, 0.257)
            // Stepped lacquer patches wrap across both flanks and the crest.
            4 -> return piece(koi.spot, 0.337, 0.116, 0.0, 0.198, 0.090, 0.282)
            5 -> return piece(koi.spot, 0.020, 0.094, 0.0, 0.212, 0.181, 0.320)
            6 -> return piece(koi.spot, -0.065, 0.002, 0.0, 0.128, 0.134, 0.328)
            7 -> return piece(Material.GOLD_BLOCK, 0.380, 0.022, 0.0, 0.096, 0.096, 0.286)
            8 -> return piece(Material.BLACK_CONCRETE, 0.385, 0.025, 0.0, 0.072, 0.075, 0.301)
            9 -> return piece(Material.SNOW_BLOCK, 0.402, 0.042, 0.0, 0.026, 0.027, 0.308)
            10 -> return piece(Material.RED_TERRACOTTA, 0.519, -0.064, 0.0, 0.064, 0.029, 0.219)
            11, 12 -> return piece(koi.rim, 0.478, -0.132, side * 0.123, 0.154, 0.024, 0.024,
                roll = 0.65 + 0.10 * sin(stroke), yaw = side * 0.51)
            13 -> return piece(koi.fin, -0.011, 0.204, 0.0, 0.274, 0.090, 0.062, roll = 0.28)
            14, 15 -> return piece(koi.fin, 0.098, -0.133, side * 0.203, 0.257, 0.082, 0.132,
                roll = 0.46 + 0.18 * cos(stroke), yaw = side * (0.66 + 0.20 * sin(stroke)))
            16, 17 -> return piece(koi.rim, -0.005, -0.192, side * 0.262, 0.112, 0.065, 0.125,
                roll = 0.46 + 0.18 * cos(stroke), yaw = side * (0.66 + 0.20 * sin(stroke)))
        }

        pose.transform(pivot.set(-0.15f, 0f, 0f))
        pose = facing(phase - 0.37 * koi.size, 0.26 * sin(stroke - 1.15), tilt * 0.82)
        when (slot) {
            18 -> return piece(koi.skin, -0.087, 0.005, 0.0, 0.255, 0.245, 0.226)
            19 -> return piece(koi.spot, -0.142, 0.074, 0.0, 0.119, 0.118, 0.232)
            20 -> return piece(koi.skin, -0.230, 0.010, 0.0, 0.164, 0.132, 0.138)
            21 -> return piece(koi.fin, -0.141, -0.132, 0.0, 0.143, 0.068, 0.076, roll = 0.5)
            26 -> return piece(koi.fin, -0.070, 0.144, 0.0, 0.196, 0.064, 0.051, roll = 0.27)
        }

        pivot.add(pose.transform(Vector3f(-0.279f, 0.010f, 0f)))
        pose = facing(phase - 0.81 * koi.size, 0.47 * sin(stroke - 2.24), tilt * 0.53 + 0.11 * sin(stroke - 1.8))
        val flare = 0.51 + 0.09 * cos(stroke - 2.24)
        val tip = slot >= 24
        val reach = if (tip) 0.306 else 0.138
        return piece(if (tip) koi.rim else koi.fin, -reach * cos(flare), side * reach * sin(flare), 0.0,
            if (tip) 0.138 else 0.322, if (tip) 0.085 else 0.116, if (tip) 0.041 else 0.060, roll = -side * flare)
    }

    private fun splash(drop: Int, t: Double): AuroraMiniaturePart {
        val age = ((t - LANDING + 0.013 - 0.004 * (drop % 3)) / 0.084).coerceIn(0.0, 1.0)
        val u = age * (1.0 - storyBeat(t, 0.84, 0.96))
        val fan = (drop - 3) / 3.0
        val size = (0.041 + 0.009 * (drop % 3)) * storyBeat(age, 0.0, 0.14) * (1.0 - storyBeat(age, 0.68, 1.0))
        val height = 0.24 + 0.075 * (drop % 3)
        return storyPart(if (drop % 2 == 0) Material.LIGHT_BLUE_CONCRETE else Material.BLUE_ICE,
            -0.71 + fan * 0.46 * u, 0.46 + 4.0 * height * u * (1.0 - u) - 0.075 * u, -0.25 + 0.11 * sin(drop * 2.4) * u,
            size, size * 1.5, size, roll = fan * (u - 0.5))
    }
}

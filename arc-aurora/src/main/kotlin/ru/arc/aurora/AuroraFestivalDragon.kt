package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A gilded sky dragon swims towards the viewer, with the wave travelling all the way to its tail. */
internal object AuroraFestivalDragon : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val LINKS = 20
    private const val BODY = 42
    private const val LEGS = BODY + 3 * LINKS
    private const val TAIL = LEGS + 16
    private const val CLOUDS = TAIL + 4

    override fun partCount(shape: AuroraShape) = CLOUDS + 12

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val phase = TURN * t
        return when {
            index < BODY -> head(index, phase)
            index < LEGS -> scale(index - BODY, phase)
            index < TAIL -> leg(index - LEGS, phase)
            index < CLOUDS -> plume(index - TAIL, phase)
            else -> cloud(index - CLOUDS, t)
        }
    }

    private fun spine(u: Double, phase: Double): AuroraOffset {
        val drift = phase - 3.0 * u
        val wave = 3.0 * phase - 10.0 * u + 0.32 * sin(drift)
        return AuroraOffset(
            0.735 - 1.88 * u + 0.073 * sin(drift) + 0.029 * cos(2 * phase - 5 * u),
            0.14 - 0.18 * u + (0.155 + 0.165 * sin(PI * u) + 0.061 * u) * sin(wave) + 0.056 * cos(drift),
            0.10 - 0.52 * u + 0.072 * sin(2 * phase - 7 * u),
        )
    }

    private fun AuroraOffset.move(dx: Double, dy: Double, dz: Double = 0.0) = AuroraOffset(x + dx, y + dy, z + dz)

    /** Local X joins the two anchors. The overlap closes the outside of each bend. */
    private fun link(material: Material, a: AuroraOffset, b: AuroraOffset, height: Double, depth: Double,
        overlap: Double = 0.012): AuroraMiniaturePart {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dz = b.z - a.z
        val flat = hypot(dx, dy)
        return storyPart(material, (a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2,
            hypot(flat, dz) + overlap, height, depth, atan2(dy, dx), atan2(-dz, flat))
    }

    private fun scale(slot: Int, phase: Double): AuroraMiniaturePart {
        val i = slot / 3
        val u = (i + 0.5) / LINKS
        val a = spine((i + 1.0) / LINKS, phase)
        val b = spine(i.toDouble() / LINKS, phase)
        val girth = 0.216 - 0.148 * u * u
        if (slot % 3 == 0) return link(if (i % 4 == 2) Material.RED_WOOL else Material.RED_CONCRETE,
            a, b, girth, girth * 0.97, girth * 0.28)
        val angle = atan2(b.y - a.y, b.x - a.x)
        val nx = -sin(angle) * girth
        val ny = cos(angle) * girth
        if (slot % 3 == 1) return link(if (i % 2 == 0) Material.GOLD_BLOCK else Material.YELLOW_CONCRETE,
            a.move(-0.43 * nx, -0.43 * ny), b.move(-0.43 * nx, -0.43 * ny), 0.28 * girth, 0.99 * girth, 0.26 * girth)
        val flick = 0.14 * sin(6 * phase - 15 * u)
        return storyPart(if (i % 3 == 0) Material.GOLD_BLOCK else Material.ORANGE_CONCRETE,
            (a.x + b.x) / 2 + 0.59 * nx, (a.y + b.y) / 2 + 0.59 * ny, (a.z + b.z) / 2,
            girth * 0.36, girth * 0.65, girth * 0.43, angle + 0.53 + flick)
    }

    private fun head(slot: Int, phase: Double): AuroraMiniaturePart {
        val neck = spine(0.0, phase)
        val roar = storyBeat(cos(2 * phase - 2.0), 0.56, 1.0)
        val blink = 1.0 - 0.92 * storyBeat(cos(3 * phase - 0.65), 0.94, 0.996)
        val facing = Quaternionf().rotationY((-0.33 + 0.16 * sin(2 * phase)).toFloat())
            .rotateZ((0.16 * cos(3 * phase) + 0.16 * roar).toFloat()).rotateX((0.06 * sin(phase)).toFloat())
        val local = face(slot, phase, roar, blink)
        val p = local.center
        val v = facing.transform(Vector3f(p.x.toFloat(), p.y.toFloat(), p.z.toFloat()))
        return local.copy(center = neck.move(v.x.toDouble(), v.y.toDouble(), v.z.toDouble()),
            rotation = facing.mul(local.rotation))
    }

    private fun face(slot: Int, phase: Double, roar: Double, blink: Double): AuroraMiniaturePart {
        val side = if (slot % 2 == 0) 1.0 else -1.0
        val gold = Material.GOLD_BLOCK
        val ivory = Material.BONE_BLOCK
        val fire = Material.ORANGE_CONCRETE
        when (slot) {
            0 -> return storyPart(Material.RED_CONCRETE, 0.050, 0.032, 0.0, 0.333, 0.310, 0.344)
            1 -> return storyPart(Material.RED_WOOL, 0.283, 0.023, 0.0, 0.244, 0.151, 0.237)
            2 -> return storyPart(gold, 0.414, 0.043, 0.0, 0.117, 0.143, 0.265)
            3, 4 -> return storyPart(Material.BLACKSTONE, 0.468, 0.072, side * 0.076, 0.029, 0.043, 0.054)
            5 -> return storyPart(gold, 0.137, 0.070, 0.0, 0.139, 0.123, 0.357)
            6 -> return storyPart(Material.SNOW_BLOCK, 0.145, 0.068, 0.0, 0.114, 0.098 * blink, 0.369)
            7 -> return storyPart(Material.CYAN_CONCRETE, 0.165, 0.068, 0.0, 0.073, 0.087 * blink, 0.380)
            8 -> return storyPart(Material.BLACK_CONCRETE, 0.176, 0.069, 0.0, 0.045, 0.077 * blink, 0.390)
            9 -> return storyPart(gold, 0.109, 0.149 + 0.015 * roar, 0.0, 0.244, 0.052, 0.402, -0.29)
            13, 14 -> return storyPart(ivory, 0.342, -0.076, side * 0.101, 0.041, 0.100, 0.038, -0.22)
            18, 19 -> return storyPart(gold, -0.020, 0.241, side * 0.102, 0.070, 0.193, 0.066, 0.48)
            20, 21 -> return storyPart(gold, -0.157, 0.346, side * 0.126, 0.246, 0.050, 0.053, -0.36, side * 0.19)
            22, 23 -> return storyPart(ivory, -0.263, 0.423, side * 0.149, 0.048, 0.128, 0.043, 0.30)
            24, 25 -> return storyPart(ivory, -0.102, 0.390, side * 0.118, 0.042, 0.145, 0.040, -0.22)
        }
        if (slot in 10..17) {
            // The jaw, tongue and three streamers share one moving hinge.
            val open = 0.085 + 0.32 * roar + 0.041 * sin(5 * phase)
            val jaw = when (slot) {
                10 -> storyPart(Material.NETHER_WART_BLOCK, 0.124, 0.019, 0.0, 0.270, 0.066, 0.187)
                11 -> storyPart(gold, 0.131, -0.025, 0.0, 0.317, 0.061, 0.213)
                12 -> storyPart(Material.PINK_TERRACOTTA, 0.219, 0.051, 0.0, 0.138, 0.023, 0.115)
                15, 16 -> storyPart(fire, 0.129, -0.111, side * 0.066, 0.082, 0.214, 0.067, -0.69 + 0.11 * sin(5 * phase))
                else -> storyPart(gold, 0.066, -0.170, 0.0, 0.057, 0.311, 0.062, -0.63 + 0.13 * cos(5 * phase))
            }
            val p = jaw.center
            return jaw.copy(center = AuroraOffset(0.144 + p.x * cos(open) + p.y * sin(open),
                -0.082 - p.x * sin(open) + p.y * cos(open), p.z), rotation = jaw.rotation.rotateLocalZ(-open.toFloat()))
        }
        if (slot < 34) {
            val tuft = (slot - 26) / 2
            val sweep = -0.74 + 0.48 * tuft + 0.11 * sin(5 * phase - tuft)
            return storyPart(if (tuft % 2 == 0) fire else gold, -0.071 - 0.075 * cos(sweep),
                0.034 - 0.187 * sin(sweep), side * 0.143, 0.259, 0.090, 0.090, sweep, side * 0.19)
        }

        // Two long ivory whiskers curl in opposite directions and ripple from snout to tip.
        val strand = (slot - 34) / 2
        fun whisker(joint: Int): AuroraOffset {
            val curl = joint * 0.77
            val wave = 0.014 * joint * sin(5 * phase - 0.82 * joint + side)
            return AuroraOffset(0.411 + 0.173 * sin(curl) + wave, 0.016 - side * (0.130 * (1.0 - cos(curl)) + wave),
                side * (0.125 + 0.033 * joint))
        }
        val width = 0.027 - 0.003 * strand
        return link(ivory, whisker(strand), whisker(strand + 1), width, width)
    }

    private fun leg(slot: Int, phase: Double): AuroraMiniaturePart {
        val front = slot < 8
        val side = if (slot % 8 < 4) 1.0 else -1.0
        val stride = sin(4 * phase + if (front) 0.0 else 1.9) * side
        val root = spine(if (front) 0.19 else 0.62, phase).move(0.0, -0.035, side * 0.040)
        val elbow = root.move(-0.089 + 0.059 * stride, -0.128, side * 0.105)
        val paw = elbow.move(0.081 + 0.072 * stride, -0.109 + 0.034 * stride, side * 0.048)
        return when (slot % 4) {
            0 -> link(Material.RED_CONCRETE, root, elbow, 0.097, 0.091, 0.053)
            1 -> link(Material.ORANGE_CONCRETE, elbow, paw, 0.071, 0.075, 0.041)
            else -> {
                val toe = if (slot % 4 == 2) 1.0 else -1.0
                link(Material.GOLD_BLOCK, paw, paw.move(0.083 + 0.024 * toe, -0.056 + 0.041 * toe, toe * 0.020), 0.037, 0.036)
            }
        }
    }

    private fun plume(slot: Int, phase: Double): AuroraMiniaturePart {
        val root = spine(1.0, phase)
        val angle = 0.70 * cos(3 * phase - 10.0) + 0.18 * sin(5 * phase)
        val spread = angle + (slot - 1) * 0.49
        val tip = root.move(-0.170 * cos(angle), -0.170 * sin(angle), -0.043)
        if (slot == 3) return link(Material.GOLD_BLOCK, tip, tip.move(-0.091 * cos(angle), -0.091 * sin(angle), -0.040), 0.048, 0.044)
        if (slot == 1) return link(Material.ORANGE_CONCRETE, root, tip, 0.090, 0.087, 0.036)
        return link(Material.RED_WOOL, root, root.move(-0.157 * cos(spread), -0.157 * sin(spread), -0.035), 0.054, 0.053)
    }

    private fun cloud(index: Int, t: Double): AuroraMiniaturePart {
        val lane = index / 4
        val age = (t * (if (lane == 1) 3 else 2) + 0.21 + lane * 0.32) % 1.0
        val scale = storyBeat(age, 0.01, 0.14) * (1.0 - storyBeat(age, 0.80, 0.93))
        val travel = age.coerceAtMost(0.93) * (1.0 - storyBeat(age, 0.94, 0.99))
        val x = 1.26 - 2.71 * travel
        val y = (when (lane) { 0 -> 0.58; 1 -> -0.35; else -> -0.65 }) + 0.076 * sin(TURN * age)
        val z = if (lane == 1) 0.52 else -0.54
        fun puff(m: Material, dx: Double, dy: Double, w: Double, h: Double, d: Double) =
            storyPart(m, x + dx * scale, y + dy * scale, z, w * scale, h * scale, d * scale, cyclePhase = age)
        return when (index % 4) {
            0 -> puff(Material.WHITE_WOOL, 0.0, 0.0, 0.54, 0.088, 0.187)
            1 -> puff(Material.SNOW_BLOCK, 0.053, 0.063, 0.217, 0.117, 0.205)
            2 -> puff(Material.SNOW_BLOCK, -0.094, 0.043, 0.152, 0.081, 0.190)
            else -> puff(Material.LIGHT_BLUE_WOOL, 0.020, -0.050, 0.341, 0.044, 0.154)
        }
    }
}

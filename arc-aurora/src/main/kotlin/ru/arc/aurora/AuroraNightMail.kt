package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Two escorts watch the sleepy lead owl lose a letter, dive after it and climb back into formation. */
internal object AuroraNightMail : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val OWL = 36
    private const val RELEASE = 0.22
    private const val CATCH = 0.52

    private val collars = listOf(Material.CYAN_CONCRETE, Material.BLUE_CONCRETE, Material.PURPLE_CONCRETE)
    private val stars = listOf(-1.32 to -0.40, -0.94 to -0.67, -0.70 to 0.785,
        0.16 to 0.745, 0.60 to 0.826, 0.89 to -0.48, 1.36 to -0.26)

    override fun partCount(shape: AuroraShape) = collars.size * OWL + 5 + stars.size

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val bird = index / OWL
        val slot = index % OWL
        val cycle = TURN * t
        if (bird == collars.size) return sky(slot, cycle)

        val lead = bird == 0
        val lane = if (bird == 1) -1.0 else 1.0
        val stroke = (14 + bird) * cycle + bird * 2.26
        val chase = storyBeat(t, 0.35, 0.54) - storyBeat(t, 0.57, 0.78)
        val tuck = if (lead) storyBeat(t, 0.34, 0.41) - storyBeat(t, 0.46, 0.53) else 0.0
        val startle = if (lead) storyBeat(t, 0.24, 0.29) - storyBeat(t, 0.33, 0.39) else 0.0
        val watch = t - 0.026 * bird
        val look = storyBeat(watch, 0.25, 0.31) - storyBeat(watch, 0.51, 0.56)
        val climb = storyBeat(t, 0.09, 0.22) - storyBeat(t, 0.78, 0.93)
        val bob = -0.021 * sin(stroke - 0.55)
        val x = if (lead) -0.085 * sin(cycle) + 0.395 * chase else
            lane * (1.016 + 0.061 * sin(cycle + bird) + 0.043 * look)
        val y = if (lead) -0.06 + 0.238 * climb + 0.08 * startle - 0.603 * chase + bob else
            0.315 + 0.094 * sin(2 * cycle + bird * 2.3) + 0.081 * climb - 0.135 * chase + bob
        val z = if (lead) 0.115 + 0.14 * chase else -0.18 + 0.087 * sin(cycle + bird)
        val bank = if (lead) 0.07 * sin(2 * cycle) - 0.39 * tuck +
            0.22 * (storyBeat(t, 0.51, 0.57) - storyBeat(t, 0.64, 0.75)) else
            lane * (0.105 + 0.18 * look) + 0.075 * sin(cycle + bird)
        val size = when (bird) {
            0 -> 1.0
            1 -> 0.67
            else -> 0.62
        }
        val face = Quaternionf().rotationZ(bank.toFloat())
        val pivot = Vector3f()
        val side = if (slot % 2 == 0) 1.0 else -1.0
        val piece = when (slot) {
            0 -> storyPart(Material.WHITE_CONCRETE, 0.0, -0.104, -0.023, 0.326, 0.251, 0.255)
            1 -> storyPart(Material.SNOW_BLOCK, 0.0, -0.143, 0.044, 0.256, 0.20, 0.158)
            2 -> storyPart(collars[bird], 0.0, -0.060, 0.014, 0.348, 0.054, 0.277)
            3, 4 -> storyPart(Material.ORANGE_CONCRETE, side * (0.084 + 0.035 * look), -0.237, 0.116, 0.056, 0.063, 0.076)
            5, 6 -> storyPart(Material.WHITE_CONCRETE, side * 0.042, -0.135, 0.124, 0.053, 0.025, 0.012, side * 0.5)
            in 7..20 -> {
                face.transform(pivot.set(0f, 0.084f, 0.030f))
                face.rotateZ((0.115 * sin(2 * cycle + bird) + 0.21 * startle).toFloat())
                    .rotateX((0.32 * look).toFloat())
                if (!lead) face.rotateY((-lane * (0.15 + 0.22 * look)).toFloat())
                head(slot, side, t - bird * 0.14, look, startle, if (lead) 1.0 else -lane)
            }
            in 21..30 -> wing((slot - 21) / 2, side, stroke, tuck)
            else -> {
                face.transform(pivot.set(0f, -0.232f, 0.110f))
                if (lead && t in RELEASE..CATCH) {
                    // Blend both ends into the moving talons, so the very same five pieces leave and return.
                    val fall = (t - RELEASE) / (CATCH - RELEASE)
                    val loose = storyBeat(t, RELEASE, 0.244) - storyBeat(t, 0.47, CATCH)
                    val flutter = 1.39 * TURN * fall
                    val drift = -0.08 + 0.45 * fall + 0.337 * sin(flutter) * sin(PI * fall)
                    val drop = -0.055 - 0.59 * fall - 0.033 * sin(2 * flutter)
                    pivot.lerp(Vector3f((drift - x).toFloat(), (drop - y).toFloat(), 0.12f), loose.toFloat())
                    face.rotateZ((loose * (0.49 * cos(flutter) - bank)).toFloat())
                        .rotateY((loose * 0.46 * sin(2 * flutter)).toFloat())
                }
                letter(slot)
            }
        }
        val p = piece.center
        val offset = face.transform(Vector3f(p.x.toFloat(), p.y.toFloat(), p.z.toFloat())).add(pivot).mul(size.toFloat())
        return AuroraMiniaturePart(piece.material, AuroraOffset(x + offset.x, y + offset.y, z + offset.z),
            face.mul(piece.rotation), piece.scale.mul(size.toFloat()))
    }

    private fun head(slot: Int, side: Double, t: Double, look: Double, startle: Double, gazeSide: Double): AuroraMiniaturePart {
        val blink = storyBeat(t, 0.17, 0.19) - storyBeat(t, 0.22, 0.24) +
            storyBeat(t, 0.56, 0.58) - storyBeat(t, 0.594, 0.614)
        val eye = 1.0 - 0.92 * blink + 0.16 * startle
        val iris = side * 0.101
        val pupil = iris - side * 0.006 + 0.01 * look * gazeSide
        val gaze = 0.012 - 0.018 * look
        return when (slot) {
            7 -> storyPart(Material.WHITE_CONCRETE, 0.0, 0.0, 0.0, 0.419, 0.252, 0.243)
            8, 9 -> storyPart(Material.SNOW_BLOCK, side * 0.153, 0.119, -0.002, 0.085, 0.125, 0.153, -side * 0.42)
            10, 11 -> storyPart(Material.SNOW_BLOCK, iris, 0.0, 0.114, 0.192, 0.209, 0.057, -side * 0.14)
            12, 13 -> storyPart(Material.YELLOW_CONCRETE, iris, 0.012, 0.146, 0.129, 0.138 * eye, 0.022)
            14, 15 -> storyPart(Material.BLACK_CONCRETE, pupil, gaze, 0.160, 0.091, 0.104 * eye, 0.021)
            16, 17 -> storyPart(Material.SNOW_BLOCK, pupil - 0.019, gaze + 0.023 * eye, 0.173,
                0.036 * eye, 0.036 * eye, 0.011 * eye)
            18 -> storyPart(Material.ORANGE_CONCRETE, 0.0, -0.047, 0.150, 0.063, 0.063, 0.069, PI / 4)
            else -> storyPart(Material.PINK_WOOL, side * 0.144, -0.068, 0.145, 0.053, 0.022, 0.014)
        }
    }

    // The primaries trail the wrist. Their leading edges overlap, leaving stepped tips on the downstroke.
    private fun wing(slot: Int, side: Double, stroke: Double, tuck: Double): AuroraMiniaturePart {
        val power = 1.0 - 0.79 * tuck
        val lift = 0.21 + 0.71 * sin(stroke) * power + 0.78 * tuck
        val reach = 0.215 * cos(lift)
        val rise = 0.215 * sin(lift)
        if (slot == 0) return storyPart(Material.WHITE_WOOL, side * (0.13 + reach / 2), -0.055 + rise / 2,
            -0.048, 0.257, 0.165, 0.18, side * lift)
        val primary = slot - 1
        val length = 0.291 - 0.044 * primary
        val angle = 0.13 + 0.82 * sin(stroke - 0.75) * power - 0.18 * primary + 0.93 * tuck
        val u = 0.5 * length - 0.029
        val v = 0.054 - 0.046 * primary
        val feather = when (primary) {
            0, 2 -> Material.SNOW_BLOCK
            1 -> Material.WHITE_WOOL
            else -> Material.WHITE_CONCRETE
        }
        return storyPart(feather, side * (0.13 + reach + u * cos(angle) - v * sin(angle)),
            -0.055 + rise + u * sin(angle) + v * cos(angle), -0.058 - 0.018 * primary,
            length, 0.075, 0.138, side * angle)
    }

    // Local origin is the centre of the envelope's upper edge, directly between the talons.
    private fun letter(slot: Int) = when (slot) {
        31 -> storyPart(Material.SMOOTH_SANDSTONE, 0.0, -0.107, 0.0, 0.331, 0.214, 0.042)
        32, 33 -> {
            val side = if (slot == 32) 1.0 else -1.0
            storyPart(Material.BROWN_CONCRETE, side * 0.080, -0.063, 0.022, 0.194, 0.016, 0.013, side * 0.571)
        }
        34 -> storyPart(Material.RED_CONCRETE, 0.0, -0.116, 0.039, 0.071, 0.071, 0.029, PI / 4)
        else -> storyPart(Material.RED_WOOL, -0.009, -0.105, 0.057, 0.031, 0.031, 0.015, PI / 4)
    }

    private fun sky(slot: Int, cycle: Double): AuroraMiniaturePart {
        if (slot >= 5) {
            val (x, y) = stars[slot - 5]
            val size = 0.045 + 0.016 * sin(3 * cycle + 2.4 * slot)
            return storyPart(if (slot % 2 == 0) Material.SEA_LANTERN else Material.GOLD_BLOCK,
                x, y, -0.49, size, size, size, PI / 4)
        }
        val side = if (slot % 2 == 0) 1.0 else -1.0
        return when (slot) {
            0 -> storyPart(Material.OCHRE_FROGLIGHT, -0.507, 0.775, -0.48, 0.091, 0.179, 0.084)
            1, 2 -> storyPart(Material.OCHRE_FROGLIGHT, -0.449, 0.775 + side * 0.103, -0.48, 0.106, 0.079, 0.080)
            else -> storyPart(Material.OCHRE_FROGLIGHT, -0.372, 0.775 + side * 0.139, -0.48, 0.121, 0.042, 0.076)
        }
    }
}

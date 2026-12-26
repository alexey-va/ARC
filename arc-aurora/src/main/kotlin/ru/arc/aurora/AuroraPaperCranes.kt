package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A gilded crane leads three pairs. The last pair joins the V last and peels away first. */
internal object AuroraPaperCranes : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val PARTS_PER_CRANE = 14

    private data class Crane(
        val paper: Material, val underside: Material, val crease: Material,
        val looseX: Double, val looseY: Double, val size: Double, val phase: Double,
    )

    private val flock = listOf(
        Crane(Material.YELLOW_CONCRETE, Material.ORANGE_CONCRETE, Material.SMOOTH_SANDSTONE, -0.04, 0.02, 1.15, 0.0),
        Crane(Material.PINK_CONCRETE, Material.MAGENTA_CONCRETE, Material.SNOW_BLOCK, -0.49, 0.51, 0.84, 1.2),
        Crane(Material.LIGHT_BLUE_CONCRETE, Material.CYAN_CONCRETE, Material.SNOW_BLOCK, 0.53, 0.44, 0.84, 2.0),
        Crane(Material.LIGHT_BLUE_WOOL, Material.BLUE_CONCRETE, Material.WHITE_WOOL, -1.17, -0.58, 0.75, -2.98),
        Crane(Material.ORANGE_WOOL, Material.RED_CONCRETE, Material.YELLOW_WOOL, 1.19, -0.43, 0.75, -2.18),
        Crane(Material.MAGENTA_WOOL, Material.PURPLE_CONCRETE, Material.PINK_WOOL, -1.23, 0.10, 0.68, -1.08),
        Crane(Material.LIME_WOOL, Material.GREEN_CONCRETE, Material.SMOOTH_SANDSTONE, 1.23, 0.34, 0.68, -0.18),
    )

    override fun partCount(shape: AuroraShape) = flock.size * PARTS_PER_CRANE

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val bird = index / PARTS_PER_CRANE
        val slot = index % PARTS_PER_CRANE
        val crane = flock[bird]
        val rank = (bird + 1) / 2
        val side = if (bird % 2 == 0) 1.0 else -1.0
        val delay = 0.032 * rank
        val joined = storyBeat(t, 0.04 + delay, 0.33 + delay) - storyBeat(t, 0.69 - delay, 0.96 - delay)
        val loose = 1.0 - joined
        val cycle = TURN * t
        val glide = cycle + crane.phase
        val stroke = 7.0 * cycle + crane.phase - joined * (crane.phase + 0.63 * rank)
        val formationX = if (rank == 0) -0.05 else side * (0.11 + 0.38 * rank)
        val x = crane.looseX * loose + formationX * joined + 0.047 * sin(cycle - 0.22 * rank) +
            0.034 * loose * sin(glide)
        val y = crane.looseY * loose + (-0.56 + 0.347 * rank) * joined + 0.038 * sin(cycle * 2.0) +
            0.089 * loose * cos(glide) - 0.024 * sin(stroke - 0.6)
        val z = (0.18 - 0.14 * rank) * joined + 0.22 * loose * sin(glide) - 0.055 * cos(cycle)
        val pose = Quaternionf().rotateZ((0.06 + 0.14 * loose * sin(glide) + 0.035 * cos(stroke)).toFloat())
            .rotateY((-0.53 + 0.12 * loose * cos(glide)).toFloat()).rotateX(0.54f)

        // The wing's paper and its diagonal folded edge rotate together about the body's long axis.
        val piece = when (slot) {
            0 -> storyPart(crane.underside, 0.0, -0.013, 0.0, 0.209, 0.080, 0.105, -0.18)
            1 -> storyPart(crane.paper, 0.0, 0.004, 0.0, 0.200, 0.080, 0.099, 0.31)
            2 -> storyPart(crane.paper, 0.158, 0.092, 0.0, 0.256, 0.043, 0.039, 0.947)
            3 -> storyPart(crane.paper, 0.271, 0.168, 0.0, 0.115, 0.033, 0.040, -0.67)
            4 -> storyPart(crane.underside, -0.141, 0.029, 0.0, 0.185, 0.055, 0.039, -0.62)
            5 -> storyPart(crane.paper, -0.235, 0.099, 0.0, 0.136, 0.033, 0.027, -0.62)
            else -> {
                val near = slot < 10
                val wing = if (near) 1.0 else -1.0
                pose.rotateX((-wing * (0.32 + 0.53 * sin(stroke))).toFloat())
                val strip = (slot - 6) % 4
                if (strip == 3) {
                    storyPart(if (near) crane.crease else crane.paper, -0.006, 0.010, wing * 0.182,
                        0.044, 0.024, 0.388, yaw = -wing * 0.51)
                } else {
                    val length = 0.306 - 0.095 * strip
                    storyPart(if (near) crane.paper else crane.underside,
                        -0.087 + 0.057 * strip, 0.003, wing * (0.009 + length / 2), 0.057, 0.020, length)
                }
            }
        }
        val p = piece.center
        val offset = pose.transform(Vector3f(p.x.toFloat(), p.y.toFloat(), p.z.toFloat())).mul(crane.size.toFloat())
        return AuroraMiniaturePart(piece.material, AuroraOffset(x + offset.x, y + offset.y, z + offset.z),
            pose.mul(piece.rotation), piece.scale.mul(crane.size.toFloat()))
    }
}

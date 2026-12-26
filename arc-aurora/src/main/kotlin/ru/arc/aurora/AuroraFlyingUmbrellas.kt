package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal object AuroraFlyingUmbrellas : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val PARTS = 22
    private const val DROPS = 32

    private data class Umbrella(
        val x: Double, val y: Double, val z: Double, val size: Double, val phase: Double,
        val cloth: Material, val stripe: Material,
    )

    private val umbrellas = listOf(
        Umbrella(.005, .324, .054, .978, .0, Material.RED_WOOL, Material.ORANGE_WOOL),
        Umbrella(-1.045, .573, -.130, .609, 2.73, Material.YELLOW_WOOL, Material.WHITE_WOOL),
        Umbrella(-.934, -.245, .173, .610, 4.26, Material.CYAN_WOOL, Material.LIGHT_BLUE_WOOL),
        Umbrella(1.047, .047, -.083, .708, 1.19, Material.PURPLE_WOOL, Material.PINK_WOOL),
    )

    override fun partCount(shape: AuroraShape) = umbrellas.size * PARTS + DROPS

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val gust = storyBeat(t, .346, .455) - storyBeat(t, .495, .608)
        if (index >= umbrellas.size * PARTS) return rain(index - umbrellas.size * PARTS, t, gust)
        val id = index / PARTS
        val slot = index % PARTS
        val umbrella = umbrellas[id]
        val cycle = TURN * t
        val orbit = cycle + umbrella.phase
        val sway = 2.0 * cycle + umbrella.phase
        val cx = umbrella.x + .062 * sin(cycle) + .027 * sin(sway) + .055 * gust
        val cy = umbrella.y + .091 * cos(sway) + .054 * sin(orbit) + .055 * gust
        val cz = umbrella.z + .052 * cos(orbit)
        val roll = .242 * sin(sway + .65) - .216 * gust
        val pose = Quaternionf().rotateZ(roll.toFloat()).rotateX((.224 + .082 * cos(orbit)).toFloat())
        val size = umbrella.size.toFloat()
        fun piece(material: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
            yaw: Double = 0.0, pitch: Double = 0.0, angle: Double = 0.0): AuroraMiniaturePart {
            val v = pose.transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat())).mul(size)
            val rotation = Quaternionf(pose).rotateY(yaw.toFloat()).rotateX(pitch.toFloat()).rotateZ(angle.toFloat())
            return AuroraMiniaturePart(material, AuroraOffset(cx + v.x, cy + v.y, cz + v.z), rotation,
                Vector3f(w.toFloat(), h.toFloat(), d.toFloat()).mul(size))
        }

        // The rim catches the wind before the crown inverts. The shaft stays in the same hand.
        if (slot < 16) {
            val panel = slot % 8
            val rim = slot >= 8
            val angle = panel * PI / 4 + umbrella.phase + (if (id % 2 == 0) 2 else -2) * cycle + .59 * gust
            val innerFlip = if (id == 0) storyBeat(t, .429, .472) - storyBeat(t, .661, .702) else 0.0
            val edgeFlip = if (id == 0) storyBeat(t, .393, .449) - storyBeat(t, .681, .727) else 0.0
            val shoulder = .091 - .201 * innerFlip
            val drop = if (rim) .183 - .376 * edgeFlip else shoulder
            val span = if (rim) .211 else .283
            val radius = if (rim) .3885 else .1415
            val height = if (rim) -shoulder - drop * .5 else -drop * .5
            val dark = panel % 2 == 0
            return piece(if (dark) umbrella.cloth else umbrella.stripe,
                radius * sin(angle), height, radius * cos(angle),
                if (rim) .413 else .239, if (dark) .046 else .041, hypot(span, drop) + .009,
                yaw = angle, pitch = atan2(drop, span))
        }
        return when (slot) {
            16 -> piece(Material.GOLD_BLOCK, 0.0, .045, 0.0, .063, .134, .063)
            17 -> piece(Material.IRON_BLOCK, 0.0, -.355, 0.0, .033, .746, .033)
            18 -> piece(Material.STRIPPED_OAK_WOOD, .032, -.752, 0.0, .055, .112, .055, angle = PI / 4)
            19 -> piece(Material.STRIPPED_OAK_WOOD, .102, -.784, 0.0, .096, .055, .055)
            20 -> piece(Material.STRIPPED_OAK_WOOD, .171, -.752, 0.0, .055, .112, .055, angle = -PI / 4)
            else -> piece(Material.GOLD_BLOCK, .203, -.684, 0.0, .055, .095, .055)
        }
    }

    private fun rain(i: Int, t: Double, gust: Double): AuroraMiniaturePart {
        val phase = (11 * t + .618034 * i) % 1.0
        val visible = storyBeat(phase, .128, .196) * (1.0 - storyBeat(phase, .805, .872))
        val fall = ((phase - .128) / .744).coerceIn(0.0, 1.0) * (1.0 - storyBeat(phase, .89, .99))
        val x = ((i * 13) % DROPS - 15.5) * .084 + (.139 + .213 * gust) * (fall - .5)
        val width = (.009 + .002 * (i % 3)) * visible
        return storyPart(if (i % 5 == 0) Material.SEA_LANTERN else Material.LIGHT_BLUE_STAINED_GLASS,
            x, .895 - 1.79 * fall, -.534 - .034 * (i % 4),
            width, (.087 + .021 * (i % 4)) * visible, width, .078 + .118 * gust, cyclePhase = phase)
    }
}

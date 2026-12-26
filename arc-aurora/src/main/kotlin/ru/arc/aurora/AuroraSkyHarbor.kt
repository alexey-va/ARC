package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A two-masted flagship and two smaller cutters ride the same gust at different depths. */
internal object AuroraSkyHarbor : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val MAIN = -0.188
    private const val FORE = 0.365

    private val flagship = rig(true, Material.RED_WOOL)
    private val port = rig(false, Material.CYAN_WOOL)
    private val starboard = rig(false, Material.ORANGE_WOOL)

    override fun partCount(shape: AuroraShape) = flagship.size + port.size + starboard.size

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val wind = TURN * t
        val lead = index < flagship.size
        val left = index < flagship.size + port.size
        val side = if (left) -1.0 else 1.0
        val wave = wind + when {
            lead -> 0.0
            left -> 1.90
            else -> -1.43
        }
        val piece = when {
            lead -> flagship[index](wave)
            left -> port[index - flagship.size](wave)
            else -> starboard[index - flagship.size - port.size](wave)
        }
        // The near ship crosses the sightline faster than the two behind it.
        val drift = sin(wind - 0.35)
        val swell = sin(3 * wave) + 0.42 * sin(2 * wave + 0.63)
        val x = if (lead) -0.025 + 0.141 * drift else side * 1.045 - 0.056 * drift + 0.032 * sin(2 * wave)
        val y = if (lead) -0.377 + 0.070 * swell else 0.245 + side * 0.044 + 0.058 * swell
        val z = when {
            lead -> 0.155 + 0.072 * cos(wave)
            left -> -0.338 + 0.067 * sin(wave)
            else -> -0.172 + 0.062 * cos(wave)
        }
        val size = when {
            lead -> 0.971 + 0.026 * cos(wave)
            left -> 0.422 + 0.016 * sin(wave)
            else -> 0.371 + 0.016 * cos(wave)
        }.toFloat()
        val heel = 0.070 * cos(3 * wave - 0.49) + 0.026 * sin(2 * wave)
        val heading = (if (lead) 0.154 else side * -0.28) + 0.116 * sin(wave + 0.83)
        val course = Quaternionf().rotateZ(heel.toFloat()).rotateY(heading.toFloat())
            .rotateX((0.090 + 0.062 * cos(2 * wave + 0.63)).toFloat())
        val c = piece.center
        val point = course.transform(Vector3f(c.x.toFloat(), c.y.toFloat(), c.z.toFloat())).mul(size)
        return AuroraMiniaturePart(piece.material, AuroraOffset(x + point.x, y + point.y, z + point.z),
            course.mul(piece.rotation), Vector3f(piece.scale).mul(size))
    }

    /** Fixed fittings and moving cloth share one stable slot list, built only once per vessel. */
    private fun rig(lead: Boolean, pennant: Material): List<(Double) -> AuroraMiniaturePart> = buildList {
        fun fixed(piece: AuroraMiniaturePart) { add { piece } }
        fun beam(material: Material, ax: Double, ay: Double, bx: Double, by: Double, width: Double, z: Double = 0.0) {
            fixed(storyPart(material, (ax + bx) / 2, (ay + by) / 2, z,
                hypot(bx - ax, by - ay) + 0.009, width, width, atan2(by - ay, bx - ax)))
        }

        // A stepped keel, a high stern and a long rising stem. The gunwale follows the sheer at both ends.
        fixed(storyPart(Material.DARK_OAK_PLANKS, -0.058, -0.320, 0.0, 0.883, 0.074, 0.197))
        fixed(storyPart(Material.MANGROVE_PLANKS, -0.036, -0.234, 0.0, 1.136, 0.145, 0.320))
        fixed(storyPart(Material.SPRUCE_PLANKS, -0.028, -0.107, 0.0, 1.376, 0.182, 0.399))
        fixed(storyPart(Material.SPRUCE_PLANKS, -0.653, -0.100, 0.0, 0.403, 0.165, 0.366, -0.82))
        fixed(storyPart(Material.SPRUCE_PLANKS, 0.643, -0.097, 0.0, 0.473, 0.155, 0.331, 0.743))
        fixed(storyPart(Material.OAK_PLANKS, -0.026, 0.002, 0.0, 1.388, 0.062, 0.432))
        fixed(storyPart(Material.OAK_PLANKS, -0.732, 0.065, 0.0, 0.215, 0.061, 0.400, -0.562))
        fixed(storyPart(Material.OAK_PLANKS, 0.733, 0.062, 0.0, 0.253, 0.060, 0.365, 0.521))
        fixed(storyPart(Material.GOLD_BLOCK, -0.028, -0.179, 0.0, 1.271, 0.024, 0.410))
        beam(Material.STRIPPED_SPRUCE_WOOD, 0.604, 0.018, 1.015, 0.235, 0.042)
        beam(Material.STRIPPED_SPRUCE_WOOD, -0.730, 0.057, -0.920, 0.155, 0.039)

        if (lead) {
            // A glazed quarter gallery and copper roof above the aft deck.
            fixed(storyPart(Material.DARK_OAK_PLANKS, -0.660, 0.134, 0.0, 0.301, 0.211, 0.338))
            for (window in 0..2) {
                fixed(storyPart(Material.OCHRE_FROGLIGHT, -0.755 + window * 0.094, 0.163, 0.0, 0.062, 0.089, 0.350))
            }
            fixed(storyPart(Material.DARK_PRISMARINE, -0.662, 0.255, 0.0, 0.373, 0.053, 0.395))
            fixed(storyPart(Material.WEATHERED_CUT_COPPER, -0.662, 0.295, 0.0, 0.275, 0.038, 0.293))
            for (porthole in 0..4) {
                fixed(storyPart(Material.SHROOMLIGHT, (porthole - 2) * 0.195, -0.088, 0.0,
                    0.062, 0.062, 0.414, PI / 4))
            }
            fixed(storyPart(Material.GOLD_BLOCK, 0.730, -0.078, 0.0, 0.258, 0.027, 0.354, 0.895))
            fixed(storyPart(Material.GOLD_BLOCK, -0.729, -0.078, 0.0, 0.248, 0.027, 0.379, -0.941))
            beam(Material.DARK_OAK_PLANKS, MAIN, 1.006, FORE, 0.810, 0.016)
        }

        fun mast(x: Double, height: Double, flag: Material, segments: Int) {
            fixed(storyPart(Material.STRIPPED_SPRUCE_WOOD, x, height * 0.5, 0.0, 0.042, height, 0.042))
            fixed(storyPart(Material.GOLD_BLOCK, x, height, 0.0, 0.058, 0.055, 0.058, PI / 4))
            // A travelling wave starts at the halyard. Adjacent strips share their exact moving endpoints.
            repeat(segments) { strip ->
                add { wave ->
                    fun flap(s: Int) = 0.035 * s / segments * sin(11 * wave - 1.15 * s + x)
                    val a = flap(strip)
                    val b = flap(strip + 1)
                    val w = 0.086
                    storyPart(flag, x - w * (strip + 0.5), height - 0.068 + (a + b) / 2, 0.0,
                        hypot(w, b - a) + 0.008, 0.095 - 0.060 * strip / segments, 0.025, atan2(a - b, w))
                }
            }
        }

        // Each horizontal strip spans two samples of the curved canvas in the rotating plane of its yard.
        fun sail(mast: Double, foot: Double, head: Double, width: Double, belly: Double, rows: Int) {
            fun trim(wave: Double) = 0.435 + 0.091 * sin(2 * wave + mast)
            add { wave -> storyPart(Material.STRIPPED_OAK_WOOD, mast, head, 0.0,
                width * 0.96, 0.034, 0.049, yaw = trim(wave)) }
            repeat(rows) { row ->
                add { wave ->
                    val yaw = trim(wave)
                    val fill = belly * (0.90 + 0.10 * sin(4 * wave + 2.7 * mast - head))
                    fun depth(u: Double) = 0.028 + 0.034 * (1.0 - u) + fill * sin(PI * u)
                    val a = depth(row.toDouble() / rows)
                    val b = depth((row + 1.0) / rows)
                    val d = (a + b) / 2
                    val dy = (head - foot) / rows
                    val cloth = if (row == 0) Material.SMOOTH_QUARTZ else Material.WHITE_WOOL
                    storyPart(cloth, mast + d * sin(yaw), foot + dy * (row + 0.5), d * cos(yaw),
                        width * (1.0 - 0.21 * row / rows), hypot(dy, b - a) + 0.009, 0.037,
                        yaw = yaw, pitch = atan2(b - a, dy))
                }
            }
        }

        mast(MAIN, 1.122, pennant, 4)
        sail(MAIN, 0.156, 0.672, 0.635, 0.169, 5)
        sail(MAIN, 0.718, 0.989, 0.436, 0.088, 3)
        beam(Material.DARK_OAK_PLANKS, -0.759, 0.118, MAIN, 0.984, 0.016)
        if (lead) {
            mast(FORE, 0.887, Material.RED_WOOL, 3)
            sail(FORE, 0.146, 0.527, 0.463, 0.122, 4)
            sail(FORE, 0.565, 0.759, 0.332, 0.061, 3)
        }

        val stayX = if (lead) FORE else MAIN
        val stayY = if (lead) 0.783 else 0.972
        beam(Material.DARK_OAK_PLANKS, stayX, stayY, 1.011, 0.235, 0.015)
        repeat(4) { row ->
            // The jib's leading edge follows the forestay. Its leech is cut away from the square sails.
            val u = (row + 0.5) / 4
            val h = (stayY - 0.256) / 4
            val w = (if (lead) 0.307 else 0.672) * (1.0 - u)
            val x = 0.968 - (0.968 - stayX) * u - w / 2
            fixed(storyPart(Material.WHITE_WOOL, x, 0.256 + h * (row + 0.5), -0.023 + 0.064 * sin(PI * u),
                w + 0.012, h + 0.006, 0.042, yaw = 0.15))
        }

        for (side in listOf(-1.0, 1.0)) {
            val x = if (side > 0) 0.995 else -0.914
            val y = if (side > 0) 0.225 else 0.153
            val cord = if (side > 0) 0.249 else 0.221
            repeat(if (lead) 4 else 2) { fitting ->
                add { wave ->
                    val angle = 0.190 * sin(5 * wave + side) - 0.061 * cos(3 * wave)
                    val drop = when (fitting) {
                        0 -> cord / 2
                        1 -> cord
                        2 -> cord - 0.056
                        else -> cord + 0.056
                    }
                    val px = x + drop * sin(angle)
                    val py = y - drop * cos(angle)
                    when (fitting) {
                        0 -> storyPart(Material.DARK_OAK_PLANKS, px, py, 0.0, 0.018, cord, 0.018, angle)
                        1 -> storyPart(Material.OCHRE_FROGLIGHT, px, py, 0.0, 0.093, 0.103, 0.093, angle)
                        else -> storyPart(Material.CUT_COPPER, px, py, 0.0, 0.106, 0.024, 0.106, angle)
                    }
                }
            }
        }
    }
}

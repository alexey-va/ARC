package ru.arc.aurora

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Six staggered ascents. Each balloon and its rigging scale about the same moving centre. */
internal object AuroraHotAirBalloons : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val PARTS_PER_BALLOON = 16
    const val PART_COUNT = 6 * PARTS_PER_BALLOON

    private data class Balloon(
        val lane: Double, val depth: Double, val diameter: Double, val phase: Double,
        val cloth: Material, val edge: Material, val stripe: Material,
    )

    private val balloons = listOf(
        Balloon(-1.25, -.32, .33, .215, Material.YELLOW_WOOL, Material.ORANGE_WOOL, Material.RED_WOOL),
        Balloon(-.85, -.06, .47, .729, Material.LIGHT_BLUE_WOOL, Material.CYAN_WOOL, Material.WHITE_WOOL),
        Balloon(-.08, .23, .65, .392, Material.RED_WOOL, Material.ORANGE_WOOL, Material.SMOOTH_SANDSTONE),
        Balloon(.50, .04, .53, .881, Material.MAGENTA_WOOL, Material.PURPLE_WOOL, Material.YELLOW_WOOL),
        Balloon(1.02, -.22, .39, .563, Material.LIME_WOOL, Material.GREEN_WOOL, Material.WHITE_WOOL),
        Balloon(1.30, -.45, .27, .065, Material.PINK_WOOL, Material.RED_WOOL, Material.YELLOW_WOOL),
    )

    override fun partCount(shape: AuroraShape): Int {
        require(shape == AuroraShape.HOT_AIR_BALLOONS)
        return PART_COUNT
    }

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        require(shape == AuroraShape.HOT_AIR_BALLOONS && index in 0 until PART_COUNT)
        val balloon = balloons[index / PARTS_PER_BALLOON]
        val slot = index % PARTS_PER_BALLOON
        val phase = (t + balloon.phase) % 1.0
        val visible = storyBeat(phase, .018, .145) * (1.0 - storyBeat(phase, .788, .930))
        // Keep the entire return hidden, including a stationary interval at either end for interpolation.
        val flight = ((phase - .025) / .905).coerceIn(0.0, 1.0) * (1.0 - storyBeat(phase, .947, .990))
        val diameter = balloon.diameter
        val size = diameter * visible
        val wind = TURN * t
        val sway = wind * 2.0 + TURN * balloon.phase
        val burn = (4.0 * t + balloon.phase * 2.7) % 1.0
        val heat = storyBeat(burn, .02, .13) * (1.0 - storyBeat(burn, .225, .47))
        val flare = heat * (.93 + .07 * sin(TURN * 5.0 * burn))
        val cx = balloon.lane + .20 * (flight - .5) + .048 * sin(wind) + .017 * sin(sway)
        // The burner lengthens first. The canopy picks up speed a moment later.
        val cy = -.98 + 1.058 * diameter + (1.985 - 1.62 * diameter) * flight + .024 * sin(TURN * (burn - .34))
        val cz = balloon.depth + .066 * cos(sway) + .044 * sin(wind)
        val tilt = .052 * sin(sway - .6) + .027 * cos(wind)
        val c = cos(tilt)
        val s = sin(tilt)
        fun piece(material: Material, y: Double, w: Double, h: Double, d: Double,
            x: Double = 0.0, z: Double = 0.0, roll: Double = 0.0) =
            storyPart(material, cx + size * (x * c - y * s), cy + size * (x * s + y * c), cz + size * z,
                w * size, h * size, d * size, roll = tilt + roll)

        val side = if (slot % 2 == 0) 1.0 else -1.0
        return when (slot) {
            // The stepped shoulders and the raised central gore wrap around the front and back.
            0 -> piece(balloon.edge, .085, 1.0, .42, .54)
            1 -> piece(balloon.cloth, .072, .84, .71, .745)
            2 -> piece(balloon.cloth, .050, .60, .95, .681)
            3 -> piece(balloon.edge, .560, .34, .080, .398)
            4 -> piece(balloon.edge, -.490, .41, .17, .409)
            5 -> piece(balloon.cloth, -.610, .28, .14, .310)
            6 -> piece(balloon.stripe, .065, .26, .69, .950)
            7 -> piece(balloon.stripe, .050, .18, .919, .810)
            8 -> piece(Material.GOLD_BLOCK, -.565, .19 + .20 * heat, .050 + .119 * heat, .425)
            9, 10 -> piece(balloon.stripe, .065, .135, .135, .051, x = side * .271, z = .381, roll = PI / 4)
            11, 12 -> piece(Material.STRIPPED_BIRCH_WOOD, -.782, .035, .300, .036,
                x = side * .121, roll = -side * .08)
            13 -> piece(Material.BAMBOO_MOSAIC, -1.008, .245, .17, .228)
            14 -> piece(Material.SPRUCE_PLANKS, -.920, .293, .059, .273)
            else -> {
                val flame = .049 + .198 * flare
                piece(Material.OCHRE_FROGLIGHT, -.895 + flame / 2, .059 + .061 * flare, flame, .109)
            }
        }
    }
}

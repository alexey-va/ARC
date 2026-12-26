package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Three luna moths thread the stars. Their eyespots and swallowtails fold with each wing. */
internal object AuroraMoonMoths : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val MOTH_PARTS = 30
    private const val POLLEN = 4

    private data class Moth(val lane: Double, val size: Double, val phase: Double,
        val rim: Material, val wing: Material, val stripe: Material)

    private val moths = listOf(
        Moth(0.0, 1.24, 0.0, Material.BLUE_CONCRETE, Material.DIAMOND_BLOCK, Material.SNOW_BLOCK),
        Moth(-.96, .82, 2.15, Material.PURPLE_CONCRETE, Material.MAGENTA_WOOL, Material.PINK_WOOL),
        Moth(.96, .77, 4.45, Material.CYAN_CONCRETE, Material.LIGHT_BLUE_WOOL, Material.SNOW_BLOCK),
    )
    private val stars = listOf(
        AuroraOffset(-1.44, .08, -.34), AuroraOffset(-.60, .67, -.21), AuroraOffset(-.46, -.69, -.27),
        AuroraOffset(1.45, -.10, -.23), AuroraOffset(.53, .69, -.34), AuroraOffset(.63, -.65, -.37),
    )

    override fun partCount(shape: AuroraShape) = moths.size * (MOTH_PARTS + POLLEN) + stars.size * 3

    private fun flight(moth: Moth, cycle: Double): AuroraOffset {
        val swing = cycle + .28 * sin(cycle * 3 + moth.phase)
        val reach = if (moth.lane == 0.0) .37 else .22
        return AuroraOffset(moth.lane + reach * sin(swing + .16 * moth.phase),
            .345 * sin(2 * swing + moth.phase) + .043 * sin(5 * cycle - moth.phase),
            .16 * cos(swing + moth.phase))
    }

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val cycle = TURN * t
        val number = index / (MOTH_PARTS + POLLEN)
        if (number == moths.size) return star(index - moths.size * (MOTH_PARTS + POLLEN), cycle)
        val moth = moths[number]
        val slot = index % (MOTH_PARTS + POLLEN)
        if (slot >= MOTH_PARTS) return pollen(moth, slot - MOTH_PARTS, t)
        val origin = flight(moth, cycle)
        val stroke = 11 * cycle + moth.phase + .48 * sin(3 * cycle + moth.phase)
        val bank = -.32 * cos(cycle + moth.phase) + .12 * sin(4 * cycle)
        val pose = Quaternionf().rotationZ(bank.toFloat()).rotateY((.13 * sin(2 * cycle + moth.phase)).toFloat())
            .rotateX((.14 * cos(stroke)).toFloat())
        val size = moth.size.toFloat()

        fun piece(material: Material, x: Double, y: Double, z: Double, w: Double, h: Double,
            roll: Double = 0.0, depth: Double = .023): AuroraMiniaturePart {
            val p = pose.transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat())).mul(size)
            return AuroraMiniaturePart(material, AuroraOffset(origin.x + p.x, origin.y + p.y, origin.z + p.z),
                pose.rotateZ(roll.toFloat()), Vector3f(w.toFloat(), h.toFloat(), depth.toFloat()).mul(size))
        }

        val gold = Material.YELLOW_WOOL
        when (slot) {
            0 -> return piece(Material.BLUE_TERRACOTTA, 0.0, -.021, .021, .065, .248, depth = .074)
            1 -> return piece(gold, 0.0, .082, .045, .071, .071, PI / 4, .071)
            2, 3 -> {
                val side = if (slot == 2) -1.0 else 1.0
                return piece(moth.stripe, side * .043, .144, .021, .015, .138, -side * .46)
            }
        }

        val side = if (slot < 17) -1.0 else 1.0
        val flap = .42 + .61 * sin(stroke) + .10 * sin(2 * stroke)
        pose.rotateY((-side * flap).toFloat())
        fun wing(material: Material, x: Double, y: Double, z: Double, w: Double, h: Double, roll: Double) =
            piece(material, x * side, y, z, w, h, roll * side)
        return when ((slot - 4) % 13) {
            0 -> wing(moth.rim, .126, -.098, 0.0, .213, .171, -.52)
            1 -> wing(moth.rim, .190, -.225, -.008, .046, .202, -.24)
            2 -> wing(moth.wing, .131, -.096, .015, .154, .121, -.52)
            3 -> wing(moth.stripe, .174, -.192, .019, .032, .144, -.20)
            4 -> wing(moth.rim, .146, -.119, .033, .066, .066, PI / 4)
            5 -> wing(gold, .146, -.119, .046, .035, .035, PI / 4)
            6 -> wing(moth.rim, .163, .098, .023, .373, .170, .57)
            7 -> wing(moth.rim, .191, .085, .029, .237, .179, .31)
            8 -> wing(moth.wing, .166, .105, .042, .305, .123, .57)
            9 -> wing(moth.stripe, .164, .156, .054, .230, .033, .57)
            10 -> wing(moth.rim, .210, .124, .064, .092, .092, PI / 4)
            11 -> wing(gold, .210, .124, .077, .055, .055, PI / 4)
            else -> wing(moth.stripe, .291, .199, .058, .039, .039, PI / 4)
        }
    }

    private fun star(slot: Int, cycle: Double): AuroraMiniaturePart {
        val n = slot / 3
        val p = stars[n]
        val pulse = .76 + .24 * cos(cycle * 4 + n * 2.3)
        val tilt = .16 * sin(cycle * 2 + n)
        return when (slot % 3) {
            0 -> storyPart(Material.SNOW_BLOCK, p.x, p.y, p.z, .021, .204 * pulse, .022, tilt)
            1 -> storyPart(Material.SNOW_BLOCK, p.x, p.y, p.z + .002, .151 * pulse, .021, .024, tilt)
            else -> storyPart(Material.OCHRE_FROGLIGHT, p.x, p.y, p.z + .013,
                .062 * pulse, .062 * pulse, .041, tilt + PI / 4)
        }
    }

    private fun pollen(moth: Moth, slot: Int, t: Double): AuroraMiniaturePart {
        val age = (4 * t + .25 * slot + .13 * moth.phase) % 1.0
        val side = if (slot % 2 == 0) -1.0 else 1.0
        // Follow the earlier flight path. A spent grain returns to the wing while invisible.
        val drift = age * (1.0 - storyBeat(age, .84, .99))
        val origin = flight(moth, TURN * (t - drift * .17))
        val size = .042 * moth.size * storyBeat(age, 0.0, .09) * (1.0 - storyBeat(age, .55, .84))
        return storyPart(Material.GOLD_BLOCK, origin.x + side * moth.size * (.16 + .14 * drift),
            origin.y - moth.size * (.105 + .32 * drift), origin.z + .09 * cos(TURN * drift),
            size, size, size, PI / 4 + TURN * age, cyclePhase = age)
    }
}

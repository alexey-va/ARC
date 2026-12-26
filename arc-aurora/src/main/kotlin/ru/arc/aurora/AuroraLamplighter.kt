package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A change of hands at the top of the arc lets the keeper light both sides of the sky. */
internal object AuroraLamplighter : AuroraStoryParts {
    private const val FLOOR = -0.738
    private const val STEP = 0.126
    private const val CLIMB = STEP * 5 + 0.018
    private const val REACH = 0.837
    private const val GRIP = 0.211
    private const val HEIGHT = 0.204
    private const val POLE_Z = 0.265
    private const val LOW = -0.173
    private const val HIGH = 0.624
    private const val RAIL = 0.168
    private const val STAR_PARTS = 11
    private val strikes = doubleArrayOf(164.0, 205.0, 268.0, 308.0)

    private val clouds = buildList {
        // Flat walking surface, scalloped underside, two receding banks.
        add(storyPart(Material.SNOW_BLOCK, 0.0, FLOOR - 0.024, 0.0, 2.40, 0.048, 0.30))
        val lobes = doubleArrayOf(0.073, 0.150, 0.111, 0.171, 0.064)
        for (i in -2..2) {
            val h = lobes[i + 2]
            add(storyPart(Material.WHITE_WOOL, i * 0.491, FLOOR - 0.012 - h / 2, -0.028, 0.553, h, 0.28))
            add(storyPart(Material.LIGHT_BLUE_WOOL, i * 0.491 - 0.033, FLOOR - 0.017 - h, -0.044, 0.322, 0.037, 0.199))
        }
        for (s in listOf(-1.0, 1.0)) {
            add(storyPart(Material.SNOW_BLOCK, s * 1.186, -0.721, -0.20, 0.533, 0.116, 0.236))
            add(storyPart(Material.WHITE_WOOL, s * 1.243, -0.662, -0.21, 0.235, 0.136, 0.205))
        }
    }

    private val ladder = buildList {
        for (s in listOf(-1.0, 1.0)) {
            add(storyPart(Material.STRIPPED_SPRUCE_LOG, s * RAIL, 0.0, 0.0, 0.047, 1.30, 0.060))
            for (end in listOf(-0.627, 0.627)) {
                add(storyPart(Material.GOLD_BLOCK, s * RAIL, end, 0.0, 0.055, 0.046, 0.067))
            }
        }
        repeat(9) { i ->
            add(storyPart(Material.STRIPPED_OAK_LOG, 0.0, STEP * (i + 1) - 0.650, 0.0, 0.323, 0.036, 0.054))
        }
    }

    private val coat = buildList {
        add(storyPart(Material.CYAN_CONCRETE, 0.0, 0.211, 0.109, 0.176, 0.178, 0.147))
        add(storyPart(Material.DARK_PRISMARINE, 0.0, 0.153, 0.108, 0.197, 0.065, 0.165))
        add(storyPart(Material.BROWN_CONCRETE, 0.0, 0.181, 0.109, 0.192, 0.033, 0.165))
        add(storyPart(Material.GOLD_BLOCK, 0.0, 0.182, 0.196, 0.042, 0.035, 0.018))
        for (x in listOf(-0.036, 0.036)) {
            add(storyPart(Material.YELLOW_CONCRETE, x, 0.233, 0.187, 0.020, 0.020, 0.017))
        }
        add(storyPart(Material.RED_WOOL, 0.0, 0.298, 0.113, 0.219, 0.052, 0.198))
        add(storyPart(Material.RED_CONCRETE, -0.065, 0.267, 0.202, 0.053, 0.083, 0.035, -0.15))
    }

    private val head = buildList {
        add(storyPart(Material.WHITE_TERRACOTTA, 0.0, 0.0, 0.0, 0.235, 0.185, 0.199))
        add(storyPart(Material.BROWN_CONCRETE, 0.0, 0.026, -0.071, 0.245, 0.158, 0.091))
        for (s in listOf(-1.0, 1.0)) {
            add(storyPart(Material.BROWN_CONCRETE, s * 0.115, 0.032, 0.015, 0.026, 0.117, 0.136))
            add(storyPart(Material.BLACK_CONCRETE, s * 0.054, 0.008, 0.103, 0.034, 0.050, 0.014))
            add(storyPart(Material.SNOW_BLOCK, s * 0.054 - 0.006, 0.019, 0.113, 0.014, 0.015, 0.009))
            add(storyPart(Material.PINK_TERRACOTTA, s * 0.082, -0.033, 0.102, 0.039, 0.019, 0.011))
            add(storyPart(Material.WHITE_WOOL, s * 0.036, -0.053, 0.119, 0.081, 0.030, 0.033, -s * 0.25))
        }
        add(storyPart(Material.TERRACOTTA, 0.0, -0.026, 0.129, 0.045, 0.037, 0.051))
        add(storyPart(Material.BLUE_TERRACOTTA, 0.0, 0.083, 0.0, 0.336, 0.033, 0.282))
        add(storyPart(Material.BLUE_CONCRETE, 0.0, 0.156, -0.013, 0.210, 0.131, 0.204))
        add(storyPart(Material.BLUE_TERRACOTTA, 0.0, 0.219, -0.012, 0.235, 0.029, 0.222))
        add(storyPart(Material.RED_WOOL, 0.0, 0.126, -0.011, 0.217, 0.044, 0.212))
        add(storyPart(Material.GOLD_BLOCK, 0.0, 0.136, 0.100, 0.060, 0.060, 0.021, PI / 4))
        add(storyPart(Material.OCHRE_FROGLIGHT, 0.0, 0.136, 0.117, 0.034, 0.034, 0.018, PI / 4))
    }

    private val firstStar = clouds.size + ladder.size + coat.size + head.size + 16

    override fun partCount(shape: AuroraShape) = firstStar + strikes.size * STAR_PARTS

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        // Open on the last few rungs. The hidden return happens between the two distant cloud banks.
        val tick = (480.0 * t + 112.0) % 480.0
        if (index >= firstStar) return star(index - firstStar, tick)
        if (index < clouds.size) return placed(clouds[index], 0.0, 0.0)
        val arrive = storyBeat(tick, 0.0, 56.0)
        val leave = storyBeat(tick, 417.0, 480.0)
        val size = storyBeat(tick, 3.0, 34.0) - storyBeat(tick, 447.0, 477.0)
        val x = 1.32 * (arrive + leave - 1.0)
        val local = keeper(index - clouds.size, tick)
        val c = local.center
        return local.copy(center = AuroraOffset(x + c.x * size, FLOOR + c.y * size, c.z * size - 0.31 * (1.0 - size)),
            scale = local.scale.mul(size.toFloat()), cyclePhase = tick / 480.0)
    }

    private fun keeper(slot: Int, p: Double): AuroraMiniaturePart {
        val carryIn = 1.0 - storyBeat(p, 46.0, 79.0)
        val carryOut = storyBeat(p, 388.0, 421.0)
        val roll = 1.422 * (carryIn - carryOut)
        val walk = 1.0 - storyBeat(p, 43.0, 56.0) + storyBeat(p, 417.0, 430.0)
        val stride = sin(p * PI / 10.0) * walk
        val bob = 0.024 * abs(stride)
        val ladderY = 0.650 * cos(roll) + 0.193 * abs(sin(roll)) + 0.090 * (carryIn + carryOut) + bob
        if (slot < ladder.size) return placed(ladder[slot], 0.0, ladderY, turn = Quaternionf().rotateZ(roll.toFloat()))

        // Six alternating steps. On the first and last, the feet meet on a single rung.
        val step = minOf((p - 80.0) / 11.0, (389.0 - p) / 10.0).coerceIn(0.0, 6.0)
        fun foot(first: Boolean): Double {
            val level = if (first) storyBeat(step, 0.0, 1.0) + 2 * storyBeat(step, 2.0, 3.0) + 2 * storyBeat(step, 4.0, 5.0)
                else 2 * storyBeat(step, 1.0, 2.0) + 2 * storyBeat(step, 3.0, 4.0) + storyBeat(step, 5.0, 6.0)
            return level * STEP + 0.018 * level.coerceAtMost(1.0)
        }
        val left = foot(true)
        val right = foot(false)
        val y = (left + right) / 2 + bob
        val transfer = storyBeat(p, 222.0, 250.0)
        val side = 1.0 - 2 * transfer
        val high = storyBeat(p, 178.0, 202.0) - storyBeat(p, 281.0, 305.0)
        val stowed = 1.0 - storyBeat(p, 138.0, 161.0) + storyBeat(p, 319.0, 340.0)
        val angle = LOW + (HIGH - LOW) * high + 1.28 * stowed
        val aim = angle + (PI - 2 * angle) * transfer
        val touch = strikes.maxOf { storyBeat(p, it - 12, it - 2) - storyBeat(p, it + 5, it + 16) }
        val gripX = side * (GRIP - 0.108 * (1.0 - touch))
        val gripY = y + HEIGHT - 0.079 * (1 - side * side)
        val body = slot - ladder.size
        if (body < coat.size) return placed(coat[body], 0.0, y)
        if (body < coat.size + head.size) {
            val turn = Quaternionf().rotateZ((-0.108 * side * touch + 0.046 * stride).toFloat())
                .rotateY((0.215 * side + 0.16 * walk).toFloat()).rotateX((-0.17 * high).toFloat())
            return placed(head[body - coat.size], 0.0, y + 0.405, 0.127, turn)
        }
        val i = body - coat.size - head.size
        if (i >= 10) {
            fun pole(material: Material, distance: Double, length: Double, width: Double) =
                storyPart(material, gripX + distance * cos(aim), gripY + distance * sin(aim), POLE_Z,
                    length, width, width, aim)
            return when (i) {
                10 -> pole(Material.STRIPPED_OAK_LOG, 0.321, 0.926, 0.029)
                11 -> pole(Material.GOLD_BLOCK, -0.138, 0.056, 0.046)
                12 -> pole(Material.CUT_COPPER, REACH - 0.074, 0.069, 0.066)
                13 -> pole(Material.GOLD_BLOCK, REACH - 0.040, 0.024, 0.098)
                14 -> pole(Material.SHROOMLIGHT, REACH, 0.070, 0.070)
                else -> pole(Material.OCHRE_FROGLIGHT, REACH + 0.040, 0.059, 0.044)
            }
        }
        val s = if (i < 5) -1.0 else 1.0
        val limb = i % 5
        if (limb < 2) {
            val heel = (if (s < 0) left else right) + 0.055 * maxOf(0.0, s * stride)
            val toe = 0.052 * s + 0.115 * s * cos(p * PI / 10.0) * walk
            val z = 0.081 + 0.027 * s * walk
            if (limb == 0) return storyPart(Material.BROWN_CONCRETE, toe + 0.009, heel + 0.031, z, 0.088, 0.062, 0.165)
            return link(Material.BLUE_TERRACOTTA, s * 0.053, y + 0.150, 0.103, toe, heel + 0.046, z, 0.065)
        }
        // Project the free mitten onto its rail, even as the ladder swings up onto the shoulder.
        val along = (y + 0.25 - ladderY) * cos(roll) - s * RAIL * sin(roll)
        val railX = s * RAIL * cos(roll) - along * sin(roll)
        val railY = ladderY + s * RAIL * sin(roll) + along * cos(roll)
        val holding = if (s > 0) 1.0 - storyBeat(p, 236.0, 247.0) else storyBeat(p, 225.0, 236.0)
        val handX = railX + (gripX - railX) * holding
        val handY = railY + (gripY - railY) * holding
        val handZ = 0.027 + (POLE_Z - 0.027) * holding
        return when (limb) {
            2 -> link(Material.CYAN_WOOL, s * 0.078, y + 0.261, 0.108, handX, handY, handZ, 0.071)
            3 -> storyPart(Material.RED_WOOL, handX, handY, handZ, 0.082, 0.084, 0.081)
            else -> storyPart(Material.RED_WOOL, handX + s * 0.005, handY + 0.029, handZ + 0.019, 0.048, 0.048, 0.057)
        }
    }

    private fun star(slot: Int, tick: Double): AuroraMiniaturePart {
        val id = slot / STAR_PARTS
        val i = slot % STAR_PARTS
        val age = tick - strikes[id]
        val angle = if (id == 1 || id == 2) HIGH else LOW
        val x = (GRIP + REACH * cos(angle)) * (if (id < 2) 1 else -1)
        val y = FLOOR + CLIMB + HEIGHT + REACH * sin(angle)
        val lit = storyBeat(age, -1.0, 7.0) * (1 - storyBeat(tick, 436.0 + 5 * id, 462.0 + 5 * id))
        val flash = storyBeat(age, 0.0, 6.0) - storyBeat(age, 6.0, 22.0)
        val k = lit * (1 + 0.27 * flash + 0.067 * sin(PI * age / 22.0))
        if (i < 2) return storyPart(Material.LIGHT_BLUE_TERRACOTTA, x, y, POLE_Z - 0.055,
            0.023, if (i == 0) 0.172 else 0.136, if (i == 0) 0.031 else 0.028, i * PI / 2)
        if (i == 10) return storyPart(Material.LIGHT_BLUE_TERRACOTTA, x, y, POLE_Z - 0.042,
            0.071, 0.071, 0.022, PI / 4)
        if (i < 4) return storyPart(Material.GOLD_BLOCK, x, y, POLE_Z - 0.011,
            0.039 * k, (if (i == 2) 0.344 else 0.285) * k, (if (i == 2) 0.045 else 0.041) * k, (i - 2) * PI / 2)
        if (i < 6) {
            val d = (if (i == 4) 0.158 else 0.088) * k
            return storyPart(if (i == 4) Material.OCHRE_FROGLIGHT else Material.SNOW_BLOCK, x, y,
                POLE_Z + (if (i == 4) 0.016 else 0.056), d, d, d * 0.37, PI / 4)
        }
        val a = (i - 5.5) * PI / 2
        val distance = 0.080 + 0.209 * storyBeat(age, 2.0, 23.0)
        val d = 0.044 * (storyBeat(age, 1.0, 7.0) - storyBeat(age, 9.0, 25.0))
        return storyPart(Material.OCHRE_FROGLIGHT, x + distance * cos(a), y + distance * sin(a), POLE_Z, d, d, d, PI / 4)
    }

    private fun link(material: Material, x: Double, y: Double, z: Double, u: Double, v: Double, w: Double, width: Double): AuroraMiniaturePart {
        val length = hypot(u - x, v - y)
        return storyPart(material, (x + u) / 2, (y + v) / 2, (z + w) / 2, hypot(length, w - z) + 0.024,
            width, width, atan2(v - y, u - x), atan2(z - w, length))
    }

    private fun placed(part: AuroraMiniaturePart, x: Double, y: Double, z: Double = 0.0, turn: Quaternionf = Quaternionf()): AuroraMiniaturePart {
        val c = part.center
        val v = turn.transform(Vector3f(c.x.toFloat(), c.y.toFloat(), c.z.toFloat()))
        return AuroraMiniaturePart(part.material, AuroraOffset(x + v.x, y + v.y, z + v.z),
            turn.mul(part.rotation), Vector3f(part.scale))
    }
}

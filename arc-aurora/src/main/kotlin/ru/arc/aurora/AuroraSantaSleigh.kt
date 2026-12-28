package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A tracking shot. The lead deer clears a crest first, the traces lift, then the sleigh follows. */
internal object AuroraSantaSleigh : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val ARM = 4
    private const val LEGS = 4 * 3
    private const val TRACES = 2 * 3
    private const val SPARKS = 12
    private const val STARS = 7

    // Local Y = 0 runs along the footboard. Leave open sky between the runners and the body.
    private val sleigh = buildList {
        add(storyPart(Material.RED_NETHER_BRICKS, 0.0, 0.026, 0.0, 0.935, 0.126, 0.402))
        add(storyPart(Material.RED_CONCRETE, 0.0, 0.106, 0.0, 0.956, 0.151, 0.423))
        add(storyPart(Material.RED_WOOL, -0.462, 0.196, 0.0, 0.130, 0.337, 0.432, 0.27))
        add(storyPart(Material.RED_WOOL, 0.456, 0.156, 0.0, 0.128, 0.249, 0.430, -0.34))
        add(storyPart(Material.GOLD_BLOCK, 0.0, 0.179, 0.0, 0.934, 0.033, 0.441))
        add(storyPart(Material.GOLD_BLOCK, -0.512, 0.364, 0.0, 0.168, 0.048, 0.444, 0.17))
        add(storyPart(Material.GOLD_BLOCK, 0.502, 0.278, 0.0, 0.157, 0.045, 0.446, -0.27))
        add(storyPart(Material.GOLD_BLOCK, 0.0, 0.071, 0.223, 0.138, 0.138, 0.039, PI / 4))
        add(storyPart(Material.EMERALD_BLOCK, 0.0, 0.071, 0.247, 0.082, 0.082, 0.021, PI / 4))
        for (z in listOf(-0.177, 0.177)) {
            for (sign in listOf(-1.0, 1.0)) {
                add(storyPart(Material.GOLD_BLOCK, sign * 0.297, -0.089, z, 0.056, 0.165, 0.049, sign * 0.35))
            }
            add(storyPart(Material.GOLD_BLOCK, -0.013, -0.159, z, 1.098, 0.045, 0.058))
            add(storyPart(Material.GOLD_BLOCK, 0.585, -0.104, z, 0.184, 0.047, 0.056, 0.79))
            add(storyPart(Material.GOLD_BLOCK, 0.648, -0.002, z, 0.047, 0.103, 0.057))
            add(storyPart(Material.OCHRE_FROGLIGHT, 0.622, 0.053, z, 0.097, 0.066, 0.066, -0.28))
        }

        // A ribboned parcel peeks above the high back.
        add(storyPart(Material.WARPED_PLANKS, -0.313, 0.306, -0.020, 0.267, 0.236, 0.242))
        add(storyPart(Material.GOLD_BLOCK, -0.313, 0.311, -0.020, 0.048, 0.252, 0.256))
        add(storyPart(Material.GOLD_BLOCK, -0.313, 0.372, -0.020, 0.281, 0.037, 0.253))
        for (sign in listOf(-1.0, 1.0)) {
            add(storyPart(Material.YELLOW_WOOL, -0.313 + sign * 0.050, 0.450, -0.016,
                0.113, 0.055, 0.113, sign * 0.44))
        }

        // Face turned towards the plaza, with a notched moustache and a stepped white beard.
        add(storyPart(Material.RED_WOOL, 0.073, 0.330, 0.0, 0.413, 0.343, 0.287))
        add(storyPart(Material.BLACK_CONCRETE, 0.073, 0.245, 0.0, 0.428, 0.066, 0.296))
        add(storyPart(Material.GOLD_BLOCK, 0.084, 0.245, 0.158, 0.096, 0.074, 0.028))
        add(storyPart(Material.RED_CONCRETE, -0.138, 0.343, 0.063, 0.116, 0.231, 0.157, -0.39))
        add(storyPart(Material.SNOW_BLOCK, -0.181, 0.243, 0.094, 0.124, 0.064, 0.146, -0.39))
        add(storyPart(Material.DARK_PRISMARINE, -0.203, 0.209, 0.118, 0.122, 0.086, 0.126))
        add(storyPart(Material.WHITE_WOOL, 0.069, 0.550, -0.010, 0.380, 0.293, 0.309))
        add(storyPart(Material.WHITE_TERRACOTTA, 0.087, 0.571, 0.074, 0.337, 0.232, 0.238))
        add(storyPart(Material.SNOW_BLOCK, 0.090, 0.440, 0.142, 0.348, 0.152, 0.139))
        add(storyPart(Material.WHITE_WOOL, 0.083, 0.362, 0.143, 0.209, 0.075, 0.126))
        for (sign in listOf(-1.0, 1.0)) {
            add(storyPart(Material.BLACK_CONCRETE, 0.098 + sign * 0.082, 0.580, 0.197,
                0.047, 0.061, 0.027))
            add(storyPart(Material.SNOW_BLOCK, 0.097 + sign * 0.082, 0.630, 0.201,
                0.081, 0.024, 0.025, -sign * 0.14))
            add(storyPart(Material.PINK_WOOL, 0.098 + sign * 0.123, 0.527, 0.197,
                0.052, 0.030, 0.022))
            add(storyPart(Material.SMOOTH_QUARTZ, 0.098 + sign * 0.063, 0.488, 0.223,
                0.147, 0.059, 0.062, -sign * 0.29))
        }
        add(storyPart(Material.RED_TERRACOTTA, 0.098, 0.462, 0.212, 0.070, 0.070, 0.024, PI / 4))
        add(storyPart(Material.PINK_TERRACOTTA, 0.101, 0.527, 0.235, 0.088, 0.069, 0.083))
        add(storyPart(Material.SNOW_BLOCK, 0.068, 0.692, 0.016, 0.444, 0.093, 0.378, -0.044))
        add(storyPart(Material.RED_WOOL, 0.044, 0.795, 0.012, 0.365, 0.145, 0.324, -0.084))
        add(storyPart(Material.RED_CONCRETE, -0.079, 0.873, 0.010, 0.332, 0.111, 0.232, 0.080))
        add(storyPart(Material.RED_WOOL, -0.243, 0.831, 0.006, 0.209, 0.111, 0.159, 0.603))
        add(storyPart(Material.SNOW_BLOCK, -0.342, 0.749, 0.006, 0.139, 0.145, 0.143, PI / 6))
    }

    private val reindeer = buildList {
        add(storyPart(Material.STRIPPED_SPRUCE_WOOD, 0.0, 0.0, 0.0, 0.463, 0.215, 0.214))
        add(storyPart(Material.STRIPPED_OAK_WOOD, 0.015, -0.072, 0.0, 0.305, 0.091, 0.215))
        add(storyPart(Material.SMOOTH_SANDSTONE, -0.255, 0.076, 0.0, 0.134, 0.077, 0.100, -0.50))
        add(storyPart(Material.STRIPPED_SPRUCE_WOOD, 0.197, 0.128, 0.0, 0.178, 0.332, 0.179, -0.380))
        add(storyPart(Material.SMOOTH_SANDSTONE, 0.275, 0.122, 0.0, 0.084, 0.210, 0.184, -0.380))
        add(storyPart(Material.RED_WOOL, 0.215, 0.158, 0.0, 0.246, 0.065, 0.209, -0.38))
        add(storyPart(Material.GOLD_BLOCK, 0.308, 0.077, 0.070, 0.072, 0.074, 0.088, 0.21))
        add(storyPart(Material.STRIPPED_OAK_WOOD, 0.301, 0.281, 0.0, 0.236, 0.211, 0.201))
        add(storyPart(Material.SMOOTH_SANDSTONE, 0.425, 0.238, 0.0, 0.161, 0.114, 0.164, -0.084))
        add(storyPart(Material.BLACK_CONCRETE, 0.504, 0.260, 0.0, 0.073, 0.073, 0.154))
        add(storyPart(Material.BLACK_CONCRETE, 0.327, 0.308, 0.102, 0.046, 0.054, 0.025))
        add(storyPart(Material.STRIPPED_SPRUCE_WOOD, 0.162, 0.335, 0.038, 0.137, 0.067, 0.115, -0.38))
        // Two separate branching antlers read in side view as well as from the front quarter.
        for (side in listOf(-1.0, 1.0)) {
            val x = 0.243 + side * 0.071
            val z = side * 0.070
            add(storyPart(Material.STRIPPED_BIRCH_WOOD, x - 0.032, 0.445, z, 0.041, 0.211, 0.040, 0.371))
            add(storyPart(Material.STRIPPED_BIRCH_WOOD, x - 0.124, 0.547 + side * 0.013, z, 0.146, 0.040, 0.042, -0.30))
            add(storyPart(Material.STRIPPED_BIRCH_WOOD, x - 0.082, 0.588 + side * 0.030, z, 0.038, 0.121, 0.039, -0.055))
            add(storyPart(Material.STRIPPED_BIRCH_WOOD, x + 0.001, 0.497 + side * 0.013, z, 0.041, 0.140, 0.041, -0.620))
        }
    }

    private val deerStart = sleigh.size + ARM
    private val animalParts = reindeer.size + LEGS
    private val tracesStart = deerStart + 2 * animalParts
    private val wakeStart = tracesStart + TRACES

    override fun partCount(shape: AuroraShape) = wakeStart + SPARKS + STARS

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val cycle = TURN * t
        return when {
            index < deerStart -> {
                val piece = if (index < sleigh.size) sleigh[index] else wave(index - sleigh.size, t)
                coach(cycle).place(piece)
            }
            index < tracesStart -> {
                val deer = (index - deerStart) / animalParts
                val slot = (index - deerStart) % animalParts
                val piece = if (slot < reindeer.size) reindeer[slot] else leg(slot - reindeer.size, stride(deer, cycle))
                team(deer, cycle).place(piece)
            }
            index < wakeStart -> trace(index - tracesStart, cycle)
            index < wakeStart + SPARKS -> spark(index - wakeStart, t)
            else -> star(index - wakeStart - SPARKS, t)
        }
    }

    private class Pose(val x: Double, val y: Double, val angle: Double) {
        private val c = cos(angle)
        private val s = sin(angle)
        fun right(u: Double, v: Double) = x + u * c - v * s
        fun up(u: Double, v: Double) = y + u * s + v * c

        fun place(part: AuroraMiniaturePart): AuroraMiniaturePart {
            val p = part.center
            return AuroraMiniaturePart(part.material, AuroraOffset(right(p.x, p.y), up(p.x, p.y), p.z),
                Quaternionf().rotationZ(angle.toFloat()).mul(part.rotation), Vector3f(part.scale))
        }
    }

    private fun coach(cycle: Double) = Pose(-0.846 - 0.095 * sin(cycle), -0.330 + 0.149 * sin(2 * cycle - 1.11),
        0.057 + 0.087 * cos(2 * cycle - 1.11))

    private fun stride(deer: Int, cycle: Double) = 13 * cycle + deer * 1.83

    private fun team(deer: Int, cycle: Double): Pose {
        val crest = 2 * cycle - 0.38 + 0.68 * deer
        val gait = stride(deer, cycle)
        return Pose(0.361 + 0.985 * deer - 0.096 * sin(cycle) + 0.018 * cos(gait),
            -0.132 + 0.147 * deer + 0.179 * sin(crest) + 0.036 * sin(gait),
            0.038 + 0.112 * cos(crest) + 0.043 * sin(gait))
    }

    private fun wave(slot: Int, t: Double): AuroraMiniaturePart {
        val greet = storyBeat(t, 0.09, 0.21) - storyBeat(t, 0.41, 0.52) +
            storyBeat(t, 0.58, 0.70) - storyBeat(t, 0.88, 0.98)
        val a = 0.24 + greet * (0.95 + 0.36 * sin(TURN * 7 * t))
        val x = 0.369
        val y = 0.355
        return when (slot) {
            0 -> storyPart(Material.RED_WOOL, 0.269, 0.357, 0.034, 0.220, 0.125, 0.145, -0.106)
            1 -> storyPart(Material.RED_CONCRETE, x + 0.069 * cos(a), y + 0.069 * sin(a), 0.047,
                0.184, 0.117, 0.133, a)
            2 -> storyPart(Material.SNOW_BLOCK, x + 0.159 * cos(a), y + 0.159 * sin(a), 0.047,
                0.064, 0.131, 0.144, a)
            else -> storyPart(Material.DARK_PRISMARINE, x + 0.231 * cos(a), y + 0.231 * sin(a), 0.047,
                0.123, 0.120, 0.131, a)
        }
    }

    // Upper leg, shin and hoof share moving knee and ankle pivots. Opposite legs counter-stride.
    private fun leg(slot: Int, gait: Double): AuroraMiniaturePart {
        val fore = slot < 6
        val near = slot % 6 < 3
        val step = gait + (if (near) 0.0 else PI) + (if (fore) 0.0 else 1.08)
        val thigh = (if (fore) 0.34 else -0.21) + 0.78 * sin(step)
        val shin = thigh - (if (fore) 0.66 else 0.43) + 0.48 * cos(step)
        val x = if (fore) 0.157 else -0.158
        val z = if (near) 0.075 else -0.075
        val kneeX = x + 0.145 * sin(thigh)
        val kneeY = -0.066 - 0.145 * cos(thigh)
        val coat = if (near) Material.STRIPPED_OAK_WOOD else Material.BROWN_TERRACOTTA
        return when (slot % 3) {
            0 -> storyPart(coat, x + 0.0725 * sin(thigh), -0.066 - 0.0725 * cos(thigh), z,
                0.073, 0.176, 0.069, thigh)
            1 -> storyPart(coat, kneeX + 0.064 * sin(shin), kneeY - 0.064 * cos(shin), z,
                0.055, 0.156, 0.054, shin)
            else -> storyPart(Material.POLISHED_BLACKSTONE, kneeX + 0.140 * sin(shin), kneeY - 0.140 * cos(shin), z,
                0.075, 0.069, 0.067, shin)
        }
    }

    // A continuous gold harness. The three chords sag between the moving pommel and collar rings.
    private fun trace(slot: Int, cycle: Double): AuroraMiniaturePart {
        val front = slot >= 3
        val a = if (front) team(0, cycle) else coach(cycle)
        val b = team(if (front) 1 else 0, cycle)
        val x = if (front) 0.215 else 0.502
        val y = if (front) 0.158 else 0.278
        val left = a.right(x, y)
        val height = a.up(x, y)
        val run = b.right(0.215, 0.158) - left
        val rise = b.up(0.215, 0.158) - height
        val start = slot % 3 / 3.0
        val end = start + 1.0 / 3.0
        fun path(u: Double) = height + rise * u - 0.284 * u * (1.0 - u)
        val dx = run / 3
        val dy = path(end) - path(start)
        return storyPart(Material.GOLD_BLOCK, left + run * (start + end) / 2, (path(start) + path(end)) / 2,
            0.111, hypot(dx, dy) + 0.008, 0.023, 0.021, atan2(dy, dx))
    }

    private fun spark(slot: Int, t: Double): AuroraMiniaturePart {
        val u = (t * 9 + slot * 0.618) % 1.0
        val past = coach(TURN * (t - u * 0.085))
        val z = if (slot % 2 == 0) 0.177 else -0.177
        val s = (0.069 + 0.014 * sin(slot * 6.7)) * (1.0 - u * u) * storyBeat(u, 0.0, 0.069)
        return storyPart(if (slot % 3 == 0) Material.SEA_LANTERN else Material.OCHRE_FROGLIGHT,
            past.right(-0.523, -0.159) - 0.639 * u, past.up(-0.523, -0.159) + 0.123 * u * sin(slot * 2.19) - 0.072 * u * u,
            z, s, s, s, PI / 4, cyclePhase = u)
    }

    private fun star(slot: Int, t: Double): AuroraMiniaturePart {
        val u = (t * (if (slot % 2 == 0) 1 else 2) + slot * 0.382) % 1.0
        val s = 0.047 * storyBeat(u, 0.0, 0.10) * storyBeat(1 - u, 0.0, 0.10)
        val lane = if (slot % 2 == 0) -0.696 else 0.786
        return storyPart(Material.SEA_LANTERN, 1.87 - 3.74 * u, lane + 0.146 * sin(2.4 * slot + u * PI), -0.409,
            s, s, s, PI / 4, cyclePhase = u)
    }
}

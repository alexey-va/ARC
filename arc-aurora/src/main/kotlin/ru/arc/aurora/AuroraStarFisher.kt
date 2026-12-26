package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Two nibbles, a hard strike, then a little five-pointed catch that swims back up into the sky. */
internal object AuroraStarFisher : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val TACKLE = 23
    private const val GLINTS = 8

    private data class Point(val x: Double, val y: Double) {
        fun along(angle: Double, length: Double) = Point(x + cos(angle) * length, y + sin(angle) * length)
    }

    private fun beam(material: Material, a: Point, b: Point, z: Double, width: Double, depth: Double = width) =
        storyPart(material, (a.x + b.x) / 2, (a.y + b.y) / 2, z,
            hypot(b.x - a.x, b.y - a.y) + width * 0.30, width, depth, atan2(b.y - a.y, b.x - a.x))

    private fun AuroraMiniaturePart.place(at: Point, angle: Double, size: Double = 1.0, z: Double = 0.0): AuroraMiniaturePart {
        val c = cos(angle) * size
        val s = sin(angle) * size
        return AuroraMiniaturePart(material, AuroraOffset(at.x + c * center.x - s * center.y,
            at.y + s * center.x + c * center.y, z + size * center.z), Quaternionf().rotationZ(angle.toFloat()).mul(rotation),
            Vector3f(scale).mul(size.toFloat()))
    }

    private val skiff = buildList {
        // Stepped clinker planks, a pale stripe and the brass-capped, swept-up bow.
        add(storyPart(Material.DARK_OAK_PLANKS, -0.58, -0.508, 0.0, 1.019, 0.100, 0.376))
        add(storyPart(Material.SPRUCE_PLANKS, -0.58, -0.420, 0.0, 1.301, 0.120, 0.466))
        add(storyPart(Material.OAK_PLANKS, -0.58, -0.318, 0.0, 1.458, 0.115, 0.538))
        add(storyPart(Material.SPRUCE_PLANKS, -0.58, -0.222, 0.0, 1.554, 0.103, 0.559))
        add(storyPart(Material.BIRCH_PLANKS, -0.58, -0.205, 0.0, 1.568, 0.035, 0.571))
        add(storyPart(Material.DARK_OAK_PLANKS, -0.58, -0.150, 0.0, 1.627, 0.073, 0.598))
        for (side in listOf(-1, 1)) {
            val end = Point(-0.58 + side * 0.879, -0.053)
            add(beam(Material.SPRUCE_PLANKS, Point(-0.58 + side * 0.554, -0.486), end, 0.0, 0.103, 0.493))
            add(beam(Material.OAK_PLANKS, Point(-0.58 + side * 0.790, -0.145), end, 0.0, 0.077, 0.552))
            add(storyPart(Material.CUT_COPPER, end.x, end.y, 0.0, 0.100, 0.059, 0.555))
            add(storyPart(Material.GOLD_BLOCK, -0.58 + side * 0.543, -0.312, 0.274, 0.051, 0.051, 0.025, PI / 4))
        }
        // A trailing oar held in its rowlock, clear of the hull on the near side.
        add(beam(Material.BIRCH_PLANKS, Point(-0.448, -0.020), Point(-1.005, -0.575), 0.353, 0.047))
        add(storyPart(Material.OAK_PLANKS, -1.087, -0.657, 0.354, 0.346, 0.132, 0.059, PI / 4))
        add(storyPart(Material.DARK_PRISMARINE, -1.177, -0.747, 0.354, 0.058, 0.137, 0.064, PI / 4))
        add(storyPart(Material.CUT_COPPER, -0.581, -0.149, 0.337, 0.084, 0.093, 0.116))
        add(storyPart(Material.SPRUCE_PLANKS, -1.043, 0.133, -0.136, 0.052, 0.583, 0.059))
        add(storyPart(Material.SPRUCE_PLANKS, -1.172, 0.389, -0.136, 0.361, 0.052, 0.065))
        add(beam(Material.DARK_OAK_PLANKS, Point(-1.046, 0.242), Point(-1.175, 0.386), -0.136, 0.041))
    }

    private val lantern = listOf(
        storyPart(Material.CUT_COPPER, 0.0, -0.051, 0.0, 0.033, 0.110, 0.033),
        storyPart(Material.DARK_PRISMARINE, 0.0, -0.119, 0.0, 0.139, 0.063, 0.133),
        storyPart(Material.CUT_COPPER, 0.0, -0.151, 0.0, 0.228, 0.040, 0.192),
        storyPart(Material.SHROOMLIGHT, 0.0, -0.251, 0.0, 0.177, 0.183, 0.139),
        storyPart(Material.OCHRE_FROGLIGHT, 0.0, -0.249, 0.071, 0.098, 0.145, 0.023),
        storyPart(Material.DARK_PRISMARINE, 0.0, -0.344, 0.0, 0.210, 0.049, 0.177),
    )

    // Seated pivot at the gunwale. The beard hangs over the scarf and the near sleeve.
    private val skipper = buildList {
        add(storyPart(Material.DARK_PRISMARINE, 0.0, 0.146, -0.010, 0.399, 0.414, 0.343))
        add(storyPart(Material.CYAN_WOOL, -0.127, 0.162, 0.098, 0.203, 0.333, 0.187, -0.090))
        add(storyPart(Material.ORANGE_WOOL, -0.187, 0.217, -0.039, 0.107, 0.262, 0.280, -0.227))
        add(storyPart(Material.YELLOW_WOOL, 0.000, 0.333, 0.005, 0.463, 0.103, 0.414))
        add(storyPart(Material.LIGHT_GRAY_WOOL, -0.045, 0.506, -0.037, 0.440, 0.360, 0.352))
        add(storyPart(Material.WHITE_TERRACOTTA, 0.046, 0.552, 0.029, 0.401, 0.285, 0.350))
        add(storyPart(Material.WHITE_TERRACOTTA, -0.176, 0.514, 0.136, 0.098, 0.116, 0.120))
        add(storyPart(Material.LIGHT_GRAY_WOOL, -0.139, 0.462, 0.185, 0.065, 0.155, 0.082))
        add(storyPart(Material.WHITE_WOOL, 0.086, 0.392, 0.166, 0.379, 0.155, 0.164))
        add(storyPart(Material.WHITE_WOOL, 0.105, 0.300, 0.188, 0.279, 0.112, 0.136))
        add(storyPart(Material.SNOW_BLOCK, 0.119, 0.236, 0.210, 0.145, 0.070, 0.106))
        add(storyPart(Material.BROWN_TERRACOTTA, 0.136, 0.393, 0.250, 0.097, 0.048, 0.020))
        for (side in listOf(-1, 1)) {
            add(storyPart(Material.SNOW_BLOCK, 0.130 + side * 0.091, 0.442, 0.258, 0.185, 0.066, 0.059, -side * 0.205))
            add(storyPart(Material.WHITE_WOOL, 0.089 + side * 0.095, 0.605, 0.211, 0.102, 0.031, 0.036, side * 0.109))
        }
        add(storyPart(Material.TERRACOTTA, 0.143, 0.491, 0.259, 0.110, 0.084, 0.110))
        add(storyPart(Material.RED_TERRACOTTA, -0.017, 0.659, 0.007, 0.520, 0.086, 0.468))
        add(storyPart(Material.RED_WOOL, -0.026, 0.692, 0.008, 0.536, 0.084, 0.482))
        add(storyPart(Material.RED_CONCRETE, -0.040, 0.767, -0.018, 0.442, 0.104, 0.398))
        add(storyPart(Material.RED_WOOL, -0.087, 0.825, -0.014, 0.280, 0.060, 0.281))
        add(storyPart(Material.YELLOW_WOOL, -0.202, 0.866, 0.038, 0.102, 0.099, 0.107, 0.22))
    }

    private val star = buildList {
        // Contiguous voxel runs leave the notch between the two feet open, even at a distance.
        fun row(y: Double, width: Int, height: Int = 1, x: Double = 0.0) {
            add(storyPart(if (y < -3.0) Material.GOLD_BLOCK else Material.YELLOW_CONCRETE,
                x * 0.048, y * 0.048, 0.0, width * 0.048, height * 0.048, 0.119))
        }
        row(5.5, 1)
        row(4.0, 3, 2)
        row(2.5, 5)
        row(1.5, 13)
        row(0.5, 11)
        row(-0.5, 9)
        row(-2.0, 7, 2)
        row(-3.5, 9)
        for (side in listOf(-1, 1)) {
            row(-4.5, 3, x = side * 3.0)
            row(-5.5, 1, x = side * 4.0)
            add(storyPart(Material.BROWN_TERRACOTTA, side * 0.073, 0.008, 0.064, 0.036, 0.077, 0.019))
            add(storyPart(Material.ORANGE_WOOL, side * 0.127, -0.042, 0.064, 0.053, 0.027, 0.020))
        }
        add(storyPart(Material.OCHRE_FROGLIGHT, -0.026, 0.176, 0.065, 0.038, 0.074, 0.021))
    }

    private val firstLamp = skiff.size
    private val firstMan = firstLamp + lantern.size
    private val firstRod = firstMan + skipper.size + 2
    private val firstStar = firstRod + TACKLE

    override fun partCount(shape: AuroraShape) = firstStar + star.size + GLINTS

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val cycle = TURN * t
        val windup = storyBeat(t, 0.011, 0.080) - storyBeat(t, 0.080, 0.153)
        val cast = storyBeat(t, 0.082, 0.161) - storyBeat(t, 0.473, 0.561)
        val nibble = storyBeat(t, 0.296, 0.324) - storyBeat(t, 0.324, 0.355) +
            storyBeat(t, 0.373, 0.394) - storyBeat(t, 0.394, 0.420)
        val strike = storyBeat(t, 0.422, 0.477) - storyBeat(t, 0.477, 0.559)
        val haul = storyBeat(t, 0.493, 0.558) - storyBeat(t, 0.660, 0.760)
        val heave = 0.037 * sin(cycle * 3) + 0.013 * sin(cycle * 5 + 0.7)
        val rock = 0.026 * sin(cycle * 3 - 0.8) - 0.037 * strike + 0.030 * haul
        val lean = 0.016 * cos(cycle * 3) + 0.113 * windup - 0.104 * cast - 0.103 * strike + 0.130 * haul
        val seat = Point(-0.565, -0.120)
        val piece = when (index) {
            in 0 until firstLamp -> skiff[index]
            in firstLamp until firstMan -> lantern[index - firstLamp].place(Point(-1.266, 0.385),
                0.091 * sin(4 * cycle) - rock, z = -0.136)
            in firstMan until firstRod -> {
                val slot = index - firstMan
                val local = if (slot < skipper.size) skipper[slot] else {
                    val blink = storyBeat(t, 0.247, 0.260) - storyBeat(t, 0.266, 0.279) +
                        storyBeat(t, 0.759, 0.769) - storyBeat(t, 0.774, 0.788)
                    storyPart(Material.BLACK_CONCRETE, 0.009 + 0.182 * (slot - skipper.size),
                        0.548 - 0.012 * cast, 0.213, 0.043, 0.065 - 0.054 * blink, 0.023)
                }
                local.place(seat, lean)
            }
            else -> {
                val hand = seat.along(lean, 0.427).along(lean + PI / 2, 0.202)
                val angle = 0.484 + 0.146 * windup - 0.275 * cast - 0.059 * nibble - 0.205 * strike + 0.093 * haul
                tackle(index - firstRod, t, hand, angle, lean, nibble, strike, haul)
            }
        }
        return piece.place(Point(0.012 * sin(cycle * 2), heave), rock)
    }

    private fun tackle(slot: Int, t: Double, hand: Point, angle: Double, lean: Double, nibble: Double,
        strike: Double, haul: Double): AuroraMiniaturePart {
        val cycle = TURN * t
        val shoulder = Point(-0.565, -0.120).along(lean + PI / 2, 0.225)
        val elbow = Point(hand.x - 0.227, hand.y - 0.078)
        val reel = hand.along(angle, 0.125).along(angle - PI / 2, 0.074)
        val crank = reel.along(TURN * 3 * storyBeat(t, 0.488, 0.674), 0.044)
        when (slot) {
            0 -> return beam(Material.CYAN_WOOL, shoulder, elbow, 0.214, 0.135)
            1 -> return beam(Material.DARK_PRISMARINE, elbow, hand, 0.210, 0.119)
            2 -> return storyPart(Material.WHITE_TERRACOTTA, hand.x, hand.y, 0.210, 0.108, 0.111, 0.139, angle)
            3 -> return beam(Material.CYAN_WOOL, Point(shoulder.x + 0.142, shoulder.y), crank, 0.081, 0.102)
            4 -> return storyPart(Material.CUT_COPPER, reel.x, reel.y, 0.193, 0.130, 0.130, 0.118, angle)
            5 -> return storyPart(Material.GOLD_BLOCK, crank.x, crank.y, 0.267, 0.043, 0.043, 0.048, angle)
            6 -> return beam(Material.SPRUCE_PLANKS, hand.along(angle, -0.152), hand.along(angle, 0.184), 0.206, 0.055)
        }

        // Bend the bamboo under load. The final joint is also the origin of the line.
        var tip = hand.along(angle, 0.174)
        val bend = 0.109 + 0.087 * nibble + 0.427 * strike + 0.198 * haul
        repeat(4) { i ->
            val end = tip.along(angle - bend * i * i / 9.0, 0.266)
            if (slot == 7 + i) return beam(Material.BAMBOO_PLANKS, tip, end, 0.206, 0.037 - 0.005 * i)
            tip = end
        }
        if (slot == 11) return storyPart(Material.GOLD_BLOCK, tip.x, tip.y, 0.206, 0.044, 0.044, 0.044, PI / 4)

        val throwOut = storyBeat(t, 0.093, 0.219)
        val lift = storyBeat(t, 0.490, 0.672)
        val wet = throwOut - lift
        val arc = 4 * throwOut * (1 - throwOut)
        val free = storyBeat(t, 0.793, 0.927)
        val swing = sin(cycle * 4 - 0.58)
        val float = Point(
            (tip.x + 0.073 * swing) * (1 - wet) + (1.182 + 0.036 * swing) * wet + 0.192 * arc,
            (tip.y - 0.290) * (1 - wet) + (-0.514 + 0.028 * swing) * wet + 0.330 * arc -
                0.104 * nibble - 0.146 * strike + 0.105 * lift * (1 - free))
        if (slot in 12..16) {
            val sag = (0.028 + 0.079 * arc) * (1 - strike) * (1 - haul)
            fun line(u: Double) = Point(tip.x + (float.x - tip.x) * u - 4 * u * (1 - u) * sag,
                tip.y + (float.y - tip.y) * u)
            return beam(Material.SEA_LANTERN, line((slot - 12) / 5.0), line((slot - 11) / 5.0), 0.206, 0.012)
        }
        when (slot) {
            17 -> return storyPart(Material.DARK_OAK_PLANKS, float.x, float.y, 0.206, 0.023, 0.186, 0.023)
            18 -> return storyPart(Material.RED_WOOL, float.x, float.y + 0.032, 0.206, 0.096, 0.072, 0.093)
            19 -> return storyPart(Material.SNOW_BLOCK, float.x, float.y - 0.028, 0.206, 0.092, 0.056, 0.091)
            in 20..22 -> {
                val k = slot - 21
                val ripple = storyBeat(t, 0.193, 0.224) - storyBeat(t, 0.512, 0.594)
                return storyPart(if (k == 0) Material.SEA_LANTERN else Material.LIGHT_BLUE_WOOL,
                    1.174 + k * (0.183 + 0.028 * swing), -0.555 - 0.052 * k * k + 0.012 * sin(cycle * 6 + k),
                    0.079, ripple * (0.195 - 0.071 * k * k), ripple * 0.019, ripple * 0.057)
            }
        }

        val reveal = storyBeat(t, 0.534, 0.661)
        val size = reveal * (1 - storyBeat(t, 0.863, 0.954))
        val center = Point(float.x * (1 - free) + 1.282 * free,
            (float.y - 0.088 - 0.283 * reveal) * (1 - free) + 0.655 * free)
        val i = slot - TACKLE
        if (i < star.size) return star[i].place(center, 0.166 * swing + 0.444 * free, size, 0.206)
        val ray = i - star.size
        val side = if (ray < 4) -1 else 1
        val upper = ray % 4 < 2
        val twinkle = 0.073 + 0.034 * sin(cycle * 9 + ray / 2)
        val span = (if (ray % 2 == 0) 0.021 else twinkle) * size
        val height = (if (ray % 2 == 0) twinkle * 1.43 else 0.020) * size
        return storyPart(Material.OCHRE_FROGLIGHT, center.x + side * 0.330 * size,
            center.y + (if (upper) 0.227 else -0.192) * size, 0.208 + 0.006 * (ray % 2), span, height, 0.027 * size)
    }
}

package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** An island swimming across the sky. The village, chimneys and mill all rock with the same shell. */
internal object AuroraGreatTurtle : AuroraStoryParts {
    private const val TURN = 2 * PI
    private const val HUB_X = 0.057
    private const val HUB_Y = 0.556
    private const val CHIMNEY = -0.721

    private val island = buildList {
        val shell = Material.DARK_PRISMARINE
        val sand = Material.SMOOTH_SANDSTONE
        add(storyPart(shell, -0.21, -0.076, 0.0, 1.81, 0.303, 0.85))
        add(storyPart(shell, -0.21, 0.040, 0.0, 1.52, 0.244, 0.806))
        add(storyPart(Material.SPRUCE_PLANKS, -0.21, 0.154, 0.0, 1.345, 0.085, 0.700))
        add(storyPart(Material.MOSS_BLOCK, -0.21, 0.195, 0.0, 1.386, 0.055, 0.726))
        add(storyPart(Material.STRIPPED_OAK_WOOD, -0.214, -0.198, 0.0, 1.975, 0.107, 0.945))
        add(storyPart(Material.LIME_TERRACOTTA, -0.207, -0.272, 0.0, 1.812, 0.134, 0.82))
        add(storyPart(Material.BIRCH_PLANKS, -0.203, -0.346, 0.0, 1.495, 0.129, 0.728))
        add(storyPart(sand, -0.19, -0.398, 0.0, 1.16, 0.085, 0.583))
        add(storyPart(Material.MOSS_BLOCK, -1.146, -0.245, 0.0, 0.327, 0.112, 0.154, 0.11))
        add(storyPart(Material.LIME_TERRACOTTA, -1.326, -0.257, 0.0, 0.167, 0.063, 0.082, -0.078))
        add(storyPart(Material.MOSS_BLOCK, 0.792, -0.208, 0.0, 0.535, 0.254, 0.339, 0.12))
        add(storyPart(sand, 0.814, -0.297, 0.0, 0.469, 0.109, 0.291, 0.12))

        // The outer scutes step down the slope. Their raised diamonds sit clear of the dark seams.
        for (i in -3..3) {
            val x = -0.21 + 0.252 * i
            val h = 0.304 - 0.018 * i * i
            val y = -0.147 + h / 2
            val tile = if (i % 2 == 0) Material.WARPED_PLANKS else Material.OXIDIZED_CUT_COPPER
            add(storyPart(tile, x, y, 0.418, 0.226, h, 0.078))
            val width = 0.153 - 0.022 * abs(i)
            add(storyPart(shell, x, y, 0.458, width, width, 0.033, PI / 4))
            add(storyPart(if (i % 2 == 0) Material.GOLD_BLOCK else Material.PRISMARINE_BRICKS,
                x, y, 0.481, width * 0.46, width * 0.46, 0.021, PI / 4))
        }

        fun cottage(x: Double, z: Double, w: Double, h: Double, roof: Material) {
            val top = 0.216 + h
            add(storyPart(Material.STRIPPED_OAK_WOOD, x, top - h / 2, z, w, h, 0.198))
            add(storyPart(Material.SPRUCE_PLANKS, x, 0.239, z, w + 0.012, 0.035, 0.208))
            add(storyPart(Material.DARK_OAK_PLANKS, x, top, z, w + 0.053, 0.028, 0.253))
            for (tier in 0..2) add(storyPart(roof, x, top + 0.032 + 0.041 * tier, z,
                w * (1.09 - 0.355 * tier), 0.046, 0.238 - tier * 0.006))
            add(storyPart(Material.DARK_OAK_WOOD, x, 0.22 + 0.35 * h, z + 0.103, w * 0.2, 0.7 * h, 0.024))
            for (side in listOf(-1, 1)) add(storyPart(Material.OCHRE_FROGLIGHT, x + side * w * 0.31,
                top - 0.45 * h, z + 0.105, w * 0.195, h * 0.42, 0.021))
            add(storyPart(Material.BRICKS, x - 0.28 * w, top + 0.115, z - 0.034, 0.045, 0.139, 0.058))
        }
        cottage(-0.637, 0.066, 0.300, 0.171, Material.RED_TERRACOTTA)
        cottage(-0.300, 0.140, 0.235, 0.126, Material.CUT_COPPER)
        cottage(0.353, -0.076, 0.228, 0.142, Material.RED_TERRACOTTA)

        fun fir(x: Double, foot: Double, z: Double, h: Double) {
            add(storyPart(Material.SPRUCE_WOOD, x, foot + 0.31 * h, z, 0.048, 0.66 * h, 0.051))
            for (tier in 0..2) {
                val leaves = when (tier) {
                    0 -> Material.GREEN_CONCRETE
                    1 -> Material.GREEN_WOOL
                    else -> Material.MOSS_BLOCK
                }
                val w = h * (0.50 - tier * 0.139)
                add(storyPart(leaves, x, foot + (0.402 + 0.227 * tier) * h, z, w, h * 0.271, w))
            }
        }
        fir(-0.982, 0.062, 0.02, 0.49)
        fir(-0.444, 0.203, -0.212, 0.42)
        fir(0.601, 0.064, 0.019, 0.412)

        // The wheel sits in front of the mill house so the cloth passes the roof without cutting it.
        add(storyPart(sand, HUB_X, 0.352, 0.025, 0.223, 0.286, 0.230))
        add(storyPart(Material.STRIPPED_BIRCH_WOOD, HUB_X, 0.509, 0.025, 0.183, 0.20, 0.202))
        add(storyPart(Material.SPRUCE_PLANKS, HUB_X, 0.428, 0.025, 0.250, 0.036, 0.252))
        add(storyPart(Material.DARK_OAK_PLANKS, HUB_X, 0.274, 0.143, 0.065, 0.102, 0.020))
        add(storyPart(Material.OCHRE_FROGLIGHT, HUB_X, 0.368, 0.143, 0.058, 0.054, 0.021))
        add(storyPart(Material.RED_NETHER_BRICKS, HUB_X, 0.613, 0.025, 0.254, 0.052, 0.258))
        add(storyPart(Material.BRICKS, HUB_X, 0.664, 0.025, 0.148, 0.058, 0.169))
        add(storyPart(Material.DARK_OAK_WOOD, HUB_X, HUB_Y, 0.204, 0.079, 0.079, 0.244))
        add(storyPart(Material.GOLD_BLOCK, HUB_X, HUB_Y, 0.331, 0.049, 0.049, 0.026, PI / 4))
    }

    private val firstPaddle = island.size + 19
    private val firstSail = firstPaddle + 4 * 5
    private val firstPuff = firstSail + 4 * 2
    override fun partCount(shape: AuroraShape) = firstPuff + 4

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val phase = TURN * t
        val stroke = phase * 3
        val p = when {
            index < island.size -> island[index]
            index < firstPaddle -> head(index - island.size, phase, t)
            index < firstSail -> paddle(index - firstPaddle, stroke)
            index < firstPuff -> sail(index - firstSail, phase)
            else -> smoke(index - firstPuff, t)
        }
        val roll = 0.031 * sin(phase * 2 - 0.46) + 0.014 * sin(stroke)
        val x = 0.061 * sin(phase - 0.53)
        val y = 0.052 * sin(phase * 2) + 0.015 * cos(stroke - 0.8)
        val c = p.center
        return AuroraMiniaturePart(p.material, AuroraOffset(x + c.x * cos(roll) - c.y * sin(roll),
            y + c.y * cos(roll) + c.x * sin(roll), c.z + 0.019 * cos(phase)),
            Quaternionf().rotationZ(roll.toFloat()).mul(p.rotation), Vector3f(p.scale), cyclePhase = p.cyclePhase)
    }

    private fun head(slot: Int, phase: Double, t: Double): AuroraMiniaturePart {
        val look = sin(phase - 0.33)
        val pose = Quaternionf().rotationZ((0.07 * sin(phase * 2 - 0.7)).toFloat())
            .rotateY((-0.23 + 0.137 * look).toFloat())
        fun piece(m: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
            roll: Double = 0.0): AuroraMiniaturePart {
            val offset = pose.transform(Vector3f(x.toFloat(), y.toFloat(), z.toFloat()))
            return AuroraMiniaturePart(m, AuroraOffset(1.093 + 0.028 * look + offset.x,
                -0.133 + 0.037 * sin(phase * 2 - 0.51) + offset.y, 0.083 + offset.z),
                pose.rotateZ(roll.toFloat()), Vector3f(w.toFloat(), h.toFloat(), d.toFloat()))
        }
        val skin = Material.MOSS_BLOCK
        val dark = Material.BLACK_CONCRETE
        val sand = Material.SMOOTH_SANDSTONE
        when (slot) {
            0 -> return piece(skin, -0.02, 0.0, 0.0, 0.495, 0.357, 0.489)
            1 -> return piece(Material.LIME_TERRACOTTA, -0.044, 0.179, 0.0, 0.362, 0.075, 0.400)
            2 -> return piece(skin, 0.216, -0.026, 0.0, 0.200, 0.217, 0.385)
            3 -> return piece(sand, 0.046, -0.155, 0.0, 0.494, 0.099, 0.437)
            4 -> return piece(dark, 0.203, -0.095, 0.0, 0.217, 0.026, 0.501)
            5 -> return piece(dark, 0.074, -0.082, 0.247, 0.072, 0.026, 0.028, -0.43)
            6 -> return piece(Material.GREEN_TERRACOTTA, 0.28, 0.021, 0.198, 0.041, 0.035, 0.021)
            13, 14, 15 -> return piece(Material.LIME_WOOL, -0.17 + (slot - 13) * 0.052,
                if (slot == 14) -0.054 else -0.024, 0.246, 0.028, 0.028, 0.020)
            16 -> return piece(sand, -0.030, 0.128, 0.248, 0.152, 0.026, 0.029, 0.112)
            17 -> return piece(Material.GREEN_TERRACOTTA, 0.28, 0.021, -0.198, 0.041, 0.035, 0.021)
            18 -> return piece(dark, 0.074, -0.082, -0.247, 0.072, 0.026, 0.028, -0.43)
        }
        val side = if (slot < 10) 1.0 else -1.0
        val blink = storyBeat(t, 0.193, 0.207) - storyBeat(t, 0.214, 0.230) +
            storyBeat(t, 0.747, 0.764) - storyBeat(t, 0.771, 0.788)
        val open = 1.0 - 0.90 * blink
        return when ((slot - 7) % 3) {
            0 -> piece(Material.YELLOW_TERRACOTTA, 0.012, 0.036, side * 0.25, 0.148, 0.144 * open, 0.034)
            1 -> piece(dark, 0.021, 0.038, side * 0.268, 0.113, 0.112 * open, 0.027)
            else -> piece(Material.SNOW_BLOCK, 0.043, 0.038 + 0.023 * open, side * 0.286,
                0.041 * open, 0.041 * open, 0.016)
        }
    }

    private fun paddle(slot: Int, stroke: Double): AuroraMiniaturePart {
        val front = slot < 10
        val side = if (slot / 5 % 2 == 0) 1.0 else -1.0
        val beat = stroke + (if (front) 0.0 else 1.48) + (if (side > 0) 0.0 else 0.88)
        // The far foreflipper reaches ahead as the near one sweeps back below the shell.
        val angle = when {
            !front -> -0.35 - 0.66 * side + 0.26 * sin(beat)
            side > 0 -> -0.62 + 0.38 * sin(beat)
            else -> 0.76 + 0.25 * sin(beat)
        }
        val bend = angle + (if (side > 0) -0.26 else 0.075) + 0.14 * sin(beat - 0.8)
        val rootX = if (front) 0.482 else -0.778
        val rootY = -0.275
        val length = if (front) 0.217 else 0.168
        val blade = if (front) 0.269 else 0.229
        val jointX = rootX + length * sin(angle)
        val jointY = rootY - length * cos(angle)
        val kind = slot % 5
        if (kind == 0) return storyPart(Material.GREEN_WOOL, (rootX + jointX) / 2, (rootY + jointY) / 2,
            side * 0.386, 0.154, length + 0.084, 0.206, angle, pitch = -side * 0.36)
        val reach = blade * when (kind) {
            1 -> 0.39
            2 -> 0.89
            3 -> 0.16
            else -> 0.52
        }
        val mark = kind >= 3
        val tip = kind == 2
        val across = if (kind == 3) -0.037 else if (kind == 4) 0.021 else 0.0
        val x = jointX + reach * sin(bend) + across * cos(bend)
        val y = jointY - reach * cos(bend) + across * sin(bend)
        val w = if (mark) 0.044 else if (tip) 0.104 else 0.184
        val h = if (mark) 0.056 else blade * (if (tip) 0.38 else 0.84)
        val material = if (mark) Material.LIME_TERRACOTTA else if (tip) Material.GREEN_WOOL else Material.MOSS_BLOCK
        return storyPart(material, x, y, side * (if (mark) 0.595 else 0.525), w, h,
            if (mark) 0.025 else 0.130, bend)
    }

    private fun sail(slot: Int, phase: Double): AuroraMiniaturePart {
        val angle = PI / 4 + slot / 2 * PI / 2 - 2 * phase - 0.11 * sin(phase * 2)
        val cloth = slot % 2 == 1
        val reach = if (cloth) 0.186 else 0.138
        val across = if (cloth) 0.029 else 0.0
        return storyPart(if (cloth) Material.WHITE_WOOL else Material.SPRUCE_PLANKS,
            HUB_X + reach * cos(angle) - across * sin(angle), HUB_Y + reach * sin(angle) + across * cos(angle),
            if (cloth) 0.260 else 0.286, if (cloth) 0.172 else 0.277,
            if (cloth) 0.061 else 0.022, 0.026, angle)
    }

    private fun smoke(slot: Int, t: Double): AuroraMiniaturePart {
        val u = (4 * t + slot * 0.25) % 1.0
        val visible = storyBeat(u, 0.035, 0.14) - storyBeat(u, 0.68, 0.968)
        val size = (0.037 + 0.059 * u) * visible
        return storyPart(Material.WHITE_WOOL, CHIMNEY - 0.27 * u * u, 0.568 + 0.218 * u,
            0.032 + 0.034 * sin(TURN * u), size, size * 0.85, size, -0.37 * u, cyclePhase = u)
    }
}

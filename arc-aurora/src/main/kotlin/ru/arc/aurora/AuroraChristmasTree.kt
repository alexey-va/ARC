package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A single shooting star weaves up the garlands, lighting each bulb it passes, then crowns the fir. */
internal object AuroraChristmasTree : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val DESCENT = 0.145
    private const val CLIMB = 0.649
    private const val CROWN = 0.735
    private const val STAR_PARTS = 11
    private const val FLAKES = 10

    private class Tier(val radius: Double, val base: Double, val lights: Int)
    private val tiers = listOf(Tier(0.890, -0.598, 7), Tier(0.685, -0.255, 6),
        Tier(0.488, 0.062, 5), Tier(0.303, 0.337, 4))
    private val colors = listOf(Material.RED_WOOL, Material.GOLD_BLOCK, Material.LIGHT_BLUE_WOOL,
        Material.PINK_WOOL, Material.ORANGE_CONCRETE, Material.SEA_LANTERN)
    private val crown = AuroraOffset(0.0, 0.903, 0.098)

    private val tree = buildList {
        // Snow shelf and presents. Each bow has two ears, tilted away from its ribbon.
        add(storyPart(Material.LIGHT_BLUE_TERRACOTTA, 0.0, -1.082, 0.0, 1.142, 0.122, 0.585))
        add(storyPart(Material.WHITE_CONCRETE, 0.0, -1.028, 0.0, 1.521, 0.105, 0.661))
        add(storyPart(Material.SNOW_BLOCK, 0.0, -0.987, 0.0, 1.737, 0.082, 0.716))
        add(storyPart(Material.STRIPPED_SPRUCE_WOOD, 0.0, -0.702, 0.0, 0.229, 0.556, 0.220))
        for (box in 0..2) {
            val x = when (box) { 0 -> -0.496; 1 -> 0.311; else -> 0.625 }
            val z = when (box) { 0 -> 0.217; 1 -> 0.238; else -> 0.163 }
            val ribbon = if (box == 1) Material.SNOW_BLOCK else Material.GOLD_BLOCK
            val h = when (box) { 0 -> 0.185; 1 -> 0.158; else -> 0.204 }
            val y = -0.946 + h / 2
            val wrapping = when (box) { 0 -> Material.RED_WOOL; 1 -> Material.LIGHT_BLUE_WOOL; else -> Material.PURPLE_WOOL }
            add(storyPart(wrapping, x, y, z, 0.289, h, 0.231))
            add(storyPart(ribbon, x, y, z, 0.044, h + 0.011, 0.241))
            add(storyPart(ribbon, x, y + 0.021, z, 0.299, 0.035, 0.246))
            for (sign in listOf(-1.0, 1.0)) {
                add(storyPart(ribbon, x + sign * 0.051, y + h / 2 + 0.025, z,
                    0.122, 0.045, 0.108, sign * 0.39))
            }
        }

        for ((tier, row) in tiers.withIndex()) {
            val w = row.radius
            val y = row.base
            val slope = atan2(0.304, 0.795 * w)
            val length = hypot(0.304, 0.795 * w)
            add(storyPart(Material.DARK_PRISMARINE, 0.0, y + 0.074, 0.0, w * 1.50, 0.214, w * 0.835))
            add(storyPart(Material.GREEN_WOOL, 0.0, y + 0.224, 0.0, w * 0.735, 0.254, w * 0.731))
            for (sign in listOf(-1.0, 1.0)) {
                // Three depths of overlapping boughs keep ridges and dark notches under the snow.
                add(storyPart(Material.WARPED_PLANKS, sign * 0.585 * w, y + 0.148, -0.030,
                    length, 0.169, w * 0.693, -sign * slope))
                add(storyPart(Material.SNOW_BLOCK, sign * 0.760 * w, y + 0.155, 0.005,
                    length * 0.557, 0.062, w * 0.737, -sign * slope))
                add(storyPart(if (tier % 2 == 0) Material.GREEN_WOOL else Material.MOSS_BLOCK,
                    sign * 0.435 * w, y + 0.125, w * 0.217, length * 0.948, 0.155, w * 0.442, -sign * slope))
                add(storyPart(Material.DARK_PRISMARINE, sign * 0.328 * w, y + 0.072, w * 0.347,
                    length * 0.740, 0.104, w * 0.198, -sign * slope))
            }
        }
        add(storyPart(Material.GREEN_WOOL, 0.0, 0.666, 0.0, 0.176, 0.176, 0.176, PI / 4))
        add(storyPart(Material.SNOW_BLOCK, 0.0, 0.736, 0.0, 0.101, 0.101, 0.108, PI / 4))
    }

    // Alternate direction on every tier so the same star can travel the whole strand without a reset.
    private val bulbs = tiers.flatMapIndexed { tier, row ->
        List(row.lights) { i ->
            val x = (2.0 * i / (row.lights - 1) - 1.0) * (if (tier % 2 == 0) 1 else -1)
            AuroraOffset(0.845 * row.radius * x, row.base + 0.041 + (0.080 + 0.040 * row.radius) * x * x,
                0.465 * row.radius + 0.024)
        }
    }

    private val garland = bulbs.zipWithNext().mapNotNull { (a, b) ->
        if (a.z != b.z) return@mapNotNull null
        val dx = b.x - a.x
        val dy = b.y - a.y
        storyPart(Material.GOLD_BLOCK, (a.x + b.x) / 2, (a.y + b.y) / 2, a.z,
            hypot(dx, dy) + 0.010, 0.018, 0.019, atan2(dy, dx))
    }

    private val lightsStart = tree.size + garland.size
    private val starStart = lightsStart + 2 * bulbs.size
    private val snowStart = starStart + STAR_PARTS

    override fun partCount(shape: AuroraShape) = snowStart + FLAKES

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        if (index >= snowStart) return flake(index - snowStart, t)
        val piece = when {
            index < tree.size -> tree[index]
            index < lightsStart -> garland[index - tree.size]
            index < starStart -> bulb(index - lightsStart, t)
            else -> star(index - starStart, t)
        }
        // Rotate the entire assembly together. The guiding star and the lamps stay on the same thread.
        val q = Quaternionf().rotationY((0.226 * sin(TURN * t)).toFloat())
        val p = piece.center
        val center = q.transform(Vector3f(p.x.toFloat(), p.y.toFloat(), p.z.toFloat()))
        return AuroraMiniaturePart(piece.material, AuroraOffset(center.x.toDouble(),
            center.y + 0.038 * sin(2 * TURN * t), center.z.toDouble()), q.mul(piece.rotation), Vector3f(piece.scale))
    }

    private fun bulb(slot: Int, t: Double): AuroraMiniaturePart {
        val n = slot / 2
        val p = bulbs[n]
        val strike = DESCENT + (CLIMB - DESCENT) * n / (bulbs.size - 1)
        val lit = storyBeat(t, strike - 0.010, strike + 0.011) - storyBeat(t, 0.91, 0.993)
        val flash = storyBeat(t, strike - 0.005, strike + 0.014) - storyBeat(t, strike + 0.014, strike + 0.052)
        val size = 0.026 + lit * (0.072 + 0.012 * sin(6 * TURN * t + 2.365 * n)) + flash * 0.036
        return if (slot % 2 == 0) {
            storyPart(colors[n % colors.size], p.x, p.y, p.z + 0.023, size, size, size, PI / 4)
        } else {
            val glint = size * lit * 0.360
            storyPart(Material.OCHRE_FROGLIGHT, p.x - size * 0.085, p.y + size * 0.087, p.z + 0.023 + size * 0.51,
                glint, glint, glint, PI / 4)
        }
    }

    private fun trail(t: Double): AuroraOffset {
        if (t >= CROWN) return crown
        if (t < DESCENT) {
            val u = storyBeat(t, 0.0, DESCENT)
            val start = bulbs.first()
            return AuroraOffset(start.x * u - 0.610 * sin(PI * u), crown.y + (start.y - crown.y) * u,
                crown.z + (start.z + 0.122 - crown.z) * u)
        }
        if (t >= CLIMB) {
            val u = storyBeat(t, CLIMB, CROWN)
            val last = bulbs.last()
            return AuroraOffset(last.x * (1 - u), last.y + (crown.y - last.y) * u,
                last.z + 0.122 + (crown.z - last.z - 0.122) * u)
        }
        val step = (t - DESCENT) * (bulbs.size - 1) / (CLIMB - DESCENT)
        val a = bulbs[step.toInt()]
        val b = bulbs[step.toInt() + 1]
        val u = step - step.toInt()
        return AuroraOffset(a.x + (b.x - a.x) * u, a.y + (b.y - a.y) * u,
            a.z + (b.z - a.z) * u + 0.122)
    }

    // Five broad gold rays and a smaller, pale centre come to rest above the snow cap.
    private fun star(slot: Int, t: Double): AuroraMiniaturePart {
        val p = trail(t)
        val flight = storyBeat(t, 0.0, 0.074) - storyBeat(t, CLIMB, CROWN)
        val bloom = storyBeat(t, 0.669, CROWN) - storyBeat(t, CROWN, 0.860)
        val radius = 0.224 - 0.121 * flight + 0.067 * bloom + 0.009 * sin(5 * TURN * t)
        val turn = 2.0 * TURN * storyBeat(t, 0.0, CROWN)
        if (slot == 0) return storyPart(Material.OCHRE_FROGLIGHT, p.x, p.y, p.z + 0.036,
            0.51 * radius, 0.51 * radius, 0.42 * radius, PI / 4 + turn)
        val ray = (slot - 1) / 2
        val angle = TURN * ray / 5 + turn
        val tip = slot % 2 == 0
        val r = radius * (if (tip) 0.799 else 0.413)
        return storyPart(if (tip) Material.YELLOW_WOOL else Material.GOLD_BLOCK,
            p.x - r * sin(angle), p.y + r * cos(angle), p.z + 0.001 * ray,
            radius * (if (tip) 0.292 else 0.472), radius * (if (tip) 0.292 else 0.571), radius * 0.39, angle + if (tip) PI / 4 else 0.0)
    }

    private fun flake(slot: Int, t: Double): AuroraMiniaturePart {
        val u = (2 * t + slot * 0.382) % 1.0
        val size = (0.041 + 0.015 * sin(slot * 6.7)) * storyBeat(u, 0.0, 0.096) * storyBeat(1 - u, 0.0, 0.130)
        val side = if (slot % 2 == 0) 1.0 else -1.0
        return storyPart(Material.SEA_LANTERN, side * (0.772 + slot * 0.033) + 0.109 * sin(TURN * u + slot),
            1.072 - 2.098 * u, -0.14 - 0.032 * slot, size, size, size, PI / 4 + u, cyclePhase = u)
    }
}

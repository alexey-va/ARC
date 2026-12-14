package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** A single diagonal cut opens into a depth-black seam, snaps shut and sheds its rim. */
internal fun bladeRiftParts(age: Int): List<StaffDisplayPart> {
    if (age !in 0 until 16) return emptyList()
    val open = ((age + 1) / 5f).coerceAtMost(1f)
    val snap = ((age - 7) / 4f).coerceIn(0f, 1f)
    val split = open * (1f - snap * snap)
    val fade = ((16 - age) / 6f).coerceAtMost(1f)
    val follow = ((age - 4) / 12f).coerceIn(0f, 1f)
    val plane = Quaternionf().rotateZ(-.58f - .09f * follow).rotateY(-.16f)
    fun at(x: Float, y: Float, z: Float) = plane.transform(Vector3f(x, y, z)).add(0f, .20f, -.34f)
    val half = (.91f + .62f * open) * (.68f + .32f * fade)
    return buildList(34) {
        fun piece(id: String, mat: Material, center: Vector3f, size: Vector3f, twist: Float = 0f, roll: Float = 0f) {
            add(StaffDisplayPart(mat, center, size, Quaternionf(plane).rotateZ(twist).rotateX(roll), identity = id))
        }
        // Five faceted panes with a fine lavender lip on each bank of the cut.
        repeat(5) { i ->
            val t = (i - 2) * .4f
            val x = half * t
            val w = (.022f + .19f * (1 - abs(t)) * split) * fade
            val slope = if (i == 2) 0f else if (t < 0f) .13f else -.13f
            piece("void:$i", Material.BLACK_CONCRETE, at(x, 0f, .013f),
                Vector3f(half * .43f, 2 * w, .069f * fade))
            for (sign in listOf(-1, 1)) {
                val edge = if (i == 2 || sign == 1 && i % 2 == 0) Material.PEARLESCENT_FROGLIGHT
                    else Material.PURPLE_CONCRETE
                piece("rim:$i:$sign", edge, at(x, w * sign, -.037f),
                    Vector3f(half * .43f, .057f * fade, .051f * fade), slope * sign * split)
            }
        }
        // A four-point glint runs to the end and returns along the cut as it seals.
        val head = half * (1f - 2f * open + 1.8f * snap)
        val flare = (.17f + .39f * abs(1f - 2f * open) + .17f * snap) * fade
        repeat(2) { axis ->
            piece("flare:$axis", Material.SEA_LANTERN, at(head, 0f, -.12f),
                Vector3f(flare * if (axis == 0) 1.55f else 1f, .06f * fade, .065f * fade),
                .17f + axis * (PI / 2).toFloat() + age * .056f)
        }
        repeat(12) { i ->
            val sign = if (i % 2 == 0) 1f else -1f
            val t = (i / 2 - 2.5f) * .32f + sign * .048f
            val reach = (.14f + (i * 3 % 5) * .078f + (1f - abs(t)) * .2f)
            val arc = (split + follow * 1.13f) * reach
            val size = (.018f + .125f * open) * fade
            val spin = sin(i * 3.8).toFloat()
            val m = when (i % 3) {
                0 -> Material.AMETHYST_BLOCK
                1 -> Material.MAGENTA_CONCRETE
                else -> Material.CRYING_OBSIDIAN
            }
            piece("splinter:$i", m, at(half * t + spin * follow * .21f, sign * (.05f + arc),
                spin * (.12f + follow * .26f)), Vector3f(size * (1.7f + spin * .6f), size * .57f, size * .85f),
                sign * (.21f + .08f * age) + spin * .36f, spin * .12f * age)
        }
    }
}

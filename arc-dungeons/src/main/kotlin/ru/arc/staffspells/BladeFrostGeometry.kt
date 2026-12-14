package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun bladeFrostEase(value: Double): Double {
    val t = value.coerceIn(0.0, 1.0)
    return t * t * (3 - 2 * t)
}

/** The jaw is the pivot. Its upper and lower teeth travel on separate arcs through the bite. */
internal fun bladeWolfParts(age: Int): List<StaffDisplayPart> {
    if (age !in 0..15) return emptyList()
    val emerge = bladeFrostEase(age / 3.5)
    val pounce = bladeFrostEase((age - 3.0) / 5.0)
    val snap = bladeFrostEase((age - 5.0) / 3.0)
    val scatter = bladeFrostEase((age - 8.0) / 7.0)
    val mass = emerge * (1 - bladeFrostEase((age - 8.0) / 3.5))
    val edge = emerge * (1 - bladeFrostEase((age - 10.0) / 5.0))
    val bite = (.22 + .34 * emerge) * (1 - snap) + .035 * snap
    val scale = .48 + .52 * emerge - .12 * snap
    val origin = Vector3f((.834 - .431 * pounce).toFloat(), (.27 + .094 * emerge - .234 * pounce).toFloat(),
        (-.49 - .094 * pounce).toFloat())
    val yaw = .305 + .113 * pounce
    val tilt = -.19 + .32 * pounce
    val white = Material.SNOW_BLOCK
    val blue = Material.BLUE_ICE
    val ink = Material.BLUE_CONCRETE
    val glass = Material.BLUE_STAINED_GLASS
    return buildList(36) {
        fun stroke(id: String, mat: Material, x0: Double, y0: Double, x1: Double, y1: Double,
            width: Double, z: Double = .0, depth: Double = .15, jaw: Boolean = false, fade: Double = edge) {
            val x = (x0 + x1) * .5
            val y = (y0 + y1) * .5
            val rotation = Quaternionf().rotationY(yaw.toFloat()).rotateZ((tilt + if (jaw) bite else .0).toFloat())
            val center = Vector3f((x * (scale + .61 * scatter)).toFloat(), (y * (scale + .48 * scatter)).toFloat(),
                (z * (scale + 1.51 * scatter)).toFloat()).rotate(rotation).add(origin)
            val length = hypot(x1 - x0, y1 - y0)
            val size = Vector3f((length + .022).toFloat(), width.toFloat(), depth.toFloat())
                .mul((scale * fade).coerceAtLeast(.001).toFloat())
            add(StaffDisplayPart(mat, center, size, rotation.rotateZ(atan2(y1 - y0, x1 - x0).toFloat()),
                identity = "wolf:$id"))
        }

        // Cobalt facets give the white contour a dark silhouette against sky and snow.
        stroke("mask", glass, .39, .28, -.31, .26, .49, .0, .39, fade = mass)
        stroke("ruff", glass, .39, .07, -.11, -.03, .32, .03, .36, fade = mass)
        stroke("snout", blue, -.29, .16, -.83, .12, .17, .0, .31, fade = mass)
        stroke("bridge", blue, -.04, .42, -.35, .19, .23, .0, .37, fade = mass)
        stroke("nose", Material.BLACK_CONCRETE, -.80, .16, -.94, .13, .14, -.02, .34, fade = mass)
        stroke("brow", ink, .16, .43, -.26, .31, .145, -.225, .094, fade = mass)
        stroke("eye", Material.GOLD_BLOCK, .025, .387, -.155, .337, .074, -.282, .036, fade = mass)
        stroke("ear:frost", blue, -.13, .49, .09, .950, .112, .095)
        stroke("ear:back", ink, .09, .950, .24, .45, .12, .095)
        stroke("ear:rim", white, .12, .45, .48, .894, .108, -.09)
        stroke("ear:tip", blue, .48, .894, .435, .34, .116, -.09)
        stroke("ear:fold", ink, .302, .42, .434, .694, .122, -.09)
        stroke("forehead", white, .125, .575, -.13, .508, .09, -.12)
        stroke("stop", blue, -.13, .508, -.36, .26, .10, -.12)
        stroke("muzzle", white, -.36, .26, -.79, .205, .085, -.115)
        stroke("lip", ink, -.78, .051, -.12, .067, .071, -.09)
        stroke("fang:front", white, -.688, .074, -.64, -.151, .089, -.133)
        stroke("fang:back", white, -.367, .072, -.335, -.07, .068, -.136)
        stroke("jaw:hinge", glass, .147, .052, -.146, -.129, .206, .0, .33, jaw = true, fade = mass)
        stroke("jaw:lower", blue, -.07, -.13, -.768, -.117, .113, .01, .235, jaw = true)
        stroke("jaw:chin", white, -.765, -.117, -.857, -.043, .103, .01, .217, jaw = true)
        stroke("jaw:fang", white, -.772, -.08, -.765, .074, .063, -.118, jaw = true)

        stroke("mane:crest", blue, .435, .345, .57, .15, .137, .035)
        stroke("mane:turn", white, .57, .15, .305, .18, .082, -.037)
        stroke("mane:tuft", blue, .305, .18, .55, -.157, .121, -.032)
        stroke("mane:cut", white, .55, -.157, .107, -.022, .083, -.069)
        stroke("mane:throat", blue, .107, -.022, .205, -.36, .123, -.075)
        stroke("mane:neck", white, .205, -.36, -.174, -.071, .097, -.078)
        stroke("cheek", white, -.076, .17, .291, .264, .075, -.216)
        stroke("cheek:bolt", blue, .291, .264, .129, .116, .072, -.22)

        // The same branching discharge strikes the contact point, then forks away from the closed jaw.
        val flash = 1 - bladeFrostEase(age / 3.0) + bladeFrostEase((age - 6.0) / 2.0) *
            (1 - bladeFrostEase((age - 11.0) / 4.0))
        repeat(2) { side ->
            val sign = if (side == 0) 1.0 else -1.0
            val turn = sign * (1.03 - .30 * snap)
            val originX = -sign * scatter * .64
            val originY = sign * (.009 + .245 * scatter)
            fun spark(i: Int, x: Double, y: Double, dx: Double, dy: Double) {
                val center = Vector3f((originX + (x + .5 * dx) * turn).toFloat(),
                    (originY + (y + .5 * dy) * sign).toFloat(), (-.396 - side * .10 - .27 * scatter).toFloat())
                val delta = dx * turn
                val size = Vector3f((hypot(delta, dy) + .021).toFloat(), if (i == 1) .097f else .071f, .076f)
                    .mul(flash.coerceAtLeast(.001).toFloat())
                add(StaffDisplayPart(if (i == 1) blue else white, center, size,
                    Quaternionf().rotationZ(atan2(dy * sign, delta).toFloat()), identity = "wolf:flash:$side:$i"))
            }
            spark(0, .0, .0, -.38, .365)
            spark(1, -.38, .365, .285, -.076)
            spark(2, -.095, .289, -.568, .423)
        }
    }
}

/** Hinged crystal petals fold down in two staggered whorls. The same tips become the airborne shards. */
internal fun bladeLotusParts(age: Int): List<StaffDisplayPart> {
    if (age !in 0..15) return emptyList()
    val cut = 1 - bladeFrostEase(age / 4.0)
    val shatter = bladeFrostEase((age - 8.0) / 5.0)
    val fade = 1 - bladeFrostEase((age - 11.0) / 4.0)
    return buildList(36) {
        // The cut drives the eye down from the contact point to the flower's roots.
        repeat(3) { i ->
            val t = (i - 1) * .48
            val center = Vector3f((t * .67).toFloat(), (t - .397 * (1 - cut)).toFloat(), -.36f)
            val size = Vector3f(.68f, if (i == 1) .119f else .064f, .083f).mul(cut.coerceAtLeast(.001).toFloat())
            add(StaffDisplayPart(if (i == 1) Material.PEARLESCENT_FROGLIGHT else Material.DIAMOND_BLOCK,
                center, size, Quaternionf().rotationZ(.98f), identity = "lotus:cut:$i"))
        }

        repeat(2) { row ->
            val outer = row == 0
            repeat(6) { i ->
                val delay = row * 1.42 + (i % 2) * .52
                val grow = bladeFrostEase((age - delay) / 3.8)
                val open = bladeFrostEase((age - 1.2 - delay) / 4.5)
                val split = bladeFrostEase((age - 8.0 - .45 * (i % 3)) / 5.0)
                val phase = i * PI / 3.0 + row * PI / 6.0 + .11 + .045 * age
                val turn = phase - .19 * (1 - open) + .08 * split
                val root = if (outer) .22 else .18
                val pitch = 1.11 - (if (outer) .945 else .56) * open
                val bend = pitch + (if (outer) .506 else .46) * open
                val stem = (if (outer) .671 else .54) * grow
                val baseY = -.796 + .054 * row
                val lift = sin(PI * split) * (.5 + (i % 3) * .101)
                val blade = grow * (1 - .67 * split) * fade
                fun facet(label: String, mat: Material, r: Double, y: Double, angle: Double,
                    width: Double, length: Double, tip: Boolean) {
                    val center = Vector3f((sin(turn) * r).toFloat(), y.toFloat(), (cos(turn) * r).toFloat())
                    val size = Vector3f((width * (1 - .68 * split)).toFloat(), if (tip) .112f else .15f, length.toFloat())
                        .mul(blade.coerceAtLeast(.001).toFloat())
                    val rotation = Quaternionf().rotationY(turn.toFloat()).rotateX(-angle.toFloat())
                        .rotateY(if (tip) (PI / 4).toFloat() else .0f)
                        .rotateZ(((if (i % 2 == 0) 1 else -1) * (split * 1.82 + .056)).toFloat())
                    add(StaffDisplayPart(mat, center, size, rotation, identity = "lotus:$row:$i:$label"))
                }
                val bladeR = root + cos(pitch) * stem
                val bladeY = baseY + sin(pitch) * stem
                facet("base", if (outer) Material.BLUE_ICE else Material.DIAMOND_BLOCK,
                    root + cos(pitch) * stem * .5 + .31 * split, baseY + sin(pitch) * stem * .5 + .56 * lift,
                    pitch - .81 * split, if (outer) .601 else .426, if (outer) .739 else .66, false)
                val reach = (if (outer) .22 else .14) * grow
                val side = if (outer) .736 else .514
                facet("point", if (outer) Material.DIAMOND_BLOCK else Material.ICE,
                    bladeR + cos(bend) * reach + .35 * split, bladeY + sin(bend) * reach + lift,
                    bend + 1.09 * split, side, side, true)
            }
        }

        repeat(6) { i ->
            val a = i * PI / 3 + .11 + .045 * age
            val bloom = bladeFrostEase((age - 2.6) / 3.9)
            val radius = .237 + (.099 + .41 * shatter) * bloom
            val rose = Vector3f((sin(a) * radius).toFloat(),
                (-.74 + .471 * bloom + .76 * shatter).toFloat(), (cos(a) * radius).toFloat())
            val size = (.379 * bloom * (1 - .57 * shatter) * fade).coerceAtLeast(.001).toFloat()
            val rotation = Quaternionf().rotationY(a.toFloat()).rotateX((-1.37 + .31 * bloom + shatter).toFloat())
                .rotateY((PI / 4).toFloat())
            add(StaffDisplayPart(if (i % 2 == 0) Material.PINK_CONCRETE else Material.PINK_STAINED_GLASS,
                rose, Vector3f(size, size * .5f, size), rotation, identity = "lotus:heart:$i"))
        }
        repeat(3) { i ->
            val a = i * PI * 2 / 3 + .19
            val bloom = bladeFrostEase((age - 3.0) / 4.0)
            val radius = .25 + .49 * shatter
            val center = Vector3f((sin(a) * radius).toFloat(),
                (-.66 + .521 * bloom + (1.21 - .21 * i) * shatter).toFloat(), (cos(a) * radius).toFloat())
            val size = Vector3f(.096f, .216f, .101f).mul((bloom * fade).coerceAtLeast(.001).toFloat())
            val rotation = Quaternionf().rotationY(a.toFloat()).rotateX((.32 + 1.72 * shatter).toFloat())
            add(StaffDisplayPart(Material.PEARLESCENT_FROGLIGHT, center, size, rotation, identity = "lotus:spark:$i"))
        }
    }
}

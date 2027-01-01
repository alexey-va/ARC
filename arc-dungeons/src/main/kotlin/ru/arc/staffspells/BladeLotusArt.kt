package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.eliteloot.BladeStyle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private fun lotusEase(value: Double): Double {
    val t = value.coerceIn(0.0, 1.0)
    return t * t * (3 - 2 * t)
}

private fun MutableList<StaffDisplayPart>.crystal(
    key: String, material: Material, center: Vector3f, rotation: Quaternionf,
    x: Double, y: Double, z: Double, size: Double,
) {
    val dimensions = Vector3f((x * size).coerceAtLeast(.001).toFloat(),
        (y * size).coerceAtLeast(.001).toFloat(), (z * size).coerceAtLeast(.001).toFloat())
    add(StaffDisplayPart(material, center, dimensions, rotation, identity = "lotus:art:$key"))
}

/** Both whorls rise from the cast floor. The smaller rose petals belong to the mobs' feet. */
internal fun bladeLotusArt(age: Int, move: BladeMove, points: List<Vector3f>, end: Vector3f): List<StaffDisplayPart> {
    if (age !in 0 until move.duration) return emptyList()
    if (move == BladeMove.COUNTER) return lotusRiposte(age, points.firstOrNull() ?: end)
    val awake = move == BladeMove.AWAKENED
    val hit = bladeContactTick(BladeStyle.LOTUS, move, 0)
    val close = if (awake) lotusEase((age - 10.0) / 8.0) else 0.0
    // The last compressed pose is t18. The first t20 keyframe is already in fast outward flight.
    val flight = if (awake) ((age - 18.0) / 11.0).coerceIn(0.0, 1.0)
        else ((age - 12.0) / 10.0).coerceIn(0.0, 1.0)
    val scatter = if (awake) 1 - (1 - flight) * (1 - flight) * (1 - flight) else lotusEase(flight)
    val lift = 4 * flight * (1 - flight)
    val fade = 1 - lotusEase((age - move.duration + 9.0) / 7.0)
    return buildList(48) {
        repeat(8) { i ->
            val start = i * .82
            val grow = lotusEase((age + .85 - start) / 4.9)
            val open = lotusEase((age - start) / 4.1)
            val swing = lotusEase((age + 2.1 - start) / 2.4)
            val alternate = i % 2 == 0
            val high = if (alternate) 1.0 else .86
            // Open a sight line between the two front petals even at maximum compression.
            val gap = when (i) { 0 -> -.31; 1 -> .31; 2 -> .12; 7 -> -.12; else -> .0 }
            val angle = (i - .5) * PI / 4 + gap * close
            val yaw = angle - .24 * (1 - open)
            val turn = Quaternionf().rotationY(yaw.toFloat())
            fun radial(r: Double, y: Double, offset: Double = .0) =
                Vector3f((sin(yaw + offset) * r).toFloat(), y.toFloat(), (cos(yaw + offset) * r).toFloat())

            val pitch = .14 + close * .43
            val hinge = .79 + 1.24 * grow * cos(pitch)
            val height = .105 + 1.24 * grow * sin(pitch)
            val stem = grow * fade * (1 - .94 * scatter)
            crystal("leaf:$i:heel", Material.BLUE_ICE, radial((.79 + hinge) * .5, (.105 + height) * .5),
                Quaternionf(turn).rotateX(-pitch.toFloat()), .80, .19, 1.32, stem)

            // The diagonal of a diamond block forms a point. It hinges at the end of the blue heel.
            val curl = .99 - open * .42 + (if (alternate) .0 else .11) + 1.48 * close
            val reach = .64 * high * grow
            val kick = if (awake) 2.05 + (i % 3) * .30 else .42
            val radius = hinge + reach * cos(curl) + kick * scatter
            val y = height + reach * sin(curl) + lift * (if (awake) 1.10 + i % 3 * .38 else .49)
            val point = radial(radius, y, scatter * (if (alternate) -.19 else .19))
            val axis = Quaternionf(turn).rotateX((-curl + scatter * (if (alternate) 1.7 else -1.35)).toFloat())
            val size = grow * high * fade * (1 - .74 * scatter)
            crystal("leaf:$i:point", Material.DIAMOND_BLOCK, point, Quaternionf(axis).rotateY((PI / 4).toFloat()),
                1.055 * (1 - .78 * scatter), .185, 1.055 * (1 + .26 * scatter), size)

            // The arc settles onto a bevel of each diamond. The bright rim breaks free at impact.
            val stroke = radial(1.34 + .14 * swing, .95 - .53 * swing, -.29 * (1 - swing))
            val halfEdge = (.373 * size).toFloat()
            val spine = axis.transform(Vector3f(halfEdge, (.103 * size).toFloat(), halfEdge)).add(point)
            if (scatter > 0) spine.add(radial(.62 * scatter, .43 * lift))
            val edge = Quaternionf(axis).rotateY((-PI / 4).toFloat())
            val ridge = Quaternionf(turn).rotateY((PI * .5).toFloat()).slerp(edge, open.toFloat())
            // Opening the awakened flower is preparation. Only its shattering stroke peaks.
            val flash = if (age == hit) 2.45 else 1.0
            crystal("leaf:$i:edge", Material.PEARLESCENT_FROGLIGHT, stroke.lerp(spine, open.toFloat()), ridge,
                .075 * flash, .066 * flash, 1.055 * high, swing * fade * (1 - .56 * scatter))

            val inner = lotusEase((age - start - .4) / 3.7)
            // The forward sepal skips low across the floor instead of flying up across the target.
            val slant = if (i == 0) .53 else .72 + .15 * high + close * .26
            val mid = .53 * inner
            val hop = if (i == 0) .24 else if (awake) 1.20 else .40
            val ice = radial(1.11 + mid * cos(slant) + scatter * (.92 + .28 * (i % 3)),
                .125 + mid * sin(slant) + lift * hop, PI / 8)
            crystal("leaf:$i:inner", Material.ICE, ice, Quaternionf(turn).rotateY((PI / 8).toFloat())
                .rotateX((-slant - scatter * 1.85).toFloat()).rotateY((PI / 4).toFloat()),
                .87, .139, .87, inner * fade * (1 - .78 * scatter))
        }

        // Two pairs of folded petals per target. The near pair stays below the waist, leaving a sight line.
        val rise = lotusEase((age - 5.0) / 5.0)
        for (index in 0 until minOf(4, points.size)) {
            val foot = points[index]
            val yaw = atan2(foot.x, foot.z)
            repeat(4) { i ->
                val side = if (i % 2 == 0) -1 else 1
                val back = i < 2
                val pitch = if (back) .88 + 1.12 * close else .72 + .69 * close
                val reach = (if (back) .475 + .45 * close else .26 + .11 * close) * rise
                val across = (if (back) .36 + .27 * close else .065) + cos(pitch) * reach
                val offset = Vector3f((side * (across + scatter * (if (back) 1.32 else .69))).toFloat(),
                    (.08 + sin(pitch) * reach + lift * (if (back) 1.24 else .67)).toFloat(),
                    ((if (back) .14 else -.32) * (1 + scatter)).toFloat()).rotateY(yaw).add(foot)
                val rotation = Quaternionf().rotationY(yaw + side * 1.57f)
                    .rotateX((-pitch + scatter * side * 2.05).toFloat()).rotateY((PI / 4).toFloat())
                val width = reach * 1.46
                crystal("bud:$index:$i", if (back) Material.ICE else Material.PINK_STAINED_GLASS,
                    offset, rotation, width, .145 * rise, width, fade * (1 - .72 * scatter))
            }
        }
    }
}

/** A cross-cut at the instant of the parry opens into two serrated fans at the victim's flanks. */
private fun lotusRiposte(age: Int, foot: Vector3f): List<StaffDisplayPart> = buildList(40) {
    val yaw = atan2(foot.x, foot.z)
    val flare = lotusEase((age + 1.0) / 4.4)
    val split = lotusEase((age - 4.0) / 7.0)
    val fade = 1 - lotusEase((age - 7.0) / 7.0)
    val flash = 1 - lotusEase(age / 5.0)
    repeat(2) { half ->
        val side = if (half == 0) -1 else 1
        fun place(x: Double, y: Double, z: Double) =
            Vector3f((side * x).toFloat(), y.toFloat(), z.toFloat()).rotateY(yaw).add(foot)
        repeat(5) { i ->
            val angle = .62 + (i - 2) * (.108 + .26 * flare) - .31 * split
            val length = (if (i % 2 == 0) 1.39 else .91) * (.36 + .64 * flare) * (1 - .63 * split)
            val tilt = (i - 2) * .21
            val origin = place(.18 + .16 * flare + split * (.51 + i * .13),
                .54 + .23 * split + .36 * sin(PI * split), -.16 + i * .064 + tilt * split)
            val axis = Quaternionf().rotationY(yaw + side * tilt.toFloat())
                .rotateZ((side * angle).toFloat())
            fun at(along: Double, above: Double = .0) =
                axis.transform(Vector3f((side * along * length).toFloat(), above.toFloat(), 0f)).add(origin)
            val tumble = Quaternionf(axis).rotateX((side * split * 2.34).toFloat())
            val size = (.58 + flare * .42) * (1 - .5 * split) * fade
            crystal("fan:$half:$i:rib", Material.BLUE_ICE, at(.37), axis,
                length * .82, .225, .18, fade)
            crystal("fan:$half:$i:point", Material.DIAMOND_BLOCK, at(.82),
                Quaternionf(tumble).rotateZ((PI / 4).toFloat()), .46, .46, .12, size)
            crystal("fan:$half:$i:edge", if (i % 2 == 0) Material.SNOW_BLOCK else Material.ICE,
                at(.57, .112 * size), tumble, length * .77, .063, .095, fade)
        }
        repeat(4) { i ->
            val d = (i - 1.5) * .43
            val size = if (i == 1 || i == 2) 1.0 else .53
            crystal("cut:$half:$i", if (i % 2 == 0) Material.SNOW_BLOCK else Material.PEARLESCENT_FROGLIGHT,
                place(d + .46 * flare, .92 + d * .72 - .15 * flare, -.31 - half * .105),
                Quaternionf().rotationY(yaw).rotateZ(side * .624f), .57, .14 * size, .11 * size, flash)
        }
        crystal("heart:$half", Material.PINK_CONCRETE, place(.28 + split, .52 + .56 * flare, -.19),
            Quaternionf().rotationY(yaw).rotateZ((side * (.72 + 2.30 * split)).toFloat()),
            .225, .225, .12, fade)
    }
}

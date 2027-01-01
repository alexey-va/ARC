package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.eliteloot.BladeStyle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun huntEase(t: Double): Double {
    val u = t.coerceIn(0.0, 1.0)
    return u * u * (3 - 2 * u)
}

internal fun bladeWolfArt(age: Int, move: BladeMove, points: List<Vector3f>, end: Vector3f): List<StaffDisplayPart> {
    if (age !in 0 until move.duration || points.size !in 1..3 || points.any { !it.isFinite } || !end.isFinite)
        return emptyList()
    if (move == BladeMove.COUNTER) return wolfCounter(age, points.first())
    val pack = move == BladeMove.AWAKENED
    return buildList(48) {
        if (pack) repeat(3) { wolf ->
            val target = minOf(wolf, points.lastIndex)
            huntWolf(age, wolf, points[target], bladeContactTick(BladeStyle.WOLF, move, target), wolf > points.lastIndex)
        }
        // Each leap starts at the last landing, not at the center of the preceding enemy.
        var start = Vector3f()
        for ((i, target) in points.withIndex()) {
            val approach = Vector3f(target).sub(start).apply { y = 0f }
            val yaw = atan2(approach.x, approach.z)
            val landing = when {
                i == points.lastIndex -> end
                approach.lengthSquared() < 1.1f * 1.1f -> start
                else -> Vector3f(target).sub(approach.normalize(.95f)).apply { y = start.y }
            }
            val hit = age - bladeContactTick(BladeStyle.WOLF, move, i)
            if (!pack) huntChain(i, hit, start, landing, target, yaw, huntEase((move.duration - 1.0 - age) / 4.0))
            huntStrike(i, hit, target, yaw, pack)
            start = landing
        }
    }
}

/** Local +Z is the nose. The four paws swing from their actual shoulder and hip pivots. */
private fun MutableList<StaffDisplayPart>.huntWolf(age: Int, wolf: Int, target: Vector3f, hit: Int, shared: Boolean) {
    val side = if (wolf == 1 || shared && wolf == 2) 1.0 else -1.0
    // Keep the pack running, then spring into the next target over the last four ticks of its leg.
    val leap = .42 * huntEase(age.toDouble() / hit) + .58 * huntEase((age - hit + 4.0) / 4.0)
    val pass = huntEase((age - hit) / (if (shared) 15.0 else 10.0))
    val bound = sin(PI * leap)
    val stride = sin(age * .69 + wolf * 2.45)
    val drift = if (shared) 4.0 * wolf else .0
    val tear = huntEase((age - hit - drift - 6.0) / 8.0)
    val grow = .17 + .83 * huntEase((age + 1.0) / 4.0)
    val scale = grow * (if (wolf == 2) 1.08 else 1.0)
    val breakUp = 1 - huntEase((age - hit - drift - 7.0) / 7.0)
    val high = shared && wolf == 2
    val flank = if (high) .34 else if (shared) 1.92 else if (side > 0) 1.24 else 1.14
    val behind = if (high) 1.27 else if (side > 0) -.09 else .88
    val startX = if (high) .53 else if (wolf == 2) -1.55 else 1.55 * side
    val startZ = if (wolf == 2) 3.08 else .93
    val x = startX * (1 - leap) + (target.x + side * flank) * leap + side * (.86 * bound - (if (shared) 1.54 else 2.17) * pass)
    val z = startZ * (1 - leap) + (target.z + behind) * leap + pass * (1.55 + .3 * wolf)
    val y = .816 + target.y * leap + .33 * bound + .41 * sin(PI * pass) + .082 * stride +
        (if (high) 1.10 * leap else .138 * wolf) + .41 * tear
    val origin = Vector3f(x.toFloat(), y.toFloat(), z.toFloat())
    val yaw = -side * (.53 + (if (high) 1.03 else if (side > 0) .81 else 1.66) * leap - .48 * pass)
    val spring = .12 * stride - .12 * bound + .08 * sin(PI * pass) + if (high) .16 * leap else .0
    val body = Quaternionf().rotationY(yaw.toFloat()).rotateX(spring.toFloat())
    val snap = huntEase((age - hit + 2.0) / 2.0) * (1 - huntEase((age - hit - 1.0) / 3.0))
    val blue = Material.BLUE_ICE
    val white = Material.SNOW_BLOCK
    val ink = Material.BLUE_CONCRETE

    fun piece(id: String, mat: Material, px: Double, py: Double, pz: Double, w: Double, h: Double, d: Double,
        pitch: Double = .0, roll: Double = .0) {
        val center = Vector3f((px * (1 + tear)).toFloat(), (py * (1 + tear * .67)).toFloat(),
            (pz * (1 + tear * .92)).toFloat()).mul(scale.toFloat()).rotate(body).add(origin)
        val q = Quaternionf(body).rotateX(pitch.toFloat()).rotateZ(roll.toFloat())
        val size = Vector3f(w.toFloat(), h.toFloat(), d.toFloat()).mul((scale * breakUp).coerceAtLeast(.001).toFloat())
        add(StaffDisplayPart(mat, center, size, q, identity = "hunt:pack:$wolf:$id"))
    }

    piece("body", blue, .0, .0, -.052, .494, .499, 1.055, -.138)
    val tail = .69 + .21 * stride
    val kinkY = .04 + .65 * sin(tail)
    val kinkZ = -.46 - .65 * cos(tail)
    piece("tail", white, .0, (.04 + kinkY) * .5, (-.46 + kinkZ) * .5, .15, .16, .735, tail)
    val tip = -.32 + .15 * stride
    piece("bolt", Material.DIAMOND_BLOCK, .0, kinkY + .406 * sin(tip), kinkZ - .406 * cos(tip),
        .095, .115, .903, tip)
    repeat(4) { i ->
        val front = i < 2
        val near = i % 2 == 0
        val swing = (if (near) 1 else -1) * stride * .63
        val pitch = (if (front) -.62 else .63) + swing + (if (front) -.35 else .32) * bound
        val length = if (front) .69 else .67
        val joint = if (front) .346 else -.394
        piece("leg:$i", if (near) white else ink, if (near) .157 else -.157,
            -.041 - length * .5 * cos(pitch), joint - length * .5 * sin(pitch), .179, length, if (front) .197 else .222, pitch)
    }
    piece("head", ink, .0, .201, .53, .585, .469, .53, .13)
    for (ear in -1..1 step 2) {
        piece("ear:$ear", if (ear == 1) white else blue, ear * .209, .538, .394, .154, .431, .176, -.47, -ear * .37)
    }
    piece("eye", Material.GOLD_BLOCK, .0, .254, .684, .612, .09, .169, .27)
    piece("muzzle", white, .0, .147, .901, .337, .171, .423, .1)
    piece("nose", Material.BLACK_CONCRETE, .0, .162, 1.105, .276, .148, .145, .10)
    piece("fang", white, .0, -.01, 1.007, .304, .213, .089, .28)
    piece("jaw", blue, .0, -.197 + .124 * snap, .837, .29, .094, .47, .39 - .36 * snap)
}

private fun MutableList<StaffDisplayPart>.huntStrike(index: Int, tick: Int, at: Vector3f, yaw: Float, pack: Boolean) {
    val sign = if (index % 2 == 0) 1 else -1
    val release = huntEase(tick / 5.0)
    val visibility = if (tick < 0) .001 else (1 - release).coerceAtLeast(.001)
    for (i in 0..(if (pack) 0 else 1)) {
        val q = Quaternionf().rotationY(yaw)
        val x = sign * (if (pack) .0 else if (i == 0) .29 else -.29)
        val y = if (pack) .19 else if (i == 0) .59 else -.26
        val p = Vector3f((x * (1 + release)).toFloat(), (1.0 + y * (1 + release)).toFloat(), -.285f)
            .rotate(q).add(at)
        val w = if (pack) .176f else .158f
        val size = Vector3f(w, if (pack) 2.67f else if (i == 0) 1.75f else 1.55f, .081f).mul(visibility.toFloat())
        add(StaffDisplayPart(if (i == 0) Material.SEA_LANTERN else Material.BLUE_ICE, p, size,
            q.rotateZ(-sign * (if (i == 0) .59f else .94f)), identity = "hunt:hit:$index:$i"))
    }
}

private fun MutableList<StaffDisplayPart>.huntLink(id: String, mat: Material, a: Vector3f, b: Vector3f,
    width: Double, fade: Double, depth: Double = width) {
    val delta = Vector3f(b).sub(a)
    val length = delta.length()
    val rotation = if (length < .0001f) Quaternionf() else
        Quaternionf().rotationY(atan2(delta.x, delta.z)).rotateX(-atan2(delta.y, hypot(delta.x, delta.z)))
    val size = Vector3f(width.toFloat(), depth.toFloat(), length + .027f).mul(fade.coerceAtLeast(.001).toFloat())
    add(StaffDisplayPart(mat, Vector3f(a).add(b).mul(.5f), size, rotation, identity = id))
}

/** A branch never jumps from one enemy to the next. The wavefront reveals a new path at each landing. */
private fun MutableList<StaffDisplayPart>.huntChain(index: Int, tick: Int, start: Vector3f, landing: Vector3f,
    target: Vector3f, yaw: Float, exit: Double) {
    val sign = if (index % 2 == 0) 1 else -1
    val facing = Quaternionf().rotationY(yaw)
    fun node(i: Int): Vector3f {
        val p = if (i < 6) Vector3f(start).lerp(landing, i / 6f) else Vector3f(landing).lerp(target, (i - 6) / 2f)
        val x = when (i) { 1, 4 -> .40f; 2, 5 -> .165f; 3 -> .71f; 7 -> -.17f; else -> .0f }
        val y = when (i) { 0 -> .34f; 2, 6 -> .57f; 3 -> 1.28f; 4 -> .98f; 5 -> .92f; 7 -> .93f; 8 -> 1.02f; else -> .83f }
        return p.add(facing.transform(Vector3f(sign * x, y, .0f)))
    }
    fun strength(i: Int) = exit * huntEase((tick + 5.5 - i * .50) / 1.5) * (1 - huntEase((tick - .61 * i) / 5.5))
    var previous = node(0)
    repeat(8) { i ->
        val next = node(i + 1)
        val white = i % 3 != 1
        huntLink("hunt:chain:$index:$i", if (white) Material.SNOW_BLOCK else Material.BLUE_ICE,
            previous, next, if (white) .105 else .145, strength(i))
        if (i == 2 || i == 4) {
            val fork = Vector3f(if (i == 2) .54f * sign else -.59f * sign, if (i == 2) .314f else -.55f, -.28f)
            huntLink("hunt:fork:$index:$i", Material.DIAMOND_BLOCK, next,
                Vector3f(next).add(facing.transform(fork)), .072, strength(i + 1))
        }
        previous = next
    }
    val fling = huntEase(tick / 6.0)
    val light = if (tick < 0) .0 else exit * (1 - huntEase((tick - 1.0) / 3.0))
    for (side in -1..1 step 2) {
        fun tip(x: Double, y: Double, z: Double) = Vector3f((x * sign * side * (1 + .6 * fling)).toFloat(),
            (1.03 + side * y).toFloat(), z.toFloat()).rotate(facing).add(target)
        val knee = tip(.69, .60, -.21)
        huntLink("hunt:fang:$index:$side", Material.BLUE_ICE, tip(.16, .15, -.27), knee, .135, light)
        huntLink("hunt:fang:$index:$side:tip", Material.SNOW_BLOCK, knee, tip(.47, if (side == 1) 1.51 else .92, -.09), .082, light)
    }
}

/** Counter starts on an accepted hit, with an open maw and three immediately visible claw cuts. */
private fun wolfCounter(age: Int, at: Vector3f): List<StaffDisplayPart> = buildList(48) {
    val yaw = Quaternionf().rotationY(atan2(at.x, at.z))
    val biteAge = if (age <= 4) age + 4 else 8 + (age - 4) * 3 / 5
    for (part in bladeWolfParts(biteAge)) {
        if (part.identity!!.startsWith("wolf:flash:")) continue
        part.center.mul(1.09f).add(.11f, .98f, .075f).rotate(yaw).add(at)
        part.scale.mul(1.09f)
        part.rotation.premul(yaw)
        add(part)
    }
    repeat(3) { i ->
        val rake = huntEase((age + .65 * i) / 6.0)
        val scatter = huntEase((age - 5.0) / 9.0)
        val fade = 1 - huntEase((age - 6.0 + .46 * i) / 8.0)
        fun knot(step: Int): Vector3f {
            val t = step / 4.0
            val offset = (i - 1) * (.261 + .33 * scatter)
            val x = -.96 + 1.11 * t + .206 * rake + offset - .19 * sin(PI * t)
            val y = 2.15 - 1.38 * t - .53 * rake + .26 * offset
            return Vector3f(x.toFloat(), y.toFloat(), (-.27 - .14 * sin(PI * t) + .17 * offset).toFloat())
                .rotate(yaw).add(at)
        }
        var a = knot(0)
        repeat(4) { j ->
            val b = knot(j + 1)
            val mat = if (j == 0 || j == 3) Material.BLUE_ICE else Material.SNOW_BLOCK
            huntLink("hunt:claw:$i:$j", mat, a, b, if (j == 0 || j == 3) .06 else .097, fade, .065)
            a = b
        }
        val heel = knot(2)
        val fork = Vector3f(.13f, .32f, .045f).rotate(yaw).add(heel)
        huntLink("hunt:arc:$i", Material.DIAMOND_BLOCK, heel, fork, .056, fade)
        huntLink("hunt:arc:$i:tip", Material.SNOW_BLOCK, fork,
            Vector3f(-.16f, .55f, .11f).rotate(yaw).add(heel), .042, fade)
    }
}

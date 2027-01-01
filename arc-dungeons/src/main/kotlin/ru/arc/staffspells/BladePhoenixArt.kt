package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun fireEase(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

private fun MutableList<StaffDisplayPart>.fireStroke(id: String, mat: Material, a: Vector3f, b: Vector3f,
    width: Float, depth: Float, scale: Float) {
    val d = Vector3f(b).sub(a)
    val q = Quaternionf().rotationZ(atan2(d.y, d.x)).rotateY(-atan2(d.z, hypot(d.x, d.y)))
    add(StaffDisplayPart(mat, Vector3f(a).lerp(b, .5f),
        Vector3f(d.length() + .018f, width, depth).mul(scale.coerceAtLeast(.001f)), q, identity = "phoenix:$id"))
}

/** The same ten flight feathers brake the dive, sweep forward, then lift the awakened bird. */
internal fun bladePhoenixArt(age: Int, move: BladeMove, points: List<Vector3f>, end: Vector3f): List<StaffDisplayPart> {
    if (age !in 0 until move.duration || !end.isFinite) return emptyList()
    if (move == BladeMove.COUNTER) return phoenixCross(age, points.firstOrNull()?.takeIf { it.isFinite }
        ?: Vector3f(0f, 0f, 2.45f))
    val awake = move == BladeMove.AWAKENED
    // Horizontal drag differs on the first step after leaving the ground.
    var y = 0f
    var z = 0f
    var vy = .455f
    var vz = 1f / 5.1103154f
    repeat(minOf(age, 12)) { i ->
        y += vy
        vy = (vy - .08f) * .98f
        z += vz
        vz *= if (i == 0) .546f else .91f
    }
    val dive = fireEase((age - 8) / 4f)
    val release = fireEase((age - 12) / 6f)
    val flight = fireEase((age - 14) / 14f)
    val fade = 1f - fireEase((age - (if (awake) 24 else 12)) / 6f)
    val open = .25f + .75f * fireEase(age / 4f)
    val spread = open * (1f - .71f * dive + .56f * release)
    val wing = open * fade * (1f - .57f * dive + .57f * release)
    // Break upward as the ground front breaks forward. Keep the second wingbeat above the aim line.
    val rebound = fireEase((age - 12) / 4f)
    val at = Vector3f(end).mul(if (age >= 12) 1f else z).add(0f,
        y + 1.28f - .94f * dive + 1.6f * rebound + 1.05f * release + 1.08f * flight,
        -.51f + .88f * dive + 1.39f * release + 2.02f * flight)
    val beat = .83f - 1.26f * fireEase((age - 2) / 4f) + 1.42f * fireEase((age - 6) / 4f) -
        .96f * dive + release * (.19f + .63f * cos((age - 18) * .66f))
    return buildList(48) {
        for (s in intArrayOf(-1, 1)) {
            fun feather(x: Float, h: Float, back: Float) = Vector3f(at).add(s * (.12f + x * spread),
                (h + beat * x * .55f) * spread, back * spread + x * (.36f * dive - .48f * release))
            fireStroke("mantle:$s", Material.NETHER_WART_BLOCK, feather(.015f, 0f, 0f),
                feather(.99f, .22f, -.14f), .37f, .27f, wing)
            repeat(5) { i ->
                val base = feather(.8f - .029f * i * i, .2f - i * .105f, -.09f - i * .046f)
                val tip = feather(2.07f - .1f * (i - .6f) * (i - .6f),
                    1.045f - .675f * i + .05f * i * i, -.53f + .19f * i)
                val notch = Vector3f(base).lerp(tip, .708f).add(0f, -.126f * spread, 0f)
                fireStroke("wing:$s:$i", if (i % 2 == 0) Material.FIRE_CORAL_BLOCK else Material.ORANGE_CONCRETE,
                    base, notch, .33f, .195f, wing)
                fireStroke("quill:$s:$i", Material.GOLD_BLOCK, notch, tip, .181f, .132f, wing)
            }
        }
        // The narrow approach is also a target area. Ignite it under the diver, then split at the landing.
        val front = phoenixFront(age)
        val fire = fireEase((age - 10) / 2f) * (1f - fireEase((age - 18) / 4f))
        fun ground(lane: Float, r: Float) = Vector3f(end).add(lane * phoenixHalfWidth(r), .108f, r)
        val ember = 1f - fireEase((age - 12) / 5f)
        for (s in intArrayOf(-1, 1)) {
            val lane = s.toFloat()
            val joint = ground(lane, 0f)
            fireStroke("run:$s", Material.ORANGE_CONCRETE, ground(lane, PHOENIX_START - end.z),
                joint, .073f + .092f * dive, .12f, ember)
            fireStroke("edge:$s", Material.GOLD_BLOCK, joint, ground(lane, front),
                .095f, .14f, fire)
        }
        // A white-hot, unbroken leading edge and nine tongues of fire bent back by travel.
        repeat(4) { i ->
            fireStroke("lip:$i", Material.OCHRE_FROGLIGHT, ground((i - 2) * .5f, front),
                ground((i - 1) * .5f, front), .119f, .19f, fire)
        }
        fireStroke("wake", Material.FIRE_CORAL_BLOCK, ground(0f, front * fireEase((age - 12) / 8f) * .91f),
            ground(0f, front), .14f, .38f, fire)
        repeat(9) { i ->
            val lane = (i - 4) * .25f
            val crest = ground(lane, front)
            val heat = .42f + .34f * sin(age * .82f + i * 2.51f)
            val height = .28f + heat + lane * lane * .52f
            fireStroke("blaze:$i", if (i % 2 == 0) Material.ORANGE_CONCRETE else Material.GOLD_BLOCK,
                crest, Vector3f(crest).add(-.23f * lane, height, -.34f), .235f, .238f, fire)
        }
        if (awake) {
            val bird = fireEase((age - 13) / 5f) * fade
            fun body(id: String, mat: Material, a: Vector3f, b: Vector3f, w: Float, d: Float) =
                fireStroke("bird:$id", mat, a.mul(bird).add(at), b.mul(bird).add(at), w, d, bird)
            body("breast", Material.FIRE_CORAL_BLOCK, Vector3f(0f, -.13f, -.53f), Vector3f(0f, .09f, .36f), .414f, .41f)
            body("neck", Material.ORANGE_CONCRETE, Vector3f(0f, 0f, .1f), Vector3f(.17f, .48f, .47f), .24f, .259f)
            body("head", Material.ORANGE_CONCRETE, Vector3f(.05f, .51f, .44f), Vector3f(.37f, .48f, .53f), .261f, .289f)
            body("crest", Material.RED_CONCRETE, Vector3f(.168f, .53f, .438f), Vector3f(-.19f, .79f, .12f), .124f, .164f)
            body("beak", Material.GOLD_BLOCK, Vector3f(.295f, .45f, .514f), Vector3f(.565f, .37f, .635f), .116f, .135f)
            for (s in -1..1) body("tail:$s", if (s == 0) Material.GOLD_BLOCK else Material.ORANGE_CONCRETE,
                Vector3f(s * .063f, -.07f, -.23f), Vector3f(.44f * s, -.5f - .12f * sin(s + age * .56f),
                    if (s == 0) -1.63f else -1.13f), .133f, .104f)
        }
    }
}

private fun phoenixCross(age: Int, target: Vector3f): List<StaffDisplayPart> = buildList(28) {
    val close = fireEase(age / 3.8f)
    val recoil = fireEase((age - 4) / 8f)
    val fade = 1f - fireEase((age - 7) / 7f)
    for (s in intArrayOf(-1, 1)) {
        fun point(x: Float, y: Float, z: Float) = Vector3f(target).add(s * x, y, z)
        val a = point(.79f + .39f * recoil, 1.84f + .5f * recoil, -.33f + s * .06f)
        val b = point(-.73f - .43f * recoil, .29f, -.33f + s * .06f)
        fireStroke("cross:$s", Material.ORANGE_CONCRETE, a, b, .172f, .127f, 1f - fireEase(age / 7f))
        fireStroke("edge:$s", Material.OCHRE_FROGLIGHT, a.add(0f, 0f, -.086f), b.add(0f, 0f, -.086f),
            .084f, .088f, 1f - fireEase(age / 5f))
        repeat(6) { i ->
            val spread = .77f - .53f * close + recoil * (.68f + i * .06f)
            val stem = point(spread + .098f * i, .479f + .197f * i + .49f * recoil, -.224f + i * .042f)
            val tip = point(spread + .847f - .06f * i, .404f + .398f * i + .71f * recoil, .22f - .104f * i)
            val split = Vector3f(stem).lerp(tip, .66f)
            fireStroke("counter:$s:$i", if (i % 2 == 0) Material.RED_CONCRETE else Material.ORANGE_CONCRETE,
                stem, split, .226f, .157f, fade)
            fireStroke("ember:$s:$i", Material.GOLD_BLOCK, split, tip, .131f, .095f, fade)
        }
    }
}

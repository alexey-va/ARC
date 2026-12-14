package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal const val STAFF_REQUIEM_PRIMARY_CLANG_TICK = 16
internal const val STAFF_REQUIEM_PRIMARY_END_TICK = 30
internal val STAFF_REQUIEM_PRIMARY_CLANG_TICKS = listOf(16, 40, 64)
internal const val STAFF_REQUIEM_PRIMARY_DURATION_TICKS = 86
internal const val STAFF_REQUIEM_PRIMARY_RADIUS = 5.0
internal val STAFF_REQUIEM_SECONDARY_CLANG_TICKS = listOf(16, 40, 64, 88, 112)
internal const val STAFF_REQUIEM_SECONDARY_FRONT_TICKS = 14
internal const val STAFF_REQUIEM_SECONDARY_DURATION_TICKS = 134
internal const val STAFF_REQUIEM_SECONDARY_RADIUS = 7.0
internal const val STAFF_REQUIEM_COLLISION_RAY_COUNT = 24

internal data class StaffRequiemPulse(
    val index: Int,
    val startTick: Int,
    val endTick: Int,
    val progress: Double,
)

/** Shared timing for the preview and the collision front. */
internal fun staffRequiemPulse(ageTicks: Int, secondary: Boolean): StaffRequiemPulse? {
    val age = ageTicks.coerceAtLeast(0)
    val starts = if (secondary) STAFF_REQUIEM_SECONDARY_CLANG_TICKS else STAFF_REQUIEM_PRIMARY_CLANG_TICKS
    val travelTicks = if (secondary) STAFF_REQUIEM_SECONDARY_FRONT_TICKS
        else STAFF_REQUIEM_PRIMARY_END_TICK - STAFF_REQUIEM_PRIMARY_CLANG_TICK
    val index = starts.indexOfLast { age >= it }
    if (index < 0) return null
    val start = starts[index]
    val end = start + travelTicks
    if (age > end) return null
    return StaffRequiemPulse(index, start, end,
        ((age - start).toDouble() / travelTicks).coerceIn(0.0, 1.0))
}

/** The primary bell and the two organ banks share a ground anchor and the pulse clock. */
internal fun staffRequiemBellParts(ageTicks: Int, durationTicks: Int, secondary: Boolean,
    charge: Double = 0.0, radius: Double = STAFF_REQUIEM_SECONDARY_RADIUS,
    rayLimits: List<Double> = emptyList()): List<StaffDisplayPart> {
    val age = ageTicks.coerceAtLeast(0)
    val duration = durationTicks.coerceAtLeast(1)
    if (age >= duration) return emptyList()
    val q = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    if (secondary) return requiemOrgan(age, duration, q,
        radius.takeIf(Double::isFinite)?.coerceIn(0.0, STAFF_REQUIEM_SECONDARY_RADIUS) ?: 0.0, rayLimits)

    val beat = STAFF_REQUIEM_PRIMARY_CLANG_TICKS.indexOfLast { age >= it - 8 }.coerceAtLeast(0)
    val dt = age - STAFF_REQUIEM_PRIMARY_CLANG_TICKS[beat]
    val side = if (beat % 2 == 0) -1.0 else 1.0
    val assembly = requiemSmooth(age / 8.0)
    val fade = requiemSmooth((duration - age) / 8.0)
    val size = ((.38 + .62 * assembly) * (1.0 + .04 * q) * fade).toFloat()
    val hinge = (6.53 + .66 * (1 - assembly) + .77 * (1 - fade)).toFloat()
    val elapsed = dt.coerceAtLeast(0)
    val recoil = side * .30 * sin(elapsed * .53) * exp(-elapsed * .17) * requiemSmooth((15 - elapsed) / 5.0)
    val swing = Quaternionf().rotationZ(recoil.toFloat())
    val parts = ArrayList<StaffDisplayPart>(47)
    fun part(id: String, mat: Material, x: Double, y: Double, z: Double,
        width: Double, height: Double, depth: Double, local: Quaternionf = Quaternionf(), fixed: Boolean = false) {
        val center = Vector3f(x.toFloat(), y.toFloat(), z.toFloat()).mul(size)
        if (!fixed) swing.transform(center)
        parts += StaffDisplayPart(mat, center.add(0f, hinge, 0f),
            Vector3f(width.toFloat(), height.toFloat(), depth.toFloat()).mul(size),
            if (fixed) local else local.premul(swing), identity = "bell:$id")
    }

    // Four closed octagonal bands. Each face leans along the actual change of radius.
    fun band(id: String, mat: Material, y0: Double, r0: Double, y1: Double, r1: Double, thickness: Double) {
        val slope = atan2(r1 - r0, y1 - y0).toFloat()
        val r = (r0 + r1) * .5
        repeat(8) { i ->
            val a = i * PI / 4
            part("$id:$i", mat, r * sin(a), (y0 + y1) * .5, r * cos(a),
                .837 * maxOf(r0, r1), hypot(y1 - y0, r1 - r0), thickness,
                Quaternionf().rotationY(a.toFloat()).rotateX(slope))
        }
    }
    band("shoulder", Material.COPPER_BLOCK, -.93, .884, -.37, .39, .18)
    band("body", Material.OXIDIZED_COPPER, -2.13, 1.04, -.92, .88, .22)
    band("skirt", Material.OXIDIZED_COPPER, -2.98, 1.60, -2.10, 1.035, .20)
    band("gold-rim", Material.GOLD_BLOCK, -3.205, 1.63, -2.95, 1.63, .32)
    part("cap", Material.GOLD_BLOCK, 0.0, -.346, 0.0, .95, .25, .95)
    repeat(2) { i ->
        part("loop:$i", Material.GOLD_BLOCK, if (i == 0) -.265 else .265, .104, 0.0,
            .152, .75, .176, fixed = true)
    }
    part("loop:top", Material.GOLD_BLOCK, 0.0, .496, 0.0, .682, .154, .176, fixed = true)
    repeat(4) { i ->
        val a = i * PI / 2
        fun diamond(name: String, mat: Material, r: Double, w: Double) =
            part("inlay:$i:$name", mat, sin(a) * r, -1.54, cos(a) * r, w, w, .102,
                Quaternionf().rotationY(a.toFloat()).rotateZ((PI / 4).toFloat()))
        diamond("gold", Material.GOLD_BLOCK, 1.083, .498)
        diamond("gem", Material.AMETHYST_BLOCK, 1.148, .297)
    }

    // Send the contact pose one interpolation frame before the clang. The upper
    // corner of the swinging weight meets the inside lower corner of the lip.
    val half = .335
    val dx = 1.63 - .32 / 2
    val dy = 3.205 - .50
    val length = half + sqrt(dx * dx + dy * dy - half * half)
    val amplitude = atan2(dx, dy) - atan2(half, length - half)
    val motion = if (dt < 0) -.39 * requiemSmooth((dt + 8) / 2.0) +
        1.39 * ((dt + 6) / 4.0).coerceIn(0.0, 1.0).let { it * it }
    else cos(dt * .60) * exp(-dt * .235) * requiemSmooth((15 - dt) / 5.0)
    val angle = side * motion * amplitude
    fun pendulum(id: String, mat: Material, r: Double, w: Double, h: Double) =
        part("clapper:$id", mat, r * sin(angle), -.50 - r * cos(angle), 0.0, w, h, w,
            Quaternionf().rotationZ(angle.toFloat()))
    pendulum("stem", Material.DEEPSLATE, length * .5, .156, length)
    pendulum("bell", Material.GOLD_BLOCK, length, half * 2, half * 2)
    pendulum("band", Material.COPPER_BLOCK, length, .708, .168)
    return parts
}

private val requiemRanks = doubleArrayOf(2.67, 3.63, 3.25, 5.1)
private val requiemVoices = intArrayOf(0, 2, 1, 3, 3)

private fun requiemFlueHeight(age: Int, duration: Int, rank: Int, charge: Double): Double {
    val beat = STAFF_REQUIEM_SECONDARY_CLANG_TICKS.indexOfLast { age >= it - 8 }.coerceAtLeast(0)
    val dt = age - STAFF_REQUIEM_SECONDARY_CLANG_TICKS[beat] - abs(requiemVoices[beat] - rank)
    val sound = requiemSmooth((dt + 5.0) / 4.0) * requiemSmooth((8.0 - dt) / 6.0)
    val growth = requiemSmooth((age - rank * 1.3) / 8.0) * requiemSmooth((duration - age - rank) / 10.0)
    return (.84 + .13 * requiemSmooth(age / 100.0) + charge * .03) *
        (requiemRanks[rank] + sound * if (beat == 4) 1.50 else 1.12) * growth
}

/** Two ranks of pipes and a moving two-octave keyboard, each with 24 stable handles. */
private fun requiemOrgan(age: Int, duration: Int, charge: Double, radius: Double,
    limits: List<Double>): List<StaffDisplayPart> {
    val parts = ArrayList<StaffDisplayPart>(48)
    val base = (requiemSmooth(age / 5.0) * requiemSmooth((duration - age) / 8.0)).toFloat().coerceAtLeast(.001f)
    repeat(2) { wing ->
        val side = if (wing == 0) -1f else 1f
        val yaw = side * .307f
        val frame = Quaternionf().rotationY(yaw)
        fun block(id: String, mat: Material, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float) {
            val center = frame.transform(Vector3f(x * side, y * base, z)).add(side * 3.35f, 0f, 3.68f)
            parts += StaffDisplayPart(mat, center, Vector3f(w, h * base, d), Quaternionf(frame),
                identity = "organ:$wing:$id")
        }
        block("plinth", Material.POLISHED_BLACKSTONE, 0f, .37f, 0f, 3.1f, .74f, .89f)
        block("rail", Material.GOLD_BLOCK, 0f, .68f, -.34f, 3.16f, .123f, .42f)
        block("manual", Material.QUARTZ_BLOCK, 0f, .795f, -.41f, 3.08f, .117f, .6f)
        block("foot", Material.GOLD_BLOCK, 0f, .096f, 0f, 3.19f, .192f, .98f)
        repeat(4) { j ->
            val height = requiemFlueHeight(age, duration, j, charge).toFloat().coerceAtLeast(.002f)
            val lean = -side * (.018f + j * .035f)
            val axis = Quaternionf(frame).rotateZ(lean)
            val foot = frame.transform(Vector3f((j - 1.5f) * .746f * side, .736f * base, .095f))
                .add(side * 3.35f, 0f, 3.68f)
            fun pipe(id: String, mat: Material, h: Float, w: Float, size: Float) {
                val center = axis.transform(Vector3f(0f, h, 0f)).add(foot)
                parts += StaffDisplayPart(mat, center, Vector3f(w, size, w), Quaternionf(axis),
                    identity = "organ:$wing:$j:$id")
            }
            pipe("pipe", Material.IRON_BLOCK, height * .5f, .558f, height)
            pipe("mouth", Material.GOLD_BLOCK, height, .642f, minOf(.197f, height))
        }
    }
    // Send each key to its next front position. The supplied per-ray clipping
    // bounds are the very same distances used for the combat sweep.
    val pulse = staffRequiemPulse(age + 2, true) ?: staffRequiemPulse(age, true)
    val front = (pulse?.progress ?: 0.0) * radius
    val dt = if (pulse == null) 0 else age + 2 - pulse.startTick
    fun key(index: Int, sharp: Boolean) {
        val position = index + if (sharp) .5 else 0.0
        val angle = position * PI / 7
        val ray = position * STAFF_REQUIEM_COLLISION_RAY_COUNT / 14
        val left = ray.toInt()
        fun bound(i: Int) = limits.getOrNull(i % STAFF_REQUIEM_COLLISION_RAY_COUNT)
            ?.takeIf(Double::isFinite)?.coerceIn(0.0, radius) ?: radius
        val limit = minOf(bound(left), bound(kotlin.math.ceil(ray).toInt()))
        val edge = minOf(front, limit)
        val show = edge > .05 && front <= limit + .55
        val depth = minOf(.99, edge * .66)
        val r = edge - depth * if (sharp) .69 else .52
        val wave = .5 + .5 * cos(angle * 4 - dt * .58)
        val y = (if (sharp) .225 else .112) + wave * .17
        val w = edge * if (sharp) .192 else .387
        val dims = if (show) Vector3f(w.toFloat(), if (sharp) .144f else .1f,
            (depth * if (sharp) .58 else 1.0).toFloat()).mul(if (dt > 14) .001f else 1f) else Vector3f(.001f)
        parts += StaffDisplayPart(if (sharp) Material.BLACK_CONCRETE else Material.QUARTZ_BLOCK,
            Vector3f((cos(angle) * r).toFloat(), y.toFloat(), (sin(angle) * r).toFloat()), dims,
            Quaternionf().rotationY((PI / 2 - angle).toFloat()).rotateX((-.26 * wave).toFloat()),
            visible = show, identity = "organ:key:$index:$sharp")
    }
    repeat(14) { i ->
        key(i, false)
        if (i % 7 != 2 && i % 7 != 6) key(i, true)
    }
    return parts
}

/** Native notes leave the organ mouths; soul light follows the clipped collision rays. */
internal fun staffRequiemParticles(ageTicks: Int, durationTicks: Int, secondary: Boolean,
    radius: Double, charge: Double = 0.0, rayLimits: List<Double> = emptyList()): List<StaffParticleSample> {
    val age = ageTicks.coerceAtLeast(0)
    if (age >= durationTicks.coerceAtLeast(1)) return emptyList()
    val q = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    val pulse = staffRequiemPulse(age, secondary)
    val out = ArrayList<StaffParticleSample>(56)
    val bright = staffFade(0xffdf74, 0xfff1b3, 1.16f)
    val soul = staffFade(if (secondary) 0xf1caff else 0xcaffff, if (secondary) 0x984fcd else 0x499894,
        1.18f + (q * .2).toFloat())
    fun dust(x: Double, y: Double, z: Double, gold: Boolean = false) {
        out += StaffParticleSample(Particle.DUST_COLOR_TRANSITION, Vector(x, y, z), data = if (gold) bright else soul)
    }
    fun pipe(rank: Int, side: Int, note: Boolean) {
        val h = requiemFlueHeight(age, durationTicks, rank, q)
        val lean = .018 + rank * .035
        val x = (rank - 1.5) * .746 + sin(lean) * h
        val tipX = side * (3.35 + cos(.307) * x + sin(.307) * .095)
        val tipZ = 3.68 - sin(.307) * x + cos(.307) * .095
        val tipY = .86 + h * cos(lean)
        if (note) out += StaffParticleSample(Particle.NOTE, Vector(tipX, tipY, tipZ))
        else repeat(4) { i ->
            val a = i * PI / 2 + age * .09
            dust(tipX + cos(a) * .295, tipY + .11 * sin(a + age * .22), tipZ + sin(a) * .295, i % 2 == 0)
        }
    }
    if (pulse == null) {
        // Only trace the instrument while it is being assembled or wound up.
        val starts = if (secondary) STAFF_REQUIEM_SECONDARY_CLANG_TICKS else STAFF_REQUIEM_PRIMARY_CLANG_TICKS
        if (starts.none { it - age in 1..8 }) return emptyList()
        if (secondary) {
            repeat(8) { i -> pipe(i / 2, if (i % 2 == 0) -1 else 1, false) }
        } else {
            repeat(32) { i ->
                val a = i * PI / 16
                dust(1.795 * cos(a), 3.50 + .092 * sin(a * 4 + age * .65), 1.795 * sin(a), i % 4 == 0)
            }
        }
        return out
    }
    val dt = age - pulse.startTick
    if (secondary && dt in 0..6) {
        val rank = (requiemVoices[pulse.index] + dt / 2) % 4
        pipe(rank, -1, true)
        pipe(rank, 1, true)
    }
    if (!secondary && dt == 0) {
        val side = if (pulse.index % 2 == 0) -1 else 1
        val scale = 1.0 + .04 * q
        val hit = Vector(side * 1.47 * scale, 6.53 - 3.205 * scale, 0.0)
        out += StaffParticleSample(Particle.END_ROD, hit, 5, Vector(.11, .13, .11), .056)
        repeat(13) { i ->
            val f = 1.0 - i / 13.0
            dust(hit.x * f, hit.y * f, 0.0, true)
        }
    }
    // Do not pile 24 coincident rays on the caster at pulse birth.
    if (dt == 0) return out
    val reach = (radius.takeIf(Double::isFinite) ?: 0.0).coerceIn(0.0, 64.0) * pulse.progress
    repeat(STAFF_REQUIEM_COLLISION_RAY_COUNT) { ray ->
        val angle = ray * PI * 2 / STAFF_REQUIEM_COLLISION_RAY_COUNT
        val r = minOf(reach, rayLimits.getOrNull(ray)?.takeIf(Double::isFinite)?.coerceAtLeast(0.0) ?: reach)
        if (r <= 0.0) return@repeat
        val crest = ray % 3 == 0
        val y = if (secondary) .23 + .20 * cos(angle * 4 - dt * .58) else if (crest) .53 else .18
        dust(cos(angle) * r, y, sin(angle) * r, !secondary && crest)
        val inner = (r - .16).coerceAtLeast(0.0)
        dust(cos(angle) * inner, y + .098, sin(angle) * inner)
        if (!secondary && crest) out += StaffParticleSample(Particle.SOUL_FIRE_FLAME,
            Vector(cos(angle) * r, y + .07, sin(angle) * r))
    }
    return out
}

private fun requiemSmooth(value: Double) = value.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0)?.let {
    it * it * (3.0 - 2.0 * it)
} ?: 0.0

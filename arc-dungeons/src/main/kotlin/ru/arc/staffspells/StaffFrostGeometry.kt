package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

private const val FRAME = StaffSpellDisplayEffects.FRAME_TICKS
internal const val STAFF_FROST_ROWS = 4
internal const val STAFF_FROST_RING_TICKS = 18
internal const val STAFF_FROST_RING_TRAVEL_TICKS = 8
private const val STAFF_FROST_RING_START = 1.8

/** The four authored peaks arrive one interpolation interval after their keyframes. */
internal fun staffFrostContactRow(age: Int): Int? =
    (age / FRAME - 2).takeIf { age % FRAME == 0 && it in 0 until STAFF_FROST_ROWS }

internal fun staffFrostRowRadius(row: Int, reach: Double): Double =
    if (row < 0) 0.0 else reach * (row + 1.5) / (STAFF_FROST_ROWS + .5)

/** A tilted blue mass and a lighter diamond-cut crown share one growth axis. */
private fun MutableList<StaffDisplayPart>.crystal(
    id: String, angle: Double, front: Double, floor: Double,
    height: Double, width: Double, pitch: Double, roll: Double, size: Double,
    light: Boolean, split: Double = 0.0,
) {
    val rotation = Quaternionf().rotationY(angle.toFloat()).rotateX(pitch.toFloat()).rotateZ(roll.toFloat())
    val axis = rotation.transform(Vector3f(0f, 1f, 0f))
    val root = front - height * sin(pitch) - .10
    val base = Vector3f((sin(angle) * root).toFloat(), floor.toFloat(), (cos(angle) * root).toFloat())
    val scale = size.coerceAtLeast(.001).toFloat()
    val w = width.toFloat() * scale
    val body = (height - width * .40).coerceAtLeast(.24).toFloat() * scale
    add(StaffDisplayPart(Material.BLUE_ICE, Vector3f(base).fma(body * .5f, axis),
        Vector3f(w, body, w * .76f), rotation, identity = "$id:ice"))
    val cap = Vector3f(base).fma(body, axis).add(
        (.46 * split * sin(angle)).toFloat(), (.52 * sin(PI * split)).toFloat(),
        (.46 * split * cos(angle)).toFloat())
    add(StaffDisplayPart(if (light) Material.SNOW_BLOCK else Material.PACKED_ICE,
        cap, Vector3f(.71f, .71f, .77f).mul(w),
        Quaternionf(rotation).rotateZ((PI * .25 + split * 1.8).toFloat()).rotateX(split.toFloat()),
        identity = "$id:facet"))
}

/** Three, five, seven and nine ice masses. Spent rows settle into a low shelf under the next one. */
internal fun staffFrostFanParts(age: Int, duration: Int, reach: Double): List<StaffDisplayPart> = buildList(48) {
    repeat(STAFF_FROST_ROWS) { row ->
        val peak = (row + 1) * FRAME
        val rise = frostEase((age - peak + FRAME).toDouble() / FRAME)
        val settle = frostEase((age - peak) / 4.0)
        val fallAt = 6 + row
        val fade = 1.0 - frostEase((age - fallAt).toDouble() / (duration - FRAME - fallAt).coerceAtLeast(1))
        val front = staffFrostRowRadius(row, reach)
        val half = row + 1
        for (slot in -half..half) {
            val edge = abs(slot) == half
            val across = slot.toDouble() / half
            // The outside pair starts flat as two continuous cracks on the sector boundary.
            // These same blocks then stand up with their row, leaving the central sight line free.
            val flat = if (edge) 1.0 - rise else 0.0
            fun pose(value: Double, resting: Double) = value + (resting - value) * flat
            val angle = Math.toRadians(pose(STAFF_FRONTAL_HALF_ANGLE - 14.0 + 3.0 * row,
                STAFF_FRONTAL_HALF_ANGLE) * across)
            val variant = (slot + row + 1) % 3
            val height = when {
                slot == 0 -> .75 + .13 * row
                edge -> 1.30 + .35 * row
                else -> 1.06 + .24 * row + .23 * variant
            }
            val width = .77 + .12 * row + .045 * variant
            val growth = when {
                edge -> 1.0
                row == 0 -> .42 + .58 * rise
                else -> rise
            }
            crystal("frost:row:$row:$slot", angle, front, -1.32,
                pose(height * (1.0 - .65 * settle), reach / (STAFF_FROST_ROWS + .5) + .05),
                pose(width * (1.0 - .22 * settle), .21),
                pose(.28 + .07 * variant + .32 * settle, PI * .5),
                pose(-.12 * across + .06 * (variant - 1), 0.0),
                growth * fade, light = edge || variant == 1)
        }
    }
}

/** Particle accents arrive at the visible rim, never in the next, still dormant row. */
internal fun staffFrostFanParticles(age: Int, reach: Double): List<StaffParticleSample> {
    val row = staffFrostContactRow(age) ?: return emptyList()
    val front = staffFrostRowRadius(row, reach)
    val chips = Material.PACKED_ICE.createBlockData()
    val half = row + 1
    return (-half..half).map { slot ->
        val angle = Math.toRadians(STAFF_FRONTAL_HALF_ANGLE * slot / half)
        val offset = Vector(sin(angle) * front, -.99 + .16 * abs(slot), cos(angle) * front)
        if (slot % 2 == 0) StaffParticleSample(Particle.BLOCK, offset, 2, Vector(.11, .08, .11), .055, chips)
        else StaffParticleSample(Particle.SNOWFLAKE, offset, 1, Vector(.08, .10, .08), .02)
    }
}

internal fun staffFrostRingFront(age: Int, reach: Double): Double =
    minOf(STAFF_FROST_RING_START, reach) + staffWaveFront(age, reach - STAFF_FROST_RING_START,
        STAFF_FROST_RING_TRAVEL_TICKS)

/** A continuous apron describes the swept area. The alternating teeth stand up and break at the rim. */
internal fun staffFrostRingParts(age: Int, reach: Double): List<StaffDisplayPart> = buildList(48) {
    val front = staffFrostRingFront(age + FRAME, reach)
    val travel = (age.toDouble() / STAFF_FROST_RING_TRAVEL_TICKS).coerceIn(0.0, 1.0)
    val burst = frostEase((age - STAFF_FROST_RING_TRAVEL_TICKS) / 6.0)
    val depth = .56 + .90 * travel
    val shelf = front - depth * .5
    repeat(16) { i ->
        val angle = i * PI / 8.0
        val low = i % 2 == 0
        add(StaffDisplayPart(if (low) Material.PACKED_ICE else Material.BLUE_ICE,
            Vector3f((sin(angle) * shelf).toFloat(), (.09 - .24 * burst).toFloat(), (cos(angle) * shelf).toFloat()),
            Vector3f((2.02 * shelf * tan(PI / 16)).toFloat(), .23f, depth.toFloat()),
            Quaternionf().rotationY(angle.toFloat()).rotateX((-.06 - .11 * travel).toFloat()),
            identity = "frost:nova:shelf:$i"))
        val height = (.54 + (if (low) .60 else 1.63) * travel + .25 * sin(travel * PI)) * (1.0 - .54 * burst)
        crystal("frost:nova:$i", angle, front, .06, height, .49 + .65 * travel,
            .68 - .36 * travel + .41 * burst, if (low) -.17 else .12, 1.0, light = !low, split = burst)
    }
}

internal fun staffFrostRingParticles(age: Int, reach: Double): List<StaffParticleSample> {
    if (age !in FRAME..(STAFF_FROST_RING_TRAVEL_TICKS + FRAME) || age % FRAME != 0) return emptyList()
    val rim = staffFrostRingFront(age, reach)
    val chips = Material.PACKED_ICE.createBlockData()
    return buildList(32) {
        repeat(16) { i ->
            val angle = i * PI / 8.0
            fun point(r: Double, y: Double) = Vector(r * sin(angle), y, r * cos(angle))
            add(StaffParticleSample(Particle.SNOWFLAKE, point(rim, .13)))
            if (i % 2 == 0) add(StaffParticleSample(Particle.BLOCK, point(rim - .28, .34),
                1, Vector(.1, .07, .1), .05, chips))
            else add(StaffParticleSample(Particle.END_ROD, point(rim - .48, .46 + .12 * rim)))
        }
    }
}

/** A white chip burst at chest height distinguishes a confirmed slow from an empty row. */
internal fun staffFrostContact() = listOf(
    StaffParticleSample(Particle.BLOCK, Vector(0.0, .28, 0.0), 3, Vector(.26, .24, .26), .14,
        Material.SNOW_BLOCK.createBlockData()),
)

/** The bright spiral is only emitted after a successful bind, once per victim. */
internal fun staffFrostCuffParticles(): List<StaffParticleSample> {
    val rime = staffFade(0xb9f9ff, 0x429bf1, 1.12f)
    return List(12) { index ->
        val angle = index * PI / 5
        val point = Vector(.48 * sin(angle), .12 + .055 * index, .48 * cos(angle))
        if (index % 3 == 0) StaffParticleSample(Particle.SNOWFLAKE, point)
        else StaffParticleSample(Particle.DUST_COLOR_TRANSITION, point, data = rime)
    }
}

private fun frostEase(value: Double) = value.coerceIn(0.0, 1.0).let { it * it * (3.0 - 2.0 * it) }

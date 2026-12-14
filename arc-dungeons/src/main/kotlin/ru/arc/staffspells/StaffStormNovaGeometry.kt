package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Horizontal rays shared by the runtime and source-driven preview. */
internal const val STAFF_STORM_NOVA_RAY_COUNT = 24
internal const val STAFF_STORM_NOVA_RADIUS = 8.0
internal const val STAFF_STORM_NOVA_BUILDUP_TICKS = 4
internal const val STAFF_STORM_NOVA_TRAVEL_TICKS = 10

/**
 * Returns one bounded, local-particle frame for the CHAIN secondary.
 * `rayLimits` are horizontal distances from the anchor, one per 15-degree sector.
 */
internal fun staffStormNovaFrame(
    ageTicks: Int,
    radius: Double,
    rayLimits: List<Double>,
): List<StaffParticleSample> {
    if (!radius.isFinite() || radius <= 0.0 || rayLimits.size != STAFF_STORM_NOVA_RAY_COUNT) return emptyList()
    val reach = radius.coerceAtMost(64.0)
    val age = ageTicks.coerceAtLeast(0)
    val buildup = STAFF_STORM_NOVA_BUILDUP_TICKS
    val travel = STAFF_STORM_NOVA_TRAVEL_TICKS
    val front = if (age <= buildup) {
        0.18 + 0.42 * age / buildup
    } else {
        reach * ((age - buildup).toDouble() / travel).coerceIn(0.0, 1.0)
    }
    val samples = ArrayList<StaffParticleSample>(36)

    fun sectorLimit(index: Int): Double {
        val current = index.mod(STAFF_STORM_NOVA_RAY_COUNT)
        val before = (current - 1).mod(STAFF_STORM_NOVA_RAY_COUNT)
        val after = (current + 1).mod(STAFF_STORM_NOVA_RAY_COUNT)
        return min(reach, minOf(
            safeLimit(rayLimits[current], reach),
            safeLimit(rayLimits[before], reach),
            safeLimit(rayLimits[after], reach),
        ))
    }

    fun add(particle: Particle, angle: Double, distance: Double, clip: Double, y: Double, data: Any? = null) {
        val radial = min(distance.coerceAtLeast(0.0), clip)
        if (!radial.isFinite() || radial < 0.02) return
        samples += StaffParticleSample(
            particle = particle,
            offset = Vector(cos(angle) * radial, y, sin(angle) * radial),
            data = data,
        )
    }

    for (index in 0 until STAFF_STORM_NOVA_RAY_COUNT) {
        val angle = index * PI * 2.0 / STAFF_STORM_NOVA_RAY_COUNT
        val clip = sectorLimit(index)
        if (clip <= 0.02) continue

        if (age <= buildup) {
            if (index % 3 == 0) add(Particle.ELECTRIC_SPARK, angle + age * .19, front, clip, .17)
        } else {
            // Reserve particles for the leading edge, keeping the joined branches legible.
            add(Particle.ELECTRIC_SPARK, angle, front, clip, .19)
            if (index % 3 == 0) add(Particle.ELECTRIC_SPARK, angle + .08, front * .73, clip, .31)
        }
    }
    return samples.take(STAFF_STORM_NOVA_MAX_SAMPLES)
}

private fun safeLimit(value: Double, radius: Double) =
    value.takeIf(Double::isFinite)?.coerceIn(0.0, radius) ?: 0.0

private const val STAFF_STORM_NOVA_MAX_SAMPLES = 36

/** Seven crooked discharges ride the horizontal collision front. The peripheral
 * circuit is a brief accent at first contact, never a bridge across a blocked ray. */
internal fun staffStormNovaParts(age: Int, radius: Double, rayLimits: List<Double>): List<StaffDisplayPart> {
    if (age !in 0..14 || !radius.isFinite() || radius <= 0 || rayLimits.size != STAFF_STORM_NOVA_RAY_COUNT)
        return emptyList()
    val reach = radius.coerceAtMost(64.0)
    val front = if (age <= STAFF_STORM_NOVA_BUILDUP_TICKS) .18 + .105 * age else
        reach * (age - STAFF_STORM_NOVA_BUILDUP_TICKS) / STAFF_STORM_NOVA_TRAVEL_TICKS
    val scale = (.12 + .88 * (age / 6.0).coerceAtMost(1.0)).toFloat()
    val sectors = intArrayOf(0, 3, 7, 10, 14, 17, 21)
    fun limit(i: Int) = safeLimit(rayLimits[i.mod(STAFF_STORM_NOVA_RAY_COUNT)], reach)
    fun span(i: Int) = minOf(front, limit(i - 1), limit(i), limit(i + 1))
    fun point(sector: Int, r: Double, turn: Double, h: Float): Vector3f {
        val a = sector * PI / 12 + turn
        return Vector3f((cos(a) * r).toFloat(), h, (sin(a) * r).toFloat())
    }
    return buildList(42) {
        fun arc(id: String, from: Vector3f, to: Vector3f, material: Material, w: Float, show: Boolean) {
            val delta = Vector3f(to).sub(from)
            val len = delta.length()
            val q = if (len < .001f) Quaternionf() else Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), delta.div(len))
            add(StaffDisplayPart(material, Vector3f(from).lerp(to, .5f),
                Vector3f(w * scale, w * scale, len.coerceAtLeast(.001f)), q, visible = show && len >= .001f,
                identity = "chain:nova:$id"))
        }
        for (i in sectors.indices) {
            val sector = sectors[i]
            val next = if (i == sectors.lastIndex) 24 else sectors[i + 1]
            val r = span(sector)
            val sign = if (i % 2 == 0) -1 else 1
            val root = point(sector, minOf(.41, r * .19), -.12, .17f)
            val first = point(sector, .36 * r, .13 * sign, .28f)
            val joint = point(sector, .47 * r, -.13 * sign, .13f)
            val spike = point(sector, .77 * r, .09 * sign, .39f)
            val tip = point(sector, r, 0.0, .16f)
            val open = r > .08
            arc("$i:root", root, first, Material.SEA_LANTERN, .11f, open && age <= 10)
            arc("$i:bend", first, joint, Material.LIGHT_BLUE_STAINED_GLASS, .103f, open && age <= 12)
            arc("$i:arm", joint, spike, Material.SEA_LANTERN, .094f, open)
            arc("$i:tip", spike, tip, Material.SNOW_BLOCK, .082f, open)
            val forkSpan = minOf(r, span(sector - sign)) * .82
            arc("$i:fork", joint, point(sector, forkSpan, -.32 * sign, .28f),
                Material.LIGHT_BLUE_STAINED_GLASS, .067f, open && forkSpan > .55 * r)
            val circuit = age in 6..8 && (sector - 1..next + 1).all { limit(it) >= front }
            arc("$i:rim", tip, point(next, span(next), 0.0, .16f), Material.SEA_LANTERN, .105f, circuit)
        }
    }
}

/** Three sky strikes accompany each expanding contact front, clipped by the same adjacent cover rays. */
internal fun staffStormNovaStrikes(ageTicks: Int, radius: Double, rayLimits: List<Double>): List<Vector> {
    if (ageTicks !in listOf(6, 10, 14) || !radius.isFinite() || radius <= 0.0 ||
        rayLimits.size != STAFF_STORM_NOVA_RAY_COUNT) return emptyList()
    val beat = (ageTicks - 6) / 4
    val front = radius * (ageTicks - STAFF_STORM_NOVA_BUILDUP_TICKS) / STAFF_STORM_NOVA_TRAVEL_TICKS
    return (0..2).mapNotNull { branch ->
        val sector = (beat * 5 + branch * 8) % STAFF_STORM_NOVA_RAY_COUNT
        val clip = (-1..1).minOf { neighbor -> safeLimit(rayLimits[(sector + neighbor).mod(STAFF_STORM_NOVA_RAY_COUNT)], radius) }
        val distance = minOf(front, clip - .18)
        if (distance < 1.25) return@mapNotNull null
        val angle = sector * PI * 2 / STAFF_STORM_NOVA_RAY_COUNT
        Vector(cos(angle) * distance, 0.0, sin(angle) * distance)
    }
}

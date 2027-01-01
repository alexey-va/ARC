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
internal const val STAFF_STORM_NOVA_RADIUS = 11.0
internal const val STAFF_STORM_NOVA_BUILDUP_TICKS = 4
internal const val STAFF_STORM_NOVA_TRAVEL_TICKS = 10
internal const val STAFF_STORM_NOVA_END_TICK = STAFF_STORM_NOVA_BUILDUP_TICKS + STAFF_STORM_NOVA_TRAVEL_TICKS

/** Damage, the leading tips and the three native strikes use the same radial clock. */
internal fun staffStormNovaFront(age: Int, radius: Double): Double =
    radius * ((age - STAFF_STORM_NOVA_BUILDUP_TICKS).toDouble() / STAFF_STORM_NOVA_TRAVEL_TICKS).coerceIn(0.0, 1.0)

private fun chargedFront(age: Int, radius: Double) =
    if (age <= STAFF_STORM_NOVA_BUILDUP_TICKS) min(.2 * radius, .48 + .28 * age)
    else staffStormNovaFront(age, radius)

private fun sectorLimit(index: Int, radius: Double, rayLimits: List<Double>) = (-1..1).minOf { neighbor ->
    safeLimit(rayLimits[(index + neighbor).mod(STAFF_STORM_NOVA_RAY_COUNT)], radius)
}

/**
 * Returns one bounded, local-particle frame for the CHAIN secondary.
 * `rayLimits` are horizontal distances from the anchor, one per 15-degree sector.
 */
internal fun staffStormNovaFrame(
    ageTicks: Int,
    radius: Double,
    rayLimits: List<Double>,
): List<StaffParticleSample> {
    if (ageTicks !in 0..STAFF_STORM_NOVA_END_TICK || !radius.isFinite() || radius <= 0.0 ||
        rayLimits.size != STAFF_STORM_NOVA_RAY_COUNT) return emptyList()
    val reach = radius.coerceAtMost(64.0)
    val front = chargedFront(ageTicks, reach)
    val samples = ArrayList<StaffParticleSample>(36)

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
        val clip = sectorLimit(index, reach, rayLimits)
        if (clip <= 0.02) continue

        if (ageTicks <= STAFF_STORM_NOVA_BUILDUP_TICKS) {
            // The warning survives when display capacity is full. Never push a marker past cover.
            add(Particle.ELECTRIC_SPARK, angle, reach, clip, .24)
            if (index % 3 == 0) add(Particle.ELECTRIC_SPARK, angle, front, clip, .25 + ageTicks * .09)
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

internal fun staffStormNovaContact() = listOf(
    StaffParticleSample(Particle.ELECTRIC_SPARK, Vector(), count = 7, spread = Vector(.24, .38, .24), speed = .064),
    StaffParticleSample(Particle.END_ROD, Vector(0.0, .28, 0.0), count = 2, spread = Vector(.13, .22, .13), speed = .018),
)

/** Six thick discharges, twelve broken perimeter strokes and three rising leaders.
 * The dim outer warning stays still while the bright contact front races out to meet it. */
internal fun staffStormNovaParts(age: Int, radius: Double, rayLimits: List<Double>): List<StaffDisplayPart> {
    if (age !in 0..STAFF_STORM_NOVA_END_TICK || !radius.isFinite() || radius <= 0 || rayLimits.size != STAFF_STORM_NOVA_RAY_COUNT)
        return emptyList()
    val reach = radius.coerceAtMost(64.0)
    val front = chargedFront(age, reach)
    val scale = (.36 + .64 * (age / 6.0).coerceAtMost(1.0)).toFloat()
    fun span(i: Int) = min(front, sectorLimit(i, reach, rayLimits))
    fun point(sector: Int, r: Double, turn: Double, h: Float): Vector3f {
        val a = sector * PI / 12 + turn
        return Vector3f((cos(a) * r).toFloat(), h, (sin(a) * r).toFloat())
    }
    return buildList(48) {
        fun arc(id: String, from: Vector3f, to: Vector3f, material: Material, w: Float, show: Boolean) {
            val delta = Vector3f(to).sub(from)
            val len = delta.length()
            val q = if (len < .001f) Quaternionf() else Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), delta.div(len))
            add(StaffDisplayPart(material, Vector3f(from).lerp(to, .5f),
                Vector3f(w, w, len.coerceAtLeast(.001f)), q, visible = show && len >= .001f,
                identity = "chain:nova:$id"))
        }
        repeat(6) { i ->
            val sector = i * 4
            val r = span(sector)
            val sign = if (i % 2 == 0) -1 else 1
            val root = point(sector, minOf(.63, r * .19), -.12, .22f)
            val first = point(sector, .35 * r, .18 * sign, .66f * scale)
            val joint = point(sector, .47 * r, -.13 * sign, .19f)
            val spike = point(sector, .77 * r, .10 * sign, .91f * scale)
            val tip = point(sector, r, 0.0, .19f)
            val open = r > .08
            arc("$i:root", root, first, Material.SEA_LANTERN, .245f * scale, open && age <= 10)
            arc("$i:bend", first, joint, Material.SNOW_BLOCK, .215f * scale, open && age <= 12)
            arc("$i:arm", joint, spike, Material.SEA_LANTERN, .22f * scale, open)
            arc("$i:tip", spike, tip, Material.SNOW_BLOCK, .18f * scale, open)
            val forkSpan = minOf(r, span(sector - sign)) * .88
            arc("$i:fork", joint, point(sector, forkSpan, -.34 * sign, .55f * scale),
                Material.LIGHT_BLUE_STAINED_GLASS, .155f * scale, open && forkSpan > .55 * r)
        }
        val flash = age == STAFF_STORM_NOVA_BUILDUP_TICKS || age == STAFF_STORM_NOVA_END_TICK
        repeat(12) { i ->
            val sector = i * 2
            val open = (sector..sector + 2).all { sectorLimit(it, reach, rayLimits) + 1e-6 >= reach }
            val rim = if (flash || age < STAFF_STORM_NOVA_BUILDUP_TICKS && i % 2 == 0)
                Material.SEA_LANTERN else Material.LIGHT_BLUE_STAINED_GLASS
            arc("$i:rim", point(sector, reach, .018, .15f), point(sector + 2, reach, -.018, .15f),
                rim, if (flash) .19f else .12f, open)
        }
        // Each new group rises at its own future contact points. Separate identities prevent
        // interpolation from dragging a previous strike sideways through an unrelated sector.
        val strikeAge = when { age <= 6 -> 6; age <= 10 -> 10; else -> 14 }
        val striking = age == strikeAge
        val height = if (striking) 2.8f else if (age + 2 >= strikeAge) 1.18f else .58f
        staffStormNovaStrikes(strikeAge, reach, rayLimits).forEachIndexed { index, at ->
            val foot = at.toVector3f().add(0f, .16f, 0f)
            val inward = Vector3f(foot.x, 0f, foot.z).normalize().mul(-height)
            val elbow = Vector3f(foot).fma(.16f, inward).add(0f, height * .44f, 0f)
            val top = Vector3f(foot).fma(.035f, inward).add(0f, height, 0f)
            val key = "leader:$strikeAge:$index"
            arc("$key:base", foot, elbow, Material.SEA_LANTERN, if (striking) .29f else .14f, true)
            arc("$key:tip", elbow, top, if (striking) Material.SNOW_BLOCK else Material.LIGHT_BLUE_STAINED_GLASS,
                if (striking) .205f else .11f, true)
        }
    }
}

/** Three sky strikes accompany each expanding contact front, clipped by the same adjacent cover rays. */
internal fun staffStormNovaStrikes(ageTicks: Int, radius: Double, rayLimits: List<Double>): List<Vector> {
    if (ageTicks !in listOf(6, 10, 14) || !radius.isFinite() || radius <= 0.0 ||
        rayLimits.size != STAFF_STORM_NOVA_RAY_COUNT) return emptyList()
    val beat = (ageTicks - 6) / 4
    val front = staffStormNovaFront(ageTicks, radius)
    return (0..2).mapNotNull { branch ->
        val sector = (beat * 5 + branch * 8) % STAFF_STORM_NOVA_RAY_COUNT
        val clip = sectorLimit(sector, radius, rayLimits)
        if (front < 1.25 || clip + 1e-6 < front) return@mapNotNull null
        val angle = sector * PI * 2 / STAFF_STORM_NOVA_RAY_COUNT
        Vector(cos(angle) * front, 0.0, sin(angle) * front)
    }
}

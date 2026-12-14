package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.sin

internal fun staffPrismTravelDistance(age: Int, points: List<Vector3f>): Double =
    points.zipWithNext().sumOf { (a, b) -> a.distance(b).toDouble() } *
        (age / 14.0).coerceIn(0.0, 1.0)

internal fun prismEase(u: Float): Float = u.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

internal fun prismLine(id: String, material: Material, from: Vector3f, to: Vector3f, width: Float): StaffDisplayPart {
    val delta = Vector3f(to).sub(from)
    val length = delta.length()
    val axis = if (length > .001f) Quaternionf().rotationTo(0f, 0f, 1f, delta.x, delta.y, delta.z) else Quaternionf()
    val w = width.coerceAtLeast(.001f)
    return StaffDisplayPart(material, Vector3f(from).lerp(to, .5f),
        Vector3f(w, w, length.coerceAtLeast(.001f)), axis, visible = length > .001f && width > .001f, identity = id)
}

/** The same open diamond cut sits on the crown, on each turn and on the ward. */
internal fun MutableList<StaffDisplayPart>.prismGem(id: String, p: Vector3f, size: Float, turn: Quaternionf,
    tint: Material, lit: Boolean, compact: Boolean = false) {
    val s = size.coerceAtLeast(.001f)
    fun at(x: Float, y: Float) = turn.transform(Vector3f(x * s, y * s, 0f)).add(p)
    val top = at(0f, .61f)
    val bottom = at(0f, -.61f)
    for (side in -1..1 step 2) {
        val corner = at(.37f * side, .08f)
        add(prismLine("$id:top:$side", if (lit && side < 0) Material.WHITE_STAINED_GLASS else tint,
            top, corner, .09f * s))
        add(prismLine("$id:foot:$side", Material.AMETHYST_BLOCK, corner, bottom, .09f * s))
    }
    val face = Quaternionf(turn).rotateZ(.7853982f)
    if (!compact) add(StaffDisplayPart(Material.PURPLE_STAINED_GLASS, p, Vector3f(.55f, .55f, .31f).mul(s),
        face, identity = "$id:pane"))
    val width = if (compact) .35f else .24f
    add(StaffDisplayPart(if (lit) Material.SEA_LANTERN else tint, p, Vector3f(width, width, .43f).mul(s),
        face, identity = id))
}

private fun wing(side: Int, lock: Float, rise: Float = 1f, fade: Float = 1f, yaw: Float = .53f) =
    Vector3f(side * (.72f + .38f * lock + .27f * (1f - rise)) * fade,
        .14f + 2.68f * rise - .32f * lock - .21f * (1f - fade), -.03f).rotateY(yaw)

private fun tint(side: Int) = if (side < 0) Material.PURPUR_BLOCK else Material.PRISMARINE

internal fun staffPrismCrownParts(age: Int, duration: Int, secondary: Boolean) = buildList {
    val fade = prismEase((duration - 2 - age) / 9f)
    val rise = prismEase(age / 9f)
    val light = prismEase((age - 7) / 3f) * (1f - prismEase((age - 24) / 4f))
    if (secondary) {
        // The first mirror is placed only once the route has been checked at tick ten.
        val focus = prismEase(age / 4f) * prismEase((duration - age) / 6f)
        prismGem("prism:focus", Vector3f(0f, 1.65f, 0f), .52f * focus,
            Quaternionf().rotateY(.53f * rise), Material.LIGHT_BLUE_STAINED_GLASS, true)
        return@buildList
    }
    val lock = prismEase((age - 5) / 5f) * (1f - prismEase((age - 24) / 7f))
    val yaw = .53f - .84f * (1f - rise) + .83f * (1f - fade)
    val center = Vector3f(0f, 1.94f + 1.05f * rise - .28f * (1f - fade) + .045f * sin(age * .36f), 0f)
    prismGem("prism:core", center, 1.06f * prismEase((age - 1.5f) / 7.5f) * fade,
        Quaternionf().rotateY(yaw), Material.PURPUR_BLOCK, light > .5f)
    for (side in -1..1 step 2) {
        val p = wing(side, lock, rise, fade, yaw)
        prismGem("prism:wing:$side", p, (.28f + .28f * rise) * fade,
            Quaternionf().rotateY(yaw).rotateZ(-side * (.56f - .30f * lock)), tint(side), light > .5f)
        add(prismLine("prism:feed:$side", tint(side), center, Vector3f(center).lerp(p, light), .083f * light))
    }
    add(prismLine("prism:light", Material.SEA_LANTERN, center, Vector3f(0f, 2.6f, 0f), .096f * light))
}

/** Endpoints are the actual collision-clipped fronts, relative to the aimed ground point. */
internal fun staffPrismRayParts(age: Int, yaw: Float, ends: List<Vector3f>) = buildList {
    val fade = 1f - prismEase((age - 24) / 4f)
    val emitter = Vector3f(0f, 2.6f, 0f)
    ends.forEachIndexed { index, end ->
        add(prismLine("prism:ray:$index", if (index == 0) Material.SEA_LANTERN else tint(index * 2 - 3),
            emitter, end, .095f * fade))
    }
    if (ends.isEmpty()) return@buildList
    // Spectral accents rejoin the single real ray close to its source. At
    // three targets each outer colour instead feeds its own outgoing ray.
    val join = if (ends.size == 1) Vector3f(ends[0]).sub(emitter).apply {
        if (length() > .94f) normalize(.94f)
    }.add(emitter) else emitter
    val lock = 1f - prismEase((age - 24) / 7f)
    for (side in -1..1 step 2) add(prismLine("prism:split:$side", tint(side),
        wing(side, lock).rotateY(yaw), join, .084f * fade))
}

internal data class StaffPrismImpact(val position: Vector3f, val tick: Int, val segment: Int)

private val prismSpectrum = arrayOf(Material.PRISMARINE, Material.BUDDING_AMETHYST,
    Material.PURPUR_BLOCK, Material.BLUE_ICE)

/** One travelling highlight, split across adjacent beam handles at a turn. */
internal fun staffPrismRefractionParts(age: Int, duration: Int, points: List<Vector3f>,
    hits: List<StaffPrismImpact> = emptyList()): List<StaffDisplayPart> {
    if (age >= duration || points.size < 2) return emptyList()
    // Emitter, first mirror and at most six targets. At full capacity there
    // are 7 beams + 7 highlights + 6 five-part mirrors + 4 impact splinters.
    val route = points.take(8)
    val fade = prismEase((duration - age) / 9f)
    val travel = staffPrismTravelDistance(age, route)
    val parts = ArrayList<StaffDisplayPart>(48)
    var passed = 0.0
    for (i in 0 until route.lastIndex) {
        val from = route[i]
        val to = route[i + 1]
        val length = from.distance(to).coerceAtLeast(.001f)
        fun point(d: Double) = Vector3f(from).lerp(to, ((d - passed) / length).coerceIn(0.0, 1.0).toFloat())
        val end = point(travel)
        parts += prismLine("prism:refract:beam:$i", prismSpectrum[i % 4], from, end, .09f * fade)
        if (route.size > 2) parts += prismLine("prism:refract:head:$i", Material.SEA_LANTERN,
            point(travel - 1.06), end, .13f * (1f - prismEase((age - 14) / 3f)))
        passed += length
        if (i + 2 >= route.size) continue
        val outgoing = Vector3f(route[i + 2]).sub(to)
        if (outgoing.lengthSquared() > 1e-8f) outgoing.normalize()
        val normal = Vector3f(to).sub(from).div(length).sub(outgoing)
        if (normal.lengthSquared() < 1e-8f) normal.set(0f, 0f, 1f)
        val plane = Quaternionf().rotationTo(0f, 0f, 1f, normal.x, normal.y, normal.z)
        val pulse = travel >= passed && travel - passed < 2.6 && age <= 16
        val open = .42f + .58f * prismEase((age + 2 - i) / 5f)
        parts.prismGem("prism:refract:mirror:$i", to, (if (pulse) 1.16f else .97f) * open * fade,
            plane, prismSpectrum[(i + 1) % 4], pulse, compact = route.size >= 8)
    }
    for (i in maxOf(0, hits.size - 2) until hits.size) {
        val hit = hits[i]
        val elapsed = age - hit.tick
        if (elapsed !in 0..4) continue
        val u = elapsed / 5f
        val size = 1f - prismEase((elapsed - 1) / 4f)
        for (side in -1..1 step 2) parts += StaffDisplayPart(prismSpectrum[hit.segment % 4],
            Vector3f(hit.position).add(side * (.33f + .46f * u), .05f + .56f * u, -.24f),
            Vector3f(.12f, .42f, .12f).mul(size), Quaternionf().rotateZ(-side * (.64f + .41f * u)),
            identity = "prism:hit:$i:$side")
    }
    return parts
}

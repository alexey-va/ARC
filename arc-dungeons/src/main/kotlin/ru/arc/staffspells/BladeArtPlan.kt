package ru.arc.staffspells

import org.bukkit.Location
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import org.joml.Vector3f
import ru.arc.eliteloot.BladeStyle
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

/** The same local frame drives both contact tests and the display rig. */
internal class BladeFrame(val origin: Location) {
    val forward: Vector = origin.clone().apply { pitch = 0f }.direction
    val facing = Vector3f(forward.x.toFloat(), 0f, forward.z.toFloat())

    fun at(x: Double, z: Double): Location = origin.clone().add(
        x * forward.z + z * forward.x, 0.0, z * forward.z - x * forward.x)

    fun local(at: Location): Vector3f {
        val x = at.x - origin.x
        val z = at.z - origin.z
        return Vector3f((x * forward.z - z * forward.x).toFloat(), (at.y - origin.y).toFloat(),
            (z * forward.z + x * forward.x).toFloat())
    }
}

internal data class BladeContact(val id: UUID, val point: Vector3f, val tick: Int, val landing: Location? = null)
internal data class BladeArtPlan(
    val frame: BladeFrame, val grip: BladeGrip, val move: BladeMove, val contacts: List<BladeContact>, val end: Location,
) {
    val style get() = grip.style
    val points = contacts.map { it.point }
    val finish = frame.local(end)

    fun power(index: Int) = (if (index == 0) style.primary else style.secondary) *
        (if (move == BladeMove.AWAKENED) 1.35 else 1.0)
}

internal fun bladeContactTick(style: BladeStyle, move: BladeMove, index: Int, ahead: Float = 0f): Int {
    if (move == BladeMove.COUNTER) return 0
    val awake = move == BladeMove.AWAKENED
    return when (style) {
        BladeStyle.RIFT -> if (awake) 16 else 10
        BladeStyle.PHOENIX -> when {
            ahead <= 1.5f -> 12
            ahead <= 2.2f -> 14
            ahead <= 3.2f -> 16
            else -> 18
        }
        BladeStyle.LOTUS -> if (awake) 20 else 10
        BladeStyle.WOLF -> 4 + 6 * index
        BladeStyle.DRAGON -> if (awake) 22 else 10
    }
}

internal fun bladeInArea(style: BladeStyle, point: Vector3f, distance: Float): Boolean {
    if (!point.isFinite || abs(point.y) > 1.65f) return false
    val z = point.z
    return when (style) {
        BladeStyle.RIFT -> z in .15f..distance && abs(point.x) <= .95f
        BladeStyle.PHOENIX -> z in .25f..(distance + 3.8f) &&
            abs(point.x) <= .84f + .62f * (z - distance).coerceAtLeast(0f)
        BladeStyle.LOTUS -> hypot(point.x, z) <= 3.25f
        BladeStyle.WOLF -> hypot(point.x, z) <= 7.5f
        BladeStyle.DRAGON -> hypot(point.x, z) <= 3.6f
    }
}

internal fun planBladeArt(player: Player, grip: BladeGrip, move: BladeMove): BladeArtPlan? {
    val frame = BladeFrame(player.location)
    val origin = frame.origin
    val style = grip.style
    val end = when (style) {
        BladeStyle.RIFT -> BladeTravel.safeEnd(player, origin, frame.at(.0, 5.0)) ?: return null
        BladeStyle.PHOENIX -> BladeTravel.safeEnd(player, origin, frame.at(.0, 2.4)) ?: return null
        else -> origin
    }
    val distance = frame.local(end).z
    if (style == BladeStyle.RIFT && distance < 1.25f || style == BladeStyle.PHOENIX && distance < 1f) return null
    val radius = when (style) {
        BladeStyle.WOLF -> 7.5
        BladeStyle.PHOENIX -> 6.3
        BladeStyle.RIFT -> 5.0
        else -> 3.6
    }
    val nearby = origin.world.getNearbyLivingEntities(origin, radius, 1.7, radius).asSequence()
        .filter { it !is Player && it.isValid && !it.isDead }
        .map { it to frame.local(it.location) }
        .filter { bladeInArea(style, it.second, distance) }
        .sortedBy { it.second.lengthSquared() }
        .filter { BladeArtDamage.target(player, it.first) }
        .take(if (style == BladeStyle.WOLF) 12 else style.targets).toList()
    if (nearby.isEmpty()) return null
    if (style == BladeStyle.WOLF) return wolfHunt(player, grip, move, frame, nearby)
    val contacts = nearby.mapIndexed { i, (mob, point) ->
        BladeContact(mob.uniqueId, point, bladeContactTick(style, move, i, point.z - distance))
    }
    return BladeArtPlan(frame, grip, move, contacts, end)
}

private fun wolfHunt(player: Player, grip: BladeGrip, move: BladeMove, frame: BladeFrame,
    nearby: List<Pair<LivingEntity, Vector3f>>): BladeArtPlan? {
    val contacts = mutableListOf<BladeContact>()
    var from = frame.origin
    for (i in 0 until grip.style.targets) {
        val step = nearby.asSequence().filter { (mob, point) ->
            (i > 0 || point.z > 0 && point.z >= .35f * hypot(point.x, point.z)) &&
                contacts.none { it.id == mob.uniqueId }
        }.sortedBy { (mob, _) -> from.distanceSquared(mob.location) }.firstNotNullOfOrNull { (mob, point) ->
            val to = mob.location.apply { y = from.y }
            val distance = from.distance(to)
            if (distance > 4.25) return@firstNotNullOfOrNull null
            val stop = if (distance < 1.1) from else {
                val intended = to.add(from.toVector().subtract(to.toVector()).multiply(.95 / distance))
                val safe = BladeTravel.safeEnd(player, from, intended) ?: return@firstNotNullOfOrNull null
                if (safe.distanceSquared(intended) > .0001) return@firstNotNullOfOrNull null
                safe
            }
            BladeContact(mob.uniqueId, point, bladeContactTick(grip.style, move, i), stop)
        } ?: break
        contacts += step
        from = checkNotNull(step.landing)
    }
    if (contacts.isEmpty()) return null
    return BladeArtPlan(frame, grip, move, contacts, from)
}

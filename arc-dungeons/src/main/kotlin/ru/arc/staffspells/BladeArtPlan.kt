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

internal const val RIFT_START = .15f
internal const val RIFT_HALF_WIDTH = .95f
internal const val PHOENIX_START = .25f
internal const val LOTUS_RADIUS = 3.25f
internal const val DRAGON_RADIUS = 3.6f

// Each two-tick display keyframe reaches the far edge of the corresponding damage band.
private val phoenixBands = floatArrayOf(1.5f, 2.2f, 3.2f, 3.8f)
internal fun phoenixHalfWidth(ahead: Float) = .84f + .62f * ahead.coerceAtLeast(0f)
internal fun phoenixFront(age: Int): Float {
    val elapsed = (age - 10).coerceIn(0, phoenixBands.size * 2)
    val band = elapsed / 2
    val start = if (band == 0) 0f else phoenixBands[band - 1]
    return if (elapsed % 2 == 0) start else (start + phoenixBands[band]) * .5f
}

internal fun bladeContactTick(style: BladeStyle, move: BladeMove, index: Int, ahead: Float = 0f): Int {
    if (move == BladeMove.COUNTER) return 0
    val awake = move == BladeMove.AWAKENED
    return when (style) {
        BladeStyle.RIFT -> if (awake) 16 else 10
        BladeStyle.PHOENIX -> 12 + 2 * phoenixBands.indexOfFirst { ahead <= it }
            .let { if (it < 0) phoenixBands.lastIndex else it }
        BladeStyle.LOTUS -> if (awake) 20 else 10
        BladeStyle.WOLF -> 4 + 6 * index
        BladeStyle.DRAGON -> if (awake) 22 else 10
    }
}

internal fun bladeInArea(style: BladeStyle, point: Vector3f, distance: Float): Boolean {
    if (!point.isFinite || abs(point.y) > 1.65f) return false
    val z = point.z
    return when (style) {
        BladeStyle.RIFT -> z in RIFT_START..distance && abs(point.x) <= RIFT_HALF_WIDTH
        BladeStyle.PHOENIX -> z in PHOENIX_START..(distance + phoenixBands.last()) &&
            abs(point.x) <= phoenixHalfWidth(z - distance)
        BladeStyle.LOTUS -> hypot(point.x, z) <= LOTUS_RADIUS
        BladeStyle.WOLF -> hypot(point.x, z) <= 7.5f
        BladeStyle.DRAGON -> hypot(point.x, z) <= DRAGON_RADIUS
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

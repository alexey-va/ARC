package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** X/Z fractions of the node radius. Generate bends, widths and timing only at cast time. */
internal data class StaffOssuaryRib(
    val x: Double, val z: Double, val dx: Double, val dz: Double,
    val height: Double, val width: Double, val delay: Double,
)

internal data class StaffOssuaryShape(val ribs: List<StaffOssuaryRib>)

internal fun staffOssuaryShape(attackId: UUID, nodeIndex: Int = 0): StaffOssuaryShape {
    val random = Random(attackId.mostSignificantBits xor attackId.leastSignificantBits xor
        (nodeIndex.toLong() * -7046029254386353131L))
    val first = if (attackId.leastSignificantBits and 1L == 0L) 1.0 else -1.0
    return StaffOssuaryShape(List(4) { slot ->
        val side = if (slot % 2 == 0) first else -first
        val outer = slot >= 2
        StaffOssuaryRib(
            side * if (outer) random.nextDouble(.48, .55) else random.nextDouble(.21, .29),
            (slot % 2 - 1) * .27 + random.nextDouble(-.18, -.07),
            side * if (outer) random.nextDouble(.255, .30) else random.nextDouble(.105, .28),
            random.nextDouble(.22, .39),
            if (outer) random.nextDouble(.95, 1.74) else random.nextDouble(2.12, 3.07),
            if (outer) random.nextDouble(.23, .32) else random.nextDouble(.345, .45),
            slot * .57 + random.nextDouble(0.0, .24),
        )
    })
}

private val DEFAULT_OSSUARY_SHAPE = staffOssuaryShape(UUID(0L, 0L))

internal const val OSSUARY_STRIKE_HEIGHT = 1.2

internal fun staffOssuaryTuskTip(i: Int, radius: Double) = Vector3f(
    ((if (i < 2) -.935 else .935) * radius).toFloat(),
    OSSUARY_STRIKE_HEIGHT.toFloat(),
    ((if (i % 2 == 0) -.28 else .28) * radius).toFloat(),
)

private fun MutableList<StaffDisplayPart>.boneLink(id: String, a: Vector3f, b: Vector3f,
    width: Double, material: Material = Material.BONE_BLOCK) {
    val axis = Vector3f(b).sub(a)
    val length = if (width > .001) axis.length() else 0f
    val w = width.toFloat().coerceAtLeast(.001f)
    val rotation = Quaternionf()
    if (length > .00001f) rotation.rotationTo(0f, 0f, 1f, axis.x, axis.y, axis.z)
    add(StaffDisplayPart(material, Vector3f(a).add(b).mul(.5f),
        Vector3f(w, w, (length + minOf(w * .14f, length * .08f)).coerceAtLeast(.001f)),
        rotation, identity = id))
}

/** Grow from the buried joint. The tip leans forward and out, never back across the aim line. */
private fun MutableList<StaffDisplayPart>.spike(id: String, x: Double, z: Double, dx: Double,
    dz: Double, height: Double, width: Double, rise: Double, short: Boolean = false, fork: Boolean = false) {
    val w = width * minOf(1.0, rise * 1.65)
    fun joint(u: Double) = Vector3f((x + dx * (.42 + .58 * u) * u * rise).toFloat(),
        (-.08 + height * u * rise).toFloat(), (z + dz * (.64 + .36 * u) * u * rise).toFloat())
    val elbow = joint(if (short) .59 else .44)
    boneLink("$id:curve:0", joint(0.0), elbow, w)
    if (short) {
        boneLink("$id:curve:1", elbow, joint(1.0), w * .48, Material.CALCITE)
    } else {
        val neck = joint(.78)
        boneLink("$id:curve:1", elbow, neck, w * .69)
        boneLink("$id:curve:2", neck, joint(1.0), w * .32, Material.CALCITE)
    }
    if (fork) {
        val spur = Vector3f(elbow).add((dx * .81 * rise).toFloat(),
            (height * .24 * rise).toFloat(), (dz * .11 * rise).toFloat())
        boneLink("$id:fork", elbow, spur, w * .42, Material.CALCITE)
    }
}

internal fun staffOssuaryRibParts(age: Int, duration: Int, radius: Double, secondary: Boolean,
    charge: Double = 0.0, shape: StaffOssuaryShape = DEFAULT_OSSUARY_SHAPE,
    approach: Double = radius, elevation: Double = 0.0): List<StaffDisplayPart> {
    if (age !in 0 until duration) return emptyList()
    val extent = radius.takeIf(Double::isFinite)?.coerceIn(.5, 16.0) ?: 2.75
    val heightScale = 1.0 + .08 * (charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0)
    if (secondary) return ossuaryThrust(age, extent, heightScale, shape,
        approach.takeIf(Double::isFinite)?.coerceIn(0.0, 56.0) ?: extent,
        elevation.takeIf(Double::isFinite)?.coerceIn(-64.0, 64.0) ?: 0.0)
    // Twelve nodes of twelve parts still leave all 48 shield slots in the caster budget.
    return buildList(12) {
        shape.ribs.forEachIndexed { slot, rib ->
            val outer = slot >= 2
            val rise = ribSmooth((age - rib.delay) / (OSSUARY_PRIMARY_RISE_TICKS - 2.0))
            val fade = ribSmooth((duration - (if (outer) 4.0 else 2.0) - age - rib.delay * .35) / 7.5)
            spike("bone:rib:$slot", rib.x * extent, rib.z * extent, rib.dx * extent, rib.dz * extent,
                rib.height * heightScale, rib.width, rise * fade, short = outer, fork = !outer)
        }
    }
}

/** Locked cast line, expressed relative to the selected ground point. Only the final eruption is damaging. */
private fun ossuaryThrust(age: Int, radius: Double, heightScale: Double, shape: StaffOssuaryShape,
    distance: Double, elevation: Double): List<StaffDisplayPart> = buildList(48) {
    // At t10 send the pose that the client's two-tick interpolation reaches on the t12 strike.
    val next = if (age == 0) 0 else age + StaffSpellDisplayEffects.FRAME_TICKS
    val travel = (distance - .72).coerceAtLeast(0.0)
    val spread = minOf(radius * .53, distance * .34)
    val strike = OSSUARY_SECONDARY_STRIKE_TICK
    val front = (next / strike.toDouble()).coerceAtMost(1.25)
    // Let the tail leave the hand immediately. A broad, stationary butt at eye level
    // would mask the target even when the head is already half way down the lane.
    val tail = maxOf(front * .32, front - 7.3 / travel.coerceAtLeast(1.0))
    for (side in -1..1) {
        val release = ribSmooth(((if (side == 0) 18.0 else 22.0) - next) / 6.0)
        val links = if (side == 0) 3 else 6
        fun path(u: Double): Vector3f {
            val f = minOf(u, 1.0)
            val split = ((f - .19) / .81).coerceAtLeast(0.0)
            val follow = if (side == 0) 0.0 else (u - f) * 4.0
            val launch = 1.0 - ribSmooth(f / .28)
            val x = side * (spread * sin(PI * split) - radius * .35 * follow) -
                minOf(.48, distance * .25) * launch
            val ground = (1.0 - f) * elevation
            val y = ground + .085 + .94 * f * f * f * f + 2.8 * follow +
                minOf(1.06, travel * .19) * launch
            return Vector3f(x.toFloat(), (y - (1.0 - release) * 4.2).toFloat(),
                (travel * (f - 1.0) + radius * .38 * follow).toFloat())
        }
        var a = path(tail)
        for (i in 1..links) {
            val b = path(tail + (front - tail) * i / links)
            val tip = i == links
            val width = if (tip) .16 else if (side == 0) .49 else .27 + .19 * sin(PI * i / links)
            val taper = if (i == 1) .32 + .68 * ribSmooth(tail / .28) else 1.0
            boneLink("bone:thrust:$side:$i", a, b, width * taper * release * ribSmooth(front * 6),
                if (tip) Material.CALCITE else Material.BONE_BLOCK)
            a = b
        }
        if (side != 0) repeat(2) { i ->
            val at = if (i == 0) .51 else .72
            val rise = ribSmooth((front - at) * 5.0) * ribSmooth((19.0 + i * 2 - next) / 7.0)
            val root = path(at)
            if (abs(elevation) < .75) spike("bone:flank:$side:$i", root.x.toDouble(), root.z.toDouble(),
                side * .77, .83, 1.21 + i * .63, .33, rise, short = true)
        }
    }
    // The flanking tusks break ground just before contact, including on the caster's side of
    // the victim. Leave the centre of the charging trident clear until all three points meet.
    val breach = ribSmooth((next - strike + 4.0) / 4.0) * ribSmooth((22.0 - next) / 6.0)
    repeat(4) { i ->
        val tip = staffOssuaryTuskTip(i, radius)
        val base = Vector3f(tip.x * .79f, -.035f, tip.z * .5f)
        boneLink("bone:tusk:$i", base, Vector3f(base).lerp(tip, breach.toFloat()), .285 * breach, Material.CALCITE)
    }
    repeat(7) { i ->
        val lane = (i - 3) / 3.0
        val rib = shape.ribs[i % 4]
        val delay = abs(lane) * .68
        val rise = ribSmooth((next - strike + 1.8 - delay) / 2.2) * ribSmooth((33.0 - delay - next) / 9.0)
        spike("bone:fan:$i", lane * radius * .49, radius * (.05 + rib.width * .38),
            lane * radius * .24, radius * (.24 + .12 * abs(lane)),
            (if (i == 3) 2.03 else 2.12 + rib.height * .58) * heightScale, .46 + .15 * rib.width, rise)
    }
}

private fun ribSmooth(x: Double) = x.coerceIn(0.0, 1.0).let { it * it * (3.0 - 2.0 * it) }

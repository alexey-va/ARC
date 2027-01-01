package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal const val STAFF_LUNAR_OUTBOUND_TICKS = 10
internal const val STAFF_LUNAR_TURN_TICKS = 2
internal const val STAFF_LUNAR_RETURN_TICKS = 14
internal const val STAFF_LUNAR_TOTAL_TICKS =
    STAFF_LUNAR_OUTBOUND_TICKS + STAFF_LUNAR_TURN_TICKS + STAFF_LUNAR_RETURN_TICKS
internal const val STAFF_LUNAR_OUTBOUND_BLOCKS = 18.0
internal const val STAFF_LUNAR_MAX_TRAVEL_BLOCKS = 38.0

internal data class StaffLunarBoomerangPose(
    val position: Vector3f,
    val facingYaw: Float,
    val complete: Boolean,
)

/** Predictable outbound arc, two-tick turn, and return lane used by the live controller and tests. */
internal fun staffLunarBoomerangPose(
    origin: Vector3f,
    forward: Vector3f,
    caster: Vector3f,
    ageTicks: Int,
): StaffLunarBoomerangPose {
    val axis = Vector3f(forward).apply { y = 0f }
    if (axis.lengthSquared() < 1.0e-6f || !axis.lengthSquared().isFinite()) axis.set(0f, 0f, 1f)
    axis.normalize()
    val side = Vector3f(axis.z, 0f, -axis.x)
    val age = ageTicks.coerceIn(0, STAFF_LUNAR_TOTAL_TICKS)
    val apex = Vector3f(origin).fma(STAFF_LUNAR_OUTBOUND_BLOCKS.toFloat(), axis)

    val position: Vector3f
    val facingYaw: Float
    when {
        age <= STAFF_LUNAR_OUTBOUND_TICKS -> {
            val progress = age.toFloat() / STAFF_LUNAR_OUTBOUND_TICKS
            val bow = sin(PI * progress).toFloat() * 0.42f
            position = Vector3f(origin).fma((STAFF_LUNAR_OUTBOUND_BLOCKS * progress).toFloat(), axis).fma(bow, side)
            val facing = Vector3f(axis).mul(STAFF_LUNAR_OUTBOUND_BLOCKS.toFloat())
                .fma(cos(PI * progress).toFloat() * 0.42f * PI.toFloat(), side)
            facingYaw = atan2(-facing.x, facing.z).toFloat()
        }
        age <= STAFF_LUNAR_OUTBOUND_TICKS + STAFF_LUNAR_TURN_TICKS -> {
            val p = (age - STAFF_LUNAR_OUTBOUND_TICKS).toFloat() / STAFF_LUNAR_TURN_TICKS
            val outbound = Vector3f(axis).mul(STAFF_LUNAR_OUTBOUND_BLOCKS.toFloat())
                .fma(-0.42f * PI.toFloat(), side)
            val outboundYaw = atan2(-outbound.x, outbound.z).toFloat()
            val returnYaw = atan2(axis.x, -axis.z).toFloat()
            facingYaw = outboundYaw + wrapTechniqueAngle(returnYaw - outboundYaw) * smoothTechnique(p)
            position = Vector3f(apex)
        }
        else -> {
            val progress = ((age - STAFF_LUNAR_OUTBOUND_TICKS - STAFF_LUNAR_TURN_TICKS).toFloat() /
                STAFF_LUNAR_RETURN_TICKS).coerceIn(0f, 1f)
            val from = Vector3f(apex)
            val to = Vector3f(caster)
            position = from.lerp(to, progress)
            val towardCaster = to.sub(from)
            facingYaw = if (towardCaster.x * towardCaster.x + towardCaster.z * towardCaster.z < 1.0e-6f)
                atan2(axis.x, -axis.z).toFloat()
            else atan2(-towardCaster.x, towardCaster.z).toFloat()
        }
    }
    return StaffLunarBoomerangPose(position, facingYaw, age >= STAFF_LUNAR_TOTAL_TICKS)
}

/** Facing comes from the actual outbound ray or the controller's current return lane. */
internal fun staffLunarBoomerangParts(facingYaw: Float, ageTicks: Int,
    turnAge: Int = ageTicks - STAFF_LUNAR_OUTBOUND_TICKS): List<StaffDisplayPart> =
    staffLunarFlightBlade(facingYaw, ageTicks, turnAge)

/** The two broken meridians open on release. The wake follows only the last swept segment. */
internal fun staffChainTechniqueParts(yaw: Float, age: Int, pitch: Float = 0f,
    previousOffset: Vector3f = Vector3f()): List<StaffDisplayPart> {
    val rotation = Quaternionf().rotateY(yaw).rotateX(pitch)
    val size = when (age) { 0 -> .48f; 1 -> .88f; else -> 1f }
    val radius = size * (1.01 + .055 * sin(age * 1.55))
    return buildList(24) {
        add(StaffDisplayPart(Material.SEA_LANTERN, Vector3f(), Vector3f(.72f * size),
            Quaternionf(rotation).rotateZ(.78f + age * .19f).rotateX(.54f), identity = "chain:q:core"))
        add(StaffDisplayPart(Material.LIGHT_BLUE_STAINED_GLASS, Vector3f(), Vector3f(.96f * size),
            Quaternionf(rotation).rotateY(.7f - age * .17f).rotateZ(.35f), identity = "chain:q:charge"))
        repeat(2) { plane ->
            val sign = if (plane == 0) 1f else -1f
            val tilt = Quaternionf(rotation).rotateZ(sign * .76f).rotateX(.85f)
            fun point(index: Int): Vector3f {
                val angle = index * PI / 4.0 + sign * age * .24
                val r = radius * if (index % 2 == 0) 1.0 else .86
                return Vector3f((cos(angle) * r).toFloat(), (sin(angle) * r).toFloat(),
                    (sin(angle * 3.0 + age * .36) * .15 * size).toFloat())
            }
            repeat(8) { index ->
                val material = when ((index + plane) % 4) {
                    0 -> Material.SNOW_BLOCK
                    2 -> Material.LIGHT_BLUE_STAINED_GLASS
                    else -> Material.SEA_LANTERN
                }
                add(techniqueLink(material, point(index), point(index + 1), .126 * size, .11 * size,
                    tilt, "chain:q:arc:$plane:$index"))
                if (index % 4 == 0) add(techniqueLink(Material.SNOW_BLOCK, Vector3f(), point(index),
                    .089 * size, .089 * size, tilt, "chain:q:filament:$plane:$index"))
            }
        }
        // Fold the wake into the held shell so its first tween grows out of the hand.
        // A newly visible full-length stroke would lead the interpolating core for one tick.
        val held = previousOffset.lengthSquared() <= .001f
        val tail = if (held) rotation.transform(Vector3f(-.12f, -.06f, -.34f)) else previousOffset
        val elbow = if (held) rotation.transform(Vector3f(-.2f, .05f, -.21f))
            else Vector3f(tail).mul(.52f).add(rotation.transform(Vector3f(.26f, -.18f, 0f)))
        add(techniqueLink(Material.LIGHT_BLUE_STAINED_GLASS, tail, elbow, .08, .08, Quaternionf(),
            "chain:q:wake:tail"))
        add(techniqueLink(Material.SEA_LANTERN, elbow, Vector3f(), .125, .125, Quaternionf(),
            "chain:q:wake:head"))
    }
}

internal const val STAFF_CHAIN_DETONATION_RADIUS = 4.25
internal const val STAFF_CHAIN_BURST_TICKS = 10

/** The same charged core fractures either into a visible contact or into open space. */
internal fun staffChainBurstParts(ageTicks: Int, contact: Vector3f? = null): List<StaffDisplayPart> {
    if (ageTicks !in 0 until STAFF_CHAIN_BURST_TICKS) return emptyList()
    val fade = 1f - smoothTechnique(((ageTicks - 1) / 9f).coerceIn(0f, 1f))
    val target = contact?.takeIf { it.lengthSquared().isFinite() && it.lengthSquared() > .001f }
    val radius = STAFF_CHAIN_DETONATION_RADIUS.toFloat()
    return buildList(if (target != null) 25 else 47) {
        add(StaffDisplayPart(Material.SEA_LANTERN, Vector3f(), Vector3f(.91f * fade), Quaternionf(),
            identity = "chain:q:core"))
        fun link(id: String, mat: Material, a: Vector3f, b: Vector3f, width: Double) {
            add(techniqueLink(mat, a, b, width * fade, width * fade, Quaternionf(), "chain:q:burst:$id"))
        }
        fun polar(a: Double, r: Float, y: Float) = Vector3f(cos(a).toFloat() * r, y, sin(a).toFloat() * r)
        val center = Vector3f()
        if (target != null) {
            val end = Vector3f(target)
            if (end.length() > radius) end.normalize(radius)
            val lateral = Vector3f(end.z, 0f, -end.x)
            if (lateral.lengthSquared() > .001f) lateral.normalize() else lateral.set(1f, 0f, 0f)
            fun bend(u: Float, x: Float, y: Float) = Vector3f(end).mul(u).fma(x, lateral).add(0f, y, 0f)
            val kick = .12f * sin(ageTicks * 2.7).toFloat() * fade
            val elbow = bend(.34f, -.61f, 1.34f + kick)
            val path = arrayOf(center, elbow, bend(.52f, .09f, .74f), bend(.79f, .32f, .95f - kick), end)
            val bearing = atan2(end.z.toDouble(), end.x.toDouble())
            repeat(4) { i ->
                link("arc:$i", Material.SEA_LANTERN, path[i], path[i + 1], .178)
                link("core:$i", Material.SNOW_BLOCK, Vector3f(path[i]).fma(.084f, lateral),
                    Vector3f(path[i + 1]).fma(.084f, lateral), .082)
                // Leave the brightest path on the victim, with four thinner forks outlining the splash.
                val a = bearing + PI * (.25 + i * .5)
                val sign = if (i % 2 == 0) 1f else -1f
                val fork = polar(a + .22 * sign, radius * .36f, .48f * sign)
                val knee = polar(a - .13 * sign, radius * .61f, -.16f * sign)
                val tip = polar(a, radius, 1.12f * sign).normalize(radius)
                link("spark:$i", Material.SEA_LANTERN, center, fork, .112)
                link("spark:$i:bend", Material.LIGHT_BLUE_STAINED_GLASS, fork, knee, .094)
                link("spark:$i:outer", Material.SNOW_BLOCK, knee, tip, .077)
            }
            repeat(2) { i ->
                val side = if (i == 0) -1f else 1f
                val fork = Vector3f(elbow).fma(.46f * side, lateral).add(0f, .42f, .13f)
                link("fork:$i", Material.SEA_LANTERN, elbow, fork, .087)
                link("fork:$i:tip", Material.LIGHT_BLUE_STAINED_GLASS, fork,
                    Vector3f(fork).fma(.42f * side, lateral).add(0f, .22f, side * .57f), .06)
            }
            return@buildList
        }
        repeat(8) { i ->
            val a = i * PI / 4 + .15
            val sign = if (i % 2 == 0) -1f else 1f
            val first = polar(a + .17 * sign, 1.24f, .32f * sign)
            val joint = polar(a - .092 * sign, 2.38f, .69f * sign)
            val last = polar(a + .048 * sign, 3.04f, .59f * sign)
            val tip = polar(a, 4.08f, 1.14f * sign).normalize(radius)
            link("$i:root", Material.SEA_LANTERN, center, first, .157)
            link("$i:knee", Material.SEA_LANTERN, first, joint, .142)
            link("$i:bend", Material.LIGHT_BLUE_STAINED_GLASS, joint, last, .126)
            link("$i:outer", Material.SNOW_BLOCK, last, tip, .091)
            link("$i:fork", Material.LIGHT_BLUE_STAINED_GLASS, joint, polar(a - .31 * sign, 3.27f, 1.31f * sign), .073)
        }
        repeat(2) { i ->
            val s = if (i == 0) -1f else 1f
            val a = Vector3f(.53f * s, 1.69f * s, .21f)
            val b = Vector3f(-.22f * s, 2.54f * s, -.32f)
            link("pole:$i:root", Material.SEA_LANTERN, center, a, .115)
            link("pole:$i:knee", Material.LIGHT_BLUE_STAINED_GLASS, a, b, .094)
            link("pole:$i:outer", Material.SNOW_BLOCK, b, Vector3f(.38f, 4f * s, .17f).normalize(radius), .077)
        }
    }
}

internal fun staffChainBurstParticles(): List<StaffParticleSample> = List(24) { index ->
    val direction = chainBurstDirection(index / 2).mul((STAFF_CHAIN_DETONATION_RADIUS *
        if (index % 2 == 0) .52 else 1.0).toFloat())
    StaffParticleSample(Particle.ELECTRIC_SPARK,
        Vector(direction.x.toDouble(), direction.y.toDouble(), direction.z.toDouble()),
        count = 2, spread = Vector(.1, .1, .1), speed = .035)
}

private fun chainBurstDirection(index: Int): Vector3f {
    val y = 1.0 - 2.0 * (index + .5) / 12.0
    val radial = sqrt(1.0 - y * y)
    val angle = index * 2.399963
    return Vector3f((cos(angle) * radial).toFloat(), y.toFloat(), (sin(angle) * radial).toFloat())
}

internal const val STAFF_GALE_HURRICANE_RADIUS = 7.5
internal const val STAFF_GALE_HURRICANE_HEIGHT = 13.0
internal const val STAFF_GALE_HURRICANE_BUILD_TICKS = 12
internal const val STAFF_GALE_HURRICANE_ACTIVE_TICKS = 80
internal const val STAFF_GALE_HURRICANE_TICKS = 100
internal const val STAFF_GALE_HURRICANE_PULSE_TICKS = 10
internal const val STAFF_GALE_HURRICANE_MAX_TARGET_HITS = 8
internal const val STAFF_GALE_HURRICANE_PULSE_SCALE = .25

/** The eye stays clear while a single bright front climbs the wall after each accepted pulse. */
internal fun staffGaleHurricaneParts(ageTicks: Int): List<StaffDisplayPart> {
    if (ageTicks !in 0 until STAFF_GALE_HURRICANE_TICKS) return emptyList()
    val grow = smoothTechnique((ageTicks.toFloat() / STAFF_GALE_HURRICANE_BUILD_TICKS).coerceIn(0f, 1f))
    val fade = smoothTechnique(((STAFF_GALE_HURRICANE_TICKS - ageTicks) / 8f).coerceIn(0f, 1f))
    val age = ageTicks + 12
    val pulse = galeHurricanePulse(ageTicks)
    return buildList(48) {
        repeat(3) { strand ->
            fun point(u: Double): Vector3f {
                val angle = strand * PI * 2 / 3 + u * PI * 2.3 - age * (.31 + (1 - u) * .095) +
                    sin(age * .38 + u * 13 + strand * 2.1) * .18 + sin(age * .53 - u * 7.4 + strand * 1.3) * .07
                val gust = 1 + .09 * sin(age * .23 + u * 10.5 + strand * 2.7) + .04 * sin(age * .37 - u * 17 + strand * .8)
                val r = (2.75 + (.52 + 4.13 * u) * grow * gust).coerceAtMost(STAFF_GALE_HURRICANE_RADIUS - .25)
                return Vector3f((cos(angle) * r).toFloat(), (.12 + u * STAFF_GALE_HURRICANE_HEIGHT * grow).toFloat(),
                    (sin(angle) * r).toFloat())
            }
            var p = point(0.0)
            repeat(11) { index ->
                val end = point((index + 1) / 11.0)
                val broad = smoothTechnique(((p.y - 2.8f) / 2.4f).coerceIn(0f, 1f))
                val normal = Vector3f(p).add(end).apply { y = -2f }
                val panel = tideGaleRibbonLink(when (strand) {
                    0 -> Material.WHITE_STAINED_GLASS
                    1 -> Material.GRAY_STAINED_GLASS
                    else -> Material.LIGHT_BLUE_STAINED_GLASS
                }, p, end, .034f + 1.12f * broad, .025f + .19f * broad,
                    normal, "gale:q:hurricane:band:$strand:$index")
                panel.scale.mul(1f, 1f, .83f).mul((.12f + .88f * grow) * fade)
                add(panel)
                p = end
            }
        }
        // Ground skims mark the actual radius even when the pulse has passed overhead.
        repeat(3) { index ->
            val angle = index * PI * 2 / 3 - ageTicks * .18 + sin(ageTicks * .27 + index) * .12
            val radius = 6.55 + .25 * sin(ageTicks * .31 + index * 2.0)
            add(StaffDisplayPart(if (index == 1) Material.GRAY_STAINED_GLASS else Material.LIGHT_BLUE_STAINED_GLASS,
                Vector3f((cos(angle) * radius).toFloat(), (.35 + .18 * sin(ageTicks * .3 + index)).toFloat(),
                    (sin(angle) * radius).toFloat()),
                Vector3f(.48f, .13f, 4.2f).mul((.15f + .85f * grow) * fade),
                Quaternionf().rotateY((-angle).toFloat()).rotateZ((.12 * sin(ageTicks * .17 + index)).toFloat()),
                identity = "gale:q:hurricane:ground:$index"))
        }
        var previous = galePulsePoint(0.0, ageTicks, pulse)
        repeat(12) { index ->
            val end = galePulsePoint((index + 1) / 12.0, ageTicks, pulse)
            val normal = Vector3f(previous).add(end).apply { y = 0f }
            val bright = if (previous.y in .58f..2.6f || end.y in .58f..2.6f) .045f else .29f
            val crest = tideGaleRibbonLink(if (index % 3 == 0) Material.SEA_LANTERN else Material.WHITE_STAINED_GLASS,
                previous, end, bright, .079f, normal, "gale:q:hurricane:pulse:$index")
            crest.scale.mul(1f, 1f, .89f).mul(fade)
            add(crest.copy(visible = pulse >= 0.0))
            previous = end
        }
    }
}

private fun galeHurricanePulse(age: Int): Double {
    val active = age - STAFF_GALE_HURRICANE_BUILD_TICKS
    if (active !in 0 until STAFF_GALE_HURRICANE_ACTIVE_TICKS) return -1.0
    // Hide the last two-tick keyframe. Otherwise interpolation sweeps the whole rim
    // backwards through the eye between the top of one pulse and the foot of the next.
    val step = active % STAFF_GALE_HURRICANE_PULSE_TICKS
    if (step >= STAFF_GALE_HURRICANE_PULSE_TICKS - 2) return -1.0
    return step.toDouble() / (STAFF_GALE_HURRICANE_PULSE_TICKS - 3)
}

private fun galePulsePoint(u: Double, age: Int, progress: Double): Vector3f {
    val lift = progress.coerceAtLeast(.0)
    val a = age * .127 + u * 2 * PI
    val r = 3.64 + 2.99 * lift + .32 * sin(PI * lift) + .22 * sin(3 * a - age * .16)
    val y = .33 + (STAFF_GALE_HURRICANE_HEIGHT - .4) * lift + .23 * sin(3 * a - age * .21)
    return Vector3f((cos(a) * r).toFloat(), y.toFloat(), (sin(a) * r).toFloat())
}

internal fun staffGaleHurricaneParticles(ageTicks: Int): List<StaffParticleSample> {
    val pulse = galeHurricanePulse(ageTicks)
    if (pulse < 0.0) return emptyList()
    val wind = staffFade(0xd9ffff, 0x6abed9, .92f)
    return List(24) { index ->
        val p = galePulsePoint(index / 24.0, ageTicks, pulse)
        StaffParticleSample(Particle.DUST_COLOR_TRANSITION, Vector(p.x, p.y + .08f, p.z), data = wind)
    }
}

internal const val STAFF_ICICLE_RADIAL_RADIUS = 4.5
internal const val STAFF_ICICLE_RADIAL_CONTACT_TICK = 6
internal const val STAFF_ICICLE_RADIAL_TICKS = 18

internal fun staffIcicleFacet(dx: Double, dz: Double): Int =
    ((atan2(dz, dx) * 6.0 / PI + 12.5).toInt() % 12)

/** Only the sectors that actually connected remain standing as the wave sinks. */
internal fun staffIcicleRadialParts(ageTicks: Int, held: BooleanArray? = null): List<StaffDisplayPart> {
    if (ageTicks !in 0 until STAFF_ICICLE_RADIAL_TICKS) return emptyList()
    val expansion = smoothTechnique((ageTicks / 4f).coerceIn(0f, 1f))
    val sinceHit = ageTicks - STAFF_ICICLE_RADIAL_CONTACT_TICK
    val glint = smoothTechnique((sinceHit / 2f).coerceIn(0f, 1f))
    val front = 1.4f + (STAFF_ICICLE_RADIAL_RADIUS.toFloat() - 1.4f) * expansion
    return List(36) { index ->
        val cluster = index / 3
        val facet = index % 3
        val angle = cluster * PI / 6.0 + (facet - 1) * .11
        val direction = Vector3f(cos(angle).toFloat(), 0f, sin(angle).toFloat())
        val length = (if (facet == 0) 1.8f else 1.0f) * (.35f + .65f * expansion)
        val stay = held?.getOrNull(cluster) == true
        val drop = smoothTechnique((if (stay) (sinceHit - 5.5f) / 4.2f else sinceHit / 3.4f).coerceIn(0f, 1f))
        val lift = if (stay) glint else 0f
        val y = (.22f + facet * .18f + lift * if (facet == 1) .31f else .17f) * (1f - drop) - .39f * drop
        val center = Vector3f(direction).mul(front - length * .5f - facet * .14f).add(0f, y, 0f)
        val height = (if (facet == 2) .58f else .32f) * (1f + .85f * lift) * (1f - drop)
        StaffDisplayPart(
            when (facet) {
                0 -> Material.PACKED_ICE
                1 -> if (lift > 0) Material.SNOW_BLOCK else Material.BLUE_ICE
                else -> Material.LIGHT_BLUE_STAINED_GLASS
            },
            center, Vector3f(if (facet == 0) .50f else .34f, height.coerceAtLeast(.001f), length),
            Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), direction).rotateZ((facet - 1) * .38f),
            visible = drop < .99f, identity = "icicle:q:burst:$cluster:$facet",
        )
    }
}

/** Ten splinters form a crown behind the caster, then fold inwards in pairs. All coordinates
 * are relative to the order, so a moving target never drags the crown through the caster. */
internal const val STAFF_BONE_FAN_IMPACT = 38
internal const val STAFF_BONE_FAN_DURATION = 46

internal fun staffNecromancerCommandParts(ageTicks: Int, caster: Vector3f): List<StaffDisplayPart> {
    if (ageTicks !in 0 until STAFF_BONE_FAN_DURATION) return emptyList()
    val forward = Vector3f(-caster.x, 0f, -caster.z)
    val reach = forward.length()
    if (reach < .001f) forward.set(0f, 0f, 1f) else forward.div(reach)
    val right = Vector3f(forward.z, 0f, -forward.x)
    val bend = minOf(6.5f, .34f * reach)
    return buildList(40) {
        for (pair in 0..4) for (side in intArrayOf(-1, 1)) {
            val angle = .174 + pair * .319
            val radial = Vector3f(right).mul(side * sin(angle).toFloat()).add(0f, cos(angle).toFloat(), 0f)
            val spawn = smoothTechnique(((ageTicks - pair + 1) / 6f).coerceIn(0f, 1f))
            val delay = 4 - pair
            val elapsed = ageTicks - 12 - delay
            val turn = smoothTechnique(((elapsed + 3) / 6f).coerceIn(0f, 1f))
            val travel = (elapsed / 24f).coerceIn(0f, 1f)
            val u = travel * (.73f + .27f * travel)
            val v = 1f - u
            val start = Vector3f(caster).add(0f, .44f + .8f * spawn, 0f).fma(-.72f, forward)
                .fma(.19f + spawn * (1.60f + .12f * (pair % 2)), radial)
            val end = Vector3f(right).mul(side * (.12f + .03f * pair)).add(0f, .74f + .11f * pair, 0f)
            val a = Vector3f(start).fma(1.19f, radial).add(0f, .61f, 0f).fma(bend, forward)
            val b = Vector3f(end).fma(side * (1.9f - .18f * pair), right).add(0f, 1.98f + .26f * delay, 0f)
                .fma(-bend, forward)
            val position = Vector3f(start).mul(v*v*v).fma(3*v*v*u, a).fma(3*v*u*u, b).fma(u*u*u, end)
            val tangent = Vector3f(a).sub(start).mul(v*v).fma(2*v*u, Vector3f(b).sub(a))
                .fma(u*u, Vector3f(end).sub(b))
            if (tangent.lengthSquared() < .0001f) tangent.set(forward)
            val axis = Vector3f(radial).fma(.24f, forward).normalize().lerp(tangent.normalize(), turn)
            if (axis.lengthSquared() < .0001f) axis.set(forward)
            val rotation = Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), axis.normalize())
            val flare = 1f - smoothTechnique(((elapsed - 24) / 5f).coerceIn(0f, 1f))
            val size = (spawn * flare).coerceAtLeast(.001f)
            val id = "necromancer:q:$pair:$side"
            fun piece(key: String, material: Material, z: Float, width: Float, length: Float) {
                add(StaffDisplayPart(material, Vector3f(position).fma(z * size, axis),
                    Vector3f(width, width, length).mul(size), rotation, identity = "$id:$key"))
            }
            piece("knuckle", Material.POLISHED_BLACKSTONE, -.54f, .19f, .17f)
            piece("soul", Material.SEA_LANTERN, -.396f, .235f, .124f)
            piece("shaft", Material.BONE_BLOCK, -.027f, .165f, .62f)
            piece("tip", Material.CALCITE, .464f, .084f, .37f)
        }
    }
}

private val prismVertices = arrayOf(
    Vector3f(-2.05f, 0f, -1.55f), Vector3f(2.05f, 0f, -1.55f), Vector3f(0f, 0f, 2.25f),
)

internal data class StaffPrismCut(val edge: Int, val point: Vector3f, val tick: Int)

/** Project the accepted contact once. The glints stay on the original edge as the victim moves. */
internal fun staffPrismCut(offset: Vector3f, yaw: Float, tick: Int): StaffPrismCut {
    val hit = Vector3f(offset.x, 0f, offset.z).rotateY(-yaw)
    val point = Vector3f()
    var nearest = Float.POSITIVE_INFINITY
    var edge = 0
    for (i in prismVertices.indices) {
        val a = prismVertices[i]
        val ab = Vector3f(prismVertices[(i + 1) % 3]).sub(a)
        val fraction = (Vector3f(hit).sub(a).dot(ab) / ab.lengthSquared()).coerceIn(0f, 1f)
        val projected = ab.mul(fraction).add(a)
        val distance = projected.distanceSquared(hit)
        if (distance < nearest) {
            nearest = distance
            point.set(projected)
            edge = i
        }
    }
    return StaffPrismCut(edge, point.rotateY(yaw), tick)
}

internal fun staffPrismTripwireParts(yaw: Float, age: Int, cuts: Map<Int, StaffPrismCut> = emptyMap(),
    feet: Vector3f? = null): List<StaffDisplayPart> = buildList {
    if (age >= 60) return@buildList
    val ready = prismEase(age / 5f)
    val fade = prismEase((60 - age) / 4f)
    val height = (.15f + .51f * ready) * fade
    val vertices = prismVertices.map { Vector3f(it).rotateY(yaw).apply { y = height } }
    val pulses = FloatArray(3)
    for (i in vertices.indices) {
        val a = vertices[i]
        val b = vertices[(i + 1) % 3]
        val cut = cuts[i]
        val elapsed = if (cut == null) Int.MAX_VALUE else age - cut.tick
        val active = cut != null && elapsed in 0..10
        val length = ready * fade
        val start = Vector3f(a).lerp(b, (1f - length) * .5f)
        val end = Vector3f(b).lerp(a, (1f - length) * .5f)
        add(prismLine("prism:q:wire:$i", if (active) Material.PRISMARINE else Material.PURPUR_BLOCK,
            start, end, .074f * fade))
        start.y = .035f
        end.y = .035f
        add(prismLine("prism:q:edge:$i", Material.AMETHYST_BLOCK, start, end, .061f * fade))
        if (!active) continue
        val lift = .61f * prismEase(elapsed / 1.4f) * (1f - prismEase((elapsed - 1.4f) / 5.2f))
        val joint = Vector3f(cut.point).apply { y = height + lift }
        for (index in i..i + 1) {
            val slot = index % 3
            val corner = vertices[slot]
            val delay = (Vector3f(cut.point).apply { y = height }.distance(corner) * 2.1f).coerceAtLeast(.1f)
            val u = (elapsed / delay).coerceIn(0f, 1f)
            val tip = Vector3f(joint).lerp(corner, u)
            val glint = fade * (1f - prismEase((elapsed - delay) / 2f))
            pulses[slot] = maxOf(pulses[slot], prismEase((elapsed - delay + .5f) / .9f) *
                (1f - prismEase((elapsed - delay - .5f) / 4.5f)))
            add(prismLine("prism:q:cut:$i:$slot", Material.PRISMARINE, joint, tip,
                .102f * fade * (1f - prismEase((elapsed - 5) / 6f))))
            add(prismLine("prism:q:glint:$i:$slot", Material.SEA_LANTERN,
                Vector3f(joint).lerp(corner, (u - .28f).coerceAtLeast(0f)), tip, .135f * glint))
        }
    }
    for (i in vertices.indices) {
        val p = vertices[i]
        val pulse = pulses[i]
        add(StaffDisplayPart(Material.CRYING_OBSIDIAN, Vector3f(p.x, .06f * fade, p.z),
            Vector3f(.56f, .17f, .56f).mul(fade), Quaternionf().rotateY(yaw + .7853982f),
            identity = "prism:q:base:$i"))
        prismGem("prism:q:pylon:$i", p, (.18f + .65f * ready + .20f * pulse) * fade,
            Quaternionf().rotateY(yaw + .34f + 1.25f * (1f - ready) + .38f * pulse),
            if (pulse > .2f) Material.LIGHT_BLUE_STAINED_GLASS else Material.PURPUR_BLOCK, pulse > .1f)
    }
    val last = cuts.values.maxOfOrNull { it.tick } ?: return@buildList
    val ageSinceHit = age - last
    if (feet == null || ageSinceHit !in 0..17) return@buildList
    val down = prismEase(ageSinceHit / 6f)
    val scale = fade * (1f - prismEase((ageSinceHit - 11) / 7f))
    for (side in -1..1 step 2) {
        val p = Vector3f(feet).add(side * (.42f + .15f * (1f - down)), 1.02f - .72f * down, -.23f)
        val q = Quaternionf().rotateZ(side * (.88f - .52f * down))
        add(StaffDisplayPart(Material.AMETHYST_BLOCK, p, Vector3f(.14f, .5f, .15f).mul(scale), q,
            identity = "prism:q:ankle:$side"))
        add(StaffDisplayPart(Material.LIGHT_BLUE_STAINED_GLASS, Vector3f(p).add(-side * .10f, .04f, -.01f),
            Vector3f(.067f, .36f, .085f).mul(scale), q, identity = "prism:q:inlay:$side"))
    }
}

internal fun staffPrismTripwireContains(point: org.bukkit.Location, origin: org.bukkit.Location, yaw: Float): Boolean {
    if (point.world !== origin.world) return false
    val local = Quaternionf().rotateY(-yaw).transform(Vector3f(
        (point.x - origin.x).toFloat(), 0f, (point.z - origin.z).toFloat()))
    val (a, b, c) = prismVertices
    fun side(first: Vector3f, second: Vector3f) =
        (local.x - second.x) * (first.z - second.z) - (first.x - second.x) * (local.z - second.z)
    val ab = side(a, b)
    val bc = side(b, c)
    val ca = side(c, a)
    return (ab >= 0f && bc >= 0f && ca >= 0f) || (ab <= 0f && bc <= 0f && ca <= 0f)
}

/** World-space target center is the anchor. Only the hand moves, never the held entity. */
internal fun staffGravityPinParts(
    ageTicks: Int,
    thrown: Boolean,
    yaw: Float,
    footY: Float = -.975f,
    tether: Vector3f? = null,
    travel: Vector3f = Vector3f(0f, 0f, 5f),
    heldTicks: Int = 6,
): List<StaffDisplayPart> {
    val age = ageTicks.coerceAtLeast(0)
    val hold = if (thrown) heldTicks else age
    val build = smoothTechnique((hold / 5f).coerceIn(0f, 1f))
    val release = if (thrown) smoothTechnique((age / 4f).coerceAtMost(1f)) else 0f
    val grip = build * (1f - release)
    val dissolve = if (thrown) smoothTechnique(((age - 4f) / 6f).coerceIn(0f, 1f)) else 0f
    val scale = (.49f + .51f * build) * (1f - .995f * dissolve)
    val aim = Quaternionf().rotationY(yaw)
    val palm = Quaternionf(aim).rotateY(-.31f * grip).rotateX(-.21f * release)
    val base = Vector3f(0f, footY + .085f + .045f * sin(hold * .53f) + .43f * release,
        -.05f + release * minOf(.97f, travel.z * .37f))
    val pivot = aim.transform(Vector3f(base))
    return buildList(40) {
        fun block(id: String, material: Material, x: Float, y: Float, z: Float,
            w: Float, h: Float, d: Float, roll: Float = 0f) {
            val center = palm.transform(Vector3f(x, y, z).mul(scale)).add(pivot)
            add(StaffDisplayPart(material, center, Vector3f(w, h, d).mul(scale),
                Quaternionf(palm).rotateZ(roll), identity = "gravity:q:$id"))
        }
        block("palm", Material.CRYING_OBSIDIAN, 0f, 0f, 0f, 1.78f, .29f, 1.47f)
        block("inlay", Material.AMETHYST_BLOCK, 0f, .155f, 0f, 1.84f, .095f, 1.49f)
        block("wrist", Material.OBSIDIAN, 0f, .13f, -.96f, 1.41f, .48f, .67f)
        for (i in 0..1) block("cuff:$i", Material.AMETHYST_BLOCK, 0f, .13f, -.8f - .38f * i,
            1.57f, .60f, .14f)
        block("seal", Material.AMETHYST_BLOCK, 0f, .19f, -1.32f, .48f, .48f, .12f, .7854f)
        block("light", Material.PEARLESCENT_FROGLIGHT, 0f, .19f, -1.40f, .24f, .24f, .06f, .7854f)

        // Hinge each phalanx from its predecessor. The thumb opposes the four rising fingers.
        fun joint(i: Int, k: Int, start: Vector3f, end: Vector3f) {
            val width = (.414 - .048 * k) * scale
            val material = if (k == 1) Material.CRYING_OBSIDIAN else Material.AMETHYST_BLOCK
            val bone = techniqueLink(material, Vector3f(start).mul(scale), Vector3f(end).mul(scale),
                width, width, palm, "gravity:q:finger:$i:$k")
            bone.center.add(pivot)
            add(bone)
            if (k == 2) block("nail:$i", Material.PEARLESCENT_FROGLIGHT, end.x, end.y, end.z,
                .255f, .19f, .22f)
        }
        repeat(4) { i ->
            val spread = i - 1.5f
            val reach = when (i) { 0 -> .77f; 1 -> 1.04f; 2 -> 1.14f; else -> .89f }
            var tip = Vector3f(.49f * spread, .06f, .55f)
            repeat(3) { k ->
                val angle = .18f + k * .25f + grip * (.52f + .49f * k) - release * (.35f + .11f * k)
                val length = (.825f - .124f * k) * reach
                val next = Vector3f(tip).add(spread * (.19f - .12f * k), sin(angle) * length, cos(angle) * length)
                joint(i, k, tip, next)
                tip = next
            }
        }
        val root = Vector3f(-.68f, .03f, -.53f)
        val knuckle = Vector3f(-1.16f, .26f, -.31f)
        val mid = Vector3f(-1.42f + .18f * grip, .36f + .43f * grip, .01f)
        joint(4, 0, root, knuckle)
        joint(4, 1, knuckle, mid)
        joint(4, 2, mid, Vector3f(-1.57f + .65f * grip, .39f + .78f * grip, .29f))

        repeat(5) { i ->
            val a = i * 1.25664f + hold * .113f
            val radius = 1.57f - .95f * release
            val w = .123f + .035f * (i % 3)
            block("chip:$i", if (i % 2 == 0) Material.AMETHYST_BLOCK else Material.BLACKSTONE,
                cos(a) * radius, .32f + .18f * sin(a * 2f) + .42f * release,
                sin(a) * radius + release * travel.z * .57f, w, w, w * (1f + release * 2f), a)
        }
        if (!thrown && tether != null && tether.z < -1.75f) {
            val source = aim.transform(Vector3f(tether))
            repeat(2) { i ->
                val sign = if (i == 0) -1f else 1f
                val end = palm.transform(Vector3f(.32f * sign, .15f, -1.30f).mul(scale)).add(pivot)
                val belly = Vector3f(source).lerp(end, .55f).add(0f, -.13f, 0f)
                belly.add(aim.transform(Vector3f(.22f * sign, 0f, 0f)))
                add(techniqueLink(Material.PURPLE_STAINED_GLASS, source, belly, .052, .052,
                    Quaternionf(), "gravity:q:thread:$i:a"))
                add(techniqueLink(Material.AMETHYST_BLOCK, belly, end, .074, .074,
                    Quaternionf(), "gravity:q:thread:$i:b"))
            }
        }
        if (thrown) {
            val head = (age / 4f).coerceAtMost(1f)
            val tail = ((age - 3f) / 8f).coerceIn(0f, 1f)
            val fade = (1 - smoothTechnique(((age - 5f) / 6f).coerceIn(0f, 1f))).coerceAtLeast(.01f)
            repeat(4) { i ->
                val x = if (i % 2 == 0) .65f else -.65f
                val y = if (i < 2) .48f else -.41f
                fun point(u: Float) = Vector3f(x * (1.55f - u * .55f),
                    travel.y * u + y + .69f * sin(u * 2.26f), travel.z * u)
                val bend = point((head + tail) * .5f)
                add(techniqueLink(Material.PURPLE_STAINED_GLASS, point(tail), bend, .098 * fade,
                    .098 * fade, aim, "gravity:q:wake:$i:a"))
                add(techniqueLink(if (i < 2) Material.PEARLESCENT_FROGLIGHT else Material.AMETHYST_BLOCK,
                    bend, point(head), .15 * fade, .15 * fade, aim, "gravity:q:wake:$i:b"))
            }
        }
    }
}

internal fun staffLancePinParts(
    length: Double, yaw: Float, held: Boolean, ageTicks: Int = 8,
    direction: Vector3f? = null, wallNormal: Vector3f? = null,
): List<StaffDisplayPart> {
    val reach = length.takeIf(Double::isFinite)?.coerceIn(.3, 4.0)?.toFloat() ?: 1.3f
    val facing = direction?.let(::staffLanceOrientation) ?: Quaternionf().rotationY(yaw.takeIf(Float::isFinite) ?: 0f)
    val age = ageTicks.coerceAtLeast(0)
    // The damage callback already struck the target. Advance the head through the
    // knockback distance only, then keep the point fixed on the actual block face.
    val arrival = ((reach - .3f) / .28f).coerceIn(1f, 9f)
    val travel = (age / arrival).coerceIn(0f, 1f)
    val head = if (held) .3f + (reach - .3f) * travel else reach
    val lock = if (held) smoothTechnique(((age - arrival + 1f) / 2f).coerceIn(0f, 1f)) else 0f
    val size = if (held) 1f - .87f * smoothTechnique(((age - 10f) / 2.5f).coerceIn(0f, 1f)) else 1f
    fun point(back: Float, x: Float = 0f, y: Float = 0f) =
        Vector3f((x - .115f * back) * size, (y + .052f * back) * size, head - back * size)
    val tail = 2.57f - .17f * lock
    return buildList(41) {
        fun link(id: String, mat: Material, a: Vector3f, b: Vector3f, width: Double) {
            add(techniqueLink(mat, a, b, width * size, width * size, facing, "lance:q:spear:$id"))
        }
        link("shaft", Material.GOLD_BLOCK, point(tail), point(0f), .18)
        link("tip", Material.GOLD_BLOCK, point(.35f), point(.02f), .31)
        link("collar", Material.OCHRE_FROGLIGHT, point(.45f), point(.34f), .24)
        repeat(2) { i ->
            val s = if (i == 0) -1f else 1f
            link("light:$i", Material.OCHRE_FROGLIGHT, point(tail, .091f * s), point(.42f, .091f * s), .055)
            link("barb:$i", Material.GOLD_BLOCK, point(.94f, 0f, .32f * s), point(.48f), .13)
            link("feather:$i", Material.OCHRE_FROGLIGHT, point(.94f, 0f, .32f * s), point(.77f), .09)
            val band = 1.58f + .2f * i
            link("band:$i", Material.GOLD_BLOCK, point(band), point(band + .09f), .24)
        }
        val cap = tail - .12f
        add(StaffDisplayPart(Material.GOLD_BLOCK, facing.transform(point(cap)), Vector3f(.42f, .42f, .24f).mul(size),
            Quaternionf(facing).rotateZ(.7854f), identity = "lance:q:spear:cap"))
        add(StaffDisplayPart(Material.OCHRE_FROGLIGHT, facing.transform(point(tail)), Vector3f(.26f, .26f, .10f).mul(size),
            Quaternionf(facing).rotateZ(.7854f), identity = "lance:q:spear:sun"))
        repeat(4) { i ->
            val a = i * PI / 2 + .24
            val radius = .43f + .19f * lock
            link("ray:$i", Material.GOLD_BLOCK, point(cap),
                point(cap - .33f + .28f * lock, cos(a).toFloat() * radius, sin(a).toFloat() * radius), .105)
        }
        if (!held) return@buildList
        val normal = wallNormal?.takeIf { it.lengthSquared() in .5f..1.5f }?.let { Vector3f(it).normalize() }
            ?: facing.transform(Vector3f(0f, 0f, -1f))
        val surface = staffLanceOrientation(normal)
        val impact = facing.transform(Vector3f(0f, 0f, reach)).fma(.05f, normal)
        val burst = (1f - smoothTechnique(((age - arrival - 1f) / 5f).coerceIn(0f, 1f))) * lock
        repeat(8) { i ->
            val a = i * PI / 4 + .13
            val radius = (if (i % 2 == 0) 1.13f else .78f) * lock
            fun ray(angle: Double, r: Float, out: Float = 0f) =
                surface.transform(Vector3f(cos(angle).toFloat() * r, sin(angle).toFloat() * r, out)).add(impact)
            val elbow = ray(a + .14, radius * .59f)
            fun mark(id: String, mat: Material, from: Vector3f, to: Vector3f, width: Float) {
                val key = "lance:q:wall:$i:$id"
                if (width <= .003f) add(hiddenTechniquePart(key, impact, mat))
                else add(techniqueLink(mat, from, to, width.toDouble(), width.toDouble(), Quaternionf(), key))
            }
            mark("root", Material.BLACKSTONE, impact, elbow, .088f * lock * size)
            mark("crack", Material.BLACKSTONE, elbow, ray(a - .07, radius), .054f * lock * size)
            mark("flare", if (i % 2 == 0) Material.GOLD_BLOCK else Material.OCHRE_FROGLIGHT,
                ray(a, .12f * radius, .055f), ray(a, radius * 1.18f, .055f), .103f * burst)
        }
    }
}

/** Fixed ground segments keep the recorded elevations. A single forked flame follows the ignition clock. */
internal fun staffEmberTrailParts(points: List<Vector3f>, origin: Vector3f, burningThrough: Int,
    ageTicks: Int = 0): List<StaffDisplayPart> = buildList(41) {
    val slots = points.take(STAFF_EMBER_TRAIL_MAX_POINTS)
    val front = burningThrough.coerceAtMost(slots.lastIndex)
    val elapsed = maxOf(ageTicks, 2 * (front + 1))
    val fade = if (front < 0) 1f else 1f - smoothTechnique(((elapsed - 2 * slots.size - 1) / 5f).coerceIn(0f, 1f))
    repeat(STAFF_EMBER_TRAIL_MAX_POINTS) { index ->
        val point = slots.getOrNull(index)
        if (point == null) {
            val at = Vector3f(slots.lastOrNull() ?: origin).sub(origin)
            add(hiddenTechniquePart("ember:q:ground:$index", at, Material.MAGMA_BLOCK))
            add(hiddenTechniquePart("ember:q:flame:$index", at, Material.NETHER_WART_BLOCK))
            add(hiddenTechniquePart("ember:q:tongue:$index", at, Material.ORANGE_STAINED_GLASS))
            return@repeat
        }
        val delta = Vector3f(point).sub(origin)
        val previous = Vector3f(slots.getOrElse(index - 1) { point }).sub(origin)
        val segment = Vector3f(delta).sub(previous)
        val lit = index <= front
        val ash = smoothTechnique(((elapsed - 2 * (index + 1) - .6f) / 5f).coerceIn(0f, 1f))
        val flicker = 1f + .12f * sin(ageTicks * .7f + index * 2.1f)
        val size = if (lit) (1f - .92f * ash) * fade else 0f
        val ground = if (lit && ash < .60f) Material.MAGMA_BLOCK else Material.COAL_BLOCK
        add(StaffDisplayPart(ground, Vector3f(delta).add(previous).mul(.5f).add(0f, .06f, 0f),
            Vector3f(if (lit) .66f - .25f * ash else .42f, (.12f * fade).coerceAtLeast(.001f), segment.length().coerceAtLeast(.4f)),
            if (segment.lengthSquared() > .001f) Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), segment.normalize())
                else Quaternionf(), identity = "ember:q:ground:$index"))
        repeat(2) { side ->
            val tongue = side == 1
            val mat = when {
                !lit -> if (tongue) Material.RED_STAINED_GLASS else Material.NETHER_WART_BLOCK
                ash > .77f -> if (index % 2 == 0) Material.BASALT else Material.BLACKSTONE
                ash > .47f -> Material.NETHER_WART_BLOCK
                tongue -> Material.ORANGE_STAINED_GLASS
                else -> Material.ORANGE_CONCRETE
            }
            val height = if (lit) ((if (tongue) 1.4f else 1.12f) * flicker * size).coerceAtLeast(.001f)
                else if (tongue) .12f else .17f
            val width = if (lit) .30f * (1f - .43f * ash) else if (tongue) .12f else .20f
            val label = if (tongue) "tongue" else "flame"
            add(StaffDisplayPart(mat,
                Vector3f(delta).add(if (tongue) .22f else if (lit) -.17f else 0f, .11f + height / 2f, 0f),
                Vector3f(width, height, width * 1.14f),
                Quaternionf().rotateXYZ(if (tongue) -.17f else .12f, .17f * index, if (tongue) .30f else -.26f),
                identity = "ember:q:$label:$index"))
        }
    }
    val start = Vector3f(slots.getOrNull(front.coerceAtLeast(0)) ?: origin).sub(origin)
    val next = slots.getOrNull(front + 1)
    val run = if (front < 0 || slots.size < 2) Vector3f(0f, 0f, 1f)
        else Vector3f(slots[front]).sub(slots.getOrElse(front - 1) { slots[front] })
    if (front >= 0 && next != null) {
        run.set(next).sub(slots[front])
        start.fma(((elapsed - 2 * (front + 1)) * .5f).coerceIn(0f, 1f), run)
    }
    run.y = 0f
    if (run.lengthSquared() < .0001f) run.set(0f, 0f, 1f) else run.normalize()
    val fire = if (front < 0) .001f else fade.coerceAtLeast(.001f)
    val knee = Vector3f(start).fma(.26f, run).add(0f, .57f * fire, 0f)
    fun flare(index: Int, a: Vector3f, b: Vector3f, width: Double, material: Material) {
        val id = "ember:q:front:$index"
        add(if (fire <= .001f) hiddenTechniquePart(id, a, material)
            else techniqueLink(material, a, b, width * fire, width * fire, Quaternionf(), id))
    }
    flare(0, start, knee, .40, Material.OCHRE_FROGLIGHT)
    repeat(2) { i ->
        val side = if (i == 0) -1f else 1f
        val mid = Vector3f(knee).fma(-.16f, run).add(side * .16f * run.z, .23f * fire, -side * .16f * run.x)
        val tip = Vector3f(mid).fma(-.57f, run).add(side * .13f * run.z, (.49f + side * .16f) * fire, -side * .13f * run.x)
        flare(1 + i * 2, knee, mid, .26, Material.GLOWSTONE)
        flare(2 + i * 2, mid, tip, .151, Material.ORANGE_STAINED_GLASS)
    }
}

internal const val STAFF_EMBER_TRAIL_MAX_POINTS = 12

private fun techniqueLink(material: Material, start: Vector3f, end: Vector3f, width: Double, height: Double,
    baseRotation: Quaternionf, identity: String): StaffDisplayPart {
    val delta = Vector3f(end).sub(start)
    val length = delta.length().coerceAtLeast(.001f)
    val midpoint = Vector3f(start).add(end).mul(.5f)
    val rotation = if (length > .001f) Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), Vector3f(delta).normalize())
        else Quaternionf()
    return StaffDisplayPart(material, baseRotation.transform(midpoint), Vector3f(width.toFloat(), height.toFloat(), length),
        Quaternionf(baseRotation).mul(rotation), identity = identity)
}

private fun hiddenTechniquePart(identity: String, center: Vector3f, material: Material) = StaffDisplayPart(
    material, Vector3f(center), Vector3f(.001f), Quaternionf(), visible = false, identity = identity,
)

private fun smoothTechnique(value: Float): Float = value * value * (3f - 2f * value)

private fun wrapTechniqueAngle(value: Float): Float {
    var angle = value
    val pi = PI.toFloat()
    while (angle > pi) angle -= (2.0 * PI).toFloat()
    while (angle < -pi) angle += (2.0 * PI).toFloat()
    return angle
}

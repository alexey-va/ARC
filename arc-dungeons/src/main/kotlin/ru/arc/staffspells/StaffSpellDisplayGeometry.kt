package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

internal data class StaffDisplayPart(
    val material: Material,
    val center: Vector3f,
    val scale: Vector3f,
    val rotation: Quaternionf,
    val visible: Boolean = true,
    val identity: String? = null,
)

internal fun blendStaffParts(parts: List<StaffDisplayPart>, previous: List<StaffDisplayPart>, age: Int): List<StaffDisplayPart> {
    val blend = smooth(age / 2.0).toFloat()
    val matched = mutableSetOf<Int>()
    return parts.mapIndexed { index, part ->
        val oldIndex = if (part.identity == null) {
            index.takeIf { it !in matched && previous.getOrNull(it)?.identity == null }
        } else {
            previous.indices.firstOrNull { it !in matched && previous[it].identity == part.identity }
        }
        val old = oldIndex?.let { previous[it] }
        if (oldIndex != null) matched += oldIndex
        old?.let { part.copy(
            center = Vector3f(old.center).lerp(part.center, blend),
            scale = Vector3f(old.scale).lerp(part.scale, blend),
            rotation = Quaternionf(old.rotation).slerp(part.rotation, blend),
        ) } ?: if (part.identity == null) part else {
            val birth = 0.04 + 0.96 * smooth(age / 4.0)
            part.copy(scale = Vector3f(part.scale).mul(birth.toFloat()))
        }
    }
}

/** Pure local cuboid geometry shared by previews and the packet-display runtime. */
internal fun staffDisplayParts(
    spell: StaffSpell,
    ageTicks: Int,
    durationTicks: Int,
    length: Double,
    radius: Double,
    impact: Boolean,
    secondary: Boolean = false,
    animationAgeTicks: Int = ageTicks,
    input: StaffCastInput = StaffCastInput.of(secondary, false),
    charge: Double = 0.0,
    blackHoleGrowth: Double = 1.0,
): List<StaffDisplayPart> {
    // Quick gestures own native particles and collision in StaffSpellGestures.
    if (input.quick) return emptyList()
    val chargeLevel = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    val arsenal = spell == StaffSpell.NOVA || spell == StaffSpell.LUNAR || spell == StaffSpell.GALE ||
        spell == StaffSpell.TIDE || spell == StaffSpell.REQUIEM || spell == StaffSpell.PRISM || spell == StaffSpell.OSSUARY
    val parts = when (spell) {
    StaffSpell.CHAIN -> chainDisplayParts(ageTicks, durationTicks, length, radius, impact)
    StaffSpell.MARK -> if (secondary) singularityDisplayParts(ageTicks, durationTicks, radius, impact, animationAgeTicks, blackHoleGrowth)
        else markDisplayParts(ageTicks, radius, impact, animationAgeTicks)
    StaffSpell.FROST -> if (secondary) staffFrostRingParts(ageTicks, extent(radius, 16.0, 8.0))
        else staffFrostDisplayParts(ageTicks, durationTicks, length, radius, impact)
    StaffSpell.ICICLE -> staffIcicleDisplayParts(ageTicks, impact, chargeLevel)
    StaffSpell.FAULT -> staffFaultDisplayParts(ageTicks, durationTicks, radius, secondary)
    StaffSpell.LANCE -> staffSolarDisplayParts(ageTicks, durationTicks, length, impact)
    StaffSpell.GRAVITY, StaffSpell.INFERNO -> staffChannelParts(spell, ageTicks, durationTicks, length, radius, impact, secondary)
    StaffSpell.EMBER -> emberDisplayParts(ageTicks, durationTicks, radius, impact, secondary, chargeLevel)
    StaffSpell.NOVA, StaffSpell.LUNAR, StaffSpell.GALE, StaffSpell.TIDE, StaffSpell.REQUIEM, StaffSpell.PRISM, StaffSpell.OSSUARY ->
        staffArsenalParts(spell, ageTicks, durationTicks, length, radius, impact, secondary, input, charge = chargeLevel)
    else -> emptyList() // NECROMANCER geometry is supplied by its owning spell implementation.
    }
    val sharedEmberBody = spell == StaffSpell.EMBER && !impact && !secondary
    val chargedParts = if (!arsenal && spell != StaffSpell.ICICLE && !sharedEmberBody)
        staffChargeResponsiveOldParts(spell, parts, chargeLevel) else parts
    val tracked = !impact && spell in setOf(StaffSpell.MARK, StaffSpell.EMBER)
    val birth = when {
        spell == StaffSpell.FROST && secondary -> 1.0
        impact && (arsenal || spell in setOf(StaffSpell.MARK, StaffSpell.EMBER, StaffSpell.ICICLE)) -> 1.0
        impact && spell == StaffSpell.FAULT && secondary -> smooth(ageTicks / 2.0)
        spell == StaffSpell.EMBER && !secondary -> 1.0
        spell == StaffSpell.EMBER -> .68 + .32 * smooth(ageTicks / 6.0)
        else -> smooth(ageTicks / 4.0)
    }
    val lastFrame = (durationTicks - StaffSpellDisplayEffects.FRAME_TICKS).coerceAtLeast(1)
    val fade = if (tracked || arsenal) 1.0
        else smooth((lastFrame - ageTicks) / 6.0)
    val visibility = when (spell) {
        StaffSpell.CHAIN -> fade.coerceAtLeast(0.001).toFloat()
        StaffSpell.LANCE -> ((0.62 + 0.38 * birth) * fade).coerceAtLeast(0.001).toFloat()
        else -> (birth * fade).coerceAtLeast(0.001).toFloat()
    }
    return chargedParts.map { part -> part.copy(
        center = if (spell == StaffSpell.FROST || spell == StaffSpell.NOVA || spell == StaffSpell.FAULT)
            Vector3f(part.center).apply { y *= visibility } else part.center,
        scale = Vector3f(part.scale).mul(visibility),
    ) }
}

/** Grows existing decorative support in place; centers and travel/range geometry stay fixed. */
internal fun staffChargeResponsiveOldParts(
    spell: StaffSpell,
    parts: List<StaffDisplayPart>,
    charge: Double,
    quick: Boolean = false,
): List<StaffDisplayPart> {
    if (spell != StaffSpell.CHAIN && spell != StaffSpell.MARK && spell != StaffSpell.FROST &&
        spell != StaffSpell.ICICLE && spell != StaffSpell.FAULT && spell != StaffSpell.LANCE &&
        spell != StaffSpell.EMBER) return parts
    val bloom = smooth((charge - 0.08) / 0.84)
    return parts.mapIndexed { index, part ->
        if (!part.visible) return@mapIndexed part
        // Moving bodies and aimed marks are local to their effect, not to the player's eye.
        // Their real camera clearance is enforced by the packet renderer's world-space bounds.
        val localized = spell == StaffSpell.EMBER || spell == StaffSpell.MARK
        val clearance = if (localized) 1.0 else smooth((part.center.length().toDouble() - 1.38) / 0.82)
        val detail = bloom * clearance
        val support = when (spell) {
            StaffSpell.CHAIN -> index >= 40 || quick && index >= parts.size * 2 / 3
            StaffSpell.MARK -> index >= if (parts.size > 20) 7 else 5
            StaffSpell.FROST -> index >= parts.size * 2 / 3
            StaffSpell.ICICLE -> index >= 2
            StaffSpell.FAULT -> index >= 8
            StaffSpell.LANCE -> index in 16 until minOf(44, parts.size)
            StaffSpell.EMBER -> index >= 2
            else -> false
        }
        val scale = Vector3f(part.scale)
        when {
            spell == StaffSpell.CHAIN && index < 3 -> Unit
            spell == StaffSpell.LANCE && index >= 44 -> Unit
            support -> {
                val supportScale = 1.0 + clearance * 0.60 * bloom
                scale.x *= supportScale.toFloat()
                scale.y *= supportScale.toFloat()
            }
            localized -> scale.mul((1.0 + 0.40 * bloom).toFloat())
            else -> scale.y *= (1.0 + 0.30 * detail).toFloat()
        }
        part.copy(scale = scale)
    }
}

private fun chainDisplayParts(ageTicks: Int, durationTicks: Int, length: Double, radius: Double, impact: Boolean): List<StaffDisplayPart> {
    // Preview launch pose only. Live scenes call the same renderer with the accumulated route,
    // beginning with a single eye-origin point rather than a pre-rendered caster-to-target bolt.
    val launchDistance = minOf(extent(length, 48.0, 8.0), 2.5).toFloat()
    return staffLightningTrailParts(listOf(Vector3f(), Vector3f(0f, 0f, launchDistance)))
}

/** A live bolt only contains the route the controller has already traveled. */
internal fun staffLightningTrailParts(points: List<Vector3f>, fade: Double = 1.0,
    contact: Boolean = fade < 1.0): List<StaffDisplayPart> {
    val visibility = fade.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    if (visibility <= 0.0) return emptyList()
    val route = ArrayList<Vector3f>(minOf(41, points.size))
    for (i in 0 until minOf(41, points.size)) {
        val point = points[i]
        route += if (point.lengthSquared().isFinite()) point else route.lastOrNull() ?: Vector3f()
    }
    val head = route.lastOrNull() ?: Vector3f()
    // 40 reached segments, four strokes on the first kink and three moving leader slots.
    // Keep the original handle order. A two-step jump now gets a fork of its own.
    val parts = MutableList(47) { i ->
        val material = when {
            i < 40 -> if (i % 2 == 0) Material.SEA_LANTERN else Material.SNOW_BLOCK
            i == 44 -> Material.SEA_LANTERN
            i == 40 || i == 43 || i == 46 -> Material.LIGHT_BLUE_STAINED_GLASS
            else -> Material.SNOW_BLOCK
        }
        StaffDisplayPart(material, Vector3f(head), Vector3f(.001f), Quaternionf(), visible = false)
    }
    if (route.isEmpty()) return parts
    fun stroke(i: Int, from: Vector3f, to: Vector3f, width: Double) {
        if (from.distanceSquared(to) < .000001f) return
        val w = width * visibility
        val mat = if (visibility < .54 && i < 40) Material.LIGHT_BLUE_STAINED_GLASS else parts[i].material
        parts[i] = link(mat, from, to, w, w * .92)
    }
    var previous = route.first()
    val axis = Vector3f(0f, 0f, 1f)
    val side = Vector3f(1f, 0f, 0f)
    val up = Vector3f(0f, 1f, 0f)
    for (i in 1 until route.size) {
        axis.set(route[i]).sub(route[i - 1])
        if (axis.lengthSquared() < .000001f) axis.set(0f, 0f, 1f) else axis.normalize()
        side.set(axis.z, 0f, -axis.x)
        if (side.lengthSquared() < .000001f) side.set(1f, 0f, 0f) else side.normalize()
        up.set(axis).cross(side)
        val sign = if (i % 2 == 0) -1f else 1f
        val end = Vector3f(route[i]).fma(sign * (if (i == 1) .25f else .38f), side)
            .fma(if (i % 3 == 1) .41f else -.19f, up)
        if (i == 1) {
            val inset = minOf(1.45f, .85f * route[0].distance(route[1]))
            previous = Vector3f(previous).fma(inset, axis)
            if (route.size >= 3 || contact) {
                // A separate short near piece is suppressed by the owner's eye check.
                // Bystanders still see the first hop connected to the previous victim.
                stroke(40, route[0], previous, .118)
                val elbow = Vector3f(end).fma(.49f, side).fma(.38f, up)
                stroke(41, end, elbow, .129)
                stroke(42, elbow, Vector3f(elbow).fma(.69f, side).fma(-.18f, up), .099)
                stroke(43, elbow, Vector3f(elbow).fma(.12f, side).fma(.53f, up), .084)
            }
        }
        val tail = when (route.lastIndex - i) { 0, 1 -> 1.0; 2, 3 -> .75; else -> .39 }
        stroke(i - 1, previous, end, (if (i == 1) .09 else if (i % 2 == 0) .245 else .20) * tail)
        previous = end
    }
    val brightness = visibility.toFloat()
    // The last white stroke returns from the displaced elbow to the actual hit.
    if (route.size > 1) {
        val left = Vector3f(head).fma(-.58f, side).fma(.72f, up)
        val right = Vector3f(head).fma(.48f, side).fma(.42f, up)
        stroke(45, previous, head, .135)
        stroke(46, head, if (route.size % 2 == 0) right else left, .093)
        // Once the route stops growing, the last nine unused route slots can
        // discharge around the contact. No extra entities or future route points.
        if (contact && visibility >= .4 && route.lastIndex <= 31) {
            val spread = (.51f + .46f * (1f - brightness))
            fun spark(x: Float, y: Float, z: Float) = Vector3f(head).fma(x, side).fma(y, up).fma(z, axis)
            repeat(2) { i ->
                val s = if (i == 0) -1f else 1f
                val elbow = spark(s * spread, .26f, -.12f)
                val bend = spark(s * (spread + .16f), -.08f, .02f)
                val tip = spark(s * (spread + .72f), -.08f + s * .78f, .12f)
                stroke(31 + 3 * i, head, elbow, .21)
                stroke(32 + 3 * i, elbow, bend, .113)
                stroke(33 + 3 * i, bend, tip, .096)
            }
            val crown = spark(.33f, .72f, -.09f)
            stroke(37, head, crown, .155)
            stroke(38, crown, spark(-.21f, 1.82f, .06f), .154)
            stroke(39, crown, spark(.67f, 1.19f, -.3f), .087)
        }
    } else {
        stroke(45, head, Vector3f(head).add(.08f, .12f, 0f), .076)
        stroke(46, head, Vector3f(head).add(-.08f, .12f, 0f), .076)
    }
    parts[44] = StaffDisplayPart(Material.SEA_LANTERN, Vector3f(previous), Vector3f(.215f * brightness),
        Quaternionf().rotationZ(.7854f))
    return parts
}

private fun markDisplayParts(ageTicks: Int, radius: Double, impact: Boolean,
    animationAgeTicks: Int): List<StaffDisplayPart> {
    val charge = if (impact) 1.0 else smooth(ageTicks / 12.0)
    val reach = extent(radius, 16.0, 1.3)
    // A held fracture opens in one decisive snap; fragments keep traveling after that snap.
    val release = if (impact) 1.0 - kotlin.math.exp(-ageTicks / 2.0) else 0.0
    val drift = if (impact) ageTicks * 0.035 else 0.0
    val spin = animationAgeTicks * 0.014
    val parts = ArrayList<StaffDisplayPart>(17)
    // Keep an open sightline down the fracture. The two sides close around the
    // marked body and tear apart at contact while the white shard drives down.
    parts += part(Material.SEA_LANTERN, 0.0, 1.35 + .26 * charge - .5 * release, 0.0,
        .12, .46 + .42 * charge, .12, roll = .22 + spin)
    repeat(4) { i ->
        val side = if (i < 2) 1.0 else -1.0
        val high = i % 2 == 0
        val x = .96 - .27 * charge + release * reach * (if (high) .45 else .59) + drift
        val y = if (high) .53 + release * .86 else -.44 + release * .72
        parts += part(if (high) Material.AMETHYST_BLOCK else Material.PURPLE_STAINED_GLASS,
            side * x, y, side * sin(spin) * .28, .15 + charge * .10,
            (if (high) 1.18 else .56) + .42 * charge, .21, yaw = spin,
            roll = side * (if (high) .39 + release * .76 else -.64 - release * .35))
    }
    // Six broken arcs follow the moving centre, without leaving a stale dust circle.
    // At impact the leading points peel up and the tails vanish on these same handles.
    val tail = (1.0 - release).coerceAtLeast(.001)
    repeat(6) { i ->
        val a = i * PI / 3.0 + spin * 2.6
        fun rim(angle: Double, r: Double, y: Double) =
            Vector3f((cos(angle) * r).toFloat(), y.toFloat(), (sin(angle) * r).toFloat())
        val lift = release * (.48 + .27 * (i % 3)) + drift
        val joint = rim(a, reach * .96, .09 + lift)
        val start = rim(a - (.18 + .19 * charge) * tail, reach * (.85 + .11 * release), .15 + lift)
        val tip = rim(a + .21 * tail, reach, .09 + .13 * charge + 1.74 * lift)
        parts += link(Material.PURPLE_CONCRETE, start, joint, .17 * tail, .084 * tail)
            .copy(identity = "mark:edge:$i:tail")
        parts += link(Material.PEARLESCENT_FROGLIGHT, joint, tip, .11, .11)
            .copy(identity = "mark:edge:$i:tip")
    }
    return parts
}

private fun singularityDisplayParts(ageTicks: Int, durationTicks: Int, radius: Double, impact: Boolean,
    animationAgeTicks: Int, growth: Double): List<StaffDisplayPart> {
    val charge = if (impact) 1.0 else smooth(ageTicks / 8.0)
    val remaining = if (impact) -ageTicks else durationTicks - ageTicks
    val collapse = if (impact) smooth(ageTicks / 6.0) else 0.0
    val reach = extent(radius, 8.0, 3.5)
    val diskRadius = .8 + reach * .36 * charge
    val spin = animationAgeTicks * .085
    val parts = ArrayList<StaffDisplayPart>(35)
    repeat(7) { i ->
        val a = i * PI * 2 / 7
        val size = (.80 + charge * .48) * (1.0 - collapse * .995)
        parts += part(if (i == 6) Material.CRYING_OBSIDIAN else Material.BLACK_CONCRETE,
            cos(a) * .09, sin(a) * .09, sin(a * 2) * .07,
            size, size * .94, size, yaw = a, pitch = .38 + i * .15, roll = a * .5)
    }
    // Shards sweep in along the tangent before the tilted disk folds into the exposed core.
    val fold = smooth((5.0 - remaining) / 9.0)
    val band = (1.0 - fold).coerceAtLeast(.001)
    repeat(16) { i ->
        val a = i * PI / 8 + spin + fold * 1.62
        val r = diskRadius * band
        val z = sin(a) * r
        val width = (.58 + charge * .36) * band
        parts += part(if (i % 4 == 0) Material.SEA_LANTERN else if (i % 2 == 0) Material.MAGENTA_STAINED_GLASS else Material.PURPLE_STAINED_GLASS,
            cos(a) * r, -.44 * z, z, width * .32, .13 * band, width * .96,
            yaw = -a, pitch = atan2(.44 * cos(a), 1.0))
    }
    repeat(6) { i ->
        val pull = smooth((12.0 - remaining - i % 3 * .65) / (10.6 - i % 3 * .65))
        val a = i * PI / 3 - spin * .65 - pull * 1.62
        val r = diskRadius * (1.28 + .14 * (i % 2)) * (1.0 - pull)
        val size = (.24 + charge * .16) * (1.0 - smooth((pull - .63) / .37)).coerceAtLeast(.001)
        val z = sin(a) * r
        val rock = part(if (i % 2 == 0) Material.CRYING_OBSIDIAN else Material.AMETHYST_BLOCK,
            cos(a) * r, .84 * sin(a * 2) * (1.0 - pull) + .18 * z, z,
            size * .61, size * .69, size * (3.52 + pull * 1.12),
            yaw = -a, pitch = atan2(-.18 * cos(a), 1.0))
        parts += rock
        val tip = rock.rotation.transform(Vector3f(0f, 0f, -rock.scale.z * .45f - size.toFloat() * .52f))
        parts += StaffDisplayPart(Material.PEARLESCENT_FROGLIGHT, tip.add(rock.center),
            Vector3f(.35f, .38f, 1.05f).mul(size.toFloat()), rock.rotation)
    }
    val fedScale = growth.takeIf(Double::isFinite)?.coerceIn(1.0, staffBlackHoleGrowth(STAFF_BLACK_HOLE_TARGETS))?.toFloat() ?: 1f
    return parts.map { it.copy(center = Vector3f(it.center).mul(fedScale), scale = Vector3f(it.scale).mul(fedScale)) }
}

/** Visual only: lower the safe muzzle below the reticle, then join the actual ray at the head. */
internal fun staffLanceCenterOffset(distance: Double, length: Double): Double {
    val reach = staffLanceReach(length)
    val muzzle = minOf(reach, 2.0)
    val travel = reach - muzzle
    if (travel <= 0.001) return 0.0
    val current = distance.takeIf { it.isFinite() }?.coerceIn(muzzle, reach) ?: muzzle
    return -0.75 * ((reach - current) / travel).coerceIn(0.0, 1.0)
}

/** One deterministic yaw/pitch frame for the LANCE display and its particle accents. */
internal fun staffLanceOrientation(direction: Vector3f): Quaternionf {
    val x = direction.x.toDouble()
    val y = direction.y.toDouble()
    val z = direction.z.toDouble()
    if (!x.isFinite() || !y.isFinite() || !z.isFinite() || hypot(hypot(x, z), y) < 1.0e-8)
        return Quaternionf()
    val horizontal = hypot(x, z)
    val yaw = if (horizontal < 1.0e-8) 0.0 else atan2(x, z)
    val elevation = atan2(y, horizontal)
    return Quaternionf().rotationY(yaw.toFloat()).rotateX(-elevation.toFloat())
}

private fun emberDisplayParts(
    ageTicks: Int,
    durationTicks: Int,
    radius: Double,
    impact: Boolean,
    meteor: Boolean,
    charge: Double,
): List<StaffDisplayPart> {
    if (!impact && !meteor) return staffEmberFlightParts(staffEmberBodyParts(charge), ageTicks)
    // Impacts already include the native blast-radius factor. Use the same bound as the scene.
    val width = extent(radius, if (impact) 16.0 else 8.0, 0.85)
    val phase = progress(ageTicks, durationTicks)
    val parts = ArrayList<StaffDisplayPart>(if (impact) 48 else 14)
    if (impact) {
        val expand = 1.0 - kotlin.math.exp(-ageTicks / 2.4)
        val core = 1.0 - smooth(phase / 0.40) * 0.86
        val distance = 0.35 + width * expand + ageTicks * 0.045
        val plume = if (meteor) 1.0 + sin(phase * PI) * 1.1 else 1.0
        parts += part(Material.SEA_LANTERN, 0.0, 0.04, 0.0,
            1.75 * core, (if (meteor) 2.8 else 1.75) * core, 1.75 * core, roll = PI / 4,
            identity = "core:0")
        parts += part(Material.GOLD_BLOCK, 0.0, 0.10, 0.0,
            1.95 * core, 1.65 * core, 1.85 * core, roll = PI / 4,
            identity = "core:1")
        repeat(32) { index ->
            val y = (index + 0.5) / 32.0
            val radial = kotlin.math.sqrt(1.0 - y * y)
            val angle = index * 2.399963229728653
            val shard = (0.48 + width * 0.07) * (1.0 - phase * 0.70)
            val material = when {
                meteor && index % 3 == 0 -> Material.MAGMA_BLOCK
                index % 8 == 0 -> Material.BLACKSTONE
                index % 3 == 0 -> Material.YELLOW_STAINED_GLASS
                else -> Material.ORANGE_STAINED_GLASS
            }
            parts += part(material,
                cos(angle) * radial * distance, 0.18 + y * distance * plume + sin(phase * PI) * 0.45,
                sin(angle) * radial * distance, shard, shard * 0.82, shard * 1.8,
                yaw = angle, pitch = -y * 0.8, identity = "debris:$index")
        }
        repeat(14) { index ->
            val angle = index * 2.0 * PI / 14.0
            val ring = width * (.27 + .73 * smooth(ageTicks / 3.0))
            if (meteor) {
                // Heavy ejecta leave the contact point, arc once, then dissolve above the ground.
                val launch = 0.45 + distance * (0.85 + (index % 3) * 0.09)
                val h = 0.28 + sin(phase * PI) * (1.1 + (index % 4) * 0.22)
                val size = (0.52 + (index % 3) * 0.09) * (1.0 - phase * 0.55)
                parts += part(if (index % 3 == 0) Material.MAGMA_BLOCK else Material.BLACKSTONE,
                    cos(angle) * launch, h, sin(angle) * launch, size, size * 0.75, size * 1.35,
                    yaw = angle + phase * 1.4, pitch = phase * 2.0, roll = angle * 0.4,
                    identity = "ring:$index")
            } else {
                val rim = when {
                    ageTicks < 6 -> if (index % 2 == 0) Material.OCHRE_FROGLIGHT else Material.YELLOW_CONCRETE
                    ageTicks < 10 -> Material.ORANGE_CONCRETE
                    else -> Material.ORANGE_STAINED_GLASS
                }
                parts += groundRingLink(rim, ring, angle, angle + 2.0 * PI / 14.0,
                    .105 + .14 * sin(phase * PI), .15).copy(identity = "ring:$index")
            }
        }
        return parts
    }

    // The descending meteor has a cracked, hot stone nose and a tapering split plume.
    repeat(4) { index ->
        val material = when (index) {
            0 -> Material.OCHRE_FROGLIGHT
            1, 2 -> Material.MAGMA_BLOCK
            else -> Material.BLACKSTONE
        }
        val size = width * .88
        parts += part(material, 0.0, 0.0, .19 - index * .12,
            size, size * .87, size * 1.05,
            yaw = index * 0.70, pitch = index * 0.53, roll = index * 0.79,
            identity = "core:$index")
    }
    repeat(10) { index ->
        val row = index / 2
        val angle = index % 2 * PI + row * .36 + ageTicks * .21
        val taper = 1.0 - row * .17
        val spread = (.32 - row * .048) * width
        parts += part(when (row) {
            0 -> Material.OCHRE_FROGLIGHT
            1 -> Material.YELLOW_CONCRETE
            2 -> Material.ORANGE_CONCRETE
            else -> Material.ORANGE_STAINED_GLASS
        }, cos(angle) * spread, sin(angle) * spread, -.52 - row * .68,
            .32 * width * taper, .29 * width * taper, (1.04 - row * .06) * width,
            yaw = sin(angle) * .095, pitch = cos(angle) * .095, roll = angle,
            identity = "wake:$index")
    }
    return parts
}

/** Stretch the held hot spots in place. Fresh displays would spawn at the destination ahead of the orb. */
internal fun staffEmberFlightParts(body: List<StaffDisplayPart>, age: Int,
    travelled: Double = Double.POSITIVE_INFINITY): List<StaffDisplayPart> {
    if (age <= 0 || body.isEmpty()) return body
    val fly = smooth((age - 1) / 2.0).toFloat()
    val size = body.first().scale.x / .72f
    val heat = size.toDouble() * if (age == 1) .8 else 1.0
    val length = minOf(travelled.toFloat(), (if (age == 1) 4.55f else 6.05f) * (.78f + .22f * size))
    return body.mapIndexed { index, part ->
        val plate = index / 3
        val layer = index % 3
        if (layer == 2 && plate <= 5) {
            val from = Vector3f(part.center).mul(1.05f).apply { z = -minOf(.09f * size, .11f * length) }
            val to = Vector3f(from).mul(.17f)
            to.z = -length * when (plate) { 0 -> .74f; 1, 4 -> .53f; 2, 3 -> .66f; else -> 1f }
            if (plate == 5) from.z = -.68f * length
            val width = (when (plate) { 0 -> .27; 5 -> .115; else -> .145 }) * heat
            return@mapIndexed link(if (plate == 0) Material.OCHRE_FROGLIGHT else Material.YELLOW_CONCRETE,
                to, from, width, width).copy(identity = part.identity)
        }
        val center = Vector3f(part.center)
        val scale = Vector3f(part.scale)
        val rotation = Quaternionf(part.rotation)
        if (index == 0) scale.z *= 1f + .38f * fly
        else if (index > 1) {
            val back = when (plate) { 0 -> 1.68f; 5 -> 1.26f; 6 -> .19f; else -> .74f }
            val depth = when (layer) { 0 -> .84f; 1 -> 1.06f; else -> 1.27f }
            if (plate in 1..4) center.mul(1f + .37f * fly)
            center.z -= size * fly * back * depth
            scale.z *= 1f + fly * if (layer == 0) .18f else .7f
            if (layer == 0) rotation.slerp(Quaternionf().rotationZ((plate * PI / 2 + .24).toFloat()), .72f * fly)
        }
        part.copy(center = center, scale = scale, rotation = rotation)
    }
}

/** The primary EMBER body is shared by its held charge and projectile flight. */
internal fun staffEmberBodyParts(charge: Double, offset: Vector3f = Vector3f()): List<StaffDisplayPart> {
    val amount = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    val bloom = smooth((amount - 0.08) / 0.84)
    val body = (0.58 + 0.47 * bloom).toFloat()
    val directions = listOf(
        Vector3f(),
        Vector3f(-1f, 0f, 0f), Vector3f(1f, 0f, 0f),
        Vector3f(0f, -1f, 0f), Vector3f(0f, 1f, 0f),
        Vector3f(0f, 0f, -1f), Vector3f(0f, 0f, 1f),
    )
    return directions.flatMapIndexed { index, direction ->
        val central = index == 0
        val crustCenter = Vector3f(offset).add(Vector3f(direction).mul(if (central) 0f else body * 0.24f))
        val orangeCenter = if (central) Vector3f(offset).add(0f, 0f, -body * 0.34f)
            else Vector3f(offset).add(Vector3f(direction).mul(body * 0.38f)).add(0f, 0f, -body * 0.06f)
        val hotCenter = if (central) Vector3f(offset).add(0f, 0f, -body * 0.51f)
            else Vector3f(offset).add(Vector3f(direction).mul(body * 0.50f)).add(0f, 0f, -body * 0.12f)
        val crustSize = body * if (central) 0.72f else 0.56f
        listOf(
            StaffDisplayPart(Material.MAGMA_BLOCK, crustCenter,
                Vector3f(crustSize, crustSize, crustSize),
                Quaternionf().rotateXYZ(index * 0.17f, index * 0.23f, index * 0.31f),
                identity = if (central) "core:0" else "ember:$index:crust"),
            StaffDisplayPart(if (index % 2 == 0) Material.ORANGE_CONCRETE else Material.RED_CONCRETE,
                orangeCenter, Vector3f(body * 0.38f),
                Quaternionf().rotateXYZ(index * 0.29f, index * 0.13f, index * 0.37f),
                identity = if (central) "core:1" else "ember:$index:flame"),
            StaffDisplayPart(if (index % 2 == 0) Material.GLOWSTONE else Material.YELLOW_CONCRETE,
                hotCenter, Vector3f(body * 0.23f),
                Quaternionf().rotateXYZ(index * 0.11f, index * 0.41f, index * 0.19f),
                identity = "ember:$index:hotspot"),
        )
    }
}

/** The controller and ground geometry share this outward front; no oscillation or rebound. */
internal fun staffWaveFront(ageTicks: Int, range: Double, travelTicks: Int) =
    range.coerceAtLeast(0.0) * ((ageTicks - 2).toDouble() / travelTicks.coerceAtLeast(1)).coerceIn(0.0, 1.0)

private fun staffLanceReach(length: Double): Double =
    length.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.1, 64.0) ?: 0.1

/** Shared flight pacing for the display geometry and the particle trail. */
internal fun staffLanceFlightTicks(length: Double): Int {
    val reach = staffLanceReach(length)
    val travelTicks = ceil((reach - minOf(reach, 2.0)) / 8.0).toInt().coerceAtLeast(4)
    return 4 + travelTicks
}

internal fun staffLanceDuration(length: Double): Int = staffLanceFlightTicks(length) + 12

/** Lance holds at its safe muzzle for four ticks, then advances through the ray over 4–8 ticks. */
internal fun staffLanceFront(ageTicks: Int, length: Double): Double {
    val reach = staffLanceReach(length)
    val muzzle = minOf(reach, 2.0)
    val travelTicks = (staffLanceFlightTicks(length) - 4).coerceAtLeast(1)
    val progress = ((ageTicks.coerceAtLeast(0) - 4).toDouble() / travelTicks).coerceIn(0.0, 1.0)
    return muzzle + (reach - muzzle) * progress
}

private fun smooth(value: Double): Double {
    val t = value.coerceIn(0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)
}

private fun groundRingLink(material: Material, radius: Double, startAngle: Double, endAngle: Double,
    y: Double, thickness: Double): StaffDisplayPart {
    val start = Vector3f((cos(startAngle) * radius).toFloat(), y.toFloat(), (sin(startAngle) * radius).toFloat())
    val end = Vector3f((cos(endAngle) * radius).toFloat(), y.toFloat(), (sin(endAngle) * radius).toFloat())
    val cornerOverlap = thickness * 0.5 * tan(abs(endAngle - startAngle) * 0.5)
    return shortenedLink(material, start, end, thickness, thickness, cornerOverlap + 0.002)
}

private fun shortenedLink(material: Material, start: Vector3f, end: Vector3f,
    width: Double, height: Double, inset: Double): StaffDisplayPart {
    return trimmedLink(material, start, end, width, height, inset, inset)
}

private fun trimmedLink(material: Material, start: Vector3f, end: Vector3f,
    width: Double, height: Double, startInset: Double, endInset: Double): StaffDisplayPart {
    val delta = Vector3f(end).sub(start)
    val length = delta.length().coerceAtLeast(0.001f)
    val direction = Vector3f(delta).normalize()
    val safeStartInset = minOf(startInset, length * 0.2).toFloat()
    val safeEndInset = minOf(endInset, length * 0.2).toFloat()
    return link(material,
        Vector3f(start).fma(safeStartInset, direction),
        Vector3f(end).fma(-safeEndInset, direction),
        width, height)
}

internal fun link(material: Material, start: Vector3f, end: Vector3f, width: Double, height: Double): StaffDisplayPart {
    val delta = Vector3f(end).sub(start)
    val length = delta.length().coerceAtLeast(0.001f)
    val rotation = if (delta.lengthSquared() > 0.000001f)
        Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), Vector3f(delta).normalize()) else Quaternionf()
    return StaffDisplayPart(material, Vector3f(start).add(end).mul(0.5f),
        Vector3f(width.toFloat(), height.toFloat(), length), rotation)
}

private fun progress(ageTicks: Int, durationTicks: Int) =
    (ageTicks.coerceAtLeast(0).toDouble() /
        (((durationTicks - 1).coerceAtLeast(0) / StaffSpellDisplayEffects.FRAME_TICKS) * StaffSpellDisplayEffects.FRAME_TICKS).coerceAtLeast(1))
        .coerceIn(0.0, 1.0)

private fun extent(value: Double, max: Double, fallback: Double) =
    value.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.1, max) ?: fallback

private fun part(
    material: Material,
    x: Double,
    y: Double,
    z: Double,
    sx: Double,
    sy: Double,
    sz: Double,
    yaw: Double = 0.0,
    pitch: Double = 0.0,
    roll: Double = 0.0,
    identity: String? = null,
) = StaffDisplayPart(
    material,
    Vector3f(x.toFloat(), y.toFloat(), z.toFloat()),
    Vector3f(sx.toFloat(), sy.toFloat(), sz.toFloat()),
    Quaternionf().rotateY(yaw.toFloat()).rotateX(pitch.toFloat()).rotateZ(roll.toFloat()),
    identity = identity,
)

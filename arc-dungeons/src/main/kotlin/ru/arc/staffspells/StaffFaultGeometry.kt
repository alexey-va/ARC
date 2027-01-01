package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A compact ground rupture: eight heavy rim chunks, sixteen rising basalt wedges,
 * then twelve deterministic fragments that travel outward on short arcs.
 * Slot order and materials stay fixed for the whole scene so packet displays can
 * interpolate instead of replacing entities as the eruption moves.
 */
internal fun staffFaultDisplayParts(
    ageTicks: Int,
    durationTicks: Int,
    radius: Double,
    secondary: Boolean,
): List<StaffDisplayPart> {
    val reach = radius.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(1.8, 8.0) ?: 2.0
    val duration = durationTicks.coerceAtLeast(1).toDouble()
    val age = ageTicks.coerceAtLeast(0).toDouble()
    val emergence = faultSmooth(age / 7.0)
    val settle = faultSmooth((age - duration * 0.60) / (duration * 0.30))
    val expansion = faultSmooth(age / 11.0)
    val mass = 0.88 + reach * 0.075
    val secondaryLift = if (secondary) 0.28 else 0.0
    val parts = ArrayList<StaffDisplayPart>(36)

    repeat(8) { index ->
        val angle = index * PI / 4.0 + sin(index * 1.7) * 0.09
        val ring = reach * (0.16 + (index % 3) * 0.035)
        val width = (0.50 + (index % 3) * 0.055) * mass
        val height = (0.66 + (index % 4) * 0.075 + emergence * 0.16) * mass
        val depth = (0.52 + (index % 3) * 0.045) * mass
        val material = when (index) {
            0, 5 -> Material.BASALT
            1, 7 -> Material.OBSIDIAN
            2 -> Material.BLACKSTONE
            3 -> Material.CRYING_OBSIDIAN
            4 -> Material.POLISHED_BASALT
            else -> Material.AMETHYST_BLOCK
        }
        parts += faultPart(material, cos(angle) * ring, height * 0.5, sin(angle) * ring,
            width, height, depth, yaw = angle, pitch = 0.0, roll = sin(index * 1.3) * 0.08)
    }

    repeat(16) { index ->
        val angle = index * PI / 8.0 + sin(index * 2.11) * 0.12
        val startRadius = reach * (0.10 + (index % 3) * 0.025)
        val endRadius = reach * (0.34 + (index % 4) * 0.045)
        val radial = startRadius + (endRadius - startRadius) * expansion
        val height = (0.22 + (1.22 + (index % 4) * 0.12 + secondaryLift) *
            emergence * (1.0 - 0.22 * settle))
        val width = (0.42 + (index % 4) * 0.055) * mass
        val tall = (1.02 + (index % 5) * 0.105 + if (secondary) 0.12 else 0.0) * mass
        val depth = (0.42 + (index % 3) * 0.05) * mass
        val tilt = 0.12 + emergence * 0.18 + settle * 0.22 + sin(index * 1.37) * 0.045
        val sign = if (index % 2 == 0) 1.0 else -1.0
        val material = when (index % 8) {
            0, 5 -> Material.BASALT
            1, 4, 7 -> Material.BLACKSTONE
            2 -> Material.OBSIDIAN
            3 -> Material.POLISHED_BASALT
            6 -> Material.AMETHYST_BLOCK
            else -> Material.CRYING_OBSIDIAN
        }
        parts += faultPart(material, cos(angle) * radial, tall * 0.5 + height * 0.62,
            sin(angle) * radial, width, tall, depth,
            yaw = angle, pitch = sign * tilt, roll = -sign * (0.08 + settle * 0.12))
    }

    repeat(12) { index ->
        val flightTicks = duration * (0.62 + (index % 4) * 0.055)
        val flight = (age / flightTicks).coerceIn(0.0, 1.0)
        val arc = 4.0 * flight * (1.0 - flight)
        val sign = if (index % 2 == 0) 1.0 else -1.0
        val angle = index * PI / 6.0 + sign * 0.14 * sin(PI * flight)
        val startRadius = reach * 0.14
        val endRadius = reach * (0.52 + (index % 3) * 0.04)
        val radial = startRadius + (endRadius - startRadius) * faultSmooth(flight)
        val height = 0.48 + (1.15 + secondaryLift * 1.4 + (index % 3) * 0.10) * arc
        val width = (0.38 + (index % 3) * 0.055) * mass
        val tall = (0.46 + (index % 4) * 0.045) * mass
        val depth = (0.42 + (index % 3) * 0.06) * mass
        val material = when (index % 6) {
            0 -> Material.AMETHYST_BLOCK
            1, 5 -> Material.BASALT
            2 -> Material.POLISHED_BASALT
            3 -> Material.DEEPSLATE
            else -> Material.BLACKSTONE
        }
        parts += faultPart(material, cos(angle) * radial, height, sin(angle) * radial,
            width, tall, depth, yaw = angle + flight * sign * 0.28,
            pitch = sign * (0.22 + flight * 0.30), roll = -sign * (0.18 + flight * 0.12))
    }
    if (!secondary) return parts
    // Compact the centre at contact, then peel the basalt away from the core.
    val opening = faultSmooth(age / 3.2).toFloat()
    val lift = sin(PI * (age / 17.0).coerceIn(0.0, 1.0)).toFloat()
    parts.forEachIndexed { index, part ->
        val center = part.center
        if (index < 8) {
            center.mul(.31f + .69f * opening, .69f, .31f + .69f * opening)
            part.scale.y *= .69f
        } else {
            val spread = (.19f + .9f * opening) * (1.04f + .13f * sin(index * 2.43).toFloat())
            center.rotateY((if (index % 2 == 0) -.18f else .24f) * opening)
            center.mul(spread, .56f + .44f * opening, spread)
            center.y += (.36f + .41f * cos(index * 1.83).toFloat()) * lift
            part.scale.mul(.73f, 1f, .73f)
            part.rotation.rotateLocalZ(-center.x * .46f * opening)
        }
    }
    return parts
}

/** Preserve the fitted collision footprint. The far plates are the first to settle. */
internal fun staffFaultMeleeFollowThrough(parts: List<StaffDisplayPart>, age: Int): List<StaffDisplayPart> =
    buildList(40) {
        for (stone in parts) {
            val id = stone.identity ?: continue
            val slab = id.startsWith("fault:hammer:")
            val lip = id.startsWith("fault:rift:")
            val index = id.last().digitToInt()
            val lag = when {
                slab -> (3 - index) * 1.95
                lip -> (if (id.contains(":0:$index")) 3.1 else 0.0) + (2 - index) * .74
                index < 4 -> 3.5
                else -> 1.1
            }
            val local = age - STAFF_MELEE_CONTACT_TICK - lag
            val drop = faultSmooth((local - if (slab || lip) .3 else 1.4) / 4.0).toFloat()
            val moved = Vector3f(stone.center)
            moved.y += (-1.24f - moved.y) * drop
            val pose = stone.copy(center = moved, scale = Vector3f(stone.scale).mul(1f, 1f - .74f * drop, 1f))
            add(pose)
            if (slab || lip) {
                // Light the split on the exposed upper face. Its old undersurface sinks into the floor.
                val seam = pose.rotation.transform(Vector3f(if (index % 2 == 0) .06f else -.06f,
                    .49f * pose.scale.y, 0f)).add(moved)
                val heat = (1.0 - faultSmooth((local - 1.7) / 3.0)).toFloat().coerceAtLeast(.001f)
                add(StaffDisplayPart(if (slab) Material.OCHRE_FROGLIGHT else Material.ORANGE_CONCRETE,
                    seam, Vector3f(.19f * pose.scale.x, .14f * pose.scale.y, pose.scale.z).mul(heat),
                    Quaternionf(pose.rotation), identity = "fault:ember:$id"))
            }
        }
    }

internal const val STAFF_FAULT_SEAMS = 6
internal fun staffFaultHeading(i: Int) = i * PI * 2 / STAFF_FAULT_SEAMS + .28 + sin(3.2 * i) * .14

/** Six broken seams run from the exposed edge to the epicentre during the eight-tick warning. */
internal fun staffFaultWarningParts(age: Int, radius: Double, limits: List<Double> = emptyList()): List<StaffDisplayPart> {
    if (age !in 0..10 || !radius.isFinite() || radius <= 0.0) return emptyList()
    val fade = (1.0 - faultSmooth((age - 7) / 4.0)).toFloat()
    return buildList(30) {
        val turns = doubleArrayOf(0.0, .14, -.095, .12, -.17, 0.0)
        val radii = doubleArrayOf(1.0, .72, .56, .35, .19, 0.0)
        repeat(STAFF_FAULT_SEAMS) { i ->
            val heading = staffFaultHeading(i)
            val range = limits.getOrElse(i) { radius }.coerceIn(0.0, radius)
            val front = (age + 1.5 - i % 3 * .5) / 1.32
            fun point(j: Int): Vector3f {
                val a = heading + turns[j]
                return Vector3f((cos(a) * range * radii[j]).toFloat(), .053f, (sin(a) * range * radii[j]).toFloat())
            }
            var from = point(0)
            repeat(5) { j ->
                val to = point(j + 1)
                val delta = Vector3f(to).sub(from)
                val progress = (front - j).coerceIn(.001, 1.0).toFloat()
                val lit = j == 0 || front - j < 1.6
                val width = (if (lit) .13 else .082) * fade
                val material = if (lit) Material.PEARLESCENT_FROGLIGHT else Material.AMETHYST_BLOCK
                add(link(material, from, Vector3f(from).fma(progress, delta), width, width)
                    .copy(visible = progress > .01f && range > .01, identity = "fault:warning:$i:$j"))
                from = to
            }
        }
    }
}

private fun faultPart(
    material: Material,
    x: Double,
    y: Double,
    z: Double,
    width: Double,
    height: Double,
    depth: Double,
    yaw: Double,
    pitch: Double,
    roll: Double,
) = StaffDisplayPart(material,
    Vector3f(x.toFloat(), y.toFloat(), z.toFloat()),
    Vector3f(width.toFloat(), height.toFloat(), depth.toFloat()),
    Quaternionf().rotateY(yaw.toFloat()).rotateX(pitch.toFloat()).rotateZ(roll.toFloat()))

private fun faultSmooth(value: Double): Double {
    val t = value.coerceIn(0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)
}

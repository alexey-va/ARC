package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

internal const val STAFF_NOVA_HOLD_TICKS = 70
internal const val STAFF_NOVA_FAN_REACH = 18.0
internal const val STAFF_NOVA_FAN_HALF_ANGLE = .50
internal const val STAFF_NOVA_FAN_START_TICK = 2
internal const val STAFF_NOVA_CONTACT_TICK = 14
internal const val STAFF_NOVA_FIELD_TICKS = 26
internal const val STAFF_NOVA_ATTACK_TICKS = STAFF_NOVA_CONTACT_TICK + STAFF_NOVA_HOLD_TICKS + 6
internal data class StaffRootBranch(val key: String, val points: List<Vector3f>, val width: Double = 1.0,
    val parentKey: String? = null)
internal data class StaffRootWrap(val key: String, val feet: Vector3f, val radius: Double, val height: Double,
    val ageOffset: Int = 0)

/** A cast owns its seed: crooked branches vary between casts, never between animation frames. */
internal fun staffNovaFanPaths(reach: Double, seed: Long = 0L): List<StaffRootBranch> {
    val random = Random(seed)
    val roots = (0..6).map { lane ->
        val across = (lane - 3) / 3.0
        val bend = random.nextDouble(-.10, .10)
        val phase = random.nextDouble(0.0, PI * 2)
        val tip = random.nextDouble(-.018, .018)
        StaffRootBranch("lane-$lane", (0..5).map { knot ->
            val t = knot / 5.0
            val distance = .75 + (reach.coerceAtLeast(.75) - .75) * t
            val angle = across * STAFF_NOVA_FAN_HALF_ANGLE + tip * t +
                sin(t * PI) * (bend + sin(t * PI * 2.3 + phase) * .07)
            Vector3f((sin(angle) * distance).toFloat(), .12f, (cos(angle) * distance).toFloat())
        }, random.nextDouble(.87, 1.16))
    }
    return roots + listOf(1, 3, 5).map { index -> rootOffshoot(roots[index], random, index) }
}

internal fun staffNovaSnarePaths(radius: Double, seed: Long = 0L): List<StaffRootBranch> {
    val random = Random(seed xor 0x62495L)
    val roots = (0..7).map { root ->
        val angle = root * PI / 4 + random.nextDouble(-.13, .13)
        val curl = random.nextDouble(.22, .48) * if (root % 2 == 0) 1 else -1
        StaffRootBranch("claw-$root", (0..5).map { knot ->
            val t = knot / 5.0
            val bend = angle + sin(t * PI) * curl + sin(t * PI * 2) * .12
            val distance = radius.coerceAtLeast(.5) * (1.0 - t * .97)
            Vector3f((cos(bend) * distance).toFloat(), .12f, (sin(bend) * distance).toFloat())
        }, random.nextDouble(.86, 1.15))
    }
    return roots + listOf(0, 2, 4, 6).map { index -> rootOffshoot(roots[index], random, index) }
}

private fun rootOffshoot(parent: StaffRootBranch, random: Random, index: Int): StaffRootBranch {
    val start = Vector3f(parent.points[2 + index % 2])
    val direction = Vector3f(parent.points[3 + index % 2]).sub(start).normalize()
    val side = if (index % 3 == 0) -1f else 1f
    val sideways = Vector3f(direction.z * side, 0f, -direction.x * side)
    val length = random.nextDouble(1.05, 1.85).toFloat()
    return StaffRootBranch("${parent.key}:twig", listOf(start,
        Vector3f(start).add(Vector3f(direction).mul(length * .28f)).add(Vector3f(sideways).mul(length * .55f)),
        Vector3f(start).add(Vector3f(direction).mul(length * .9f)).add(Vector3f(sideways).mul(length))),
        .53, parent.key)
}

internal fun staffRootNearestPoint(path: StaffRootBranch, at: Vector3f): Vector3f? =
    path.points.zipWithNext().map { (from, to) ->
        val dx = to.x - from.x
        val dz = to.z - from.z
        val length = dx * dx + dz * dz
        val t = if (length < 1e-8f) 1f else (((at.x - from.x) * dx + (at.z - from.z) * dz) / length).coerceIn(0f, 1f)
        Vector3f(from).lerp(to, t)
    }.minByOrNull { hypot((it.x - at.x).toDouble(), (it.z - at.z).toDouble()) }

internal fun staffNovaFanFront(age: Int, reach: Double): Double = .75 +
    (reach.coerceAtLeast(.75) - .75) * ((age - STAFF_NOVA_FAN_START_TICK).toDouble() /
        (STAFF_NOVA_CONTACT_TICK - STAFF_NOVA_FAN_START_TICK)).coerceIn(0.0, 1.0)

private data class RootGrowth(val body: List<StaffDisplayPart>, val tip: Vector3f, val heading: Vector3f)

private fun rootGrowth(path: StaffRootBranch, distance: Double, fade: Double, prefix: String,
    radialFront: Double? = null): RootGrowth {
    val lengths = path.points.zipWithNext().map { (from, to) -> hypot((to.x - from.x).toDouble(), (to.z - from.z).toDouble()) }
    val total = lengths.sum().coerceAtLeast(.001)
    var passed = 0.0
    var active = 0
    var tip = Vector3f(path.points.first())
    var heading = Vector3f(0f, 0f, 1f)
    val body = path.points.zipWithNext().mapIndexed { joint, (from, to) ->
        val length = lengths[joint]
        val startRadius = hypot(from.x.toDouble(), from.z.toDouble())
        val endRadius = hypot(to.x.toDouble(), to.z.toDouble())
        val grow = if (radialFront != null) {
            if (endRadius - startRadius < .001) if (radialFront >= startRadius) 1.0 else 0.0
            else ((radialFront - startRadius) / (endRadius - startRadius)).coerceIn(0.0, 1.0)
        } else if (length < .001) if (distance >= passed) 1.0 else 0.0
            else ((distance - passed) / length).coerceIn(0.0, 1.0)
        val end = Vector3f(from).lerp(to, grow.toFloat())
        val taper = if (radialFront != null) {
            val along = ((startRadius + endRadius) * .5 - 1.0) / (STAFF_NOVA_FAN_REACH - 1.0)
            1.0 - .53 * along.coerceIn(0.0, 1.0)
        } else .80
        val width = (.42 - .18 * passed / total) * path.width * fade * grow * taper
        val part = rootLink("$prefix:${path.key}:$joint", from, end, width,
            if (joint % 3 == 1) Material.MOSS_BLOCK else Material.DARK_OAK_WOOD)
        if (grow > 0) {
            active = joint
            tip = end
            val delta = Vector3f(to).sub(from)
            if (delta.lengthSquared() > 1e-8f) heading = delta.normalize()
        }
        passed += length
        part
    }
    // Burrow the old tail on very jagged terrain; two pooled scenes still fit the 96-part field budget.
    val segments = when {
        path.parentKey != null -> 4
        radialFront != null -> 8
        else -> 6 // Leave four slots per claw for its curling crown.
    }
    val start = (active - segments + 1).coerceAtLeast(0)
    return RootGrowth(body.drop(start).take(segments), tip, heading)
}

/** Crooked surface roots share a swept radial front and keep their accepted victim wraps separate. */
internal fun staffNovaFanParts(age: Int, duration: Int, reach: Double,
    paths: List<StaffRootBranch>): List<StaffDisplayPart> {
    if (age >= duration) return emptyList()
    val fade = rootSmooth((duration - age) / 6.0)
    val front = staffNovaFanFront(age, reach)
    return paths.flatMap { path ->
        if (path.points.size < 2) return@flatMap emptyList()
        val first = path.points.first()
        val grown = front - hypot(first.x.toDouble(), first.z.toDouble())
        val root = rootGrowth(path, grown, fade, "root:fan", front)
        if (path.parentKey != null) return@flatMap root.body
        // Tall outside barbs frame a low centre. Hook back into the swept area, never past the clipped tip.
        val lane = path.key.removePrefix("lane-").toIntOrNull() ?: 3
        val edge = kotlin.math.abs(lane - 3) / 3.0
        val lift = rootSmooth(grown / 2.0) * fade
        val curl = rootSmooth((age - STAFF_NOVA_CONTACT_TICK + 2.0) / 5.0)
        val height = (.57 + .81 * edge + .14 * (lane % 2)) * lift
        fun thorn(back: Double, up: Double) = Vector3f(root.tip).add(
            (-root.heading.x * back * lift).toFloat(), (height * up).toFloat(), (-root.heading.z * back * lift).toFloat())
        val fork = thorn(.36 - .24 * curl, .74)
        val hook = thorn(.06 + .72 * curl, 1.18 - .44 * curl)
        val glint = Vector3f(root.tip).add(0f, .14f, 0f)
        val streak = Vector3f(glint).fma((-(1.26 + edge * .86) * lift).toFloat(), root.heading)
        root.body + rootLink("root:fan:${path.key}:hook:0", root.tip, fork, (.25 + edge * .09) * lift, Material.MOSS_BLOCK) +
            rootLink("root:fan:${path.key}:hook:1", fork, hook, (.14 + edge * .06) * lift, Material.VERDANT_FROGLIGHT) +
            rootLink("root:fan:${path.key}:glint", streak, glint, (.12 + edge * .045) * lift, Material.LIME_CONCRETE)
    }
}

/** Perimeter buds warn for eight ticks, then irregular claws and their offshoots close together. */
internal fun staffNovaSnareParts(age: Int, duration: Int, paths: List<StaffRootBranch>): List<StaffDisplayPart> {
    if (age >= duration) return emptyList()
    val prepare = rootSmooth(age / 8.0)
    val close = rootSmooth((age - 8.0) / (STAFF_NOVA_CONTACT_TICK - 8))
    val progress = .18 * prepare + .82 * close
    val fade = rootSmooth((duration - age) / 6.0)
    return paths.flatMap { path ->
        if (path.points.size < 2) return@flatMap emptyList()
        val length = path.points.zipWithNext().sumOf { (a, b) -> hypot((b.x - a.x).toDouble(), (b.z - a.z).toDouble()) }
        val root = rootGrowth(path, length * progress, fade, "root:snare")
        if (path.parentKey != null) return@flatMap root.body
        val tall = path.key.removePrefix("claw-").toIntOrNull()?.rem(2) == 0
        val grow = if (tall) rootSmooth((age - 3.0) / 7.0) else rootSmooth((age - 7.0) / 6.0)
        val curl = if (tall) rootSmooth((age - 8.0) / 5.0) else rootSmooth((age - 11.0) / 3.0)
        val size = grow * fade
        // Grow from a sampled ground joint, even when the real path was cut short on a ledge.
        val outside = path.points.first()
        val r = hypot(outside.x.toDouble(), outside.z.toDouble()).coerceAtLeast(.001)
        val inner = minOf(r, if (tall) 1.58 else 1.27)
        val planted = staffRootNearestPoint(path, Vector3f(outside).mul((inner / r).toFloat())) ?: root.tip
        val base = Vector3f(root.tip).lerp(planted, close.toFloat())
        val angle = kotlin.math.atan2(outside.z.toDouble(), outside.x.toDouble())
        val height = (if (tall) 2.58 else 1.18) * size
        fun point(dr: Double, turn: Double, y: Double) = Vector3f(base).add(
            (cos(angle) * dr - sin(angle) * turn).toFloat(), y.toFloat(),
            (sin(angle) * dr + cos(angle) * turn).toFloat())
        val knee = point(.12, .12, height * .42)
        val shoulder = point(.12 - .24 * curl, .25, height * .81)
        val hook = point(.45 - 1.22 * curl, .38, height * (1.12 - .19 * curl))
        val leaf = point(.49 - .25 * curl, .43, height * .94)
        val bud = 1.0 - rootSmooth((age - 6.0) / 5.0)
        val stalk = Vector3f(shoulder).lerp(outside, bud.toFloat())
        leaf.lerp(Vector3f(outside).add(0f, (.32 + .3 * prepare).toFloat(), 0f), bud.toFloat())
        val prefix = "root:snare:${path.key}:hook"
        root.body + rootLink("$prefix:0", base, knee, .27 * size, Material.DARK_OAK_WOOD) +
            rootLink("$prefix:2", knee, shoulder, .19 * size, Material.MOSS_BLOCK) +
            rootLink("$prefix:1", shoulder, hook, .115 * size, Material.LIME_CONCRETE) +
            rootLink("$prefix:leaf", stalk, leaf, .17 * size + .22 * bud, Material.VERDANT_FROGLIGHT)
    }
}

internal fun staffNovaFieldParticles(age: Int, secondary: Boolean, reach: Double,
    paths: List<StaffRootBranch>): List<StaffParticleSample> {
    if (age !in 2..STAFF_NOVA_CONTACT_TICK) return emptyList()
    val parts = if (secondary) staffNovaSnareParts(age, STAFF_NOVA_FIELD_TICKS, paths)
        else staffNovaFanParts(age, STAFF_NOVA_FIELD_TICKS, reach, paths)
    val tips = if (secondary && age <= 6) ":hook:leaf" else ":hook:1"
    val leaf = staffFade(0xd8ff84, 0x368746, 1.08f)
    return buildList {
        parts.filter { it.identity?.endsWith(tips) == true }.forEach { part ->
            val tip = Vector(part.center.x.toDouble(), part.center.y.toDouble(), part.center.z.toDouble())
            add(StaffParticleSample(Particle.DUST_COLOR_TRANSITION, tip, data = leaf))
            if (age == STAFF_NOVA_CONTACT_TICK) {
                add(StaffParticleSample(Particle.HAPPY_VILLAGER, tip.clone().add(Vector(0.0, .22, 0.0))))
                add(StaffParticleSample(Particle.CRIT, tip, count = 3, spread = Vector(.12, .17, .12), speed = .09))
            }
        }
    }
}

/** Two crooked climbing vines per target; eight targets fit one 48-part scene. */
internal fun staffNovaWrapParts(age: Int, duration: Int, targets: List<StaffRootWrap>): List<StaffDisplayPart> {
    return targets.take(8).flatMap { target ->
        val localAge = age - target.ageOffset
        if (localAge < 0 || localAge >= duration) return@flatMap emptyList()
        val grow = rootSmooth((localAge + 1) / 5.0)
        val fade = rootSmooth((duration - localAge) / 6.0)
        (0 until 2).flatMap { vine ->
            fun point(t: Double): Vector3f {
                val angle = vine * PI + t * PI * 1.35 + sin(t * PI) * .18
                val r = target.radius * (1.42 - grow * .46 + sin(t * PI) * .05)
                return Vector3f(target.feet).add((cos(angle) * r).toFloat(),
                    (.10 + t * target.height * .82 * grow).toFloat(), (sin(angle) * r).toFloat())
            }
            (0 until 3).map { joint ->
                val bend = rootSmooth((localAge - (duration - 6) - (2 - joint) * 1.5) / 3.0)
                val part = rootLink("root:wrap:${target.key}:$vine:$joint", point(joint / 3.0), point((joint + 1) / 3.0),
                    (.23 - joint * .035) * grow * fade,
                    when {
                        localAge in (joint * 2)..(joint * 2 + 1) -> Material.VERDANT_FROGLIGHT
                        joint == 0 -> Material.DARK_OAK_WOOD
                        joint == 1 -> Material.MOSS_BLOCK
                        else -> Material.FLOWERING_AZALEA_LEAVES
                    })
                if (bend > 0) {
                    val leaf = joint == 2
                    val drop = if (leaf) ((localAge - (duration - 6)) / 4.0).coerceIn(0.0, 1.0) else bend
                    val angle = (1.56 * bend).toFloat()
                    part.center.sub(target.feet).rotateY(angle).mul((1 + .66 * bend).toFloat())
                    part.center.y = (part.center.y * (1 - drop * drop) + .07 * drop).toFloat()
                    part.center.add(target.feet)
                    part.rotation.rotateLocalY(angle)
                    if (leaf) {
                        part.rotation.slerp(Quaternionf().rotationY((vine * PI + 3.9 * drop).toFloat())
                            .rotateZ((.65 * (1 - drop)).toFloat()), bend.toFloat())
                        part.scale.lerp(Vector3f(.42f, .065f, .26f), bend.toFloat())
                    } else part.scale.z *= (1 - .95 * bend).toFloat()
                }
                part
            }
        }
    }
}

private fun rootLink(id: String, from: Vector3f, to: Vector3f, width: Double, material: Material): StaffDisplayPart {
    val delta = Vector3f(to).sub(from)
    val length = delta.length().coerceAtLeast(.001f)
    val rotation = if (delta.lengthSquared() > 1e-8f)
        Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), delta.normalize()) else Quaternionf()
    return StaffDisplayPart(material, Vector3f(from).add(to).mul(.5f),
        Vector3f(width.coerceAtLeast(.001).toFloat(), width.coerceAtLeast(.001).toFloat(), length * 1.04f), rotation, identity = id)
}
private fun rootSmooth(x: Double) = x.coerceIn(0.0, 1.0).let { it * it * (3.0 - 2.0 * it) }

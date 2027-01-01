package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private fun moonEase(value: Double) = value.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

// A single arc has two or three solid bevels, depending on how many blades share the scene.
// The local Z axis runs along each chord. The up vector locks every bevel to the same face.
private class MoonBlade(val edge: Vector3f, val front: Vector3f, val axis: Vector3f, val size: Float) {
    fun point(x: Float, y: Float) = Vector3f(edge).fma(x * size, front).fma(y * size, axis)

    fun draw(out: MutableList<StaffDisplayPart>, count: Int, radius: Float, depth: Float, width: Float,
        materials: Array<Material>, names: Array<String>) {
        val face = Vector3f(front).cross(axis).normalize()
        val previous = Array(materials.size) { point(-depth, radius) }
        repeat(count) { i ->
            val angle = PI * (i + 1) / count
            val h = sin(angle).toFloat()
            val v = cos(angle).toFloat()
            val edgePoint = point(depth * (h - 1f), radius * v)
            val direction = Vector3f(front).mul(depth * v).fma(-radius * h, axis)
            val normal = Vector3f(face).cross(direction).normalize()
            val taper = sin(PI * (i + .5) / count).toFloat()
            val band = width * size * taper * (.5f + .5f * taper)
            // Share endpoints at the horns, but cut each inset along its own tangent.
            materials.forEachIndexed { j, material ->
                val k = (j + .5f) / materials.size
                val end = Vector3f(edgePoint).fma(-width * size * h * (.5f + .5f * h) * k, normal)
                val center = previous[j]
                val along = Vector3f(end).sub(center)
                val length = along.length()
                val tangent = along.div(length)
                val rotation = Quaternionf().lookAlong(-tangent.x, -tangent.y, -tangent.z,
                    face.x, face.y, face.z).conjugate()
                val thickness = size * (.06f + .13f * taper) * (1f + .1f * j)
                val scale = Vector3f(band * 1.2f / materials.size, thickness, length + size * .046f)
                out += StaffDisplayPart(material, center.lerp(end, .5f), scale, rotation, identity = names[j] + i)
                previous[j] = end
            }
        }
    }
}

private val blueBlade = arrayOf(Material.SMOOTH_QUARTZ, Material.BLUE_ICE, Material.BLUE_CONCRETE)
private val violetBlade = arrayOf(Material.PEARLESCENT_FROGLIGHT, Material.AMETHYST_BLOCK, Material.PURPLE_CONCRETE)

private fun MutableList<StaffDisplayPart>.moonStar(id: String, center: Vector3f, r: Float, material: Material,
    rotation: Quaternionf = Quaternionf()) {
    val size = r.coerceAtLeast(.001f)
    add(StaffDisplayPart(material, center, Vector3f(.15f, 1.7f, .15f).mul(size), rotation, identity = "$id:v"))
    add(StaffDisplayPart(material, center, Vector3f(1.16f, .16f, .16f).mul(size), rotation, identity = "$id:h"))
}

internal fun staffLunarCut(progress: Double, follow: Double): List<StaffDisplayPart> = buildList(40) {
    // Melee owns the reach fitting and sends the contact pose two ticks before damage.
    val sweep = sin(progress * PI).toFloat()
    val p = progress.toFloat()
    val f = follow.toFloat()
    val size = .08f + .92f * p
    val blade = MoonBlade(Vector3f(-.42f + sweep * 1.58f - .88f * p - .75f * f, .1f + .23f * sweep - .04f * p,
        1.44f + 1.6f * p), Vector3f(-.85f, -.045f, .73f), Vector3f(.016f + .08f * f, .966f, .09f), size)
    blade.draw(this, 12, 1.51f, 3.04f, .83f, blueBlade, arrayOf("lunar:arc:", "lunar:echo:", "lunar:spine:"))
    moonStar("lunar:star", blade.point(-1.54f, .12f), .37f * size, Material.OCHRE_FROGLIGHT)
    moonStar("lunar:cut", Vector3f(0f, -.25f, .69f), .92f * (2 * p - 1).coerceAtLeast(0f) * (1 - f), Material.SMOOTH_QUARTZ,
        Quaternionf().rotationZ(-1.11f))
}

// Chords are ordered top to bottom. Extinguish the low horn first without recycling its handles.
internal fun staffLunarCutFade(index: Int, fade: Double, follow: Double): Float {
    val visibility = if (index >= 36 || fade <= .001) fade else (fade * 12 - (index / 3)).coerceIn(0.0, 1.0)
    val gleam = if (index < 36 && index % 3 == 1) .83 + .17 * follow else 1.0
    return (visibility * gleam).toFloat().coerceAtLeast(.001f)
}

private val iceJaw = arrayOf(Material.SMOOTH_QUARTZ, Material.BLUE_CONCRETE)
private val irisJaw = arrayOf(Material.PEARLESCENT_FROGLIGHT, Material.PURPLE_CONCRETE)

// The two tip-to-tip crescents occupy 34 handles. Four long cuts, two inlays and
// eight flying chips reuse the remaining 14 from the start until the field fades.
internal fun staffLunarScissors(age: Int, radius: Double): List<StaffDisplayPart> = buildList(48) {
    val grow = moonEase(age / 5.0).toFloat()
    val poise = moonEase(age / 9.0).toFloat()
    val shut = ((age - 8) / 6f).coerceIn(0f, 1f).let { it * it }
    val exit = moonEase((age - 16) / 6.0).toFloat()
    val tilt = .17f + .24f * poise + .48f * shut + .18f * exit
    val size = ((.13f + .87f * grow) * (1 - exit)).coerceAtLeast(.0005f)
    repeat(2) { side ->
        val s = side * 2f - 1f
        val edge = Vector3f(s * ((1.52f + .29f * poise) * (1 - shut) - 1.56f * exit),
            1.12f + (.74f + .18f * poise) * (1 - shut) - .85f * exit,
            s * (-.68f * (1 - shut) + .62f * exit))
        val front = Vector3f(-s * .954f * cos(tilt), -sin(tilt), s * .3f * cos(tilt))
        val axis = Vector3f(-s * .954f * sin(tilt), cos(tilt), s * .3f * sin(tilt))
        val blade = MoonBlade(edge, front, axis, size)
        blade.draw(this, 8, 2.1f + .31f * shut, 1.76f - .64f * shut, .68f,
            if (side == 0) iceJaw else irisJaw, arrayOf("moon:$side:", "moon:$side:rib:"))
        add(StaffDisplayPart(Material.OCHRE_FROGLIGHT, Vector3f(edge).add(s * .12f * size, 0f, 0f),
            Vector3f(.18f * size), Quaternionf().rotationZ(.7854f), identity = "moon:$side:8"))
    }
    val reach = moonFieldRadius(radius)
    val spread = (1 - ((20 - age) / 6f).coerceIn(0f, 1f).let { it * it * it })
    val life = (1.0 - moonEase((age - 24) / 6.0)).toFloat()
    val power = (spread * life).coerceAtLeast(.001f)
    repeat(2) { side ->
        val angle = if (side == 0) .61f else -.61f
        val axis = Vector3f(cos(angle), 0f, -sin(angle))
        val tint = if (side == 0) Material.BLUE_ICE else Material.AMETHYST_BLOCK
        fun shard(i: Int, material: Material, center: Vector3f, scale: Vector3f, rot: Quaternionf) {
            add(StaffDisplayPart(material, center, scale.mul(power), rot, identity = "moon:shard:" + (side * 7 + i)))
        }
        shard(0, Material.SMOOTH_QUARTZ, Vector3f(0f, .085f, 0f), Vector3f(reach * 1.27f, .09f, .07f),
            Quaternionf().rotationY(angle))
        repeat(2) { k ->
            val sign = k * 2f - 1f
            shard(1 + k, tint, Vector3f(axis).mul(sign * reach * .49f * spread).add(0f, .061f, 0f),
                Vector3f(reach * .97f, .088f, .17f), Quaternionf().rotationY(angle))
            repeat(2) { j ->
                val lift = sin(PI * ((age - 15) / (9.0 + j)).coerceIn(0.0, 1.0)).toFloat()
                val center = Vector3f(axis).mul(sign * reach * (.41f + .30f * j) * spread)
                    .add(0f, .32f + (.67f + .21f * j) * lift, 0f)
                shard(3 + 2 * k + j, if (j == 0) tint else Material.SMOOTH_QUARTZ, center,
                    Vector3f(.39f, .125f, .14f), Quaternionf().rotationY(angle).rotateZ(sign * (.38f + .69f * lift)))
            }
        }
    }
}

internal const val LUNAR_SECONDARY_RADIUS_BONUS = .7

/** The radius enchantment applies to the whole field, including the blades' extra reach. */
internal fun staffLunarVisualRadius(base: Double, multiplier: Double) =
    (base + LUNAR_SECONDARY_RADIUS_BONUS) * multiplier - LUNAR_SECONDARY_RADIUS_BONUS

private fun moonFieldRadius(radius: Double) =
    ((radius.takeIf(Double::isFinite) ?: 2.2) + LUNAR_SECONDARY_RADIUS_BONUS).coerceIn(.8, 16.0).toFloat()

internal fun staffLunarScissorMotes(age: Int, radius: Double): List<StaffParticleSample> = buildList {
    if (age !in 2..26) return@buildList
    val reach = moonFieldRadius(radius)
    repeat(2) { side ->
        val s = side * 2.0 - 1.0
        val dust = staffFade(0xf6fcff, if (side == 0) 0x7ad8ff else 0xc995ff, .9f)
        if (age < 16) {
            val sweep = moonEase(age / 16.0)
            val count = if (age in 10..14) 8 else 2
            repeat(count) { i ->
                val x = s * (1 - sweep) * 2.64 + s * (i - count * .5) * .17
                val y = 2.06 - .98 * sweep + (i - count * .5) * .19
                add(StaffParticleSample(if (i == 0) Particle.END_ROD else Particle.DUST_COLOR_TRANSITION,
                    Vector(x, y, -s * .65 * (1 - sweep)), data = if (i == 0) null else dust))
            }
        } else repeat(7) { i ->
            val u = (i - 3) / 3.0
            val offset = if (age == 16) Vector(u * 1.24, 1.27 + s * u * 1.13, -.22)
                else Vector(u * reach * .79, .19 + .18 * abs(u), s * u * reach * .55)
            add(StaffParticleSample(if (i == 0 && age == 16) Particle.END_ROD else Particle.DUST_COLOR_TRANSITION,
                offset, data = if (i == 0 && age == 16) null else dust))
        }
    }
}

// Controller yaw follows the actual clipped ray and returning player. Flip the
// inlay at the hinge, including early turns against a wall.
internal fun staffLunarFlightBlade(yaw: Float, age: Int, turnAge: Int): List<StaffDisplayPart> = buildList(46) {
    val back = turnAge >= 1
    val flare = (moonEase((turnAge + 4) / 4.0) * (1 - moonEase((turnAge - 2) / 4.0))).toFloat()
    val light = (moonEase((turnAge + 2) / 2.0) * (1 - moonEase((turnAge - 1) / 3.0))).toFloat()
    val grow = moonEase(age / 3.0).toFloat()
    val caught = (1 - moonEase((age - 21) / 4.0)).toFloat()
    val size = ((.12f + .88f * grow) * (1 + .42f * flare) * caught).coerceAtLeast(.001f)
    val tilt = .39f + .33f * flare
    val heading = .60f - yaw
    val front = Vector3f(-cos(heading) * cos(tilt), -sin(tilt), sin(heading) * cos(tilt))
    val axis = Vector3f(-cos(heading) * sin(tilt), cos(tilt), sin(heading) * sin(tilt))
        .rotateAxis(-.29f - .39f * sin(age * .45f), front.x, front.y, front.z)
    val edge = Vector3f(front).mul(.46f * size).add(0f, .24f * size + .64f * flare, 0f)
    val blade = MoonBlade(edge, front, axis, size)
    blade.draw(this, 10, 1.58f, 1.83f, .77f, if (back) violetBlade else blueBlade,
        arrayOf("lunar:boomerang:", "lunar:boomerang:bevel:", "lunar:boomerang:rib:"))
    val nested = MoonBlade(blade.point(-.92f - .26f * flare, 0f), front, axis, size * (.81f + .19f * flare))
    nested.draw(this, 8, .84f, .83f, .27f, arrayOf(if (back) Material.BLUE_ICE else Material.AMETHYST_BLOCK),
        arrayOf("lunar:boomerang:inner:"))
    moonStar("lunar:boomerang:star", blade.point(-1.99f * .77f, 0f), .31f * size, Material.OCHRE_FROGLIGHT)
    moonStar("lunar:boomerang:turn", Vector3f(0f, 1.18f, 0f), light * 1.86f, Material.OCHRE_FROGLIGHT,
        Quaternionf().rotationY(-yaw))
    val wake = (1 - flare) * grow * caught
    val behind = Vector3f(sin(yaw), 0f, -cos(yaw))
    repeat(4) { i ->
        val s = if (i < 2) -1f else 1f
        val outer = i % 2 == 0
        val length = (if (outer) 2.61f else 2.19f) * wake
        val center = blade.point(if (outer) -1.08f else -.64f, s * (if (outer) 1.42f else 1.08f))
            .fma(length * .5f, behind)
        val width = if (outer) .106f else .063f
        add(StaffDisplayPart(if (back) Material.PURPLE_STAINED_GLASS else Material.LIGHT_BLUE_STAINED_GLASS,
            center, Vector3f(width * wake, width * wake, length).max(Vector3f(.001f)), Quaternionf().rotationY(-yaw),
            identity = "lunar:boomerang:wake:$i"))
    }
}

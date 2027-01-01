package ru.arc.staffspells

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal const val STAFF_METEOR_WARNING_TICKS = 15
internal const val STAFF_METEOR_RADIUS = 3.5

/** The projectile controller sets height and contact. A low ceiling or early collision shortens the warning. */
internal class StaffLandingCue(val index: Int, origin: Location, at: Location,
    private val meteorRadius: Double = STAFF_METEOR_RADIUS) {
    val offset = Vector3f((at.x - origin.x).toFloat(), (at.y - origin.y).toFloat(), (at.z - origin.z).toFloat())
    var height = Double.POSITIVE_INFINITY
    var cancelled = false
    private var struckAt: Int? = null
    private var hailEdge: List<Vector3f?>? = null

    /** Keep the six exposed facets of this lobe. Sample cover once, before the warning starts. */
    fun markHailEdge(at: Location, radius: Double) {
        if (index == 0) return
        val outward = atan2(offset.z, offset.x)
        val start = at.clone().add(0.0, .12, 0.0)
        hailEdge = List(6) { ray ->
            val theta = outward + (ray - 2.5) * PI / 9
            val dx = cos(theta) * radius
            val dz = sin(theta) * radius
            if (visible(start, start.clone().add(dx, 0.0, dz))) Vector3f(dx.toFloat(), 0f, dz.toFloat()) else null
        }
    }

    fun parts(age: Int, meteor: Boolean): List<StaffDisplayPart> {
        if (cancelled) return emptyList()
        if (height <= 0.0 && struckAt == null) struckAt = age
        val after = struckAt?.let { age - it } ?: -1
        return if (meteor) meteorRim(age, after) else hailStar(age, after)
    }

    /** Three locked zones share one scene, including the coals after each independent strike. */
    private fun meteorRim(age: Int, after: Int): List<StaffDisplayPart> {
        if (after >= 10) return emptyList()
        val hot = ((13.0 - height) / 10.0).coerceIn(0.0, 1.0)
        val scorch = (after / 5.0).coerceIn(0.0, 1.0)
        val fade = ((10 - after) / 6f).coerceIn(0f, 1f)
        return List(16) { i ->
            val angle = i * PI / 8.0
            val seed = sin((i + index * 17) * 29.73)
            // Two chasing spark crests trace each locked circumference before the stone falls.
            val crest = (.5 + .5 * cos(2 * angle - age * .43 + index * 2.1)).let { it * it * it }
            val radius = meteorRadius + scorch * seed * .24
            val width = (.125 + .085 * hot).toFloat() * fade
            val height = if (after >= 0) width else (.13 + crest * .24 + hot * .23).toFloat()
            val material = when {
                after >= 0 -> if (i % 3 == 0) Material.BLACKSTONE else Material.MAGMA_BLOCK
                hot > .65 -> if (i % 4 == 0) Material.OCHRE_FROGLIGHT else Material.YELLOW_CONCRETE
                crest > .52 -> Material.YELLOW_CONCRETE
                else -> Material.ORANGE_CONCRETE
            }
            val lift = .026 + height / 2 + (.20 + seed * .10) * sin(PI * scorch)
            val length = if (after >= 0) .24 + seed * .085 else 2 * meteorRadius * sin(PI / 16) * .96
            StaffDisplayPart(material,
                Vector3f(offset).add((cos(angle) * radius).toFloat(), lift.toFloat(), (sin(angle) * radius).toFloat()),
                Vector3f(width, height, length.toFloat() * fade), Quaternionf().rotationY(-angle.toFloat()),
                identity = "ember:rim:$index:$i")
        }
    }

    /** Four stars fit one scene. Paired barbs on alternate rays preserve the six-point silhouette. */
    private fun hailStar(age: Int, after: Int): List<StaffDisplayPart> {
        if (after >= 6) return emptyList()
        val size = ((age + 1) / 3f).coerceAtMost(1f) * ((6 - after) / 5f).coerceAtMost(1f)
        val burst = (after / 5f).coerceIn(0f, 1f)
        val bright = height < 5.0
        val width = (if (bright) .115f else .083f) * size
        return buildList(12) {
            repeat(6) { ray ->
                val angle = ((ray + index * .6) * PI / 3).toFloat()
                val distance = burst * (.62f + ray % 3 * .10f)
                val base = Vector3f(offset).add(cos(angle) * distance, .057f + .42f * sin(PI * burst).toFloat(),
                    sin(angle) * distance)
                fun line(id: Int, material: Material, start: Vector3f, a: Float, length: Float, w: Float) {
                    val half = length * size * .5f
                    val rotation = Quaternionf().rotationY(PI.toFloat() / 2f - a).rotateX(-.24f * burst)
                    val mid = rotation.transform(Vector3f(0f, 0f, half)).add(start)
                    add(StaffDisplayPart(material, mid, Vector3f(w, w, half * 2f), rotation,
                        identity = "icicle:star:$index:$ray:$id"))
                }
                line(0, if (bright) Material.SNOW_BLOCK else Material.LIGHT_BLUE_STAINED_GLASS,
                    base, angle, if (bright) .9f else .77f, width)
                val edge = hailEdge
                if (edge != null) {
                    // The star holds the landing point while the outer ice breaks upward on impact.
                    val point = edge[ray] ?: return@repeat
                    val lift = sin(PI * burst).toFloat()
                    val at = Vector3f(point).mul(1f - .09f * burst).add(offset).add(0f, .12f + lift * .62f, 0f)
                    val hue = if (bright && ray % 2 == 0) Material.SEA_LANTERN else Material.BLUE_ICE
                    add(StaffDisplayPart(hue, at, Vector3f(.13f * size, width + lift * .27f, point.length() * .325f * size),
                        Quaternionf().rotationY(-atan2(point.z, point.x)).rotateX(lift * if (ray % 2 == 0) .65f else -.65f),
                        identity = "icicle:edge:$index:$ray"))
                } else if (ray % 2 == 0) {
                    val mid = Vector3f(base).add(cos(angle) * size * .48f, size * burst * .11f, sin(angle) * size * .48f)
                    line(1, Material.PACKED_ICE, mid, angle - .84f, .26f, width * .74f)
                    line(2, Material.PACKED_ICE, mid, angle + .84f, .26f, width * .74f)
                }
            }
        }
    }
}

/** The bright rim is the actual damage radius; the inner fuse closes only after release. */
internal fun staffMeteorWarningParticles(progress: Double, locked: Boolean): List<StaffParticleSample> {
    val fraction = progress.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    return buildList {
        repeat(32) { index ->
            val angle = index * 2 * PI / 32
            val offset = Vector(cos(angle) * STAFF_METEOR_RADIUS, .10, sin(angle) * STAFF_METEOR_RADIUS)
            add(StaffParticleSample(Particle.DUST_COLOR_TRANSITION, offset,
                data = staffFade(if (locked) 0xff793b else 0xffc077, 0xcf451e, .65f)))
        }
        if (locked) repeat(12) { index ->
            val angle = index * 2 * PI / 12
            val radius = STAFF_METEOR_RADIUS * (1 - fraction)
            add(StaffParticleSample(Particle.SMALL_FLAME, Vector(cos(angle) * radius, .16, sin(angle) * radius)))
        }
    }
}

package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal const val STAFF_WARD_BREAK_TICKS = 12
private const val PI_F = 3.1415927f

internal fun staffPhase(t: Float, start: Float, end: Float): Float =
    ((t - start) / (end - start)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/** Build in panel/travel coordinates. Each part owns its mutable pose until it is handed to the renderer. */
internal class StaffLocalParts(private val prefix: String, private val fixedSlots: Boolean = false) {
    val parts = ArrayList<StaffDisplayPart>(if (fixedSlots) 24 else 12)

    fun box(id: String, material: Material, at: Vector3f, size: Vector3f, turn: Quaternionf = Quaternionf()) {
        val visible = minOf(size.x, size.y, size.z) > .001f
        if (!visible && !fixedSlots) return
        if (!visible) size.set(.001f)
        parts += StaffDisplayPart(material, at, size, turn, visible, "$prefix$id")
    }

    fun line(id: String, material: Material, a: Vector3f, b: Vector3f, width: Float, depth: Float = width) {
        val delta = Vector3f(b).sub(a)
        val len = delta.length()
        val q = if (len > .001f) Quaternionf().rotationTo(0f, 1f, 0f, delta.x, delta.y, delta.z) else Quaternionf()
        box(id, material, Vector3f(a).lerp(b, .5f), Vector3f(width, len, depth), q)
    }

    fun pose(facing: Quaternionf, origin: Vector3f = Vector3f(), size: Float = 1f): List<StaffDisplayPart> {
        for (part in parts) {
            facing.transform(part.center.mul(size)).add(origin)
            part.rotation.premul(facing)
            part.scale.mul(size)
        }
        return parts
    }
}

private data class ShieldPalette(val glass: Material, val rim: Material, val accent: Material)
private val fire = ShieldPalette(Material.ORANGE_STAINED_GLASS, Material.MAGMA_BLOCK, Material.OCHRE_FROGLIGHT)
private val ice = ShieldPalette(Material.LIGHT_BLUE_STAINED_GLASS, Material.PACKED_ICE, Material.SEA_LANTERN)
private val leaf = ShieldPalette(Material.LIME_STAINED_GLASS, Material.MOSS_BLOCK, Material.VERDANT_FROGLIGHT)
private val rock = ShieldPalette(Material.PURPLE_STAINED_GLASS, Material.OBSIDIAN, Material.AMETHYST_BLOCK)
private val ivory = ShieldPalette(Material.WHITE_STAINED_GLASS, Material.BONE_BLOCK, Material.SOUL_SOIL)
private val sun = ShieldPalette(Material.YELLOW_STAINED_GLASS, Material.GOLD_BLOCK, Material.OCHRE_FROGLIGHT)
private val dusk = ShieldPalette(Material.MAGENTA_STAINED_GLASS, Material.AMETHYST_BLOCK, Material.PEARLESCENT_FROGLIGHT)
private val sea = ShieldPalette(Material.CYAN_STAINED_GLASS, Material.PRISMARINE_BRICKS, Material.SEA_LANTERN)
private val corners = arrayOf(
    Vector3f(-.65f, .82f, .015f), Vector3f(.65f, .82f, .015f), Vector3f(.84f, .43f, .015f),
    Vector3f(.62f, -.37f, .015f), Vector3f(0f, -.98f, .015f), Vector3f(-.62f, -.37f, .015f),
    Vector3f(-.84f, .43f, .015f),
)
private val bevels = corners.mapIndexed { i, a ->
    val b = corners[(i + 1) % corners.size]
    StaffDisplayPart(Material.AIR, Vector3f(a).lerp(b, .5f),
        Vector3f(hypot(b.x - a.x, b.y - a.y) - .18f, .15f, .20f),
        Quaternionf().rotationZ(atan2(b.y - a.y, b.x - a.x)))
}

internal fun staffDefenseParts(
    spell: StaffSpell,
    age: Int,
    duration: Int,
    allAround: Boolean,
    strength: Double = 1.0,
    impactAge: Int = 100,
    endingAge: Int? = null,
): List<StaffDisplayPart> {
    val palette = when (spell) {
        StaffSpell.EMBER, StaffSpell.INFERNO -> fire
        StaffSpell.FROST, StaffSpell.ICICLE, StaffSpell.TIDE -> ice
        StaffSpell.NOVA -> leaf
        StaffSpell.FAULT, StaffSpell.GRAVITY -> rock
        StaffSpell.OSSUARY, StaffSpell.NECROMANCER -> ivory
        StaffSpell.LANCE -> sun
        StaffSpell.MARK, StaffSpell.REQUIEM, StaffSpell.LUNAR, StaffSpell.PRISM -> dusk
        StaffSpell.CHAIN, StaffSpell.GALE -> sea
    }
    val breaking = allAround && endingAge != null
    if (breaking && endingAge >= STAFF_WARD_BREAK_TICKS) return emptyList()
    val open = .62f + .38f * staffPhase((age - (endingAge ?: 0)).toFloat(), 0f, 4f)
    val fade = when {
        breaking -> 1f
        endingAge != null -> 1f - staffPhase(endingAge.toFloat(), 0f, 6f)
        else -> staffPhase((duration - age).toFloat(), 0f, 6f)
    }
    val size = (if (allAround) .70f else .80f) * (open * fade).coerceAtLeast(.001f)
    val hit = if (impactAge in 0..6) 1f - staffPhase(impactAge.toFloat(), 0f, 6f) else 0f
    val radius = (if (allAround) 1.72f else 1.85f) - .12f * hit
    val result = ArrayList<StaffDisplayPart>(if (allAround) 40 else 12)
    repeat(if (allAround) 4 else 1) { k ->
        val angle = if (allAround) PI_F * (.25f + k * .5f) else 0f
        val center = if (allAround) Vector3f(sin(angle) * radius, 1.12f, cos(angle) * radius)
            else Vector3f(.85f, .82f, radius)
        val panel = StaffLocalParts("defense-$k-")
        with(panel) {
            bevels.forEachIndexed { i, edge ->
                val bright = i == 0 && strength > .5 || hit > .3f && (allAround || impactAge == 0)
                box("rim-$i", if (bright) palette.accent else palette.rim,
                    Vector3f(edge.center), Vector3f(edge.scale), Quaternionf(edge.rotation))
            }
            box("pane-top", palette.glass, Vector3f(0f, .43f, -.025f), Vector3f(1.32f, .70f, .065f))
            box("pane-mid", palette.glass, Vector3f(0f, -.185f, -.025f), Vector3f(1.03f, .49f, .065f))
            box("pane-tip", palette.glass, Vector3f(0f, -.625f, -.025f), Vector3f(.42f, .35f, .065f))
            if (!allAround) {
                if (spell == StaffSpell.ICICLE) {
                    for (s in -1..1 step 2) {
                        val fly = if (s < 0 && strength < 1.0) staffPhase(impactAge.toFloat(), 0f, 9f) else 0f
                        box("crystal-$s", if (s < 0) Material.BLUE_ICE else Material.SEA_LANTERN,
                            Vector3f(s * (.66f + .2f * sin(PI_F * fly)), 1.03f - 1.59f * fly, .05f + .22f * fly),
                            Vector3f(.10f, .49f, .12f).mul(1f - .98f * staffPhase(fly, .65f, 1f)),
                            Quaternionf().rotationZ(-s * .22f - fly * 2.9f))
                    }
                } else {
                    box("boss", palette.accent, Vector3f(0f, -.27f, .16f), Vector3f(.25f, .25f, .13f),
                        Quaternionf().rotationZ(PI_F / 4))
                    box("keel", palette.rim, Vector3f(0f, -.64f, .11f), Vector3f(.09f, .31f, .10f))
                }
                if (impactAge in 1..13 || spell == StaffSpell.FROST && strength < 1.0 && impactAge > 0)
                    guardHit(spell, impactAge.toFloat(), strength)
            } else if (endingAge != null && endingAge > 0) {
                breakWard(spell, k, endingAge.toFloat(), radius / size)
                parts.removeIf { minOf(it.scale.x, it.scale.y, it.scale.z) <= .001f }
            }
        }
        result += panel.pose(Quaternionf().rotationY(angle), center, size)
    }
    return result
}

private fun StaffLocalParts.tint(i: Int, material: Material) {
    parts[i] = parts[i].copy(material = material)
}

/** A highlight travels down the same edges on successive frames, keeping each segment's identity. */
private fun StaffLocalParts.trace(id: String, path: Array<Vector3f>, mat: Material, width: Float,
    head: Float = 1f, tail: Float = 0f) {
    if (head <= tail || width <= .001f) return
    for (i in 0 until path.lastIndex) {
        val lo = (tail * path.lastIndex - i).coerceIn(0f, 1f)
        val hi = (head * path.lastIndex - i).coerceIn(0f, 1f)
        if (hi > lo) line("$id-$i", mat, Vector3f(path[i]).lerp(path[i + 1], lo),
            Vector3f(path[i]).lerp(path[i + 1], hi), width)
    }
}

private fun StaffLocalParts.guardHit(spell: StaffSpell, t: Float, strength: Double) {
    fun ease(a: Float, b: Float) = staffPhase(t, a, b)
    fun pulse(peak: Float, hold: Float, end: Float) = ease(0f, peak) * (1f - ease(hold, end))
    fun at(x: Float, y: Float, z: Float = .15f) = Vector3f(x, y, z)
    when (spell) {
        StaffSpell.CHAIN -> {
            val path = arrayOf(at(0f, .27f), at(-.24f, .39f), at(-.34f, .32f), at(-.65f, .82f),
                at(-.67f, .59f), at(-.84f, .43f), at(-.69f, .2f), at(-.85f, .07f),
                at(-.58f, -.2f), at(-.62f, -.37f), at(-.26f, -.49f), at(-.30f, -.67f), at(0f, -.98f))
            val head = .08f + .92f * ease(0f, 5.3f)
            val tail = ease(1.3f, 8f)
            trace("spark", path, Material.SEA_LANTERN, .084f, head, tail)
            trace("reflection", Array(path.size) { Vector3f(path[it]).add(0f, 0f, -.30f) },
                Material.SNOW_BLOCK, .075f, head, tail)
            if (t in 2f..4f) line("fork", Material.SEA_LANTERN, path[5], at(-1.04f, .32f, .26f), .04f)
        }
        StaffSpell.EMBER, StaffSpell.INFERNO -> {
            val heat = pulse(1.6f, 2.2f, 7f)
            for (i in 0..6) {
                val edge = parts[i]
                val fraction = if (i % 2 == 0) .42f else .60f
                val axis = edge.rotation.transform(Vector3f(1f, 0f, 0f))
                val shell = if (i % 3 == 0) Material.MAGMA_BLOCK else Material.BLACKSTONE
                tint(i, shell)
                if (heat <= .001f) continue
                val length = edge.scale.x
                val gap = minOf(.16f, length * .31f) * heat
                val split = length * fraction
                val seam = Vector3f(edge.center).fma(split - length * .5f, axis)
                edge.center.fma((split - length - gap) * .5f, axis)
                edge.scale.x = split
                box("shell-$i", shell, Vector3f(seam).fma((length - split + gap) * .5f, axis),
                    Vector3f(length - split, .15f, .20f), Quaternionf(edge.rotation))
                box("seam-$i", Material.OCHRE_FROGLIGHT, seam, Vector3f(gap, .146f, .195f), Quaternionf(edge.rotation))
            }
        }
        StaffSpell.MARK -> {
            val dent = .35f * pulse(1f, 1.6f, 6.7f)
            if (dent <= .001f) return
            for (i in 7..9) {
                val pane = parts[i]
                val half = pane.scale.x * .5f
                val depth = dent * if (i == 9) .56f else 1f
                val angle = atan2(depth, half)
                pane.center.add(-half / 2f, 0f, -depth / 2f)
                pane.scale.x = hypot(half, depth)
                pane.rotation.rotationY(angle)
                box("fold-$i", pane.material, Vector3f(pane.center).add(half, 0f, 0f),
                    Vector3f(pane.scale), Quaternionf().rotationY(-angle))
            }
            parts[10].center.z -= dent
            parts[11].center.z -= dent * .56f
            for (s in -1..1 step 2)
                trace("crease-$s", arrayOf(at(.61f * s, .76f, .01f), at(.46f * s, .23f, -.72f * dent),
                    at(.47f * s, -.31f, -.025f)), Material.CRYING_OBSIDIAN, .26f * dent)
        }
        StaffSpell.FROST -> {
            for (i in 5..6) tint(i, Material.BLUE_ICE)
            val extent = if (strength > 0) .72f else 1f
            for (s in -1..1 step 2) {
                val z = .015f + s * .14f
                val fork = at(-.735f, .28f, z)
                trace("crack-$s", arrayOf(at(-.29f, .12f, z), at(-.49f, .24f, z), at(-.55f, .16f, z), fork),
                    Material.SNOW_BLOCK, .051f, ease(0f, 1.2f))
                trace("upper-$s", arrayOf(fork, at(-.79f, .48f, z), at(-.67f, .58f, z), at(-.69f, .79f, z)),
                    Material.SNOW_BLOCK, .045f, extent * ease(.8f, 3.8f))
                trace("lower-$s", arrayOf(fork, at(-.66f, .09f, z), at(-.77f, -.03f, z), at(-.65f, -.27f, z)),
                    Material.SNOW_BLOCK, .045f, extent * ease(.8f, 3.8f))
            }
        }
        StaffSpell.ICICLE -> {
            val crystal = parts[10]
            val tip = crystal.rotation.transform(Vector3f(0f, .31f, 0f)).add(crystal.center)
            line("splinter", Material.SNOW_BLOCK, crystal.center, tip, .047f * (1f - ease(5f, 8f)))
        }
        StaffSpell.LANCE -> {
            for (s in -1..1 step 2) {
                val z = .16f * s
                trace("sun-left-$s", arrayOf(at(-.62f, -.37f, z), at(-.84f, .43f, z), at(-.65f, .82f, z)),
                    Material.OCHRE_FROGLIGHT, .087f, ease(0f, 3.2f), ease(1.7f, 5f))
                trace("sun-right-$s", arrayOf(at(.84f, .43f, z), at(.65f, .82f, z), at(-.65f, .82f, z)),
                    Material.GOLD_BLOCK, .088f, ease(0f, 3.2f), ease(1.7f, 5f))
            }
            val rise = ease(3f, 9f)
            if (rise > 0f) {
                val start = at(-.65f, .82f)
                val p = at(-.65f - .09f * rise, .82f + rise * (2f - rise))
                line("sun-trail", Material.OCHRE_FROGLIGHT, start.lerp(p, .85f * rise), p, .066f * (1f - rise))
                box("sun-flare", Material.GOLD_BLOCK, p, Vector3f(.15f * (1f - rise)), Quaternionf().rotationZ(.78f))
            }
        }
        StaffSpell.NOVA -> {
            val grow = ease(0f, 5.3f)
            for (s in -1..1 step 2) {
                val vine = arrayOf(at(0f, -.98f), at(.37f * s, -.69f), at(.68f * s, -.36f),
                    at(.72f * s, .04f), at(.86f * s, .47f), at(.61f * s, .86f), at(.31f * s, .8f), at(0f, .88f))
                trace("vine-$s", vine, Material.BIRCH_LEAVES, .095f, grow, ease(6.6f, 11.8f))
                trace("bud-$s", vine, Material.VERDANT_FROGLIGHT, .057f * (1f - ease(7f, 10f)), grow, grow - .15f)
            }
            val bloom = ease(4.5f, 6.4f) * (1f - ease(8.8f, 12.5f))
            box("leaf", Material.FLOWERING_AZALEA_LEAVES, at(-.17f * bloom, .87f + .26f * bloom),
                Vector3f(.27f, .54f, .12f).mul(bloom), Quaternionf().rotationZ(.69f * bloom))
        }
        StaffSpell.FAULT -> {
            val open = pulse(1.5f, 3.2f, 7.3f)
            parts[0].center.x += open * .085f
            parts[5].center.y -= open * .08f
            tint(6, Material.CRYING_OBSIDIAN)
            for (s in -1..1 step 2) {
                val z = s * .15f
                val seam = arrayOf(at(-.33f, .86f, z), at(-.51f, .73f, z), at(-.6f, .81f, z),
                    at(-.70f, .57f, z), at(-.89f, .42f, z), at(-.73f, .32f, z), at(-.76f, .14f, z))
                trace("vein-$s", seam, Material.AMETHYST_BLOCK, .114f * open, ease(0f, 2f), ease(4.7f, 7f))
                trace("glint-$s", arrayOf(seam[3], at(-.54f, .44f, z), at(-.59f, .35f, z)),
                    Material.PEARLESCENT_FROGLIGHT, .06f * open, ease(.7f, 2.4f))
            }
            repeat(3) { i ->
                val d = ease(.8f + i * .35f, 7f + i * .36f)
                box("flake-$i", Material.CRYING_OBSIDIAN, at(-.76f - d * (.22f + .17f * i),
                    .48f + .16f * d - d * d * (.59f + i * .28f), .16f + .21f * d),
                    Vector3f((.13f - i * .018f) * (1f - d * d)), Quaternionf().rotationZ(4f * d + i))
            }
        }
        StaffSpell.LUNAR -> {
            val f = pulse(1.8f, 6.7f, 9.4f)
            if (f <= .001f) return
            for (i in 1..4) tint(i, Material.OBSIDIAN)
            val d = ease(0f, 8.8f)
            val center = at(-.69f - .08f * sin(d * PI_F), .57f - 1.11f * d, -.11f)
            val q = Quaternionf().rotationZ(PI_F - .29f + .74f * d)
            fun point(i: Int): Vector3f {
                val a = (i / 10f - .5f) * 3.95f
                return q.transform(Vector3f(cos(a) - .58f, sin(a), 0f).mul(.49f * f)).add(center)
            }
            repeat(10) { i ->
                line("moon-$i", if (i in 2..7) Material.SNOW_BLOCK else Material.LIGHT_BLUE_STAINED_GLASS,
                    point(i), point(i + 1), f * (.03f + .115f * sin(PI_F * (i + .5f) / 10f)))
            }
        }
        StaffSpell.GALE -> {
            val gust = pulse(1.5f, 2f, 6.4f)
            parts[0].rotation.rotateY(-.38f * gust)
            for (i in 5..6) {
                parts[i].center.add(.13f * gust, 0f, -.29f * gust)
                parts[i].rotation.rotateLocalX((if (i == 5) -.38f else .38f) * gust)
            }
            val jet = Array(11) { i ->
                val v = i / 10f
                at(-.69f + .12f * gust - 1.49f * v, .45f - .45f * sin(PI_F * v) + .13f * v,
                    -.23f * gust + .53f * v + .245f * sin(1.5f * PI_F * v))
            }
            trace("gust", jet, Material.WHITE_STAINED_GLASS, .105f, ease(0f, 5.6f), ease(3.9f, 9f))
            trace("wind", jet, Material.SNOW_BLOCK, .057f, ease(0f, 5f), ease(3.4f, 9f))
        }
        StaffSpell.REQUIEM -> {
            val recoil = ease(0f, .9f) - 1.22f * ease(1f, 3.4f) + .22f * ease(3.4f, 6.1f)
            parts[0].center.add(0f, .23f * recoil, -.2f * recoil)
            parts[0].rotation.rotateX(.72f * recoil)
            tint(0, Material.GOLD_BLOCK)
            for (s in -1..1 step 2) {
                val echo = arrayOf(at(0f, .82f + .23f * recoil, .16f - .2f * recoil),
                    at(.65f * s, .82f), at(.84f * s, .43f), at(.62f * s, -.37f), at(.04f * s, -.94f))
                trace("chime-$s", echo, Material.GOLD_BLOCK, .102f, ease(0f, 6.3f), ease(1.8f, 8.1f))
                trace("echo-$s", Array(echo.size) { Vector3f(echo[it]).add(0f, 0f, -.31f) },
                    Material.OCHRE_FROGLIGHT, .073f, ease(.9f, 6.2f), ease(2.5f, 8.5f))
            }
        }
        StaffSpell.PRISM -> {
            for (i in -1..1) for (s in -1..1 step 2) {
                val path = arrayOf(at(-.25f, .36f, .19f * s), at(-.71f, .34f + .21f * i, .17f * s),
                    at(-.85f, .34f + .3f * i, .19f * s), at(-.85f - .11f * i, .76f + .19f * i, .15f * s))
                trace("spectrum-$i-$s", path, spectrum(i), .088f * (1f - ease(5.5f, 8.7f)),
                    .09f + .91f * ease(0f, 4f), ease(1.9f, 8.5f))
            }
        }
        StaffSpell.NECROMANCER -> {
            val close = pulse(1.7f, 3.2f, 7.5f)
            for (s in -1..1 step 2) {
                val x = s * (.76f - .34f * close)
                val clamp = arrayOf(at(x - s * .22f, .44f), at(x, .37f), at(x, -.11f), at(x - s * .22f, -.18f))
                trace("clamp-$s", clamp, Material.BONE_BLOCK, .12f * close)
                for (i in 0..3 step 3) box("joint-$s-$i", Material.SMOOTH_QUARTZ, Vector3f(clamp[i]),
                    Vector3f(.135f * close), Quaternionf().rotationZ(.5f * s))
            }
            val d = ease(1.3f, 6.1f)
            box("soul", Material.SEA_LANTERN, at(-.38f + .76f * d, .125f + .1f * sin(2 * PI_F * d), .24f),
                Vector3f(.17f * sin(PI_F * d)), Quaternionf().rotationZ(.65f))
        }
        StaffSpell.GRAVITY -> {
            val pull = ease(0f, 1.7f) - 1.3f * ease(2f, 5.8f) + .3f * ease(5.8f, 9.4f)
            val p = at(.07f, .17f)
            for (i in 0..6) {
                parts[i].center.lerp(p, (if (i == 0) .275f else .34f) * pull)
                parts[i].rotation.rotateLocalY((if (i > 3) -.34f else .34f) * pull)
                if (i % 2 == 0) tint(i, Material.CRYING_OBSIDIAN)
                box("grit-$i", Material.AMETHYST_BLOCK, Vector3f(corners[i]).lerp(p, .5f * pull),
                    Vector3f(.098f * (1f - ease(6.3f, 9.7f))), Quaternionf().rotationZ(.8f))
            }
        }
        StaffSpell.OSSUARY -> {
            val close = ease(0f, 1.85f) - 1.22f * ease(2f, 4.8f) + .22f * ease(4.8f, 7.4f)
            val w = .16f * (1f - ease(6f, 7.8f))
            for (s in -1..1 step 2) {
                val center = at(.12f * s, .13f, .18f)
                val elbow = at(s * (.85f - .24f * close), .23f, .12f + .17f * close)
                val jaw = Vector3f(elbow).lerp(center, .14f + .77f * close)
                trace("arm-$s", arrayOf(at(.65f * s, .8f), elbow, at(.62f * s, -.36f)), Material.BONE_BLOCK, .76f * w)
                line("jaw-$s", Material.SMOOTH_QUARTZ, elbow, jaw, .87f * w)
                box("hinge-$s", Material.BONE_BLOCK, elbow, Vector3f(w), Quaternionf().rotationZ(s * close))
                box("tooth-$s", Material.BONE_BLOCK, jaw, Vector3f(w), Quaternionf().rotationZ(s * close))
                val first = if (s > 0) 1 else 5
                for (i in first..first + 1) parts[i].center.lerp(center, .26f * close)
            }
            val d = ease(3f, 10.4f)
            if (d > 0f) box("chip", Material.SMOOTH_QUARTZ,
                at(-.76f - .52f * d, .42f + .26f * d - 1.29f * d * d, .14f + .48f * d),
                Vector3f(.14f, .20f, .1f).mul(1f - d * d), Quaternionf().rotationZ(d * 5f))
        }
        StaffSpell.TIDE -> ripple(t)
    }
}

internal fun spectrum(index: Int) = when (index) {
    -1 -> Material.RED_CONCRETE
    0 -> Material.GOLD_BLOCK
    else -> Material.BLUE_ICE
}

private fun StaffLocalParts.ripple(t: Float) {
    val remaining = 1f - (t / 7f).coerceIn(0f, 1f)
    val r = .085f + 1.08f * (1f - remaining * remaining)
    var previous = Vector3f()
    for (j in 0..20) {
        val angle = j * PI_F / 10f
        val x = cos(angle)
        val y = sin(angle)
        var reach = 2f
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val den = (b.y - a.y) * x - (b.x - a.x) * y
            if (den < -.0001f) reach = minOf(reach, ((b.y - a.y) * a.x - (b.x - a.x) * (a.y - .09f)) / den)
        }
        val point = Vector3f(x * minOf(reach, r), .09f + y * minOf(reach, r), -.12f)
        if (j > 0 && r < reach + .10f) line("ripple-$j", Material.SEA_LANTERN, previous, point, .066f)
        previous = point
        if (j % 2 != 0 || j == 20 || r < reach) continue
        val born = 7f * (1f - kotlin.math.sqrt((1f - (reach - .085f) / 1.08f).coerceAtLeast(0f)))
        val d = ((t - born) / 5.4f).coerceIn(0f, 1f)
        val drop = Vector3f(x * (reach + .58f * d), .09f + y * (reach + .46f * d) + .42f * d - .97f * d * d,
            .14f + .37f * d)
        if (drop.y > -.97f) box("drop-$j", Material.BLUE_ICE, drop, Vector3f(.11f, .18f, .11f).mul(1f - d * d),
            Quaternionf().rotationZ(-x * .45f * (1f - d)))
    }
}

/** Four panels share 48 slots. Reuse their bevels for the crescents and streamers, and panes for the spectrum. */
private fun StaffLocalParts.breakWard(spell: StaffSpell, k: Int, t: Float, radius: Float) {
    fun ease(a: Float, b: Float) = staffPhase(t, a, b)
    fun linear(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    fun body(edit: (Int, StaffDisplayPart) -> Unit) {
        for (i in 0..9) edit(i, parts[i])
    }
    when (spell) {
        StaffSpell.CHAIN -> {
            val order = (4 - k) % 4
            val start = order * 2f
            val d = ease(start + .5f, start + 2.5f)
            body { i, b ->
                b.center.mul(1f - d).add(0f, .82f * d, 0f)
                b.scale.mul(1f - d)
                if (i < 7 && t >= start) tint(i, Material.SEA_LANTERN)
            }
            if (order < 3 && t > start && t <= start + 3f) {
                val to = Vector3f(-radius - .015f, .82f, .65f - radius)
                val arc = Array(8) { i ->
                    Vector3f(corners[0]).lerp(to, i / 7f).apply {
                        if (i in 1..6) add(.16f * sin(i * 2.3f), if (i % 2 == 0) -.13f else .20f, 0f)
                    }
                }
                trace("arc", arc, Material.SEA_LANTERN, .102f, linear(start, start + 1.6f), linear(start + 1.7f, start + 3f))
            }
        }
        StaffSpell.MARK -> {
            val pull = ease(0f, 3.8f)
            val lift = ease(3.9f, 8.5f)
            body { i, b ->
                b.center.mul(1f - pull, 1f, 1f - pull)
                b.rotation.slerp(Quaternionf(), pull)
                b.scale.mul(1f - pull, 1f, 1f - pull)
                if (i < 7) tint(i, Material.CRYING_OBSIDIAN)
            }
            val base = -.96f + 1.78f * lift
            val w = .14f * pull * (1f - .5f * lift)
            line("seam", Material.AMETHYST_BLOCK, Vector3f(0f, base, 0f), Vector3f(0f, .82f, 0f), w)
            line("light", Material.PEARLESCENT_FROGLIGHT, Vector3f(0f, base, .07f), Vector3f(0f, .82f, .07f), w * .53f)
        }
        StaffSpell.FROST -> {
            body { i, b ->
                val foot = i == 3 || i == 4 || i == 9
                val delay = if (foot) 0f else if (i == 0) 2.3f else 1.55f
                val f = linear(delay, delay + 4.5f)
                b.center.add(kotlin.math.sign(b.center.x) * .37f * f, -.91f * f * f, .3f * f)
                b.rotation.rotateLocalZ((if (i % 2 == 0) -1.6f else 1.6f) * f)
                b.scale.mul(1f - ease(delay + .75f, delay + 4.4f))
                if (i < 7) tint(i, if (i % 2 == 0) Material.BLUE_ICE else Material.PACKED_ICE)
            }
            for (s in -1..1 step 2) for (i in 0..2) {
                val start = if (i == 0) 1.7f else 4.1f + i * .7f
                val f = linear(start, start + 5.2f)
                val a = s * (.38f + .28f * i + 2.5f * f)
                val p = Vector3f(s * (.63f + (.22f + .11f * i) * f), .63f - .25f * i + .24f * f - 1.11f * f * f,
                    .17f + .18f * f)
                val len = .36f * sin(PI_F * f)
                line("needle-$s-$i", if (i == 1) Material.PACKED_ICE else Material.SEA_LANTERN, p,
                    Vector3f(sin(a), cos(a), .19f).mul(len).add(p), .235f * len)
            }
        }
        StaffSpell.ICICLE -> {
            val d = ease(k * 1.42f, k * 1.42f + 2.4f)
            body { _, b ->
                b.center.mul(1f - d).add(0f, -.98f * d, -.26f * d)
                b.scale.mul(1f - d)
            }
            if (k == 3 && t >= 6f) {
                val f = ease(5.15f, 7.3f)
                val w = ease(6.2f, 7.7f) * (1f - ease(8.7f, 11.3f))
                val center = Vector3f(0f, -.72f, 0f).lerp(Vector3f(0f, -1.53f, -radius + .22f), f)
                repeat(6) { i ->
                    val a = i * PI_F / 3f + .36f
                    val tip = Vector3f(cos(a), 0f, sin(a)).mul(.89f * w).add(center)
                    line("star-$i", Material.SEA_LANTERN, center, tip, .07f * w)
                    val joint = Vector3f(center).lerp(tip, .62f)
                    for (s in -1..1 step 2) {
                        val b = a + s * .79f
                        line("fork-$i-$s", Material.BLUE_ICE, joint,
                            Vector3f(cos(b), 0f, sin(b)).mul(.26f * w).add(joint), .046f * w)
                    }
                }
            }
        }
        StaffSpell.LANCE -> {
            val fold = ease(0f, 3.9f)
            val sink = ease(3f, 8.3f)
            body { _, b ->
                b.center.x *= 1f - fold
                b.center.y -= .6f * sink
                b.scale.mul(1f - fold, 1f - .75f * fold, 1f)
                b.rotation.slerp(Quaternionf().rotationZ(PI_F / 2), fold)
            }
            val top = Vector3f(0f, 1.04f - 2.58f * sink, 0f)
            val w = fold * (1f - .59f * sink)
            if (sink < 1f) {
                line("sunbeam", Material.GOLD_BLOCK, top, Vector3f(0f, maxOf(-1.54f, -.87f - .90f * fold), 0f), .163f * w)
                box("sunflare", Material.OCHRE_FROGLIGHT, top, Vector3f(.203f * w), Quaternionf().rotationZ(.78f))
            }
        }
        StaffSpell.EMBER, StaffSpell.INFERNO -> {
            val cut = -.99f + 2.04f * linear(0f, 6.8f)
            body { i, b ->
                val pane = i >= 7
                val axis = b.rotation.transform(if (pane) Vector3f(0f, 1f, 0f) else Vector3f(1f, 0f, 0f))
                val len = if (pane) b.scale.y else b.scale.x
                val span = abs(axis.y) * len
                val consumed = ((cut - b.center.y + span / 2f) / maxOf(span, .01f)).coerceIn(0f, 1f)
                b.center.fma(kotlin.math.sign(axis.y) * len * consumed * .5f, axis)
                if (pane) b.scale.y *= 1f - consumed else {
                    b.scale.x *= 1f - consumed
                    tint(i, if (b.center.y - cut < .24f || consumed > 0) Material.OCHRE_FROGLIGHT else Material.MAGMA_BLOCK)
                }
            }
            repeat(2) { i ->
                val f = linear(1f + i * 3f, 7f + i * 3f)
                box("coal-$i", Material.GOLD_BLOCK, Vector3f((i - .5f) * .81f + .16f * sin(4f * f + k),
                    -.22f + i * .67f + 1.17f * f, .09f + .21f * f), Vector3f(.13f * sin(PI_F * f)),
                    Quaternionf().rotationZ(.8f + 2f * f))
            }
        }
        StaffSpell.NOVA -> {
            val slip = ease(0f, 6.3f)
            body { i, b ->
                val fall = if (i < 7) slip else ease(.6f, 4.4f)
                b.center.y -= fall * (b.center.y + 1.53f)
                b.center.x *= 1f - .46f * fall
                if (i < 7) {
                    b.center.x += .15f * sin(4f * slip + i) * slip
                    b.rotation.rotateLocalZ((if (i < 4) 1f else -1f) * slip)
                    tint(i, if (i % 2 == 0) Material.MOSS_BLOCK else Material.BIRCH_LEAVES)
                }
                b.scale.mul(1f - fall)
            }
            for (s in -1..1 step 2) {
                val f = if (s > 0) linear(1f, 8.8f) else linear(2.6f, 10.4f)
                val w = 1f - staffPhase(f, .74f, 1f)
                box("leaf-$s", Material.FLOWERING_AZALEA_LEAVES,
                    Vector3f(s * (.65f + .24f * sin(2 * PI_F * f)), .67f - 2.16f * f * f, .16f + .23f * f),
                    Vector3f(.19f, .38f, .09f).mul(w), Quaternionf().rotationZ(.51f * s + 3.4f * f))
            }
        }
        StaffSpell.FAULT -> {
            val fall = linear(0f, 2.7f)
            val flip = ease(2f, 5.75f) * 1.53f
            val bounce = .20f * sin(PI_F * linear(2.7f, 5.2f)) + .08f * sin(PI_F * linear(5.7f, 7.5f))
            body { i, b ->
                b.center.add(0f, .98f, 0f).rotateX(flip).add(0f,
                    -.98f - .48f * fall * fall + bounce, -.66f * sin(flip))
                b.rotation.rotateLocalX(flip)
                b.scale.mul(1f - (if (i < 7) ease(7.2f, 9.7f) else ease(1.25f, 4.7f)))
                if (i < 7) tint(i, if (i == 0) Material.CRYING_OBSIDIAN else Material.OBSIDIAN)
            }
        }
        StaffSpell.LUNAR, StaffSpell.GALE -> {
            val moon = spell == StaffSpell.LUNAR
            val start = if (moon) k * 1.42f else 0f
            val shift = ease(start, start + if (moon) 2.9f else 4.7f)
            val tail = if (moon) ease(start + 4f, start + 6.65f) else ease(4.5f, 10f)
            fun point(v: Float): Vector3f {
                if (!moon) return Vector3f(-.61f + 2.13f * v + .57f * shift,
                    .83f - .99f * v + .37f * sin(PI_F * v * 1.65f) + .39f * shift, .045f + .71f * sin(PI_F * v))
                val a = (v - .5f) * 3.95f
                return Vector3f(cos(a) - .58f, sin(a), 0f).mul(.69f).rotateZ(.31f).add(.39f, 0f, .18f)
            }
            body { i, b ->
                if (i >= 7) {
                    b.scale.mul(1f - shift)
                } else {
                    val v = i / 7f
                    val a = point(v)
                    val end = point((i + 1) / 7f)
                    val delta = Vector3f(end).sub(a)
                    val w = if (moon) .04f + .16f * sin(PI_F * (v + .07f)) else .132f - .055f * v
                    b.center.lerp(a.lerp(end, .5f), shift)
                    b.rotation.slerp(Quaternionf().rotationTo(1f, 0f, 0f, delta.x, delta.y, delta.z), shift)
                    b.scale.lerp(Vector3f(delta.length(), w, w), shift)
                        .mul(1f - staffPhase(tail, .62f * v, .62f * v + .38f))
                    if (shift > .5f) tint(i, if (moon || i % 2 == 0) Material.SNOW_BLOCK else Material.WHITE_STAINED_GLASS)
                    else if (moon && shift > 0) tint(i, Material.OBSIDIAN)
                }
            }
        }
        StaffSpell.REQUIEM -> {
            val d = ease(0f, 4f)
            val f = ease(.1f, 8.6f)
            body { i, b ->
                if (i == 0 || i == 1 || i == 6) {
                    val s = if (i == 0) 0f else if (i == 1) 1f else -1f
                    b.center.lerp(Vector3f(s * .62f, .83f - .06f * abs(s), .11f), d)
                    b.center.y -= 2.28f * f
                    b.center.x *= 1f - .65f * f
                    b.rotation.slerp(Quaternionf().rotationZ(-.72f * s), d)
                    b.scale.lerp(Vector3f(if (i == 0) 1.11f else .18f, .083f, .083f), d)
                    b.scale.x *= 1f - .65f * f
                    b.scale.mul(1f - ease(6.6f, 9.55f))
                    tint(i, if (i == 0) Material.GOLD_BLOCK else Material.OCHRE_FROGLIGHT)
                } else b.scale.mul(1f - d)
            }
        }
        StaffSpell.PRISM -> {
            val fold = ease(0f, 5.14f)
            val q = Quaternionf().rotationY((if (k % 2 == 0) 1f else -1f) * (1.31f + .18f * k) * fold)
                .rotateZ((if (k % 2 == 0) -.51f else .62f) * fold)
            body { i, b ->
                if (i < 7) b.scale.mul(1f - fold) else {
                    val s = i - 8
                    b.center.lerp(Vector3f(s * .24f, .04f - .06f * s, .106f * s), fold)
                    b.scale.lerp(Vector3f(.1f, 1.58f - .13f * s, .1f), fold).mul(1f - ease(5.85f, 9f))
                    if (fold > .2f) tint(i, spectrum((i + k) % 3 - 1))
                }
                q.transform(b.center).add(0f, 0f, .63f * fold)
                b.rotation.premul(q)
            }
        }
        StaffSpell.NECROMANCER -> {
            val d = linear(0f, 5.7f)
            body { i, b ->
                val side = kotlin.math.sign(b.center.x)
                b.center.y -= d * d * (1.53f + b.center.y)
                b.center.x += side * d * .26f
                b.rotation.rotateLocalZ(.78f * d * side)
                b.scale.mul(1f - ease(1.5f, 5.7f))
                if (i < 7 && i % 2 == 0) tint(i, Material.SOUL_SOIL)
            }
            val f = linear(0f, 10.6f)
            val w = .24f * ease(0f, 1.1f) * (1f - ease(6.1f, 10.5f))
            val p = Vector3f(.23f * sin(k + 5f * f), .23f + 1.55f * f, .18f - .45f * f)
            box("soul", Material.SOUL_LANTERN, p, Vector3f(w, w * 1.22f, w), Quaternionf().rotationZ(.68f))
            box("flame", Material.SEA_LANTERN, Vector3f(p).add(0f, .78f * w, 0f), Vector3f(.52f * w))
        }
        StaffSpell.GRAVITY -> {
            val f = linear(0f, 5.2f)
            body { i, b ->
                b.center.y -= f * f * (b.center.y + 1.44f)
                b.center.x *= 1f + .34f * f
                b.center.z += sin(10f * k + i) * .44f * f
                b.rotation.rotateLocalZ((if (i % 2 == 0) -1f else 1f) * f * 1.44f)
                b.scale.mul(1f - (if (i < 7) ease(4.3f, 7.25f) else ease(0f, 3.2f)))
                if (i < 7) tint(i, if (i % 3 == 0) Material.CRYING_OBSIDIAN else Material.OBSIDIAN)
            }
            repeat(if (t < 3.2f) 2 else 5) { i ->
                val d = linear(3.5f + i * .38f, 8.4f + i * .44f)
                val p = Vector3f(corners[(i * 2) % 7]).add(0f, .09f * sin(t * .71f + i), .17f)
                p.y += (-1.51f - p.y) * d * d
                box("shard-$i", if (i % 2 == 0) Material.POLISHED_BLACKSTONE else Material.AMETHYST_BLOCK, p,
                    Vector3f((.14f - .01f * i) * (1f - d * d * d)), Quaternionf().rotationZ(t * .34f + i))
            }
        }
        StaffSpell.OSSUARY -> {
            val open = ease(0f, 4.5f)
            val fall = ease(3.4f, 8f)
            body { i, b ->
                val outer = i == 1 || i == 2 || i == 5 || i == 6
                val down = if (outer) ease(.9f, 5.6f) else fall
                val side = kotlin.math.sign(b.center.x)
                val hinge = -side * (if (outer) 1.31f else .68f) * open
                b.center.rotateY(hinge).add(side * (if (outer) .8f else .5f) * open, 0f, 0f)
                b.center.y += (-1.47f - b.center.y) * down
                b.rotation.rotateLocalY(hinge).rotateLocalX(down * 1.54f)
                b.scale.mul(1f - when { i >= 7 -> ease(.1f, 3f); outer -> ease(4.8f, 7.6f); else -> ease(7f, 9.2f) })
                if (i < 7) tint(i, Material.BONE_BLOCK)
            }
            for (s in -1..1 step 2) {
                val w = ease(0f, .95f) * (1f - ease(5.3f, 7.8f))
                val elbow = Vector3f(.64f * s * (1f + .47f * open), .34f - 1.82f * ease(1.4f, 6.4f), .15f + .63f * open)
                line("rib-$s", Material.BONE_BLOCK, Vector3f(0f, .74f - 2.23f * fall, .04f), elbow, .13f * w)
                if (t >= 3f) line("tip-$s", Material.BONE_BLOCK, elbow,
                    Vector3f(s * (.58f + .72f * open), -.51f - .98f * ease(.55f, 4.8f), .13f + .92f * open), .11f * w)
            }
        }
        StaffSpell.TIDE -> {
            val pull = ease(0f, 4.7f)
            body { i, b ->
                b.center.mul(1f - pull).add(0f, -.98f * pull, 0f)
                b.scale.mul(1f - pull)
                if (i < 7) tint(i, if (i % 2 == 0) Material.BLUE_ICE else Material.PACKED_ICE)
            }
            val start = linear(.3f, 5.1f)
            val end = linear(5f, 8.7f)
            if (start > end) {
                val a = Vector3f(0f, -.98f - .56f * end * end + .38f * sin(PI_F * linear(.1f, 7.3f)), 0f)
                val b = Vector3f(0f, -.98f - .56f * start * start, 0f)
                line("stream", Material.LIGHT_BLUE_STAINED_GLASS, a, b, .112f * (1f - end))
                box("drop", Material.SEA_LANTERN, b, Vector3f(.15f, .21f, .15f).mul(1f - end))
            }
        }
    }
}

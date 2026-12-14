package ru.arc.staffspells

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.block.data.BlockData
import org.joml.Quaternionf
import org.joml.Vector3f
import org.bukkit.util.Vector
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Bounded native flame samples in caster-local coordinates; +Z is the current look direction. */
internal fun staffInfernoFrame(ageTicks: Int, reach: Double): List<StaffParticleSample> {
    val length = reach.takeIf(Double::isFinite)?.coerceIn(0.0, 10.0) ?: 8.0
    if (length < INFERNO_MUZZLE_CLEARANCE) return emptyList()
    val phase = ageTicks.coerceAtLeast(0) * 0.31
    val core = staffFade(0xFFD64A, 0xFFF6C5, 0.95f)
    val edge = staffFade(0xFF531B, 0xFFB52D, 0.8f)
    return buildList(44) {
        repeat(16) { i ->
            val t = (i + 1) / 16.0
            val z = INFERNO_MUZZLE_CLEARANCE + (length - INFERNO_MUZZLE_CLEARANCE) * t
            val width = 0.045 + 0.24 * t
            val angle = phase + i * 2.399963
            val x = sin(angle) * width
            val y = cos(angle * 1.13) * width * 0.72
            if (i % 2 == 0)
                add(StaffParticleSample(Particle.DUST_COLOR_TRANSITION, Vector(x * 0.35, y * 0.35, z), data = core))
            add(StaffParticleSample(Particle.FLAME, Vector(x, y, z), data = null))
            add(StaffParticleSample(Particle.FLAME,
                Vector(sin(angle + 1.8) * width * 1.65, cos(angle * 0.91 + 0.7) * width * 1.35, z), data = null))
        }
        repeat(4) { i ->
            // Keep the original first/last edge stations and spread four accents across the full reach.
            val t = 1.0 / 9.0 + i * (7.0 / 9.0) / 3.0
            val angle = phase * 0.7 + i * 2.399963
            add(StaffParticleSample(Particle.DUST_COLOR_TRANSITION,
                Vector(sin(angle) * (0.18 + t * 0.24), cos(angle) * (0.12 + t * 0.2),
                    INFERNO_MUZZLE_CLEARANCE + (length - INFERNO_MUZZLE_CLEARANCE) * t),
                data = edge))
        }
    }
}

private const val INFERNO_MUZZLE_CLEARANCE = 0.45

/** Decorative block particles copied from a selected block; the real block is never modified. */
internal fun staffGravitySelectionDebris(blockData: BlockData) = listOf(
    StaffParticleSample(Particle.BLOCK, Vector(), count = 10, spread = Vector(0.16, 0.16, 0.16),
        speed = 0.035, data = blockData),
)

internal fun staffGravityImpactFrame() = listOf(
    StaffParticleSample(Particle.BLOCK, Vector(), count = 18, spread = Vector(0.32, 0.30, 0.32),
        speed = 0.08, data = Material.COBBLESTONE.createBlockData()),
    StaffParticleSample(Particle.CLOUD, Vector(0.0, 0.12, 0.0), count = 10,
        spread = Vector(0.24, 0.18, 0.24), speed = 0.035),
    StaffParticleSample(Particle.CRIT, Vector(), count = 8,
        spread = Vector(0.20, 0.22, 0.20), speed = 0.04),
)

/** Echo the upward movement of the shelves, then sweep out along the floor. */
internal fun staffGravityPulseFrame(ageTicks: Int, radius: Double): List<StaffParticleSample> {
    if (ageTicks !in 0..GRAVITY_PULSE_SHOCK_END_TICKS) return emptyList()
    val reach = radius.takeIf(Double::isFinite)?.coerceIn(3.0, 7.0) ?: 6.5
    val violet = staffFade(0x9357E6, 0xF5D6FF, 1.1f)
    val rise = gravityEase(ageTicks / 6.0) * (1 - gravityEase((ageTicks - GRAVITY_PULSE_LIFT_TICKS) / 4.0))
    val wave = ((ageTicks - 12) / 8.0).coerceIn(0.0, 1.0)
    val ring = reach * if (ageTicks < 12) .91 - .59 * ageTicks / 12.0 else .32 + .68 * wave * (2 - wave)
    val chips = Material.ANDESITE.createBlockData()
    return buildList(GRAVITY_PULSE_PARTICLE_COUNT * 2) {
        repeat(GRAVITY_PULSE_PARTICLE_COUNT) { i ->
            val angle = i * PI / 6.0 + GRAVITY_PULSE_OFFSET
            val y = .13 + rise * (1.56 + .75 * sin(i * 2.37))
            val point = Vector(sin(angle) * ring, y, cos(angle) * ring)
            add(StaffParticleSample(Particle.DUST_COLOR_TRANSITION, point, data = violet))
            if (ageTicks <= GRAVITY_PULSE_LIFT_TICKS || i % 2 == 0)
                add(StaffParticleSample(Particle.BLOCK, Vector(point.x * .91, y + .14, point.z * .91),
                    count = 1, spread = Vector(.035, .035, .035), speed = .025, data = chips))
        }
    }
}

/** Target-contact accent: a small, readable chip-and-dust pop used only after an accepted slam hit. */
internal fun staffGravityPulseContactFrame() = listOf(
    StaffParticleSample(Particle.BLOCK, Vector(), count = 8, spread = Vector(0.16, 0.10, 0.16),
        speed = 0.045, data = Material.COBBLESTONE.createBlockData()),
    StaffParticleSample(Particle.CLOUD, Vector(0.0, 0.10, 0.0), count = 5,
        spread = Vector(0.16, 0.08, 0.16), speed = 0.018),
    StaffParticleSample(Particle.CRIT, Vector(0.0, 0.16, 0.0), count = 5,
        spread = Vector(0.12, 0.16, 0.12), speed = 0.03),
)

private fun gravityEase(progress: Double): Double {
    val t = progress.coerceIn(0.0, 1.0)
    return t * t * (3 - 2 * t)
}

private fun gravityRadial(angle: Double, distance: Double, y: Double) =
    Vector3f((sin(angle) * distance).toFloat(), y.toFloat(), (cos(angle) * distance).toFloat())

private fun gravityLine(id: String, from: Vector3f, to: Vector3f, width: Float, material: Material): StaffDisplayPart {
    val delta = Vector3f(to).sub(from)
    val length = delta.length()
    val rotation = if (length < .001f) Quaternionf() else Quaternionf().rotationTo(0f, 0f, 1f, delta.x, delta.y, delta.z)
    return StaffDisplayPart(material, Vector3f(from).lerp(to, .5f),
        Vector3f(width, width, length.coerceAtLeast(.001f)), rotation, identity = id)
}

/** The visual gathers from the selected surface. The actual held position stays under the aim controller. */
internal fun staffGravityGatherPoint(surface: Location, held: Location, ticksHeld: Int): Location {
    if (ticksHeld >= GRAVITY_GATHER_TICKS) return held
    val u = gravityEase(ticksHeld.toDouble() / GRAVITY_GATHER_TICKS)
    return surface.clone().add((held.x - surface.x) * u, (held.y - surface.y) * u + .28 * sin(PI * u),
        (held.z - surface.z) * u)
}

internal const val GRAVITY_GATHER_TICKS = 8

private val gravityStones = listOf(
    Triple(Material.STONE, Vector3f(), .88f),
    Triple(Material.COBBLESTONE, Vector3f(-.30f, .10f, -.22f), .42f),
    Triple(Material.ANDESITE, Vector3f(.28f, -.16f, -.26f), .40f),
    Triple(Material.COBBLESTONE, Vector3f(-.16f, .30f, .20f), .38f),
    Triple(Material.STONE, Vector3f(.18f, -.31f, .18f), .40f),
    Triple(Material.ANDESITE, Vector3f(.36f, .12f, .14f), .34f),
    Triple(Material.COBBLESTONE, Vector3f(-.36f, -.14f, .12f), .34f),
    Triple(Material.STONE, Vector3f(.04f, .38f, -.16f), .32f),
    Triple(Material.COBBLESTONE, Vector3f(-.08f, -.36f, -.12f), .32f),
)

internal fun staffChannelParts(
    spell: StaffSpell,
    ageTicks: Int,
    durationTicks: Int,
    length: Double,
    radius: Double,
    impact: Boolean,
    secondary: Boolean = false,
): List<StaffDisplayPart> {
    if (spell != StaffSpell.GRAVITY) return emptyList()
    if (secondary) return staffGravityPulseParts(ageTicks, durationTicks, radius)
    if (impact) return staffGravityImpactParts(ageTicks, durationTicks, radius, 0.0)
    val age = ageTicks.coerceAtLeast(0)
    return gravityStones.mapIndexed { i, (material, base, size) ->
        val phase = age * .054 + i * .63
        val gather = gravityEase((age - (i % 3) * .55) / (GRAVITY_GATHER_TICKS - 1.1))
        val center = Vector3f(base).rotateY((sin(phase) * .27).toFloat())
        if (i != 0) {
            center.mul((1.38 + .13 * sin(phase * 2)).toFloat())
            val flare = (1 - gather) * (.68 + .48 * sin(gather * PI))
            center.add(gravityRadial(i * 2.4 + gather * 1.35, flare, flare * sin(i * 1.7)))
        }
        val scale = size * (.54 + .46 * gather).toFloat()
        StaffDisplayPart(material, center, Vector3f(scale, scale * (.82f + (i % 3) * .09f), scale),
            Quaternionf().rotationXYZ((cos(phase) * .16).toFloat(), phase.toFloat(),
                (sin(phase) * .12 + (1 - gather) * 1.26).toFloat()), identity = "gravity-stone-$i")
    }
}

/** Resolve the floor once. Empty space and magical barriers do not produce floating paving stones. */
internal fun staffGravityImpactGeometry(at: Location, radius: Double, duration: Int): (Int) -> List<StaffDisplayPart> {
    val floor = staffBlockHit(at.clone().add(0.0, .06, 0.0), Vector(0.0, -1.0, 0.0),
        radius + .06, includeMagicBarriers = false, ignoreVegetation = true).hit
    val level = floor?.hitPosition?.y?.minus(at.y)
    return { age -> staffGravityImpactParts(age, duration, radius, level) }
}

internal fun staffGravityImpactParts(age: Int, duration: Int, radius: Double, groundY: Double?): List<StaffDisplayPart> {
    if (age !in 0 until duration) return emptyList()
    val reach = radius.takeIf(Double::isFinite)?.coerceIn(.5, 5.0) ?: 2.5
    val floor = groundY?.takeIf(Double::isFinite)?.coerceIn(-reach, .06)
    val t = age.toDouble() / duration
    val fade = (1 - gravityEase((t - .55) / .42)).coerceAtLeast(.002)
    val remaining = 1 - (age / 6.0).coerceAtMost(1.0)
    val front = 1 - remaining * remaining
    return buildList(41) {
        gravityStones.forEachIndexed { i, (material, base, size) ->
            val a = i * PI / 4 + .24
            val spread = if (i == 0) .06 else .56 + .09 * (i % 3)
            val h = .07 + (floor ?: -.55) * t * t + sin(t * PI) * (.38 + i % 4 * .22)
            val point = gravityRadial(a, reach * spread * kotlin.math.sqrt(t), h)
            point.add(Vector3f(base).mul((1 - t).toFloat()))
            val scale = size * ((1 - .5 * gravityEase(age / 3.0)) * fade).toFloat()
            add(StaffDisplayPart(material, point, Vector3f(scale, scale * .85f, scale),
                Quaternionf().rotationYXZ(a.toFloat(), (4.8 * t).toFloat(), (.24 * i).toFloat()),
                identity = "gravity-stone-$i"))
        }
        val ring = reach * (.025 + .94 * front)
        val height = (floor ?: 0.0) * front + .09
        val light = (.125 * (1 - gravityEase((age - 6) / 5.0))).toFloat().coerceAtLeast(.001f)
        repeat(8) { i ->
            val a = i * PI / 4 + .19
            add(gravityLine("gravity:blast:$i", gravityRadial(a - .36, ring, height),
                gravityRadial(a + .36, ring, height), light,
                if (i % 3 == 0) Material.AMETHYST_BLOCK else Material.PEARLESCENT_FROGLIGHT))
            if (floor == null) return@repeat
            val bend = if (i % 2 == 0) .19 else -.19
            val split = gravityRadial(a + bend, .47 * ring, floor + .04)
            val width = (.095 * fade).toFloat()
            add(gravityLine("gravity:crack:$i:0", gravityRadial(a, .08 * ring, floor + .04),
                split, width, Material.CRYING_OBSIDIAN))
            add(gravityLine("gravity:crack:$i:1", split, gravityRadial(a, .87 * ring, floor + .04),
                width, Material.AMETHYST_BLOCK))
            val lift = sin(PI * gravityEase((age - (i % 3)) / (duration - 2.0).coerceAtLeast(1.0)))
            val point = gravityRadial(a, reach * (.58 + .17 * front), floor - .08 + .40 * lift)
            val scale = (.025 + .975 * lift).toFloat()
            add(StaffDisplayPart(gravityStones[i].first, point, Vector3f(.66f, .34f, .57f).mul(scale),
                Quaternionf().rotationYXZ(a.toFloat(), (-.72 * lift).toFloat(), bend.toFloat()),
                identity = "gravity:paving:$i"))
        }
    }
}

/** Twelve three-piece shelves and six broken fault lines. The center stays open to the caster. */
internal fun staffGravityPulseParts(ageTicks: Int, durationTicks: Int, radius: Double): List<StaffDisplayPart> {
    if (ageTicks !in 0 until durationTicks || ageTicks >= 30) return emptyList()
    val reach = radius.takeIf(Double::isFinite)?.coerceIn(3.0, 7.0) ?: 6.5
    val lift = gravityEase(ageTicks / 6.0)
    val fall = ((ageTicks - GRAVITY_PULSE_LIFT_TICKS) / 4.0).coerceIn(0.0, 1.0)
    val loft = lift * (1 - fall * (.55 + .45 * fall))
    val shock = ((ageTicks - 12) / 8.0).coerceIn(0.0, 1.0)
    val rise = sin(PI * shock)
    val fade = 1 - gravityEase((ageTicks - 21) / 9.0)
    val span = (.82 - .21 * lift - .31 * fall + .54 * shock * (2 - shock)) * reach
    val scale = (reach / 6.5 * fade).toFloat()
    return buildList(48) {
        repeat(GRAVITY_PULSE_PARTICLE_COUNT) { i ->
            val a = i * PI / 6.0 + GRAVITY_PULSE_OFFSET
            val seed = .5 + .5 * sin(i * 2.37)
            // Leave two lower breaks in the rim so the caster remains visible through the upheaval.
            val ridge = (.61 + 2.85 * kotlin.math.abs(sin(a))) * (.71 + .34 * seed)
            val h = .07 + ridge * loft + (.55 + .77 * seed) * rise
            val base = gravityRadial(a, span, h - .65 * (1 - fade))
            val tilt = (-loft * (.61 + .55 * seed) - .85 * rise).toFloat()
            val rotation = Quaternionf().rotationYXZ(a.toFloat(), tilt, (.4 * loft * cos(i * 1.71)).toFloat())
            val width = (1.37 + .46 * seed).toFloat() * scale
            val rock = when (i % 3) {
                0 -> Material.STONE
                1 -> Material.POLISHED_BASALT
                else -> Material.ANDESITE
            }
            add(StaffDisplayPart(rock, base, Vector3f(width, .51f * scale, 1.32f * scale), rotation,
                identity = "gravity:plate:$i"))
            val lip = rotation.transform(Vector3f(0f, -.34f * scale, 0f)).add(base)
            val hot = ageTicks in 8..10 || ageTicks in 14..18
            add(StaffDisplayPart(if (hot) Material.PEARLESCENT_FROGLIGHT else Material.AMETHYST_BLOCK,
                lip, Vector3f(width * 1.015f, .17f * scale, 1.33f * scale), rotation,
                identity = "gravity:edge:$i"))
            val chip = gravityRadial(a + .095, span - (.23 + 1.1 * loft) * reach / 6.5,
                .061 + loft * (.41 + 1.31 * seed) + (1.17 + 1.14 * seed) * rise)
            add(StaffDisplayPart(if (i % 2 == 0) Material.CRYING_OBSIDIAN else Material.DEEPSLATE,
                chip, Vector3f(.33f, .58f, .40f).mul(scale),
                Quaternionf().rotationYXZ(a.toFloat(), (loft * 1.8 + shock * 4.5).toFloat(), i * .83f),
                identity = "gravity:chip:$i"))
            if (i % 2 == 0) {
                val bend = gravityRadial(a + .145, .48 * reach, .056)
                val width = .133f * scale
                add(gravityLine("gravity:fault:$i:a", gravityRadial(a, .17 * reach, .056), bend,
                    width, if (ageTicks in 12..14) Material.PEARLESCENT_FROGLIGHT else Material.CRYING_OBSIDIAN))
                add(gravityLine("gravity:fault:$i:b", bend, gravityRadial(a - .053, .988 * reach, .056),
                    width, if (ageTicks in 16..20) Material.PEARLESCENT_FROGLIGHT else Material.AMETHYST_BLOCK))
            }
        }
    }
}

private const val GRAVITY_PULSE_PARTICLE_COUNT = 12
private const val GRAVITY_PULSE_OFFSET = .367
private const val GRAVITY_PULSE_LIFT_TICKS = 8
private const val GRAVITY_PULSE_SHOCK_END_TICKS = 20

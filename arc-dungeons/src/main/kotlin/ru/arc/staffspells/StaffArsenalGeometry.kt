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
import kotlin.math.sqrt

internal const val OSSUARY_PRIMARY_RISE_TICKS = 5
internal const val OSSUARY_SECONDARY_STRIKE_TICK = 12

internal fun staffArsenalFront(ageTicks: Int, durationTicks: Int, radius: Double): Double =
    (radius.takeIf(Double::isFinite)?.coerceIn(0.0, 64.0) ?: 0.0) *
        (ageTicks.coerceAtLeast(0).toDouble() / durationTicks.coerceAtLeast(1)).coerceIn(0.0, 1.0)

internal fun staffParticleOnlyQuick(spell: StaffSpell, input: StaffCastInput) = input.quick

internal fun staffArsenalLifetime(spell: StaffSpell, secondary: Boolean) = when (spell) {
    StaffSpell.GALE -> if (secondary) 40 else 52
    StaffSpell.TIDE -> if (secondary) 44 else STAFF_TIDE_PRIMARY_ATTACK_TICKS
    StaffSpell.REQUIEM -> if (secondary) STAFF_REQUIEM_SECONDARY_DURATION_TICKS else STAFF_REQUIEM_PRIMARY_DURATION_TICKS
    StaffSpell.NOVA -> STAFF_NOVA_ATTACK_TICKS
    StaffSpell.OSSUARY -> if (secondary) 36 else 54
    else -> 40
}

/** Source-authored Display silhouettes for the arsenal spells. */
internal fun staffArsenalParts(spell: StaffSpell, ageTicks: Int, durationTicks: Int, length: Double,
    radius: Double, impact: Boolean, secondary: Boolean, input: StaffCastInput, charge: Double = 0.0): List<StaffDisplayPart> {
    if (input.quick) return emptyList()
    val age = ageTicks.coerceAtLeast(0)
    val q = charge.coerceIn(0.0, 1.0)
    if (spell == StaffSpell.GALE || spell == StaffSpell.TIDE)
        return staffTideGaleParts(spell, age, durationTicks, radius, impact, secondary, q)
    if (spell == StaffSpell.REQUIEM)
        return staffRequiemBellParts(age, durationTicks, secondary, q)
    if (spell == StaffSpell.OSSUARY)
        return staffOssuaryRibParts(age, durationTicks, radius, secondary, q, approach = length)
    val scale = .8 + q * .45
    val fade = smooth((durationTicks - 2 - age) / 8.0)
    val parts = mutableListOf<StaffDisplayPart>()
    fun part(id: String, material: Material, x: Double, y: Double, z: Double,
        sx: Double, sy: Double, sz: Double, yaw: Double = 0.0, pitch: Double = 0.0, roll: Double = 0.0,
        orientation: Quaternionf? = null) {
        parts += StaffDisplayPart(material, Vector3f((x * scale).toFloat(), (y * scale).toFloat(), (z * scale).toFloat()),
            Vector3f((sx * scale * fade).coerceAtLeast(.001).toFloat(),
                (sy * scale * fade).coerceAtLeast(.001).toFloat(), (sz * scale * fade).coerceAtLeast(.001).toFloat()),
            orientation ?: Quaternionf().rotationXYZ(pitch.toFloat(), yaw.toFloat(), roll.toFloat()), identity = id)
    }
    when (spell) {
        StaffSpell.LUNAR -> {
            if (secondary) return staffLunarScissors(age, radius)
            val fall = smooth((age - 4) / 12.0)
            val birth = smooth(age / 6.0)
            val converge = smooth(age / 16.0)
            val turn = -.82 + converge * 1.64
            repeat(17) { i ->
                val t = i / 16.0
                val a = -2.15 + t * 4.3
                val taper = sin(t * PI).coerceAtLeast(0.0)
                val width = (.08 + taper * .52) * birth
                val x = cos(a) * 1.85
                val y = sin(a) * 1.85
                val drop = 5.6 - fall * 3.35
                val centerZ = -1.35 + converge * 1.35
                val localX = x * cos(turn) - y * sin(turn)
                val localY = drop + x * sin(turn) + y * cos(turn)
                part("moon:0:$i", if (i % 4 == 0) Material.SEA_LANTERN else Material.WHITE_STAINED_GLASS,
                    localX, localY, centerZ, width, .62 * birth, .30 * birth, roll = a + turn)
                val echo = smooth((age - 4.0) / 5.0) * (1.0 - smooth((age - 17.0) / 5.0))
                part("moon:echo:$i", if (i % 5 == 0) Material.SEA_LANTERN else Material.QUARTZ_BLOCK,
                    localX * .94, localY - .16, centerZ - .42,
                    width * echo * .62, .38 * echo, .20 * echo, roll = a + turn - .08)
            }
            val impactRadius = (radius + .7).coerceIn(.8, 16.0)
            val release = smooth((age - 12.0) / 4.0)
            val drift = smooth((age - 14.0) / 2.0)
            val shardLife = 1.0 - smooth((age - 24.0) / 6.0)
            repeat(14) { shard ->
                // A deterministic irregular scatter avoids a circular, evenly-spaced halo.
                val angle = shard * 2.399963229728653 + sin(shard * 1.91) * .17
                val radialFraction = .53 + (shard * 7 % 13) / 13.0 * .22 + sin(shard * 2.3) * .025
                val radial = impactRadius * radialFraction * drift
                val x = cos(angle) * radial
                val z = sin(angle) * radial
                val lift = .18 + (shard % 4) * .12 + drift * (.18 + abs(sin(shard * 1.7)) * .24)
                val sizeBirth = release * shardLife
                part("moon:shard:$shard", when (shard % 4) {
                    0 -> Material.AMETHYST_BLOCK
                    1 -> Material.CALCITE
                    2 -> Material.SMOOTH_QUARTZ
                    else -> Material.QUARTZ_BLOCK
                }, x / scale, lift, z / scale,
                    (.34 + (shard % 3) * .08) * sizeBirth,
                    (.48 + (shard % 4) * .08) * sizeBirth,
                    (.30 + (shard % 2) * .08) * sizeBirth,
                    yaw = angle + .28, pitch = -.2 + sin(shard * 2.0) * .12,
                    roll = .22 + cos(shard * 1.4) * .16)
            }
        }
        StaffSpell.PRISM -> return staffPrismCrownParts(age, durationTicks, secondary)
        StaffSpell.NOVA -> parts += if (secondary)
            staffNovaDisplayParts(age, minOf(durationTicks, STAFF_NOVA_FIELD_TICKS), radius)
        else staffNovaFanParts(age, minOf(durationTicks, STAFF_NOVA_FIELD_TICKS),
            length.coerceIn(.75, STAFF_NOVA_FAN_REACH), staffNovaFanPaths(length.coerceIn(.75, STAFF_NOVA_FAN_REACH)))
        else -> Unit
    }
    return parts
}

/** Pure native-particle frames: substantial silhouettes with a bright core and a softer wake. */
internal fun staffArsenalParticles(spell: StaffSpell, ageTicks: Int, durationTicks: Int,
    radius: Double, secondary: Boolean, charge: Double, reach: Double = radius,
    impact: Boolean = false, rayLimits: List<Double> = emptyList()): List<StaffParticleSample> {
    val age = ageTicks.toDouble()
    val q = charge.coerceIn(0.0, 1.0)
    if (spell == StaffSpell.GALE || spell == StaffSpell.TIDE)
        return staffTideGaleParticleSamples(spell, ageTicks, durationTicks, radius, secondary, q, impact)
    if (spell == StaffSpell.REQUIEM)
        return staffRequiemParticles(ageTicks, durationTicks, secondary, radius, q, rayLimits)
    val out = mutableListOf<StaffParticleSample>()
    val fade = smooth((durationTicks - age) / 8.0)
    if (fade <= 0.0 || age < 0) return out
    fun mote(particle: Particle, x: Double, y: Double, z: Double, data: Any? = null,
        count: Int = 1, spread: Double = 0.0, speed: Double = 0.0) {
        out += StaffParticleSample(particle, Vector(x, y, z), count,
            Vector(spread, spread, spread), speed, data)
    }
    val silver = staffFade(0xecfaff, 0x727cba, 1.3f)
    val water = staffFade(0x70eaff, 0x147eb0, 1.5f)
    val wind = staffFade(0xe8f8ff, 0x8ab8d0, 1.2f)
    val soul = staffFade(0xd0fff4, 0x6845a3, 1.5f)
    val bone = staffFade(0xfff5d9, 0x9b7d59, 1.3f)
    when (spell) {
        StaffSpell.LUNAR -> {
            if (secondary) return staffLunarScissorMotes(ageTicks, radius)
            val fall = smooth((age - 4) / 12.0)
            val converge = smooth(age / 16.0)
            val impactRadius = (radius + .7).coerceIn(.8, 16.0)
            repeat(16) { i ->
                val a = -2.15 + i / 15.0 * 4.3
                val turn = -.82 + converge * 1.64
                val x = cos(a) * 1.72
                val y = sin(a) * 1.72
                val baseY = 5.4 - fall * 3.3
                val z = -1.25 + converge * 1.25
                mote(if (i % 5 == 0) Particle.END_ROD else Particle.DUST_COLOR_TRANSITION,
                    x * cos(turn) - y * sin(turn), baseY + x * sin(turn) + y * cos(turn), z,
                    if (i % 5 == 0) null else silver, spread = .012)
            }
            if (ageTicks in 14..28) repeat(14) { shard ->
                val angle = shard * 2.399963229728653 + sin(shard * 1.91) * .17
                val fraction = .53 + (shard * 7 % 13) / 13.0 * .22 + sin(shard * 2.3) * .025
                val r = impactRadius * fraction * smooth((age - 12.0) / 4.0)
                mote(if (shard % 3 == 0) Particle.END_ROD else Particle.DUST_COLOR_TRANSITION,
                    cos(angle) * r, .22 + (shard % 4) * .12 + smooth((age - 14.0) / 2.0) * .3,
                    sin(angle) * r, if (shard % 3 == 0) null else silver, spread = .018)
            }
        }
        StaffSpell.PRISM -> if (ageTicks == 12 && !secondary)
            mote(Particle.DUST_COLOR_TRANSITION, 0.0, 2.6, 0.0, staffFade(0xdffaff, 0x7adbea, .72f))
        StaffSpell.NOVA -> out += staffNovaFieldParticles(ageTicks, secondary, reach,
            if (secondary) staffNovaSnarePaths(radius) else staffNovaFanPaths(reach.coerceIn(.75, STAFF_NOVA_FAN_REACH)))
        StaffSpell.OSSUARY -> {
            val extent = radius.takeIf(Double::isFinite)?.coerceIn(.5, 16.0) ?: 3.4
            if (secondary) {
                // The prongs strike a sphere, including the ground between caster and victim.
                // Show its cross-section at chip height, then break the rim into rising fragments.
                if (ageTicks in OSSUARY_SECONDARY_STRIKE_TICK..(OSSUARY_SECONDARY_STRIKE_TICK + 2)) {
                    val f = (ageTicks - OSSUARY_SECONDARY_STRIKE_TICK) * .5
                    repeat(7) { i ->
                        val angle = (i + .5 * f) * PI * 2 / 7
                        val y = .37 + .95 * f + .13 * (i % 3)
                        val drop = OSSUARY_STRIKE_HEIGHT - y
                        val r = sqrt((extent * extent - drop * drop).coerceAtLeast(0.0))
                        mote(Particle.DUST_COLOR_TRANSITION, cos(angle) * r, y, sin(angle) * r,
                            bone, spread = .038, speed = .022)
                    }
                    repeat(4) { i ->
                        val tip = staffOssuaryTuskTip(i, extent)
                        mote(Particle.SOUL, tip.x.toDouble(), tip.y + .53 * f, tip.z.toDouble(), spread = .032)
                    }
                }
            } else if (ageTicks <= 6) {
                val rise = smooth(age / OSSUARY_PRIMARY_RISE_TICKS)
                repeat(2) { i ->
                    val side = i * 2 - 1
                    val z = extent * (-.36 + .23 * i + .21 * rise)
                    mote(Particle.DUST_COLOR_TRANSITION, side * extent * .27, .075 + .35 * rise, z,
                        bone, spread = .045)
                    mote(Particle.DUST_COLOR_TRANSITION, side * extent * (.34 + .63 * rise),
                        .07 + .42 * rise, z + .14, bone, spread = .028)
                    if (ageTicks == 6) mote(Particle.SOUL, side * extent * .37, .98, z)
                }
            }
        }
        else -> Unit
    }
    return out
}

/** Only accent the launch front. The continuous ray is a display, including at a stationary hit. */
internal fun staffPrismBeam(delta: Vector, front: Double, charge: Double, age: Int): List<StaffParticleSample> {
    if (age != 12 || front <= 0.0 || !front.isFinite() || delta.lengthSquared() < 1e-6) return emptyList()
    return listOf(StaffParticleSample(Particle.DUST_COLOR_TRANSITION, delta.clone().multiply(front.coerceAtMost(1.0)),
        data = staffFade(0xefffff, 0x7adbea, .75f + .1f * charge.toFloat())))
}

private fun smooth(value: Double): Double = value.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

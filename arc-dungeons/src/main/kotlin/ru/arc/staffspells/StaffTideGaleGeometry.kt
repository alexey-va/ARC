package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Matrix3f
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal const val STAFF_TIDE_PRIMARY_LAUNCH_TICK = 2
internal const val STAFF_TIDE_PRIMARY_RANGE = 32.0
internal const val STAFF_TIDE_PRIMARY_TRAVEL_TICKS = 16
internal const val STAFF_TIDE_PRIMARY_ARRIVAL_TICK =
    STAFF_TIDE_PRIMARY_LAUNCH_TICK + STAFF_TIDE_PRIMARY_TRAVEL_TICKS
internal const val STAFF_TIDE_PRIMARY_IMPACT_TICKS = 12
internal const val STAFF_TIDE_PRIMARY_ATTACK_TICKS =
    STAFF_TIDE_PRIMARY_ARRIVAL_TICK + STAFF_TIDE_PRIMARY_IMPACT_TICKS
internal const val STAFF_TIDE_SECONDARY_BASE_HALF_WIDTH = 3.0
internal const val STAFF_TIDE_SECONDARY_CHARGE_HALF_WIDTH = .30

internal fun staffTideWaveHalfWidth(charge: Double): Double {
    val q = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    return STAFF_TIDE_SECONDARY_BASE_HALF_WIDTH + q * STAFF_TIDE_SECONDARY_CHARGE_HALF_WIDTH
}

/** Continuous irregular circulation; the per-frame cap also prevents a jump after wall clipping. */
internal fun staffGaleWanderStep(previous: Vector3f, age: Int, charge: Double): Vector3f {
    val q = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    val grow = smoothTideGale(age / 8.0)
    val angle = age * .17 + sin(age * .23) * .32
    val radius = (1.80 + .55 * sin(age * .27) + .24 * sin(age * .59)) * grow * (1.0 + q * .1)
    val requested = Vector3f((cos(angle) * radius).toFloat(), 0f, (sin(angle) * radius * .88).toFloat())
    val delta = Vector3f(requested).sub(previous)
    if (delta.length() > 1.05f) delta.normalize().mul(1.05f)
    return Vector3f(previous).add(delta)
}

/** The primary storm bends as it rises, then lifts its foot back into the cloud. */
private fun galeFunnelPoint(u: Double, strand: Int, age: Double, q: Double, lift: Double): Vector3f {
    val grow = smoothTideGale(age / 6.0)
    val angle = strand * PI + 10.02 * u - age * (.36 - .06 * u) + .13 * sin(8 * u + .21 * age + strand)
    val r = (.35 + 1.95 * u + 1.19 * u * u * u) * (1 + .07 * sin(10 * u - .29 * age + strand))
    val height = (.06 + (7.7 + .45 * q) * (u + (1 - u) * lift)) / (.8 + .45 * q)
    return Vector3f((cos(angle) * r + .51 * sin(age * .24 + u * 5.4) * sin(u * 2.4)).toFloat(), height.toFloat(),
        (sin(angle) * r + .42 * cos(age * .19) * u * u).toFloat()).mul(grow.toFloat())
}

private fun galeRamPoint(u: Double, strand: Int, age: Double): Vector3f {
    val grow = smoothTideGale(age / 4.0)
    val pinch = smoothTideGale((age - 4.0) / 4.0)
    val angle = 2 * PI * strand / 3 + .44 * age + u * (5.61 - .75 * pinch)
    val r = (.18 + .93 * sin(u * PI)) * grow * (1 - .55 * pinch)
    val z = .87 * (1 - pinch) - (1.7 + 2.08 * pinch) * (1 - u)
    return Vector3f((cos(angle) * r).toFloat(), (sin(angle) * r).toFloat(), (z * grow).toFloat())
}

private fun galeBurstPoint(u: Double, strand: Int, age: Double, radius: Double): Vector3f {
    val angle = 2 * PI * strand / 3 + .23 * age + 2.71 * u
    val roll = .19 + 2.68 * u
    val spread = smoothTideGale(age / 3.0)
    val r = .11 + (radius - .11) * spread * sin(roll)
    val z = radius * spread * (.92 * cos(roll) + .07)
    return Vector3f((cos(angle) * r).toFloat(), (sin(angle) * r).toFloat(), z.toFloat())
}

// Local cross section from the grounded foot through the hollow face to the turned-over lip.
private val tideCrestHeight = doubleArrayOf(.0, .23, .49, .78, 1.0, .86)
private val tideCrestDepth = doubleArrayOf(.0, -.10, -.06, .22, .91, 1.39)
private fun tideWavePoint(x: Double, row: Int, q: Double, age: Double): Vector3f {
    val grow = smoothTideGale(age / 6.0)
    val fold = smoothTideGale((age - 28.0) / 10.0)
    val crest = 1.0 - x * x
    val height = 1.75 + 1.32 * crest + .12 * q + .105 * sin(.39 * age + (x + 1) * 2.7)
    val y = .11 + tideCrestHeight[row] * height * (1.0 - .65 * fold)
    val z = tideCrestDepth[row] + .21 * crest + fold * tideCrestHeight[row] * 1.25
    return Vector3f((x * staffTideWaveHalfWidth(q)).toFloat(), y.toFloat(), z.toFloat()).mul(grow.toFloat())
}

private fun tideRunoff(index: Int, age: Double, wall: Boolean): Vector3f {
    val a = index * PI / 4 + .17
    val spread = smoothTideGale(age / 4.0)
    val fall = ((age - 3.0) / 6).coerceIn(0.0, 1.0).pow(2)
    val r = .27 + (if (wall) 1.21 else .67) * spread
    val y = sin(a) * r * .76 - (.91 + .42 * (index % 3)) * fall
    val z = if (wall) .085 else (.63 + .27 * cos(3 * a)) * spread
    return Vector3f((cos(a) * r).toFloat(), y.toFloat(), z.toFloat())
}

private fun tideCrownDepth(index: Int, lobe: Double, rise: Double, scale: Double, wall: Boolean): Double =
    if (wall) .055 + .08 * lobe * rise else scale * (.22 + rise * (.35 + lobe * .92 + sin(index * 1.31) * .31))

private fun tideJetPoint(t: Double, strand: Int, age: Double, q: Double, grow: Double): Vector3f {
    val angle = strand * PI * 2 / 3 + age * .24 + t * PI * 2.4
    val r = (.13 + (.63 + q * .10) * sin(t * PI).coerceAtLeast(0.0).pow(.65)) * grow
    return Vector3f((cos(angle) * r).toFloat(), (sin(angle) * r).toFloat(), ((-1.4 + t * 2.55) * grow).toFloat())
}

/** Readable local block-display silhouettes for the two water and wind arsenal spells. */
internal fun staffTideGaleParts(
    spell: StaffSpell,
    ageTicks: Int,
    durationTicks: Int,
    radius: Double,
    impact: Boolean,
    secondary: Boolean,
    charge: Double,
    wall: Boolean = false,
): List<StaffDisplayPart> {
    if (spell != StaffSpell.GALE && spell != StaffSpell.TIDE) return emptyList()
    val age = ageTicks.coerceAtLeast(0)
    val q = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    val scale = .8 + q * .45
    val fade = smoothTideGale((durationTicks - 1.0 - age) / (if (impact) 4.0 else 7.0))
    val parts = ArrayList<StaffDisplayPart>(48)

    fun add(part: StaffDisplayPart) {
        part.center.mul(scale.toFloat())
        part.scale.mul((scale * fade).coerceAtLeast(.001).toFloat())
        parts += part
    }

    when (spell) {
        StaffSpell.GALE -> if (secondary) {
            val blastRadius = radius.takeIf(Double::isFinite)?.coerceIn(1.6, 16.0) ?: 2.3
            val grow = if (impact) smoothTideGale(age / 3.0) else smoothTideGale(age / 4.0)
            val pinch = if (impact) 0.0 else smoothTideGale((age - 4.0) / 4.0)
            val clock = age.toDouble()
            // The same three sails and their trailing edges turn outwards on contact.
            repeat(3) { strand ->
                fun point(u: Double) = if (impact) galeBurstPoint(u, strand, clock, blastRadius).div(scale.toFloat())
                    else galeRamPoint(u, strand, clock)
                var start = point(0.0)
                repeat(10) { index ->
                    val u = (index + .5) / 10.0
                    val end = point((index + 1) / 10.0)
                    val face = Vector3f(start).add(end).apply { if (!impact) z = 0f }
                    val width = (.12 + .59 * sin(PI * u)) * grow * (if (impact) 1.63 else 1 - .54 * pinch)
                    add(tideGaleRibbonLink(when (strand) {
                        0 -> Material.WHITE_STAINED_GLASS
                        1 -> Material.CYAN_STAINED_GLASS
                        else -> Material.LIGHT_BLUE_STAINED_GLASS
                    }, start, end, width.toFloat().coerceAtLeast(.001f), .095f, face, "gale:ram:helix:$strand:$index"))
                    start = end
                }
                fun wake(u: Double): Vector3f {
                    val a = 2 * PI * strand / 3 + 2.55 * u + .21 * age
                    val r = if (impact) (blastRadius - .17) * grow / scale else (.19 + (.51 + .36 * pinch) * u) * grow
                    val z = if (impact) (1.26 - 2.55 * u) * grow else (-.18 - u * (.91 + 3.17 * pinch)) * grow
                    return Vector3f((cos(a) * r).toFloat(), (sin(a) * r).toFloat(), z.toFloat())
                }
                start = wake(0.0)
                repeat(5) { index ->
                    val end = wake((index + 1) / 5.0)
                    val width = (.05 + .15 * sin((index + .5) * PI / 5)) * (if (impact) 1.35 else .52 + .26 * pinch)
                    add(tideGaleLink(if (strand == 1) Material.WHITE_STAINED_GLASS else Material.SNOW_BLOCK,
                        start, end, width.toFloat(), .055f, "gale:ram:wake:$strand:$index"))
                    start = end
                }
            }
        } else {
            // 28 wind links, 7 cloud masses, 5 lifted chips and 8 lightning links.
            val clock = age.toDouble()
            val grow = smoothTideGale(age / 6.0)
            val lift = smoothTideGale((age - durationTicks + 8.0) / 7.0)
            repeat(2) { strand ->
                var start = galeFunnelPoint(0.0, strand, clock, q, lift)
                repeat(14) { index ->
                    val u = (index + .5) / 14.0
                    val end = galeFunnelPoint((index + 1) / 14.0, strand, clock, q, lift)
                    val wide = (.56 + 1.31 * u + .24 * sin(PI * u)) * (.9 + .18 * sin(14 * u - .37 * age + strand))
                    val normal = Vector3f(start).add(end).apply { y = (-.36 - 1.04 * u).toFloat() }
                    add(tideGaleRibbonLink(if (strand == 0) Material.WHITE_STAINED_GLASS else Material.CYAN_STAINED_GLASS,
                        start, end, wide.toFloat(), .12f, normal, "gale:tornado:band:$strand:$index"))
                    start = end
                }
            }
            val flash = age in 8..9 || age in 18..19 || age in 30..31 || age in 40..41
            val top = (7.7 + q * .45) / scale
            fun polar(a: Double, r: Double, h: Double) =
                Vector3f((cos(a) * r).toFloat(), h.toFloat(), (sin(a) * r).toFloat()).mul(grow.toFloat())
            repeat(7) { index ->
                val cap = index >= 5
                val angle = (if (cap) (index - 5) * PI + .64 else index * PI * 2 / 5) - .09 * age
                val puff = .5 + .5 * sin(index * 2.38 + .17 * age)
                val size = if (cap) Vector3f(3.54f, (.96 + puff * .65).toFloat(), 3.18f)
                    else Vector3f((2.7 + puff * .73).toFloat(), (.71 + puff * .49).toFloat(), 2.7f)
                val center = if (cap) polar(angle, 1.03, top + .61 + .51 * puff)
                    else polar(angle, 1.92 + .28 * puff, top + .08 + .31 * puff)
                add(StaffDisplayPart(when {
                    cap -> if (flash) Material.WHITE_STAINED_GLASS else Material.GRAY_STAINED_GLASS
                    flash && index % 2 == 0 -> Material.LIGHT_BLUE_STAINED_GLASS
                    index % 2 == 0 -> Material.LIGHT_GRAY_STAINED_GLASS
                    else -> Material.GRAY_STAINED_GLASS
                }, center, size.mul(smoothTideGale((age - 2.0) / 4).coerceAtLeast(.001).toFloat()),
                    Quaternionf().rotateY(-angle.toFloat()).rotateZ((.09 * sin(index * 2.2)).toFloat()),
                    identity = "gale:tornado:cloud:$index"))
            }
            repeat(5) { index ->
                // Two invisible endpoint frames prevent a chip from flying backwards on recycling.
                val cycle = (age + 20 - 4 * index) % 20
                val u = ((cycle - 2.0) / 12).coerceIn(0.0, 1.0)
                val out = ((cycle - 14.0) / 4).coerceIn(0.0, 1.0)
                val angle = index * 2.41 - .31 * minOf(cycle, 14) - 3.2 * u * u
                val r = .56 + 2.65 * u + 1.48 * (1 - smoothTideGale(cycle / 4.0))
                val h = .14 + top * (.89 * u * u + lift * (1 - u * u))
                val point = polar(angle, r, h).add(polar(angle - PI / 2, 2.78 * out, .26 * sin(PI * out)))
                val size = (.24 + .08 * (index % 2)).toFloat()
                add(StaffDisplayPart(when (index % 3) {
                    0 -> Material.BIRCH_LEAVES
                    1 -> Material.COBBLESTONE
                    else -> Material.DARK_OAK_WOOD
                }, point, Vector3f(size * 1.4f, size, size),
                    Quaternionf().rotateXYZ((cycle * .54).toFloat(), angle.toFloat(), (.35 * cycle).toFloat()),
                    visible = age >= index * 4 && cycle in 2..17, identity = "gale:tornado:debris:$index"))
            }
            // Keep the handles and the fork's pose while hidden. A flash lasts one render step.
            val side = if (age in 14..24 || age >= 36) -1 else 1
            fun bolt(x: Double, y: Double, z: Double) =
                Vector3f((x * side).toFloat(), (y * top).toFloat(), z.toFloat())
            val branch = bolt(3.21, .63, -.93)
            val path = arrayOf(bolt(2.78, .97, -.62), branch, bolt(2.52, .66, -1.05), bolt(3.01, .38, -1.31),
                bolt(2.4, .44, -1.25), bolt(2.62, .23, -1.5), bolt(1.38, .035, -1.36),
                branch, bolt(3.85, .53, -.85), bolt(3.69, .34, -.98))
            repeat(8) { index ->
                val i = if (index < 6) index else index + 1
                val w = if (index < 6) .17f else .10f
                add(tideGaleLink(Material.SNOW_BLOCK, path[i], path[i + 1], w, w,
                    "gale:tornado:bolt:$index").copy(visible = flash))
            }
        }
        StaffSpell.TIDE -> if (secondary) {
            // Seven adjoining cross sections. The last row is the forward-facing curl below the foam.
            val clock = age.toDouble()
            fun point(x: Double, row: Int) = tideWavePoint(x, row, q, clock).div(scale.toFloat())
            repeat(6) { row ->
                var start = point(-1.0, row)
                repeat(7) { index ->
                    val end = point((index + 1) / 3.5 - 1, row)
                    val foam = row == 4
                    val material = when (row) {
                        0 -> Material.BLUE_STAINED_GLASS
                        1, 5 -> Material.CYAN_STAINED_GLASS
                        4 -> if (index % 2 == 0) Material.SEA_LANTERN else Material.WHITE_STAINED_GLASS
                        else -> Material.LIGHT_BLUE_STAINED_GLASS
                    }
                    val id = if (foam) "tide:wave:foam:$index" else "tide:wave:skin:$row:$index"
                    val face = if (foam) .28 else if (row == 5) .66 else .91 + .14 * sin(PI * index / 6)
                    val tilt = when (row) { 0 -> .0; 1 -> -.16; 2 -> .16; 3 -> .63; 4 -> 1.15; else -> 2.51 }
                    add(tideGaleRibbonLink(material, start, end, (face / scale).toFloat(),
                        ((if (foam) .33 else .64) / scale).toFloat(), Vector3f(0f, -sin(tilt).toFloat(), cos(tilt).toFloat()), id))
                    start = end
                }
            }
            repeat(4) { index ->
                val u = (age * .092 + index * .25) % 1.0
                val size = ((.12 + .043 * (index % 2)) * sin(PI * u)).coerceAtLeast(.001).toFloat()
                val p = point((index - 1.5) * .42, 4)
                p.add(0f, (.17 + .46 * sin(PI * u)).toFloat(), (.54 * u).toFloat())
                add(StaffDisplayPart(Material.WHITE_STAINED_GLASS, p, Vector3f(size, size * 1.6f, size),
                    Quaternionf().rotateX((.3 + u).toFloat()), visible = age >= 4, identity = "tide:wave:bead:$index"))
            }
        } else if (impact) {
            val fullRadius = (radius.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(1.8, 16.0) ?: 2.3) / scale
            val radialGrow = smoothTideGale(age / 6.0)
            val crownRadius = .42 + (fullRadius - .42) * radialGrow
            val rise = smoothTideGale(age / 3.0) *
                (1.0 - smoothTideGale((age - 5.0) / STAFF_TIDE_PRIMARY_IMPACT_TICKS))
            repeat(24) { index ->
                val a0 = index * PI * 2 / 24 + age * .035
                val a1 = (index + 1) * PI * 2 / 24 + age * .035
                val lobe0 = (cos(a0 * 6.0 - age * .11) + .15).coerceAtLeast(0.0).pow(2)
                val lobe1 = (cos(a1 * 6.0 - age * .11) + .15).coerceAtLeast(0.0).pow(2)
                val p0 = Vector3f((cos(a0) * crownRadius).toFloat(),
                    (sin(a0) * crownRadius).toFloat(), (tideCrownDepth(index, lobe0, rise, scale, wall) / scale).toFloat())
                val p1 = Vector3f((cos(a1) * crownRadius).toFloat(),
                    (sin(a1) * crownRadius).toFloat(), (tideCrownDepth((index + 1) % 24, lobe1, rise, scale, wall) / scale).toFloat())
                val material = when (index % 4) {
                    0 -> Material.SEA_LANTERN
                    1 -> Material.LIGHT_BLUE_STAINED_GLASS
                    2 -> Material.CYAN_STAINED_GLASS
                    else -> Material.BLUE_STAINED_GLASS
                }
                add(tideGaleLink(material, p0, p1, (.18 + .08 * maxOf(lobe0, lobe1)).toFloat(), if (wall) .085f else (.17 + .058 * rise).toFloat(),
                    "tide:burst:crown:$index"))
            }
            repeat(8) { index ->
                val drop = tideRunoff(index, age.toDouble(), wall)
                val size = ((.115 + .025 * (index % 3)) * smoothTideGale(age / 3.0)).coerceAtLeast(.001).toFloat()
                val height = size * (1.16 + 1.16 * sin(PI * ((age - 3.0) / 6).coerceIn(0.0, 1.0))).toFloat()
                add(StaffDisplayPart(when (index % 3) {
                    0 -> Material.CYAN_STAINED_GLASS
                    1 -> Material.LIGHT_BLUE_STAINED_GLASS
                    else -> Material.SEA_LANTERN
                }, drop.div(scale.toFloat()), Vector3f(size, height, size), Quaternionf(), identity = "tide:burst:drop:$index"))
            }
        } else {
            val grow = smoothTideGale(age / 4.0)
            repeat(3) { strand -> repeat(10) { index ->
                val t = index / 10.0
                val next = (index + 1) / 10.0
                val mid = tideJetPoint((t + next) * .5, strand, age.toDouble(), q, grow)
                add(tideGaleRibbonLink(when (strand) {
                    0 -> Material.CYAN_STAINED_GLASS
                    1 -> Material.LIGHT_BLUE_STAINED_GLASS
                    else -> Material.BLUE_STAINED_GLASS
                }, tideJetPoint(t, strand, age.toDouble(), q, grow), tideJetPoint(next, strand, age.toDouble(), q, grow),
                    (.38 + .23 * sin(t * PI)).toFloat(), .13f, Vector3f(mid.x, mid.y, 0f),
                    "tide:jet:ribbon:$strand:$index"))
            } }
            repeat(6) { index ->
                val angle = index * 1.9 + age * .24
                val size = (.18 - index * .018) * grow
                add(StaffDisplayPart(if (index % 2 == 0) Material.WHITE_STAINED_GLASS else Material.LIGHT_BLUE_STAINED_GLASS,
                    Vector3f((cos(angle) * .26 * grow).toFloat(), (sin(angle) * .26 * grow).toFloat(),
                        ((-1.45 - index * .24) * grow).toFloat()),
                    Vector3f(size.toFloat(), size.toFloat(), (size * 1.7).toFloat()),
                    Quaternionf().rotateZ(angle.toFloat()), identity = "tide:jet:foam:$index"))
            }
        }
        else -> Unit
    }
    return parts
}

/** Native particles add motion at the edge of each authored block-display silhouette. */
internal fun staffTideGaleParticleSamples(
    spell: StaffSpell,
    ageTicks: Int,
    durationTicks: Int,
    radius: Double,
    secondary: Boolean,
    charge: Double,
    impact: Boolean = false,
    wall: Boolean = false,
): List<StaffParticleSample> {
    if (spell != StaffSpell.GALE && spell != StaffSpell.TIDE) return emptyList()
    val age = ageTicks.toDouble()
    val q = charge.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
    // Native particles outlive an emission. Stop feeding them during the display's exit;
    // shrinking their spawn positions would pull the whole wake back into the center.
    val exitTicks = if (spell == StaffSpell.TIDE && !secondary &&
        (impact || age >= STAFF_TIDE_PRIMARY_ARRIVAL_TICK)) 2.0 else 6.0
    if (age < 0.0 || age == 0.0 && !impact || age >= durationTicks - exitTicks) return emptyList()
    val scale = .8 + q * .45
    val out = mutableListOf<StaffParticleSample>()
    fun mote(particle: Particle, x: Double, y: Double, z: Double, data: Any? = null,
        spread: Double = .01, speed: Double = 0.0, count: Int = 1) {
        out += StaffParticleSample(particle, Vector(x, y, z), count,
            Vector(spread, spread, spread), speed, data)
    }
    val wind = staffFade(0xf4ffff, 0x73cdd9, .81f)
    val water = staffFade(0x70eaff, 0x147eb0, .9f)

    when (spell) {
        StaffSpell.GALE -> if (secondary) {
            val blastRadius = radius.takeIf(Double::isFinite)?.coerceIn(1.6, 16.0) ?: 2.3
            repeat(3) { strand ->
                repeat(5) { index ->
                    val u = (index + .5) / 5
                    val point = if (impact) galeBurstPoint(u, strand, age, blastRadius)
                        else galeRamPoint(u, strand, age).mul(scale.toFloat())
                    val spark = impact && index % 2 == 0
                    mote(if (spark) Particle.ELECTRIC_SPARK else Particle.DUST_COLOR_TRANSITION,
                        point.x.toDouble(), point.y.toDouble(), point.z.toDouble(), if (spark) null else wind)
                }
            }
        } else {
            repeat(2) { strand ->
                var start = galeFunnelPoint(0.0, strand, age, q, 0.0)
                repeat(14) { index ->
                    val end = galeFunnelPoint((index + 1) / 14.0, strand, age, q, 0.0)
                    val point = start.add(end).mul((scale * .5).toFloat())
                    mote(Particle.DUST_COLOR_TRANSITION, point.x.toDouble(), point.y.toDouble(),
                        point.z.toDouble(), wind, .009)
                    start = end
                }
            }
            val glint = staffDust(0xc8fff7, .85f)
            repeat(12) { index ->
                val u = (index % 6) / 6.0
                val angle = index / 6 * PI - age * .26 - u * 2.37
                val r = .41 + (1 - u) * 1.63
                mote(Particle.DUST, cos(angle) * r, .09 + .24 * u * u, sin(angle) * r, glint)
            }
            repeat(4) { index ->
                val angle = index * PI / 2 - age * .28
                val r = .69 + .33 * sin(age * .38 + index)
                mote(Particle.CRIT, cos(angle) * r, .17, sin(angle) * r, spread = .017, speed = .012)
            }
        }
        StaffSpell.TIDE -> if (secondary) {
            repeat(14) { index ->
                val point = tideWavePoint((index + .5) / 7 - 1.0, 4, q, age)
                mote(Particle.SPLASH, point.x.toDouble(), point.y.toDouble(), point.z.toDouble(),
                    spread = .025, speed = .018)
            }
        } else if (!impact && age < STAFF_TIDE_PRIMARY_ARRIVAL_TICK) {
            val grow = smoothTideGale(age / 4.0)
            repeat(30) { index ->
                val at = tideJetPoint(((index % 10) + .5) / 10.0, index / 10, age, q, grow).mul(scale.toFloat())
                mote(if (index % 4 == 0) Particle.BUBBLE else Particle.DUST_COLOR_TRANSITION,
                    at.x.toDouble(), at.y.toDouble(), at.z.toDouble(),
                    if (index % 4 == 0) null else water, .008)
            }
            repeat(8) { index ->
                val z = (-1.45 - index * .21) * grow * scale
                val angle = index * 1.9 + age * .24
                mote(if (index % 3 == 0) Particle.SPLASH else Particle.BUBBLE,
                    cos(angle) * (.22 + index * .015), sin(angle) * .22, z,
                    count = 1, spread = .018, speed = .012)
            }
        } else {
            val stageAge = if (impact) age else age - STAFF_TIDE_PRIMARY_ARRIVAL_TICK
            val grow = smoothTideGale(stageAge / 6.0)
            val fullRadius = radius.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(1.8, 16.0) ?: 2.3
            val r = .42 * scale + (fullRadius - .42 * scale) * grow
            val rise = smoothTideGale(stageAge / 3.0) *
                (1.0 - smoothTideGale((stageAge - 5.0) / STAFF_TIDE_PRIMARY_IMPACT_TICKS))
            repeat(24) { index ->
                val angle = index * PI * 2 / 24 + stageAge * .035
                val lobe = (cos(angle * 6.0 - stageAge * .11) + .15).coerceAtLeast(0.0).pow(2)
                val y = tideCrownDepth(index, lobe, rise, scale, wall)
                mote(Particle.SPLASH, cos(angle) * r, sin(angle) * r, y,
                    spread = .012, speed = .012 + lobe * .012)
            }
            repeat(8) { index ->
                val drop = tideRunoff(index, stageAge, wall)
                mote(Particle.FALLING_WATER, drop.x.toDouble(), drop.y.toDouble(), drop.z.toDouble(),
                    spread = .008, speed = .012)
            }
        }
        else -> Unit
    }
    return out
}

private fun tideGaleLink(
    material: Material,
    start: Vector3f,
    end: Vector3f,
    faceWidth: Float,
    thickness: Float,
    identity: String,
): StaffDisplayPart {
    val delta = Vector3f(end).sub(start)
    val length = delta.length().coerceAtLeast(.001f)
    val rotation = if (delta.lengthSquared() <= 1.0e-8f) Quaternionf()
        else Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), Vector3f(delta).normalize())
    return StaffDisplayPart(material, Vector3f(start).add(end).mul(.5f),
        Vector3f(faceWidth, thickness, length * 1.16f), rotation, identity = identity)
}

internal fun tideGaleRibbonLink(
    material: Material,
    start: Vector3f,
    end: Vector3f,
    faceWidth: Float,
    thickness: Float,
    radialNormal: Vector3f,
    identity: String,
): StaffDisplayPart {
    val delta = Vector3f(end).sub(start)
    val lengthSquared = delta.lengthSquared()
    val length = delta.length().coerceAtLeast(.001f)
    val tangent = if (lengthSquared <= 1.0e-8f) Vector3f(0f, 0f, 1f) else delta.normalize()
    var faceNormal = Vector3f(radialNormal).sub(Vector3f(tangent).mul(radialNormal.dot(tangent)))
    if (faceNormal.lengthSquared() <= 1.0e-8f) {
        val fallback = if (abs(tangent.y) < .9f) Vector3f(0f, 1f, 0f) else Vector3f(1f, 0f, 0f)
        faceNormal = fallback.sub(Vector3f(tangent).mul(fallback.dot(tangent)))
    }
    faceNormal.normalize()
    val widthAxis = Vector3f(faceNormal).cross(tangent).normalize()
    val rotation = Quaternionf().setFromNormalized(Matrix3f().set(widthAxis, faceNormal, tangent))
    return StaffDisplayPart(material, Vector3f(start).add(end).mul(.5f),
        Vector3f(faceWidth, thickness, length * 1.16f), rotation, identity = identity)
}

private fun smoothTideGale(value: Double): Double = value.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0)?.let {
    it * it * (3.0 - 2.0 * it)
} ?: 0.0

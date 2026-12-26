package ru.arc.cosmetics

import org.bukkit.Color
import org.bukkit.Particle
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Offsets relative to feet, a hook or a portal. One sample is one viewer packet. */
internal data class WardrobeEmission(
    val type: Particle,
    val x: Double,
    val y: Double,
    val z: Double,
    val dust: Particle.DustOptions? = null,
    val count: Int = 1,
    val spread: Double = 0.0,
    val speed: Double = 0.0,
    val offsetX: Double = spread,
)

/** One animation frame per three server ticks. Sample once per wearer, independently of viewer count. */
internal object WardrobeParticleGeometry {
    const val MAX_FRAME_PACKETS = 17

    private fun dust(rgb: Int, size: Float) = Particle.DustOptions(Color.fromRGB(rgb), size)
    private val pearl = dust(0xF9FCFF, 1.02f)
    private val silver = dust(0xBFDEFF, .90f)
    private val gold = dust(0xFFD34F, .91f)
    private val lime = dust(0xB9FC60, .67f)
    private val blush = dust(0xFF9EC6, .76f)
    private val blossom = dust(0xFFD4E4, .67f)
    private val ice = dust(0xAEECFF, .69f)
    private val coal = dust(0xFF6022, .72f)
    private val violet = dust(0xAD5BFF, .97f)
    private val spectrum = listOf(0xFF4659, 0xFF9A32, 0xFFEA4D, 0x51F29A, 0x4DDCFF, 0x656FFF, 0xE66BFF)
        .map { dust(it, .89f) }

    // The old fixed halo adds 1.5 to the style's -0.5 offset. Interleave its 16 stationary points.
    private val halos = mapOf("flame" to Particle.FLAME, "sneeze" to Particle.SNEEZE, "nautilus" to Particle.NAUTILUS)
        .mapValues { (_, type) ->
            List(2) { phase ->
                List(8) { i ->
                    val theta = (i * 2 + phase) * PI / 8
                    WardrobeEmission(type, .65 * cos(theta), 1.0, .65 * sin(theta))
                }
            }
        }

    /** Fixed decorations are not wearable presets. Only these exact effect/style pairs were migrated. */
    fun scene(effect: String, style: String, note: Int, frame: Int): List<WardrobeEmission> {
        val name = effect.lowercase()
        if (style == "halo") return halos[name]?.get(frame and 1).orEmpty()
        if (style != "normal") return emptyList()
        if (name == "crit") return listOf(WardrobeEmission(Particle.CRIT, .0, .0, .0, spread = .4))
        if (name != "note") return emptyList()
        val hue = when (note) {
            in 0..24 -> note
            98 -> Random.nextInt(25)
            99 -> ((24 - frame % 60 * .4).roundToInt() + 7) % 24
            else -> return emptyList()
        }
        // NOTE uses a directed packet. X encodes its colour, so sample the old .6 × 1.75 spread here.
        fun jitter() = Random.nextDouble(-1.05, 1.05)
        return listOf(WardrobeEmission(Particle.NOTE, jitter(), jitter(), jitter(),
            count = 0, speed = 1.0, offsetX = hue / 24.0))
    }

    fun ambient(id: String, frame: Int, yaw: Float, height: Double, scale: Double): List<WardrobeEmission> {
        val t = frame * PI / 16.0
        return when (id) {
            // A prone torso has no upright shoulder line. Don't put feathers through the floor.
            "arc_angel" -> if (height < scale * 1.2) emptyList() else angel(frame, yaw, height, scale)
            "arc_meadow" -> buildList {
                // Two fireflies follow different, slightly eccentric paths and pulse out of phase.
                repeat(2) { i ->
                    val theta = if (i == 0) t else PI - .75 * t
                    val radius = (.86 + .15 * sin(theta * 3)) * scale
                    val y = height * (.47 + .19 * sin(2 * theta + i))
                    val light = if (sin(3 * theta + i) > .35) gold else lime
                    add(WardrobeEmission(Particle.DUST, radius * cos(theta), y, radius * sin(theta), light))
                    if (frame % 8 == i * 4) {
                        add(WardrobeEmission(Particle.FIREFLY, radius * cos(theta), y, radius * sin(theta)))
                    }
                }
            }
            "arc_petals" -> buildList {
                // A five-lobed rosette releases a leaf from each successive crest.
                val theta = frame * PI / 10.0
                val radius = (.92 + .16 * cos(5 * theta)) * scale
                val y = height * (.55 + .22 * sin(2 * theta))
                val x = radius * cos(theta)
                val z = radius * sin(theta)
                add(WardrobeEmission(Particle.DUST, x, y, z, blush))
                if (frame % 4 == 0) {
                    repeat(5) { i ->
                        val petal = (i * .4 + .1) * PI
                        val side = .125 * cos(petal) * scale
                        add(WardrobeEmission(Particle.DUST, x - side * sin(theta), y + .125 * sin(petal) * scale,
                            z + side * cos(theta), blossom))
                    }
                    add(WardrobeEmission(Particle.CHERRY_LEAVES, x, y, z))
                }
            }
            "legacy_rain" -> listOf(WardrobeEmission(Particle.DRIPPING_WATER,
                .46 * scale * cos(3 * t), height + .51 * scale, .46 * scale * sin(3 * t)))
            "arc_raincloud" -> buildList {
                val phase = frame % 28
                val y = height + (.76 + .05 * sin(t)) * scale
                if (phase <= 22 && phase % 2 == 0) {
                    val side = if (phase % 4 == 0) -.27 else .27
                    add(WardrobeEmission(Particle.CLOUD, side * scale, y, .0, count = 2, spread = .09, speed = .003))
                }
                if (phase in 5..24) {
                    val angle = frame * 2.4
                    add(WardrobeEmission(Particle.FALLING_WATER, .48 * scale * cos(angle),
                        y - .12 * scale, .42 * scale * sin(angle), count = 2, spread = .065))
                }
            }
            "arc_rainbow" -> buildList {
                repeat(3) { i ->
                    val theta = t + i * 2.0 * PI / 3.0
                    val radius = (.74 + .1 * sin(theta * 2.0)) * scale
                    add(WardrobeEmission(Particle.DUST, radius * cos(theta), (.41 + .22 * sin(theta)) * height,
                        radius * sin(theta), spectrum[(frame / 2 + i * 2) % spectrum.size]))
                }
                add(WardrobeEmission(Particle.DUST, .42 * scale * sin(-2 * t), .10 * scale,
                    .42 * scale * cos(-2 * t), spectrum[frame % spectrum.size]))
            }
            else -> emptyList()
        }
    }

    // Always draw the primary tip and train. Interleave three sets of feather edges between them.
    private val wing = arrayOf(
        1.34 to 1.90, .49 to .61, .26 to 1.23, .42 to 1.43, .63 to 1.55, .86 to 1.62, 1.10 to 1.72,
        1.29 to 1.63, 1.14 to 1.43, .91 to 1.34, 1.13 to 1.27, .99 to 1.07,
        .75 to .99, .88 to .87, .71 to .68, .44 to .88, .61 to 1.16,
    )

    private fun angel(frame: Int, yaw: Float, height: Double, scale: Double) = buildList {
        val angle = Math.toRadians(yaw.toDouble())
        val c = cos(angle)
        val s = sin(angle)
        val beat = sin(frame * PI / 10.0)
        val fold = .28 + .16 * beat
        for ((i, point) in wing.withIndex()) {
            if (i >= 2 && (i + frame) % 3 != 0) continue
            val (span, up) = point
            val back = (.24 + span * sin(fold)) * scale
            val y = height + (up - 1.8 + .10 * span * beat) * scale
            val color = if (i == 9 || i == 12 || i >= 15) silver else pearl
            for (sign in -1..1 step 2) {
                val side = sign * span * cos(fold) * scale
                add(WardrobeEmission(Particle.DUST, c * side + s * back, y, s * side - c * back, color))
            }
        }
        repeat(3) { i ->
            val theta = (i * 2.0 / 3 + frame * .1875) * PI
            add(WardrobeEmission(Particle.DUST, .35 * cos(theta) * scale,
                height + (.32 + .035 * beat) * scale, .35 * sin(theta) * scale, gold))
        }
    }

    /** Keep the wake on the traversed segment, even when strafing or walking backwards. */
    fun steps(id: String, frame: Int, dx: Double, dy: Double, dz: Double): List<WardrobeEmission> {
        val distance = hypot(dx, dz)
        if (distance !in .08..2.5 || dy !in -0.65..0.65) return emptyList()
        return buildList {
            val n = ceil(distance / .38).toInt().coerceIn(1, 4)
            repeat(n) { i ->
                val t = (i + .5) / n
                val side = if ((frame + i) % 2 == 0) -.14 else .14
                val x = -dx * t + side * dz / distance
                val z = -dz * t - side * dx / distance
                val y = .10 - dy * t
                when (id) {
                    "arc_frost" -> {
                        add(WardrobeEmission(Particle.SNOWFLAKE, x, y + .17, z, count = 2, spread = .07, speed = .014))
                        add(WardrobeEmission(Particle.DUST, x, y, z, ice))
                    }
                    "arc_ember" -> {
                        add(WardrobeEmission(Particle.SMALL_FLAME, x, y, z, count = 2, spread = .045, speed = .022))
                        add(WardrobeEmission(Particle.DUST, x, y, z, coal))
                    }
                    "arc_rainbow" -> add(WardrobeEmission(Particle.DUST, x, y, z,
                        spectrum[Math.floorMod(frame - i, spectrum.size)]))
                }
            }
        }
    }

    /** Cast in flight, then a short crown at actual water contact. No fake bite while the bobber is resting. */
    fun cast(dx: Double, dy: Double, dz: Double, landed: Boolean): List<WardrobeEmission> {
        if (landed) return buildList {
            repeat(5) { i ->
                val theta = i * 2 * PI / 5
                add(WardrobeEmission(Particle.SPLASH, .23 * cos(theta), .08, .23 * sin(theta),
                    count = 2, spread = .04, speed = .05))
            }
        }
        return trail(Particle.SPLASH, dx, dy, dz)
    }

    fun trail(type: Particle, dx: Double, dy: Double, dz: Double): List<WardrobeEmission> {
        val distance = sqrt(dx * dx + dy * dy + dz * dz)
        if (distance !in .05..10.0) return emptyList()
        val n = ceil(distance / .45).toInt().coerceIn(1, 5)
        return List(n) { i ->
            val t = (i + .5) / n
            WardrobeEmission(type, -dx * t, -dy * t, -dz * t, speed = .012)
        }
    }

    fun deathCloud() = List(8) { i ->
        val angle = i * PI / 3.0
        WardrobeEmission(Particle.CLOUD, .43 * cos(angle), .21 + i * .19, .43 * sin(angle),
            count = 2, spread = .08, speed = .026)
    }

    fun portal(yaw: Float, arrival: Boolean) = buildList {
        val angle = Math.toRadians(yaw.toDouble())
        val c = cos(angle)
        val s = sin(angle)
        repeat(12) { i ->
            val theta = i * PI / 6
            val x = .61 * cos(theta)
            val y = 1.04 + .98 * sin(theta)
            add(WardrobeEmission(Particle.DUST, x * c, y, x * s, violet))
            if (i % 3 == 0) {
                add(WardrobeEmission(if (arrival) Particle.REVERSE_PORTAL else Particle.PORTAL,
                    x * c, y, x * s, count = 5, spread = .08, speed = .17))
            }
        }
    }
}

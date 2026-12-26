package ru.arc.aurora

import org.bukkit.Material
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The bell tightens on the upstroke. Each strand carries that stroke down to its tip. */
internal object AuroraSkyJellies : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val LINKS = 6
    private const val BELL = 10
    private const val PARTS = BELL + 5 * LINKS

    private data class Jelly(
        val x: Double, val y: Double, val z: Double, val size: Double, val drift: Double, val phase: Double,
        val glass: Material, val tissue: Material, val light: Material,
    )

    private val jellies = listOf(
        Jelly(-.985, .170, -.18, .732, .233, 2.15,
            Material.LIGHT_BLUE_STAINED_GLASS, Material.LIGHT_BLUE_WOOL, Material.SEA_LANTERN),
        Jelly(.010, .294, .175, .943, .123, .12,
            Material.PINK_STAINED_GLASS, Material.PINK_WOOL, Material.PEARLESCENT_FROGLIGHT),
        Jelly(.985, .192, -.07, .783, .221, 4.40,
            Material.PURPLE_STAINED_GLASS, Material.PURPUR_BLOCK, Material.PEARLESCENT_FROGLIGHT),
    )

    override fun partCount(shape: AuroraShape) = jellies.size * PARTS

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val jelly = jellies[index / PARTS]
        val slot = index % PARTS
        val cycle = TURN * t
        val tide = cycle + jelly.phase
        val stroke = 5 * cycle + jelly.phase
        val width = .92 - .105 * cos(stroke)
        val height = 1.0 + .145 * cos(stroke)
        val cx = jelly.x + .072 * sin(cycle - .4) + .038 * sin(2 * tide)
        val cy = jelly.y + jelly.drift * sin(tide) + .044 * sin(stroke - .28)
        val cz = jelly.z + .083 * cos(tide)
        val size = jelly.size
        fun piece(material: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
            roll: Double = 0.0, pitch: Double = 0.0) =
            storyPart(material, cx + size * x, cy + size * y, cz + size * z, size * w, size * h, size * d, roll, pitch = pitch)

        // Separate courses of glass keep the pearl visible through a single tinted front surface.
        when (slot) {
            0 -> return piece(jelly.glass, 0.0, .090 * height, 0.0, width, .180 * height, .78 * width)
            1 -> return piece(jelly.glass, 0.0, .255 * height, 0.0, .81 * width, .150 * height, .64 * width)
            2 -> return piece(jelly.glass, 0.0, .385 * height, 0.0, .51 * width, .110 * height, .44 * width)
            3 -> return piece(jelly.tissue, 0.0, .093 * height, -.036, .635 * width, .151 * height, .34 * width)
            4 -> {
                val pearl = .209 + .022 * cos(stroke - .42)
                return piece(jelly.light, 0.0, .179 * height, .077, pearl, pearl, .212, PI / 4)
            }
        }

        val strand = if (slot < BELL) slot - 5 else (slot - BELL) / LINKS
        val lane = strand - 2
        val root = -.039 + .018 * abs(lane) + .011 * cos(stroke + lane)
        val depth = .105 * cos(strand * 2.35)
        if (slot < BELL) {
            return piece(if (strand % 2 == 0) jelly.light else jelly.tissue,
                lane * .178 * width, root + .028, depth, .155 * width, .095, .261 * width, -.13 * lane)
        }

        // Sample shared joints so all six tapered links stay joined as the pulse travels.
        fun joint(u: Double): AuroraOffset {
            val lag = stroke - 1.85 * u
            val wave = 3 * cycle + jelly.phase + lane * .74 - 7.65 * u
            val x = lane * .178 * (.92 - .105 * cos(lag)) +
                u * (.083 * sin(2 * tide - 2.5 * u) + .103 * sin(wave))
            val length = 1.010 - .160 * abs(lane) + .024 * sin(2 * lane.toDouble())
            val y = root - length * u + .040 * (sin(lag - .28) - sin(stroke - .28))
            return AuroraOffset(x, y, depth + .092 * u * cos(wave))
        }
        val link = (slot - BELL) % LINKS
        val a = joint(link.toDouble() / LINKS)
        val b = joint((link + 1.0) / LINKS)
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        val flat = hypot(dx, dy)
        val ribbon = strand % 2 == 1
        val girth = (if (ribbon) .071 else .041) * (1.0 - .092 * link)
        return piece(if (ribbon && link < LINKS - 1) jelly.tissue else jelly.light,
            (a.x + b.x) * .5, (a.y + b.y) * .5, (a.z + b.z) * .5,
            girth, hypot(flat, dz) + .33 * girth, girth, atan2(-dx, dy), atan2(dz, flat))
    }
}

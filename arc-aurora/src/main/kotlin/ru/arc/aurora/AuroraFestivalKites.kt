package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The red sun kite dives through a full turn. Its two companions tack into the same gust. */
internal object AuroraFestivalKites : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val PARTS = 38

    private data class Kite(val lane: Double, val size: Double, val phase: Double,
        val silk: Material, val panel: Material)

    private val kites = listOf(
        Kite(0.0, 1.0, 0.0, Material.RED_WOOL, Material.ORANGE_CONCRETE),
        Kite(-1.01, 0.76, 1.8, Material.CYAN_CONCRETE, Material.LIGHT_BLUE_WOOL),
        Kite(1.02, 0.69, 4.3, Material.PURPLE_CONCRETE, Material.PINK_WOOL),
    )

    override fun partCount(shape: AuroraShape) = PARTS * kites.size

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val kite = kites[index / PARTS]
        val slot = index % PARTS
        val main = kite.lane == 0.0
        val wind = TURN * t + kite.phase
        val spin = if (main) TURN * storyBeat(t, 0.23, 0.73) else 0.0
        val roll = spin + 0.23 * sin(2 * wind) + 0.09 * cos(5 * wind)
        val yaw = 0.33 * sin(3 * wind) + 0.13 * cos(spin)
        val size = kite.size
        val x = kite.lane + 0.135 * sin(wind) - 0.33 * sin(spin)
        val y = if (main) 0.395 + 0.085 * sin(2 * wind) - 0.435 * (1.0 - cos(spin))
            else 0.24 + 0.235 * sin(wind) + 0.068 * cos(3 * wind)
        val z = 0.16 * sin(2 * wind) + if (main) 0.21 * cos(spin) else -0.23
        val pose = Quaternionf().rotationZ(roll.toFloat()).rotateY(yaw.toFloat()).rotateX(0.11f)

        fun paper(material: Material, px: Double, py: Double, pz: Double, width: Double, height: Double,
            angle: Double = PI / 4): AuroraMiniaturePart {
            val p = pose.transform(Vector3f(px.toFloat(), py.toFloat(), pz.toFloat())).mul(size.toFloat())
            return AuroraMiniaturePart(material, AuroraOffset(x + p.x, y + p.y, z + p.z),
                pose.rotateZ(angle.toFloat()), Vector3f(width.toFloat(), height.toFloat(), 0.018f).mul(size.toFloat()))
        }

        val side = if (slot % 2 == 0) -1.0 else 1.0
        val ink = Material.BLUE_TERRACOTTA
        val silk = Material.SNOW_BLOCK
        val angle = if (slot % 2 == 0) 0.0 else PI / 4
        when (slot) {
            0 -> return paper(ink, 0.0, 0.0, 0.0, .540, .540)
            1 -> return paper(silk, 0.0, 0.0, .016, .498, .498)
            2, 3 -> return paper(kite.silk, 0.0, side * .175, .032, .229, .229)
            4, 5 -> return paper(kite.panel, side * .175, 0.0, .032, .229, .229)
            6, 7 -> return paper(ink, side * .220, 0.0, .047, .126, .024, 0.0)
            8, 9 -> return paper(ink, 0.0, side * .246, .047, .023, .088, 0.0)
            10, 11 -> return paper(silk, side * .264, 0.0, .059, .054, .054)
            12, 13 -> return paper(ink, 0.0, 0.0, .051 + .003 * side, .236, .236, angle)
            14, 15 -> return paper(silk, 0.0, 0.0, .064 + .003 * side, .204, .204, angle)
            16, 17 -> return paper(Material.RED_CONCRETE, 0.0, 0.0, .076 + .003 * side, .145, .145, angle)
        }

        // Eight joined links, a bow on every other joint. The turn and the ripple travel down the cord.
        val tip = pose.transform(Vector3f(0f, -.374f, 0f)).mul(size.toFloat())
        var px = x + tip.x
        var py = y + tip.y
        val bow = (slot - 26) / 3
        val last = if (slot < 26) slot - 18 else bow * 2 + 1
        val length = .097 * size
        var bend = roll
        for (link in 0..last) {
            val delay = link * .007
            val turn = if (main) TURN * storyBeat(t - delay, .23, .73) else 0.0
            bend = roll - spin + turn + .46 * sin(5 * wind - .71 * link) + .21 * sin(3 * wind - .33 * link)
            val dx = length * sin(bend)
            val dy = -length * cos(bend)
            if (link == last && slot < 26) {
                return storyPart(silk, px + dx / 2, py + dy / 2, z + tip.z,
                    .016 * size, length + .004, .016 * size, bend)
            }
            px += dx
            py += dy
        }
        val loop = (slot - 26) % 3 - 1
        if (loop == 0) return storyPart(Material.YELLOW_WOOL, px, py, z + tip.z + .017 * size,
            .048 * size, .048 * size, .028 * size, bend + PI / 4)
        return storyPart(if (bow % 2 == 0) kite.silk else kite.panel,
            px + loop * .043 * size * cos(bend), py + loop * .043 * size * sin(bend), z + tip.z + .007 * size,
            .068 * size, .050 * size, .024 * size, bend + .62 * loop)
    }
}

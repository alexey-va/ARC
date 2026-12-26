package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A breeze winds a scattering of individual parachutes into a dandelion clock and blows it apart. */
internal object AuroraStarSeeds : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val SEEDS = 15
    private const val PARTS = 9

    override fun partCount(shape: AuroraShape) = SEEDS * PARTS

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val seed = index / PARTS
        val slot = index % PARTS
        val row = seed / 5
        val column = seed % 5
        val phase = TURN * t
        val lag = 0.021 * column + 0.017 * row
        val gather = storyBeat(t, 0.12 + lag, 0.39 + lag)
        val burst = storyBeat(t, 0.59 + lag, 0.81 + lag)
        val bloom = gather - burst
        val drift = phase + 2.40 * seed
        val sway = sin(2 * phase + 1.7 * seed)
        val size = (if (seed % 4 == 0) 1.18 else if (seed % 3 == 0) 0.72 else 0.94) * (1 - 0.16 * bloom)
        // The two rings spiral at different radii. All stems point away from the heart at full bloom.
        val inner = seed % 3 == 1
        val spoke = if (inner) seed / 3 else seed - (seed + 1) / 3
        val angle = TURN * spoke / (if (inner) 5 else 10) + 0.45 * row * (1 - bloom) +
            0.20 * phase + 1.6 * gather + 0.8 * burst
        val radius = if (inner) 0.27 else 0.59
        val wind = 0.12 * sin(phase) - 0.12 * sin(2 * phase)
        val x = ((column - 2) * 0.51 + 0.082 * cos(drift) + wind) * (1 - bloom) - radius * sin(angle) * bloom
        val y = ((row - 1) * 0.505 + 0.112 * sin(drift) + 0.055 * sway) * (1 - bloom) +
            radius * cos(angle) * bloom
        val z = (0.32 * cos(drift) + 0.09 * sway) * (1 - bloom) + (if (inner) 0.18 else -0.07) * bloom
        val lean = 0.32 * sway - 0.27 - 0.25 * sin(phase)
        // Finish a turn as the gust passes, so the tufts rock back upright without reversing.
        val roll = lean + (angle - lean) * gather + (TURN + lean - angle) * burst
        val pose = Quaternionf().rotateZ(roll.toFloat()).rotateX((0.27 + 0.23 * cos(drift)).toFloat())
        fun piece(material: Material, px: Double, py: Double, pz: Double,
            sx: Double, sy: Double, sz: Double, turn: Double = 0.0, pitch: Double = 0.0): AuroraMiniaturePart {
            val p = pose.transform(Vector3f(px.toFloat(), py.toFloat(), pz.toFloat())).mul(size.toFloat())
            val rotation = Quaternionf(pose).rotateZ(turn.toFloat()).rotateX(pitch.toFloat())
            return AuroraMiniaturePart(material, AuroraOffset(x + p.x, y + p.y, z + p.z), rotation,
                Vector3f(sx.toFloat(), sy.toFloat(), sz.toFloat()).mul(size.toFloat()))
        }
        if (slot == 0) return piece(Material.GOLD_BLOCK, 0.0, -0.114, 0.0, 0.043, 0.091, 0.041)
        if (slot == 1) return piece(Material.SMOOTH_SANDSTONE, 0.0, -0.014, 0.0, 0.013, 0.129, 0.013)
        if (slot == 2) return piece(Material.OCHRE_FROGLIGHT, 0.0, 0.047, 0.0, 0.043, 0.041, 0.041)
        val side = if (slot % 2 == 0) 1.0 else -1.0
        val tuft = (slot - 3) / 2
        val spread = 0.08 * sway + 0.10 * bloom
        val bend = side * (0.32 + 0.39 * tuft + spread)
        val pitch = if (tuft == 1) -0.52 else 0.19
        val reach = 0.127 + 0.012 * tuft
        val half = reach * 0.5
        val fibre = if (tuft == 1) Material.SEA_LANTERN else Material.SNOW_BLOCK
        return piece(fibre, -sin(bend) * cos(pitch) * half, 0.044 + cos(bend) * cos(pitch) * half,
            sin(pitch) * half, 0.021, reach, 0.020, bend, pitch)
    }
}

package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The camera travels alongside the train. Local Y = 0 is the running surface of both rails. */
internal object AuroraNightExpress : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val RADIUS = 0.12
    private const val REVOLUTIONS = 13
    private const val TRACK_PASSES = 3
    private const val TIES = 20
    private const val PUFFS = 6
    private const val FIRST_TIE = 9
    private const val FIRST_PUFF = FIRST_TIE + TIES
    private const val FIRST_SPARK = FIRST_PUFF + PUFFS * 2
    private const val FIRST_GLINT = FIRST_SPARK + 3
    private const val STACK = 0.876
    private const val RIM = 0.841

    private val train = buildList {
        // Footplate, cab with two lit windows and the overhanging clerestory roof.
        add(storyPart(Material.POLISHED_BLACKSTONE, 0.525, 0.200, 0.0, 1.104, 0.096, 0.282))
        add(storyPart(Material.RED_CONCRETE, 0.540, 0.253, 0.0, 1.151, 0.054, 0.397))
        add(storyPart(Material.DARK_PRISMARINE, 0.140, 0.477, 0.0, 0.324, 0.421, 0.348))
        for (x in listOf(0.068, 0.211)) {
            add(storyPart(Material.OCHRE_FROGLIGHT, x, 0.557, 0.0, 0.100, 0.154, 0.359))
        }
        add(storyPart(Material.GOLD_BLOCK, 0.138, 0.451, 0.0, 0.327, 0.021, 0.367))
        add(storyPart(Material.RED_NETHER_BRICKS, 0.145, 0.700, 0.0, 0.405, 0.052, 0.421))
        add(storyPart(Material.RED_CONCRETE, 0.145, 0.741, 0.0, 0.346, 0.034, 0.320))

        // Stepped boiler, brass hoops, steam dome and flared chimney.
        add(storyPart(Material.DARK_PRISMARINE, 0.625, 0.434, 0.0, 0.663, 0.264, 0.348))
        add(storyPart(Material.WARPED_PLANKS, 0.625, 0.445, 0.0, 0.660, 0.336, 0.245))
        for (x in listOf(0.345, 0.606, 0.816)) {
            add(storyPart(Material.GOLD_BLOCK, x, 0.445, 0.0, 0.029, 0.350, 0.356))
        }
        add(storyPart(Material.POLISHED_BLACKSTONE, 0.971, 0.435, 0.0, 0.126, 0.325, 0.349))
        add(storyPart(Material.CUT_COPPER, 0.675, 0.329, 0.190, 0.745, 0.037, 0.041))
        add(storyPart(Material.CUT_COPPER, 0.477, 0.648, 0.0, 0.140, 0.105, 0.148))
        add(storyPart(Material.GOLD_BLOCK, 0.477, 0.712, 0.0, 0.106, 0.032, 0.111))
        add(storyPart(Material.POLISHED_BLACKSTONE, STACK, 0.693, 0.0, 0.115, 0.203, 0.132))
        add(storyPart(Material.GOLD_BLOCK, STACK, 0.757, 0.0, 0.137, 0.037, 0.153))
        add(storyPart(Material.POLISHED_BLACKSTONE, STACK, 0.804, 0.0, 0.198, 0.074, 0.214))

        // Lamp housing and lens project beyond the smokebox. Raked pilot clears the front truck.
        add(storyPart(Material.GOLD_BLOCK, 1.053, 0.479, 0.0, 0.090, 0.182, 0.189))
        add(storyPart(Material.OCHRE_FROGLIGHT, 1.116, 0.479, 0.0, 0.067, 0.133, 0.145))
        add(storyPart(Material.RED_CONCRETE, 1.118, 0.159, 0.0, 0.073, 0.225, 0.358, 0.53))
        add(storyPart(Material.CUT_COPPER, 1.177, 0.061, 0.0, 0.104, 0.045, 0.402))
        add(storyPart(Material.POLISHED_BLACKSTONE, 0.925, 0.080, 0.0, 0.165, 0.160, 0.340))
        add(storyPart(Material.CUT_COPPER, 0.925, 0.080, 0.172, 0.098, 0.098, 0.025, PI / 4))

        // Three stepped driving wheels. The pins and coupling rod are animated together below.
        repeat(3) { axle ->
            val x = axleX(axle)
            add(storyPart(Material.POLISHED_DEEPSLATE, x, RADIUS, 0.0, 0.240, 0.152, 0.342))
            add(storyPart(Material.POLISHED_DEEPSLATE, x, RADIUS, 0.0, 0.152, 0.240, 0.343))
            add(storyPart(Material.RED_CONCRETE, x, RADIUS, 0.174, 0.204, 0.120, 0.024))
            add(storyPart(Material.RED_CONCRETE, x, RADIUS, 0.175, 0.120, 0.204, 0.024))
            add(storyPart(Material.GOLD_BLOCK, x, RADIUS, 0.194, 0.060, 0.060, 0.025, PI / 4))
        }

        repeat(2) { car ->
            val x = -0.351 - 0.610 * car
            add(storyPart(Material.POLISHED_BLACKSTONE, x + 0.030, 0.164, 0.0, 0.622, 0.094, 0.273))
            add(storyPart(Material.RED_NETHER_BRICKS, x, 0.356, 0.0, 0.558, 0.326, 0.326))
            add(storyPart(Material.RED_CONCRETE, x, 0.252, 0.0, 0.555, 0.110, 0.335))
            add(storyPart(Material.GOLD_BLOCK, x, 0.317, 0.0, 0.564, 0.022, 0.343))
            repeat(4) { window ->
                val glass = if (window == car + 1) Material.SHROOMLIGHT else Material.OCHRE_FROGLIGHT
                add(storyPart(glass, x + (window - 1.5) * 0.129, 0.412, 0.0, 0.094, 0.129, 0.337))
            }
            add(storyPart(Material.DARK_PRISMARINE, x, 0.530, 0.0, 0.586, 0.057, 0.378))
            add(storyPart(Material.WARPED_PLANKS, x, 0.573, 0.0, 0.528, 0.041, 0.260))
            for (dx in listOf(-0.175, 0.175)) {
                add(storyPart(Material.POLISHED_BLACKSTONE, x + dx, 0.079, 0.0, 0.158, 0.158, 0.336))
                add(storyPart(Material.CUT_COPPER, x + dx, 0.079, 0.172, 0.093, 0.093, 0.024, PI / 4))
            }
        }
        add(storyPart(Material.REDSTONE_BLOCK, -1.243, 0.263, 0.140, 0.051, 0.077, 0.070))
        for (z in listOf(-0.145, 0.145)) {
            add(storyPart(Material.IRON_BLOCK, 0.028, -0.017, z, 2.797, 0.034, 0.040))
        }
    }

    private fun axleX(axle: Int) = 0.124 + 0.265 * axle

    override fun partCount(shape: AuroraShape) = train.size + FIRST_GLINT + 4

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        // Both ends of the public loop are on the approach. The off-camera return is at zero scale.
        val p = (t + 0.1875) % 1.0
        val approach = storyBeat(p, 0.018, 0.321)
        val depart = storyBeat(p, 0.686, 0.982)
        val size = (approach - depart) * 0.933
        val x = 1.27 * (approach + depart - 1.0) + 0.155 * (p - 0.5)
        val y = -0.464 * size + 0.072 * sin(TURN * (p - 0.23)) + 0.19 * (depart + approach - 1.0)
        val slot = index - train.size
        if (slot >= FIRST_GLINT) {
            // Paired glints bridge the disappearing train and the next distant headlamp.
            val left = slot - FIRST_GLINT < 2
            val life = (p + if (left) 0.074 else 0.145) % 1.0
            val glow = storyBeat(life, 0.0, 0.066) * (1.0 - storyBeat(life, 0.082, 0.154))
            return storyPart(Material.OCHRE_FROGLIGHT, if (left) -1.34 else 1.34, if (left) -0.26 else 0.12,
                -0.33, 0.143 * glow, 0.022 * glow, 0.023 * glow, (slot % 2) * PI / 2)
        }
        val local = when {
            slot < 0 -> train[index]
            slot < FIRST_TIE -> machinery(slot, p)
            slot < FIRST_PUFF -> sleeper(slot - FIRST_TIE, p)
            slot < FIRST_SPARK -> steam(slot - FIRST_PUFF, p)
            else -> spark(slot - FIRST_SPARK, p)
        }
        val course = Quaternionf().rotateZ((0.057 + 0.060 * cos(TURN * p)).toFloat())
            .rotateY((-0.30 - 0.085 * sin(TURN * p)).toFloat()).rotateX(0.18f)
        val c = local.center
        val point = course.transform(Vector3f(c.x.toFloat(), c.y.toFloat(), c.z.toFloat())).mul(size.toFloat())
        return AuroraMiniaturePart(local.material, AuroraOffset(x + point.x, y + point.y, point.z - 0.33 + 0.37 * size),
            course.mul(local.rotation), Vector3f(local.scale).mul(size.toFloat()))
    }

    private fun machinery(slot: Int, p: Double): AuroraMiniaturePart {
        val angle = -REVOLUTIONS * TURN * p
        val dx = 0.068 * cos(angle)
        val dy = 0.068 * sin(angle)
        return when (slot) {
            in 0..2 -> storyPart(Material.CUT_COPPER, axleX(slot), RADIUS, 0.189, 0.180, 0.028, 0.008, angle)
            in 3..5 -> storyPart(Material.GOLD_BLOCK, axleX(slot - 3) + dx, RADIUS + dy, 0.231,
                0.044, 0.044, 0.034, angle)
            6 -> storyPart(Material.IRON_BLOCK, axleX(1) + dx, RADIUS + dy, 0.213, 0.552, 0.031, 0.019)
            else -> {
                val flare = 0.80 + 0.20 * cos(3 * TURN * p)
                storyPart(Material.WHITE_CONCRETE, 1.162, 0.479, 0.088,
                    (if (slot == 7) 0.335 else 0.235) * flare, 0.023, 0.026, if (slot == 7) 0.0 else PI / 2)
            }
        }
    }

    private fun sleeper(index: Int, p: Double): AuroraMiniaturePart {
        // Match ground speed to the driving wheels. Leave seven hidden ticks for a return across the scene.
        val phase = (TRACK_PASSES * p + index.toDouble() / TIES) % 1.0
        val x = (0.50 - phase) * REVOLUTIONS * TURN * RADIUS / TRACK_PASSES
        val form = storyBeat(phase, 0.052, 0.113)
        val shed = storyBeat(phase, 0.863, 0.937)
        val timber = form * (1.0 - shed)
        val visible = storyBeat(phase, 0.031, 0.066) * (1.0 - storyBeat(phase, 0.926, 0.960))
        val side = if (index % 2 == 0) 1.0 else -1.0
        return storyPart(Material.GOLD_BLOCK, x, -0.053 - 0.13 * (1.0 - form) - 0.18 * shed,
            side * (0.09 * (1.0 - form) + 0.18 * shed), 0.055 * visible, 0.039 * visible,
            (0.045 + 0.399 * timber) * visible, side * (1.0 - timber) * 1.72, pitch = (1.0 - timber) * 0.9)
    }

    private fun spark(index: Int, p: Double): AuroraMiniaturePart {
        val age = (6.0 * p + index / 3.0) % 1.0
        val s = 0.042 * storyBeat(age, 0.06, 0.17) * (1.0 - storyBeat(age, 0.57, 0.90))
        return storyPart(if (index == 1) Material.OCHRE_FROGLIGHT else Material.GOLD_BLOCK,
            -1.237 - (0.247 + index * 0.066) * age, -0.073 + 0.061 * age - (0.22 + 0.12 * index) * age * age,
            0.090 * (index - 1) + 0.123 * age, s, s * 1.58, s, TURN * age)
    }

    private fun steam(index: Int, p: Double): AuroraMiniaturePart {
        val puff = index / 2
        val age = (4.0 * p + puff.toDouble() / PUFFS) % 1.0
        val curl = sin(TURN * age + 2.4 * puff)
        val lobe = index % 2 == 1
        val radius = (0.077 + 0.193 * age) * storyBeat(age, 0.028, 0.115) * (1.0 - storyBeat(age, 0.685, 0.930))
        val x = STACK - age * (0.60 + 1.48 * age)
        val y = RIM + 0.069 + 0.300 * (1.0 - (1.0 - age) * (1.0 - age)) + 0.046 * age * curl
        return storyPart(if (lobe) Material.LIGHT_GRAY_WOOL else Material.WHITE_WOOL,
            x + if (lobe) 0.64 * radius else 0.0, y - if (lobe) 0.19 * radius else 0.0,
            0.057 * age * curl - if (lobe) 0.058 else 0.0, radius * (if (lobe) 0.71 else 1.1),
            radius * 0.86, radius * 0.93, age * 1.77 + puff * 2.0, pitch = 0.32 + curl * 0.27)
    }
}

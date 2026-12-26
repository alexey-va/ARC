package ru.arc.aurora

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Four independent solar yokes turn about the truss. The orbiter docks by its dorsal hatch. */
internal object AuroraOrbitalStation : AuroraStoryParts {
    private const val TURN = 2.0 * PI
    private const val BEACONS = 3
    private const val ENGINES = 2
    private val masts = listOf(-1.194, -0.793, 0.793, 1.194)

    private val station = buildList {
        // Open truss, four bearings and the two laboratory modules.
        for (side in listOf(-1.0, 1.0)) {
            add(storyPart(Material.IRON_BLOCK, 0.0, side * 0.038, -0.018, 2.785, 0.025, 0.074))
            for (i in 0..1) {
                add(storyPart(Material.SMOOTH_STONE, side * (0.903 + 0.181 * i), 0.0, -0.015,
                    0.205, 0.023, 0.050, side * (if (i == 0) 0.40 else -0.40)))
            }
            add(storyPart(Material.POLISHED_DEEPSLATE, side * 1.376, 0.0, -0.015, 0.061, 0.118, 0.104))
            add(storyPart(Material.SMOOTH_QUARTZ, side * 0.365, 0.0, 0.026, 0.400, 0.180, 0.236))
            add(storyPart(Material.IRON_BLOCK, side * 0.364, 0.0, 0.025, 0.388, 0.233, 0.156))
            add(storyPart(Material.CUT_COPPER, side * 0.537, 0.0, 0.028, 0.038, 0.246, 0.248))
            add(storyPart(Material.POLISHED_DEEPSLATE, side * 0.590, 0.0, 0.019, 0.071, 0.155, 0.173))
            add(storyPart(Material.BLUE_TERRACOTTA, side * 0.362, 0.0, 0.148, 0.266, 0.095, 0.024))
            for (window in 0..2) {
                add(storyPart(Material.SEA_LANTERN, side * (0.280 + 0.081 * window), 0.0, 0.161,
                    0.052, 0.053, 0.017))
            }
        }
        for (x in masts) {
            add(storyPart(Material.GOLD_BLOCK, x, 0.0, -0.013, 0.101, 0.199, 0.087))
            add(storyPart(Material.POLISHED_DEEPSLATE, x, 0.0, 0.0, 0.139, 0.127, 0.126, PI / 4))
            add(storyPart(Material.GOLD_BLOCK, x, 0.0, 0.068, 0.059, 0.059, 0.026))
        }

        // Axial pressure vessel with a forward observation cupola and a downward-facing docking collar.
        add(storyPart(Material.IRON_BLOCK, 0.0, 0.050, 0.039, 0.336, 0.562, 0.213))
        add(storyPart(Material.SMOOTH_QUARTZ, 0.0, 0.048, 0.045, 0.239, 0.557, 0.315))
        add(storyPart(Material.POLISHED_DEEPSLATE, 0.0, 0.168, 0.042, 0.345, 0.056, 0.332))
        add(storyPart(Material.GOLD_BLOCK, 0.0, 0.215, 0.042, 0.338, 0.037, 0.323))
        add(storyPart(Material.IRON_BLOCK, 0.0, 0.362, 0.038, 0.219, 0.080, 0.208))
        add(storyPart(Material.DARK_PRISMARINE, 0.0, 0.414, 0.038, 0.136, 0.039, 0.128))
        add(storyPart(Material.IRON_BLOCK, 0.0, 0.503, 0.038, 0.024, 0.162, 0.025))
        add(storyPart(Material.POLISHED_DEEPSLATE, 0.0, -0.003, 0.204, 0.240, 0.240, 0.068, PI / 4))
        add(storyPart(Material.SMOOTH_QUARTZ, 0.0, -0.003, 0.245, 0.218, 0.216, 0.048))
        add(storyPart(Material.CYAN_CONCRETE, 0.0, -0.003, 0.279, 0.159, 0.159, 0.043, PI / 4))
        add(storyPart(Material.SEA_LANTERN, 0.0, -0.003, 0.306, 0.115, 0.115, 0.036))
        add(storyPart(Material.CUT_COPPER, 0.0, -0.226, 0.068, 0.277, 0.051, 0.273))
        add(storyPart(Material.IRON_BLOCK, 0.0, -0.268, 0.082, 0.160, 0.058, 0.160))
        add(storyPart(Material.POLISHED_DEEPSLATE, 0.0, -0.304, 0.082, 0.203, 0.032, 0.203))

        // Offset high-gain antenna with a stepped reflector and a gold feed horn.
        add(storyPart(Material.IRON_BLOCK, -0.362, 0.192, 0.030, 0.046, 0.204, 0.051, 0.32))
        add(storyPart(Material.LIGHT_GRAY_CONCRETE, -0.400, 0.306, 0.030, 0.180, 0.066, 0.166, 0.53))
        add(storyPart(Material.SMOOTH_QUARTZ, -0.426, 0.351, 0.030, 0.226, 0.046, 0.250, 0.53))
        add(storyPart(Material.SMOOTH_QUARTZ, -0.566, 0.287, 0.030, 0.108, 0.044, 0.164, -0.085))
        add(storyPart(Material.SMOOTH_QUARTZ, -0.302, 0.442, 0.030, 0.108, 0.044, 0.164, 1.145))
        add(storyPart(Material.POLISHED_DEEPSLATE, -0.464, 0.417, 0.030, 0.022, 0.117, 0.022, 0.53))
        add(storyPart(Material.GOLD_BLOCK, -0.496, 0.472, 0.030, 0.051, 0.052, 0.047, 0.53))
    }

    // One two-sided blanket pair. Raised bus bars divide each cobalt sheet into six cells.
    private val panels = buildList {
        for (side in listOf(-1.0, 1.0)) {
            add(storyPart(Material.GOLD_BLOCK, 0.0, side * 0.311, 0.0, 0.334, 0.452, 0.023))
            add(storyPart(Material.LAPIS_BLOCK, 0.0, side * 0.311, 0.0, 0.303, 0.419, 0.032))
            add(storyPart(Material.IRON_BLOCK, 0.0, side * 0.311, 0.0, 0.014, 0.422, 0.039))
            for (y in listOf(0.240, 0.382)) {
                add(storyPart(Material.LIGHT_BLUE_CONCRETE, 0.0, side * y, 0.0, 0.306, 0.014, 0.036))
            }
        }
    }

    private val shuttle = buildList {
        add(storyPart(Material.SNOW_BLOCK, 0.0, 0.0, 0.0, 0.402, 0.112, 0.122))
        add(storyPart(Material.POLISHED_BLACKSTONE, 0.013, -0.057, 0.0, 0.413, 0.025, 0.125))
        add(storyPart(Material.SMOOTH_QUARTZ, 0.212, -0.017, 0.0, 0.085, 0.084, 0.101, -0.16))
        add(storyPart(Material.BLACK_CONCRETE, 0.260, -0.033, 0.0, 0.043, 0.054, 0.079, -0.27))
        add(storyPart(Material.BLACK_CONCRETE, 0.159, 0.048, 0.0, 0.105, 0.054, 0.128, -0.26))
        add(storyPart(Material.LIGHT_BLUE_CONCRETE, 0.169, 0.054, 0.0, 0.061, 0.028, 0.135, -0.26))
        add(storyPart(Material.IRON_BLOCK, 0.0, 0.067, 0.0, 0.115, 0.040, 0.102))
        add(storyPart(Material.SNOW_BLOCK, -0.188, 0.091, 0.0, 0.067, 0.175, 0.032, 0.44))
        add(storyPart(Material.RED_CONCRETE, -0.221, 0.161, 0.0, 0.075, 0.037, 0.037, 0.44))
        for (side in listOf(-1.0, 1.0)) {
            add(storyPart(Material.SMOOTH_QUARTZ, -0.065, -0.022, side * 0.111, 0.225, 0.044, 0.119))
            add(storyPart(Material.SNOW_BLOCK, -0.065, -0.019, side * 0.142, 0.318, 0.041, 0.082,
                yaw = side * 0.68))
            add(storyPart(Material.BLACK_CONCRETE, -0.172, -0.023, side * 0.215, 0.071, 0.039, 0.076))
            add(storyPart(Material.POLISHED_DEEPSLATE, -0.220, -0.003, side * 0.044, 0.065, 0.066, 0.069))
        }
    }

    private val firstBeacon = station.size + masts.size * panels.size
    private val firstShuttle = firstBeacon + BEACONS

    override fun partCount(shape: AuroraShape) = firstShuttle + shuttle.size + ENGINES

    override fun part(shape: AuroraShape, index: Int, t: Double): AuroraMiniaturePart {
        val phase = TURN * t
        val local = when {
            index < station.size -> station[index]
            index < firstBeacon -> {
                val slot = index - station.size
                val mast = slot / panels.size
                val tilt = 0.11 + 0.77 * sin(phase - mast * 0.69)
                mounted(panels[slot % panels.size], Quaternionf().rotationX(tilt.toFloat()), masts[mast], 0.0, -0.013)
            }
            index < firstShuttle -> beacon(index - firstBeacon, t)
            else -> fly(index - firstShuttle, t)
        }
        val bank = Quaternionf().rotationZ((0.055 + 0.112 * cos(phase + 0.44)).toFloat())
            .rotateY((0.136 * sin(phase - 0.87)).toFloat()).rotateX(-0.104f)
        return mounted(local, bank, 0.083 * sin(phase), 0.111 + 0.030 * sin(phase + 0.7), -0.036)
    }

    private fun beacon(slot: Int, t: Double): AuroraMiniaturePart {
        val beat = (t * 8 + slot / 3.0) % 1.0
        val light = 0.030 + 0.061 * (storyBeat(beat, 0.0, 0.10) - storyBeat(beat, 0.16, 0.37))
        return when (slot) {
            0 -> storyPart(Material.REDSTONE_BLOCK, -1.414, 0.0, 0.0, light, light, light)
            1 -> storyPart(Material.EMERALD_BLOCK, 1.414, 0.0, 0.0, light, light, light)
            else -> storyPart(Material.OCHRE_FROGLIGHT, 0.0, 0.594, 0.038, light, light, light)
        }
    }

    private fun fly(slot: Int, t: Double): AuroraMiniaturePart {
        // Clear the collar vertically before thrust, bank through a low flyby, then rise into the same socket.
        val free = storyBeat(t, 0.063, 0.223) - storyBeat(t, 0.779, 0.939)
        val orbit = TURN * storyBeat(t, 0.156, 0.844)
        val turn = sin(orbit)
        val face = Quaternionf().rotationY((-orbit + 0.31 * sin(2 * orbit)).toFloat())
            .rotateZ((-0.108 * turn).toFloat()).rotateX((free * (0.54 + 0.19 * turn)).toFloat())
        val local = if (slot < shuttle.size) shuttle[slot] else {
            val burn = storyBeat(t, 0.151, 0.243) - storyBeat(t, 0.722, 0.813)
            val length = (0.098 + 0.030 * sin(TURN * 17 * t)) * burn
            val side = if (slot == shuttle.size) -1.0 else 1.0
            storyPart(Material.OCHRE_FROGLIGHT, -0.252 - length / 2, -0.003, side * 0.044,
                length, 0.041 * burn, 0.043 * burn)
        }
        return mounted(local, face, 0.868 * turn, -0.407 - 0.333 * free - 0.038 * turn * turn,
            0.082 + 0.121 * (1.0 - cos(orbit)))
    }

    private fun mounted(part: AuroraMiniaturePart, rotation: Quaternionf, x: Double, y: Double, z: Double): AuroraMiniaturePart {
        val c = part.center
        val p = rotation.transform(Vector3f(c.x.toFloat(), c.y.toFloat(), c.z.toFloat()))
        return AuroraMiniaturePart(part.material, AuroraOffset(x + p.x, y + p.y, z + p.z),
            rotation.mul(part.rotation), Vector3f(part.scale))
    }
}

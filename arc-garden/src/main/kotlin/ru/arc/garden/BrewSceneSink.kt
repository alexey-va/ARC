package ru.arc.garden

import org.bukkit.Material
import org.joml.Quaternionf
import kotlin.math.atan2
import kotlin.math.hypot

private const val WATER_LEVEL = 1.218f
private const val SPOUT_X = .105f
private const val SPOUT_Y = 1.47f
private const val SPOUT_Z = .09f

internal fun BrewSceneBuilder.sink() {
    // The porcelain lip projects past the base, but stays inside its own counter even at a corner.
    val porcelain = Material.SMOOTH_QUARTZ
    block("sink-base", porcelain, 0f, 1.126f, .046f, .837f, .092f, .81f)
    block("sink-deck", porcelain, 0f, 1.219f, -.287f, .914f, .094f, .226f)
    block("sink-apron", porcelain, 0f, 1.219f, .442f, .914f, .094f, .094f)
    for (side in intArrayOf(-1, 1)) {
        block("sink-edge-$side", porcelain, side * .407f, 1.219f, .1105f, .1f, .094f, .569f)
    }
    block("sink-water", Material.BLUE_ICE, 0f, WATER_LEVEL - .023f, .1105f, .714f, .046f, .569f, style = LIT)
    block("sink-soap-dish", Material.WARPED_PLANKS, .342f, 1.282f, -.291f, .208f, .032f, .145f)
    block("sink-soap", Material.PINK_CONCRETE, .342f, 1.325f, -.291f, .155f, .054f, .102f,
        Quaternionf().rotateY(.12f))

    // Two short levers leave room for the arch to turn out towards the centre of the water.
    val z = -.276f
    block("sink-mixer", Material.COPPER_BLOCK, -.104f, 1.278f, z, .638f, .024f, .098f)
    for (side in intArrayOf(-1, 1)) {
        val x = -.104f + side * .272f
        block("sink-valve-$side", Material.GOLD_BLOCK, x, 1.311f, z, .069f, .09f, .069f)
        block("sink-tap-$side", if (side < 0) Material.RED_CONCRETE else Material.CYAN_CONCRETE,
            x, 1.365f, z, .138f, .044f, .067f)
    }
    val x = -.219f
    val dx = SPOUT_X - x
    val dz = SPOUT_Z - z
    val yaw = atan2(dx, dz)
    val length = hypot(dx, dz)
    block("sink-flange", Material.GOLD_BLOCK, x, 1.295f, z, .147f, .058f, .147f)
    block("sink-stem", Material.COPPER_BLOCK, x, 1.467f, z, .081f, .296f, .081f, Quaternionf().rotateY(yaw))
    fun bend(key: String, from: Float, y0: Float, to: Float, y1: Float) {
        val mid = (from + to) / 2f
        val run = (to - from) * length
        // Vary the width slightly so the overlapping elbows have no coincident outer faces.
        val width = if (y0 == y1) .078f else .08f
        block("sink-$key", Material.COPPER_BLOCK, x + mid * dx, (y0 + y1) / 2, z + mid * dz,
            width, hypot(run, y1 - y0) + .036f, .08f, Quaternionf().rotateY(yaw).rotateX(atan2(run, y1 - y0)))
    }
    bend("rise", 0f, 1.6f, .23f, 1.717f)
    bend("bridge", .23f, 1.717f, .77f, 1.717f)
    bend("fall", .77f, 1.717f, 1f, 1.6f)
    block("sink-spout", Material.COPPER_BLOCK, SPOUT_X, 1.566f, SPOUT_Z, .081f, .098f, .081f, Quaternionf().rotateY(yaw))
    block("sink-aerator", Material.GOLD_BLOCK, SPOUT_X, SPOUT_Y + .03f, SPOUT_Z, .119f, .06f, .119f)
}

/** A single transient part, present only for the lifetime of the player's rinse. */
internal fun BrewSceneBuilder.sinkFlow() {
    block("sink-stream", Material.LIGHT_BLUE_CONCRETE, SPOUT_X, (SPOUT_Y + WATER_LEVEL) / 2, SPOUT_Z,
        .043f, SPOUT_Y - WATER_LEVEL, .043f, style = LIT)
}

package ru.arc.weaving

import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.block.BlockFace
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Centred on the bottom face of the placed block. +X is the weaver's right, +Z faces them. */
internal data class LoomDisplayPart(
    val key: String, val material: Material,
    val x: Float, val y: Float, val z: Float,
    val width: Float, val height: Float, val depth: Float,
    val tilt: Float = 0f, val lit: Boolean = false, val ticks: Int = 0,
) {
    fun transform(facing: BlockFace): Transformation {
        val yaw = Quaternionf().rotationY(atan2(facing.modX.toFloat(), facing.modZ.toFloat()))
        val center = yaw.transform(Vector3f(x, y, z))
        val rotation = yaw.rotateX(tilt)
        val scale = Vector3f(width, height, depth)
        val corner = rotation.transform(Vector3f(scale).mul(-.5f)).add(center)
        return Transformation(corner, rotation, scale, Quaternionf())
    }
}

internal object LoomDisplayModel {
    private const val SLOPE = .16f
    private const val TRAVEL = 1.86f
    private const val AXLE = .795f
    private val tilt = -atan(SLOPE)
    private fun warpZ(y: Float) = .135f + (.80f - y) * SLOPE

    private fun position(t: Double) = (t.toFloat() - .5f) * TRAVEL

    val frame = buildList {
        for (side in listOf(-1, 1)) {
            val x = side * 1.25f
            add(LoomDisplayPart("foot$side", DARK_OAK_PLANKS, x, .085f, 0f, .40f, .17f, .94f))
            add(LoomDisplayPart("post$side", STRIPPED_SPRUCE_LOG, x, 1.01f, -.012f, .245f, 1.74f, .355f))
            add(LoomDisplayPart("brace$side", STRIPPED_DARK_OAK_LOG, x, .39f, .255f, .155f, .63f, .135f, -.48f))
            add(LoomDisplayPart("cap$side", DARK_OAK_PLANKS, x, 1.905f, -.012f, .34f, .155f, .46f))
            add(LoomDisplayPart("pin$side", COPPER_BLOCK, x, 1.766f, .177f, .12f, .12f, .07f))
            add(LoomDisplayPart("collar$side", CUT_COPPER, side * 1.018f, 1.78f, warpZ(1.78f), .075f, .205f, .205f))
            add(LoomDisplayPart("bearing$side", CUT_COPPER, side * 1.019f, AXLE, warpZ(AXLE), .076f, .183f, .201f))
        }
        add(LoomDisplayPart("sill", SPRUCE_PLANKS, 0f, .60f, .062f, 2.77f, .20f, .48f))
        add(LoomDisplayPart("plate", DARK_OAK_PLANKS, 0f, .605f, .308f, .43f, .177f, .09f))
        add(LoomDisplayPart("pedal", GOLD_BLOCK, 0f, .605f, .382f, .22f, .105f, .09f))
        add(LoomDisplayPart("warp-beam", STRIPPED_OAK_LOG, 0f, 1.78f, warpZ(1.78f), 2.90f, .135f, .135f))
        add(LoomDisplayPart("spool", WHITE_WOOL, 0f, 1.78f, warpZ(1.78f), 2f, .164f, .164f))
        add(LoomDisplayPart("cloth-beam", STRIPPED_OAK_LOG, 0f, AXLE, warpZ(AXLE), 2.855f, .141f, .141f))
        for (i in -7..7) {
            add(LoomDisplayPart("warp$i", WHITE_WOOL, i * .135f, 1.29f, warpZ(1.29f), .028f, 1f, .025f, tilt))
        }
    }

    fun moving(color: DyeColor?, progress: Int, shuttle: Double, target: Double, radius: Double) = buildList {
        val yarn = if (color == null) WHITE_WOOL else valueOf("${color.name}_WOOL")
        val row = .94f + .123f * progress
        val z = warpZ(row)
        if (color != null) {
            // Start the cloth inside the beam so even the first pick unfurls with the reed.
            val height = if (progress == 0) .06f else row - AXLE
            val y = AXLE + height / 2
            val length = hypot(height, height * SLOPE)
            add(LoomDisplayPart("cloth", yarn, 0f, y, warpZ(y) + .018f, 1.963f, length, .044f, tilt, ticks = 2))
            for (side in listOf(-1, 1)) {
                add(LoomDisplayPart("selvage$side", WHITE_WOOL, side * .923f, y, warpZ(y) + .042f, .03f, length - .004f, .009f, tilt, ticks = 2))
            }
            if (progress > 0) add(LoomDisplayPart("roll", yarn, 0f, AXLE, warpZ(AXLE), 1.97f, .161f, .165f))
        }
        // Turn the winding handle about the cloth beam only when a row is taken up or undone.
        val windTicks = if (color == null) 0 else 3
        val angle = -.78f + .56f * progress
        val dy = -.24f * cos(angle)
        val dz = -.24f * sin(angle)
        add(LoomDisplayPart("crank", CUT_COPPER, 1.413f, AXLE + dy / 2, warpZ(AXLE) + dz / 2, .058f, .304f, .078f, angle, ticks = windTicks))
        add(LoomDisplayPart("grip", STRIPPED_OAK_LOG, 1.45f, AXLE + dy, warpZ(AXLE) + dz, .092f, .084f, .091f, ticks = windTicks))
        add(LoomDisplayPart("rail", DARK_OAK_PLANKS, 0f, row, z + .143f, 2.69f, .10f, .21f, ticks = 2))
        if (color != null && progress < Weaving.GOAL) {
            add(LoomDisplayPart("target", LIME_CONCRETE, position(target),
                row, z + .251f, radius.toFloat() * 2 * TRAVEL, .075f, .012f, lit = true, ticks = 2))
        }
        val x = if (color == null) -.83f else position(shuttle)
        add(LoomDisplayPart("shuttle", STRIPPED_OAK_LOG, x, row + .082f, z + .188f, .375f, .067f, .123f, ticks = 2))
        add(LoomDisplayPart("bobbin", yarn, x, row + .118f, z + .19f, .167f, .105f, .142f, ticks = 2))
        add(LoomDisplayPart("needle", GOLD_BLOCK, x, row + .061f, z + .274f, .043f, .12f, .03f, lit = true, ticks = 2))
    }
}

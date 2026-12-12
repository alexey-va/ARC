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
    val tilt: Float = 0f, val lit: Boolean = false, val ticks: Int = 0, val roll: Float = 0f,
) {
    fun transform(facing: BlockFace): Transformation {
        val yaw = Quaternionf().rotationY(atan2(facing.modX.toFloat(), facing.modZ.toFloat()))
        val center = yaw.transform(Vector3f(x, y, z))
        val rotation = yaw.rotateX(tilt).rotateZ(roll)
        val scale = Vector3f(width, height, depth)
        val corner = rotation.transform(Vector3f(scale).mul(-.5f)).add(center)
        return Transformation(corner, rotation, scale, Quaternionf())
    }
}

/** The warp, cloth edges, shuttle rail and target use the very same inclined plane. */
private class LoomBed(
    val width: Float, val axle: Float, val front: Float, val slope: Float, val top: Float,
    val rail: Float, val travel: Float, val start: Float, val end: Float,
) {
    val tilt = -atan(slope)
    fun z(y: Float) = front + (axle - y) * slope
    fun position(t: Double) = (t.toFloat() - .5f) * travel
}

internal class LoomDisplayModel(val type: LoomType) {
    private val bed = when (type) {
        LoomType.TABLE -> LoomBed(.625f, .737f, .115f, .50f, 1.396f, .90f, .544f, .851f, 1.237f)
        LoomType.HOME -> LoomBed(1.963f, .795f, .1358f, .16f, 1.78f, 2.69f, 1.86f, .94f, 1.555f)
        LoomType.BROAD -> LoomBed(3.54f, .829f, .165f, 1.02f, 2.14f, 4.43f, 3.38f, 1f, 1.58f)
        LoomType.JACQUARD -> LoomBed(3.93f, .852f, .102f, .324f, 2.28f, 4.48f, 3.74f, 1.045f, 1.78f)
    }
    private val small = type == LoomType.TABLE
    private val axleSize = if (small) .113f else .141f

    val frame = buildList {
        when (type) {
            LoomType.TABLE -> table()
            LoomType.HOME -> home()
            LoomType.BROAD -> broad()
            LoomType.JACQUARD -> jacquard()
        }
        // ItemsAdder uses an opaque block. Its feet leave the culled top face of the floor exposed.
        add(LoomDisplayPart("plinth-base", DARK_OAK_PLANKS, 0f, .0125f, 0f, 1f, .025f, 1f))
        add(LoomDisplayPart("plate", DARK_OAK_PLANKS, 0f, .605f, .308f, .43f, .177f, .09f))
        add(LoomDisplayPart("pedal", GOLD_BLOCK, 0f, .605f, .382f, .22f, .105f, .09f))
        val axleWidth = when (type) {
            LoomType.TABLE -> .956f
            LoomType.HOME -> 2.855f
            LoomType.BROAD -> 4.75f
            LoomType.JACQUARD -> 4.68f
        }
        add(LoomDisplayPart("cloth-beam", STRIPPED_OAK_LOG, 0f, bed.axle, bed.front, axleWidth, axleSize, axleSize))
        val count = if (small) 9 else if (type == LoomType.HOME) 15 else 19
        val y = (bed.axle + bed.top) / 2
        val length = hypot(bed.top - bed.axle, bed.front - bed.z(bed.top))
        val gauge = if (small) .019f else if (type == LoomType.HOME) .028f else .044f
        for (i in 0 until count) {
            val x = (i.toFloat() / (count - 1) - .5f) * (bed.width - .073f)
            add(LoomDisplayPart("warp$i", WHITE_WOOL, x, y, bed.z(y), gauge, length, .025f, bed.tilt))
        }
    }

    private fun MutableList<LoomDisplayPart>.home() {
        for (side in listOf(-1, 1)) {
            val x = side * 1.25f
            add(LoomDisplayPart("foot$side", DARK_OAK_PLANKS, x, .085f, 0f, .40f, .17f, .94f))
            add(LoomDisplayPart("post$side", STRIPPED_SPRUCE_LOG, x, 1.01f, -.012f, .245f, 1.74f, .355f))
            add(LoomDisplayPart("brace$side", STRIPPED_DARK_OAK_LOG, x, .39f, .255f, .155f, .63f, .135f, -.48f))
            add(LoomDisplayPart("cap$side", DARK_OAK_PLANKS, x, 1.905f, -.012f, .34f, .155f, .46f))
            add(LoomDisplayPart("pin$side", COPPER_BLOCK, x, 1.766f, .177f, .12f, .12f, .07f))
            add(LoomDisplayPart("collar$side", CUT_COPPER, side * 1.018f, 1.78f, bed.z(1.78f), .075f, .205f, .205f))
            add(LoomDisplayPart("bearing$side", CUT_COPPER, side * 1.019f, bed.axle, bed.z(bed.axle), .076f, .183f, .201f))
        }
        add(LoomDisplayPart("sill", SPRUCE_PLANKS, 0f, .60f, .062f, 2.77f, .20f, .48f))

        add(LoomDisplayPart("warp-beam", STRIPPED_OAK_LOG, 0f, 1.78f, bed.z(1.78f), 2.90f, .135f, .135f))
        add(LoomDisplayPart("spool", WHITE_WOOL, 0f, 1.78f, bed.z(1.78f), 2f, .164f, .164f))
    }

    private fun MutableList<LoomDisplayPart>.table() {
        for (side in listOf(-1, 1)) {
            val x = side * .399f
            add(LoomDisplayPart("shoe$side", CHERRY_PLANKS, x, .555f, 0f, .145f, .11f, .89f))
            add(LoomDisplayPart("easel$side", STRIPPED_BIRCH_LOG, x, 1f, bed.z(1f), .095f, 1f, .124f, bed.tilt))
            add(LoomDisplayPart("prop$side", STRIPPED_CHERRY_LOG, x, .974f, -.291f, .072f, .809f, .084f, .20f))
            add(LoomDisplayPart("hinge$side", CUT_COPPER, x, 1.373f, -.145f, .119f, .104f, .083f))
            add(LoomDisplayPart("peg$side", DARK_OAK_PLANKS, side * .235f, 1.572f, -.212f, .061f, .328f, .061f))
            val yarn = if (side < 0) PINK_WOOL else WHITE_WOOL
            add(LoomDisplayPart("spool$side", yarn, side * .235f, 1.589f, -.212f, .163f, .177f, .155f))
            add(LoomDisplayPart("cap$side", CHERRY_PLANKS, side * .235f, 1.691f, -.212f, .198f, .041f, .188f))
        }
        add(LoomDisplayPart("sill", CHERRY_PLANKS, 0f, .599f, .097f, .749f, .161f, .368f))
        add(LoomDisplayPart("warp-beam", STRIPPED_OAK_LOG, 0f, bed.top, bed.z(bed.top), .983f, .115f, .155f))
        add(LoomDisplayPart("shelf", CHERRY_PLANKS, 0f, 1.47f, -.212f, .885f, .073f, .215f))
    }

    private fun MutableList<LoomDisplayPart>.broad() {
        for (side in listOf(-1, 1)) {
            val x = side * 2.115f
            add(LoomDisplayPart("skid$side", DARK_OAK_PLANKS, x, .108f, -.50f, .457f, .216f, 1.94f))
            add(LoomDisplayPart("mast$side", STRIPPED_OAK_WOOD, x, 1.442f, -1.074f, .284f, 2.533f, .452f))
            add(LoomDisplayPart("front$side", STRIPPED_OAK_WOOD, x, .597f, .11f, .296f, .88f, .414f))
            add(LoomDisplayPart("runner$side", STRIPPED_DARK_OAK_LOG, x, 1.476f, bed.z(1.476f), .22f, 2.104f, .203f, bed.tilt))
            add(LoomDisplayPart("journal$side", WEATHERED_CUT_COPPER, x, .839f, .147f, .349f, .285f, .428f))
            add(LoomDisplayPart("pin$side", POLISHED_BLACKSTONE, x, .84f, .37f, .133f, .132f, .075f))
            add(LoomDisplayPart("head$side", OAK_PLANKS, x, 2.701f, -.919f, .398f, .24f, 1.054f))
            add(LoomDisplayPart("straps$side", WEATHERED_CUT_COPPER, x, 2.7f, -.545f, .426f, .266f, .173f))
            add(LoomDisplayPart("pulley$side", WEATHERED_CUT_COPPER, side * 1.418f, 2.74f, -.798f, .286f, .362f, .354f))
            add(LoomDisplayPart("hub$side", POLISHED_BLACKSTONE, side * 1.418f, 2.74f, -.623f, .126f, .126f, .056f))
        }
        add(LoomDisplayPart("sill", OAK_PLANKS, 0f, .616f, .065f, 4.491f, .232f, .457f))
        add(LoomDisplayPart("treadle-beam", STRIPPED_OAK_LOG, 0f, .337f, -.904f, 4.302f, .151f, .163f))
        add(LoomDisplayPart("warp-beam", STRIPPED_OAK_LOG, 0f, bed.top, bed.z(bed.top), 4.748f, .187f, .185f))
        add(LoomDisplayPart("spool", WHITE_WOOL, 0f, bed.top, bed.z(bed.top), 3.682f, .251f, .284f))
        add(LoomDisplayPart("castle", DARK_OAK_PLANKS, 0f, 2.74f, -.798f, 4.769f, .193f, .236f))
    }

    private fun MutableList<LoomDisplayPart>.treadles(progress: Int) {
        val raised = progress % 2 == 1
        val y = if (raised) 1.982f else 1.862f
        for (side in listOf(-1, 1)) {
            val angle = if (raised == (side < 0)) .212f else .078f
            add(LoomDisplayPart("treadle$side", DARK_OAK_PLANKS, side * .99f,
                .337f - .604f * sin(angle), -.904f + .604f * cos(angle), .36f, .089f, 1.322f, angle, ticks = 3))
            add(LoomDisplayPart("suspension$side", STRIPPED_SPRUCE_LOG, side * 1.418f,
                (2.68f + y) / 2, -.824f, .073f, 2.68f - y, .075f, ticks = 3))
        }
        add(LoomDisplayPart("heddle", WEATHERED_CUT_COPPER, 0f, y, -.865f, 3.882f, .118f, .244f, ticks = 3))
    }

    private fun MutableList<LoomDisplayPart>.jacquard() {
        for (side in listOf(-1, 1)) {
            val x = side * 2.151f
            add(LoomDisplayPart("foot$side", STRIPPED_DARK_OAK_LOG, x, .126f, -1f, .486f, .252f, 2.92f))
            add(LoomDisplayPart("rear$side", STRIPPED_DARK_OAK_LOG, x, 1.567f, -2.153f, .287f, 2.694f, .307f))
            add(LoomDisplayPart("column$side", STRIPPED_MANGROVE_LOG, x, 1.58f, -.097f, .263f, 2.744f, .412f))
            add(LoomDisplayPart("shoe$side", WARPED_PLANKS, x, .473f, -.109f, .372f, .444f, .516f))
            add(LoomDisplayPart("collar$side", GOLD_BLOCK, x, .718f, -.109f, .387f, .072f, .542f))
            add(LoomDisplayPart("capital$side", WARPED_PLANKS, x, 2.917f, -.097f, .376f, .291f, .514f))
            add(LoomDisplayPart("cornice$side", GOLD_BLOCK, x, 3.053f, -.097f, .424f, .074f, .579f))
            add(LoomDisplayPart("tie$side", MANGROVE_PLANKS, x, 2.927f, -1.217f, .252f, .205f, 2.233f))
            add(LoomDisplayPart("brace$side", STRIPPED_MANGROVE_LOG, x, 1.545f, -1.12f, .152f, 3.102f, .176f, -.665f))
        }
        add(LoomDisplayPart("sill", MANGROVE_PLANKS, 0f, .616f, .049f, 4.241f, .232f, .486f))
        add(LoomDisplayPart("warp-beam", STRIPPED_OAK_LOG, 0f, bed.top, bed.z(bed.top), 4.581f, .139f, .248f))
        add(LoomDisplayPart("spool", WHITE_WOOL, 0f, bed.top, bed.z(bed.top), 3.98f, .173f, .269f))
        add(LoomDisplayPart("back-beam", MANGROVE_PLANKS, 0f, 2.935f, -2.151f, 4.532f, .257f, .244f))
        add(LoomDisplayPart("castle", STRIPPED_DARK_OAK_LOG, 0f, 3.15f, -.311f, 4.902f, .236f, .592f))
        add(LoomDisplayPart("head", WARPED_PLANKS, 0f, 3.386f, -1.073f, 2.761f, .667f, 2.15f))
        add(LoomDisplayPart("frieze", GOLD_BLOCK, 0f, 3.649f, -1.074f, 2.839f, .099f, 2.209f))
        add(LoomDisplayPart("crown", MANGROVE_PLANKS, 0f, 3.786f, -1.066f, 2.017f, .208f, 1.97f))
        add(LoomDisplayPart("seal", GOLD_BLOCK, 0f, 3.424f, .053f, .247f, .247f, .116f, roll = .7854f))
        for (i in -4..4) {
            val dx = i * .30f
            add(LoomDisplayPart("harness$i", if (i % 2 == 0) WHITE_WOOL else STRIPPED_BIRCH_LOG,
                i * .304f, 2.703f, -.356f, .045f, hypot(.808f, dx), .054f, roll = atan2(dx, .808f)))
        }
        // Each closed iron trapdoor supplies four real punched openings in the card stock.
        add(LoomDisplayPart("reader", STRIPPED_DARK_OAK_LOG, -2.79f, 1.551f, .0735f, 1.036f, 1.873f, .261f))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("feed$side", WARPED_PLANKS, -2.786f, 1.55f + side * .892f, .138f, 1.21f, .176f, .301f))
        }
        for (i in 0..4) {
            add(LoomDisplayPart("card$i", IRON_TRAPDOOR, -2.79f, .91f + .32f * i, .256f, .828f, .112f, .302f, 1.5707964f))
        }
        add(LoomDisplayPart("bearing", STRIPPED_MANGROVE_LOG, 2.783f, 1.551f, -.074f, 1.091f, .266f, .298f))
        add(LoomDisplayPart("hub", GOLD_BLOCK, 2.79f, 1.55f, .193f, .235f, .235f, .309f))
        for (i in 0..7) {
            val angle = i * .7853982f
            add(LoomDisplayPart("rim$i", WARPED_PLANKS, 2.79f + .532f * cos(angle), 1.55f + .532f * sin(angle),
                .21f + .012f * (i % 2), .116f, .495f, .171f, roll = angle))
        }
    }

    private fun MutableList<LoomDisplayPart>.ratchet(progress: Int, ticks: Int) {
        // The reader advances one line for each of the ten rows on the five punched cards.
        add(LoomDisplayPart("reader-bar", GOLD_BLOCK, -2.79f, .83f + .16f * progress, .24f, 1.012f, .051f, .086f, ticks = ticks))
        for (i in 0..2) {
            add(LoomDisplayPart("spoke$i", GOLD_BLOCK, 2.79f, 1.55f, .189f + i * .008f, 1.064f, .065f, .089f,
                ticks = ticks, roll = i * 1.0471976f + progress * .313f))
        }
    }

    private fun MutableList<LoomDisplayPart>.crank(progress: Int, windTicks: Int) {
        val angle = -.78f + .56f * progress
        val dy = -.24f * cos(angle)
        val dz = -.24f * sin(angle)
        add(LoomDisplayPart("crank", CUT_COPPER, 1.413f, bed.axle + dy / 2, bed.front + dz / 2, .058f, .304f, .078f, angle, ticks = windTicks))
        add(LoomDisplayPart("grip", STRIPPED_OAK_LOG, 1.45f, bed.axle + dy, bed.front + dz, .092f, .084f, .091f, ticks = windTicks))
    }

    fun moving(color: DyeColor?, progress: Int, shuttle: Double, target: Double, radius: Double) = buildList {
        val yarn = if (color == null) WHITE_WOOL else valueOf("${color.name}_WOOL")
        val row = bed.start + (bed.end - bed.start) * progress / type.goal
        val z = bed.z(row)
        if (color != null) {
            // Start the cloth inside its beam so the first pick unfurls with the reed.
            val height = if (progress == 0) .04f else row - bed.axle
            val y = bed.axle + height / 2
            val length = hypot(height, height * bed.slope)
            add(LoomDisplayPart("cloth", yarn, 0f, y, bed.z(y) + .018f, bed.width, length, .044f, bed.tilt, ticks = 2))
            for (side in listOf(-1, 1)) {
                val edge = bed.width / 2 - if (small) .031f else .0585f
                add(LoomDisplayPart("selvage$side", WHITE_WOOL, side * edge, y, bed.z(y) + .018f + .024f / cos(bed.tilt),
                    if (small) .014f else .03f, length - .004f, .009f, bed.tilt, ticks = 2))
            }
            if (progress > 0) add(LoomDisplayPart("roll", yarn, 0f, bed.axle, bed.front, bed.width + .007f, axleSize + .02f, axleSize + .024f))
        }
        val ticks = if (color == null) 0 else 3
        when (type) {
            LoomType.TABLE -> Unit
            LoomType.HOME -> crank(progress, ticks)
            LoomType.BROAD -> treadles(progress)
            LoomType.JACQUARD -> ratchet(progress, ticks)
        }
        add(LoomDisplayPart("rail", DARK_OAK_PLANKS, 0f, row, z + .143f, bed.rail, .10f, .21f, ticks = 2))
        if (color != null && progress < type.goal) {
            add(LoomDisplayPart("target", LIME_CONCRETE, bed.position(target),
                row, z + .251f, radius.toFloat() * 2 * bed.travel, .075f, .012f, lit = true, ticks = 2))
        }
        val x = if (color == null) -(bed.travel / 2 - if (small) .03f else .10f) else bed.position(shuttle)
        val size = if (small) .47f else if (type == LoomType.HOME) 1f else 1.38f
        add(LoomDisplayPart("shuttle", STRIPPED_OAK_LOG, x, row + .082f, z + .188f, .375f * size, .067f, .123f, ticks = 2))
        add(LoomDisplayPart("bobbin", yarn, x, row + .118f, z + .19f, .167f * size, .105f, .142f, ticks = 2))
        add(LoomDisplayPart("needle", GOLD_BLOCK, x, row + .061f, z + .274f, maxOf(.027f, .043f * size), .12f, .03f, lit = true, ticks = 2))
    }
}

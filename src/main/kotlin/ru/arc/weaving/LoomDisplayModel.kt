package ru.arc.weaving

import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.block.BlockFace
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.abs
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
    val tilt: Float = 0f, val lit: Boolean = false, val ticks: Int = 0, val roll: Float = 0f, val yaw: Float = 0f,
) {
    fun transform(facing: BlockFace): Transformation {
        val yaw = Quaternionf().rotationY(atan2(facing.modX.toFloat(), facing.modZ.toFloat()))
        val center = yaw.transform(Vector3f(x, y, z))
        val rotation = yaw.rotateY(this.yaw).rotateX(tilt).rotateZ(roll)
        val scale = Vector3f(width, height, depth)
        val corner = rotation.transform(Vector3f(scale).mul(-.5f)).add(center)
        return Transformation(corner, rotation, scale, Quaternionf())
    }
}

/** The warp, cloth edges, shuttle rail and target use the very same inclined plane. */
private class LoomBed(
    val width: Float, val axle: Float, val front: Float, val slope: Float, val top: Float,
    val rail: Float, val travel: Float, val start: Float, val length: Float,
) {
    val tilt = -atan(slope)
    fun z(y: Float) = front + (axle - y) * slope
    fun position(t: Double) = (t.toFloat() - .5f) * travel
}

private val tableBed = LoomBed(.625f, .737f, .115f, .50f, 1.396f, .90f, .544f, .851f, .51f)
private val homeBed = LoomBed(1.963f, .795f, .1358f, .16f, 1.78f, 2.69f, 1.86f, .94f, .39f)
private val broadBed = LoomBed(3.54f, .829f, .165f, 1.02f, 2.14f, 4.43f, 3.38f, 1f, .49f)
private val jacquardBed = LoomBed(3.93f, .852f, .102f, .324f, 2.28f, 4.48f, 3.74f, 1.045f, .843f)

internal class LoomDisplayModel(val type: LoomType) {
    private val small = type == LoomType.TABLE
    private val axleSize = if (small) .113f else .141f

    val frame = buildList {
        // ItemsAdder uses an opaque block. Its feet leave the culled top face of the floor exposed.
        add(LoomDisplayPart("plinth-base", DARK_OAK_PLANKS, 0f, .0125f, 0f, 1f, .025f, 1f))
        if (type != LoomType.ASSEMBLY) {
            add(LoomDisplayPart("plate", DARK_OAK_PLANKS, 0f, .605f, .308f, .43f, .177f, .09f))
            add(LoomDisplayPart("pedal", GOLD_BLOCK, 0f, .605f, .382f, .22f, .105f, .09f))
        }
        when (type) {
            LoomType.TABLE -> table()
            LoomType.HOME -> home()
            LoomType.BROAD -> broad()
            LoomType.JACQUARD -> jacquard()
            LoomType.CARPENTER -> carpenter()
            LoomType.PRESS -> press()
            LoomType.ASSEMBLY -> addAll(AssemblyBench.frame)
        }
    }

    private fun MutableList<LoomDisplayPart>.warp(bed: LoomBed, axleWidth: Float) {
        if (!small) add(LoomDisplayPart("cloth-beam", STRIPPED_OAK_LOG, 0f, bed.axle, bed.front, axleWidth, axleSize, axleSize))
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
        val bed = homeBed
        warp(bed, 2.855f)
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
        val bed = tableBed
        warp(bed, .956f)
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
        val bed = broadBed
        warp(bed, 4.75f)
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

    private fun MutableList<LoomDisplayPart>.jacquard() {
        val bed = jacquardBed
        warp(bed, 4.68f)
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
        for (i in listOf(0, 4)) {
            add(LoomDisplayPart("card$i", IRON_TRAPDOOR, -2.79f, .91f + .32f * i, .256f, .828f, .112f, .302f, 1.5707964f))
        }
        add(LoomDisplayPart("card", SMOOTH_SANDSTONE, -2.79f, 1.55f, .244f, .965f, .925f, .15f))
        add(LoomDisplayPart("bearing", STRIPPED_MANGROVE_LOG, 2.783f, 1.551f, -.074f, 1.091f, .266f, .298f))
        add(LoomDisplayPart("hub", GOLD_BLOCK, 2.79f, 1.55f, .193f, .235f, .235f, .309f))
        for (i in 0..7) {
            val angle = i * .7853982f
            add(LoomDisplayPart("rim$i", WARPED_PLANKS, 2.79f + .532f * cos(angle), 1.55f + .532f * sin(angle),
                .21f + .012f * (i % 2), .116f, .495f, .171f, roll = angle))
        }
    }

    private fun MutableList<LoomDisplayPart>.carpenter() {
        for (side in listOf(-1, 1)) {
            val x = side * 1.115f
            add(LoomDisplayPart("foot$side", DARK_OAK_PLANKS, x, .082f, -.55f, .399f, .164f, 1.765f))
            for (end in listOf(-1, 1)) {
                val z = -.55f + end * .579f
                add(LoomDisplayPart("leg$side/$end", STRIPPED_SPRUCE_LOG, x, .441f, z, .271f, .62f, .273f))
                add(LoomDisplayPart("ferrule$side/$end", CUT_COPPER, x, .228f, z, .299f, .088f, .302f))
            }
        }
        add(LoomDisplayPart("stretcher", STRIPPED_OAK_LOG, 0f, .291f, -1.131f, 2.627f, .147f, .16f))
        add(LoomDisplayPart("apron", DARK_OAK_PLANKS, 0f, .651f, -.531f, 2.731f, .302f, 1.622f))
        add(LoomDisplayPart("worktop", OAK_PLANKS, 0f, .899f, -.57f, 2.936f, .214f, 1.683f))
        add(LoomDisplayPart("rule", STRIPPED_OAK_LOG, .902f, .82f, .299f, .868f, .13f, .06f))
        add(LoomDisplayPart("stock", WARPED_PLANKS, 1.26f, .715f, .336f, .136f, .359f, .088f))
        for (i in 0..4) {
            val h = if (i % 2 == 0) .08f else .044f
            add(LoomDisplayPart("mark$i", DARK_OAK_PLANKS, .562f + i * .135f, .878f - h / 2, .332f, .023f, h, .018f))
        }

        add(LoomDisplayPart("back-stop", STRIPPED_SPRUCE_LOG, 0f, 1.215f, -1.066f, 2.638f, .431f, .238f))
    }

    private fun MutableList<LoomDisplayPart>.press() {
        val z = -.51f
        for (side in listOf(-1, 1)) {
            val x = side * 1.048f
            add(LoomDisplayPart("foot$side", POLISHED_BLACKSTONE, x, .092f, z, .554f, .184f, 1.91f))
            add(LoomDisplayPart("plinth$side", STRIPPED_DARK_OAK_LOG, x, .339f, z, .455f, .338f, 1.562f))
            add(LoomDisplayPart("rim$side", GOLD_BLOCK, x, .466f, z, .483f, .056f, 1.59f))
            add(LoomDisplayPart("pillar$side", POLISHED_DEEPSLATE, x, 1.45f, z, .283f, 1.897f, .452f))
            add(LoomDisplayPart("socket$side", POLISHED_BLACKSTONE, x, .974f, z, .497f, .432f, .735f))
            add(LoomDisplayPart("collar$side", GOLD_BLOCK, x, 1.172f, z, .526f, .079f, .766f))
            add(LoomDisplayPart("rib$side", STRIPPED_ACACIA_LOG, x, 1.622f, -.293f, .137f, .829f, .098f))
            add(LoomDisplayPart("shoulder$side", POLISHED_BLACKSTONE, side * .832f, 1.946f, z,
                .248f, .826f, .359f, roll = side * .763f))
            add(LoomDisplayPart("strap$side", POLISHED_DEEPSLATE, x, 2.162f, z, .377f, .439f, .673f))
            add(LoomDisplayPart("stud$side", GOLD_BLOCK, x, 2.166f, -.162f, .143f, .147f, .094f, roll = .7854f))
        }
        add(LoomDisplayPart("bed", POLISHED_DEEPSLATE, 0f, .641f, -.536f, 2.742f, .282f, 1.653f))
        add(LoomDisplayPart("table", POLISHED_BLACKSTONE, 0f, .817f, -.519f, 2.877f, .119f, 1.776f))
        add(LoomDisplayPart("die", POLISHED_ANDESITE, 0f, .921f, -.42f, 1.363f, .108f, 1.072f))
        add(LoomDisplayPart("crosshead", STRIPPED_ACACIA_WOOD, 0f, 2.169f, z, 2.711f, .337f, .533f))
        add(LoomDisplayPart("crown", POLISHED_BLACKSTONE, 0f, 2.387f, z, 2.807f, .119f, .712f))

        // The steel leaves match the hinge icon, with staggered holes and a brass pin.
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("leaf$side", IRON_BLOCK, side * .249f, 1.006f, -.331f, .409f, .079f, .789f))
        }
        add(LoomDisplayPart("pin", GOLD_BLOCK, 0f, 1.044f, -.345f, .168f, .133f, .926f))
        add(LoomDisplayPart("nut", POLISHED_BLACKSTONE, 0f, 2.177f, z, .586f, .444f, .739f))
        add(LoomDisplayPart("bezel", GOLD_BLOCK, 0f, 1.989f, z, .631f, .087f, .781f))
        add(LoomDisplayPart("bushing", GOLD_BLOCK, 0f, 2.478f, z, .63f, .112f, .638f))
        add(LoomDisplayPart("hub", GOLD_BLOCK, 0f, 2.721f, z, .355f, .247f, .362f))
    }

    /** Moving parts share persistent keys and the same two-tick cadence as [WorkshopMotion].
     *  Their resting positions are the interaction points in [WorkshopParts]. */
    fun moving(color: DyeColor?, pose: WorkshopPose): List<LoomDisplayPart> = buildList {
        val p = if (color == null) WorkshopPose() else pose
        when (type) {
            LoomType.TABLE -> thread(p, color)
            LoomType.HOME -> {
                crank(p.progress)
                weave(homeBed, p, color)
            }
            LoomType.BROAD -> {
                treadles(p)
                weave(broadBed, p, color)
            }
            LoomType.JACQUARD -> {
                reader(p)
                weave(jacquardBed, p, color)
            }
            LoomType.CARPENTER -> plane(p, color != null)
            LoomType.PRESS -> turn(p, color != null)
            LoomType.ASSEMBLY -> addAll(AssemblyBench.moving(p, color))
        }
    }

    private fun MutableList<LoomDisplayPart>.thread(p: WorkshopPose, color: DyeColor?) {
        val bed = tableBed
        add(LoomDisplayPart("cloth-beam", STRIPPED_OAK_LOG, 0f, bed.axle, bed.front, .956f, axleSize, axleSize, p.wheel, ticks = 2))
        if (color == null) {
            rail(bed, bed.start, WHITE_WOOL, null)
            return
        }
        val yarn = valueOf("${color.name}_WOOL")
        val lower = .45f
        val upper = WorkshopParts.pins(1).z.toFloat()
        for (i in 0 until type.goal) {
            val bottom = i % 2 == 0
            val x = WorkshopParts.pins(i).x.toFloat()
            val y = if (bottom) bed.axle else bed.top
            val tip = if (bottom) lower else upper
            val back = bed.z(y)
            add(LoomDisplayPart("peg/$i", CUT_COPPER, x, y, (back + tip) / 2, .049f, .05f, tip - back))
            add(LoomDisplayPart("wrap$i", if (i < p.pins) yarn else STRIPPED_BIRCH_LOG,
                x, y, tip - .015f, .089f, .088f, .067f))
            if (i == 0 || i >= p.pins) continue
            // Adjacent pins lie on different rollers. Turn the strand in their common plane.
            val dy = bed.top - bed.axle
            val dz = upper - lower
            val dx = if (bottom) -.24f else 0f
            val span = hypot(dy, dz)
            add(LoomDisplayPart("strand$i", yarn, x + dx / 2, (bed.axle + bed.top) / 2,
                (upper + lower) / 2 - .032f + i * .003f,
                .032f, hypot(dx, span), .023f, atan2(dz, dy), roll = -atan2(dx, span)))
        }
        if (p.wheel > 0f) cloth(bed, yarn, p)
    }

    private fun MutableList<LoomDisplayPart>.crank(progress: Int) {
        val angle = -.78f + .56f * progress
        val dy = -.24f * cos(angle)
        val dz = -.24f * sin(angle)
        add(LoomDisplayPart("crank", CUT_COPPER, 1.413f, homeBed.axle + dy / 2, homeBed.front + dz / 2, .058f, .304f, .078f, angle, ticks = 2))
        add(LoomDisplayPart("grip", STRIPPED_OAK_LOG, 1.45f, homeBed.axle + dy, homeBed.front + dz, .092f, .084f, .091f, ticks = 2))
    }

    private fun MutableList<LoomDisplayPart>.weave(bed: LoomBed, p: WorkshopPose, color: DyeColor?) {
        val yarn = if (color == null) WHITE_WOOL else valueOf("${color.name}_WOOL")
        if (color != null) cloth(bed, yarn, p)
        val row = when {
            color == null -> bed.start
            type == LoomType.HOME -> {
                // Progress advances halfway through the stroke. Keep the same landing point on the return.
                val landed = p.progress + if ((p.shuttle > .5) != (p.progress % 2 == 1)) 1 else 0
                val edge = bed.axle + bed.length * landed.coerceAtMost(type.goal) / type.goal
                1.33f + (edge + .061f - 1.33f) * p.beat
            }
            type == LoomType.BROAD -> 1.514f - .454f * p.beat
            else -> bed.start + bed.length * p.progress / type.goal
        }
        rail(bed, row, yarn, if (color == null) null else p.shuttle)
        if (type == LoomType.HOME) {
            val front = bed.z(row) + .144f
            val dz = bed.z(bed.top) - front
            val dy = bed.top - row
            for (side in listOf(-1, 1)) {
                add(LoomDisplayPart("arm$side", STRIPPED_SPRUCE_LOG, side * 1.119f, row + dy / 2, front + dz / 2,
                    .074f, hypot(dy, dz), .099f, atan2(dz, dy), ticks = 2))
            }
            add(LoomDisplayPart("reed", CUT_COPPER, 0f, row, front + .106f, .348f, .116f, .053f, ticks = 2))
        }
        if (color != null && type != LoomType.JACQUARD) {
            val from = bed.position(if (p.progress % 2 == 0) 0.0 else 1.0)
            val to = bed.position(p.shuttle)
            add(LoomDisplayPart("weft", yarn, (from + to) / 2, row - .061f, bed.z(row) + .145f,
                maxOf(.008f, abs(from - to)), .023f, .029f, ticks = 2))
        }
    }

    private fun MutableList<LoomDisplayPart>.rail(bed: LoomBed, row: Float, yarn: Material, shuttle: Double?) {
        val z = bed.z(row)
        add(LoomDisplayPart("rail", DARK_OAK_PLANKS, 0f, row, z + .143f, bed.rail, .10f, .21f, ticks = 2))
        val x = if (shuttle == null) -(bed.travel / 2 - if (small) .03f else .10f) else bed.position(shuttle)
        val size = if (small) .47f else if (type == LoomType.HOME) 1f else 1.38f
        add(LoomDisplayPart("shuttle", STRIPPED_OAK_LOG, x, row + .082f, z + .188f, .375f * size, .067f, .123f, ticks = 2))
        add(LoomDisplayPart("bobbin", yarn, x, row + .118f, z + .19f, .167f * size, .105f, .142f, ticks = 2))
        add(LoomDisplayPart("needle", GOLD_BLOCK, x, row + .061f, z + .274f, maxOf(.027f, .043f * size), .12f, .03f, lit = true, ticks = 2))
    }

    private fun MutableList<LoomDisplayPart>.cloth(bed: LoomBed, yarn: Material, p: WorkshopPose) {
        val progress = p.progress
        val height = maxOf(.032f, bed.length * progress / type.goal)
        val y = bed.axle + height / 2
        val length = hypot(height, height * bed.slope)
        add(LoomDisplayPart("cloth", yarn, 0f, y, bed.z(y) + .018f, bed.width, length, .044f, bed.tilt, ticks = 2))
        for (side in listOf(-1, 1)) {
            val edge = bed.width / 2 - if (small) .035f else .0585f
            add(LoomDisplayPart("selvage$side", WHITE_WOOL, side * edge, y, bed.z(y) + .018f + .024f / cos(bed.tilt),
                if (small) .017f else .03f, length - .004f, .009f, bed.tilt, ticks = 2))
        }
        if (progress > 0) {
            add(LoomDisplayPart("roll", yarn, 0f, bed.axle, bed.front, bed.width + .007f, axleSize + .02f, axleSize + .024f, if (small) p.wheel else 0f, ticks = 2))
        }
        if (type == LoomType.JACQUARD) {
            for (row in 0 until progress) for (col in 0..3) {
                if (p.motif and (1 shl (4 * row + col)) == 0) continue
                val cy = bed.axle + bed.length * (row + .5f) / type.goal
                val x = (col - 1.5f) * .895f
                add(LoomDisplayPart("diamond$row/$col", YELLOW_WOOL, x, cy, bed.z(cy) + .047f,
                    .155f, .155f, .024f, bed.tilt, roll = .7854f))
            }
        }
    }

    private fun MutableList<LoomDisplayPart>.treadles(p: WorkshopPose) {
        val y = 1.862f + .19f * p.pedal
        for (side in listOf(-1, 1)) {
            val angle = .067f + .134f * side * p.pedal
            val x = side * .99f
            add(LoomDisplayPart("treadle$side", DARK_OAK_PLANKS, x,
                .337f - .604f * sin(angle), -.904f + .604f * cos(angle), .36f, .089f, 1.322f, angle, ticks = 2))
            add(LoomDisplayPart("toe$side", WEATHERED_CUT_COPPER, x,
                .337f - 1.229f * sin(angle), -.904f + 1.229f * cos(angle), .411f, .119f, .215f, angle, ticks = 2))
            add(LoomDisplayPart("suspension$side", STRIPPED_SPRUCE_LOG, side * 1.418f,
                (2.68f + y) / 2, -.824f, .073f, 2.68f - y, .075f, ticks = 2))
        }
        add(LoomDisplayPart("heddle", WEATHERED_CUT_COPPER, 0f, y, -.865f, 3.882f, .118f, .244f, ticks = 2))
        val grip = 1.67f - .385f * p.beat
        val drop = 2.74f - grip
        add(LoomDisplayPart("cord", STRIPPED_BIRCH_LOG, 1.418f, grip + drop / 2, -.17f, .052f,
            hypot(drop, .91f), .054f, atan2(-.91f, drop), ticks = 2))
        add(LoomDisplayPart("pull", WEATHERED_CUT_COPPER, 1.418f, grip, .285f, .398f, .127f, .128f, ticks = 2))
    }

    private fun MutableList<LoomDisplayPart>.reader(p: WorkshopPose) {
        for (i in 0..3) {
            val at = WorkshopParts.card(i)
            val punched = p.holes and (1 shl i) != 0
            add(LoomDisplayPart("hole$i", if (punched) POLISHED_BLACKSTONE else STRIPPED_OAK_WOOD,
                at.x.toFloat(), at.y.toFloat(), if (punched) .305f else .332f, .229f, .228f, .052f, ticks = 2))
        }
        add(LoomDisplayPart("reader-bar", GOLD_BLOCK, -2.79f, 1.06f - .222f * p.beat, .254f, 1.012f, .051f, .096f, ticks = 2))
        for (i in 0..2) {
            add(LoomDisplayPart("spoke$i", GOLD_BLOCK, 2.79f, 1.55f, .189f + i * .008f, 1.064f, .065f, .089f,
                ticks = 2, roll = i * 1.0471976f + p.wheel))
        }
        add(LoomDisplayPart("wheel-grip", STRIPPED_OAK_LOG, 2.79f + .517f * cos(p.wheel),
            1.55f + .517f * sin(p.wheel), .348f, .137f, .133f, .174f, ticks = 2))
    }

    private fun MutableList<LoomDisplayPart>.plane(p: WorkshopPose, active: Boolean) {
        val angle = .675f + p.clamp * 1.96f
        val inset = p.clamp * .036f
        add(LoomDisplayPart("vise", STRIPPED_DARK_OAK_LOG, -.939f, .813f, .296f - inset, .831f, .409f, .126f, ticks = 2))
        add(LoomDisplayPart("boss", CUT_COPPER, -.939f, .755f, .382f - inset, .241f, .224f, .103f, ticks = 2))
        add(LoomDisplayPart("bar", IRON_BLOCK, -.939f, .755f, .438f - inset, .052f, .72f, .049f, ticks = 2, roll = angle))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("knob$side", STRIPPED_MANGROVE_LOG, -.939f - side * .347f * sin(angle),
                .755f + side * .347f * cos(angle), .437f - inset, .115f, .132f, .113f, ticks = 2, roll = angle))
        }

        // The clamped carriage and the hand plane slide on the same sloping bed.
        val tilt = .323f
        fun board(key: String, mat: Material, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, roll: Float = 0f) {
            add(LoomDisplayPart(key, mat, x, 1.369f + y * cos(tilt) - z * sin(tilt),
                -.573f + y * sin(tilt) + z * cos(tilt), w, h, d, tilt, ticks = 2, roll = roll))
        }
        val carriage = .135f * p.feed
        for (i in 0..3) {
            val timber = when {
                active && i > p.progress -> STRIPPED_SPRUCE_LOG
                i % 2 == 0 -> STRIPPED_OAK_LOG
                else -> STRIPPED_BIRCH_WOOD
            }
            board("board$i", timber, carriage, 0f, (i - 1.5f) * .278f, 2.385f, .144f, .273f)
        }
        val gap = if (active) .069f * (1f - p.clamp) else 0f
        for (side in listOf(-1, 1)) {
            val x = side * .878f + carriage
            board("clamp$side", POLISHED_BLACKSTONE, x, -.109f, 0f, .115f, .097f, 1.511f)
            board("heel$side", WARPED_PLANKS, x, -.014f, -.62f, .217f, .316f, .143f)
            board("pad$side", WARPED_PLANKS, x, -.016f, .607f + gap, .205f, .306f, .114f)
            board("spindle$side", IRON_BLOCK, x, .004f, .724f + gap, .06f, .061f, .146f)
            board("handle$side", CUT_COPPER, x, .004f, .837f + gap, .114f, .115f, .164f)
        }
        val x = .70f * p.feed
        board("sole", POLISHED_DEEPSLATE, x, .098f, .039f, .898f, .069f, .284f)
        board("plane", STRIPPED_SPRUCE_LOG, x, .174f, .039f, .822f, .098f, .25f)
        board("toe", STRIPPED_MANGROVE_LOG, x - .296f, .288f, .039f, .136f, .164f, .141f, .12f)
        board("iron", IRON_BLOCK, x - .041f, .291f, .039f, .067f, .271f, .212f, -.75f)
        board("tote", DARK_OAK_PLANKS, x + .261f, .326f, .039f, .114f, .264f, .137f, .38f)
        board("horn", DARK_OAK_PLANKS, x + .262f, .454f, .039f, .254f, .071f, .16f, .2f)
    }

    private fun MutableList<LoomDisplayPart>.turn(p: WorkshopPose, active: Boolean) {
        if (!active || p.progress > 0) {
            for (side in listOf(-1, 1)) for (i in -1..1) {
                val x = if (i == 0) .204f else .318f
                add(LoomDisplayPart("hole$side/$i", POLISHED_BLACKSTONE, side * x, 1.047f,
                    -.331f + i * .235f, .095f, .016f, .096f))
            }
        }
        val z = -.51f
        // At full travel, the sole rests on the brass pin. The screw feeds through a fixed nut.
        val lift = if (active) .28f - .335f * p.drop else 0f
        add(LoomDisplayPart("ram", POLISHED_BLACKSTONE, 0f, 1.318f + lift, z, 1.135f, .186f, .785f, ticks = 2))
        add(LoomDisplayPart("shoe", IRON_BLOCK, 0f, 1.204f + lift, z, 1.081f, .077f, .737f, ticks = 2))
        add(LoomDisplayPart("thrust", GOLD_BLOCK, 0f, 1.465f + lift, z, .505f, .126f, .474f, ticks = 2))
        add(LoomDisplayPart("screw", POLISHED_DEEPSLATE, 0f, 2.107f + lift / 2, z, .239f, 1.279f - lift, .225f, ticks = 2))
        for (i in 0..4) {
            add(LoomDisplayPart("thread$i", IRON_BLOCK, 0f, 1.568f + i * .094f + lift, z, .352f, .052f, .319f, ticks = 2, roll = .19f))
        }

        // The wheel turns in the horizontal plane, perpendicular to the screw.
        val wheel = 2.721f
        for (i in 0..7) {
            val angle = i * .7853982f + p.wheel
            add(LoomDisplayPart("wheel$i", STRIPPED_ACACIA_WOOD, .817f * cos(angle), wheel + (i % 2) * .007f,
                z + .817f * sin(angle), .126f, .741f, .118f, 1.5707964f, ticks = 2, roll = angle))
        }
        for (i in 0..2) {
            add(LoomDisplayPart("spoke$i", POLISHED_DEEPSLATE, 0f, wheel + i * .007f, z,
                1.637f, .101f, .089f, 1.5707964f, ticks = 2, roll = i * 1.0471976f + p.wheel))
        }
        for (side in listOf(-1, 1)) {
            val x = side * .816f * cos(p.wheel)
            val front = z + side * .816f * sin(p.wheel)
            add(LoomDisplayPart("handgrip$side", POLISHED_BLACKSTONE, x, 2.818f, front, .159f, .264f, .173f, ticks = 2))
            add(LoomDisplayPart("finial$side", GOLD_BLOCK, x, 2.944f, front, .184f, .085f, .198f, ticks = 2))
        }
    }
}

package ru.arc.weaving

import org.bukkit.DyeColor
import org.bukkit.Material.*
import kotlin.math.cos
import kotlin.math.sin

/** Front-mounted vise and a drawing surface above the full-height ItemsAdder cabinet. */
internal object AssemblyBench {
    const val DECK = 1.155f
    val pickup = WorkshopTarget(0.0, 1.86, -.11, .82, -1)
    val lock = WorkshopTarget(1.226, 1.156, .414, .40, 0)

    val frame = buildList {
        for (side in listOf(-1, 1)) {
            val x = side * 1.155f
            add(LoomDisplayPart("shoe$side", DARK_OAK_PLANKS, x, .076f, -.51f, .445f, .152f, 1.812f))
            for (end in listOf(-1, 1)) {
                val z = -.51f + end * .666f
                add(LoomDisplayPart("leg$side/$end", STRIPPED_DARK_OAK_LOG, x, .572f, z, .265f, .87f, .268f))
                add(LoomDisplayPart("band$side/$end", GOLD_BLOCK, x, .235f, z, .288f, .081f, .301f))
            }
            add(LoomDisplayPart("apron$side", SPRUCE_PLANKS, x, .911f, -.517f, .369f, .204f, 1.703f))
        }
        add(LoomDisplayPart("stretcher", STRIPPED_OAK_LOG, 0f, .318f, -1.177f, 2.63f, .143f, .134f))
        add(LoomDisplayPart("top", DARK_OAK_PLANKS, 0f, 1.063f, -.512f, 2.951f, .126f, 1.862f))
        add(LoomDisplayPart("brass-edge", GOLD_BLOCK, 0f, 1.053f, .419f, 2.772f, .039f, .036f))
        add(LoomDisplayPart("blueprint", BLUE_CONCRETE, 0f, 1.14f, -.522f, 2.138f, .03f, 1.518f))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("roll$side", BONE_BLOCK, side * 1.061f, 1.198f, -.519f,
                .159f, 1.565f, .146f, 1.5707964f))
            add(LoomDisplayPart("line$side", LIGHT_BLUE_CONCRETE, 0f, 1.156f, -.521f + side * .666f, 1.933f, .006f, .026f))
            add(LoomDisplayPart("edge$side", LIGHT_BLUE_CONCRETE, side * .941f, 1.156f, -.522f, .024f, .006f, 1.295f))
            add(LoomDisplayPart("clip$side", GOLD_BLOCK, side * 1.061f, 1.201f, -.06f, .176f, .164f, .097f))
        }

        // A jointed drafting lamp leaves the middle clear for tall pieces and wall hangings.
        add(LoomDisplayPart("base", WARPED_PLANKS, -1.254f, 1.261f, -1.198f, .331f, .299f, .357f))
        add(LoomDisplayPart("lamp-post", POLISHED_BLACKSTONE, -1.288f, 1.881f, -1.198f, .119f, 1.055f, .124f))
        add(LoomDisplayPart("elbow", GOLD_BLOCK, -1.288f, 2.391f, -1.198f, .167f, .162f, .173f, roll = .7854f))
        add(LoomDisplayPart("boom", STRIPPED_OAK_LOG, -.973f, 2.612f, -1.205f, .843f, .115f, .12f, roll = .609f))
        add(LoomDisplayPart("socket", POLISHED_BLACKSTONE, -.652f, 2.820f, -1.198f, .189f, .259f, .202f))
        add(LoomDisplayPart("shade", WARPED_PLANKS, -.652f, 2.705f, -1.198f, .419f, .166f, .411f))
        add(LoomDisplayPart("shade-rim", GOLD_BLOCK, -.652f, 2.624f, -1.198f, .515f, .054f, .475f))
        add(LoomDisplayPart("bulb", OCHRE_FROGLIGHT, -.652f, 2.567f, -1.198f, .383f, .079f, .351f, lit = true))

        add(LoomDisplayPart("rail", STRIPPED_OAK_LOG, .596f, 1.239f, -1.334f, 1.425f, .221f, .165f))
        for (i in 0..2) {
            val x = .688f + .212f * i
            add(LoomDisplayPart("tool$i", IRON_BLOCK, x, 1.471f, -1.329f, .073f, .35f, .079f))
            add(LoomDisplayPart("grip$i", if (i == 1) WARPED_PLANKS else STRIPPED_MANGROVE_LOG, x,
                1.657f + .038f * i, -1.327f, .119f, .268f + .076f * i, .121f))
        }
        add(LoomDisplayPart("jaw", POLISHED_BLACKSTONE, 1.225f, 1.086f, .293f, .388f, .365f, .176f))
        add(LoomDisplayPart("nut", GOLD_BLOCK, 1.226f, 1.156f, .382f, .189f, .19f, .069f))
    }

    fun moving(p: WorkshopPose, color: DyeColor?) = buildList {
        val angle = .347f + 1.868f * p.clamp
        add(LoomDisplayPart("bar", IRON_BLOCK, 1.226f, 1.156f, .43f, .042f, .473f, .046f, ticks = 2, roll = angle))
        for (side in listOf(-1, 1)) {
            add(LoomDisplayPart("handle$side", CUT_COPPER, 1.226f - side * .213f * sin(angle),
                1.156f + side * .213f * cos(angle), .432f, .087f, .099f, .102f, ticks = 2, roll = angle))
        }
        if (color == null) return@buildList
        val fabric = valueOf("${color.name}_WOOL")
        p.gauge?.let { gauge ->
            // Flush with the front lip. Raised brass stops make the target readable without colour.
            val unit = .04f
            val center = (gauge.center - JointGauge.TRAVEL / 2) * unit
            val limit = (gauge.tolerance + .5f) * unit
            add(LoomDisplayPart("fit-scale", BLACK_CONCRETE, 0f, 1.132f, .43f, 1.80f, .166f, .022f))
            add(LoomDisplayPart("fit-zone", OXIDIZED_COPPER, center, 1.132f, .454f, 2 * limit, .139f, .024f, lit = true))
            for (sign in listOf(-1, 1)) {
                add(LoomDisplayPart("fit-stop$sign", GOLD_BLOCK, center + sign * (limit + .018f), 1.132f,
                    .454f, .036f, .20f, .029f, lit = true))
            }
            val pin = if (gauge.slipped) RED_CONCRETE else if (gauge.aligned) SEA_LANTERN else WHITE_CONCRETE
            add(LoomDisplayPart("fit-pin", pin, (gauge.mark - JointGauge.TRAVEL / 2) * unit, 1.132f,
                .484f, .052f, .248f, .028f, lit = true, ticks = 2))
        }
        p.assembly?.steps?.forEachIndexed { i, step ->
            if (i < p.fitted || (i == p.fitted && p.gauge == null && p.clamp == 0f)) {
                val gap = if (i == p.fitted) 1f - p.slide else 0f
                for (part in step.pieces) {
                    add(part.copy(
                        material = if (part.material == WHITE_WOOL && !part.key.startsWith("fit/")) fabric else part.material,
                        x = part.x + step.dx * gap, y = part.y + step.dy * gap, z = part.z + step.dz * gap,
                    ))
                }
            }
        }
    }
}

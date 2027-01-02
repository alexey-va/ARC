package ru.arc.garden

import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val STONE_TOP = 1.08f
private const val TURN = (2 * PI).toFloat()

/** Tops rest on the same stone slab as the brewing equipment, with the working edge facing +Z. */
internal fun BrewSceneBuilder.worktop() {
    when (station) {
        BrewStation.HOB -> stove()
        BrewStation.GRILL -> griddle()
        BrewStation.PREP -> board()
        BrewStation.COUNTER -> placeSetting()
        else -> Unit
    }
}

private fun BrewSceneBuilder.stove() {
    block("hob-enamel", Material.SMOOTH_QUARTZ, 0f, 1.101f, 0f, .925f, .042f, .875f)
    block("hob-iron", Material.POLISHED_BLACKSTONE, 0f, 1.139f, -.038f, .86f, .034f, .733f)
    block("hob-ring", if (running) Material.MAGMA_BLOCK else Material.DEEPSLATE_TILES,
        0f, 1.168f, -.038f, .714f, .024f, .687f, style = if (running) HOT else FIXED)
    for (side in intArrayOf(-1, 1)) {
        block("hob-control-$side", Material.CUT_COPPER, side * .257f, 1.154f, .367f, .127f, .064f, .079f)
    }
    val pot = custom("elitecreatures:restaurant_table_soup")
    if (pot != null) {
        // The native model's base occupies Y=0..2/16. Its ladle reaches Y=18.39/16.
        item("casserole", pot, 0f, 1.446f, -.038f, .65f, .532f, .65f, Quaternionf().rotateY(TURN * .25f))
    } else {
        block("casserole", Material.CAULDRON, 0f, 1.371f, -.038f, .647f, .382f, .647f)
        for (side in intArrayOf(-1, 1)) {
            block("pot-grip-$side", Material.IRON_BLOCK, side * .349f, 1.506f, -.038f, .106f, .04f, .207f)
        }
        block("ladle", Material.SPRUCE_PLANKS, -.164f, 1.573f, -.242f, .048f, .36f, .048f,
            Quaternionf().rotateZ(.39f))
    }
    if (dish == null) {
        // The pack's pot always contains soup. Keep it covered until a cook chooses the first ingredient.
        block("lid", Material.IRON_BLOCK, 0f, 1.601f, -.024f, .543f, .047f, .508f)
        block("lid-grip", Material.CUT_COPPER, 0f, 1.655f, -.024f, .136f, .062f, .091f)
    }
}

private fun BrewSceneBuilder.griddle() {
    block("iron-pan", Material.POLISHED_BLACKSTONE, 0f, 1.126f, 0f, .941f, .092f, .806f)
    block("charcoal", if (running) Material.MAGMA_BLOCK else Material.BLACKSTONE,
        0f, 1.183f, .025f, .819f, .022f, .634f, style = if (running) HOT else FIXED)
    for (side in intArrayOf(-1, 1)) {
        block("rail-$side", Material.NETHERITE_BLOCK, side * .44f, 1.202f, 0f, .058f, .088f, .81f)
    }
    for (index in -3..3) {
        block("rib-$index", Material.POLISHED_ANDESITE, .119f * index, 1.211f, .02f, .045f, .056f, .684f)
    }
    block("splashguard", Material.DEEPSLATE_TILES, 0f, 1.274f, -.374f, .841f, .208f, .066f)
    block("brass-trim", Material.CUT_COPPER, 0f, 1.39f, -.374f, .857f, .026f, .08f)
}

private fun BrewSceneBuilder.board() {
    block("board", Material.STRIPPED_OAK_WOOD, 0f, 1.113f, .066f, .868f, .066f, .64f)
    for (side in intArrayOf(-1, 1)) {
        block("inlay-$side", Material.STRIPPED_SPRUCE_WOOD, side * .359f, 1.116f, .066f, .028f, .066f, .638f)
    }
    // A brass-bound pot of wooden utensils rises behind the low cutting board.
    block("crock", Material.CYAN_TERRACOTTA, -.329f, 1.21f, -.348f, .195f, .26f, .174f)
    block("crock-rim", Material.CUT_COPPER, -.329f, 1.332f, -.348f, .211f, .039f, .192f)
    block("stirrer", Material.SPRUCE_PLANKS, -.366f, 1.411f, -.343f, .038f, .326f, .037f,
        Quaternionf().rotateZ(.285f))
    block("paddle", Material.STRIPPED_OAK_WOOD, -.275f, 1.418f, -.343f, .079f, .229f, .033f,
        Quaternionf().rotateZ(-.256f))
}

private fun BrewSceneBuilder.placeSetting() {
    // At a bend keep the two joined edges clear and tuck the still life against the outside wall.
    val side = if (linked(BlockFace.WEST) && !linked(BlockFace.EAST)) 1f else -1f
    val back = if (linked(BlockFace.NORTH) && !linked(BlockFace.SOUTH)) 1f else -1f
    block("runner", Material.RED_TERRACOTTA, -.164f * side, 1.093f, 0f, .477f, .026f, .934f)
    for (stripe in 0..1) {
        block("linen-$stripe", Material.WHITE_WOOL, -.164f * side, 1.108f, .34f - .059f * stripe, .476f, .006f, .031f)
    }
    block("herb-pot", Material.TERRACOTTA, .294f * side, 1.186f, .246f * back, .202f, .212f, .2f)
    block("herb-rim", Material.ORANGE_TERRACOTTA, .294f * side, 1.297f, .246f * back, .248f, .068f, .25f)
    block("herb-soil", Material.ROOTED_DIRT, .294f * side, 1.33f, .246f * back, .196f, .01f, .201f)
    block("tulip", Material.PINK_TULIP, .294f * side, 1.569f, .246f * back, .374f, .478f, .374f)
    val tea = custom("elitecreatures:restaurant_drink")
    if (tea != null) {
        item("drink-set", tea, -.154f * side, 1.407f, .142f * back, .58f, .602f, .565f)
    } else {
        block("decanter", Material.GREEN_TERRACOTTA, -.158f * side, 1.222f, .228f * back, .148f, .232f, .154f)
        block("decanter-neck", Material.GREEN_TERRACOTTA, -.158f * side, 1.388f, .228f * back, .072f, .106f, .071f)
        block("cork", Material.STRIPPED_OAK_WOOD, -.158f * side, 1.452f, .228f * back, .09f, .047f, .095f)
    }
    // The thin warm rim and glazed plate alternate, so the stack is readable even from the front.
    for (i in 0..2) {
        val width = .293f + .016f * i
        block("plate-$i", if (i == 1) Material.LIGHT_BLUE_TERRACOTTA else Material.SMOOTH_QUARTZ,
            .245f * side, STONE_TOP + .019f + i * .038f, -.203f * back, width, .038f, width)
    }
}

internal fun BrewSceneBuilder.worktopFrame() {
    val current = dish
    if (station == BrewStation.PREP && !ready) cut()
    if (station == BrewStation.HOB && current != null && (running || ready)) {
        // The soup model's highest garnish sits at Y=1.579. Leave the ladle at the back free.
        block("stock", current.recipe.broth, 0f, 1.574f, -.038f, .479f, .021f, .479f, style = LIT)
    }
    if (current == null || station.kitchen == null) return
    if (ready) {
        val recipe = current.recipe ?: return
        val y = when (station) {
            BrewStation.HOB -> 1.581f
            BrewStation.GRILL -> 1.239f
            else -> 1.146f
        }
        if (station.kitchen != recipe.stages.last()) {
            tray(current.products, y, if (station == BrewStation.HOB) .157f else .064f)
            return
        }
        if (station != BrewStation.HOB) {
            block("dish-plate", Material.SMOOTH_QUARTZ, 0f, y + .024f, .047f, .68f, .048f, .488f)
        }
        val bowl = station == BrewStation.HOB
        val size = if (bowl) .357f else .382f
        val centre = y + if (bowl) .154f else .149f
        if (!bowl) recipe.garnish?.let(::ingredient)?.let { garnish ->
            item("garnish", garnish, .189f, y + .09f, .066f, .174f, .174f, .174f,
                Quaternionf().rotateY(-.31f).rotateX(-1.07f), LIT)
        }
        item("meal", serving(recipe), -.046f, centre, .097f, size, size, size,
            Quaternionf().rotateX(if (bowl) -.22f else -.88f), HOT)
        return
    }
    val products = current.products
    val full = products.size == 4
    val centre = (products.size - 1) * .5f
    val time = if (running) (tick % 1200L).toFloat() else 0f
    products.forEachIndexed { index, id ->
        val stack = ingredient(id) ?: return@forEachIndexed
        val key = "product-$index"
        when (station) {
            BrewStation.HOB -> {
                val angle = TURN * (index.toFloat() / products.size + time / 60f) + .82f * impulse
                // Bring the far pair to the surface during the stir so all four icons remain readable.
                val radius = when {
                    products.size == 1 -> 0f
                    full -> .144f
                    else -> .123f
                }
                val rise = if (full) .011f - .034f * sin(angle) else 0f
                val height = 1.627f + rise + .015f * sin(angle * 2f) + .077f * impulse
                val size = if (full) .166f else .187f
                item(key, stack, radius * cos(angle), height, -.038f + radius * sin(angle), size, size, size,
                    Quaternionf().rotateX(-.65f), LIT)
            }
            BrewStation.GRILL -> {
                val size = if (products.size >= 3) .284f else .35f
                val x = if (full) (index % 2 - .5f) * .344f else (index - centre) * .285f
                val z = if (full) (.5f - index / 2) * .308f + .02f else .067f
                // Arc peaks on the flip, and ends back on the same lateral slot of the grate.
                val lift = impulse * .247f
                item(key, stack, x, 1.276f + lift, z, size, size, size,
                    Quaternionf().rotateX(-1.28f + (PI.toFloat() * impulse)), LIT)
            }
            BrewStation.PREP -> {
                val size = if (products.size >= 3) .25f else .315f
                val x = if (full) (index % 2 - .5f) * .32f else (index - centre) * .247f
                val z = if (full) (.5f - index / 2) * .268f + .066f else .138f
                item(key, stack, x, 1.168f + .054f * impulse, z, size, size, size,
                    Quaternionf().rotateX(-TURN * .25f), LIT)
            }
            else -> Unit
        }
    }
}

private fun BrewSceneBuilder.cut() {
    val time = if (running) (tick % 96L).toFloat() / 96f else 0f
    val up = if (running) .064f * (1f - cos(TURN * 6f * time)) else .0f
    val x = if (running) .12f * sin(TURN * time) - .146f else -.13f
    val angle = (if (running) .152f else .35f) + .133f * impulse
    // Pivot the blade, cutting edge and handle as one cleaver about the tip of its edge.
    val q = Quaternionf().rotateY(-.46f).rotateZ(angle)
    fun piece(id: String, texture: Material, u: Float, v: Float, w: Float, h: Float, d: Float) {
        val offset = q.transform(Vector3f(u, v, 0f))
        block(id, texture, x + offset.x, 1.15f + up + offset.y, .004f + offset.z, w, h, d, q)
    }
    piece("cleaver", Material.IRON_BLOCK, .151f, .087f, .302f, .136f, .041f)
    piece("edge", Material.SMOOTH_STONE, .151f, .012f, .302f, .024f, .038f)
    piece("bolster", Material.CUT_COPPER, .312f, .124f, .034f, .086f, .065f)
    piece("handle", Material.DARK_OAK_PLANKS, .43f, .124f, .21f, .079f, .06f)
}

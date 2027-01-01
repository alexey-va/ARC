package ru.arc.garden

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.joml.Quaternionf
import kotlin.math.PI

/** A half-depth wall unit. The cornice ends exactly on the grid, even when the next section is empty. */
internal fun BrewSceneBuilder.wallUnit(wall: KitchenWall) {
    if (wall == KitchenWall.NONE) return
    block("wall-cornice", Material.DARK_OAK_PLANKS, 0f, 2.949f, -.231f, 1f, .078f, .518f)
    block("wall-sill", Material.SPRUCE_PLANKS, 0f, 2.088f, -.244f, 1f, .076f, .492f)
    block("wall-light", Material.OCHRE_FROGLIGHT, 0f, 2.033f, -.072f, .658f, .034f, .078f, style = HOT)
    val closedSides = wall == KitchenWall.CUPBOARD || wall == KitchenWall.DRYER
    for (side in listOf(-1, 1)) {
        if (closedSides) {
            block("wall-post-$side", Material.SPRUCE_PLANKS, side * .466f, 2.518f, -.248f, .068f, .784f, .404f)
        } else {
            block("wall-post-$side", Material.DARK_OAK_PLANKS, side * .407f, 2.518f, -.443f, .077f, .784f, .094f)
        }
    }
    when (wall) {
        KitchenWall.NONE -> Unit
        KitchenWall.CUPBOARD -> cupboardDoors()
        KitchenWall.DRYER -> dryingRack()
        KitchenWall.SPICES, KitchenWall.HERBS -> {
            block("wall-board", Material.SPRUCE_PLANKS, 0f, 2.49f, -.199f, 1f, .06f, .394f)
            if (wall == KitchenWall.SPICES) spiceJars() else herbShelf()
        }
    }
}

private fun BrewSceneBuilder.cupboardDoors() {
    block("wall-back", Material.STRIPPED_SPRUCE_WOOD, 0f, 2.518f, -.47f, 1f, .784f, .04f)
    block("wall-shelf", Material.SPRUCE_PLANKS, 0f, 2.437f, -.228f, .864f, .054f, .444f)
    for (side in listOf(-1, 1)) {
        block("wall-door-$side", Material.WARPED_PLANKS, side * .216f, 2.687f, -.06f, .419f, .437f, .092f)
        block("wall-panel-$side", Material.STRIPPED_WARPED_STEM, side * .216f, 2.687f, -.005f, .329f, .345f, .024f)
        block("wall-pull-$side", Material.GOLD_BLOCK, side * .09f, 2.601f, .016f, .04f, .128f, .028f, style = LIT)
    }
    for (i in 0..2) {
        val width = .319f + .014f * i
        block("wall-stack-$i", if (i == 1) Material.LIGHT_BLUE_TERRACOTTA else Material.SMOOTH_QUARTZ,
            -.19f, 2.15f + .048f * i, -.221f, width, .048f, width)
    }
    block("wall-cup", Material.OXIDIZED_COPPER, .187f, 2.226f, -.185f, .174f, .2f, .174f)
    block("wall-ear", Material.WEATHERED_COPPER, .303f, 2.24f, -.185f, .064f, .104f, .042f)
}

private fun BrewSceneBuilder.dryingRack() {
    // The grooves face the worktop. Each tilted plate rests on the sill behind the brass stop.
    val lean = Quaternionf().rotateY(.31f).rotateZ(-.13f)
    for (i in -2..2) {
        val glaze = if (i == -1 || i == 2) Material.LIGHT_BLUE_TERRACOTTA else Material.SMOOTH_QUARTZ
        block("wall-plate-$i", glaze, i * .145f, 2.304f, -.234f, .045f, .354f, .305f, lean)
    }
    block("wall-stop", Material.CUT_COPPER, 0f, 2.213f, -.052f, .888f, .037f, .042f)
    block("wall-rack", Material.WARPED_PLANKS, 0f, 2.548f, -.23f, .864f, .056f, .433f)
    for ((i, glaze) in listOf(Material.OXIDIZED_COPPER, Material.SMOOTH_QUARTZ, Material.RED_TERRACOTTA).withIndex()) {
        val x = (i - 1) * .27f - .031f
        block("wall-mug-$i", glaze, x, 2.681f, -.194f, .174f, .21f, .179f)
        block("wall-mug-ear-$i", glaze, x + .113f, 2.69f, -.194f, .058f, .104f, .056f)
    }
}

private fun BrewSceneBuilder.spiceJars() {
    for ((i, spice) in listOf(Material.RED_CONCRETE_POWDER, Material.YELLOW_TERRACOTTA, Material.MOSS_BLOCK).withIndex()) {
        val x = (i - 1) * .292f
        val h = if (i == 1) .263f else .209f
        block("wall-jar-$i", spice, x, 2.52f + h / 2, -.203f, .208f, h, .209f)
        block("wall-cork-$i", Material.STRIPPED_OAK_WOOD, x, 2.546f + h, -.203f, .227f, .052f, .229f)
        block("wall-label-$i", Material.SMOOTH_SANDSTONE, x, 2.52f + h / 2, -.094f, .126f, .081f, .012f)
    }
    for ((i, bottle) in listOf(Material.HONEY_BOTTLE, Material.GLASS_BOTTLE, Material.HONEY_BOTTLE).withIndex()) {
        val h = if (i == 1) .347f else .309f
        item("wall-flask-$i", ItemStack(bottle), (i - 1) * .285f, 2.126f + h / 2, -.165f, .319f, h, .319f)
    }
}

private fun BrewSceneBuilder.herbShelf() {
    // Use the native potted models, including their leaf silhouettes, in one display per plant.
    block("wall-azalea", Material.POTTED_FLOWERING_AZALEA_BUSH, -.262f, 2.706f, -.204f, .414f, .372f, .366f)
    block("wall-sprig", Material.POTTED_OAK_SAPLING, .039f, 2.692f, -.214f, .333f, .344f, .326f)
    block("wall-bamboo", Material.POTTED_BAMBOO, .293f, 2.685f, -.195f, .316f, .33f, .323f)
    block("wall-mortar", Material.CAULDRON, -.235f, 2.202f, -.19f, .249f, .152f, .258f)
    block("wall-leaves", Material.MOSS_BLOCK, -.235f, 2.265f, -.19f, .179f, .023f, .176f)
    block("wall-pestle", Material.STRIPPED_BIRCH_WOOD, -.16f, 2.317f, -.19f,
        .043f, .201f, .046f, Quaternionf().rotateZ(-.635f))
    for ((i, bundle) in listOf(Material.WHEAT, Material.SWEET_BERRIES).withIndex()) {
        val x = .092f + i * .215f
        block("wall-hook-$i", Material.GOLD_BLOCK, x, 2.421f, -.177f, .031f, .078f, .036f, style = LIT)
        item("wall-bunch-$i", ItemStack(bundle), x, 2.291f, -.177f, .208f, .225f, .208f,
            Quaternionf().rotateZ(if (i == 0) (-PI * .75).toFloat() else .18f))
    }
}

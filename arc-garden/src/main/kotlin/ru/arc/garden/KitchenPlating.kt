package ru.arc.garden

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose

/** Keep the three original stocks and let the visible produce colour the new ones. */
internal val KitchenRecipe?.broth: Material
    get() = when {
        this == null -> Material.YELLOW_TERRACOTTA
        "gold_fish" in ingredients -> Material.YELLOW_TERRACOTTA
        this == KitchenRecipe.CHOWDER -> Material.ORANGE_TERRACOTTA
        this == KitchenRecipe.COMPOTE || "tomato" in ingredients || "cherry" in ingredients -> Material.RED_TERRACOTTA
        "blueberry" in ingredients || "salmon_void_fish" in ingredients -> Material.PURPLE_TERRACOTTA
        "pepper" in ingredients || "carrot" in ingredients || "red_snapper_fish" in ingredients -> Material.ORANGE_TERRACOTTA
        "cabbage" in ingredients || "chinese_cabbage" in ingredients -> Material.GREEN_TERRACOTTA
        else -> Material.YELLOW_TERRACOTTA
    }

private val staples = setOf("wheat", "bread", "egg", "sugar", "potato")

/** Leave flour, eggs and raw fish off the finished plate. */
internal val KitchenRecipe.garnish: String?
    get() = if (this == KitchenRecipe.FRUIT) "grape"
        else ingredients.lastOrNull { it !in staples && kitchenFishLabel(it) == null }

/** Same two-handled tray on both furniture sets. The anchor is its underside, +Z faces the cook. */
internal fun MutableList<ScenePart<String>>.kitchenTray(
    anchor: Location, yaw: Float, products: List<ItemStack>, style: SceneDisplayStyle,
) {
    val facing = Quaternionf().rotateY(yaw)
    fun at(x: Float, y: Float, z: Float): Location {
        val offset = facing.transform(Vector3f(x, y, z))
        return anchor.clone().add(offset.x.toDouble(), offset.y.toDouble(), offset.z.toDouble())
    }
    fun block(key: String, material: Material, x: Float, y: Float, w: Float, h: Float, d: Float) {
        val scale = Vector3f(w, h, d)
        val shift = facing.transform(Vector3f(scale).mul(-.5f))
        val pose = ScenePose(at(x, y, 0f), Transformation(shift, facing, scale, Quaternionf()))
        add(ScenePart.Block(key, pose, style, material.createBlockData()))
    }
    block("tray", Material.WARPED_PLANKS, 0f, .032f, .656f, .064f, .44f)
    block("tray-liner", Material.CYAN_TERRACOTTA, 0f, .07f, .59f, .012f, .377f)
    for (side in intArrayOf(-1, 1)) {
        block("tray-handle-$side", Material.CUT_COPPER, side * .362f, .055f, .084f, .049f, .156f)
    }
    // At eye level a second row would hide the catch. Stagger one fan across the full width instead.
    val size = when (products.size) {
        4 -> .18f
        3 -> .222f
        else -> .26f
    }
    products.forEachIndexed { index, product ->
        val x = (index - (products.size - 1) * .5f) * size * .875f
        val z = if (index % 2 == 0) .038f else -.038f
        val rotation = Quaternionf(facing).rotateY(-x * .77f).rotateX(-.79f)
        val pose = ScenePose(at(x, .076f + .29f * size, z),
            Transformation(Vector3f(), rotation, Vector3f(size), Quaternionf()))
        add(ScenePart.Item("tray-food-$index", pose, style, product, ItemDisplay.ItemDisplayTransform.NONE))
    }
}

package ru.arc.itemcatalog

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.Recipe
import org.bukkit.inventory.ShapelessRecipe

/** ArcEvents registers these recipes with Bukkit, outside the ItemsAdder recipe index. */
internal fun ammoBoxIngredients(id: String, recipe: (NamespacedKey) -> Recipe?): String? {
    val key = when (id) {
        "arc:firearm_ammo_box" -> "ammo_box_light"
        "arc:firearm_ammo_box_heavy" -> "ammo_box_heavy"
        "arc:firearm_ammo_box_launcher" -> "ammo_box_launcher"
        else -> return null
    }
    val registered = recipe(NamespacedKey("arcevents", key)) as? ShapelessRecipe ?: return null
    val inputs = registered.ingredientList
    val ingots = inputs.count { it.type == Material.IRON_INGOT }
    val nuggets = inputs.count { it.type == Material.IRON_NUGGET }
    if (nuggets == 0 || ingots + nuggets != inputs.size || registered.result.type != Material.PAPER) return null

    // At most nine ingredients fit on the workbench.
    val nugget = when (nuggets) {
        1 -> "самородок"
        in 2..4 -> "самородка"
        else -> "самородков"
    }
    if (ingots == 0) {
        val iron = if (nuggets == 1) "железный" else "железных"
        return "Верстак · $nuggets $iron $nugget"
    }
    val ingot = when (ingots) {
        1 -> "слиток"
        in 2..4 -> "слитка"
        else -> "слитков"
    }
    return "Верстак · $ingots $ingot и $nuggets $nugget железа"
}

package ru.arc.itemcatalog

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.arc.weaving.ASSEMBLY_ID
import ru.arc.weaving.Cabinet

data class FurnitureRecipe(
    val slots: List<String?>,
    val amount: Int,
    val permission: String?,
    val machine: String? = null,
    val costs: List<Int> = emptyList(),
)

/** Creative unlocks the standard workshop collections, never private plans or catalog grants. */
internal fun FurnitureRecipe.allowed(player: Player): Boolean {
    val node = permission ?: return true
    if (machine == ASSEMBLY_ID && player.gameMode == GameMode.CREATIVE &&
        (node == "ia.user.recipe.itemsadder.furnituresplus" || node == "ia.user.recipe.itemsadder.gardenplus")
    ) return true
    return player.hasPermission(node)
}

internal fun filterFurnitureRecipes(
    recipes: Map<String, FurnitureRecipe>,
    visibleItemIds: List<String>,
    includeCabinets: Boolean = false,
): Map<String, FurnitureRecipe> {
    if (recipes.isEmpty()) return emptyMap()
    val visible = visibleItemIds.toHashSet()
    fun available(recipe: FurnitureRecipe) =
        (recipe.machine == null || recipe.machine in visible) &&
            recipe.slots.none { it != null && ':' in it && it !in visible }

    return buildMap {
        for ((id, recipe) in recipes) {
            if (id in visible && Cabinet.byId(id) == null && available(recipe)) put(id, recipe)
        }
        // Native designs are never advertised as ItemsAdder items or vanilla crafting recipes.
        if (includeCabinets) for (design in Cabinet.entries) {
            if (available(design.recipe)) put(design.id, design.recipe)
        }
    }
}

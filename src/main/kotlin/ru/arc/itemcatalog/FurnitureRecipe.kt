package ru.arc.itemcatalog

data class FurnitureRecipe(
    val slots: List<String?>,
    val amount: Int,
    val permission: String?,
    val machine: String? = null,
    val costs: List<Int> = emptyList(),
)

internal fun filterFurnitureRecipes(
    recipes: Map<String, FurnitureRecipe>,
    visibleItemIds: List<String>,
): Map<String, FurnitureRecipe> {
    if (recipes.isEmpty()) return emptyMap()
    val visible = visibleItemIds.toHashSet()
    return recipes.filter { (result, recipe) ->
        result in visible &&
            (recipe.machine == null || recipe.machine in visible) &&
            recipe.slots.none { it != null && ':' in it && it !in visible }
    }
}

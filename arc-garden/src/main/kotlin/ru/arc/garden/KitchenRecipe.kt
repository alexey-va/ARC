package ru.arc.garden

import org.bukkit.Material

internal enum class KitchenStation(
    override val furnitureId: String, override val title: String, val seconds: Int, val action: String, override val price: Int,
) : GardenFixture {
    POT("elitecreatures:forest_camp_pot", "Котелок", 18, "Помешать", 600),
    GRILL("elitecreatures:restaurant_grill_meat", "Гриль", 14, "Перевернуть", 600),
    TABLE("elitecreatures:forest_table_small", "Поварской стол", 10, "Нарезать", 350);

    fun matches(selected: Collection<String>): List<KitchenRecipe> {
        if (selected.distinct().size != selected.size) return emptyList()
        return KitchenRecipe.entries.filter { it.station == this && it.ingredients.containsAll(selected) }
    }
}

internal enum class KitchenRecipe(
    val station: KitchenStation, val title: String, val material: Material, vararg products: String,
) {
    PERCH_SOUP(KitchenStation.POT, "Рыбацкая уха", Material.RABBIT_STEW, "perch_fish", "garlic"),
    COMPOTE(KitchenStation.POT, "Ягодный компот", Material.BEETROOT_SOUP, "strawberry", "blueberry", "apple"),
    CHOWDER(KitchenStation.POT, "Овощная похлёбка", Material.MUSHROOM_STEW, "corn", "cabbage", "tomato"),
    CARP(KitchenStation.GRILL, "Карп с овощами", Material.COOKED_SALMON, "carp_fish", "tomato", "pepper"),
    SARDINE(KitchenStation.GRILL, "Сардина с чесноком", Material.COOKED_COD, "sardine_fish", "garlic"),
    EGGPLANT(KitchenStation.GRILL, "Печёный баклажан", Material.BAKED_POTATO, "eggplant", "pepper"),
    TARTARE(KitchenStation.TABLE, "Тартар из тунца", Material.COOKED_SALMON, "tuna_fish", "tomato", "garlic"),
    FRUIT(KitchenStation.TABLE, "Фруктовый салат", Material.APPLE, "cherry", "grape", "apple"),
    SLAW(KitchenStation.TABLE, "Хрустящий салат", Material.BREAD, "cabbage", "corn", "pepper");

    val ingredients = products.toList()
}

internal fun kitchenLabel(id: String): String = when (id) {
    "perch_fish" -> "Окунь"
    "carp_fish" -> "Карп"
    "sardine_fish" -> "Сардина"
    "tuna_fish" -> "Тунец"
    "apple" -> "Яблоко"
    else -> requireNotNull(gardenPlantLabel(id))
}

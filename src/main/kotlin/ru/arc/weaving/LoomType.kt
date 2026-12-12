package ru.arc.weaving

import ru.arc.itemcatalog.FurnitureRecipe

// The original ItemsAdder ID remains the shared source of the eight unit recipes.
internal const val LOOM_ID = "furnituresplus:fabric_machine_plus"

internal enum class LoomType(
    val id: String,
    val title: String,
    val width: Int,
    val depth: Int,
    val height: Int,
    val goal: Int,
    val batch: Int,
    val travel: Int,
    val radius: Double,
    val price: Int,
) {
    TABLE("furnituresplus:table_loom", "Настольный станок", 1, 1, 2, 7, 1, 32, 0.145, 15_000),
    HOME(LOOM_ID, "Ткацкий станок", 3, 1, 2, 5, 1, 28, 0.13, 25_000),
    BROAD("furnituresplus:broad_loom", "Широкий станок", 5, 2, 3, 7, 2, 27, 0.125, 65_000),
    JACQUARD("furnituresplus:jacquard_loom", "Жаккардовый станок", 7, 3, 4, 9, 3, 24, 0.12, 125_000);

    /** Both the book and the actual exchange count whole batches, even across stacks. */
    fun forBatch(unit: FurnitureRecipe): FurnitureRecipe? {
        if (unit.machine != LOOM_ID || unit.amount !in 1..(64 / batch) ||
            unit.costs.size != 2 || unit.costs.any { it !in 1..64 }
        ) return null
        return unit.copy(amount = unit.amount * batch, costs = unit.costs.map { it * batch })
    }

    companion object {
        fun byId(id: String?): LoomType? = entries.firstOrNull { it.id == id }
    }
}

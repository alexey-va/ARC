package ru.arc.weaving

import ru.arc.itemcatalog.FurnitureRecipe

internal const val ASSEMBLY_ID = "furnituresplus:assembly_bench"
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
    val price: Int,
    val gameTitle: String,
    val instruction: String,
    val product: String = "Ткань",
) {
    TABLE("furnituresplus:table_loom", "Настольный станок", 1, 1, 2, 6, 1, 15_000,
        "Основа", "Натяни нить между штырьками и смотай полотно."),
    HOME(LOOM_ID, "Ткацкий станок", 3, 1, 2, 5, 1, 25_000,
        "Челнок", "Пусти челнок и прибей каждый ряд планкой."),
    BROAD("furnituresplus:broad_loom", "Широкий станок", 5, 2, 3, 4, 2, 65_000,
        "Педали", "Чередуй педали. Пока нити подняты, потяни за шнур."),
    JACQUARD("furnituresplus:jacquard_loom", "Жаккардовый станок", 7, 3, 4, 3, 3, 125_000,
        "Перфокарта", "Пробей отмеченные отверстия слева и поверни колесо справа."),
    CARPENTER("furnituresplus:cutting_bench", "Столярный станок", 3, 2, 2, 3, 1, 20_000,
        "Строгание", "Зажми доску и веди рубанок вдоль неё прицелом.", "Щит"),
    PRESS("furnituresplus:screw_press", "Винтовой пресс", 3, 2, 3, 2, 1, 30_000,
        "Штамповка", "Крути маховик за рукоять. Опусти плиту и подними её обратно.", "Петля"),
    ASSEMBLY(ASSEMBLY_ID, "Сборочный верстак", 3, 2, 3, 1, 1, 25_000,
        "Сборка", "Ставь детали по ромбу. Нажми зажим, когда бегунок между скобками.", "Мебель");

    val isTextile get() = this != CARPENTER && this != PRESS && this != ASSEMBLY
    val recipeMachine get() = if (isTextile) LOOM_ID else id

    /** Both the book and the actual exchange count whole batches, even across stacks. */
    fun forBatch(unit: FurnitureRecipe): FurnitureRecipe? {
        if (this == ASSEMBLY || unit.machine != recipeMachine || unit.amount !in 1..(64 / batch) ||
            unit.costs.size != 2 || unit.costs.any { it !in 1..64 }
        ) return null
        return unit.copy(amount = unit.amount * batch, costs = unit.costs.map { it * batch })
    }

    companion object {
        val textiles = entries.filter { it.isTextile }
        fun byId(id: String?): LoomType? = entries.firstOrNull { it.id == id }
    }
}

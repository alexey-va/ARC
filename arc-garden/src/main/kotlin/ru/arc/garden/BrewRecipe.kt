package ru.arc.garden

internal enum class BrewStation(
    override val title: String, override val price: Int, val seconds: Int,
    val action: String, val kitchen: KitchenStation? = null,
) : GardenFixture {
    KETTLE("Медный котёл", 600, 18, "Помешать"),
    VAT("Бродильный чан", 350, 90, "Стравить пену"),
    STILL("Перегонный куб", 900, 32, "Повернуть вентиль"),
    CASK("Дубовая бочка", 450, 150, "Подбить пробку"),
    HOB("Кухонная плита", 600, KitchenStation.POT.seconds, KitchenStation.POT.action, KitchenStation.POT),
    GRILL("Встроенный гриль", 600, KitchenStation.GRILL.seconds, KitchenStation.GRILL.action, KitchenStation.GRILL),
    PREP("Разделочный стол", 350, KitchenStation.TABLE.seconds, KitchenStation.TABLE.action, KitchenStation.TABLE),
    COUNTER("Столешница", 200, 0, "Осмотреть кухню");

    override val furnitureId get() = "arcgarden:${name.lowercase()}"
}

internal data class BrewDishView(
    val products: List<String>, val recipe: KitchenRecipe?, val progress: Double, val target: Int?,
)

private val hot = listOf(BrewStation.KETTLE)
private val fresh = hot + BrewStation.VAT
private val aged = fresh + BrewStation.CASK
private val clear = fresh + BrewStation.STILL
private val reserve = clear + BrewStation.CASK

/** The IDs are shared with the tavern, arcade, shops and bottles made before the migration. */
internal enum class BrewRecipe(
    val title: String, val alcohol: Int, val color: Int, val stages: List<BrewStation>, vararg products: String,
) {
    WHEATBEER("Пшеничное пиво", 5, 0xF5C45B, fresh, "wheat", "wheat", "wheat"),
    BEER("Пиво", 6, 0xE39B30, aged, "wheat", "wheat", "hop"),
    DARKBEER("Тёмное пиво", 7, 0x783B23, aged, "wheat", "hop", "cocoa_beans"),
    WINE("Виноградное вино", 8, 0xA72A53, aged, "grape", "grape", "sweet_berries"),
    MEAD("Медовуха", 9, 0xFEAE2D, aged, "honeycomb", "sugar_cane", "sugar_cane"),
    AP_MEAD("Яблочная медовуха", 11, 0xE3B44E, aged, "honeycomb", "sugar_cane", "apple"),
    CIDRE("Яблочный сидр", 7, 0xEBBC45, fresh, "apple", "apple", "apple"),
    APPLE_LIQUOR("Яблочный ликёр", 14, 0xFA842D, reserve, "apple", "apple", "sugar"),
    WHISKEY("Виски", 26, 0xC66B20, reserve, "wheat", "wheat", "corn"),
    RUM("Ром", 30, 0xAA4B28, reserve, "sugar_cane", "sugar_cane", "sugar_cane"),
    VODKA("Водка", 20, 0xC9E6F3, clear, "potato", "potato", "potato"),
    SHROOM_VODKA("Грибная водка", 18, 0xB99280, clear, "potato", "red_mushroom", "brown_mushroom"),
    GIN("Джин", 20, 0x85DABF, clear, "wheat", "cornflower", "apple"),
    TEQUILA("Текила", 20, 0xD4D660, reserve, "cactus", "cactus", "cactus"),
    ABSINTHE("Абсент", 42, 0x8FDB55, clear, "short_grass", "short_grass", "sugar"),
    GR_ABSINTHE("Зелёный абсент", 46, 0x34C471, clear, "short_grass", "short_grass", "poisonous_potato"),
    POTATO_SOUP("Картофельный суп", 0, 0xE7C486, hot, "potato", "potato", "garlic"),
    COFFEE("Кофе", -6, 0x753F2B, hot, "cocoa_beans", "cocoa_beans"),
    EGGNOG("Яичный ликёр", 10, 0xF9D888, aged, "egg", "egg", "sugar"),
    G_VODKA("Водка с искрами", 20, 0xF7DB64, clear, "potato", "potato", "gold_nugget"),
    FIRE_WHISKEY("Огненный виски", 28, 0xF0521D, reserve, "wheat", "pepper", "blaze_powder"),
    HOT_CHOC("Горячий шоколад", 0, 0x9D5337, hot, "cookie", "cocoa_beans"),
    ICED_COFFEE("Кофе со льдом", -8, 0xBB9078, hot, "cocoa_beans", "cookie", "snowball"),
    CHERRY("Вишнёвое вино", 9, 0xBD1746, aged, "cherry", "cherry", "grape"),
    BRAMBLE("Ягодный сидр", 6, 0x9450BE, fresh, "apple", "strawberry", "blueberry"),
    ISLAND("Островной ром", 24, 0xF27A86, reserve, "pineapple", "pitaya", "sugar_cane");

    val id = name.lowercase()
    val ingredients = products.toList()

    companion object {
        private val byId = entries.associateBy { it.id }
        fun find(id: String): BrewRecipe? = byId[id.lowercase()]
    }
}

internal data class BrewDrink(val recipe: BrewRecipe, val quality: Int) {
    init { require(quality in 1..10) }
}

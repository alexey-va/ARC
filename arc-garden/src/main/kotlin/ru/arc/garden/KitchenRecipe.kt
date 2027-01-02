package ru.arc.garden

import org.bukkit.Material
import ru.arc.garden.KitchenStation.GRILL
import ru.arc.garden.KitchenStation.POT
import ru.arc.garden.KitchenStation.TABLE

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
    val stages: List<KitchenStation>, val title: String, val material: Material, vararg products: String,
) {
    PERCH_SOUP(listOf(POT), "Рыбацкая уха", Material.RABBIT_STEW, "perch_fish", "garlic"),
    COMPOTE(listOf(POT), "Ягодный компот", Material.BEETROOT_SOUP, "strawberry", "blueberry", "apple"),
    CHOWDER(listOf(POT), "Овощная похлёбка", Material.MUSHROOM_STEW, "corn", "cabbage", "tomato"),
    CARP(listOf(GRILL), "Карп с овощами", Material.COOKED_SALMON, "carp_fish", "tomato", "pepper"),
    SARDINE(listOf(GRILL), "Сардина с чесноком", Material.COOKED_COD, "sardine_fish", "garlic"),
    EGGPLANT(listOf(GRILL), "Печёный баклажан", Material.BAKED_POTATO, "eggplant", "pepper"),
    TARTARE(listOf(TABLE), "Тартар из тунца", Material.COOKED_SALMON, "tuna_fish", "tomato", "garlic"),
    FRUIT(listOf(TABLE), "Фруктовый салат", Material.APPLE, "cherry", "grape", "apple"),
    SLAW(listOf(TABLE), "Хрустящий салат", Material.BREAD, "cabbage", "corn", "pepper"),

    STURGEON_BROTH(listOf(POT), "Бульон из осетра", Material.RABBIT_STEW, "sturgeon_fish", "potato", "pepper"),
    GOLDEN_CHOWDER(listOf(POT), "Золотая похлёбка", Material.MUSHROOM_STEW,
        "gold_fish", "corn", "chinese_cabbage"),
    STEWED_MULLET(listOf(POT), "Кефаль в томате", Material.BEETROOT_SOUP, "mullet_fish", "tomato", "garlic"),
    EGG_DROP_SOUP(listOf(POT), "Яичный суп с капустой", Material.MUSHROOM_STEW, "chinese_cabbage", "egg", "corn"),
    VOID_SOUP(listOf(POT), "Уха из Пустоты", Material.RABBIT_STEW, "salmon_void_fish", "potato", "garlic"),
    RAGOUT(listOf(POT), "Рагу из баклажанов", Material.MUSHROOM_STEW, "eggplant", "potato", "tomato"),
    CHERRY_JAM(listOf(POT), "Вишнёвое варенье", Material.BEETROOT_SOUP, "cherry", "sugar"),
    CORN_CAKES(listOf(POT, GRILL), "Кукурузные биточки", Material.BAKED_POTATO, "corn", "potato", "egg"),
    PIKE_CUTLETS(listOf(POT, GRILL), "Щучьи котлеты", Material.COOKED_COD, "pike_fish", "bread", "egg", "cabbage"),
    CANDIED_PINEAPPLE(listOf(POT, TABLE), "Цукаты из ананаса", Material.MELON_SLICE, "pineapple", "sugar"),
    OCTOPUS_SALAD(listOf(POT, TABLE), "Салат с осьминогом", Material.COOKED_COD,
        "octopus", "tomato", "chinese_cabbage"),
    CABBAGE_ROLLS(listOf(POT, TABLE), "Капустные рулеты", Material.CARROT, "cabbage", "carrot", "garlic"),
    HONEY_APPLE(listOf(POT, TABLE), "Яблоко в меду", Material.APPLE, "apple", "honeycomb"),
    GLAZED_SNAPPER(listOf(POT, GRILL), "Луциан в глазури", Material.COOKED_SALMON,
        "red_snapper_fish", "honeycomb", "garlic"),
    OCTOPUS_BURGER(listOf(POT, GRILL, TABLE), "Бургер с осьминогом", Material.BREAD,
        "octopus", "bread", "cabbage", "pepper"),
    FISH_ZRAZY(listOf(POT, TABLE, GRILL), "Зразы с карпом", Material.BAKED_POTATO,
        "carp_fish", "potato", "egg", "pepper"),
    CHERRY_TOAST(listOf(POT, GRILL, TABLE), "Тост с вишней и какао", Material.BREAD,
        "cherry", "cocoa_beans", "bread"),

    TUNA_STEAK(listOf(GRILL), "Стейк из тунца", Material.COOKED_SALMON, "tuna_fish", "pepper"),
    CHARRED_CATFISH(listOf(GRILL), "Сом на углях", Material.COOKED_COD, "cat_fish", "garlic", "corn"),
    GRAPE_STURGEON(listOf(GRILL), "Осётр с виноградом", Material.COOKED_SALMON,
        "sturgeon_fish", "grape", "pepper"),
    GRILLED_SUNFISH(listOf(GRILL), "Рыба-луна с ананасом", Material.COOKED_COD, "sunfish", "pineapple"),
    HONEY_CORN(listOf(GRILL), "Медовая кукуруза", Material.BAKED_POTATO, "corn", "honeycomb"),
    HOP_BREAD(listOf(GRILL), "Хлеб на хмелю", Material.BREAD, "wheat", "hop"),
    CLAFOUTIS(listOf(GRILL), "Клафути с вишней", Material.PUMPKIN_PIE, "cherry", "wheat", "egg"),
    BRUSCHETTA(listOf(GRILL, TABLE), "Брускетта с томатом", Material.BREAD, "bread", "tomato", "garlic"),
    SMOKY_SOUP(listOf(GRILL, POT), "Уха с дымком", Material.RABBIT_STEW, "cat_fish", "potato", "pepper"),
    PEPPER_SOUP(listOf(GRILL, POT), "Суп из печёных перцев", Material.BEETROOT_SOUP, "pepper", "tomato", "carrot"),
    WOODSKIP_SALAD(listOf(GRILL, TABLE), "Салат с древолазом", Material.COOKED_COD,
        "woodskip_fish", "apple", "chinese_cabbage"),
    SNAPPER_TACO(listOf(GRILL, TABLE), "Тако с луцианом", Material.COOKED_SALMON,
        "red_snapper_fish", "corn", "cabbage"),
    SALMON_TOAST(listOf(GRILL, TABLE), "Тост с лососем Пустоты", Material.BREAD,
        "salmon_void_fish", "hop", "bread"),
    EGGPLANT_DIP(listOf(GRILL, TABLE), "Баклажанная икра", Material.BAKED_POTATO, "eggplant", "garlic", "tomato"),
    FISH_SOLYANKA(listOf(GRILL, TABLE, POT), "Рыбная солянка", Material.RABBIT_STEW,
        "carp_fish", "mullet_fish", "tomato", "cabbage"),
    SHCHI(listOf(GRILL, TABLE, POT), "Щи из печёной капусты", Material.MUSHROOM_STEW,
        "cabbage", "potato", "carrot", "tomato"),
    LAYERED_PERCH(listOf(GRILL, POT, TABLE), "Окунь под шубой", Material.COOKED_COD,
        "perch_fish", "potato", "apple", "egg"),

    VOID_SASHIMI(listOf(TABLE), "Сашими из Пустоты", Material.COOKED_SALMON, "salmon_void_fish", "pineapple"),
    SNAPPER_CEVICHE(listOf(TABLE), "Севиче из луциана", Material.COOKED_SALMON,
        "red_snapper_fish", "pineapple", "pepper"),
    MULLET_HEH(listOf(TABLE), "Хе из кефали", Material.COOKED_COD, "mullet_fish", "carrot", "pepper"),
    BLUE_JELLYFISH(listOf(TABLE), "Медуза по-корейски", Material.COOKED_COD,
        "blue_jellyfish", "garlic", "chinese_cabbage"),
    PINK_SALAD(listOf(TABLE), "Салат «Розовый риф»", Material.COOKED_SALMON, "pink_jellyfish", "pitaya", "grape"),
    SARDINE_SANDWICH(listOf(TABLE), "Бутерброд с сардиной", Material.BREAD, "sardine_fish", "bread", "tomato"),
    HONEY_BERRIES(listOf(TABLE), "Клубника с мёдом", Material.SWEET_BERRIES, "strawberry", "honeycomb"),
    STUFFED_CABBAGE(listOf(TABLE, POT), "Голубцы со щукой", Material.RABBIT_STEW,
        "pike_fish", "chinese_cabbage", "carrot"),
    STUFFED_PEPPER(listOf(TABLE, GRILL), "Фаршированный перец", Material.BAKED_POTATO,
        "pepper", "corn", "garlic", "tomato"),
    DRANIKI(listOf(TABLE, GRILL), "Драники с чесноком", Material.BAKED_POTATO, "potato", "egg", "garlic"),
    VARENYKY(listOf(TABLE, POT), "Вареники с голубикой", Material.BEETROOT_SOUP, "blueberry", "wheat", "egg"),
    NOODLE_SOUP(listOf(TABLE, POT), "Домашняя лапша", Material.MUSHROOM_STEW,
        "wheat", "egg", "chinese_cabbage", "carrot"),
    PIZZA(listOf(TABLE, GRILL), "Пицца маринара", Material.BREAD, "tomato", "garlic", "wheat"),
    GOLDEN_SKEWERS(listOf(TABLE, GRILL), "Золотые шашлычки", Material.COOKED_COD,
        "gold_fish", "pepper", "pineapple"),
    APPLE_PIE(listOf(TABLE, POT, GRILL), "Яблочный пирог", Material.PUMPKIN_PIE, "apple", "wheat", "sugar", "egg"),
    PIKE_PIE(listOf(TABLE, POT, GRILL), "Пирог со щукой", Material.PUMPKIN_PIE,
        "pike_fish", "garlic", "wheat", "egg"),
    BOUILLABAISSE(listOf(TABLE, GRILL, POT), "Буйабес", Material.RABBIT_STEW,
        "perch_fish", "sardine_fish", "tomato", "corn");

    val station = stages.first()
    val ingredients = products.toList()
    val isFish = ingredients.any { kitchenFishLabel(it) != null }
}

internal fun kitchenLabel(id: String): String =
    requireNotNull(kitchenFishLabel(id) ?: kitchenPantryLabel(id) ?: gardenPlantLabel(id))

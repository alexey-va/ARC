package ru.arc.garden

import org.bukkit.Material
import org.bukkit.inventory.ItemStack

/** All changes are made to a detached storage snapshot. The caller commits it only on success. */
internal object BrewSupplies {
    private val vanilla = listOf(
        Material.WHEAT, Material.SWEET_BERRIES, Material.HONEYCOMB, Material.SUGAR_CANE,
        Material.APPLE, Material.SUGAR, Material.POTATO, Material.BROWN_MUSHROOM,
        Material.RED_MUSHROOM, Material.CORNFLOWER, Material.CACTUS, Material.SHORT_GRASS,
        Material.POISONOUS_POTATO, Material.COCOA_BEANS, Material.EGG, Material.GOLD_NUGGET,
        Material.BLAZE_POWDER, Material.COOKIE, Material.SNOWBALL,
    ).associateBy { it.name.lowercase() }
    private val crops = setOf("hop", "corn", "grape", "garlic", "cherry", "blueberry", "pineapple", "pitaya", "strawberry", "pepper")

    private fun ingredient(stack: ItemStack): String? {
        if (stack.amount <= 0 || stack.type.isAir) return null
        val plain = vanilla[stack.type.name.lowercase()]
        if (plain != null && stack.isSimilar(ItemStack(plain))) return plain.name.lowercase()
        if (stack.type != Material.APPLE) return null
        val crop = KitchenFood.read(stack) ?: return null
        return crop.id.takeIf { crop.trophyMm == null && it in crops }
    }

    fun debit(contents: Array<out ItemStack?>, recipe: BrewRecipe): Array<ItemStack?>? {
        val after = Array(contents.size) { contents[it]?.clone() }
        for (id in recipe.ingredients) {
            val slot = after.indexOfFirst { it != null && ingredient(it) == id }
            if (slot < 0) return null
            val stack = checkNotNull(after[slot])
            if (stack.amount == 1) after[slot] = null else stack.amount--
        }
        return after
    }

    fun fill(contents: Array<out ItemStack?>, slot: Int, drink: BrewDrink): Array<ItemStack?>? {
        val bottle = contents.getOrNull(slot) ?: return null
        if (bottle.amount < 1 || !bottle.isSimilar(ItemStack(Material.GLASS_BOTTLE))) return null
        val after = Array(contents.size) { contents[it]?.clone() }
        val product = BrewItems.create(drink).asOne()
        if (bottle.amount == 1) {
            after[slot] = product
            return after
        }
        checkNotNull(after[slot]).amount--
        val merge = after.indexOfFirst { it != null && it.isSimilar(product) && it.amount < it.maxStackSize }
        if (merge >= 0) {
            checkNotNull(after[merge]).amount++
            return after
        }
        val empty = after.indexOfFirst { it == null || it.type.isAir }
        if (empty < 0) return null
        after[empty] = product
        return after
    }
}

internal fun brewLabel(id: String): String = when (id) {
    "wheat" -> "Пшеница"
    "hop" -> "Хмель"
    "corn" -> "Кукуруза"
    "grape" -> "Виноград"
    "sweet_berries" -> "Сладкие ягоды"
    "honeycomb" -> "Соты"
    "sugar_cane" -> "Сахарный тростник"
    "apple" -> "Яблоко"
    "sugar" -> "Сахар"
    "potato" -> "Картофель"
    "brown_mushroom" -> "Коричневый гриб"
    "red_mushroom" -> "Красный гриб"
    "cornflower" -> "Василёк"
    "cactus" -> "Кактус"
    "short_grass" -> "Короткая трава"
    "poisonous_potato" -> "Ядовитый картофель"
    "garlic" -> "Чеснок"
    "cocoa_beans" -> "Какао-бобы"
    "egg" -> "Яйцо"
    "gold_nugget" -> "Золотой самородок"
    "blaze_powder" -> "Огненный порошок"
    "cookie" -> "Печенье"
    "snowball" -> "Снежок"
    "cherry" -> "Вишня"
    "blueberry" -> "Голубика"
    "pineapple" -> "Ананас"
    "pitaya" -> "Питайя"
    "strawberry" -> "Клубника"
    "pepper" -> "Перец"
    else -> id
}

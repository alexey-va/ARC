package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.persistence.PersistentDataType
import ru.arc.ui.ControlIcons

internal enum class BackpackModuleType(
    val label: String,
    val effect: String,
    val ingredient: Material,
    val ingredientName: String,
) {
    COLLECTOR("Автосбор", "Складывает добычу по фильтру.", Material.HOPPER, "Воронка"),
    COMPACTOR("Уплотнитель", "Собирает слитки и самоцветы в блоки.", Material.PISTON, "Поршень"),
    BUILDER("Строитель", "Пополняет блоки в руке при стройке.", Material.BRICK, "Кирпич"),
    UNLOADER("Разгрузчик", "Переносит в сундук похожие вещи.", Material.CHEST, "Сундук"),
    ;

    val key = NamespacedKey("arc", "backpack_module_${name.lowercase()}")

    fun item() = ItemStack(Material.ECHO_SHARD).apply {
        check(editMeta { meta ->
            meta.itemModel = ingredient.key
            meta.setMaxStackSize(1)
            meta.setEnchantmentGlintOverride(true)
            meta.displayName(line("Улучшение «$label»", 0xf4bd6a))
            meta.lore(buildList {
                add(line(""))
                add(line(effect, 0x85dfc4))
                when (this@BackpackModuleType) {
                    COLLECTOR -> add(line("Настройте фильтр в «Улучшениях»."))
                    COMPACTOR -> {
                        add(line("Железо, золото, медь, алмазы,"))
                        add(line("изумруды. Из 9 предметов — 1 блок."))
                    }
                    BUILDER -> add(line("Берёт такие же блоки из рюкзака."))
                    UNLOADER -> add(ControlIcons.render(line("Shift + ПКМ в открытом сундуке.")))
                }
                add(line(""))
                add(line("Настройки рюкзака → Улучшения"))
                add(line("Работает в надетом рюкзаке."))
            })
            meta.persistentDataContainer.set(MARKER, PersistentDataType.STRING, key.key)
        })
    }

    fun recipe() = ShapedRecipe(key, item()).apply {
        shape("IRI", "LCL", "IRI")
        for ((symbol, material) in mapOf('I' to Material.IRON_INGOT, 'R' to Material.REDSTONE,
            'L' to Material.LEATHER, 'C' to ingredient)) {
            setIngredient(symbol, RecipeChoice.ExactChoice(ItemStack(material)))
        }
    }

    companion object {
        const val SLOTS = 4
        private val MARKER = NamespacedKey("arc", "backpack_module")
        private fun line(text: String, color: Int = 0xb8b8b8) =
            Component.text(text, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

        fun of(item: ItemStack?): BackpackModuleType? {
            if (item == null || item.type != Material.ECHO_SHARD || item.amount != 1 || item.maxStackSize != 1) return null
            val data = item.persistentDataContainer
            if (!data.has(MARKER, PersistentDataType.STRING)) return null
            val id = data.get(MARKER, PersistentDataType.STRING)
            return entries.firstOrNull { it.key.key == id && item.itemMeta.itemModel == it.ingredient.key }
        }
    }
}

internal enum class BackpackFilterMode(val label: String) {
    ALLOW("Только из списка"),
    DENY("Всё, кроме списка"),
    MATCH_CONTENTS("По содержимому");

    fun accepts(item: ItemStack, samples: Array<ItemStack?>, cargo: Array<ItemStack?>): Boolean {
        val references = if (this == MATCH_CONTENTS) cargo else samples
        val match = references.any { it != null && !it.isEmpty && it.isSimilar(item) }
        return if (this == DENY) !match else match
    }

    companion object {
        const val SAMPLES = 9
    }
}

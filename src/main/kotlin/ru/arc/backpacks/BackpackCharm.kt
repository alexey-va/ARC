package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.persistence.PersistentDataType

internal enum class BackpackCharm(
    val label: String,
    val effect: String,
    val model: Material,
    val ingredient: Material,
    val ingredientName: String,
    private val color: Int,
    private val attribute: () -> Attribute,
    bonus: Double,
) {
    STEP("Высокий шаг", "Высота шага +0,45 блока", Material.RABBIT_FOOT, Material.CARROT, "Морковь",
        0xffca77, { Attribute.STEP_HEIGHT }, 0.45),
    FALL("Мягкая посадка", "Падение без урона +3 блока", Material.FEATHER, Material.FEATHER, "Перо",
        0xd5baff, { Attribute.SAFE_FALL_DISTANCE }, 3.0),
    WATER("Пловец", "Подвижность в воде +0,25", Material.NAUTILUS_SHELL, Material.KELP, "Ламинария",
        0x84dcff, { Attribute.WATER_MOVEMENT_EFFICIENCY }, 0.25),
    SNEAK("Тихий ход", "Скорость в присяде +0,15", Material.RABBIT_HIDE, Material.LEATHER, "Кожа",
        0xffb49d, { Attribute.SNEAKING_SPEED }, 0.15),
    ;

    val key = NamespacedKey("arc", "backpack_charm_${name.lowercase()}")
    private val modifier = AttributeModifier(key, bonus, AttributeModifier.Operation.ADD_NUMBER)

    // The model also identifies charms already equipped before their ingredients changed.
    fun item(): ItemStack = ItemStack(Material.ECHO_SHARD).apply {
        check(editMeta { meta ->
            meta.itemModel = model.key
            meta.setMaxStackSize(1)
            meta.setEnchantmentGlintOverride(true)
            meta.displayName(line("Чарм «$label»", color))
            meta.lore(listOf(
                line(""),
                line(effect, 0x85dfc4),
                line(""),
                line("Действует в слоте для чармов,"),
                line("пока рюкзак надет."),
            ))
            meta.persistentDataContainer.set(MARKER, PersistentDataType.STRING, key.key)
        })
    }

    fun recipe(): ShapedRecipe = ShapedRecipe(key, item()).apply {
        shape(" S ", "GCG", " S ")
        setIngredient('S', RecipeChoice.ExactChoice(ItemStack(Material.STRING)))
        setIngredient('G', RecipeChoice.ExactChoice(ItemStack(Material.GOLD_NUGGET)))
        setIngredient('C', RecipeChoice.ExactChoice(ItemStack(ingredient)))
    }

    companion object {
        const val SLOTS = 3
        private val MARKER = NamespacedKey("arc", "backpack_charm")

        private fun line(text: String, color: Int = 0xb8b8b8) =
            Component.text(text, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

        fun of(item: ItemStack?): BackpackCharm? {
            if (item == null || item.type != Material.ECHO_SHARD || item.amount != 1 || item.maxStackSize != 1) return null
            val data = item.persistentDataContainer
            if (!data.has(MARKER, PersistentDataType.STRING)) return null
            val id = data.get(MARKER, PersistentDataType.STRING)
            return entries.firstOrNull { it.key.key == id && item.itemMeta.itemModel == it.model.key }
        }

        fun applyTo(player: Player, equipped: Set<BackpackCharm>) {
            for (charm in entries) {
                val attribute = player.getAttribute(charm.attribute()) ?: continue
                val current = attribute.getModifier(charm.key)
                val desired = charm.modifier.takeIf { equipped.size <= SLOTS && charm in equipped }
                if (current == desired) continue
                if (current != null) attribute.removeModifier(charm.key)
                if (desired != null) attribute.addTransientModifier(desired)
            }
        }
    }
}

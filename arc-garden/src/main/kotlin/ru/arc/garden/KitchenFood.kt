package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.persistence.PersistentDataType

internal data class KitchenIngredient(val id: String, val trophyMm: Int? = null, val quality: Int = 0)

internal object KitchenFood {
    private val dish = NamespacedKey("arcgarden", "dish")
    private val produce = buildMap {
        for (crop in GardenRules.crops.keys) {
            if (crop == "apple") continue
            put("customcrops:$crop", KitchenIngredient(crop))
            put("customcrops:${crop}_silver_star", KitchenIngredient(crop, quality = 1))
            put("customcrops:${crop}_golden_star", KitchenIngredient(crop, quality = 2))
        }
    }

    // ArcFishing's current catch format, including both the sale and the trophy variants.
    private val species = NamespacedKey("arcfishing", "species")
    private val length = NamespacedKey("arcfishing", "length_mm")
    private val version = NamespacedKey("arcfishing", "version")
    private val spawn = NamespacedKey("arcfishing", "spawn")
    private val fishingKeys = setOf(species, length, version, spawn)
    private data class Fish(val model: Int, val mm: IntRange)
    private val fish = mapOf(
        "perch_fish" to Fish(50010, 100..500),
        "carp_fish" to Fish(50019, 200..1000),
        "sardine_fish" to Fish(50016, 80..250),
        "tuna_fish" to Fish(50001, 400..1800),
    )

    fun read(stack: ItemStack): KitchenIngredient? {
        if (stack.amount <= 0) return null
        return when (stack.type) {
            Material.COD -> readCatch(stack.itemMeta)
            Material.APPLE -> readProduce(stack)
            else -> null
        }
    }

    private fun readProduce(stack: ItemStack): KitchenIngredient? {
        if (!stack.itemMeta.hasItemName() && stack.isSimilar(ItemStack(Material.APPLE))) return KitchenIngredient("apple")
        if (stack.itemMeta.persistentDataContainer.has(dish)) return null
        val id = CustomStack.byItemStack(stack)?.namespacedID ?: return null
        val ingredient = produce[id] ?: return null
        // A registered model alone is not enough. Compare the entire installed harvest, ignoring only count.
        val template = prototype(id) ?: return null
        return ingredient.takeIf { stack.isSimilar(template) }
    }

    private fun prototype(id: String): ItemStack? =
        CustomStack.getInstance(id)?.takeIf { it.namespacedID == id }?.itemStack

    private fun readCatch(meta: ItemMeta): KitchenIngredient? {
        if (meta.hasCustomName() || meta.hasEnchants() || meta.hasItemModel()) return null
        val tags = meta.persistentDataContainer
        if (tags.keys.any { it !in fishingKeys }) return null
        if (!tags.has(version, PersistentDataType.INTEGER) || tags.get(version, PersistentDataType.INTEGER) != 1) return null
        if (!tags.has(species, PersistentDataType.STRING) || !tags.has(length, PersistentDataType.INTEGER)) return null
        val id = tags.get(species, PersistentDataType.STRING) ?: return null
        val kind = fish[id] ?: return null
        val mm = tags.get(length, PersistentDataType.INTEGER) ?: return null
        if (mm !in kind.mm) return null
        val model = meta.customModelDataComponent
        if (model.floats.singleOrNull() != kind.model.toFloat() ||
            model.flags.isNotEmpty() || model.strings.isNotEmpty() || model.colors.isNotEmpty()) return null
        if (!meta.hasItemName()) return null
        val name = meta.itemName()
        if (PlainTextComponentSerializer.plainText().serialize(name) != kitchenLabel(id)) return null
        if (!tags.has(spawn)) return KitchenIngredient(id, trophyMm = mm)
        if (!tags.has(spawn, PersistentDataType.BYTE) || tags.get(spawn, PersistentDataType.BYTE) != 1.toByte()) return null
        return KitchenIngredient(id)
    }

    fun example(id: String): ItemStack? {
        if (id == "apple") return ItemStack(Material.APPLE)
        if (id in fish) return ItemStack(if (id == "tuna_fish") Material.SALMON else Material.COD)
        val key = "customcrops:$id"
        if (produce[key]?.quality != 0) return null
        return prototype(key)?.asOne()
    }

    fun serve(recipe: KitchenRecipe): ItemStack {
        // Native food keeps its nutrition, eating animation and use remainder through inventory sync.
        val meal = ItemStack(recipe.material)
        val ingredients = recipe.ingredients.joinToString(", ") { kitchenLabel(it).lowercase() }
            .replaceFirstChar { it.uppercase() }
        meal.editMeta { meta ->
            meta.itemName(text(recipe.title, 0xffdb87))
            meta.lore(listOf(text("", 0xb8b8b8), text(ingredients, 0xb8b8b8)))
            meta.persistentDataContainer.set(dish, PersistentDataType.STRING, "1:${recipe.name.lowercase()}")
        }
        return meal
    }

    private fun text(value: String, rgb: Int) = Component.text(value, TextColor.color(rgb))
        .decoration(TextDecoration.ITALIC, false)
}

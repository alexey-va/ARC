package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import io.papermc.paper.datacomponent.DataComponentTypes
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

// Species.regular from ArcFishing. Lengths in the version 1 item are whole millimetres.
private data class KitchenFish(val title: String, val model: Int, val mm: IntRange)
private val fish = mapOf(
    "tuna_fish" to KitchenFish("Тунец", 50001, 400..1800),
    "pike_fish" to KitchenFish("Щука", 50004, 250..1400),
    "gold_fish" to KitchenFish("Золотая рыбка", 50007, 30..250),
    "perch_fish" to KitchenFish("Окунь", 50010, 100..500),
    "mullet_fish" to KitchenFish("Кефаль", 50013, 200..700),
    "sardine_fish" to KitchenFish("Сардина", 50016, 80..250),
    "carp_fish" to KitchenFish("Карп", 50019, 200..1000),
    "cat_fish" to KitchenFish("Сом", 50022, 300..2500),
    "octopus" to KitchenFish("Осьминог", 50025, 100..1500),
    "sunfish" to KitchenFish("Рыба-луна", 50028, 400..2400),
    "red_snapper_fish" to KitchenFish("Красный луциан", 50031, 150..950),
    "salmon_void_fish" to KitchenFish("Лосось Пустоты", 50034, 250..1100),
    "woodskip_fish" to KitchenFish("Древолаз", 50037, 100..450),
    "sturgeon_fish" to KitchenFish("Осётр", 50040, 500..2200),
    "blue_jellyfish" to KitchenFish("Синяя медуза", 50043, 20..350),
    "pink_jellyfish" to KitchenFish("Розовая медуза", 50046, 30..450),
)

private val pantry = mapOf(
    Material.APPLE to "Яблоко",
    Material.WHEAT to "Пшеница",
    Material.BREAD to "Хлеб",
    Material.SUGAR to "Сахар",
    Material.EGG to "Яйцо",
    Material.COCOA_BEANS to "Какао-бобы",
    Material.CARROT to "Морковь",
    Material.POTATO to "Картофель",
    Material.HONEYCOMB to "Соты",
)
private val pantryById = pantry.keys.associateBy { it.name.lowercase() }

internal fun kitchenFishLabel(id: String): String? = fish[id]?.title
internal fun kitchenPantryLabel(id: String): String? = pantryById[id]?.let(pantry::get)

internal object KitchenFood {
    private val dish = NamespacedKey("arcgarden", "dish")
    private val byId = KitchenRecipe.entries.associateBy { it.name.lowercase() }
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

    fun read(stack: ItemStack): KitchenIngredient? {
        if (stack.amount <= 0) return null
        val type = stack.type
        if (type == Material.COD) return readCatch(stack.itemMeta)
        if (type !in pantry) return null
        if (!stack.itemMeta.hasItemName() && stack.isSimilar(ItemStack(type))) {
            return KitchenIngredient(type.name.lowercase())
        }
        // ItemsAdder represents all our other harvests as apples, including both star grades.
        return if (type == Material.APPLE) readProduce(stack) else null
    }

    private fun readProduce(stack: ItemStack): KitchenIngredient? {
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
        if (PlainTextComponentSerializer.plainText().serialize(name) != kind.title) return null
        if (!tags.has(spawn)) return KitchenIngredient(id, trophyMm = mm)
        if (!tags.has(spawn, PersistentDataType.BYTE) || tags.get(spawn, PersistentDataType.BYTE) != 1.toByte()) return null
        return KitchenIngredient(id)
    }

    fun example(id: String): ItemStack? {
        pantryById[id]?.let { return ItemStack(it) }
        // Display the actual resource-pack sprite, without a catch identity or a length.
        fish[id]?.let { kind ->
            return ItemStack(Material.COD).apply {
                editMeta { meta ->
                    meta.itemName(text(kind.title, 0x86d9ff))
                    val model = meta.customModelDataComponent.apply { floats = listOf(kind.model.toFloat()) }
                    meta.setCustomModelDataComponent(model)
                }
            }
        }
        val key = "customcrops:$id"
        if (produce[key]?.quality != 0) return null
        return prototype(key)?.asOne()
    }

    fun serve(recipe: KitchenRecipe, marks: Int = 0, quality: Int = 0): ItemStack {
        require(quality in 0..recipe.maxQuality)
        val benefits = recipe.benefits(marks, quality)
        val meal = ItemStack(recipe.material)
        val ingredients = recipe.ingredients.joinToString(", ") { kitchenLabel(it).lowercase() }
            .replaceFirstChar { it.uppercase() }
        meal.editMeta { meta ->
            meta.itemName(text(recipe.title, 0xffdb87))
            meta.lore(buildList {
                add(text("", 0xb8b8b8))
                add(text(ingredients, 0xb8b8b8))
                add(text("${benefits.grade} · ${benefits.minutes} мин", 0xffdb87))
                for (effect in benefits.effects) add(text("${effect.title} I", 0x85dfc4))
                add(text("В мирах Выживания", 0xb8b8b8))
                if (marks == recipe.stages.size * KitchenBeat.entries.size) add(text("★ Мастерская подача", 0xffdb87))
            })
            meta.persistentDataContainer.set(dish, PersistentDataType.STRING, token(recipe, marks, quality))
        }
        // Change just the hunger gate. Vanilla keeps the nutrition, saturation, animation and bowl remainder.
        meal.getData(DataComponentTypes.FOOD)?.let { food ->
            meal.setData(DataComponentTypes.FOOD, food.toBuilder().canAlwaysEat(true))
        }
        return meal
    }

    private fun token(recipe: KitchenRecipe, marks: Int, quality: Int) = "2:${recipe.name.lowercase()}:$marks:$quality"

    /** Only the server-issued V2 stack qualifies. The buff list and time always come from the recipe. */
    fun servingBenefits(stack: ItemStack): KitchenBenefits? {
        if (stack.amount <= 0 || !stack.type.isEdible || !stack.hasItemMeta()) return null
        val meta = stack.itemMeta
        val tags = meta.persistentDataContainer
        if (!tags.has(dish, PersistentDataType.STRING)) return null
        val token = tags.get(dish, PersistentDataType.STRING) ?: return null
        if (token.length !in 7..64) return null
        val fields = token.split(':', limit = 5)
        if (fields.size != 4 || fields[0] != "2") return null
        val recipe = byId[fields[1]] ?: return null
        if (stack.type != recipe.material || meta.itemName() != text(recipe.title, 0xffdb87)) return null
        val marks = fields[2].toIntOrNull() ?: return null
        val quality = fields[3].toIntOrNull() ?: return null
        if (marks !in 0..recipe.stages.size * KitchenBeat.entries.size || quality !in 0..recipe.maxQuality) return null
        if (token != token(recipe, marks, quality)) return null
        if (!stack.isSimilar(serve(recipe, marks, quality))) return null
        return recipe.benefits(marks, quality)
    }

    private fun text(value: String, rgb: Int) = Component.text(value, TextColor.color(rgb))
        .decoration(TextDecoration.ITALIC, false)
}

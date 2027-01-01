package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class KitchenFoodTest : FunSpec({
    test("garden produce matches the complete registered stack at each quality and ignores only amount") {
        withFood {
            mockkStatic(CustomStack::class) {
                val registry = mutableMapOf<String, CustomStack>()
                val marker = NamespacedKey("itemsadder", "fixture")
                every { CustomStack.getInstance(any()) } answers { registry[firstArg<String>()] }
                every { CustomStack.byItemStack(any()) } answers {
                    val tags = firstArg<ItemStack>().itemMeta.persistentDataContainer
                    tags.get(marker, PersistentDataType.STRING)?.let(registry::get)
                }
                fun prototype(id: String): ItemStack {
                    val key = "customcrops:$id"
                    val template = ItemStack(Material.APPLE).apply {
                        editMeta {
                            it.itemName(Component.text(id))
                            it.persistentDataContainer.set(marker, PersistentDataType.STRING, key)
                        }
                    }
                    registry[key] = mockk {
                        every { namespacedID } returns key
                        every { itemStack } returns template
                    }
                    return template
                }

                for (id in GardenRules.crops.keys - "apple") {
                    for ((grade, suffix) in listOf("", "_silver_star", "_golden_star").withIndex()) {
                        val template = prototype(id + suffix)
                        val held = template.clone().apply { amount = 9 }
                        KitchenFood.read(held) shouldBe KitchenIngredient(id, quality = grade)
                        held.amount shouldBe 9
                        template.amount shouldBe 1
                    }
                    val preview = checkNotNull(KitchenFood.example(id))
                    preview.amount = 2
                    KitchenFood.example(id)?.amount shouldBe 1
                }
                KitchenFood.read(prototype("golden_tomato")) shouldBe null
                KitchenFood.read(prototype("tomato_seeds")) shouldBe null
                KitchenFood.read(prototype("apple")) shouldBe null
                val tomato = prototype("tomato")
                KitchenFood.read(tomato.clone().apply { editMeta { it.customName(Component.text("Томат")) } }) shouldBe null
                KitchenFood.read(tomato.clone().apply {
                    editMeta { it.persistentDataContainer.set(NamespacedKey("other", "lock"), PersistentDataType.BYTE, 1) }
                }) shouldBe null
                registry.clear()
                KitchenFood.read(tomato) shouldBe null
                KitchenFood.example("tomato") shouldBe null
                KitchenFood.read(ItemStack(Material.APPLE, 8)) shouldBe KitchenIngredient("apple")
                val fake = ItemStack(Material.APPLE).apply { editMeta { it.itemName(Component.text("Яблоко")) } }
                KitchenFood.read(fake) shouldBe null
            }
        }
    }

    test("only the four recipe species enter the kitchen and only Survival fish carry a trophy warning") {
        withFood {
            for ((id, model, mm) in listOf(
                Triple("perch_fish", 50010, 100), Triple("carp_fish", 50019, 1000),
                Triple("sardine_fish", 50016, 80), Triple("tuna_fish", 50001, 1800),
            )) {
                KitchenFood.read(caughtFish(id, model, mm)) shouldBe KitchenIngredient(id, trophyMm = mm)
                KitchenFood.read(caughtFish(id, model, mm) {
                    it.persistentDataContainer.set(spawn, PersistentDataType.BYTE, 1)
                }) shouldBe KitchenIngredient(id)
                KitchenFood.read(checkNotNull(KitchenFood.example(id))) shouldBe null
            }
            KitchenFood.read(ItemStack(Material.COD)) shouldBe null
            KitchenFood.read(ItemStack(Material.CARROT)) shouldBe null
            KitchenFood.read(ItemStack(Material.BREAD)) shouldBe null
            KitchenFood.read(ItemStack(Material.HONEY_BOTTLE)) shouldBe null
            KitchenFood.read(caughtFish("perch_fish", 50001, 400)) shouldBe null
            KitchenFood.read(caughtFish("perch_fish", 50010, 99)) shouldBe null
            KitchenFood.read(caughtFish("perch_fish", 50010, 501)) shouldBe null
            KitchenFood.read(caughtFish {
                it.setCustomModelDataComponent(it.customModelDataComponent.apply { strings = listOf("counterfeit") })
            }) shouldBe null
            KitchenFood.read(caughtFish { it.itemName(Component.text("Карп")) }) shouldBe null
            KitchenFood.read(caughtFish { it.customName(Component.text("Окунь")) }) shouldBe null
            KitchenFood.read(caughtFish { it.persistentDataContainer.remove(species) }) shouldBe null
            KitchenFood.read(caughtFish { it.persistentDataContainer.set(species, PersistentDataType.STRING, "skoren") }) shouldBe null
            KitchenFood.read(caughtFish { it.persistentDataContainer.set(version, PersistentDataType.INTEGER, 2) }) shouldBe null
            KitchenFood.read(caughtFish { it.persistentDataContainer.set(length, PersistentDataType.STRING, "300") }) shouldBe null
            KitchenFood.read(caughtFish { it.persistentDataContainer.set(spawn, PersistentDataType.STRING, "1") }) shouldBe null
            KitchenFood.read(caughtFish { it.persistentDataContainer.set(spawn, PersistentDataType.BYTE, 0) }) shouldBe null
            KitchenFood.read(caughtFish {
                it.persistentDataContainer.set(NamespacedKey("owner", "locked"), PersistentDataType.BYTE, 1)
            }) shouldBe null
        }
    }

    test("each dish uses native food, retains its versioned identity and cannot enter another recipe") {
        withFood {
            val plain = PlainTextComponentSerializer.plainText()
            val marker = NamespacedKey("arcgarden", "dish")
            for (recipe in KitchenRecipe.entries) {
                val meal = KitchenFood.serve(recipe)
                meal.amount shouldBe 1
                meal.type shouldBe recipe.material
                meal.type.isEdible shouldBe true
                meal.isSimilar(ItemStack(recipe.material)) shouldBe false
                meal.isSimilar(KitchenFood.serve(recipe)) shouldBe true
                KitchenFood.read(meal) shouldBe null
                val meta = meal.clone().itemMeta
                meta.persistentDataContainer.get(marker, PersistentDataType.STRING) shouldBe "1:${recipe.name.lowercase()}"
                val title = checkNotNull(meta.itemName())
                plain.serialize(title) shouldBe recipe.title
                title.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
                val lore = checkNotNull(meta.lore())
                plain.serialize(lore.first()) shouldBe ""
                plain.serialize(lore[1]).lowercase() shouldBe recipe.ingredients.joinToString(", ") { kitchenLabel(it).lowercase() }
            }
        }
    }
})

private val species = NamespacedKey("arcfishing", "species")
private val length = NamespacedKey("arcfishing", "length_mm")
private val version = NamespacedKey("arcfishing", "version")
private val spawn = NamespacedKey("arcfishing", "spawn")

private fun withFood(check: () -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { check() }
}

private fun caughtFish(
    id: String = "perch_fish", model: Int = 50010, mm: Int = 300, edit: (ItemMeta) -> Unit = {},
): ItemStack {
    // MockBukkit loses the model component on copies. Expose the edited Bukkit meta just as ArcContracts does.
    val meta = ItemStack(Material.COD).itemMeta
    meta.itemName(Component.text(kitchenLabel(id)))
    meta.setCustomModelDataComponent(meta.customModelDataComponent.apply { floats = listOf(model.toFloat()) })
    val tags = meta.persistentDataContainer
    tags.set(version, PersistentDataType.INTEGER, 1)
    tags.set(species, PersistentDataType.STRING, id)
    tags.set(length, PersistentDataType.INTEGER, mm)
    edit(meta)
    return mockk {
        every { type } returns Material.COD
        every { amount } returns 1
        every { itemMeta } returns meta
    }
}

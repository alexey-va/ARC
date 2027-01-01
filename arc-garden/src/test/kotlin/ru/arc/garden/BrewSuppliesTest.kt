package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class BrewSuppliesTest : FunSpec({
    test("every recipe consumes exactly its ingredients including repeated products without modifying storage") {
        withBrewing {
            mockkStatic(CustomStack::class) {
                val registry = mutableMapOf<String, CustomStack>()
                val marker = NamespacedKey("itemsadder", "fixture")
                every { CustomStack.getInstance(any()) } answers { registry[firstArg<String>()] }
                every { CustomStack.byItemStack(any()) } answers {
                    firstArg<ItemStack>().itemMeta.persistentDataContainer
                        .get(marker, PersistentDataType.STRING)?.let(registry::get)
                }

                fun product(id: String, grade: Int = 0): ItemStack {
                    val crop = id in GardenRules.crops && id != "apple"
                    if (!crop) return ItemStack(checkNotNull(Material.matchMaterial(id)))
                    val suffix = listOf("", "_silver_star", "_golden_star")[grade]
                    val key = "customcrops:${id}$suffix"
                    val item = ItemStack(Material.APPLE).apply {
                        editMeta {
                            it.itemName(Component.text(key))
                            it.persistentDataContainer.set(marker, PersistentDataType.STRING, key)
                        }
                    }
                    registry[key] = mockk {
                        every { namespacedID } returns key
                        every { itemStack } returns item
                    }
                    return item
                }

                for (recipe in BrewRecipe.entries) {
                    recipe.ingredients.isNotEmpty() shouldBe true
                    recipe.ingredients.forEach { brewLabel(it).isNotBlank() shouldBe true }
                    for (grade in 0..2) {
                        val storage = recipe.ingredients.groupingBy { it }.eachCount().map { (id, count) ->
                            product(id, grade).apply { amount = count + 1 }
                        }.toTypedArray()
                        val original = storage.map { it.clone() }
                        val result = checkNotNull(BrewSupplies.debit(storage, recipe))
                        result.forEach { stack -> stack?.amount shouldBe 1 }
                        storage.toList() shouldBe original
                        val missing = storage.map { it.clone() }.toTypedArray()
                        missing[0].amount = missing[0].amount - 2
                        BrewSupplies.debit(missing, recipe) shouldBe null
                        storage.toList() shouldBe original
                    }
                }
            }
        }
    }

    test("a renamed or otherwise modified vanilla product cannot pay for a recipe") {
        withBrewing {
            mockkStatic(CustomStack::class) {
                every { CustomStack.byItemStack(any()) } returns null
                val recipe = BrewRecipe.entries.first { "apple" in it.ingredients }
                val storage = recipe.ingredients.map { id ->
                    if (id == "apple") ItemStack(Material.APPLE).apply {
                        editMeta { it.customName(Component.text("Чужое яблоко")) }
                    } else ItemStack(Material.matchMaterial(id) ?: Material.STONE)
                }.toTypedArray()
                BrewSupplies.debit(storage, recipe) shouldBe null
            }
        }
    }

    test("bottling consumes one plain bottle and keeps the original snapshot intact") {
        withBrewing {
            val drink = BrewDrink(BrewRecipe.WHEATBEER, 5)
            val one = arrayOf(ItemStack(Material.GLASS_BOTTLE))
            val served = checkNotNull(BrewSupplies.fill(one, 0, drink))
            served[0]?.isSimilar(BrewItems.create(drink)) shouldBe true
            one[0].type shouldBe Material.GLASS_BOTTLE
            one[0].amount shouldBe 1

            val stack = arrayOf<ItemStack?>(ItemStack(Material.GLASS_BOTTLE, 3), null)
            val split = checkNotNull(BrewSupplies.fill(stack, 0, drink))
            split[0]?.amount shouldBe 2
            split[1]?.isSimilar(BrewItems.create(drink)) shouldBe true
            stack[0]?.amount shouldBe 3
            stack[1] shouldBe null

            val full = arrayOf<ItemStack?>(ItemStack(Material.GLASS_BOTTLE, 3), ItemStack(Material.STONE, 64))
            BrewSupplies.fill(full, 0, drink) shouldBe null
            full[0]?.amount shouldBe 3
            BrewSupplies.fill(full, -1, drink) shouldBe null
            BrewSupplies.fill(full, 2, drink) shouldBe null
            full[0]!!.editMeta { it.customName(Component.text("Моя бутылка")) }
            BrewSupplies.fill(full, 0, drink) shouldBe null
            BrewSupplies.fill(full, 1, drink) shouldBe null
        }
    }
})

private fun withBrewing(check: () -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { check() }
}

package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapelessRecipe

class DrawerCraftingTest : FunSpec({
    test("storage recipes spend the complete frame and never consume a marked barrel or upgrade as vanilla") {
        withWarehouse {
            DrawerItems(plugin).use { items ->
                items.register()
                fun recipe(type: DrawerItem) =
                    plugin.server.getRecipe(NamespacedKey(plugin, type.id)) as ShapelessRecipe
                fun verify(type: DrawerItem, expected: Map<Material, Int>) {
                    val recipe = recipe(type)
                    items.identify(recipe.result) shouldBe type
                    recipe.result.amount shouldBe 1
                    val choices = recipe.choiceList.map { it as RecipeChoice.ExactChoice }
                    choices.groupingBy { it.choices.single().type }.eachCount() shouldBe expected
                    for (choice in choices) {
                        choice.test(ItemStack(choice.choices.single().type)) shouldBe true
                        for (other in listOf(DrawerItem.FOUR, DrawerItem.CONTROLLER, DrawerItem.DOUBLE, DrawerItem.QUADRUPLE, DrawerItem.OCTUPLE)) {
                            choice.test(items.create(other)) shouldBe false
                        }
                    }
                }
                for ((type, size) in mapOf(DrawerItem.ONE to 1, DrawerItem.TWO to 2, DrawerItem.FOUR to 4)) {
                    verify(type, mapOf(Material.BARREL to size, Material.IRON_INGOT to 2,
                        Material.COPPER_BLOCK to 1, Material.REDSTONE to 2))
                }
                verify(DrawerItem.CONTROLLER, mapOf(Material.BLAST_FURNACE to 1, Material.COMPARATOR to 1,
                    Material.COPPER_BLOCK to 2, Material.GOLD_INGOT to 2, Material.REDSTONE to 2, Material.DIAMOND to 1))
                val upgrade = recipe(DrawerItem.QUADRUPLE).choiceList
                upgrade.count { it.test(items.create(DrawerItem.DOUBLE)) } shouldBe 1
                upgrade.none { it.test(ItemStack(Material.IRON_INGOT)) } shouldBe true
            }
        }
    }
})

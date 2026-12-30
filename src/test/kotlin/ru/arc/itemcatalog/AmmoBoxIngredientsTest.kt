package ru.arc.itemcatalog

import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapelessRecipe
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime

class AmmoBoxIngredientsTest {
    @Test
    fun `all three catalog cards show their registered recipe and track a changed ingredient count`() {
        MockBukkitTestRuntime.open().use { runtime ->
            val server = runtime.addPlayer("AmmoCards").server
            fun register(name: String, ingots: Int, nuggets: Int) {
                val recipe = ShapelessRecipe(NamespacedKey("arcevents", "ammo_box_$name"), ItemStack(Material.PAPER))
                repeat(ingots) { recipe.addIngredient(RecipeChoice.ExactChoice(ItemStack(Material.IRON_INGOT))) }
                repeat(nuggets) { recipe.addIngredient(RecipeChoice.ExactChoice(ItemStack(Material.IRON_NUGGET))) }
                server.addRecipe(recipe) shouldBe true
            }
            register("light", 2, 6)
            register("heavy", 1, 3)
            register("launcher", 0, 6)
            ammoBoxIngredients("arc:firearm_ammo_box", server::getRecipe) shouldBe
                "Верстак · 2 слитка и 6 самородков железа"
            ammoBoxIngredients("arc:firearm_ammo_box_heavy", server::getRecipe) shouldBe
                "Верстак · 1 слиток и 3 самородка железа"
            val id = "arc:firearm_ammo_box_launcher"
            ammoBoxIngredients(id, server::getRecipe) shouldBe "Верстак · 6 железных самородков"
            server.removeRecipe(NamespacedKey("arcevents", "ammo_box_launcher")) shouldBe true
            ammoBoxIngredients(id, server::getRecipe) shouldBe null
            register("launcher", 0, 8)
            ammoBoxIngredients(id, server::getRecipe) shouldBe "Верстак · 8 железных самородков"
        }
    }

    @Test
    fun `other items skip the registry and incompatible ingredients do not invent a recipe`() {
        for (id in listOf("arc:firearm_ammo", "other:firearm_ammo_box", "arc:firearm_ammo_box_old", "arc:chair")) {
            ammoBoxIngredients(id) { error("Unexpected lookup for $id") } shouldBe null
        }
        MockBukkitTestRuntime.open().use {
            ammoBoxIngredients("arc:firearm_ammo_box") { key ->
                ShapelessRecipe(key, ItemStack(Material.PAPER))
                    .addIngredient(Material.IRON_NUGGET).addIngredient(Material.GOLD_NUGGET)
            } shouldBe null
        }
    }
}

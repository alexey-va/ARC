package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.inventory.ShapelessRecipe
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackRecipeReloadTest : FunSpec({
    test("unchanged reload preserves all nine registrations even with Paper's per-slot symbols") {
        MockBukkitTestRuntime.open().use { runtime ->
            val plugin = runtime.createSimplePlugin("ARC")
            val server = runtime.server
            val key = NamespacedKey(plugin, "wearable_backpack")
            val starter = checkNotNull(BackpackItems { ItemStack(Material.PAPER) }.starter())
            installBackpackRecipes(plugin, key, starter)

            val keys = listOf(key) + BackpackCharm.entries.map { it.key } + BackpackModuleType.entries.map { it.key }
            val registered = keys.associateWith { id ->
                // MockBukkit retains the supplied object. Recreate Paper's readback before reloading.
                val recipe = (server.getRecipe(id) as ShapedRecipe).withSlotSymbols()
                server.removeRecipe(id) shouldBe true
                server.addRecipe(recipe) shouldBe true
                recipe
            }
            registered.size shouldBe 9
            repeat(2) {
                installBackpackRecipes(plugin, key, starter.clone())
                registered.forEach { (id, original) -> server.getRecipe(id) shouldBeSameInstanceAs original }
            }
        }
    }

    test("reload replaces changed models and ingredients and repairs only missing or superseded recipes") {
        MockBukkitTestRuntime.open().use { runtime ->
            val plugin = runtime.createSimplePlugin("ARC")
            val server = runtime.server
            val key = NamespacedKey(plugin, "wearable_backpack")
            val starter = checkNotNull(BackpackItems { ItemStack(Material.PAPER) }.starter())
            installBackpackRecipes(plugin, key, starter)
            val untouched = checkNotNull(server.getRecipe(BackpackCharm.FALL.key))
            val charm = BackpackCharm.STEP
            val module = BackpackModuleType.COLLECTOR
            val missing = BackpackModuleType.BUILDER
            server.removeRecipe(missing.key) shouldBe true
            server.removeRecipe(charm.key) shouldBe true
            server.addRecipe(charm.recipe().setIngredient('C', RecipeChoice.MaterialChoice(charm.ingredient))) shouldBe true
            server.removeRecipe(module.key) shouldBe true
            server.addRecipe(ShapelessRecipe(module.key, module.item()).addIngredient(module.ingredient)) shouldBe true

            val changed = starter.clone().apply { editMeta { it.itemModel = Material.APPLE.key } }
            installBackpackRecipes(plugin, key, changed)

            server.getRecipe(key)?.result shouldBe changed
            server.getRecipe(missing.key)?.result shouldBe missing.item()
            val repaired = server.getRecipe(charm.key) as ShapedRecipe
            repaired.choiceMap['C'] shouldBe RecipeChoice.ExactChoice(ItemStack(charm.ingredient))
            (server.getRecipe(module.key) as ShapedRecipe).shape.toList() shouldBe module.recipe().shape.toList()
            server.getRecipe(BackpackCharm.FALL.key) shouldBeSameInstanceAs untouched
        }
    }
})

private fun ShapedRecipe.withSlotSymbols(): ShapedRecipe {
    val slots = arrayOf("abc", "def", "ghi")
    val copy = ShapedRecipe(key, result).shape(*slots)
    val choices = choiceMap
    shape.forEachIndexed { y, row ->
        row.forEachIndexed { x, symbol -> choices[symbol]?.let { copy.setIngredient(slots[y][x], it) } }
    }
    return copy
}

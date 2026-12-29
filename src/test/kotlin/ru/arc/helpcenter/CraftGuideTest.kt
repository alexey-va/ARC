package ru.arc.helpcenter

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapelessRecipe
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Test
import ru.arc.backpacks.BackpackCharm
import ru.arc.backpacks.BackpackModuleType
import ru.arc.backpacks.backpackRecipe
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class CraftGuideTest {
    @Test
    fun `the real starter recipe fills nine slots and never accepts a tagged substitute`() {
        MockBukkitTestRuntime.open().use {
            val key = NamespacedKey("arc", "wearable_backpack")
            val starter = ItemStack(Material.BUNDLE)
            val recipe = backpackRecipe(key, starter)
            recipe.shape.toList() shouldBe listOf("LGL", "ICI", "LBL")
            val actual = recipe.choiceMap.mapValues { (_, value) -> (value as RecipeChoice.ExactChoice).choices.single() }
            actual.mapValues { it.value.type } shouldBe mapOf('L' to Material.LEATHER, 'I' to Material.IRON_INGOT,
                'C' to Material.CHEST, 'G' to Material.GOLD_INGOT, 'B' to Material.IRON_BLOCK)
            for ((symbol, sample) in actual) {
                val marked = sample.clone().apply {
                    editPersistentDataContainer { it.set(NamespacedKey("arc", "custom"), PersistentDataType.INTEGER, 1) }
                }
                checkNotNull(recipe.choiceMap[symbol]).test(marked) shouldBe false
            }
            val entry = CraftGuide.Entry(key, "Рюкзак I", Material.BUNDLE, "9 ячеек")
            val shown = checkNotNull(CraftGuide.describe(entry, recipe))
            shown.shape shouldBe listOf("121", "343", "151")
            shown.ingredients.map { it.amount } shouldBe listOf("4", "1", "2", "1", "1")
            recipe.ingredientMap.values.filterNotNull().all { it.amount == 1 } shouldBe true
            recipe.result shouldBe starter
        }
    }

    @Test
    fun `drawers use registered counts and preserve the previous capacity upgrade in place of its base metal`() {
        MockBukkitTestRuntime.open().use {
            val lock = NamespacedKey("arcdrawers", "lock_key")
            val recipe = ShapelessRecipe(lock, ItemStack(Material.TRIPWIRE_HOOK))
                .addIngredient(Material.TRIPWIRE_HOOK).addIngredient(Material.COPPER_INGOT)
            val item = CraftGuide.Entry(lock, "Ключ фиксации", Material.TRIPWIRE_HOOK, "")
            checkNotNull(CraftGuide.describe(item, recipe)).ingredients.last().name shouldBe "Медный слиток"
            val key = NamespacedKey("arcdrawers", "capacity_4")
            val prior = ItemStack(Material.IRON_INGOT).apply {
                editPersistentDataContainer { it.set(NamespacedKey("arcdrawers", "item"), PersistentDataType.STRING, "capacity_2") }
            }
            val actual = ShapelessRecipe(key, ItemStack(Material.GOLD_INGOT))
            repeat(4) { actual.addIngredient(RecipeChoice.ExactChoice(ItemStack(Material.GOLD_INGOT))) }
            actual.addIngredient(RecipeChoice.ExactChoice(prior))
            val shown = checkNotNull(CraftGuide.describe(CraftGuide.Entry(key, "Расширение", Material.GOLD_INGOT, ""), actual))
            shown.shapeless shouldBe true
            shown.ingredients.first().amount shouldBe "4"
            shown.ingredients.last().name shouldBe "Вместимость ×2"
            shown.ingredients.last().recipeKey shouldBe "capacity_2"
            shown.ingredients.map { it.hasGuide } shouldBe listOf(false, true)
            PylonArt.displayGrid(shown).joinToString("").trim() shouldBe "11112"
        }
    }

    @Test
    fun `all nine equipment recipes use live registry entries and chest return is an ordinary action`() {
        MockBukkitTestRuntime.open().use { runtime ->
            val viewer = runtime.addPlayer("GuideTest")
            val server = viewer.server
            val key = NamespacedKey("arc", "wearable_backpack")
            server.addRecipe(backpackRecipe(key, ItemStack(Material.BUNDLE)))
            for (charm in BackpackCharm.entries) server.addRecipe(charm.recipe())
            for (module in BackpackModuleType.entries) server.addRecipe(module.recipe())
            lateinit var screen: PaperDialogScreen
            val guide = CraftGuide(viewer, false) { page, _ -> screen = page }
            val plain = PlainTextComponentSerializer.plainText()
            val all = listOf("backpack") + BackpackCharm.entries.map { it.key.key } + BackpackModuleType.entries.map { it.key.key }
            for (section in all) {
                guide.open(section, {}, true)
                screen.id.startsWith("help.craft.recipe.") shouldBe true
                plain.serialize(screen.body.single().text) shouldContain "Результат"
                if (section.startsWith("backpack_charm_")) {
                    val text = plain.serialize(screen.body.single().text)
                    text shouldContain "средний ряд"
                    text shouldContain "Незеритовый слиток ×2"
                    text shouldContain "Алмазный блок ×2"
                }
                screen.buttons.single { it.id.value == "return_slots" }.closeDialogBeforeAction shouldBe true
                screen.buttons.none { it.id.value.startsWith("part_") } shouldBe true
            }
            guide.open("backpack", {})
            screen.buttons.size shouldBe 1
            screen.buttons.last().id.value shouldBe "extras"
            guide.open("backpack-extras", {})
            screen.buttons.map { it.id.value } shouldBe all.drop(1)
            server.removeRecipe(key)
            guide.open("backpack", {})
            screen.id shouldBe "help.craft.unavailable"
            screen.buttons.isEmpty() shouldBe true
        }
    }
}

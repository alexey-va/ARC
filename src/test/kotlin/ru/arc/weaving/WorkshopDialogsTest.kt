package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class WorkshopDialogsTest : FunSpec({
    val text = PlainTextComponentSerializer.plainText()
    val recipes = WorkshopProduct.entries.associate { product ->
        val costs = when (product) {
            WorkshopProduct.PANEL -> listOf(16, 2)
            WorkshopProduct.HINGE -> listOf(4, 2)
            else -> listOf(24, 2)
        }
        product.id to FurnitureRecipe(product.slots, 1, null, product.machine, costs)
    }
    fun PaperDialogScreen.visible() =
        (listOf(title) + body.map { it.text } + buttons.map { it.label }).joinToString("\n") { text.serialize(it) }

    test("empty hand and empty inventory still show the thread, every exact pigment and the full batch") {
        MockBukkitTestRuntime.open().use {
            for (type in LoomType.textiles) {
                val choices = LoomPattern.available(recipes, type)
                val screen = WorkshopDialogs.fabrics(type, choices, emptyArray()) { _, _ -> error("no click") }
                screen.buttons.size shouldBe 8
                val visible = screen.visible()
                visible.contains("Нить × ${24 * type.batch}") shouldBe true
                visible.contains("Красный краситель × ${2 * type.batch}") shouldBe true
                visible.contains("Осколок аметиста × ${2 * type.batch}") shouldBe true
                visible.contains("Фиолетовый краситель") shouldBe false
                for (choice in choices) {
                    val recipe = WorkshopDialogs.recipe(type, choice, emptyArray(), ItemStack(Material.STICK)) {}
                    recipe.buttons.isEmpty() shouldBe true
                    val details = recipe.visible()
                    details.contains(choice.product.label) shouldBe true
                    details.contains("Нить") shouldBe true
                    withClue("$type · ${choice.product.label} · ${choice.product.second.label}") {
                        details.contains(choice.product.second.label) shouldBe true
                    }
                    details.contains("Не хватает") shouldBe true
                    details.contains("оскол", ignoreCase = true) shouldBe (choice.product == WorkshopProduct.AMETHYST)
                    details.contains("/shop") shouldBe false
                }
            }
        }
    }

    test("one dye short counts plain stacks only, missing and full inventories have no start action") {
        MockBukkitTestRuntime.open().use {
            val type = LoomType.HOME
            val pattern = LoomPattern.available(recipes, type).first()
            val output = ItemStack(Material.STICK)
            val inv = arrayOf<ItemStack?>(ItemStack(Material.STRING, 23), ItemStack(Material.STONE, 64),
                ItemStack(Material.RED_DYE), ItemStack(Material.RED_DYE).apply { editMeta { it.displayName(Component.text("Чужой предмет")) } })
            fun screen() = WorkshopDialogs.recipe(type, pattern, inv, output) {}
            pattern.requirements(inv).map { it.missing } shouldBe listOf(1, 1)
            screen().buttons.size shouldBe 0
            inv[0]!!.amount = 25
            inv[2]!!.amount = 7
            screen().visible().contains("Освободи место") shouldBe true
            screen().buttons.size shouldBe 0
            inv[0]!!.amount = 24
            screen().buttons.single().id.value shouldBe "workshop_start"
            inv.map { it?.amount } shouldBe listOf(24, 64, 7, 1)
        }
    }

    test("each workshop accepts only its own inputs and issues one real item without mutating previews") {
        MockBukkitTestRuntime.open().use {
            for (type in listOf(LoomType.CARPENTER, LoomType.PRESS)) {
                val pattern = LoomPattern.available(recipes, type).single()
                val stock = arrayOfNulls<ItemStack>(2)
                pattern.product.inputs.forEachIndexed { index, supply -> stock[index] = ItemStack(supply.material, pattern.recipe.costs[index]) }
                val result = ItemStack(Material.STICK).apply { editMeta { it.displayName(Component.text(pattern.product.label)) } }
                val screen = WorkshopDialogs.recipe(type, pattern, stock, result) {}
                screen.buttons.single().id.value shouldBe "workshop_start"
                screen.visible().contains("красител", ignoreCase = true) shouldBe false
                (pattern.exchange(stock, result) as LoomPattern.Exchange.Ready).storage.filterNotNull() shouldBe listOf(result)
                stock.map { it?.amount } shouldBe pattern.recipe.costs
            }
        }
    }
})

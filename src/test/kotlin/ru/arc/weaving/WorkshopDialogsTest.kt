package ru.arc.weaving

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.gui.ArcMenus
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.paper.menu.PaperDialogClickContext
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

    test("woven swatches open the exact fabric, then the native start button hands control back to the player") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Weaver")
            val click = mockk<PaperDialogClickContext>()
            every { click.player } returns player
            val type = LoomType.JACQUARD
            val choices = LoomPattern.available(recipes, type)
            val storage = arrayOfNulls<ItemStack>(36)
            var selected: LoomPattern? = null
            var starts = 0
            ArcMenus.configureDialogDecoration("arc:dialog_ui")
            try {
                val screen = WorkshopDialogs.fabrics(type, choices, storage, creative = true) { _, pattern -> selected = pattern }
                screen.id shouldBe "workshop.fabrics"
                screen.body.single().text.iterable(ComponentIteratorType.DEPTH_FIRST)
                    .any { it.font()?.asString() == "arc:dialog_panel_ornate" } shouldBe true
                screen.visible().contains("Материалы не нужны") shouldBe true
                screen.visible().contains("краситель") shouldBe false
                screen.visible().contains("Не хватает") shouldBe false
                screen.buttons.map { it.id.value } shouldBe choices.map { "fabric_${it.product.name.lowercase()}" }
                for ((choice, button) in choices.zip(screen.buttons)) {
                    val label = text.serialize(button.label)
                    label.contains(choice.product.label) shouldBe true
                    label.endsWith(" ›") shouldBe true
                    button.closeDialogBeforeAction shouldBe false
                    button.onClick.handle(click)
                    selected shouldBe choice
                }
                val recipe = WorkshopDialogs.recipe(type, checkNotNull(selected), storage, ItemStack(Material.STICK), true) {
                    it shouldBe player
                    starts++
                }
                recipe.id shouldBe "workshop.recipe"
                recipe.visible().contains("Аметистовая ткань × 3") shouldBe true
                val start = recipe.buttons.single()
                start.id.value shouldBe "workshop_start"
                start.closeDialogBeforeAction shouldBe true
                start.onClick.handle(click)
                starts shouldBe 1
            } finally {
                ArcMenus.configureDialogDecoration("")
            }
        }
    }

    test("creative needs no ingredients at any machine but still needs a real result and room for the batch") {
        MockBukkitTestRuntime.open().use {
            val empty = arrayOfNulls<ItemStack>(1)
            val output = ItemStack(Material.PAPER)
            for (type in LoomType.entries - LoomType.ASSEMBLY) {
                val pattern = LoomPattern.available(recipes, type).first()
                fun preview(stock: Array<ItemStack?>, result: ItemStack?) =
                    WorkshopDialogs.recipe(type, pattern, stock, result, creative = true) {}
                val ready = preview(empty, output)
                ready.visible().contains("ЛКМ или ПКМ по золотой метке") shouldBe true
                ready.visible().contains("Материалы не нужны") shouldBe true
                ready.visible().contains("Ур. ") shouldBe false
                ready.visible().contains("Не хватает") shouldBe false
                ready.visible().contains("спишутся") shouldBe false
                ready.buttons.single().id.value shouldBe "workshop_start"
                val full = preview(arrayOf(ItemStack(Material.STONE, 64)), output)
                full.buttons.isEmpty() shouldBe true
                full.visible().contains("Освободи место") shouldBe true
                preview(empty, null).buttons.isEmpty() shouldBe true
                preview(empty, ItemStack(Material.AIR)).buttons.isEmpty() shouldBe true
            }
            empty.single() shouldBe null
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

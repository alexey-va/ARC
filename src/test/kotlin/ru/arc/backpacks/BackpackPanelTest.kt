package ru.arc.backpacks

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import ru.arc.menu.MenuPageState
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.util.customModelDataOrNull
import ru.arc.util.withCustomModelData

class BackpackPanelTest : FunSpec({
    test("the toolbar leaves every cargo cell intact and only enables reachable pages") {
        MockBukkitTestRuntime.open().use { paper ->
            for (tier in BackpackTier.entries) {
                val cells = minOf(tier.size, 27)
                val chest = paper.server.createInventory(null, cells + 9)
                repeat(cells) { chest.setItem(it, ItemStack(Material.AMETHYST_SHARD, it + 1)) }
                val cargo = chest.contents.take(cells)
                val first = MenuPageState.of(tier.size, 27)
                repeat(first.pageCount) { index ->
                    val page = first.at(index)
                    BackpackPanel.draw(chest, page, charms = false, worn = false, equipped = 0)
                    chest.contents.take(cells) shouldBe cargo
                    chest.contents.drop(cells).forEach { checkControl(checkNotNull(it)) }
                    chest.button(BackpackPanel.CARGO).tooltip() shouldContain "Вещи · ${index + 1}/${page.pageCount}"
                    chest.button(BackpackPanel.CARGO).hasAction() shouldBe false
                    chest.button(BackpackPanel.CHARMS).hasAction() shouldBe true
                    chest.button(BackpackPanel.PREVIOUS).hasAction() shouldBe page.hasPrevious
                    chest.button(BackpackPanel.NEXT).hasAction() shouldBe page.hasNext
                    val background = chest.button(1)
                    if (!page.hasPrevious) chest.button(BackpackPanel.PREVIOUS) shouldBe background
                    if (!page.hasNext) chest.button(BackpackPanel.NEXT) shouldBe background
                    val center = chest.button(4)
                    if (page.pageCount == 1) center shouldBe background else {
                        center.type shouldBe Material.PAPER
                        center.hasAction() shouldBe false
                        center.tooltip() shouldBe "Страница ${index + 1} из ${page.pageCount}"
                    }
                }
            }
        }
    }

    test("the page number follows the registered digit model without using stack counts") {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("ItemsAdder")
            val chest = paper.server.createInventory(null, 36)
            val digits = (1..4).associate { digit ->
                val icon = ItemStack(Material.PAPER).withCustomModelData(500 + digit)
                "mccomputericons:key_$digit" to mockk<CustomStack> { every { itemStack } returns icon }
            }
            mockkStatic(CustomStack::class)
            try {
                every { CustomStack.getInstance(any()) } answers { digits[firstArg<String>()] }
                for (index in 0..3) {
                    BackpackPanel.draw(chest, MenuPageState.of(108, 27, index), charms = false, worn = true, equipped = 0)
                    val indicator = chest.button(4)
                    checkControl(indicator)
                    indicator.customModelDataOrNull shouldBe 501 + index
                }
            } finally {
                unmockkStatic(CustomStack::class)
            }
        }
    }

    test("only the three sockets are open and every size shows all recipes and bonuses") {
        MockBukkitTestRuntime.open().use { paper ->
            BackpackPanel.isControl(null) shouldBe false
            BackpackPanel.isControl(ItemStack(Material.AIR)) shouldBe false
            for (size in listOf(18, 27, 36)) {
                val chest = paper.server.createInventory(null, size)
                val page = MenuPageState.of(if (size == 36) 108 else size - 9, 27, 2)
                BackpackPanel.draw(chest, page, charms = true, worn = true, equipped = 0)
                val slots = BackpackPanel.charmSlots(chest)
                slots shouldBe if (size == 36) listOf(11, 13, 15) else listOf(2, 4, 6)
                chest.contents.forEachIndexed { index, item ->
                    if (index in slots) (item == null || item.isEmpty) shouldBe true
                    else checkControl(checkNotNull(item))
                }
                chest.button(BackpackPanel.PREVIOUS) shouldBe chest.button(1)
                chest.button(BackpackPanel.NEXT) shouldBe chest.button(1)
                chest.button(4).type shouldBe Material.KNOWLEDGE_BOOK
                chest.button(BackpackPanel.CARGO).hasAction() shouldBe true
                chest.button(BackpackPanel.CARGO).tooltip() shouldContain "${page.displayPage}/${page.pageCount}"
                chest.button(BackpackPanel.CHARMS).hasAction() shouldBe false
                chest.button(BackpackPanel.CHARMS).tooltip() shouldContain "Чармы · 0/3"
                val recipes = chest.contents.filterNotNull().single { it.type == Material.KNOWLEDGE_BOOK }.tooltip()
                recipes shouldContain "Верх и низ — осколки аметиста"
                recipes shouldContain "По бокам — золотые слитки"
                recipes shouldContain "В центре"
                for (charm in BackpackCharm.entries) {
                    recipes shouldContain "${charm.ingredientName} → ${charm.label}\n${charm.effect}"
                }
            }
        }
    }

    test("refresh keeps installed charms and only reports bonuses for a worn pack") {
        MockBukkitTestRuntime.open().use { paper ->
            val chest = paper.server.createInventory(null, 18)
            val slots = BackpackPanel.charmSlots(chest)
            val charms = BackpackCharm.entries.take(3).map { it.item() }
            slots.forEachIndexed { index, slot -> chest.setItem(slot, charms[index]) }
            for (worn in listOf(false, true)) {
                BackpackPanel.draw(chest, MenuPageState.of(9, 27), charms = true, worn = worn, equipped = 3)
                slots.map(chest::getItem) shouldBe charms
                charms.any(BackpackPanel::isControl) shouldBe false
                val tooltip = chest.button(BackpackPanel.CHARMS).tooltip()
                tooltip shouldContain "Чармы · 3/3"
                tooltip.contains("Бонусы чармов действуют") shouldBe worn
                tooltip.contains("Наденьте рюкзак") shouldBe !worn
            }
        }
    }
})

private fun checkControl(item: ItemStack) {
    BackpackPanel.isControl(item.clone()) shouldBe true
    BackpackPanel.isControl(ItemStack(item.type)) shouldBe false
    BackpackCharm.of(item) shouldBe null
    item.amount shouldBe 1
    item.maxStackSize shouldBe 1
    val meta = item.itemMeta
    if (meta.isHideTooltip) return
    val name = checkNotNull(meta.displayName())
    val lore = meta.lore().orEmpty()
    if (lore.isNotEmpty()) PlainTextComponentSerializer.plainText().serialize(lore.first()) shouldBe ""
    for (line in listOf(name) + lore) line.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
}

private fun Inventory.button(column: Int) = checkNotNull(getItem(size - 9 + column))

private fun ItemStack.tooltip() = (listOfNotNull(itemMeta.displayName()) + itemMeta.lore().orEmpty())
    .joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it) }

private fun ItemStack.hasAction() = itemMeta.lore().orEmpty().any { line ->
    line.iterable(ComponentIteratorType.DEPTH_FIRST).any { it is TranslatableComponent && it.key() == "arc.ui.control.lmb" }
}

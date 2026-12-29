package ru.arc.backpacks

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.util.customModelDataOrNull
import ru.arc.util.withCustomModelData

class BackpackPanelTest : FunSpec({
    test("native cargo fills a single chest up to 54 and reserves only a page bar above that") {
        MockBukkitTestRuntime.open().use { paper ->
            val capacities = mapOf(9 to listOf(9), 18 to listOf(18), 27 to listOf(27), 54 to listOf(54),
                81 to listOf(45, 36), 108 to listOf(45, 45, 18))
            for ((size, counts) in capacities) {
                val chest = paper.server.createInventory(null, minOf(size, 54))
                val first = BackpackPanel.firstPage(size)
                first.pageCount shouldBe counts.size
                counts.forEachIndexed { index, count ->
                    val page = first.at(index)
                    BackpackPanel.inputs(BackpackView.CARGO, page) shouldBe (0 until count).toList()
                    repeat(count) { chest.setItem(it, ItemStack(Material.AMETHYST_SHARD, it + 1)) }
                    val cargo = chest.contents.take(count)
                    BackpackPanel.drawCargo(chest, page, count)
                    chest.contents.take(count) shouldBe cargo
                    chest.contents.drop(count).forEach { checkControl(checkNotNull(it)) }
                    if (size <= 54) {
                        chest.contents.none(BackpackPanel::isControl) shouldBe true
                    } else {
                        val buttons = chest.contents.indices.filter { slot ->
                            chest.getItem(slot)?.let { BackpackPanel.isControl(it) && !it.itemMeta.isHideTooltip } == true
                        }
                        buttons shouldBe listOf(45, 49, 53)
                        chest.button(45).hasAction() shouldBe page.hasPrevious
                        chest.button(53).hasAction() shouldBe page.hasNext
                        if (!page.hasPrevious) chest.button(45).tooltip() shouldContain "первой странице"
                        if (!page.hasNext) chest.button(53).tooltip() shouldContain "последней странице"
                        val center = chest.button(49)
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
            val chest = paper.server.createInventory(null, 54)
            val digits = (1..3).associate { digit ->
                val icon = ItemStack(Material.PAPER).withCustomModelData(500 + digit)
                "mccomputericons:key_$digit" to mockk<CustomStack> { every { itemStack } returns icon }
            }
            mockkStatic(CustomStack::class)
            try {
                every { CustomStack.getInstance(any()) } answers { digits[firstArg<String>()] }
                for (index in 0..2) {
                    val page = BackpackPanel.firstPage(108).at(index)
                    BackpackPanel.drawCargo(chest, page, BackpackPanel.inputs(BackpackView.CARGO, page).size)
                    val indicator = chest.button(BackpackPanel.NUMBER)
                    checkControl(indicator)
                    indicator.customModelDataOrNull shouldBe 501 + index
                }
            } finally {
                unmockkStatic(CustomStack::class)
            }
        }
    }

    test("the top row links each charm silhouette to its own recipe above three real sockets") {
        MockBukkitTestRuntime.open().use { paper ->
            BackpackPanel.isControl(null) shouldBe false
            BackpackPanel.isControl(ItemStack(Material.AIR)) shouldBe false
            val chest = paper.server.createInventory(null, 27)
            BackpackPanel.drawCharms(chest, worn = true, equipped = 0)
            BackpackPanel.charmSlots shouldBe listOf(11, 13, 15)
            BackpackPanel.guideSlots shouldBe listOf(1, 3, 5, 7)
            chest.contents.forEachIndexed { index, item ->
                if (index in BackpackPanel.charmSlots) (item == null || item.isEmpty) shouldBe true
                else checkControl(checkNotNull(item))
            }
            chest.contents.indices.filter { chest.getItem(it)?.hasAction() == true } shouldBe
                BackpackPanel.guideSlots + BackpackPanel.RECIPES
            chest.button(BackpackPanel.RECIPES).tooltip() shouldContain "Рецепты чармов"
            BackpackPanel.guideSection(BackpackView.CHARMS, BackpackPanel.RECIPES) shouldBe "backpack-charms"
            BackpackCharm.entries.forEachIndexed { index, charm ->
                val slot = BackpackPanel.guideSlots[index]
                checkPreview(chest.button(slot), charm.item(), charm.label, charm.effect)
                BackpackPanel.guideSection(BackpackView.CHARMS, slot) shouldBe charm.key.key
            }
        }
    }

    test("refresh keeps installed charms and only reports bonuses for a worn pack") {
        MockBukkitTestRuntime.open().use { paper ->
            val chest = paper.server.createInventory(null, 27)
            val slots = BackpackPanel.charmSlots
            val charms = BackpackCharm.entries.take(3).map { it.item() }
            slots.forEachIndexed { index, slot -> chest.setItem(slot, charms[index]) }
            for (worn in listOf(false, true)) {
                BackpackPanel.drawCharms(chest, worn, equipped = 3)
                slots.map(chest::getItem) shouldBe charms
                charms.any(BackpackPanel::isControl) shouldBe false
                val tooltip = chest.button(BackpackPanel.CHARM_STATUS).tooltip()
                tooltip shouldContain "Чармы · 3/3"
                tooltip.contains("Бонусы чармов действуют") shouldBe worn
                tooltip.contains("Наденьте рюкзак") shouldBe !worn
            }
        }
    }

    test("four real module slots remain intact beside their recipes and a single filter route") {
        MockBukkitTestRuntime.open().use { paper ->
            val chest = paper.server.createInventory(null, 27)
            val modules = BackpackModuleType.entries.map { it.item() }
            BackpackPanel.moduleSlots shouldBe listOf(10, 12, 14, 16)
            BackpackPanel.moduleSlots.forEachIndexed { index, slot -> chest.setItem(slot, modules[index]) }
            BackpackPanel.drawModules(chest, 4, BackpackFilterMode.ALLOW, 0, worn = false)
            BackpackPanel.moduleSlots.map(chest::getItem) shouldBe modules
            val controls = chest.contents.indices.filter { it !in BackpackPanel.moduleSlots }
            controls.forEach { checkControl(chest.button(it)) }
            controls.filter { chest.button(it).hasAction() } shouldBe
                BackpackPanel.guideSlots + listOf(BackpackPanel.RECIPES, BackpackPanel.FILTER)
            chest.button(BackpackPanel.STATUS).tooltip() shouldContain "Улучшения · 4/4"
            chest.button(BackpackPanel.STATUS).tooltip() shouldContain "Наденьте рюкзак"
            chest.button(BackpackPanel.FILTER).tooltip() shouldContain "Список пуст"
            chest.button(BackpackPanel.RECIPES).tooltip() shouldContain "Рецепты улучшений"
            BackpackPanel.guideSection(BackpackView.MODULES, BackpackPanel.RECIPES) shouldBe "backpack-modules"
            BackpackModuleType.entries.forEachIndexed { index, module ->
                val slot = BackpackPanel.guideSlots[index]
                checkPreview(chest.button(slot), modules[index], module.label, module.effect)
                BackpackPanel.guideSection(BackpackView.MODULES, slot) shouldBe module.key.key
            }
            BackpackPanel.drawModules(chest, 4, BackpackFilterMode.ALLOW, 0, worn = true)
            chest.button(BackpackPanel.STATUS).tooltip() shouldContain "Рюкзак надет"
            BackpackPanel.moduleSlots.map(chest::getItem) shouldBe modules
            for (view in listOf(BackpackView.CARGO, BackpackView.FILTER)) {
                chest.contents.indices.all { BackpackPanel.guideSection(view, it) == null } shouldBe true
            }
        }
    }

    test("the filter has no real items and shows exactly one selected mode with the correct empty-list rule") {
        MockBukkitTestRuntime.open().use { paper ->
            val chest = paper.server.createInventory(null, 27)
            val samples = arrayOfNulls<ItemStack>(9)
            for (selected in BackpackFilterMode.entries) {
                BackpackPanel.drawFilter(chest, selected, samples)
                chest.contents.forEach { checkControl(checkNotNull(it)) }
                chest.button(BackpackPanel.BACK).hasAction() shouldBe true
                for ((slot, mode) in BackpackPanel.modes) {
                    val button = chest.button(slot)
                    button.tooltip() shouldContain mode.label
                    button.hasAction() shouldBe (mode != selected)
                    button.tooltip().contains("Выбрано") shouldBe (mode == selected)
                }
                chest.button(20).tooltip() shouldContain "Ничего не соберётся"
                chest.button(22).tooltip() shouldContain "Соберётся всё"
                chest.button(24).tooltip() shouldContain "Список образцов не используется"
            }
            val module = BackpackModuleType.COLLECTOR.item()
            samples[0] = ItemStack(Material.APPLE)
            samples[1] = ItemStack(Material.PAPER).withCustomModelData(123).apply {
                editMeta { it.itemName(Component.text("Карта сокровищ")) }
            }
            samples[8] = module
            BackpackPanel.drawFilter(chest, BackpackFilterMode.ALLOW, samples)
            checkControl(chest.button(0))
            checkControl(chest.button(1))
            (chest.button(0).itemMeta.displayName() as TranslatableComponent).key() shouldBe Material.APPLE.translationKey()
            chest.button(1).tooltip() shouldContain "Карта сокровищ"
            chest.button(1).customModelDataOrNull shouldBe 123
            val ghost = chest.button(8)
            checkControl(ghost)
            ghost.type shouldBe Material.PAPER
            ghost.itemMeta.itemModel shouldBe module.itemMeta.itemModel
            ghost.tooltip() shouldContain BackpackModuleType.COLLECTOR.label
            ghost.hasAction() shouldBe true
            BackpackModuleType.of(ghost) shouldBe null
            BackpackModuleType.of(module) shouldBe BackpackModuleType.COLLECTOR
            BackpackPanel.isControl(module) shouldBe false
            (ghost.persistentDataContainer.keys intersect module.persistentDataContainer.keys).isEmpty() shouldBe true
        }
    }
})

private fun checkPreview(icon: ItemStack, real: ItemStack, label: String, effect: String) {
    icon.type shouldBe Material.PAPER
    icon.itemMeta.itemModel shouldBe real.itemMeta.itemModel
    (icon.persistentDataContainer.keys intersect real.persistentDataContainer.keys).isEmpty() shouldBe true
    icon.tooltip() shouldContain "Рецепт · $label\n\n$effect"
    icon.tooltip() shouldContain "свободную ячейку среднего ряда."
    icon.tooltip() shouldContain "открыть рецепт"
    icon.hasAction() shouldBe true
}

private fun checkControl(item: ItemStack) {
    BackpackPanel.isControl(item.clone()) shouldBe true
    BackpackPanel.isControl(ItemStack(item.type)) shouldBe false
    BackpackCharm.of(item) shouldBe null
    BackpackModuleType.of(item) shouldBe null
    item.amount shouldBe 1
    item.maxStackSize shouldBe 1
    val meta = item.itemMeta
    if (meta.isHideTooltip) return
    val name = checkNotNull(meta.displayName())
    val lore = meta.lore().orEmpty()
    if (lore.isNotEmpty()) PlainTextComponentSerializer.plainText().serialize(lore.first()) shouldBe ""
    for (line in listOf(name) + lore) line.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
}

private fun Inventory.button(slot: Int) = checkNotNull(getItem(slot))

private fun ItemStack.tooltip() = (listOfNotNull(itemMeta.displayName()) + itemMeta.lore().orEmpty())
    .joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it) }

private fun ItemStack.hasAction() = itemMeta.lore().orEmpty().any { line ->
    line.iterable(ComponentIteratorType.DEPTH_FIRST).any { it is TranslatableComponent && it.key() == "arc.ui.control.lmb" }
}

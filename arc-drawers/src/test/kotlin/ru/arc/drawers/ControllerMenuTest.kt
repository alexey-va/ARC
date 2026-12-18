package ru.arc.drawers

import com.google.gson.Gson
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.mockbukkit.mockbukkit.inventory.InventoryMock
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.nio.file.Files
import java.nio.file.Path

class ControllerMenuTest : FunSpec({
    test("the same chest pages through 45 distinct samples, then keeps a depleted cell safe under repeated clicks") {
        withWarehouse {
            theme()
            val items = """
                DIAMOND EMERALD IRON_INGOT GOLD_INGOT COPPER_INGOT COAL CHARCOAL NETHERITE_INGOT AMETHYST_SHARD
                RAW_IRON RAW_GOLD RAW_COPPER REDSTONE LAPIS_LAZULI QUARTZ FLINT STICK FEATHER
                LEATHER BONE STRING GUNPOWDER WHEAT WHEAT_SEEDS CARROT POTATO APPLE
                BREAD ROTTEN_FLESH ENDER_PEARL SLIME_BALL BLAZE_ROD BLAZE_POWDER PAPER BOOK GOLD_NUGGET
                IRON_NUGGET DIAMOND_PICKAXE DIAMOND_SWORD NETHER_STAR GHAST_TEAR RABBIT_HIDE HONEYCOMB ARROW MELON_SLICE
                HONEY_BOTTLE GLOWSTONE_DUST NETHER_WART
            """.trim().split(Regex("\\s+")).map { ItemStack.of(Material.valueOf(it)) }
            items.chunked(4).forEachIndexed { index, group ->
                var drawer = Drawer(DrawerLayout.FOUR, Capacity.OCTUPLE)
                group.forEachIndexed { slot, item -> drawer = drawer.insert(slot, item, 48 - index * 4 - slot)!!.drawer }
                put(index + 1, drawer)
            }
            player.inventory.setItem(9, items[0].asQuantity(17))
            player.inventory.setItem(13, items[5].asQuantity(30))
            player.inventory.setItem(28, items[28].asQuantity(7))
            player.inventory.setItem(8, items[37])
            withMenu { menu ->
                val top = player.openInventory.topInventory
                top.size shouldBe 54
                top.contents.take(45).map { it!!.type } shouldBe items.take(45).map { it.type }
                top.getItem(0)!!.amount shouldBe 48
                top.getItem(0)!!.tooltip() shouldContain "На складе  48"
                listOf(45, 47, 49, 51, 53).map { top.getItem(it)!!.itemMeta.customModelData } shouldBe
                    listOf(51812, 51814, 51815, 51816, 51811)
                top.getItem(46) shouldBe null
                val title = GsonComponentSerializer.gson().serialize((top as InventoryMock).title)
                title shouldContain "arc.ui.drawers.panel"
                title shouldContain "arc:drawers"
                title shouldContain "Склад"
                top.getItem(45)!!.tooltip() shouldContain "первая страница"
                top.getItem(49)!!.tooltip() shouldContain "Сложить похожее"
                top.getItem(51)!!.tooltip() shouldContain "Страница 1 из 2"
                inspect("full", top)
                click(45)
                click(53)
                click(53)
                (player.openInventory.topInventory === top) shouldBe true
                top.contents.take(3).map { it!!.type } shouldBe items.drop(45).map { it.type }
                top.getItem(3) shouldBe null
                top.getItem(45)!!.itemMeta.customModelData shouldBe 51810
                top.getItem(53)!!.itemMeta.customModelData shouldBe 51813
                top.getItem(51)!!.amount shouldBe 2
                top.getItem(53)!!.tooltip() shouldContain "последняя страница"
                inspect("last", top)
                repeat(3) { click(it) }
                top.getItem(22)!!.tooltip() shouldContain "стрелкой слева"
                click(0)
                stock()[items[0]] shouldBe 48
                click(45)
                click(0)
                stock().containsKey(items[0]) shouldBe false
                top.getItem(0) shouldBe null
                player.inventory.setItem(10, stone)
                storage.deposit(player, controller, 10, single = false)
                menu.tick()
                click(0)
                stock()[stone] shouldBe 1
                stock()[items[1]] shouldBe 47
                top.getItem(1)!!.type shouldBe Material.EMERALD
                menu.viewers shouldBe 1
            }
        }
    }

    test("the tooltip preserves custom samples and shows the exact seven-digit stock without a fake stack") {
        withWarehouse {
            theme()
            val named = ItemStack.of(Material.DIAMOND).apply {
                editMeta {
                    it.customName(Component.text("Северный алмаз"))
                    it.lore(listOf(Component.text("Из ледяной пещеры")))
                }
            }
            val full = Drawer(DrawerLayout.ONE, Capacity.OCTUPLE).insert(0, named, 16384)!!.drawer
            for (x in 1..6) for (y in -5..5) {
                val block = controller.getRelative(x, y, 0).apply { type = Material.BARREL }
                store.save(block, full)
            }
            put(7, Drawer(DrawerLayout.ONE).insert(0, ItemStack.of(Material.DIAMOND), 15)!!.drawer)
            withMenu {
                val top = player.openInventory.topInventory
                val icon = top.getItem(0)!!
                icon.amount shouldBe 64
                icon.tooltip() shouldContain "Северный алмаз"
                icon.tooltip() shouldContain "1 081 344"
                icon.tooltip() shouldContain "Из ледяной пещеры"
                icon.tooltip() shouldContain "взять 64"
                top.getItem(1)!!.tooltip() shouldContain "взять 15"
                top.getItem(1)!!.amount shouldBe 15
                inspect("large", top)
                click(0, ClickType.RIGHT)
                player.inventory.getItem(0) shouldBe named
                top.getItem(0)!!.tooltip() shouldContain "1 081 343"
                click(0)
                stock()[named] shouldBe 1_081_279
                player.openInventory.cursor.isEmpty shouldBe true
            }
        }
    }

    test("the default theme needs no pack and the configured panel must be a valid font key") {
        withWarehouse {
            put(1, Drawer(DrawerLayout.ONE))
            withMenu {
                val top = player.openInventory.topInventory
                val title = GsonComponentSerializer.gson().serialize((top as InventoryMock).title)
                title.contains("arc.ui.drawers.panel") shouldBe false
                top.getItem(45)!!.type shouldBe Material.ARROW
                top.getItem(46)!!.itemMeta.isHideTooltip shouldBe true
                top.getItem(49)!!.itemMeta.hasCustomModelData() shouldBe false
            }
            plugin.config.set("menu.panel-font", "bad font")
            shouldThrow<IllegalArgumentException> { ControllerMenu(plugin, storage) }
        }
    }

    test("bottom clicks support new goods and the matching button leaves hotbar and unrelated items alone") {
        withWarehouse {
            theme()
            put(1, Drawer(DrawerLayout.TWO))
            val inv = player.inventory
            inv.setItem(9, stone.asQuantity(3))
            inv.setItem(35, stone.asQuantity(12))
            inv.setItem(0, stone.asQuantity(5))
            val gold = ItemStack.of(Material.GOLD_INGOT, 7)
            inv.setItem(10, gold)
            withMenu {
                val top = player.openInventory.topInventory
                top.getItem(22)!!.tooltip() shouldContain "Склад пуст"
                inspect("empty", top)
                click(54, ClickType.RIGHT)
                stock() shouldBe mapOf(stone to 1)
                inv.getItem(9) shouldBe stone.asQuantity(2)
                click(49)
                inv.getItem(0) shouldBe stone.asQuantity(5)
                inv.getItem(10) shouldBe gold
                stock() shouldBe mapOf(stone to 15)
                click(81)
                stock()[stone] shouldBe 20
                click(55, ClickType.SHIFT_LEFT)
                stock()[gold.asOne()] shouldBe 7
                player.openInventory.cursor.isEmpty shouldBe true
            }
        }
    }

    test("unsafe clicks, drags and stale Creative copies cannot transfer icons or dispatch storage actions") {
        withWarehouse {
            player.gameMode = GameMode.CREATIVE
            put(1, Drawer(DrawerLayout.ONE).insert(0, stone, 83)!!.drawer)
            withMenu { menu ->
                val view = player.openInventory
                val icon = view.topInventory.getItem(0)!!
                val original = stock()
                for ((kind, action) in listOf(
                    ClickType.NUMBER_KEY to InventoryAction.HOTBAR_SWAP,
                    ClickType.SWAP_OFFHAND to InventoryAction.HOTBAR_SWAP,
                    ClickType.MIDDLE to InventoryAction.CLONE_STACK,
                    ClickType.DOUBLE_CLICK to InventoryAction.COLLECT_TO_CURSOR,
                    ClickType.DROP to InventoryAction.DROP_ONE_SLOT,
                    ClickType.CONTROL_DROP to InventoryAction.DROP_ALL_SLOT,
                    ClickType.SHIFT_RIGHT to InventoryAction.MOVE_TO_OTHER_INVENTORY,
                    ClickType.LEFT to InventoryAction.SWAP_WITH_CURSOR,
                )) {
                    click(0, kind, action)
                    click(54, kind, action)
                }
                click(0, ClickType.SHIFT_LEFT)
                view.setCursor(stone)
                click(0)
                view.cursor shouldBe stone
                view.setCursor(ItemStack.empty())
                val drag = InventoryDragEvent(view, ItemStack.empty(), stone, false, mapOf(0 to stone, 54 to stone))
                paper.callEvent(drag).isCancelled shouldBe true
                stock() shouldBe original
                player.closeInventory()
                menu.viewers shouldBe 0
                click(0, view = view)
                // MockBukkit's default closed view has no convertSlot. Use a normal, unrelated inventory.
                player.openInventory(plugin.server.createInventory(null, 9))
                fun creative(stack: ItemStack) = paper.callEvent(
                    InventoryCreativeEvent(player.openInventory, InventoryType.SlotType.CONTAINER, 9, stack),
                ).isCancelled
                creative(icon) shouldBe true
                creative(stone) shouldBe false
                stock() shouldBe original
                menu.open(player, controller)
                click(0)
                player.inventory.getItem(0) shouldBe stone.asQuantity(64)
            }
        }
    }

    test("right clicking a bundle moves the bundle itself in either direction, never its contents") {
        withWarehouse {
            put(1, Drawer(DrawerLayout.TWO))
            val bundle = ItemStack.of(Material.BUNDLE)
            val filled = bundle.clone().apply { editMeta { (it as BundleMeta).addItem(stone) } }
            withMenu {
                for ((item, action) in listOf(bundle to InventoryAction.NOTHING, filled to InventoryAction.PICKUP_FROM_BUNDLE)) {
                    player.inventory.setItem(9, item)
                    click(54, ClickType.RIGHT, action)
                    stock() shouldBe mapOf(item to 1)
                    click(0, ClickType.RIGHT, action)
                    player.inventory.getItem(0) shouldBe item
                    player.inventory.setItem(0, null)
                    stock() shouldBe emptyMap()
                }
                player.inventory.setItem(9, stone)
                click(54, ClickType.RIGHT, InventoryAction.NOTHING)
                stock() shouldBe emptyMap()
            }
        }
    }

    test("a simultaneous replacement cannot reuse a visible cell and a replaced controller retires its session") {
        withWarehouse {
            val original = Drawer(DrawerLayout.ONE).insert(0, stone, 1)!!.drawer
            val drawer = put(1, original)
            withMenu { menu ->
                val oldView = player.openInventory
                val gold = ItemStack.of(Material.GOLD_INGOT)
                store.save(drawer, Drawer(DrawerLayout.ONE).insert(0, gold, 1)!!.drawer, original)
                menu.tick()
                oldView.topInventory.getItem(0)!!.type shouldBe Material.GRAY_STAINED_GLASS_PANE
                oldView.topInventory.getItem(1)!!.type shouldBe Material.GOLD_INGOT
                click(0)
                menu.disconnect(controller)
                menu.viewers shouldBe 0
                click(1, view = oldView)
                stock() shouldBe mapOf(gold to 1)
            }
        }
    }

    test("permission-only changes refresh the view and a removed controller closes it") {
        withWarehouse {
            val drawer = put(1, Drawer(DrawerLayout.ONE).insert(0, stone, 1)!!.drawer)
            withMenu { menu ->
                val top = player.openInventory.topInventory
                top.getItem(45)!!.type shouldBe Material.ARROW
                denied += drawer
                repeat(4) { menu.tick() }
                top.getItem(22)!!.type shouldBe Material.BARREL
                denied.clear()
                repeat(4) { menu.tick() }
                top.getItem(0)!!.type shouldBe Material.STONE
                store.setController(controller, false)
                menu.tick()
                menu.viewers shouldBe 0
                (player.openInventory.topInventory === top) shouldBe false
            }
            plugin.config.set("menu.previous", -1)
            shouldThrow<IllegalArgumentException> { ControllerMenu(plugin, storage) }
        }
    }
})

private fun Warehouse.theme() {
    plugin.config.set("menu.panel-font", "arc:drawers")
    listOf("previous", "next", "previous-disabled", "next-disabled", "help", "matching", "page")
        .forEachIndexed { index, key -> plugin.config.set("menu.$key", 51810 + index) }
}

private fun Warehouse.withMenu(check: (ControllerMenu) -> Unit) {
    ControllerMenu(plugin, storage).use { menu ->
        plugin.server.pluginManager.registerEvents(menu, plugin)
        menu.open(player, controller)
        menu.viewers shouldBe 1
        failOnUnsupportedMockBukkitOperation { check(menu) }
    }
}

private fun Warehouse.click(
    raw: Int,
    type: ClickType = ClickType.LEFT,
    action: InventoryAction = when (type) {
        ClickType.RIGHT -> InventoryAction.PICKUP_HALF
        ClickType.SHIFT_LEFT -> InventoryAction.MOVE_TO_OTHER_INVENTORY
        else -> InventoryAction.PICKUP_ALL
    },
    view: InventoryView = player.openInventory,
) {
    val event = InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, raw, type, action)
    paper.callEvent(event).isCancelled shouldBe true
}

private fun ItemStack.tooltip() = (listOf(itemMeta.customName() ?: itemMeta.itemName()) + itemMeta.lore().orEmpty())
    .joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it) }

private fun Warehouse.inspect(name: String, top: Inventory) {
    val serializer = GsonComponentSerializer.gson()
    fun describe(item: ItemStack?): Map<String, Any>? {
        val meta = item?.takeUnless { it.isEmpty }?.itemMeta ?: return null
        val label = meta.customName() ?: meta.itemName().takeIf { meta.hasItemName() }
        val lines = listOfNotNull(label) + meta.lore().orEmpty()
        lines.forEach { it.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE }
        return mapOf(
            "material" to item.type.name, "amount" to item.amount,
            "model" to if (meta.hasCustomModelData()) meta.customModelData else 0,
            "tooltip" to lines.map(serializer::serializeToTree),
        )
    }
    val slots = top.contents.map(::describe)
    val dir = System.getenv("ARC_DRAWERS_PREVIEW_DIR")?.let(Path::of) ?: return
    Files.createDirectories(dir)
    val export = mapOf(
        "title" to serializer.serializeToTree((top as InventoryMock).title),
        "slots" to slots,
        "player" to ((9..35) + (0..8)).map { describe(player.inventory.getItem(it)) },
    )
    Files.writeString(dir.resolve("$name.json"), Gson().toJson(export))
}

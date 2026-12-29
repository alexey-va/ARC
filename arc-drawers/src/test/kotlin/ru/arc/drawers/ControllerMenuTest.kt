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
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.block.Dropper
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
import org.bukkit.persistence.PersistentDataType
import org.mockbukkit.mockbukkit.inventory.InventoryMock
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.nio.file.Files
import java.nio.file.Path

class ControllerMenuTest : FunSpec({
    test("shift-click follows chest screen order in both modes and leaves the cursor empty") {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) withWarehouse {
            player.gameMode = mode
            put(1, Drawer(DrawerLayout.TWO).insert(0, stone, 192)!!.drawer)
            val inv = player.inventory
            withMenu {
                click(0, ClickType.SHIFT_LEFT)
                inv.getItem(8) shouldBe stone.asQuantity(64)
                inv.getItem(0) shouldBe null
                click(89, ClickType.SHIFT_RIGHT)
                inv.getItem(8) shouldBe null
                stock()[stone] shouldBe 192

                inv.setItem(7, stone.asQuantity(60))
                inv.setItem(1, stone.asQuantity(3))
                inv.setItem(35, stone.asQuantity(62))
                click(0, ClickType.SHIFT_RIGHT)
                inv.getItem(7) shouldBe stone.asQuantity(64)
                inv.getItem(1) shouldBe stone.asQuantity(63)
                inv.getItem(35) shouldBe stone.asQuantity(62)
                inv.getItem(8) shouldBe null
                repeat(9) { inv.setItem(it, stone.asQuantity(64)) }
                click(0, ClickType.SHIFT_LEFT)
                inv.getItem(35) shouldBe stone.asQuantity(64)
                inv.getItem(34) shouldBe stone.asQuantity(62)
                inv.getItem(9) shouldBe null
                stock()[stone] shouldBe 64
                click(79, ClickType.SHIFT_LEFT)
                inv.getItem(34) shouldBe null
                stock()[stone] shouldBe 126
                player.itemOnCursor.isEmpty shouldBe true
            }
        }
    }

    test("taking slot two leaves it empty and an emptied last page stays open until the player turns back") {
        withWarehouse {
            theme()
            val items = twoPages()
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
                click(45)
                click(1, ClickType.SHIFT_RIGHT)
                stock().containsKey(items[1]) shouldBe false
                top.contents.take(45).map { it?.type } shouldBe
                    items.take(45).mapIndexed { index, item -> if (index == 1) null else item.type }
                inspect("stable", top)
                click(1, ClickType.SHIFT_LEFT)
                stock()[items[2]] shouldBe 46
                click(53)
                top.contents.take(3).map { it!!.type } shouldBe items.drop(45).map { it.type }
                click(0, ClickType.SHIFT_LEFT)
                top.getItem(0) shouldBe null
                top.getItem(1)!!.type shouldBe items[46].type
                click(1, ClickType.SHIFT_LEFT)
                click(2, ClickType.SHIFT_LEFT)
                menu.tick()
                top.contents.take(45).all { it == null } shouldBe true
                top.getItem(51)!!.tooltip() shouldContain "Страница 2 из 2"
                top.getItem(45)!!.itemMeta.customModelData shouldBe 51810
                inspect("last-empty", top)
                click(0, ClickType.SHIFT_LEFT)
                stock()[items[0]] shouldBe 48
                click(45)
                top.getItem(51)!!.tooltip() shouldContain "Страница 1 из 1"
                top.getItem(0)!!.type shouldBe Material.DIAMOND
                top.getItem(1) shouldBe null
                top.getItem(44)!!.type shouldBe items[44].type
                player.inventory.setItem(10, stone)
                storage.deposit(player, controller, 10, single = false)
                menu.tick()
                top.getItem(1)!!.type shouldBe Material.STONE
                stock()[items[2]] shouldBe 46
                top.getItem(2)!!.type shouldBe items[2].type
                menu.viewers shouldBe 1
            }
        }
    }

    test("search covers every page, preserves both layouts and counts only accessible matches") {
        withWarehouse {
            theme()
            val items = twoPages()
            val lang = mapOf(
                "IRON_INGOT" to "Железный слиток", "RAW_IRON" to "Рудное железо",
                "IRON_NUGGET" to "Кусочек железа", "REDSTONE" to "Редстоуновая пыль",
                "GLOWSTONE_DUST" to "Светокаменная пыль",
            )
            var lookups = 0
            val names = object : Map<String, String> by lang {
                override fun get(key: String): String? {
                    lookups++
                    return lang[key]
                }
            }
            val inputs = mutableListOf<String>()
            lateinit var submit: (String) -> Unit
            val search = StockSearch(names) { owner, initial, reply ->
                (owner === player) shouldBe true
                inputs += initial
                submit = reply
            }
            fun enter(text: String) {
                val before = inputs.size
                click(50)
                inputs.size shouldBe before
                scheduler.tick()
                inputs.size shouldBe before + 1
                submit(text)
            }
            withMenu(search) { menu ->
                val top = player.openInventory.topInventory
                top.getItem(50)!!.type shouldBe Material.PAPER
                top.getItem(50)!!.itemMeta.customModelData shouldBe 51817
                top.getItem(50)!!.tooltip() shouldContain "ввести запрос"
                click(53)
                enter("  желез  ")
                inputs.single() shouldBe ""
                (player.openInventory.topInventory === top) shouldBe true
                top.contents.take(3).map { it!!.type } shouldBe listOf(Material.IRON_INGOT, Material.RAW_IRON, Material.IRON_NUGGET)
                top.getItem(50)!!.tooltip() shouldContain "«желез»"
                top.getItem(50)!!.tooltip() shouldContain "сбросить поиск"
                top.getItem(50)!!.itemMeta.enchantmentGlintOverride shouldBe true
                top.getItem(50)!!.itemMeta.customModelData shouldBe 51817
                top.getItem(51)!!.tooltip() shouldContain "Найдено видов  3"
                top.getItem(51)!!.tooltip() shouldContain "Всего предметов  97"
                inspect("search", top)
                val initialLookups = lookups
                paper.performTicks(3)
                click(0, ClickType.RIGHT)
                player.itemOnCursor shouldBe items[2].asQuantity(23)
                top.getItem(51)!!.tooltip() shouldContain "Всего предметов  74"
                click(0, action = InventoryAction.SWAP_WITH_CURSOR)
                player.inventory.setItem(9, items[36].asQuantity(64))
                click(54, ClickType.SHIFT_LEFT)
                top.getItem(2)!!.tooltip() shouldContain "На складе  76"
                click(1, ClickType.SHIFT_RIGHT)
                player.inventory.getItem(8) shouldBe items[9].asQuantity(39)
                top.getItem(0)!!.type shouldBe Material.IRON_INGOT
                top.getItem(1) shouldBe null
                top.getItem(2)!!.type shouldBe Material.IRON_NUGGET
                top.getItem(51)!!.tooltip() shouldContain "Найдено видов  2"
                repeat(4) { menu.tick() }
                lookups shouldBe initialLookups
                enter("пыль")
                inputs.last() shouldBe "желез"
                top.contents.take(2).map { it!!.type } shouldBe listOf(Material.REDSTONE, Material.GLOWSTONE_DUST)
                val other = paper.addPlayer("WarehouseB").also { it.teleport(controller.location) }
                storage.take(other, controller, items[45], single = false)
                menu.tick()
                enter("обсидиан")
                top.contents.take(45).all { it == null } shouldBe true
                top.getItem(50)!!.tooltip() shouldContain "Ничего не найдено"
                top.getItem(50)!!.tooltip() shouldContain "сбросить поиск"
                top.getItem(51)!!.tooltip() shouldContain "Найдено видов  0"
                top.getItem(51)!!.tooltip() shouldContain "Всего предметов  0"
                inspect("search-empty", top)
                click(50, ClickType.RIGHT)
                top.getItem(51)!!.tooltip() shouldContain "Страница 2 из 2"
                top.getItem(0) shouldBe null
                top.getItem(1)!!.type shouldBe Material.GLOWSTONE_DUST
                top.getItem(2)!!.type shouldBe Material.NETHER_WART
                inspect("search-reset", top)
                enter("iron ingot")
                top.getItem(0)!!.type shouldBe Material.IRON_INGOT
                enter("   ")
                top.getItem(51)!!.tooltip() shouldContain "Страница 2 из 2"
                click(45)
                top.getItem(9) shouldBe null
                top.getItem(36)!!.tooltip() shouldContain "На складе  76"
            }
        }
    }

    test("opening drawer recipes preserves the filtered stock, page and cursor and retires older search callbacks") {
        withWarehouse {
            theme()
            val items = twoPages()
            val before = stock()
            val calls = mutableListOf<String>()
            registerDrawerGuide { calls += it }
            lateinit var submit: (String) -> Unit
            val search = StockSearch(items.associate { it.type.name to "Ресурс" }) { _, _, reply -> submit = reply }
            withMenu(search) { menu ->
                val top = player.openInventory.topInventory
                val help = top.getItem(47)!!
                help.itemMeta.customModelData shouldBe 51814
                help.tooltip() shouldContain "1, 2 или 4 отделения"
                help.tooltip() shouldContain "открыть справку и рецепты"
                GsonComponentSerializer.gson().serialize(help.itemMeta.lore()!!.last()) shouldContain "arc.ui.control.lmb"
                inspect("guide", top)
                click(50)
                scheduler.tick()
                submit("ресурс")
                click(53)
                click(50)
                scheduler.tick()
                repeat(2) { click(47) }
                calls shouldBe emptyList()
                scheduler.tick()
                calls shouldBe listOf("шкафы")
                submit("железо")
                (player.openInventory.topInventory === top) shouldBe true
                menu.viewers shouldBe 1
                top.getItem(50)!!.tooltip() shouldContain "«ресурс»"
                top.getItem(51)!!.tooltip() shouldContain "Страница 2 из 2"
                stock() shouldBe before
                player.itemOnCursor.isEmpty shouldBe true
                click(0, ClickType.SHIFT_LEFT)
                player.inventory.getItem(8) shouldBe items[45].asQuantity(3)
            }
        }
    }

    test("drawer help rechecks the empty cursor, command permission, view and controller access before dispatch") {
        withWarehouse {
            put(1, Drawer(DrawerLayout.ONE).insert(0, stone, 5)!!.drawer)
            val calls = mutableListOf<String>()
            val grant = registerDrawerGuide { calls += it }
            withMenu { menu ->
                val top = player.openInventory.topInventory
                click(47, ClickType.RIGHT)
                click(47, ClickType.SHIFT_LEFT)
                player.setItemOnCursor(stone)
                click(47, action = InventoryAction.SWAP_WITH_CURSOR)
                player.setItemOnCursor(null)
                scheduler.pendingCount() shouldBe 0
                click(47)
                player.setItemOnCursor(stone)
                scheduler.tick()
                player.itemOnCursor shouldBe stone
                player.setItemOnCursor(null)
                click(47)
                grant.setPermission("arc.help.ui.use", false)
                scheduler.tick()
                top.getItem(47)!!.tooltip() shouldContain "в книге верстака"
                inspect("guide-unavailable", top)
                grant.setPermission("arc.help.ui.use", true)
                repeat(4) { menu.tick() }
                top.getItem(47)!!.tooltip() shouldContain "открыть справку и рецепты"
                click(47)
                player.closeInventory()
                menu.open(player, controller)
                scheduler.tick()
                click(47)
                denied += controller
                scheduler.tick()
                menu.tick()
                menu.viewers shouldBe 0
                denied.clear()
                calls shouldBe emptyList()
                stock() shouldBe mapOf(stone to 5)
            }
        }
    }

    test("a foreign plugin owning the guide label cannot intercept a warehouse click") {
        withWarehouse {
            val calls = mutableListOf<String>()
            registerDrawerGuide("Other") { calls += it }
            withMenu {
                player.openInventory.topInventory.getItem(47)!!.tooltip() shouldContain "в книге верстака"
                click(47)
                scheduler.tick()
                calls shouldBe emptyList()
            }
        }
    }

    test("stale clicks cannot take a different item when applying or clearing a filter") {
        withWarehouse {
            val items = twoPages()
            val search = StockSearch(plugin) { _, _, submit -> submit("emerald") }
            withMenu(search) {
                val top = player.openInventory.topInventory
                top.getItem(0)!!.type shouldBe Material.DIAMOND
                click(50)
                scheduler.tick()
                top.getItem(0)!!.type shouldBe Material.EMERALD
                click(0, ClickType.SHIFT_LEFT)
                stock()[items[1]] shouldBe 47
                paper.performTicks(3)
                click(0, ClickType.RIGHT)
                player.itemOnCursor shouldBe items[1].asQuantity(24)
                click(0, action = InventoryAction.SWAP_WITH_CURSOR)
                click(50, ClickType.RIGHT)
                top.getItem(0)!!.type shouldBe Material.DIAMOND
                click(0)
                player.itemOnCursor.isEmpty shouldBe true
                paper.performTicks(3)
                click(0, ClickType.SHIFT_LEFT)
                player.inventory.getItem(8) shouldBe items[0].asQuantity(48)
            }
        }
    }

    test("results paginate, refresh on permission changes and keep hidden goods out of the counters") {
        withWarehouse {
            val items = twoPages()
            val names = items.associate { it.type.name to "Ресурс" }
            val search = StockSearch(names) { _, _, submit -> submit("ресурс") }
            withMenu(search) { menu ->
                val top = player.openInventory.topInventory
                click(50)
                scheduler.tick()
                top.getItem(51)!!.tooltip() shouldContain "Найдено видов  48"
                click(53)
                top.contents.take(3).map { it!!.type } shouldBe items.drop(45).map { it.type }
                val last = controller.getRelative(BlockFace.EAST, 12)
                denied += last
                repeat(4) { menu.tick() }
                top.contents.take(45).all { it == null } shouldBe true
                top.getItem(51)!!.tooltip() shouldContain "Найдено видов  44"
                top.getItem(51)!!.tooltip() shouldContain "Страница 2 из 2"
                denied.clear()
                repeat(4) { menu.tick() }
                top.contents.take(3).map { it!!.type } shouldBe items.drop(45).map { it.type }
                click(50, ClickType.RIGHT)
                top.getItem(51)!!.tooltip() shouldContain "Страница 1 из 2"
            }
        }
    }

    test("a search reply cannot cross a newer prompt, reset, cursor change, close or loss of access") {
        withWarehouse {
            put(1, Drawer(DrawerLayout.ONE).insert(0, stone, 5)!!.drawer)
            val replies = mutableListOf<(String) -> Unit>()
            val search = StockSearch(plugin) { _, _, reply -> replies += reply }
            fun ask(): (String) -> Unit {
                click(50)
                scheduler.tick()
                return replies.last()
            }
            withMenu(search) { menu ->
                val top = player.openInventory.topInventory
                player.setItemOnCursor(stone)
                click(50, action = InventoryAction.SWAP_WITH_CURSOR)
                player.setItemOnCursor(null)
                click(50)
                player.setItemOnCursor(stone)
                scheduler.tick()
                replies.size shouldBe 0
                player.itemOnCursor shouldBe stone
                player.setItemOnCursor(null)
                val older = ask()
                val current = ask()
                older("iron")
                top.getItem(0)!!.type shouldBe Material.STONE
                current("iron")
                top.getItem(0) shouldBe null
                val beforeReset = ask()
                click(50, ClickType.RIGHT)
                beforeReset("iron")
                top.getItem(0)!!.type shouldBe Material.STONE
                val carried = ask()
                player.setItemOnCursor(stone)
                carried("iron")
                top.getItem(0)!!.type shouldBe Material.STONE
                player.setItemOnCursor(null)
                val closed = ask()
                player.closeInventory()
                menu.open(player, controller)
                closed("iron")
                player.openInventory.topInventory.getItem(0)!!.type shouldBe Material.STONE
                val deniedReply = ask()
                denied += controller
                deniedReply("iron")
                menu.tick()
                menu.viewers shouldBe 0
                denied.clear()
                stock() shouldBe mapOf(stone to 5)
            }
        }
    }

    test("another player can change the leader and return a type to its old hole, only reopening sorts again") {
        withWarehouse {
            val other = paper.addPlayer("WarehouseB").also { it.teleport(controller.location) }
            val gold = ItemStack.of(Material.GOLD_INGOT)
            val iron = ItemStack.of(Material.IRON_INGOT)
            put(1, Drawer(DrawerLayout.FOUR).insert(0, stone, 40)!!.drawer
                .insert(1, gold, 22)!!.drawer.insert(2, iron, 7)!!.drawer)
            fun add(stack: ItemStack) {
                other.inventory.setItem(9, stack)
                storage.deposit(other, controller, 9, single = false)
            }
            withMenu { menu ->
                val top = player.openInventory.topInventory
                add(iron.asQuantity(63))
                menu.tick()
                top.contents.take(3).map { it!!.type } shouldBe listOf(stone.type, gold.type, iron.type)
                top.getItem(2)!!.tooltip() shouldContain "На складе  70"
                storage.take(other, controller, gold, single = false)
                menu.tick()
                top.getItem(1) shouldBe null
                top.getItem(2)!!.type shouldBe iron.type
                storage.take(other, controller, stone, single = false)
                menu.tick()
                add(gold.asQuantity(13))
                menu.tick()
                top.getItem(0) shouldBe null
                top.getItem(1)!!.type shouldBe gold.type
                // A returning type has the same identity, even within the stale-click window.
                click(1, ClickType.SHIFT_LEFT)
                player.inventory.getItem(8) shouldBe gold.asQuantity(13)
                click(89, ClickType.SHIFT_LEFT)
                add(stone.asQuantity(40))
                menu.tick()
                top.contents.take(3).map { it!!.type } shouldBe listOf(stone.type, gold.type, iron.type)
                player.closeInventory()
                menu.open(player, controller)
                val fresh = player.openInventory.topInventory
                fresh.contents.take(3).map { it!!.type } shouldBe listOf(iron.type, stone.type, gold.type)
                click(0, ClickType.SHIFT_LEFT)
                fresh.getItem(0)!!.amount shouldBe 6
                click(0, ClickType.SHIFT_LEFT)
                fresh.getItem(0) shouldBe null
                fresh.getItem(1)!!.type shouldBe stone.type
                stock() shouldBe mapOf(stone to 40, gold to 13)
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
                icon.tooltip() shouldContain "взять 32"
                top.getItem(1)!!.tooltip() shouldContain "взять 15"
                top.getItem(1)!!.tooltip() shouldContain "взять 8"
                top.getItem(1)!!.amount shouldBe 15
                inspect("large", top)
                click(0, ClickType.RIGHT)
                player.itemOnCursor shouldBe named.asQuantity(32)
                player.inventory.getItem(0) shouldBe null
                top.getItem(0)!!.tooltip() shouldContain "1 081 312"
                click(0, ClickType.RIGHT, InventoryAction.SWAP_WITH_CURSOR)
                player.itemOnCursor shouldBe named.asQuantity(31)
                top.getItem(0)!!.tooltip() shouldContain "1 081 313"
                click(0, action = InventoryAction.SWAP_WITH_CURSOR)
                player.itemOnCursor.isEmpty shouldBe true
                click(0)
                player.itemOnCursor shouldBe named.asQuantity(64)
                stock()[named] shouldBe 1_081_280
                click(7, action = InventoryAction.PLACE_ALL)
                stock()[named] shouldBe 1_081_344
                player.openInventory.cursor.isEmpty shouldBe true
            }
        }
    }

    test("a maximum-length lore leaves room for all actions without trimming the real item") {
        withWarehouse {
            val item = stone.clone().apply { editMeta { it.lore(List(256) { i -> Component.text("Строка $i") }) } }
            put(1, Drawer(DrawerLayout.ONE).insert(0, item, 2)!!.drawer)
            withMenu {
                val sample = player.openInventory.topInventory.getItem(0)!!
                sample.itemMeta.lore()!!.size shouldBe 256
                sample.tooltip() shouldContain "в инвентарь"
                click(0)
                player.itemOnCursor shouldBe item.asQuantity(2)
                player.itemOnCursor.itemMeta.lore()!!.size shouldBe 256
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
                top.getItem(50)!!.type shouldBe Material.SPYGLASS
                top.contents.take(45).all { it == null } shouldBe true
                top.getItem(45)!!.type shouldBe Material.ARROW
                top.getItem(46)!!.itemMeta.isHideTooltip shouldBe true
                top.getItem(49)!!.itemMeta.hasCustomModelData() shouldBe false
            }
            plugin.config.set("menu.panel-font", "bad font")
            shouldThrow<IllegalArgumentException> { ControllerMenu(plugin, storage) }
        }
    }

    test("ordinary bottom clicks stay native, cursor deposits and both shift clicks use the network") {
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
                top.contents.take(45).all { it == null } shouldBe true
                top.getItem(51)!!.tooltip() shouldContain "Склад пуст"
                top.getItem(51)!!.tooltip() shouldContain "дисковая стойка"
                inspect("empty", top)
                click(54, ClickType.RIGHT, cancelled = false)
                click(54, cancelled = false)
                stock() shouldBe emptyMap()
                // MockBukkit dispatches the event but does not execute Paper's native pickup.
                player.setItemOnCursor(inv.getItem(9))
                inv.setItem(9, null)
                click(0, ClickType.RIGHT, InventoryAction.PLACE_ONE)
                stock() shouldBe mapOf(stone to 1)
                player.itemOnCursor shouldBe stone.asQuantity(2)
                click(0, action = InventoryAction.SWAP_WITH_CURSOR)
                player.itemOnCursor.isEmpty shouldBe true
                click(49)
                inv.getItem(0) shouldBe stone.asQuantity(5)
                inv.getItem(10) shouldBe gold
                stock() shouldBe mapOf(stone to 15)
                click(81, ClickType.SHIFT_RIGHT)
                stock()[stone] shouldBe 20
                click(55, ClickType.SHIFT_LEFT)
                stock()[gold.asOne()] shouldBe 7
                player.openInventory.cursor.isEmpty shouldBe true
            }
        }
    }

    test("a disk-only network keeps rejected items on the cursor or in the player slot and still accepts ordinary stacks") {
        withWarehouse {
            val rack = controller.getRelative(BlockFace.EAST).apply { type = Material.DROPPER }
            store.disks.mark(rack.state as Dropper) shouldBe true
            val bays = store.disks.rack(rack)!!.inventory
            val disk = DrawerItems(plugin).create(DrawerItem.DISK)
            bays.setItem(0, disk.clone())
            bays.setItem(8, disk.clone())
            controllers.rackChanged(rack)
            val large = stone.clone().apply { editMeta {
                it.persistentDataContainer.set(NamespacedKey(plugin, "payload"), PersistentDataType.BYTE_ARRAY,
                    kotlin.random.Random(42).nextBytes(8192))
            } }
            val bundle = ItemStack.of(Material.BUNDLE).apply { editMeta { (it as BundleMeta).addItem(stone) } }
            withMenu {
                for (item in listOf(disk, bundle, large)) {
                    player.setItemOnCursor(item)
                    click(0, action = InventoryAction.PLACE_ALL)
                    player.itemOnCursor shouldBe item
                    player.setItemOnCursor(null)
                    player.inventory.setItem(9, item)
                    click(54, ClickType.SHIFT_LEFT)
                    player.inventory.getItem(9) shouldBe item
                    stock() shouldBe emptyMap()
                }
                bays.getItem(0) shouldBe disk
                bays.getItem(8) shouldBe disk
                player.setItemOnCursor(stone.asQuantity(7))
                click(0, action = InventoryAction.PLACE_ALL)
                player.itemOnCursor.isEmpty shouldBe true
                stock() shouldBe mapOf(stone to 7)
                click(0, ClickType.RIGHT)
                player.itemOnCursor shouldBe stone.asQuantity(4)
                stock() shouldBe mapOf(stone to 3)
                player.setItemOnCursor(null)
                val barrel = put(2, Drawer(DrawerLayout.ONE))
                click(54, ClickType.SHIFT_RIGHT)
                player.inventory.getItem(9) shouldBe null
                store.find(barrel)!!.drawer!!.slots.single().sample!!.item shouldBe large
            }
        }
    }

    test("top drag debits only accepted items after Paper restores the cursor, bottom drag stays native") {
        withWarehouse {
            put(1, Drawer(DrawerLayout.FOUR, voidOverflow = true).insert(0, stone, 510)!!.drawer.toggleLock())
            withMenu {
                val view = player.openInventory
                val original = stone.asQuantity(9)
                fun drag(first: Int, second: Int): Boolean {
                    val rest = stone.asOne()
                    val proposed = mapOf(first to stone.asQuantity(4), second to stone.asQuantity(4))
                    view.setCursor(rest)
                    val event = paper.callEvent(InventoryDragEvent(view, rest, original, false, proposed))
                    // Paper restores oldCursor on DENY after the event. MockBukkit only dispatches it.
                    if (event.isCancelled) view.setCursor(original)
                    return event.isCancelled
                }
                drag(54, 55) shouldBe false
                drag(2, 55) shouldBe true
                drag(2, 46) shouldBe true
                drag(0, 1) shouldBe true
                scheduler.pendingCount() shouldBe 0
                drag(1, 2) shouldBe true
                stock()[stone] shouldBe 510
                view.cursor shouldBe original
                scheduler.tick()
                stock()[stone] shouldBe 512
                view.cursor shouldBe stone.asQuantity(7)
                view.topInventory.getItem(0)!!.tooltip() shouldContain "На складе  512"
                view.topInventory.getItem(1) shouldBe null
                view.topInventory.getItem(2) shouldBe null
            }
        }
    }

    test("a queued drag never charges a different cursor or a closed view and rechecks container access") {
        withWarehouse {
            val drawer = put(1, Drawer(DrawerLayout.ONE))
            withMenu { menu ->
                val stack = stone.asQuantity(5)
                fun queue() {
                    val view = player.openInventory
                    val event = InventoryDragEvent(view, stone.asQuantity(3), stack, true, mapOf(0 to stone, 1 to stone))
                    paper.callEvent(event).isCancelled shouldBe true
                    view.setCursor(stack)
                }
                queue()
                player.setItemOnCursor(ItemStack.of(Material.DIAMOND))
                scheduler.tick()
                player.itemOnCursor shouldBe ItemStack.of(Material.DIAMOND)
                stock() shouldBe emptyMap()
                queue()
                denied += drawer
                scheduler.tick()
                denied.clear()
                player.itemOnCursor shouldBe stack
                stock() shouldBe emptyMap()
                queue()
                player.closeInventory()
                menu.open(player, controller)
                player.setItemOnCursor(stack)
                scheduler.tick()
                player.itemOnCursor shouldBe stack
                stock() shouldBe emptyMap()
                queue()
                scheduler.tick()
                player.itemOnCursor shouldBe stone.asQuantity(3)
                stock() shouldBe mapOf(stone to 2)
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
                    ClickType.LEFT to InventoryAction.SWAP_WITH_CURSOR,
                )) {
                    click(0, kind, action)
                    click(54, kind, action, cancelled = kind == ClickType.MIDDLE || kind == ClickType.DOUBLE_CLICK)
                }
                click(0, ClickType.SHIFT_LEFT, InventoryAction.NOTHING)
                view.setCursor(stone)
                click(54, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR, cancelled = false)
                click(0, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR)
                click(0)
                click(49, action = InventoryAction.SWAP_WITH_CURSOR)
                view.cursor shouldBe stone
                view.setCursor(icon)
                click(54, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR)
                click(1, action = InventoryAction.PLACE_ALL)
                click(54, action = InventoryAction.PLACE_ALL)
                view.cursor shouldBe icon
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
                player.itemOnCursor shouldBe stone.asQuantity(64)
            }
        }
    }

    test("the player can use bundles normally below and withdraw the whole bundle from the network") {
        withWarehouse {
            put(1, Drawer(DrawerLayout.TWO))
            val bundle = ItemStack.of(Material.BUNDLE)
            val filled = bundle.clone().apply { editMeta { (it as BundleMeta).addItem(stone) } }
            withMenu {
                for ((item, action) in listOf(bundle to InventoryAction.NOTHING, filled to InventoryAction.PICKUP_FROM_BUNDLE)) {
                    player.inventory.setItem(9, item)
                    click(54, ClickType.RIGHT, action, cancelled = false)
                    click(54, ClickType.SHIFT_LEFT)
                    stock() shouldBe mapOf(item to 1)
                    click(0, ClickType.RIGHT, action)
                    player.itemOnCursor shouldBe item
                    player.setItemOnCursor(null)
                    stock() shouldBe emptyMap()
                    paper.performTicks(3)
                }
                player.inventory.setItem(9, stone)
                click(54, ClickType.RIGHT, InventoryAction.NOTHING, cancelled = false)
                stock() shouldBe emptyMap()
            }
        }
    }

    test("a simultaneous replacement is visible immediately but ignores a stale click and retires on disconnect") {
        withWarehouse {
            val original = Drawer(DrawerLayout.ONE).insert(0, stone, 1)!!.drawer
            val drawer = put(1, original)
            withMenu { menu ->
                val oldView = player.openInventory
                val gold = ItemStack.of(Material.GOLD_INGOT)
                store.save(drawer, Drawer(DrawerLayout.ONE).insert(0, gold, 1)!!.drawer, original)
                menu.tick()
                oldView.topInventory.getItem(0)!!.type shouldBe Material.GOLD_INGOT
                oldView.topInventory.getItem(1) shouldBe null
                click(0)
                oldView.cursor.isEmpty shouldBe true
                paper.performTicks(2)
                click(0, ClickType.SHIFT_RIGHT)
                stock() shouldBe mapOf(gold to 1)
                paper.performTicks(1)
                click(0, ClickType.SHIFT_RIGHT)
                player.inventory.getItem(8) shouldBe gold
                click(89, ClickType.SHIFT_LEFT)
                oldView.topInventory.getItem(0)!!.type shouldBe gold.type
                menu.disconnect(controller)
                menu.viewers shouldBe 0
                paper.performTicks(3)
                click(0, view = oldView)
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
                top.contents.take(45).all { it == null } shouldBe true
                top.getItem(51)!!.tooltip() shouldContain "Склад пуст"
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
    listOf("previous", "next", "previous-disabled", "next-disabled", "help", "matching", "page", "search")
        .forEachIndexed { index, key -> plugin.config.set("menu.$key", 51810 + index) }
}

private fun Warehouse.twoPages(): List<ItemStack> {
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
    return items
}

private fun Warehouse.withMenu(search: StockSearch = StockSearch(plugin), check: (ControllerMenu) -> Unit) {
    ControllerMenu(plugin, storage, search).use { menu ->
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
        ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT -> InventoryAction.MOVE_TO_OTHER_INVENTORY
        else -> InventoryAction.PICKUP_ALL
    },
    view: InventoryView = player.openInventory,
    cancelled: Boolean = true,
) {
    val event = InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, raw, type, action)
    paper.callEvent(event).isCancelled shouldBe cancelled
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

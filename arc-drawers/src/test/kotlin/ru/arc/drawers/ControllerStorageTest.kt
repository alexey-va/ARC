package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.protection.ContainerProtection

class ControllerStorageTest : FunSpec({
    test("one click opens storage with a full hand and sneaking deposits once in both game modes") {
        withWarehouse {
            val items = DrawerItems(plugin)
            val front = (controller.blockData as Directional).facing
            put(1, Drawer(DrawerLayout.TWO))
            ControllerMenu(plugin, storage).use { menu ->
                val gameplay = ControllerGameplay(store, items, controllers, DrawerPlacement(plugin, items), storage, menu)
                plugin.server.pluginManager.registerEvents(menu, plugin)
                plugin.server.pluginManager.registerEvents(gameplay, plugin)
                fun click(face: BlockFace = front, hand: EquipmentSlot = EquipmentSlot.HAND, deny: Boolean = false) {
                    val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, player.inventory.getItem(hand),
                        controller, face, hand)
                    if (deny) event.setUseInteractedBlock(Event.Result.DENY)
                    paper.callEvent(event)
                }
                var expected = 0
                for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                    player.gameMode = mode
                    player.isSneaking = false
                    player.inventory.setItemInMainHand(stone.asQuantity(42))
                    click(deny = true)
                    click(front.oppositeFace)
                    click(hand = EquipmentSlot.OFF_HAND)
                    menu.viewers shouldBe 0
                    click()
                    menu.viewers shouldBe 1
                    player.openInventory.topInventory.size shouldBe 54
                    player.inventory.itemInMainHand.amount shouldBe 42
                    player.closeInventory()
                    player.isSneaking = true
                    click()
                    click(hand = EquipmentSlot.OFF_HAND)
                    expected += 42
                    stock()[stone] shouldBe expected
                    player.inventory.itemInMainHand.isEmpty shouldBe true
                    menu.viewers shouldBe 0
                    player.isSneaking = false
                    click()
                    menu.viewers shouldBe 1
                    player.closeInventory()
                }
            }
        }
    }

    test("unclaimed containers remain usable without optional protection plugins") {
        withWarehouse {
            val protection = ContainerProtection()
            protection.allows(player, controller) shouldBe true
            protection.allows(player, put(1, Drawer(DrawerLayout.TWO))) shouldBe true
        }
    }

    test("rebuilding a drawer before the next controller visit drops obsolete entries") {
        withWarehouse {
            val first = put(1, Drawer(DrawerLayout.ONE).insert(0, stone, 2)!!.drawer)
            stock()[stone] shouldBe 2
            store.remove(first)
            val copper = ItemStack.of(Material.COPPER_INGOT)
            val next = Drawer(DrawerLayout.TWO).insert(0, copper, 2)!!.drawer
            put(1, next)
            store.save(first, next.insert(0, copper, 5)!!.drawer, next)
            stock() shouldBe mapOf(copper to 7)
        }
    }

    test("stock counts full cells, separates samples and drains small stacks before the full drawer") {
        withWarehouse {
            val named = stone.clone().apply { editMeta { it.displayName(Component.text("Тёплый камень")) } }
            put(1, Drawer(DrawerLayout.ONE, Capacity.OCTUPLE).insert(0, stone, 16384)!!.drawer)
            val split = put(2, Drawer(DrawerLayout.TWO).insert(0, stone, 9)!!.drawer.insert(1, named, 4)!!.drawer)
            val before = storage.revision(player, controller)
            stock() shouldBe mapOf(stone to 16393, named to 4)
            storage.take(player, controller, stone, single = false)
            stock() shouldBe mapOf(stone to 16329, named to 4)
            store.find(split)!!.drawer!!.slots.first().sample shouldBe null
            player.inventory.getItem(8) shouldBe stone.asQuantity(64)
            (storage.revision(player, controller) != before) shouldBe true
            storage.take(player, controller, named, single = true)
            player.inventory.getItem(7) shouldBe named
            stock()[named] shouldBe 3
        }
    }

    test("one explicit deposit packs existing cells then assigns only unreserved space and cannot void") {
        withWarehouse {
            val full = put(1, Drawer(DrawerLayout.FOUR, voidOverflow = true).insert(0, stone, 510)!!.drawer.toggleLock())
            val extra = put(2, Drawer(DrawerLayout.ONE))
            player.inventory.setItem(9, stone.asQuantity(64))
            storage.deposit(player, controller, 9, single = false)
            store.find(full)!!.drawer!!.slots.map { it.count } shouldBe listOf(512, 0, 0, 0)
            store.find(extra)!!.drawer!!.slots.single().count shouldBe 62
            stock()[stone] shouldBe 574
            store.remove(extra)
            player.inventory.setItem(9, stone.asQuantity(19))
            storage.deposit(player, controller, 9, single = false)
            player.inventory.getItem(9) shouldBe stone.asQuantity(19)
            stock()[stone] shouldBe 512
            // A hopper can still use the explicitly installed void upgrade.
            controllers.insert(controller, stone, 1) shouldBe ControllerDeposit(1, 1)
        }
    }

    test("bulk unload follows even an empty locked sample, skipping hotbar, off hand and new types") {
        withWarehouse {
            put(1, Drawer(DrawerLayout.ONE).insert(0, stone, 1)!!.drawer.toggleLock().take(0, 1))
            put(2, Drawer(DrawerLayout.TWO))
            val inv = player.inventory
            inv.setItem(8, stone.asQuantity(5))
            inv.setItem(9, stone.asQuantity(52))
            inv.setItem(10, ItemStack.of(Material.DIAMOND))
            inv.setItem(35, stone.asQuantity(2))
            inv.setItemInOffHand(stone.clone())
            storage.depositMatching(player, controller)
            stock() shouldBe mapOf(stone to 54)
            inv.getItem(8) shouldBe stone.asQuantity(5)
            inv.getItem(10)?.type shouldBe Material.DIAMOND
            inv.itemInOffHand shouldBe stone
            storage.deposit(player, controller, 8, single = true)
            inv.getItem(8) shouldBe stone.asQuantity(4)
            stock()[stone] shouldBe 55
        }
    }

    test("take respects item limits and leaves overflow in storage in survival and creative") {
        withWarehouse {
            val pearl = ItemStack.of(Material.ENDER_PEARL)
            put(1, Drawer(DrawerLayout.ONE).insert(0, pearl, 64)!!.drawer)
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                player.gameMode = mode
                val inv = player.inventory
                repeat(36) { inv.setItem(it, stone.asQuantity(64)) }
                inv.setItem(23, pearl.asQuantity(13))
                val before = stock().getValue(pearl)
                storage.take(player, controller, pearl, single = false)
                storage.take(player, controller, pearl, single = false)
                inv.getItem(23) shouldBe pearl.asQuantity(16)
                stock()[pearl] shouldBe before - 3
                inv.setItem(5, null)
                storage.take(player, controller, pearl, single = false)
                inv.getItem(5) shouldBe pearl.asQuantity(16)
                stock()[pearl] shouldBe before - 19
            }
        }
    }

    test("cursor moves only committed amounts across multiple containers and never voids an excess") {
        withWarehouse {
            val full = Drawer(DrawerLayout.FOUR, voidOverflow = true).insert(0, stone, 510)!!.drawer.toggleLock()
            val first = put(1, full)
            val second = put(2, full)
            player.setItemOnCursor(stone.asQuantity(9))
            storage.depositCursor(player, controller, 10)
            storage.depositCursor(player, controller, 0)
            player.itemOnCursor shouldBe stone.asQuantity(9)
            storage.depositCursor(player, controller, 9)
            player.itemOnCursor shouldBe stone.asQuantity(5)
            stock()[stone] shouldBe 1024
            storage.depositCursor(player, controller, 5)
            player.itemOnCursor shouldBe stone.asQuantity(5)
            val entry = storage.stock(player, controller)!!.single()
            storage.pickUp(player, controller, entry, half = true)
            player.itemOnCursor shouldBe stone.asQuantity(5)
            player.setItemOnCursor(ItemStack.of(Material.DIAMOND))
            storage.depositCursor(player, controller, 1)
            player.itemOnCursor shouldBe ItemStack.of(Material.DIAMOND)
            player.setItemOnCursor(null)
            denied += first
            denied += second
            storage.pickUp(player, controller, entry, half = false)
            player.itemOnCursor.isEmpty shouldBe true
            denied.clear()
            stock()[stone] shouldBe 1024
        }
    }

    test("right click halves the visible stack and credits all committed parts, including a stale shortfall") {
        withWarehouse {
            val pearl = ItemStack.of(Material.ENDER_PEARL)
            put(1, Drawer(DrawerLayout.ONE).insert(0, pearl, 3)!!.drawer)
            put(2, Drawer(DrawerLayout.ONE).insert(0, pearl, 10)!!.drawer)
            val entry = storage.stock(player, controller)!!.single()
            storage.pickUp(player, controller, entry, half = true)
            player.itemOnCursor shouldBe pearl.asQuantity(7)
            stock()[pearl] shouldBe 6
            player.setItemOnCursor(null)
            storage.pickUp(player, controller, entry, half = false)
            player.itemOnCursor shouldBe pearl.asQuantity(6)
            stock() shouldBe emptyMap()
        }
    }

    test("access, broken links, replacement and distance are checked again on stale clicks") {
        withWarehouse {
            val bridge = put(1, Drawer(DrawerLayout.ONE))
            val end = put(2, Drawer(DrawerLayout.ONE).insert(0, stone, 33)!!.drawer)
            stock()[stone] shouldBe 33
            denied += end
            stock() shouldBe emptyMap()
            storage.take(player, controller, stone, single = false)
            player.inventory.setItem(9, stone.asQuantity(7))
            storage.depositMatching(player, controller)
            player.inventory.getItem(9) shouldBe stone.asQuantity(7)
            denied.clear()
            player.teleport(controller.location.clone().add(10.0, 0.0, 0.0)) shouldBe true
            storage.take(player, controller, stone, single = false)
            storage.revision(player, controller) shouldBe null
            player.teleport(controller.location) shouldBe true
            stock()[stone] shouldBe 33
            denied += controller
            storage.stock(player, controller) shouldBe null
            denied.clear()
            stock()[stone] shouldBe 33
            bridge.type = Material.AIR
            store.isController(controller) shouldBe true
            storage.take(player, controller, stone, single = false)
            stock() shouldBe emptyMap()
            store.find(end)!!.drawer!!.slots.single().count shouldBe 33
            store.setController(controller, false)
            storage.stock(player, controller) shouldBe null
        }
    }

    test("two simultaneous views cannot withdraw the same item or a replacement of another type") {
        withWarehouse {
            val other = paper.addPlayer("WarehouseB").also { it.teleport(controller.location) }
            put(1, Drawer(DrawerLayout.ONE).insert(0, stone, 1)!!.drawer)
            val shown = storage.stock(other, controller)!!.single()
            storage.take(player, controller, stone, single = false)
            player.inventory.setItem(9, ItemStack.of(Material.DIAMOND))
            storage.deposit(player, controller, 9, single = false)
            storage.take(other, controller, shown.item, single = false)
            other.inventory.contains(Material.STONE) shouldBe false
            player.inventory.getItem(8) shouldBe stone
            stock() shouldBe mapOf(ItemStack.of(Material.DIAMOND) to 1)
        }
    }
})

internal class Warehouse(val paper: MockBukkitTestRuntime) {
    val scheduler = TestTaskScheduler()
    val stone = ItemStack.of(Material.STONE)
    private val world = paper.addSimpleWorld("warehouse")
    val controller = world.getBlockAt(4, 64, 4).apply { type = Material.BLAST_FURNACE }
    val player = paper.addPlayer("WarehouseA").also { it.teleport(controller.location) }
    val plugin = paper.createSimplePlugin("ArcDrawers")
    val store = DrawerStore(plugin).apply { setController(controller, true) }
    val controllers = DrawerControllers(store) { _, _, _ -> }.also { store.onDrawerChanged = it::drawerChanged }
    val denied = mutableSetOf<Block>()
    val storage = ControllerStorage(controllers) { _, block -> block !in denied }

    fun stock() = storage.stock(player, controller)!!.associate { it.item to it.count }

    fun put(distance: Int, drawer: Drawer): Block = controller.getRelative(BlockFace.EAST, distance).also {
        it.type = Material.BARREL
        store.save(it, drawer)
    }
}

internal fun withWarehouse(check: Warehouse.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val fixture = Warehouse(paper)
        Tasks.withScheduler(fixture.scheduler) {
            fixture.controllers.use { fixture.check() }
        }
    }
}

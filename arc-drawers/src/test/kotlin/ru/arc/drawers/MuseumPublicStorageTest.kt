package ru.arc.drawers

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.papermc.paper.event.block.BlockPreDispenseEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.block.Dropper
import org.bukkit.block.data.Directional
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.mockbukkit.mockbukkit.inventory.DropperInventoryMock
import org.mockbukkit.mockbukkit.inventory.InventoryMock
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class MuseumPublicStorageTest : FunSpec({
    test("a public hand deposit survives rediscovery and two visitors cannot withdraw the same stock") {
        inMuseum {
            val ingot = ItemStack.of(Material.GOLD_INGOT).apply { editMeta { it.customName(Component.text("Золото")) } }
            first.gameMode = GameMode.ADVENTURE
            first.inventory.setItemInMainHand(ingot.asQuantity(6))
            first.inventory.setItem(12, ingot.asQuantity(17))
            deposit(first)
            withdraw(first) // duplicate swing in the same tick
            first.inventory.itemInMainHand.isEmpty shouldBe true
            first.inventory.getItem(12) shouldBe ingot.asQuantity(17)
            displayed!!.slots[1].count shouldBe 6
            accounts.records.isEmpty() shouldBe true
            store.find(barrel) shouldBe null
            museum.unload(barrel.chunk)
            displayed shouldBe null
            museum.discover(barrel.chunk)
            displayed!!.slots[1].count shouldBe 6
            second.gameMode = GameMode.ADVENTURE
            withdraw(second)
            second.inventory.getItem(8) shouldBe ingot
            displayed!!.slots[1].count shouldBe 5
            paper.performTicks(3)
            first.isSneaking = true
            withdraw(first)
            withdraw(second)
            first.inventory.getItem(12) shouldBe ingot.asQuantity(22)
            second.inventory.getItem(8) shouldBe ingot
            displayed!!.slots[1].count shouldBe 0
            shared().contentStacks() shouldBe emptyList()
        }
    }

    test("old HuskSync stock is invisible to visitors and only its owner can reclaim it with an empty hand") {
        inMuseum {
            val old = ItemStack.of(Material.IRON_INGOT)
            val personal = Drawer(DrawerLayout.FOUR).insert(2, old, 68)!!.drawer
            val saved = requireNotNull(MuseumStorage.encode(personal))
            accounts.records[first.uniqueId] = saved
            val coal = ItemStack.of(Material.COAL, 4)
            first.inventory.setItemInMainHand(coal)
            deposit(first)
            accounts.records[first.uniqueId] shouldBe saved
            second.isSneaking = true
            deposit(second)
            second.inventory.contains(Material.IRON_INGOT) shouldBe false
            displayed!!.slots.map { it.count } shouldBe listOf(0, 4, 0, 0)
            first.isSneaking = true
            accounts.locked += first.uniqueId
            paper.performTicks(3)
            deposit(first)
            accounts.records[first.uniqueId] shouldBe saved
            accounts.locked.clear()
            paper.performTicks(3)
            deposit(first)
            first.inventory.getItem(8) shouldBe old.asQuantity(64)
            accounts.read(first)!!.slots[2].count shouldBe 4
            paper.performTicks(3)
            deposit(first)
            paper.performTicks(3)
            deposit(first)
            first.inventory.getItem(7) shouldBe old.asQuantity(4)
            accounts.read(first)!!.contentStacks() shouldBe emptyList()
            accounts.records.keys shouldBe setOf(first.uniqueId)
            shared().contentStacks() shouldBe listOf(coal)
        }
    }

    test("no spill, stale debit, spectator transfer or duplicate recovery when the inventory is locked or full") {
        inMuseum {
            first.inventory.setItemInMainHand(ItemStack.of(Material.COAL, 5))
            accounts.locked += first.uniqueId
            deposit(first)
            first.inventory.itemInMainHand.amount shouldBe 5
            accounts.locked.clear()
            paper.performTicks(3)
            deposit(first)
            shared().slots[1].count shouldBe 5
            repeat(36) { second.inventory.setItem(it, ItemStack.of(Material.STONE, 64)) }
            second.isSneaking = true
            withdraw(second)
            shared().slots[1].count shouldBe 5
            second.inventory.setItem(11, ItemStack.of(Material.COAL, 62))
            paper.performTicks(3)
            second.gameMode = GameMode.SPECTATOR
            withdraw(second)
            shared().slots[1].count shouldBe 5
            second.gameMode = GameMode.SURVIVAL
            withdraw(second)
            second.inventory.getItem(11) shouldBe ItemStack.of(Material.COAL, 64)
            shared().slots[1].count shouldBe 3
            val raw = MuseumStorage.publicRecord(barrel)
            val next = requireNotNull(MuseumStorage.encode(shared().take(1, 1)))
            MuseumStorage.exchange(barrel, first, null, next) { error("must not debit") } shouldBe false
            shouldThrow<IllegalStateException> {
                MuseumStorage.exchange(barrel, first, raw, next) {
                    first.inventory.setItem(0, ItemStack.of(Material.COAL))
                    error("injected credit failure")
                }
            }
            first.inventory.itemInMainHand.isEmpty shouldBe true
            MuseumStorage.publicRecord(barrel) shouldBe raw
        }
    }

    test("only air at both Spawn positions can be claimed and a missing disk is never replaced") {
        inMuseum {
            MuseumNetwork.install(controller.chunk, "survival", store, items) shouldBe false
            rack.type = Material.PURPLE_CARPET
            MuseumNetwork.install(controller.chunk, "spawn", store, items) shouldBe false
            controller.type shouldBe Material.AIR
            rack.type shouldBe Material.PURPLE_CARPET
            rack.type = Material.DROPPER
            MuseumNetwork.install(controller.chunk, "spawn", store, items) shouldBe false
            MuseumNetwork.owns(rack) shouldBe false
            rack.type = Material.AIR
            installNetwork()
            (controller.blockData as Directional).facing shouldBe BlockFace.SOUTH
            (rack.blockData as Directional).facing shouldBe BlockFace.SOUTH
            MuseumNetwork.controller(rack) shouldBe controller
            controllers.overview(controller) shouldBe ControllerOverview(setOf(rack), 32, 0, 1, 2)
            val inventory = store.disks.rack(rack)!!.inventory
            val secondDisk = inventory.getItem(1)!!.clone()
            inventory.clear(0)
            MuseumNetwork.install(controller.chunk, "spawn", store, items) shouldBe false
            inventory.getItem(0) shouldBe null
            inventory.getItem(1) shouldBe secondDisk
            inventory.setItem(0, items.create(DrawerItem.DISK))
            MuseumNetwork.install(controller.chunk, "spawn", store, items) shouldBe false
            controllers.overview(controller) shouldBe null
        }
    }

    test("the public terminal bypasses Spawn only for its own rack and persists the item on a real disk") {
        inMuseum {
            installNetwork()
            val diamond = ItemStack.of(Material.DIAMOND)
            val external = rack.getRelative(BlockFace.EAST).apply { type = Material.BARREL }
            store.save(external, Drawer(DrawerLayout.ONE).insert(0, diamond, 8)!!.drawer)
            val otherTerminal = external.getRelative(BlockFace.EAST).apply { type = Material.BLAST_FURNACE }
            store.setController(otherTerminal, true)
            controllers.overview(controller) shouldBe ControllerOverview(setOf(rack), 32, 0, 1, 2)
            controllers.overview(otherTerminal) shouldBe ControllerOverview(setOf(external), 1, 1)
            storage.stock(first, otherTerminal) shouldBe null
            storage.stock(first, controller) shouldBe emptyList()
            val gold = ItemStack.of(Material.GOLD_INGOT)
            first.inventory.setItem(9, gold.asQuantity(6))
            storage.deposit(first, controller, 9, single = false)
            first.inventory.getItem(9) shouldBe null
            val beforeReload = store.disks.rack(rack)!!.inventory.getItem(0)!!.clone()
            store.disks.read(beforeReload).drawer.contentStacks() shouldBe listOf(gold.asQuantity(6))
            controllers.chunkChanged(controller.chunk, unloading = true)
            controllers.size shouldBe 1 // The private controller is in the next chunk.
            val restored = DrawerStore(plugin)
            MuseumNetwork.install(controller.chunk, "spawn", restored, items) shouldBe true
            restored.disks.rack(rack)!!.inventory.getItem(0) shouldBe beforeReload
            DrawerControllers(restored) { _, _, _ -> }.use { fresh ->
                val afterReload = ControllerStorage(fresh, museum) { _, _ -> false }
                val entry = afterReload.stock(second, controller)!!.single()
                entry.count shouldBe 6
                afterReload.take(second, controller, entry.item, single = false)
                afterReload.take(first, controller, entry.item, single = false)
                second.inventory.getItem(8) shouldBe gold.asQuantity(6)
                first.inventory.contains(Material.GOLD_INGOT) shouldBe false
                afterReload.stock(first, controller) shouldBe emptyList()
                fresh.stock(otherTerminal) { true } shouldBe listOf(ControllerStock(diamond, 8))
            }
        }
    }

    test("one public warehouse menu survives concurrent clicks and closes on lock, replacement or disk loss") {
        inMuseum {
            installNetwork()
            val coal = ItemStack.of(Material.COAL, 7)
            first.inventory.setItem(9, coal.clone())
            ControllerMenu(plugin, storage).use { menu ->
                plugin.server.pluginManager.registerEvents(menu, plugin)
                first.gameMode = GameMode.ADVENTURE
                menu.open(first, controller)
                menu.open(second, controller)
                menu.viewers shouldBe 2
                val top = first.openInventory.topInventory as InventoryMock
                PlainTextComponentSerializer.plainText().serialize(top.title) shouldBe "Общий склад"
                shift(first, 54)
                menu.tick()
                second.openInventory.topInventory.getItem(0)!!.amount shouldBe 7
                shift(second, 0)
                shift(first, 0)
                second.inventory.getItem(8) shouldBe coal
                first.inventory.contains(Material.COAL) shouldBe false
                accounts.locked += second.uniqueId
                menu.tick()
                menu.viewers shouldBe 1
                val inventory = store.disks.rack(rack)!!.inventory
                inventory.clear(0)
                menu.tick()
                menu.viewers shouldBe 0
                (first.openInventory.topInventory === top) shouldBe false
            }
        }
    }

    test("ordinary rack interactions cannot remove service disks, break blocks or bypass denied targeting") {
        inMuseum {
            installNetwork()
            val top = object : DropperInventoryMock(rack.state as Dropper) {
                override fun getLocation() = rack.location
            }
            val view = first.openInventory(top)!!
            val placement = DrawerPlacement(plugin, items)
            val manager = plugin.server.pluginManager
            val disks = DiskRackGameplay(store.disks, items, controllers, placement) { _, _ -> true }
            manager.registerEvents(disks, plugin)
            ControllerMenu(plugin, storage).use { menu ->
                manager.registerEvents(ControllerGameplay(store, items, controllers, placement, storage, menu), plugin)
                val disk = store.disks.rack(rack)!!.inventory.getItem(0)!!
                paper.callEvent(InventoryOpenEvent(view)).isCancelled shouldBe true
                paper.callEvent(InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, 0,
                    ClickType.LEFT, InventoryAction.PICKUP_ALL)).isCancelled shouldBe true
                paper.callEvent(BlockPreDispenseEvent(rack, disk, 0)).isCancelled shouldBe true
                paper.callEvent(InventoryMoveItemEvent(top, disk, first.inventory, true)).isCancelled shouldBe true
                for (target in listOf(controller, rack)) {
                    paper.callEvent(BlockBreakEvent(target, first)).isCancelled shouldBe true
                    val offhand = PlayerInteractEvent(first, Action.RIGHT_CLICK_BLOCK, null,
                        target, BlockFace.SOUTH, EquipmentSlot.OFF_HAND)
                    paper.callEvent(offhand).useInteractedBlock() shouldBe Event.Result.DENY
                    offhand.useItemInHand() shouldBe Event.Result.DENY
                    val back = PlayerInteractEvent(first, Action.RIGHT_CLICK_BLOCK, null,
                        target, BlockFace.NORTH, EquipmentSlot.HAND)
                    paper.callEvent(back).useInteractedBlock() shouldBe Event.Result.DENY
                    menu.viewers shouldBe 0
                }
                store.disks.rack(rack)!!.inventory.getItem(0) shouldBe disk
                val damaged = rack.state as Dropper
                damaged.snapshotInventory.contents = damaged.inventory.contents
                damaged.persistentDataContainer.remove(NamespacedKey(plugin, "disk_rack"))
                damaged.update(false, false) shouldBe true
                store.disks.rack(rack) shouldBe null
                MuseumNetwork.owns(rack) shouldBe true
                paper.callEvent(InventoryOpenEvent(view)).isCancelled shouldBe true
                paper.callEvent(BlockPreDispenseEvent(rack, disk, 0)).isCancelled shouldBe true
                paper.callEvent(InventoryMoveItemEvent(top, disk, first.inventory, true)).isCancelled shouldBe true
                storage.revision(first, controller) shouldBe null
            }
        }
    }
})

private class Accounts : MuseumAccounts {
    override val serverName = "spawn"
    val locked = mutableSetOf<UUID>()
    val records = mutableMapOf<UUID, String>()
    override fun unlocked(player: Player) = player.uniqueId !in locked
    override fun read(player: Player) = if (unlocked(player)) MuseumStorage.read(records[player.uniqueId]) else null
    override fun withdraw(player: Player, raw: String, exchange: () -> Unit): Boolean {
        if (!unlocked(player)) return false
        records[player.uniqueId] = raw
        exchange()
        return true
    }
}

private class Room(val paper: MockBukkitTestRuntime) {
    val plugin = paper.createSimplePlugin("ArcDrawers")
    val world = paper.addSimpleWorld(MuseumDrawer.WORLD)
    val barrel = world.getBlockAt(-9, 72, -60).apply { type = Material.AIR }
    val controller = world.getBlockAt(-19, 73, -60).apply { type = Material.AIR }
    val rack = world.getBlockAt(-18, 73, -60).apply { type = Material.AIR }
    val first = paper.addPlayer("VisitorA").also { it.teleport(barrel.location) }
    val second = paper.addPlayer("VisitorB").also { it.teleport(barrel.location) }
    val accounts = Accounts()
    val store = DrawerStore(plugin)
    val items = DrawerItems(plugin)
    var displayed: Drawer? = null
    val museum = MuseumDrawer(plugin, store, items, accounts) { _, drawer -> displayed = drawer }
    val controllers = DrawerControllers(store) { _, _, _ -> }.also { store.onDrawerChanged = it::drawerChanged }
    val storage = ControllerStorage(controllers, museum) { _, _ -> false }

    fun installNetwork() {
        MuseumNetwork.install(controller.chunk, "spawn", store, items) shouldBe true
        first.teleport(controller.location)
        second.teleport(rack.location)
    }

    fun deposit(player: Player) = museum.use(player, barrel, 1, Action.RIGHT_CLICK_BLOCK)
    fun withdraw(player: Player) = museum.use(player, barrel, 1, Action.LEFT_CLICK_BLOCK)
    fun shared() = MuseumStorage.read(MuseumStorage.publicRecord(barrel))
    fun shift(player: Player, slot: Int) {
        paper.callEvent(InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, slot,
            ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY)).isCancelled shouldBe true
    }
}

private fun inMuseum(check: Room.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        Tasks.withScheduler(TestTaskScheduler()) {
            failOnUnsupportedMockBukkitOperation {
                val room = Room(paper)
                room.controllers.use {
                    room.museum.use {
                        room.museum.discover(room.barrel.chunk)
                        room.check()
                    }
                }
            }
        }
    }
}

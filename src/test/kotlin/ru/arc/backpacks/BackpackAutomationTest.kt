package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Chest
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.playerstate.PaperPlayerDataPersistence
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.protection.ContainerProtection
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor

class BackpackAutomationTest : FunSpec({
    test("one tick of pickups credits only real deltas, counts similar attempts once and compacts after collecting") {
        automation {
            equip(BackpackModuleType.COLLECTOR, BackpackModuleType.COMPACTOR)
            inventory.setItem(2, iron(60))
            pickup(4)
            inventory.setItem(2, iron(64))
            pickup(6)
            inventory.setItem(3, iron(6))
            clock.tick()
            inventory.getItem(2) shouldBe iron(60)
            inventory.getItem(3) shouldBe null
            total(Material.IRON_BLOCK) shouldBe 1
            total(Material.IRON_INGOT) shouldBe 1
            pickup(6)
            clock.tick()
            inventory.getItem(2) shouldBe iron(60)
            total(Material.IRON_INGOT) shouldBe 1
            pickup(2)
            inventory.setItem(2, iron(64))
            clock.tick()
            // The extra two items may have come from the builder or another plugin.
            inventory.getItem(2) shouldBe iron(64)
            total(Material.IRON_INGOT) shouldBe 1
        }
    }

    test("cancelled, foreign, delayed and stale pickups or a visible bag never consume inventory") {
        automation {
            equip(BackpackModuleType.COLLECTOR)
            pickup(2).isCancelled = true
            pickup(3, owner = UUID.randomUUID())
            pickup(4, delay = 8)
            inventory.setItem(4, iron(9))
            clock.tick()
            total(Material.IRON_INGOT) shouldBe 0
            pickup(3)
            inventory.setItem(4, iron(12))
            listener.refresh(player, null)
            clock.tick()
            total(Material.IRON_INGOT) shouldBe 0
            listener.refresh(player, worn())
            pickup(1)
            inventory.setItem(4, iron(13))
            storage.open(player, Component.text("Test"), items.loadout(worn(), kind), { true }, items::canDeposit) {
                error("Automatic transfer must not edit a live view")
            } shouldBe true
            clock.tick()
            storage.close(player)
            total(Material.IRON_INGOT) shouldBe 0
            inventory.getItem(4) shouldBe iron(13)
        }
    }

    test("a full bag keeps excess pickups and a matching offhand keeps its previous items") {
        automation {
            equip(BackpackModuleType.COLLECTOR, cargo = Array(9) { iron(if (it == 2) 63 else 64) })
            inventory.setItemInOffHand(iron(2))
            pickup(4)
            inventory.setItemInOffHand(iron(6))
            clock.tick()
            total(Material.IRON_INGOT) shouldBe 9 * 64
            inventory.itemInOffHand shouldBe iron(5)
        }
    }

    test("the builder waits for real placement, supports the last block and ignores hand changes and cancellations") {
        automation {
            equip(BackpackModuleType.BUILDER, cargo = cargoWith(ItemStack(Material.STONE, 23)))
            fun place(amount: Int, cancelled: Boolean = false) {
                val hand = ItemStack(Material.STONE, amount)
                inventory.setItemInMainHand(hand)
                val event = mockk<BlockPlaceEvent>()
                every { event.player } returns player
                every { event.isCancelled } returns cancelled
                every { event.canBuild() } returns true
                every { event.hand } returns EquipmentSlot.HAND
                every { event.itemInHand } returns hand
                listener.onPlace(event)
            }
            place(1, cancelled = true)
            inventory.setItemInMainHand(null)
            clock.tick()
            total(Material.STONE) shouldBe 23
            place(2)
            inventory.setItemInMainHand(ItemStack(Material.DIRT))
            clock.tick()
            inventory.itemInMainHand.type shouldBe Material.DIRT
            place(1)
            inventory.setItemInMainHand(null)
            clock.tick()
            inventory.itemInMainHand shouldBe ItemStack(Material.STONE, 23)
            total(Material.STONE) shouldBe 0
        }
    }

    test("unloading ignores virtual windows and cancelled clicks before accepting a real accessible chest") {
        automation {
            equip(BackpackModuleType.UNLOADER, cargo = cargoWith(iron(12)))
            val virtual = plugin.server.createInventory(null, 27)
            virtual.setItem(0, iron(2))
            player.openInventory(virtual)
            unload()
            virtual.getItem(0) shouldBe iron(2)
            total(Material.IRON_INGOT) shouldBe 12
            player.closeInventory()
            val block = player.location.block
            block.type = Material.CHEST
            val holder = block.state as Chest
            val menu = plugin.server.createInventory(holder, 27)
            menu.setItem(0, iron(2))
            player.openInventory(menu)
            unload().isCancelled shouldBe false
            menu.getItem(0) shouldBe iron(2)
            total(Material.IRON_INGOT) shouldBe 12
            player.closeInventory()
            val chest = holder.inventory
            chest.setItem(0, iron(2))
            player.openInventory(chest)
            unload(cancelled = true)
            chest.getItem(0) shouldBe iron(2)
            total(Material.IRON_INGOT) shouldBe 12
            unload().isCancelled shouldBe true
            chest.getItem(0) shouldBe iron(14)
            total(Material.IRON_INGOT) shouldBe 0
            unload()
            chest.getItem(0) shouldBe iron(14)
        }
    }
})

private fun iron(count: Int) = ItemStack(Material.IRON_INGOT, count)
private fun cargoWith(stack: ItemStack) = arrayOfNulls<ItemStack>(9).apply { this[8] = stack }

private fun automation(test: AutomationFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val clock = TestTaskScheduler()
        Tasks.withScheduler(clock) {
            // Both pickup permission accessors throw in the stock MockBukkit player.
            val player = object : PlayerMock(paper.server, "Collector") {
                override fun getCanPickupItems() = true
            }
            paper.server.addPlayer(player)
            AutomationFixture(paper.createSimplePlugin("AutomationTest"), player, clock).use(test)
        }
    }
}

private class AutomationFixture(val plugin: Plugin, val player: Player, val clock: TestTaskScheduler) : AutoCloseable {
    val items = BackpackItems { ItemStack(Material.PAPER) }
    val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
    val storage = BackpackStorage(plugin)
    val inventory = player.inventory
    private val slots = BackpackSlotStore(plugin, null, "local", Executor { it.run() }, { task ->
        task()
        CompletableFuture.completedFuture(Unit)
    }, PaperPlayerDataPersistence {}, { _, _, _ -> {} }, {})
    private val tasks = LifecycleTaskScope()
    val listener = BackpackAutomation(plugin, slots, items, storage, ContainerProtection(), tasks)
    init {
        player.gameMode = GameMode.SURVIVAL
        slots.track(player)
    }

    fun equip(vararg modules: BackpackModuleType, cargo: Array<ItemStack?> = arrayOfNulls(9)) {
        val bag = checkNotNull(items.create(kind, cargo))
        items.saveModules(bag, Array(4) { modules.getOrNull(it)?.item() })
        items.saveFilter(bag, BackpackFilterMode.ALLOW, arrayOfNulls<ItemStack>(9).apply { this[3] = iron(1) })
        slots.replace(player, BackpackSlots(worn = bag))
        listener.refresh(player, bag)
    }

    fun worn() = checkNotNull(slots.get(player)?.worn)
    fun total(type: Material) = items.contents(worn(), kind).filterNotNull().filter { it.type == type }.sumOf { it.amount }

    fun pickup(amount: Int, owner: UUID? = null, delay: Int = 0): EntityPickupItemEvent {
        val drop = mockk<Item>()
        every { drop.owner } returns owner
        every { drop.pickupDelay } returns delay
        every { drop.itemStack } returns iron(amount)
        return EntityPickupItemEvent(player, drop, 0).also(listener::onPickup)
    }

    fun unload(cancelled: Boolean = false) = InventoryClickEvent(
        player.openInventory, InventoryType.SlotType.CONTAINER, 0, ClickType.SHIFT_RIGHT,
        InventoryAction.MOVE_TO_OTHER_INVENTORY,
    ).apply {
        isCancelled = cancelled
        listener.onUnload(this)
    }

    override fun close() {
        storage.close()
        tasks.close()
        slots.close()
    }
}

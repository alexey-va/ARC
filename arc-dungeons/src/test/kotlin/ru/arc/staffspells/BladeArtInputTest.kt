package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Item
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.eliteloot.BladeStyle
import ru.arc.eliteloot.bladeSerialKey
import ru.arc.eliteloot.bladeStyleKey
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class BladeArtInputTest : FreeSpec({
    "Q is cancelled without writing the inventory and casts once after Paper restores that exact sword" {
        bladeInput {
            val grip = requireNotNull(bladeGrip(player))
            val sword = takeSword()
            drop(sword).isCancelled shouldBe true
            drop(sword).isCancelled shouldBe true
            player.inventory.itemInMainHand.type shouldBe Material.AIR
            player.inventory.contents.filterNotNull().none { it.type == sword.type } shouldBe true
            casts shouldBe emptyList()

            player.inventory.setItemInMainHand(sword.clone())
            swap().isCancelled shouldBe true
            tick()
            casts shouldBe listOf(grip)
            parries shouldBe emptyList()
            player.inventory.itemInMainHand shouldBe sword
            player.inventory.contents.filterNotNull().count { it.type == sword.type } shouldBe 1
            swap().isCancelled shouldBe true
            parries shouldBe emptyList()
            tick()
            swap().isCancelled shouldBe true
            parries shouldBe listOf(grip)
            casts shouldBe listOf(grip)
        }
    }

    "an empty offhand does not prevent parry or change the restored sword" {
        bladeInput {
            val blade = player.inventory.itemInMainHand.clone()
            fire(PlayerSwapHandItemsEvent(player, ItemStack(Material.AIR), blade)).isCancelled shouldBe true
            player.inventory.itemInMainHand shouldBe blade
            player.inventory.itemInOffHand.type.isAir shouldBe true
            parries shouldBe listOf(requireNotNull(bladeGrip(player)))
        }
    }

    "F routes the main-hand blade immediately, leaving Shift+F, offhand and altered swaps alone" {
        bladeInput {
            val sword = player.inventory.itemInMainHand.clone()
            val grip = requireNotNull(bladeGrip(player))
            val shield = ItemStack(Material.SHIELD)
            player.inventory.setItemInOffHand(shield)
            player.isSneaking = true
            swap().isCancelled shouldBe false
            player.isSneaking = false
            swap(cancelled = true).isCancelled shouldBe true
            swap(off = bladeInputSword()).isCancelled shouldBe false
            swap(main = ItemStack(Material.STONE)).isCancelled shouldBe false
            player.inventory.setItemInOffHand(sword)
            player.inventory.setItemInMainHand(shield)
            swap().isCancelled shouldBe false
            player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND_SWORD))
            swap().isCancelled shouldBe false
            parries shouldBe emptyList()

            player.inventory.setItemInMainHand(sword)
            player.inventory.setItemInOffHand(shield)
            repeat(3) { swap().isCancelled shouldBe true }
            parries shouldBe listOf(grip)
            player.inventory.itemInMainHand shouldBe sword
            player.inventory.itemInOffHand shouldBe shield
            restoredQ()
            tick()
            casts shouldBe emptyList()
        }
    }

    "Q does not own plugin drops, ordinary items, offhand drops or previously cancelled events" {
        bladeInput {
            val sword = player.inventory.itemInMainHand.clone()
            drop(sword).isCancelled shouldBe false // main hand never emptied
            takeSword()
            drop(sword, thrower = null).isCancelled shouldBe false
            drop(sword, thrower = UUID.randomUUID()).isCancelled shouldBe false
            drop(sword, spawned = true).isCancelled shouldBe false
            drop(ItemStack(Material.DIAMOND_SWORD)).isCancelled shouldBe false
            drop(sword.clone().apply { editMeta { it.persistentDataContainer.remove(bladeSerialKey) } })
                .isCancelled shouldBe false
            drop(sword, cancelled = true).isCancelled shouldBe true
            drop(sword.clone().apply { amount = 2 }).isCancelled shouldBe true
            player.inventory.setItemInOffHand(sword)
            click(ClickType.DROP, InventoryAction.DROP_ONE_SLOT)
            drop(sword).isCancelled shouldBe false
            player.inventory.setItemInMainHand(sword)
            tick()
            casts shouldBe emptyList()
        }
    }

    "default inventory, creative outside and container drops stay native, including cursor drops" {
        bladeInput {
            val sword = takeSword()
            click(ClickType.DROP, InventoryAction.DROP_ONE_SLOT)
            drop(sword).isCancelled shouldBe false
            click(ClickType.CONTROL_DROP, InventoryAction.DROP_ALL_SLOT)
            drop(sword).isCancelled shouldBe false
            click(ClickType.LEFT, InventoryAction.DROP_ALL_CURSOR)
            drop(sword).isCancelled shouldBe false
            click(ClickType.RIGHT, InventoryAction.DROP_ONE_CURSOR)
            drop(sword).isCancelled shouldBe false
            player.openInventory(paper.server.createInventory(player, InventoryType.CHEST))
            drop(sword).isCancelled shouldBe false
            player.inventory.setItemInMainHand(sword)
            swap().isCancelled shouldBe false
            player.closeInventory()
            player.gameMode = GameMode.CREATIVE
            val creative = view(InventoryType.CREATIVE)
            player.openInventory(creative)
            fire(InventoryCreativeEvent(creative, InventoryType.SlotType.OUTSIDE, -999, takeSword()))
            drop(sword).isCancelled shouldBe false
            player.inventory.setItemInMainHand(sword)
            tick()
            casts shouldBe emptyList()
            // The marker is consumed by its own paired drop, even if a real Q follows in this tick.
            click(ClickType.DROP, InventoryAction.DROP_ONE_SLOT)
            drop(takeSword()).isCancelled shouldBe false
            player.inventory.setItemInMainHand(sword)
            restoredQ()
            tick()
            casts shouldBe listOf(requireNotNull(bladeGrip(player)))
        }
    }

    "restoration rejects missing, moved, modified or replaced swords, even with the same style" {
        bladeInput {
            val sword = takeSword()
            drop(sword).isCancelled shouldBe true
            tick()
            player.inventory.setItemInMainHand(sword)
            restoredQ()
            player.inventory.setItemInMainHand(bladeInputSword())
            tick()
            restoredQ()
            player.inventory.setItemInMainHand(player.inventory.itemInMainHand.clone().apply {
                editMeta { it.displayName(Component.text("Changed")) }
            })
            tick()
            restoredQ()
            player.inventory.setItem(1, player.inventory.itemInMainHand.clone())
            player.inventory.heldItemSlot = 1
            tick()
            restoredQ()
            fire(PlayerItemHeldEvent(player, 1, 0))
            fire(PlayerItemHeldEvent(player, 0, 1))
            tick()
            restoredQ().isCancelled = false // later listener changed the final decision
            tick()
            casts shouldBe emptyList()
        }
    }

    "pending Q cannot cross a click, a screen, death, a world transition, quit, or shutdown" {
        bladeInput {
            restoredQ()
            click(ClickType.LEFT, InventoryAction.PICKUP_ALL)
            tick()
            restoredQ()
            player.openInventory(paper.server.createInventory(player, InventoryType.CHEST))
            player.closeInventory()
            tick()
            restoredQ()
            fire(PlayerDeathEvent(player, DamageSource.builder(DamageType.GENERIC).build(), emptyList(), 0, "died"))
            tick()
            restoredQ()
            fire(PlayerChangedWorldEvent(player, player.world))
            tick()
            restoredQ()
            fire(PlayerQuitEvent(player, Component.empty()))
            tick()
            restoredQ()
            scope.close()
            tick()
            casts shouldBe emptyList()
        }
    }

    "earlier plugin vetoes win and cancelled blade controls never reach native monitors" {
        bladeInput(vetoFirst = true) {
            val grip = requireNotNull(bladeGrip(player))
            restoredQ()
            swap().isCancelled shouldBe true
            tick()
            casts shouldBe emptyList()
            parries shouldBe emptyList()
            veto = false
            swap().isCancelled shouldBe true
            parries shouldBe listOf(grip)
            tick()
            veto = true
            click(ClickType.LEFT, InventoryAction.DROP_ALL_CURSOR)
            drop(ItemStack(Material.STONE)).isCancelled shouldBe true
            veto = false
            restoredQ()
            tick()
            casts shouldBe listOf(grip)
            nativeInputs shouldBe 0
            swap(off = ItemStack(Material.STONE)).isCancelled shouldBe false
            nativeInputs shouldBe 1
        }
    }
})

private fun bladeInputSword() = ItemStack(Material.DIAMOND_SWORD).apply {
    editMeta {
        it.persistentDataContainer.set(bladeStyleKey, PersistentDataType.STRING, BladeStyle.RIFT.id)
        it.persistentDataContainer.set(bladeSerialKey, PersistentDataType.STRING, UUID.randomUUID().toString())
    }
}

private class BladeInputFixture(
    val paper: MockBukkitTestRuntime,
    val scheduler: TestTaskScheduler,
    val scope: LifecycleTaskScope,
    var veto: Boolean,
) {
    val player: PlayerMock = paper.addPlayer("blade-input").apply {
        teleport(Location(paper.addSimpleWorld("blade-input"), 0.5, 64.0, 0.5))
        inventory.setItemInMainHand(bladeInputSword())
    }
    val casts = mutableListOf<BladeGrip>()
    val parries = mutableListOf<BladeGrip>()
    var nativeInputs = 0

    init {
        val plugin = paper.createSimplePlugin("blade-art-input")
        val manager = paper.server.pluginManager
        if (veto) manager.registerEvents(object : Listener {
            @EventHandler(priority = EventPriority.LOWEST)
            fun onDrop(event: PlayerDropItemEvent) { if (veto) event.isCancelled = true }

            @EventHandler(priority = EventPriority.LOWEST)
            fun onSwap(event: PlayerSwapHandItemsEvent) { if (veto) event.isCancelled = true }

            @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
            fun otherDrop(event: PlayerDropItemEvent) { nativeInputs++ }

            @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
            fun otherSwap(event: PlayerSwapHandItemsEvent) { nativeInputs++ }
        }, plugin)
        manager.registerEvents(BladeArtInput(scope, { _, grip -> casts += grip }, { _, grip -> parries += grip }), plugin)
    }

    fun tick() {
        paper.performTicks(1)
        scheduler.tick(1)
    }

    fun <T : Event> fire(event: T): T = event.also { paper.server.pluginManager.callEvent(it) }

    fun takeSword(): ItemStack = player.inventory.itemInMainHand.clone().also {
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
    }

    fun restoredQ(): PlayerDropItemEvent {
        val sword = takeSword()
        val event = drop(sword)
        event.isCancelled shouldBe true
        player.inventory.setItemInMainHand(sword)
        return event
    }

    fun drop(
        stack: ItemStack,
        thrower: UUID? = player.uniqueId,
        spawned: Boolean = false,
        cancelled: Boolean = false,
    ): PlayerDropItemEvent {
        // MockBukkit 4.116.3 does not implement Item.thrower. Model Paper's pre-spawn item here.
        val item = mockk<Item>()
        every { item.itemStack } returns stack
        every { item.thrower } returns thrower
        every { item.isValid } returns spawned
        return fire(PlayerDropItemEvent(player, item).apply { isCancelled = cancelled })
    }

    fun swap(
        main: ItemStack = player.inventory.itemInOffHand.clone(),
        off: ItemStack = player.inventory.itemInMainHand.clone(),
        cancelled: Boolean = false,
    ) = fire(PlayerSwapHandItemsEvent(player, main, off).apply { isCancelled = cancelled })

    fun view(type: InventoryType): InventoryView {
        val view = mockk<InventoryView>(relaxed = true)
        every { view.player } returns player
        every { view.type } returns type
        every { view.topInventory } returns player.openInventory.topInventory
        every { view.bottomInventory } returns player.inventory
        every { view.convertSlot(any()) } answers { firstArg() }
        return view
    }

    fun click(click: ClickType, action: InventoryAction) = fire(InventoryClickEvent(
        view(InventoryType.CRAFTING), InventoryType.SlotType.CONTAINER, 0, click, action,
    ))
}

private fun bladeInput(vetoFirst: Boolean = false, block: BladeInputFixture.() -> Unit) =
    failOnUnsupportedMockBukkitOperation {
        val scheduler = TestTaskScheduler()
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(scheduler) {
                LifecycleTaskScope(scheduler).use { scope ->
                    BladeInputFixture(paper, scheduler, scope, vetoFirst).block()
                }
            }
        }
    }

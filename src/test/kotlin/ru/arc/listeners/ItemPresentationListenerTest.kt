package ru.arc.listeners

import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Item
import org.bukkit.event.EventHandler
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.world.LootGenerateEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import ru.arc.TestBase

class ItemPresentationListenerTest : TestBase() {
    private val listener = ItemPresentationListener()

    @Test
    fun `stored inventory has no migration callbacks`() {
        val handlers = ItemPresentationListener::class.java.declaredMethods
            .filter { it.isAnnotationPresent(EventHandler::class.java) }
            .map { it.parameterTypes.single().simpleName }
        assertEquals(emptyList<String>(), handlers.filter { it in setOf(
            "PlayerJoinEvent", "PlayerItemHeldEvent", "PlayerInventorySlotChangeEvent",
            "InventoryOpenEvent", "InventoryCloseEvent", "EntityPickupItemEvent", "ItemSpawnEvent",
        ) })
        assertEquals("inventoryRefresh=off lore=results-only presented=0", listener.diagnostics())
    }

    @Test
    fun `generated gear gets lore and existing inventory stays intact`() {
        val player = server.addPlayer()
        val sword = ItemStack(Material.DIAMOND_SWORD).apply {
            addUnsafeEnchantment(Enchantment.SHARPNESS, 2)
            editMeta { it.lore(listOf(Component.text("Подпись"))) }
        }
        player.inventory.setItem(0, sword.clone())
        val stone = ItemStack(Material.STONE, 32)
        val loot = mutableListOf(sword, stone)
        val event = mockk<LootGenerateEvent>()
        every { event.loot } returns loot
        listener.onLootGenerated(event)
        assertSame(stone, loot[1])
        assertEquals(sword.enchantments, loot[0].enchantments)
        assertNotEquals(sword.lore(), loot[0].lore())
        assertEquals(sword.lore()!!.single(), loot[0].lore()!!.last())
        server.scheduler.performOneTick()
        assertEquals(sword, player.inventory.getItem(0))
    }

    @Test
    fun `only a fresh catch gets lore and hooking an existing item does nothing`() {
        val bow = ItemStack(Material.BOW).apply { addUnsafeEnchantment(Enchantment.MENDING, 1) }
        val caught = mockk<Item>()
        every { caught.itemStack } returns bow
        var updated: ItemStack? = null
        every { caught.itemStack = any() } answers { updated = firstArg() }
        val event = mockk<PlayerFishEvent>()
        every { event.caught } returns caught
        every { event.state } returns PlayerFishEvent.State.CAUGHT_ENTITY
        listener.onCatch(event)
        assertEquals(null, updated)
        every { event.state } returns PlayerFishEvent.State.CAUGHT_FISH
        listener.onCatch(event)
        assertEquals(bow.enchantments, updated!!.enchantments)
        assertNotEquals(bow.lore(), updated!!.lore())
    }

    @Test
    fun `the enchanting table decorates the applied result but never a replacement in the same slot`() {
        val player = server.addPlayer()
        val table = server.createInventory(null, 9)
        requireNotNull(player.openInventory(table))
        val input = ItemStack(Material.DIAMOND_SWORD)
        val event = mockk<EnchantItemEvent>()
        every { event.isCancelled } returns false
        every { event.enchanter } returns player
        every { event.inventory } returns table
        every { event.item } returns input
        every { event.enchantsToAdd } returns mutableMapOf(Enchantment.SHARPNESS to 2)
        val expected = input.clone().apply { addUnsafeEnchantment(Enchantment.SHARPNESS, 2) }
        listener.onEnchant(event)
        table.setItem(0, expected.clone())
        server.scheduler.performOneTick()
        val result = requireNotNull(table.getItem(0))
        assertEquals(expected.enchantments, result.enchantments)
        assertNotEquals(expected.lore(), result.lore())

        listener.onEnchant(event)
        val replacement = expected.clone().apply { editMeta { it.displayName(Component.text("Старый меч")) } }
        table.setItem(0, replacement.clone())
        server.scheduler.performOneTick()
        assertEquals(replacement, table.getItem(0))

        listener.onEnchant(event)
        every { event.isCancelled } returns true
        table.setItem(0, expected.clone())
        server.scheduler.performOneTick()
        assertEquals(expected, table.getItem(0))
    }
}

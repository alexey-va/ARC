package ru.arc.listeners

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.TestBase
import ru.arc.enchanting.EquipmentEnchantmentPresentation

class PickupListenerTest : TestBase() {
    private val listener = PickupListener()

    private fun change(owner: Player, index: Int) = listener.onSlotChange(mockk<PlayerInventorySlotChangeEvent> {
        every { player } returns owner
        every { slot } returns index
    })

    @Test
    fun `one tick visits distinct converted slots and uses their final contents`() {
        val player = server.addPlayer()
        server.scheduler.performOneTick()
        val inventory = player.inventory
        inventory.setItem(0, ItemStack(Material.STONE))
        inventory.setItem(1, ItemStack(Material.DIRT))
        val last = inventory.size - 1
        inventory.setItem(last, ItemStack(Material.CLAY))
        change(player, 0)
        change(player, last)
        change(player, 0)
        inventory.setItem(0, ItemStack(Material.DIAMOND))
        assertTrue("pending=1" in listener.diagnostics())
        mockkObject(EquipmentEnchantmentPresentation) {
            every { EquipmentEnchantmentPresentation.ordinary(any()) } answers {
                val item = firstArg<ItemStack>()
                if (item.type == Material.DIAMOND) ItemStack(Material.EMERALD) else item
            }
            server.scheduler.performOneTick()
            verify(exactly = 2) { EquipmentEnchantmentPresentation.ordinary(any()) }
        }
        assertEquals(Material.EMERALD, inventory.getItem(0)?.type)
        assertEquals(Material.DIRT, inventory.getItem(1)?.type)
        assertEquals(Material.CLAY, inventory.getItem(last)?.type)
        assertEquals("inventoryRefresh pending=0 full=0 partial=1 slotsChecked=2", listener.diagnostics())
    }

    @Test
    fun `a lifecycle pass wins in either order and invalid slots fall back to a full scan`() {
        val player = server.addPlayer()
        server.scheduler.performOneTick()
        val held = PlayerItemHeldEvent(player, 0, 1)
        change(player, 3)
        listener.onHeldItemChange(held)
        change(player, 4)
        server.scheduler.performOneTick()
        listener.onHeldItemChange(held)
        change(player, 5)
        server.scheduler.performOneTick()
        change(player, -1)
        server.scheduler.performOneTick()
        change(player, 4)
        change(player, player.inventory.size)
        server.scheduler.performOneTick()
        assertEquals("inventoryRefresh pending=0 full=4 partial=0 slotsChecked=${4 * player.inventory.size}", listener.diagnostics())
    }

    @Test
    fun `disconnect before the task discards pending slots without touching inventory`() {
        val player = server.addPlayer()
        server.scheduler.performOneTick()
        change(player, 0)
        assertTrue(player.disconnect())
        server.scheduler.performOneTick()
        assertEquals("inventoryRefresh pending=0 full=0 partial=0 slotsChecked=0", listener.diagnostics())
    }
}

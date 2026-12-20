package ru.arc.util

import com.github.stefvanschie.inventoryframework.gui.type.ChestGui
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.inventory.ItemStackMock
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import ru.arc.TestBase
import ru.arc.gui.GuiItems
import java.util.UUID

class GuiUtilsTest : TestBase() {
    @Test
    fun `background cache keeps material and model variants separate`() {
        val material = Material.GRAY_STAINED_GLASS_PANE
        val plain = GuiUtils.background()
        assertEquals(material, plain.item.type)
        assertFalse(plain.item.hasCustomModelDataSafe(), "Portable default must not require a resource pack")
        val modeled = GuiUtils.background(material, 1000)
        assertEquals(material, modeled.item.type)
        assertEquals(1000, modeled.item.customModelDataOrNull)
        assertSame(modeled, GuiUtils.background(material, 1000))
        assertNotSame(modeled, GuiUtils.background(material, 2000))
        assertNotSame(plain, GuiUtils.background(Material.BLACK_STAINED_GLASS_PANE))
    }

    @Test
    fun `background cancels attempts to take the filler`() {
        val player = server.addPlayer()
        val background = GuiUtils.background(Material.BLACK_STAINED_GLASS_PANE)
        val chest = server.createInventory(null, 9)
        chest.setItem(0, background.item)
        player.openInventory(chest)
        for ((click, action) in listOf(
            ClickType.LEFT to InventoryAction.PICKUP_ALL,
            ClickType.SHIFT_LEFT to InventoryAction.MOVE_TO_OTHER_INVENTORY,
        )) {
            val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, 0, click, action)
            assertFalse(event.isCancelled)
            background.callAction(event)
            assertTrue(event.isCancelled, click.name)
        }
    }

    @Test
    fun `temporary name and lore are restored before the callback and only once`() {
        val stack = ItemStackMock(Material.DIAMOND, 1)
        val name = Component.text("Original", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false)
        val lore = listOf(Component.text("Line 1").decoration(TextDecoration.ITALIC, false))
        stack.itemMeta = stack.itemMeta.apply { displayName(name); lore(lore) }
        var callbacks = 0
        val task = GuiUtils.temporaryChange(stack, Component.text("Wait"), listOf(Component.text("Busy")), 2, {
            assertEquals(name, stack.itemMeta.displayName())
            assertEquals(lore, stack.itemMeta.lore())
            callbacks++
        })
        assertNotNull(task)
        server.scheduler.performOneTick()
        assertEquals("Wait", stack.displayNamePlain)
        assertEquals("Busy", TextUtils.plain(stack.itemMeta.lore()!!.single()))
        assertEquals(0, callbacks)
        server.scheduler.performOneTick()
        assertEquals(1, callbacks)
        server.scheduler.performTicks(3)
        assertEquals(1, callbacks)
    }

    @Test
    fun `negative delay leaves the change in place without scheduling a callback`() {
        val stack = ItemStackMock(Material.DIAMOND, 1)
        val task = GuiUtils.temporaryChange(stack, Component.text("Permanent"), null, -1, { error("Unexpected callback") })
        assertNull(task)
        server.scheduler.performTicks(2)
        assertEquals("Permanent", stack.displayNamePlain)
    }

    @Test
    fun `zero delay clears temporary lore on an originally plain item on the next tick`() {
        val stack = ItemStackMock(Material.DIAMOND, 1)
        var calls = 0
        GuiUtils.temporaryChange(stack, null, listOf(Component.text("Busy")), 0, { calls++ })
        assertTrue(stack.itemMeta.hasLore())
        assertEquals(0, calls)
        server.scheduler.performOneTick()
        assertFalse(stack.itemMeta.hasLore())
        assertEquals(1, calls)
    }

    @Test
    fun `rapid clicks are blocked only for the same player and restore the original button`() {
        val player = UUID.randomUUID()
        val item = GuiItems.create(ItemStackMock(Material.DIAMOND, 1))
        val gui = mock<ChestGui>()
        assertTrue(GuiUtils.cooldownCheck(item, player, gui))
        assertFalse(GuiUtils.cooldownCheck(item, player, gui))
        assertEquals("Не кликайте так быстро!", item.item.displayNamePlain)
        assertTrue(GuiUtils.cooldownCheck(item, UUID.randomUUID(), gui))
        server.scheduler.performTicks(10)
        assertNull(item.item.itemMeta.displayName())
        verify(gui).update()
    }

    @Test
    fun `cooldown does not require an open menu`() {
        val player = UUID.randomUUID()
        val item = GuiItems.create(ItemStackMock(Material.DIAMOND, 1))
        assertTrue(GuiUtils.cooldownCheck(item, player, null))
        assertFalse(GuiUtils.cooldownCheck(item, player, null))
        server.scheduler.performTicks(10)
        assertNull(item.item.itemMeta.displayName())
    }

    @Test
    fun `delayed menu is constructed on the main thread and shown once after its delay`() {
        val player = server.addPlayer()
        val gui = mock<ChestGui>()
        var constructed = 0
        GuiUtils.constructAndShowAsync({
            assertTrue(server.isPrimaryThread)
            constructed++
            gui
        }, player, 2)
        server.scheduler.performOneTick()
        assertEquals(0, constructed)
        verifyNoInteractions(gui)
        server.scheduler.performOneTick()
        verify(gui).show(player)
        server.scheduler.performTicks(3)
        assertEquals(1, constructed)
        verify(gui).show(player)
    }

    @Test
    fun `a failed menu does not prevent the next default-delay menu from opening`() {
        val player = server.addPlayer()
        val gui = mock<ChestGui>()
        var attempts = 0
        GuiUtils.constructAndShowAsync({ attempts++; error("Construction failed") }, player)
        GuiUtils.constructAndShowAsync({ gui }, player)
        verifyNoInteractions(gui)
        server.scheduler.performOneTick()
        assertEquals(1, attempts)
        verify(gui).show(player)
    }
}

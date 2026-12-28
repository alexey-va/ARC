package ru.arc.commands

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import ru.arc.TestBase
import ru.arc.backpacks.BackpackItems
import ru.arc.backpacks.BackpacksModule
import ru.arc.commands.arc.subcommands.BackpackSubCommand

class BackpackCommandTest : CommandDispatchTestBase() {
    @BeforeEach
    override fun setUpBase() {
        // TestBase has no ItemsAdder. Enable the route while ARC binds the packaged descriptor.
        mockkObject(BackpacksModule) {
            every { BackpacksModule.isAvailable() } returns true
            super.setUpBase()
        }
    }

    @Test
    fun `short and existing routes open the same screens and filter give by permission`() {
        val player = server.addPlayer("Visitor")
        val shortcut = requireNotNull(plugin.getCommand("backpack"))
        val arc = requireNotNull(plugin.getCommand("arc"))
        assertSame(shortcut, server.commandMap.getCommand("backpack"))
        assertSame(shortcut, server.commandMap.getCommand("arc:backpack"))
        val items = BackpackItems { ItemStack(Material.PAPER) }
        mockkObject(BackpacksModule) {
            every { BackpacksModule.isAvailable() } returns true
            assertTrue(BackpackSubCommand.isAvailable())
            assertNull(BackpackSubCommand.permission)
            every { BackpacksModule.openManagement(player) } returns true
            every { BackpacksModule.openEquipped(player) } returns true
            every { BackpacksModule.activeItems } returns items

            assertTrue(server.dispatchCommand(player, "backpack"))
            assertNull(player.nextComponentMessage())
            verify(exactly = 1) { BackpacksModule.openManagement(player) }
            assertTrue(server.dispatchCommand(player, "arc backpack"))
            assertTrue(server.dispatchCommand(player, "backpack open"))
            assertTrue(server.dispatchCommand(player, "arc рюкзак open"))
            verify(exactly = 2) { BackpacksModule.openManagement(player) }
            verify(exactly = 2) { BackpacksModule.openEquipped(player) }

            assertEquals(listOf("open"), shortcut.tabComplete(player, "backpack", arrayOf("")))
            assertEquals(listOf("open"), arc.tabComplete(player, "arc", arrayOf("backpack", "")))
            assertEquals(emptyList<String>(), shortcut.tabComplete(server.consoleSender, "backpack", arrayOf("")))
            assertTrue(server.dispatchCommand(player, "backpack give"))
            assertTrue(server.dispatchCommand(server.consoleSender, "backpack give"))
            verify(exactly = 0) { BackpacksModule.activeItems }

            player.addAttachment(plugin, BackpackSubCommand.GIVE_PERMISSION, true)
            assertEquals(listOf("give", "open"), shortcut.tabComplete(player, "backpack", arrayOf("")))
            assertEquals(listOf("give"), shortcut.tabComplete(player, "backpack", arrayOf("G")))
            assertEquals(emptyList<String>(), shortcut.tabComplete(player, "backpack", arrayOf("give", "")))
            assertTrue(server.dispatchCommand(player, "backpack give"))
            assertTrue(server.dispatchCommand(player, "arc backpack give"))
            assertTrue(items.isBackpack(player.inventory.getItem(0)))
            assertTrue(items.isBackpack(player.inventory.getItem(1)))
            assertEquals(2, player.inventory.firstEmpty())
        }
    }

    @Test
    fun `a module that becomes unavailable cannot open or grant through either entry point`() {
        val player = server.addPlayer("Operator")
        player.addAttachment(plugin, BackpackSubCommand.GIVE_PERMISSION, true)
        val shortcut = requireNotNull(plugin.getCommand("backpack"))
        val arc = requireNotNull(plugin.getCommand("arc"))
        mockkObject(BackpacksModule) {
            every { BackpacksModule.isAvailable() } returns false
            for (route in listOf("backpack", "arc backpack")) {
                assertTrue(server.dispatchCommand(player, route))
                assertTrue(server.dispatchCommand(player, "$route open"))
                assertTrue(server.dispatchCommand(player, "$route give"))
            }
            assertEquals(emptyList<String>(), shortcut.tabComplete(player, "backpack", arrayOf("")))
            assertEquals(emptyList<String>(), arc.tabComplete(player, "arc", arrayOf("backpack", "")))
            verify(exactly = 0) { BackpacksModule.openManagement(any()) }
            verify(exactly = 0) { BackpacksModule.openEquipped(any()) }
            verify(exactly = 0) { BackpacksModule.activeItems }
        }
    }
}

class BackpackCommandUnavailableTest : TestBase() {
    @Test
    fun `a server started without backpacks exposes neither ARC shortcut label`() {
        assertNull(server.commandMap.getCommand("backpack"))
        assertNull(server.commandMap.getCommand("arc:backpack"))
    }
}

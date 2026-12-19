package ru.arc.commands.arc

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.command.CommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import ru.arc.ARC
import ru.arc.TestBase
import ru.arc.enchanting.advancedLoreStatus
import ru.arc.hooks.betterstructures.BSListener

class DebugSubCommandTest : TestBase() {
    @Test
    fun `console and admin can read the active build and dependency status`() {
        val console = server.consoleSender
        console.addAttachment(plugin, "arc.admin", false)
        val admin = server.addPlayer("Admin").apply { addAttachment(plugin, "arc.admin", true) }
        val command = requireNotNull(plugin.getCommand("arc"))
        val version = plugin.pluginMeta.version
        // The mock server also sends the startup banner to its console.
        while (console.nextMessage() != null) { /* drain startup messages */ }
        val lore = "bookLore=true consumableLore=true"
        mockkStatic(::advancedLoreStatus)
        try {
            every { advancedLoreStatus() } returns lore
            assertTrue("debug" in command.tabComplete(console, "arc", arrayOf("help", "debug")))
            assertTrue(command.execute(console, "arc", arrayOf("debug")))
            assertEquals("ARC=$version · AdvancedEnchantments=absent · $lore", console.nextMessage())
            assertEquals("ignore=off", console.nextMessage())

            requireNotNull(ARC.hookRegistry).bsListener = BSListener()
            val structures = "BetterStructures radiusChunks=7 resourceRadiusChunks=4 " +
                "resourceWorlds=mining,survival_nether,vanilla_nether,world_the_end worlds=0 occupiedChunks=0"
            val ae = MockBukkit.createMockPlugin("AdvancedEnchantments")
            assertTrue(command.execute(admin, "arc", arrayOf("DEBUG")))
            assertEquals("ARC=$version · AdvancedEnchantments=enabled · $lore", admin.nextMessage())
            assertEquals("ignore=off", admin.nextMessage())
            assertEquals(structures, admin.nextMessage())
            server.pluginManager.disablePlugin(ae)
            assertTrue(command.execute(console, "arc", arrayOf("debug")))
            assertEquals("ARC=$version · AdvancedEnchantments=disabled · $lore", console.nextMessage())
            assertEquals("ignore=off", console.nextMessage())
            assertEquals(structures, console.nextMessage())

            assertTrue(command.execute(admin, "arc", arrayOf("debug", "extra")))
            assertTrue(requireNotNull(admin.nextMessage()).contains("/arc debug"))
            verify(exactly = 3) { advancedLoreStatus() }
        } finally {
            unmockkStatic(::advancedLoreStatus)
        }
    }

    @Test
    fun `creative players and remote consoles cannot invoke or discover diagnostics`() {
        val visitor = server.addPlayer("Visitor").apply {
            gameMode = GameMode.CREATIVE
            addAttachment(plugin, "arc.admin", false)
        }
        val remote = mockk<RemoteConsoleCommandSender>(relaxed = true)
        every { remote.hasPermission(any<String>()) } returns true
        val command = requireNotNull(plugin.getCommand("arc"))
        val alias = "inspect-lore"
        mockkObject(CommandConfig) {
            every { CommandConfig.getAliases("debug") } returns listOf(alias)
            val arc = ArcCommand()
            val denied = CommandConfig.noPermission()
            for (sender in listOf<CommandSender>(visitor, remote)) {
                for (route in listOf("debug", alias)) {
                    val args = if (route == alias) arrayOf(alias, "extra") else arrayOf(route)
                    assertTrue(arc.onCommand(sender, command, "arc", args))
                    assertFalse(route in arc.onTabComplete(sender, command, "arc", arrayOf(route)))
                    assertTrue(arc.onTabComplete(sender, command, "arc", arrayOf(route, "")).isEmpty())
                }
                assertFalse("debug" in arc.onTabComplete(sender, command, "arc", arrayOf("help", "debug")))
                assertFalse(arc.availableSubcommands(sender).any { it.name == "debug" })
            }
            repeat(2) { assertEquals(denied, visitor.nextComponentMessage()) }
            verify(exactly = 2) { remote.sendMessage(denied) }
            val unknownHelp = CommandConfig.arcUnknownCommand("debug")
            assertTrue(arc.onCommand(remote, command, "arc", arrayOf("help", "debug")))
            verify(exactly = 1) { remote.sendMessage(unknownHelp) }
            assertTrue(arc.onCommand(visitor, command, "arc", arrayOf("unknown")))
            requireNotNull(visitor.nextMessage())
            assertFalse(requireNotNull(visitor.nextMessage()).contains("debug"))
        }
    }
}

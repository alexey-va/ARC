package ru.arc.commands.arc

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.CommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import ru.arc.ARC
import ru.arc.TestBase
import ru.arc.board.BoardManager
import ru.arc.commands.arc.subcommands.DebugSubCommand
import ru.arc.contracts.api.ArcContractsService
import ru.arc.enchanting.advancedLoreStatus
import ru.arc.hooks.betterstructures.BSListener
import ru.arc.integrations.contracts.contractsService
import ru.arc.invsnapshots.SNAPSHOT_VIEW_PERMISSION

class DebugSubCommandTest : TestBase() {
    @Test
    fun `console reads a bounded snapshot and can select a section without querying the rest`() {
        val console = server.consoleSender
        console.addAttachment(plugin, "arc.admin", false)
        val command = requireNotNull(plugin.getCommand("arc"))
        fun read(vararg args: String): List<String> {
            while (console.nextMessage() != null) { /* discard earlier startup or hook messages */ }
            assertTrue(command.execute(console, "arc", arrayOf("DEBUG", *args)))
            return generateSequence { console.nextMessage() }.toList()
        }
        val lore = "bookLore=true consumableLore=true"
        mockkStatic(::advancedLoreStatus)
        try {
            every { advancedLoreStatus() } returns lore
            assertTrue("debug" in command.tabComplete(console, "arc", arrayOf("help", "debug")))
            assertEquals(listOf("items"), command.tabComplete(console, "arc", arrayOf("debug", "it")))
            val summary = read()
            assertTrue(summary.first().startsWith("ARC=${plugin.pluginMeta.version} "))
            assertTrue(summary.first().contains("profile=FULL state=ready"))
            assertTrue(summary.any { it.startsWith("modules=") && it.contains("failures=") })
            assertTrue(summary.any { it.startsWith("graves") })
            assertTrue("AdvancedEnchantments=absent · $lore" in summary)
            assertTrue("ignore=off" in summary)
            assertTrue(summary.size <= 16)
            assertTrue("BetterStructures=off" in read("world"))
            val listener = spyk(BSListener())
            requireNotNull(ARC.hookRegistry).bsListener = listener
            val queues = "BetterStructuresQueues pasteQueue>=256"
            every { listener.queueDiagnostics() } returns queues
            assertFalse(queues in read())
            val ae = MockBukkit.createMockPlugin("AdvancedEnchantments")
            val items = read("items")
            assertTrue("AdvancedEnchantments=enabled · $lore" in items)
            assertTrue("irisTreeBlockTrack=off" in items)
            assertTrue(items.any { it.startsWith("inventoryRefresh") })
            assertFalse("ignore=off" in items)
            server.pluginManager.disablePlugin(ae)
            assertTrue("AdvancedEnchantments=disabled · $lore" in read("items"))
            val structures = "BetterStructures radiusChunks=7 resourceRadiusChunks=4 " +
                "resourceWorlds=mining,survival_nether,vanilla_nether,world_the_end worlds=0 occupiedChunks=0"
            verify(exactly = 0) { listener.queueDiagnostics() }
            val world = read("WoRlD")
            assertTrue(structures in world)
            assertTrue(queues in world)
            assertTrue("npcHolograms=off" in world)
            assertFalse("npcHolograms=off" in items)
            assertTrue(read("modules").any { it.startsWith("module=") && "initMs=" in it })
            assertTrue(read("storage").any { it.startsWith("graves") })
            assertTrue(read("extra").single().contains("/arc debug"))
            assertTrue(read("items", "world").single().contains("/arc debug"))
            verify(exactly = 1) { listener.queueDiagnostics() }
            verify(exactly = 4) { advancedLoreStatus() }
        } finally {
            unmockkStatic(::advancedLoreStatus)
        }
    }

    @Test
    fun `online admin sees only permitted actions and the console gets no player-only links`() {
        val admin = server.addPlayer("Admin")
        admin.addAttachment(plugin, "arc.admin", true)
        admin.addAttachment(plugin, SNAPSHOT_VIEW_PERMISSION, false)
        admin.addAttachment(plugin, "arc.schedules.gui", false)
        val command = requireNotNull(plugin.getCommand("arc"))
        assertTrue("admin" in command.tabComplete(admin, "arc", arrayOf("adm")))
        assertTrue(command.execute(admin, "arc", arrayOf("ADMIN")))
        val lines = generateSequence { admin.nextMessage() }.toList()
        assertTrue(lines.any { "ARC ${plugin.pluginMeta.version}" in it && "в игре" in it })
        assertTrue(lines.any { "/arc reload" in it })
        assertFalse(lines.any { "invlist" in it || "schedules" in it || "debug" in it || "modules=" in it })
        val console = server.consoleSender
        console.addAttachment(plugin, "arc.admin", false)
        console.addAttachment(plugin, "arc.audit", true)
        while (console.nextMessage() != null) { /* drain */ }
        assertTrue(command.execute(console, "arc", arrayOf("admin")))
        val serverLines = generateSequence { console.nextMessage() }.toList()
        assertTrue(serverLines.any { "/arc audit" in it })
        assertFalse(serverLines.any { "schedules" in it || "invlist" in it || "board disputes" in it })
    }

    @Test
    fun `admin opens disputes directly only while arbitration is available`() {
        val admin = server.addPlayer("Judge")
        val grants = admin.addAttachment(plugin, "arc.admin", true)
        grants.setPermission("arc.board", true)
        val command = requireNotNull(plugin.getCommand("arc"))
        fun boardLink(caption: String = "Разобрать споры"): List<Component> {
            assertTrue(command.execute(admin, "arc", arrayOf("admin")))
            return generateSequence { admin.nextComponentMessage() }.filter {
                caption in PlainTextComponentSerializer.plainText().serialize(it)
            }.toList()
        }

        mockkStatic(BoardManager::class) {
            every { BoardManager.isAvailable() } returns true
            assertEquals(ClickEvent.runCommand("/arc board disputes"), boardLink().single().clickEvent())
            grants.setPermission("arc.board.admin", false)
            assertTrue(boardLink("Разобрать жалобы").isEmpty())
            grants.setPermission("arc.board.admin", true)
            assertEquals(ClickEvent.runCommand("/arc board reports"), boardLink("Разобрать жалобы").single().clickEvent())
            grants.setPermission("arc.board", false)
            assertTrue(boardLink().isEmpty())
            assertTrue(boardLink("Разобрать жалобы").isEmpty())
            grants.setPermission("arc.board", true)
            every { BoardManager.isAvailable() } returns false
            assertTrue(boardLink().isEmpty())
            assertTrue(boardLink("Разобрать жалобы").isEmpty())
        }
    }

    @Test
    fun `OP players, visitors, command blocks and RCON cannot run or discover diagnostics`() {
        val listener = mockk<BSListener>(relaxed = true)
        requireNotNull(ARC.hookRegistry).bsListener = listener
        val visitor = server.addPlayer("Visitor").apply {
            gameMode = GameMode.CREATIVE
            addAttachment(plugin, "arc.admin", false)
        }
        val admin = server.addPlayer("Admin").apply {
            isOp = true
            addAttachment(plugin, "arc.admin", true)
        }
        val remote = mockk<RemoteConsoleCommandSender>(relaxed = true)
        val block = mockk<BlockCommandSender>(relaxed = true)
        for (sender in listOf<CommandSender>(remote, block)) every { sender.hasPermission(any<String>()) } returns true
        val command = requireNotNull(plugin.getCommand("arc"))
        val alias = "inspect-lore"
        mockkObject(CommandConfig) {
            every { CommandConfig.getAliases("debug") } returns listOf(alias)
            val arc = ArcCommand()
            val legacy = LegacySubCommandExecutor(DebugSubCommand)
            val denied = CommandConfig.noPermission()
            for (sender in listOf<CommandSender>(visitor, admin, remote, block)) {
                for (route in listOf("debug", alias)) {
                    assertTrue(arc.onCommand(sender, command, "arc", arrayOf(route.uppercase(), "world")))
                    assertFalse(route in arc.onTabComplete(sender, command, "arc", arrayOf(route)))
                    assertTrue(arc.onTabComplete(sender, command, "arc", arrayOf(route, "")).isEmpty())
                }
                assertTrue(legacy.onCommand(sender, command, alias, emptyArray()))
                assertTrue(legacy.onTabComplete(sender, command, alias, arrayOf("")).isEmpty())
                assertFalse("debug" in arc.onTabComplete(sender, command, "arc", arrayOf("help", "debug")))
                assertFalse(arc.availableSubcommands(sender).any { it.name == "debug" })
                if (sender !== admin) {
                    assertFalse("admin" in arc.onTabComplete(sender, command, "arc", arrayOf("admin")))
                    assertTrue(arc.onCommand(sender, command, "arc", arrayOf("admin")))
                }
            }
            repeat(4) { assertEquals(denied, visitor.nextComponentMessage()) }
            repeat(3) { assertEquals(denied, admin.nextComponentMessage()) }
            verify(exactly = 4) { remote.sendMessage(denied) }
            verify(exactly = 4) { block.sendMessage(denied) }
            val unknownHelp = CommandConfig.arcUnknownCommand("debug")
            assertTrue(arc.onCommand(remote, command, "arc", arrayOf("help", "debug")))
            verify(exactly = 1) { remote.sendMessage(unknownHelp) }
            assertTrue(arc.onCommand(visitor, command, "arc", arrayOf("unknown")))
            requireNotNull(visitor.nextMessage())
            assertFalse(requireNotNull(visitor.nextMessage()).contains("debug"))
            verify(exactly = 0) { listener.queueDiagnostics() }
        }
    }

    @Test
    fun `contract aliases guard diagnostics before lookup and still reach a degraded provider`() {
        val command = requireNotNull(plugin.getCommand("arc"))
        val admin = server.addPlayer("Operator").apply { addAttachment(plugin, "arccontracts.admin", true) }
        val remote = mockk<RemoteConsoleCommandSender>(relaxed = true)
        every { remote.hasPermission(any<String>()) } returns true
        val service = mockk<ArcContractsService>(relaxed = true)
        every { service.isAvailable } returns false
        mockkObject(CommandConfig) {
            every { CommandConfig.getAliases("contracts") } returns listOf("заказы")
            val arc = ArcCommand()
            mockkStatic(::contractsService)
            try {
                every { contractsService() } returns service
                for (sender in listOf<CommandSender>(remote, admin)) {
                    for (route in listOf("contracts", "заказы")) {
                        val args = arrayOf(route, "DeBuG")
                        assertTrue(arc.onCommand(sender, command, "arc", args))
                        assertTrue(arc.onTabComplete(sender, command, "arc", args + "").isEmpty())
                    }
                }
                val former = server.addPlayer("Former")
                assertTrue(former.disconnect())
                former.addAttachment(plugin, "arc.admin", true)
                former.addAttachment(plugin, "arccontracts.admin", true)
                assertFalse(former.isOnline)
                assertFalse("admin" in arc.onTabComplete(former, command, "arc", arrayOf("adm")))
                assertTrue(arc.onCommand(former, command, "arc", arrayOf("admin")))
                assertEquals(CommandConfig.noPermission(), former.nextComponentMessage())
                assertTrue(arc.onCommand(former, command, "arc", arrayOf("заказы", "admin")))
                assertEquals(CommandConfig.noPermission(), former.nextComponentMessage())
                verify(exactly = 0) { contractsService() }
                assertTrue(arc.onCommand(server.consoleSender, command, "arc", arrayOf("заказы", "debug")))
                assertTrue(arc.onCommand(admin, command, "arc", arrayOf("contracts", "admin")))
                verify(exactly = 1) { service.execute(server.consoleSender, arrayOf("debug")) }
                verify(exactly = 1) { service.execute(admin, arrayOf("admin")) }
                verify(exactly = 0) { service.isAvailable }
            } finally {
                unmockkStatic(::contractsService)
            }
        }
    }
}

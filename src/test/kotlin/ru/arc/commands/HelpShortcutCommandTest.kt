package ru.arc.commands

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.PluginCommandUtils
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import ru.arc.ARC
import ru.arc.commands.arc.CommandConfig
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.helpcenter.ServerWarp
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.HuskHomesHook
import ru.arc.rtp.BackendRtpRequest
import ru.arc.xserver.PluginMessenger

class HelpShortcutCommandTest : CommandDispatchTestBase() {
    @Test
    fun `Russian RTP shortcuts send one canonical destination and never accept portal flags or extra arguments`() {
        val player = server.addPlayer("Visitor")
        val messenger = mockk<PluginMessenger>()
        val sent = mutableListOf<BackendRtpRequest>()
        every { messenger.sendBackendRtpRequest(player, capture(sent)) } returns Unit
        val previous = ARC.pluginMessenger
        try {
            ARC.pluginMessenger = messenger
            for (name in listOf("ванила", "ВАНИЛЬ", "ДОБЫЧА", "Биомы", "биомы --only-if-first", "mining", "../world", "--only-if-first")) {
                server.dispatchCommand(player, "ртп $name") shouldBe true
            }
            sent shouldBe listOf("vanilla", "vanilla", "mining", "survival").map { BackendRtpRequest.create(player.uniqueId, it) }
            val shortcut = requireNotNull(plugin.getCommand("справка"))
            shortcut.tabComplete(player, "ртп", arrayOf("ван")) shouldBe listOf("ванила")
            shortcut.tabComplete(player, "ртп", arrayOf("б")) shouldBe listOf("биомы")
            shortcut.tabComplete(player, "варп", arrayOf("")) shouldBe emptyList()
            mockkObject(CommandConfig) {
                every { CommandConfig.getCommandPermission("rtp", null) } returns "arc.test.rtp"
                player.addAttachment(plugin, "arc.test.rtp", false)
                server.dispatchCommand(player, "ртп ванила") shouldBe true
                shortcut.tabComplete(player, "ртп", arrayOf("")) shouldBe emptyList()
                sent.size shouldBe 4
            }
        } finally {
            ARC.pluginMessenger = previous
        }
    }

    @Test
    fun `only the exact End shortcut enters the same checked HuskHomes route as the server menu`() {
        val player = server.addPlayer("Visitor")
        val previousHook = HookRegistry.huskHomesHook
        val previousServer = ARC.serverName
        val hook = mockk<HuskHomesHook>()
        val end = ServerWarp.END.destination
        every { hook.teleport(player, end) } returns true
        fun preprocess(input: String, cancelled: Boolean = false): String {
            val event = PlayerCommandPreprocessEvent(player, input)
            event.isCancelled = cancelled
            server.pluginManager.callEvent(event)
            event.isCancelled shouldBe cancelled
            return event.message
        }
        try {
            MockBukkit.createMockPlugin("HuskHomes")
            HookRegistry.huskHomesHook = hook
            ARC.serverName = "survival"
            for (input in listOf("/warp Shop", "/warp ender", "/warp end Alex", "/warp set end",
                "/pw end", "/playerwarps:warp end", "/cmi warp end", "/warps")) {
                preprocess(input) shouldBe input
            }
            preprocess("/warp", cancelled = true) shouldBe "/warp"
            mockkObject(HelpCenterModule) {
                every { HelpCenterModule.open(player, any()) } returns true
                for (input in listOf("/warp", "/WaRp   ")) {
                    val menu = preprocess(input)
                    menu shouldBe "/arc:варпы"
                    server.dispatchCommand(player, menu.removePrefix("/")) shouldBe true
                }
                server.dispatchCommand(player, "варпы") shouldBe true
                verify(exactly = 3) { HelpCenterModule.open(player, HelpCenterPage.WARPS) }
            }
            preprocess("/warp end", cancelled = true) shouldBe "/warp end"
            val target = preprocess("/warp end")
            target shouldBe "/arc:варп end"
            preprocess("/WARP   EnD ") shouldBe target
            server.dispatchCommand(player, target.removePrefix("/")) shouldBe true
            verify(exactly = 0) { hook.teleport(player, any()) }

            server.addSimpleWorld(requireNotNull(end.world))
            server.dispatchCommand(player, target.removePrefix("/")) shouldBe true
            verify(exactly = 1) { hook.teleport(player, end) }
            server.dispatchCommand(player, "варп end") shouldBe true
            verify(exactly = 2) { hook.teleport(player, end) }
        } finally {
            ARC.serverName = previousServer
            HookRegistry.huskHomesHook = previousHook
        }
    }

    @Test
    fun `casino uses the same palace entrance on every backend and never accepts a destination argument`() {
        val player = server.addPlayer("Visitor")
        val previousHook = HookRegistry.huskHomesHook
        val previousServer = ARC.serverName
        val hook = mockk<HuskHomesHook>()
        val target = ServerWarp.CASINO.destination
        target.server shouldBe "spawn"
        target.world shouldBe "rc_atelier_palace"
        every { hook.teleport(player, target, viaPortal = false) } returns true
        try {
            MockBukkit.createMockPlugin("HuskHomes")
            HookRegistry.huskHomesHook = hook
            for (backend in listOf("survival", "parkour")) {
                ARC.serverName = backend
                server.dispatchCommand(player, "arc:казино") shouldBe true
            }
            verify(exactly = 2) { hook.teleport(player, target, viaPortal = false) }
            server.dispatchCommand(player, "казино elsewhere") shouldBe true
            ARC.serverName = "spawn"
            server.addSimpleWorld("rc_atelier_casino")
            server.dispatchCommand(player, "казино") shouldBe true
            verify(exactly = 2) { hook.teleport(player, any(), any()) }
            server.addSimpleWorld(requireNotNull(target.world))
            server.dispatchCommand(player, "казино") shouldBe true
            verify(exactly = 3) { hook.teleport(player, target, viaPortal = false) }
        } finally {
            ARC.serverName = previousServer
            HookRegistry.huskHomesHook = previousHook
        }
    }

    @Test
    fun `a named Russian warp uses the original command with the visiting player's permissions`() {
        val player = server.addPlayer("Visitor")
        val visits = mutableListOf<String>()
        server.commandMap.register("playerwarps", object : Command("warp") {
            override fun execute(sender: CommandSender, label: String, args: Array<out String>): Boolean {
                assertSame(player, sender)
                visits += args.joinToString(" ")
                return true
            }
        })
        assertTrue(server.dispatchCommand(player, "варп Лавка"))
        assertEquals(listOf("Лавка"), visits)
    }

    @Test
    fun `every page has a Russian root and every registered shortcut dispatches its own page`() {
        val player = server.addPlayer("Visitor")
        val command = requireNotNull(plugin.getCommand("справка"))
        val labels = listOf(command.name) + command.aliases
        assertEquals(labels.size, labels.distinct().size)
        val russian = labels.filter { it.matches(Regex("[а-яё-]+")) }
        assertEquals(HelpCenterPage.entries.toSet(), russian.map(HelpCenterPage::from).toSet())
        assertEquals(listOf("warby"), labels - russian.toSet())
        for (alias in listOf("варп", "варпы", "warps", "Warby")) assertEquals(HelpCenterPage.WARPS, HelpCenterPage.from(alias))
        assertTrue(labels.none { it in setOf("помощь", "menu", "skin", "skills", "blokbank", "bank", "pylon") })
        val opened = mutableListOf<HelpCenterPage>()
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, capture(opened)) } returns true
            every { HelpCenterModule.search(player, any()) } returns true
            for (label in labels) {
                assertSame(command, server.commandMap.getCommand(label), label)
                assertTrue(server.dispatchCommand(player, label), label)
                assertEquals(listOf(HelpCenterPage.from(label)), opened, label)
                opened.clear()
            }
            verify(exactly = 0) { HelpCenterModule.search(any(), any()) }
        }
    }

    @Test
    fun `a failed builder panel opens projects once as the same player without reopening the root`() {
        val player = server.addPlayer("Builder")
        val builder = PluginCommandUtils.createPluginCommand("builder", MockBukkit.createMockPlugin("ArcBuilder"))
        val calls = mutableListOf<String>()
        builder.setExecutor { sender, _, label, args ->
            assertSame(player, sender)
            calls += (listOf(label) + args).joinToString(" ")
            true
        }
        server.commandMap.register("arcbuilder", builder) shouldBe true
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, any()) } returns false
            server.dispatchCommand(player, "строитель") shouldBe true
            server.dispatchCommand(player, "arc") shouldBe true
            calls shouldBe listOf("builder projects")
        }
    }

    @Test
    fun `bare arc and the builder shortcut dispatch directly without a search or chat usage`() {
        val player = server.addPlayer("Visitor")
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, any()) } returns true
            for (route in listOf("arc", "строитель", "arc:строитель")) {
                assertTrue(server.dispatchCommand(player, route))
            }
            verify(exactly = 1) { HelpCenterModule.open(player, HelpCenterPage.HELP) }
            verify(exactly = 2) { HelpCenterModule.open(player, HelpCenterPage.BUILDER) }
            verify(exactly = 0) { HelpCenterModule.search(any(), any()) }
            player.nextComponentMessage() shouldBe null
        }
    }

    @Test
    fun `factory and legacy commands open the same atlas while only the help root accepts a search`() {
        val player = server.addPlayer("Visitor")
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, any()) } returns true
            every { HelpCenterModule.search(player, any()) } returns true
            for (route in listOf("завод", "пилон", "arc:завод", "arc help завод", "arc help pylon", "справка завод")) {
                assertTrue(server.dispatchCommand(player, route), route)
            }
            assertTrue(server.dispatchCommand(player, "справка как найти медь"))
            assertTrue(server.dispatchCommand(player, "завод admin"))
            assertTrue(server.dispatchCommand(server.consoleSender, "мебель"))
            verify(exactly = 6) { HelpCenterModule.open(player, HelpCenterPage.PYLON) }
            verify(exactly = 6) { HelpCenterModule.open(any(), any()) }
            verify(exactly = 1) { HelpCenterModule.search(player, "как найти медь") }
            verify(exactly = 1) { HelpCenterModule.search(any(), any()) }
        }
    }

    @Test
    fun `configured help permission still protects the direct names`() {
        val player = server.addPlayer("Visitor")
        mockkObject(HelpCenterModule, CommandConfig) {
            every { HelpCenterModule.open(player, any()) } returns true
            every { CommandConfig.getCommandPermission("help", null) } returns "arc.test.help"
            player.addAttachment(plugin, "arc.test.help", false)
            assertTrue(server.dispatchCommand(player, "якоря"))
            server.dispatchCommand(player, "arc:варп end") shouldBe true
            for (route in listOf("arc", "buy", "arc buy", "строитель", "arc:казино")) {
                server.dispatchCommand(player, route) shouldBe true
            }
            verify(exactly = 0) { HelpCenterModule.travelToPlace(any(), any()) }
            verify(exactly = 0) { HelpCenterModule.open(any(), any()) }
            player.addAttachment(plugin, "arc.test.help", true)
            assertTrue(server.dispatchCommand(player, "якоря"))
            verify(exactly = 1) { HelpCenterModule.open(player, HelpCenterPage.ANCHORS) }
        }
    }
}

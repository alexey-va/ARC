package ru.arc.commands.arc

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.plugin.ServicePriority
import org.junit.jupiter.api.Test
import ru.arc.ai.Conversation
import ru.arc.ai.GPTManager
import ru.arc.ai.config.NpcChatConfig
import ru.arc.ai.config.TestNpcChatConfig
import ru.arc.commands.CommandDispatchTestBase
import ru.arc.commands.arc.subcommands.NpcChatSubCommand
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.citizens.CitizensHook
import ru.arc.origin.api.ArcOriginCommands
import ru.arc.origin.api.ArcOriginCommands.CommandId.NPC_CYCLE

class NpcRootTest : CommandDispatchTestBase() {
    @Test
    fun `cycle follows the live provider and keeps scene arguments and completion intact`() {
        val command = requireNotNull(plugin.getCommand("arcnpc"))
        val admin = server.addPlayer("Admin").apply { addAttachment(plugin, "arc.admin", true) }
        val visitor = server.addPlayer("Visitor")
        val console = server.consoleSender
        fun suggest(vararg args: String) = command.tabComplete(admin, "arcnpc", arrayOf(*args))

        NpcRoot.canCycle(admin) shouldBe false
        ("cycle" in suggest("")) shouldBe false
        suggest("cycle", "") shouldBe emptyList()
        val service = mockk<ArcOriginCommands>()
        every { service.execute(NPC_CYCLE, any(), any()) } returns true
        every { service.tabComplete(NPC_CYCLE, admin, arrayOf("status", "fo")) } returns listOf("forge")
        server.servicesManager.register(ArcOriginCommands::class.java, service, plugin, ServicePriority.Normal)
        try {
            NpcRoot.canCycle(admin) shouldBe true
            NpcRoot.canCycle(visitor) shouldBe false
            command.testPermissionSilent(visitor) shouldBe false
            ("cycle" in suggest("")) shouldBe true
            suggest("ADMIN", "CyClE", "status", "fo") shouldBe listOf("forge")
            server.dispatchCommand(admin, "arcnpc admin") shouldBe true
            val hints = generateSequence { admin.nextComponentMessage() }
                .joinToString { PlainTextComponentSerializer.plainText().serialize(it) }
            hints shouldContain "/arcnpc cycle list"
            hints shouldContain "/arcnpc cycle status"
            hints shouldNotContain "/arcnpc chat start"
            hints shouldNotContain "debug"
            while (console.nextMessage() != null) { /* discard startup messages */ }
            server.dispatchCommand(console, "arcnpc debug") shouldBe true
            generateSequence { console.nextMessage() }.joinToString() shouldContain "originProvider=true"
            verify(exactly = 0) { service.execute(any(), any(), any()) }

            server.dispatchCommand(console, "arcnpc cycle list") shouldBe true
            server.dispatchCommand(admin, "arcnpc admin CyClE status Forge Master-Anvil") shouldBe true
            verify(exactly = 1) { service.execute(NPC_CYCLE, console, arrayOf("list")) }
            verify(exactly = 1) { service.execute(NPC_CYCLE, admin, arrayOf("status", "Forge", "Master-Anvil")) }
        } finally {
            server.servicesManager.unregister(ArcOriginCommands::class.java, service)
        }
        NpcRoot.canCycle(admin) shouldBe false
        suggest("cycle", "status", "") shouldBe emptyList()
    }

    @Test
    fun `admin chat preserves player permissions world and proximity while legacy chat stays public`() {
        val command = requireNotNull(plugin.getCommand("arcnpc"))
        val admin = server.addPlayer("Admin").apply { addAttachment(plugin, "arc.admin", true) }
        val visitor = server.addPlayer("Visitor")
        val console = server.consoleSender
        fun messages() = generateSequence { admin.nextComponentMessage() }
            .joinToString { PlainTextComponentSerializer.plainText().serialize(it) }
        fun suggest(vararg args: String) = command.tabComplete(admin, "arcnpc", arrayOf(*args))

        NpcRoot.canChat(visitor) shouldBe false
        NpcRoot.canChat(admin) shouldBe false
        ("chat" in command.tabComplete(console, "arcnpc", arrayOf(""))) shouldBe false
        command.tabComplete(console, "arcnpc", arrayOf("chat", "")) shouldBe emptyList()
        suggest("chat", "st") shouldBe emptyList()
        server.dispatchCommand(visitor, "arc npc-chat start smith") shouldBe true
        generateSequence { visitor.nextComponentMessage() }.joinToString {
            PlainTextComponentSerializer.plainText().serialize(it)
        } shouldContain "Origin"
        server.dispatchCommand(admin, "arcnpc chat start smith") shouldBe true
        messages() shouldContain "Origin"

        val smith = NpcChatConfig.Persona("smith", "Кузнец", "Кузнец", "Привет!", null, 5.0, 60_000L, true)
        val config = TestNpcChatConfig(personas = mapOf("smith" to smith))
        val citizens = mockk<CitizensHook>(relaxed = true)
        every { citizens.findNearestNpc(any(), "Кузнец", 5.0) } returns null
        val previous = HookRegistry.citizensHook
        try {
            mockkObject(NpcChatConfig.Companion, GPTManager) {
                every { NpcChatConfig.load(dataPath) } returns config
                every { GPTManager.isRunning() } returns true
                admin.teleport(server.addSimpleWorld(NpcChatSubCommand.ORIGIN_WORLD).spawnLocation)
                HookRegistry.citizensHook = null
                NpcRoot.canChat(admin) shouldBe false
                HookRegistry.citizensHook = citizens
                NpcRoot.canChat(admin) shouldBe true
                suggest("chat", "st") shouldBe listOf("stop", "start")
                suggest("chat", "start", "sm") shouldBe listOf("smith")
                server.dispatchCommand(admin, "arcnpc admin") shouldBe true
                messages() shouldContain "/arcnpc chat start <роль>"
                verify(exactly = 0) { citizens.findNearestNpc(any(), any(), any()) }
                server.dispatchCommand(admin, "arcnpc admin CHAT start smith") shouldBe true
                messages() shouldContain "Подойди ближе"
                verify(exactly = 1) { citizens.findNearestNpc(any(), "Кузнец", 5.0) }

                admin.addAttachment(plugin, "test.npc.chat", false)
                mockkObject(NpcChatSubCommand) {
                    every { NpcChatSubCommand.permission } returns "test.npc.chat"
                    NpcRoot.canChat(admin) shouldBe false
                    ("chat" in suggest("")) shouldBe false
                    suggest("chat", "") shouldBe emptyList()
                    server.dispatchCommand(admin, "arcnpc chat start smith") shouldBe true
                    verify(exactly = 0) { NpcChatSubCommand.execute(any(), any()) }
                }
            }
        } finally {
            HookRegistry.citizensHook = previous
        }
    }

    @Test
    fun `a player who has left Origin can still finish an active conversation`() {
        val admin = server.addPlayer("Admin").apply { addAttachment(plugin, "arc.admin", true) }
        val command = requireNotNull(plugin.getCommand("arcnpc"))
        fun suggest(vararg args: String) = command.tabComplete(admin, "arcnpc", arrayOf(*args))
        mockkStatic(GPTManager::class) {
            every { GPTManager.getConversations(admin) } returns listOf(Conversation())
            every { GPTManager.endAllConversations(admin) } returns Unit
            suggest("chat", "") shouldBe listOf("stop")
            suggest("chat", "start", "") shouldBe emptyList()
            suggest("admin", "chat", "stop", "") shouldBe listOf("all")
            server.dispatchCommand(admin, "arcnpc chat stop all") shouldBe true
            verify(exactly = 1) { GPTManager.endAllConversations(admin) }
        }
    }
}

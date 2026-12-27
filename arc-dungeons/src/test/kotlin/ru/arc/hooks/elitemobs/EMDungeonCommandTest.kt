package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.PluginCommandUtils
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.config.Config
import ru.arc.observability.RuntimeHealthContribution
import ru.arc.observability.RuntimeHealthState
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.net.InetSocketAddress

class EMDungeonCommandTest : FreeSpec({
    val config = mockk<Config>(relaxed = true)
    val command = mockk<Command> { every { name } returns "dungeon" }

    "admin and console diagnostics bypass menus and work when native dungeons are unavailable" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val plugin = paper.createSimplePlugin("ArcDungeons")
                val console = paper.server.consoleSender
                val rcon = object : ConsoleCommandSender by console, RemoteConsoleCommandSender {
                    override fun getAddress() = InetSocketAddress(0)
                }
                val other = object : CommandSender by console {}
                val guest = paper.addPlayer("Guest").apply { addAttachment(plugin, "arc.dungeon.admin.extract", true) }
                val admin = paper.addPlayer("DungeonAdmin").apply {
                    isOp = true
                    addAttachment(plugin, "arc.dungeon.admin", true)
                }
                var reads = 0
                val up = RuntimeHealthContribution(dependencies = mapOf("lostloot" to true, "staffspells" to true))
                var state = DungeonCommandStatus("1.2.3", up, "ready", true, 3, 5, 6, true,
                    "running", listOf("loaded_profiles" to 2, "waiting_for_player_data" to 1, "saving_profiles" to 0))
                val source = "modules/elitemobs.yml"
                plugin.dataFolder.resolve(source).apply {
                    parentFile.mkdirs()
                    writeText(checkNotNull(EMDungeonCommand::class.java.getResourceAsStream("/$source")).bufferedReader().use { it.readText() })
                }
                val executor = EMDungeonCommand(Config(plugin.dataFolder.toPath(), source),
                    dispatch = { _, _, _ -> error("gameplay dispatch") }, available = { false },
                    beginFlow = { error("menu flow") }, status = { reads++; state })
                val root = PluginCommandUtils.createPluginCommand("dungeon", plugin).apply {
                    setExecutor(executor)
                    tabCompleter = executor
                }
                val plain = PlainTextComponentSerializer.plainText()
                fun consoleText() = generateSequence { console.nextComponentMessage() }.joinToString("\n", transform = plain::serialize)
                for (label in listOf("dungeon", "данж")) {
                    fun run(sender: CommandSender, vararg args: String) {
                        root.execute(sender, label, args) shouldBe true
                    }
                    fun complete(sender: CommandSender, vararg args: String) = root.tabComplete(sender, label, args)
                    val before = reads
                    for (sender in listOf(guest, admin, rcon, other)) {
                        complete(sender, "deB") shouldBe emptyList()
                        complete(sender, "debug", "") shouldBe emptyList()
                        run(sender, "DeBuG")
                        run(sender, "debug", "help")
                        if (sender !== admin) {
                            complete(sender, "ad") shouldBe emptyList()
                            run(sender, "admin")
                        }
                    }
                    run(admin, "admin", "debug")
                    run(console, "debug", "extra")
                    reads shouldBe before
                    consoleText().contains("version=") shouldBe false
                    generateSequence { guest.nextComponentMessage() }.map(plain::serialize).toList() shouldBe
                        List(3) { "Нет доступа к этой команде." }
                    generateSequence { admin.nextComponentMessage() }.map(plain::serialize).toList() shouldBe
                        listOf("Нет доступа к этой команде.", "Нет доступа к этой команде.", "/dungeon admin")
                    complete(admin, "adm") shouldBe listOf("admin")
                    complete(console, "") shouldBe listOf("admin", "debug")
                    run(admin, "AdMiN")
                    val rows = generateSequence { admin.nextComponentMessage() }.map(plain::serialize).toList()
                    rows shouldBe listOf("Данжи доступны.", "Хранилище добычи доступно.",
                        "/dungeon list — открыть список данжей", "/loot — проверить потерянную добычу")
                    run(console, "admin")
                    consoleText() shouldBe rows.take(2).joinToString("\n")
                    run(console, "dEbUg")
                    val snapshot = consoleText()
                    snapshot shouldContain "ARCDUNGEONS_DEBUG version=1.2.3 health=up elite_mobs=ready lost_loot=true"
                    snapshot shouldContain "modules=lostloot:true,staffspells:true"
                    snapshot shouldContain "pending_portals=3 scoreboard_viewers=5 tracked_tasks=6"
                    snapshot shouldContain "redis_attached=true sync=running loaded_profiles=2 waiting_for_player_data=1 saving_profiles=0"
                    run(console, "debug")
                    consoleText() shouldBe snapshot
                }
                state = state.copy(localDungeons = false)
                root.execute(admin, "данж", arrayOf("admin")) shouldBe true
                generateSequence { admin.nextComponentMessage() }.map(plain::serialize).toList() shouldBe listOf(
                    "Данжи доступны на спавне.", "Хранилище добычи доступно.", "/loot — проверить потерянную добычу",
                )
                root.execute(console, "dungeon", arrayOf("debug")) shouldBe true
                val portable = consoleText()
                portable shouldContain "elite_mobs=ready lost_loot=true"
                portable shouldContain "local_dungeons=false qol_enabled=false autosaves=false"
                portable shouldContain "sync=running"

                state = state.copy(localDungeons = true, health = RuntimeHealthContribution(RuntimeHealthState.DEGRADED),
                    native = "absent", lootReady = false, pendingPortals = null, scoreboardViewers = null,
                    sync = "no_native", syncDetails = null)
                root.execute(admin, "данж", arrayOf("admin")) shouldBe true
                generateSequence { admin.nextComponentMessage() }.map(plain::serialize).toList() shouldBe
                    listOf("На этом сервере нет данжей.", "Хранилище добычи недоступно.")
                root.execute(console, "dungeon", arrayOf("debug")) shouldBe true
                val degraded = consoleText()
                degraded shouldContain "health=degraded elite_mobs=absent lost_loot=false"
                degraded shouldContain "pending_portals=unavailable scoreboard_viewers=unavailable"
                degraded shouldContain "sync=no_native sync_counters=unavailable"
            }
        }
    }

    "routes only supported player actions to native EliteMobs" {
        val player = mockk<Player>(relaxed = true)
        val calls = mutableListOf<Pair<String, List<String>>>()
        val executor = EMDungeonCommand(config, { _, action, args -> calls += action to args }, { true }, beginFlow = {})

        executor.onCommand(player, command, "dungeon", arrayOf("начать", "now")) shouldBe true
        executor.onCommand(player, command, "dungeon", arrayOf("выйти")) shouldBe true
        executor.onCommand(player, command, "dungeon", emptyArray()) shouldBe true

        calls shouldBe listOf("начать" to listOf("now"), "выйти" to emptyList(), "menu" to emptyList())
    }

    "canonical command shortcuts dispatch canonical actions" {
        val player = mockk<Player>(relaxed = true)
        val calls = mutableListOf<Pair<String, List<String>>>()
        val executor = EMDungeonCommand(config, { _, action, args -> calls += action to args }, { true }, beginFlow = {})

        every { command.name } returnsMany listOf("dungeonstart", "dungeonsave", "dungeonsaves")
        executor.onCommand(player, command, "dungeonstart", arrayOf("ignored")) shouldBe true
        executor.onCommand(player, command, "dungeonsave", arrayOf("name")) shouldBe true
        executor.onCommand(player, command, "dungeonsaves", emptyArray()) shouldBe true

        calls shouldBe listOf("start" to listOf("ignored"), "save" to listOf("name"), "saves" to emptyList())
    }

    "the portable backend browses the remote guild and keeps class views without starting a local instance" {
        val player = mockk<Player>(relaxed = true)
        val dispatched = mutableListOf<String>()
        val browsed = mutableListOf<String>()
        every { command.name } returns "dungeon"
        every { config.component(any(), any<String>(), any()) } returns Component.text("unavailable")
        val executor = EMDungeonCommand(config, { _, action, _ -> dispatched += action }, { true },
            { _, action -> browsed += action; true }, beginFlow = {}, localDungeons = { false })
        listOf("menu", "тп", "gear", "classes", "skills", "quests", "stats", "start", "save").forEach {
            executor.onCommand(player, command, "dungeon", arrayOf(it))
        }
        browsed shouldBe emptyList()
        dispatched shouldBe listOf("menu", "тп", "gear", "classes", "skills", "quests", "stats")
        executor.onTabComplete(player, command, "dungeon", arrayOf("start")) shouldBe emptyList()
        executor.onTabComplete(player, command, "dungeon", arrayOf("клас")) shouldBe listOf("классы")
    }

    "global menu and portal command remain available without a local EliteMobs runtime" {
        val player = mockk<Player>(relaxed = true)
        val calls = mutableListOf<String>()
        every { command.name } returns "dungeon"
        val executor = EMDungeonCommand(config, { _, _, _ -> error("native dispatch forbidden") }, { false }, { _, action -> calls += action; true })
        executor.onCommand(player, command, "данж", emptyArray())
        executor.onCommand(player, command, "данж", arrayOf("тп"))
        calls shouldBe listOf("menu", "тп")
        executor.onTabComplete(player, command, "данж", arrayOf("")) shouldContainExactly listOf("menu", "меню", "tp", "тп", "порталы")
        executor.onTabComplete(player, command, "dungeon", arrayOf("п")) shouldContainExactly listOf("порталы")
        executor.onTabComplete(player, command, "dungeon", arrayOf("start")) shouldBe emptyList()
    }

    "fails closed for unavailable, nonplayers, and supports Russian tab completion" {
        val player = mockk<Player>(relaxed = true)
        every { config.component(any(), any<String>(), any()) } returns Component.text("unavailable")
        val executor = EMDungeonCommand(config, { _, _, _ -> error("must not dispatch") }, { false })
        executor.onCommand(player, command, "dungeon", arrayOf("start")) shouldBe true
        verify { player.sendMessage(Component.text("unavailable")) }

        val sender = mockk<org.bukkit.command.CommandSender>(relaxed = true)
        executor.onCommand(sender, command, "dungeon", emptyArray()) shouldBe true
        verify { sender.sendMessage(any<Component>()) }

        every { command.name } returns "dungeon"
        EMDungeonCommand(config, { _, _, _ -> }, { true }).onTabComplete(player, command, "dungeon", arrayOf("с")) shouldContainExactly listOf("список", "статистика", "снаряжение", "сохраниться", "сохранения")
    }

    "argument-free commands and console never request player fallback" {
        val player = mockk<Player>(relaxed = true)
        val console = mockk<org.bukkit.command.CommandSender>(relaxed = true)
        every { command.name } returns "dungeon"
        val executor = EMDungeonCommand(config, { _, _, _ -> }, { true })
        executor.onTabComplete(console, command, "dungeon", arrayOf("")) shouldBe emptyList()
        executor.onTabComplete(player, command, "dungeon", arrayOf("menu", "")) shouldBe emptyList()
        every { command.name } returns "dungeonsave"
        executor.onTabComplete(player, command, "dungeonsave", arrayOf("")) shouldBe emptyList()
        ru.arc.eliteloot.LostLootCommand.onTabComplete(player, command, "loot", arrayOf("")) shouldBe emptyList()
        ru.arc.eliteloot.LostLootCommand.onTabComplete(player, command, "добыча", arrayOf("extra", "")) shouldBe emptyList()
    }
})

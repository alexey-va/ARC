package ru.arc.hooks.elitemobs

import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player
import ru.arc.dungeons.api.ArcDungeonNavigation
import ru.arc.dungeons.menu.DungeonsMenus
import ru.arc.config.Config
import ru.arc.dungeons.ArcDungeonsPlugin
import ru.arc.observability.RuntimeHealthContribution
import ru.arc.observability.StructuredDebugLine

internal data class DungeonCommandStatus(
    val version: String,
    val health: RuntimeHealthContribution,
    val native: String,
    val lootReady: Boolean,
    val pendingPortals: Int?,
    val scoreboardViewers: Int?,
    val tasks: Int?,
    val redisAttached: Boolean,
    val sync: String,
    val syncDetails: List<Pair<String, Int>>?,
)

/** Scoped shortcuts: no native dungeon command executes outside its owning context. */
internal class EMDungeonCommand(
    private val config: Config,
    private val dispatch: (Player, String, List<String>) -> Unit = { player, action, args ->
        ArcDungeonsPlugin.instance.dungeonQol?.action(player, action, args)
            ?: player.sendMessage(config.component("dungeon-qol.messages.unavailable", "<red>Данжи сейчас недоступны.</red>"))
    },
    private val available: () -> Boolean = { Bukkit.getPluginManager().isPluginEnabled("EliteMobs") },
    private val browse: (Player, String) -> Boolean = { player, action ->
        if (action in setOf("tp", "тп", "порталы")) player.performCommand("pw aguild")
        else player.server.servicesManager.load(ArcDungeonNavigation::class.java)
            ?.openGuide(player, Runnable {}) == true
    },
    private val beginFlow: (Player) -> Unit = DungeonsMenus::beginDialogFlow,
    private val status: () -> DungeonCommandStatus = { ArcDungeonsPlugin.instance.commandStatus() },
) : CommandExecutor, TabCompleter {
    private fun CommandSender.localConsole() = this is ConsoleCommandSender && this !is RemoteConsoleCommandSender
    private fun CommandSender.admin() = localConsole() || (this is Player && isOnline && hasPermission("arc.dungeon.admin"))

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val shortcut = when (command.name) {
            "dungeonstart" -> "start"
            "dungeonsave" -> "save"
            "dungeonsaves" -> "saves"
            else -> null
        }
        val action = shortcut ?: args.firstOrNull()?.lowercase() ?: "menu"
        if (action == "admin" || action == "debug") {
            val allowed = if (action == "debug") sender.localConsole() else sender.admin()
            when {
                !allowed -> sender.sendMessage("Нет доступа к этой команде.")
                args.size != 1 -> sender.sendMessage("/dungeon $action")
                action == "debug" -> debug(sender, status())
                else -> admin(sender, status())
            }
            return true
        }
        val player = sender as? Player ?: run {
            sender.sendMessage(config.component("dungeon-qol.messages.player-only", "<red>Эта команда доступна только игроку.</red>"))
            return true
        }
        if (!available()) {
            if (action !in BROWSE_ACTIONS || !browse(player, action))
                player.sendMessage(config.component("dungeon-qol.messages.unavailable", "<red>Данжи сейчас недоступны.</red>"))
            return true
        }
        beginFlow(player)
        dispatch(player, action, if (shortcut != null) args.toList() else args.drop(1))
        return true
    }

    private fun admin(sender: CommandSender, state: DungeonCommandStatus) {
        fun line(key: String, fallback: String) {
            sender.sendMessage(config.componentOrNull("dungeon-qol.admin.$key") ?: Component.text(fallback))
        }
        when (state.native) {
            "ready" -> line("ready", "Данжи доступны.")
            "absent" -> line("absent", "На этом сервере нет данжей.")
            "waiting" -> line("waiting", "Данжи загружаются.")
            else -> line("failed", "Данжи временно недоступны.")
        }
        if (state.lootReady) line("loot-ready", "Хранилище добычи доступно.")
        else line("loot-unavailable", "Хранилище добычи недоступно.")
        if (sender is Player) {
            if (state.native == "ready") line("list", "/dungeon list — открыть список данжей")
            if (state.lootReady) line("loot", "/loot — проверить потерянную добычу")
        }
    }

    private fun debug(sender: CommandSender, state: DungeonCommandStatus) {
        val modules = state.health.dependencies.entries.joinToString(",") { (name, ready) -> "$name:$ready" }
        val sync = state.syncDetails ?: listOf("sync_counters" to "unavailable")
        sender.sendMessage(StructuredDebugLine("ARCDUNGEONS_DEBUG").line(listOf(
            "version" to state.version, "health" to state.health.state.wireName,
            "elite_mobs" to state.native, "lost_loot" to state.lootReady, "modules" to modules.ifEmpty { "unavailable" },
            "qol_enabled" to (config.booleanOrNull("dungeon-qol.enabled") ?: true),
            "autosaves" to (config.booleanOrNull("dungeon-qol.saves.autosave-enabled") ?: true),
            "pending_portals" to (state.pendingPortals ?: "unavailable"),
            "scoreboard_viewers" to (state.scoreboardViewers ?: "unavailable"),
            "tracked_tasks" to (state.tasks ?: "unavailable"), "redis_attached" to state.redisAttached, "sync" to state.sync,
        ) + sync))
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> {
        if (command.name != "dungeon" || args.size != 1) return emptyList()
        val staff = buildList {
            if (sender.admin()) add("admin")
            if (sender.localConsole()) add("debug")
        }
        if (sender !is Player || args[0].equals("debug", true)) return staff.filter { it.startsWith(args[0], true) }
        val actions = if (available()) {
            listOf("меню", "menu", "общее", "список", "статистика", "снаряжение", "навыки", "боссы", "классы", "задания", "телепорты", "начать", "выйти", "вход", "вернуться", "продолжить", "магазины", "сохраниться", "сохранения", "тп", "помощь", "global", "stats", "gear", "skills", "bosses", "classes", "quests", "travel", "start", "quit", "entry", "return", "resume", "shops", "save", "saves", "tp", "list", "help")
        } else BROWSE_ACTIONS.toList()
        return (actions + staff).filter { it.startsWith(args[0], ignoreCase = true) }
    }

    private companion object {
        val BROWSE_ACTIONS = setOf("menu", "меню", "tp", "тп", "порталы")
    }
}

package ru.arc.hooks

import com.bergerkiller.bukkit.common.MessageBuilder
import com.bergerkiller.bukkit.common.world.LoadableWorld
import com.bergerkiller.bukkit.mw.Localization
import com.bergerkiller.bukkit.mw.MyWorlds
import com.bergerkiller.bukkit.mw.Portal
import com.bergerkiller.bukkit.mw.Util
import com.bergerkiller.bukkit.mw.WorldManager
import com.bergerkiller.bukkit.mw.commands.TeleportPortal
import com.bergerkiller.bukkit.mw.commands.WorldInfo
import com.bergerkiller.bukkit.mw.commands.WorldList
import com.bergerkiller.bukkit.mw.events.MyWorldsTeleportCommandEvent
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.PluginCommand
import org.bukkit.command.TabCompleter
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import java.util.logging.Level
import java.util.logging.Logger

// MyWorlds b370 completes Bukkit names for tp. b378 completes dimension paths.
// Normalize before applying the prefix so "world_ir" can find the canonical name.
internal fun irisSuggestions(values: List<String>, prefix: String, short: String, name: String): List<String> =
    values.map { if (it == short) name else it }.distinct().filter { it.startsWith(prefix, ignoreCase = true) }

/**
 * BKCommonLib 2110 lists the path of iris:survival. MyWorlds 370 then uses that
 * path as a Bukkit name and can even silently return info for the sender's world.
 * Keep permission checks, portal priority and the teleport event with MyWorlds.
 */
internal class IrisWorldCommands private constructor(
    private val command: PluginCommand,
    target: World,
    private val logger: Logger,
) : TabExecutor, AutoCloseable {
    private val original = command.executor
    private val originalTabs = command.tabCompleter
    private val id = target.uid
    private val name = target.name
    private val short = target.key.key

    companion object {
        fun install(world: World, logger: Logger): IrisWorldCommands? {
            if (world.key.namespace != "iris" || Bukkit.getWorld(world.name) !== world) return null
            if (Bukkit.getWorld(world.key.key) != null) return null
            val command = MyWorlds.plugin.getCommand("world") ?: return null
            if (WorldManager.matchWorld(world.name) == world.name && LoadableWorld.of(world).displayName == world.name) return null
            check(command.executor !is IrisWorldCommands) { "MyWorlds command hook is already registered" }
            val bridge = IrisWorldCommands(command, world, logger)
            command.setExecutor(bridge)
            command.tabCompleter = bridge
            logger.info("Installed MyWorlds command hook for ${world.name} (${world.key})")
            return bridge
        }
    }

    override fun close() {
        if (command.executor === this) command.setExecutor(original)
        if (command.tabCompleter === this) command.tabCompleter = originalTabs
    }

    fun diagnostics(): String =
        "MyWorlds=$name · loaded=${Bukkit.getWorld(id)?.name == name} · commands=${command.executor === this}"

    override fun onTabComplete(sender: CommandSender, cmd: Command, label: String, args: Array<out String>): List<String>? {
        val tabs = originalTabs ?: original as? TabCompleter ?: return null
        if (args.size != 2 || args[0].lowercase() !in setOf("tp", "teleport", "info", "i") || Bukkit.getWorld(short) != null) {
            return tabs.onTabComplete(sender, cmd, label, args)
        }
        val values = tabs.onTabComplete(sender, cmd, label, arrayOf(args[0], "")) ?: return null
        return irisSuggestions(values, args[1], short, name)
    }

    override fun onCommand(sender: CommandSender, cmd: Command, label: String, args: Array<out String>): Boolean {
        fun delegate() = original.onCommand(sender, cmd, label, args)
        val sub = args.firstOrNull()?.lowercase() ?: return delegate()
        if (sub == "list" && args.size == 1) {
            val list = WorldList()
            list.init(MyWorlds.plugin, sender, label, sub, emptyArray())
            if (!list.hasPermission()) return delegate()
            showWorlds(sender)
            return true
        }
        val destination = args.getOrNull(1) ?: return delegate()
        if (!destination.equals(name, true) && (!destination.equals(short, true) || Bukkit.getWorld(short) != null)) return delegate()
        val world = Bukkit.getWorld(id)?.takeIf { it.name == name }
        if (sub == "info" || sub == "i") {
            if (args.size != 2) return delegate()
            val details = object : WorldInfo() {
                override fun genWorldname(preceedingArgCount: Int): Boolean {
                    worldname = name
                    return true
                }
            }
            details.init(MyWorlds.plugin, sender, label, sub, arrayOf(name))
            if (!details.hasPermission()) return delegate()
            if (world == null) sender.sendMessage("Мир $name не загружен.") else details.execute()
            return true
        }
        if (sub != "tp" && sub != "teleport") return delegate()
        val source = (sender as? Player)?.world
        if (source != null && isPortal(destination, source)) return delegate()
        val request = TeleportPortal()
        request.init(MyWorlds.plugin, sender, label, sub, arrayOf(name, *args.drop(2).toTypedArray()))
        if (!request.hasPermission()) {
            request.locmessage(Localization.COMMAND_NOPERM)
            return true
        }
        if (world == null) {
            sender.sendMessage("Мир $name не загружен.")
            return true
        }
        val players = when {
            args.size > 2 -> args.drop(2).mapNotNull { Util.parsePlayerName(sender, it) }.distinct()
            sender is Player -> listOf(sender)
            else -> return delegate()
        }
        if (players.isEmpty()) return true
        if (source == null && isPortal(destination, players.first().world)) return delegate()
        val futures = players.map { player ->
            WorldManager.getPlayerWorldSpawn(player, world, false).teleportAsync(player) { entity, to ->
                MyWorldsTeleportCommandEvent(entity, MyWorldsTeleportCommandEvent.CommandType.TELEPORT_WORLD, to)
            }
        }
        Util.whenAllOf(futures).whenComplete { results, failure ->
            if (failure != null) {
                logger.log(Level.WARNING, "MyWorlds teleport to $name failed", failure)
            } else if (players.singleOrNull() != sender) {
                sender.sendMessage("Перемещено в $name: ${results.count { it }} из ${players.size}.")
            }
        }
        return true
    }

    private fun isPortal(input: String, source: World) =
        Portal.getPortalLocation(input, source.name) != null || Portal.getPortalLocation(name, source.name) != null

    private fun showWorlds(sender: CommandSender) {
        val worlds = LoadableWorld.listAll().map {
            val display = if (it.world?.uid == id) name else it.displayName
            val status = when {
                it.format == LoadableWorld.Format.SPIGOT_CONVERTED -> "Legacy"
                it.isLoaded -> "Loaded"
                else -> "Unloaded"
            }
            display to status
        }.sortedWith(compareBy({ it.second != "Loaded" }, { it.first.lowercase() }))
        if (sender !is Player) {
            sender.sendMessage("Available worlds:")
            worlds.forEach { (world, status) -> sender.sendMessage("    $world [$status]") }
            return
        }
        val line = MessageBuilder().green("Загружены ").red("Выгружены ").gold("Старый формат")
        line.newLine().setSeparator(" / ").setIndent(2)
        worlds.forEach { (world, status) ->
            when (status) {
                "Loaded" -> line.green(world)
                "Legacy" -> line.gold(world)
                else -> line.red(world)
            }
        }
        line.send(sender)
    }
}

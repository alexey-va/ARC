package ru.arc.drawers

import net.kyori.adventure.text.Component
import org.bukkit.command.Command
import org.bukkit.command.CommandException
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.logging.Level

private const val GUIDE_LABEL = "шкафы"

/** ArcDrawers also runs without ARC. Never send a player to another plugin claiming this alias. */
internal fun Player.canOpenDrawerGuide() = server.getPluginCommand(GUIDE_LABEL)?.let { command ->
    command.plugin.name == "ARC" && command.plugin.isEnabled &&
        command.executor !== command.plugin && command.testPermissionSilent(this)
} == true

internal fun Player.openDrawerGuide(): Boolean {
    if (!canOpenDrawerGuide()) return false
    return try {
        performCommand(GUIDE_LABEL)
    } catch (failure: CommandException) {
        server.logger.log(Level.WARNING, "ArcDrawers could not open /$GUIDE_LABEL", failure)
        false
    }
}

internal class DrawerCommand(
    private val plugin: Plugin,
    private val items: DrawerItems,
    private val controllers: DrawerControllers,
    private val menu: ControllerMenu,
    private val pendingChunks: () -> Int,
    private val storageReady: () -> Boolean,
) : TabExecutor {
    private fun CommandSender.localConsole() = this is ConsoleCommandSender && this !is RemoteConsoleCommandSender
    private fun CommandSender.admin() = localConsole() || (this is Player && isOnline && hasPermission("arcdrawers.admin"))

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        when (args.firstOrNull()?.lowercase()) {
            "debug" -> when {
                !sender.localConsole() -> sender.sendMessage(DrawerText.message("denied"))
                args.size != 1 -> sender.sendMessage("/arcdrawers debug")
                else -> {
                    val plugins = plugin.server.pluginManager
                    sender.sendMessage("ArcDrawers version=${plugin.pluginMeta.version} ready=${storageReady()} " +
                        "storage=chunk-pdc+disks cachedNetworks=${controllers.size} indexedRacks=${controllers.indexedRacks ?: "limit"} " +
                        "openTerminals=${menu.viewers} pendingChunks=${pendingChunks()} " +
                        "ArcCore=${plugins.isPluginEnabled("ArcCore")} PacketEvents=${plugins.isPluginEnabled("packetevents")} " +
                        "WorldGuard=${plugins.isPluginEnabled("WorldGuard")} Lands=${plugins.isPluginEnabled("Lands")}")
                }
            }
            "admin" -> when {
                !sender.admin() -> sender.sendMessage(DrawerText.message("denied"))
                args.size != 1 -> sender.sendMessage("/arcdrawers admin")
                else -> {
                    val ready = storageReady()
                    sender.sendMessage(DrawerText.message(if (ready) "admin.ready" else "admin.unavailable",
                        "count" to Component.text(menu.viewers)))
                    if (ready && sender.hasPermission("arcdrawers.admin")) sender.sendMessage(DrawerText.message("admin.give"))
                }
            }
            "give" -> if (sender.hasPermission("arcdrawers.admin")) give(sender, args)
                else sender.sendMessage(DrawerText.message("denied"))
            else -> {
                if (sender is Player) {
                    items.discoverFor(sender)
                    val help = args.isEmpty() || args.singleOrNull().equals("help", ignoreCase = true)
                    if (help && sender.openDrawerGuide()) return true
                }
                sender.sendMessage(DrawerText.message("help"))
            }
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String>? {
        val choices = when {
            args.size == 1 -> buildList {
                add("help")
                if (sender.admin()) add("admin")
                if (sender.hasPermission("arcdrawers.admin")) add("give")
                if (sender.localConsole()) add("debug")
            }
            !args.firstOrNull().equals("give", true) || !sender.hasPermission("arcdrawers.admin") -> return emptyList()
            args.size == 2 -> return null // Bukkit supplies player names only for the existing give target.
            args.size == 3 -> DrawerItem.byId.keys
            else -> return emptyList()
        }
        return choices.filter { it.startsWith(args.last(), ignoreCase = true) }
    }

    private fun give(sender: CommandSender, args: Array<out String>) {
        val player = args.getOrNull(1)?.let(plugin.server::getPlayerExact)
        val type = DrawerItem.byId[args.getOrNull(2)]
        val amount = args.getOrNull(3)?.toIntOrNull() ?: if (args.size == 3) 1 else 0
        if (player == null || type == null || amount !in 1..type.material.maxStackSize || args.size > 4) {
            sender.sendMessage(Component.text("/arcdrawers give <игрок> <предмет> [количество]"))
            return
        }
        giveBack(player, items.create(type, amount))
        sender.sendMessage(DrawerText.message("gave", "item" to DrawerText.message(type.id), "count" to Component.text(amount)))
    }
}

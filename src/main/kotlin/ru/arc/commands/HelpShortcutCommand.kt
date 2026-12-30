package ru.arc.commands

import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.hasSubcommandAccess
import ru.arc.commands.arc.subcommands.HelpSubCommand
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.helpcenter.ServerWarp

/** Only explicit plugin.yml labels open a page. A search phrase is never dispatched as a command. */
object HelpShortcutCommand : CommandExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) {
            sender.sendMessage(CommandConfig.playerOnly())
            return true
        }
        if (!sender.hasSubcommandAccess(HelpSubCommand)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }
        val name = label.substringAfter(':').lowercase()
        val page = HelpCenterPage.from(name) ?: return false
        if (page == HelpCenterPage.HELP) return HelpSubCommand.execute(sender, args)
        if (name == "варп" && args.isNotEmpty()) {
            if (args.singleOrNull().equals(ServerWarp.END.id, ignoreCase = true)) {
                HelpCenterModule.travelToPlace(sender, ServerWarp.END)
            } else {
                // Preserve PlayerWarps' permissions, prices and subcommands for every other name.
                sender.performCommand("warp " + args.joinToString(" "))
            }
            return true
        }
        if (args.isNotEmpty()) {
            sender.sendMessage(CommandConfig.usage("/$name"))
            return true
        }
        return HelpSubCommand.execute(sender, arrayOf(name))
    }
}

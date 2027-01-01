package ru.arc.commands.arc

import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter

/**
 * Bridges legacy top-level commands from plugin.yml (e.g. /sound-follow)
 * to existing [SubCommand] implementations used by /arc.
 */
class LegacySubCommandExecutor(
    private val subCommand: SubCommand,
) : CommandExecutor, TabCompleter {

    override fun onCommand(
        sender: CommandSender,
        command: Command,
        label: String,
        args: Array<String>,
    ): Boolean {
        if (!subCommand.isAvailable()) {
            sender.sendMessage(CommandConfig.arcUnknownCommand(label))
            return true
        }

        if (!sender.hasSubcommandAccess(subCommand, args)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }

        if (subCommand.playerOnly && sender.player == null) {
            sender.sendMessage(CommandConfig.playerOnly())
            return true
        }

        return subCommand.execute(sender, args)
    }

    override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        label: String,
        args: Array<String>,
    ): List<String> {
        if (!subCommand.isAvailable() || !sender.hasSubcommandAccess(subCommand) ||
            (subCommand.playerOnly && sender.player == null) || args.isEmpty()
        ) {
            return emptyList()
        }
        return subCommand.tabComplete(sender, args).orEmpty().tabComplete(args.last())
    }
}

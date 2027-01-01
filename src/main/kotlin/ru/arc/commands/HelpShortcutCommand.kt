package ru.arc.commands

import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.hasSubcommandAccess
import ru.arc.commands.arc.subcommands.HelpSubCommand
import ru.arc.commands.arc.subcommands.RtpSubCommand
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.helpcenter.ServerWarp
import ru.arc.rtp.SURVIVAL_SELECTOR
import ru.arc.rtp.currentRtpWorlds
import ru.arc.rtp.rtpWorldMessage
import ru.arc.rtp.russianRtpSelectors

/** Only explicit plugin.yml labels open a page. A search phrase is never dispatched as a command. */
object HelpShortcutCommand : TabExecutor {
    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> {
        if (!alias.substringAfter(':').equals("ртп", ignoreCase = true) || args.size != 1 ||
            sender !is Player || !sender.hasSubcommandAccess(HelpSubCommand) || !sender.hasSubcommandAccess(RtpSubCommand)
        ) return emptyList()
        return currentRtpWorlds().russianChoices().filter { it.startsWith(args[0], ignoreCase = true) }
    }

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
        if (name == "казино") {
            if (args.isEmpty()) HelpCenterModule.travelToPlace(sender, ServerWarp.CASINO)
            else sender.sendMessage(CommandConfig.usage("/казино"))
            return true
        }
        val page = HelpCenterPage.from(name) ?: return false
        if (page == HelpCenterPage.HELP) return HelpSubCommand.execute(sender, args)
        if (name == "ртп" && args.isNotEmpty()) {
            if (!sender.hasSubcommandAccess(RtpSubCommand)) {
                sender.sendMessage(CommandConfig.noPermission())
                return true
            }
            val worlds = currentRtpWorlds()
            val selector = args.singleOrNull()?.lowercase()?.let(russianRtpSelectors::get)
            if (selector != null && selector in worlds.destinations) {
                return RtpSubCommand.execute(sender, arrayOf(selector))
            }
            val reason = if (selector == SURVIVAL_SELECTOR) "Мир биомов временно недоступен." else "Выберите доступный мир."
            sender.sendMessage(rtpWorldMessage(worlds.russianChoices(), reason))
            return true
        }
        if (name == "варп" && args.isNotEmpty()) {
            if (args.singleOrNull().equals(ServerWarp.END.id, ignoreCase = true)) {
                HelpCenterModule.travelToPlace(sender, ServerWarp.END)
            } else {
                // Preserve PlayerWarps' permissions and subcommands for every other name.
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

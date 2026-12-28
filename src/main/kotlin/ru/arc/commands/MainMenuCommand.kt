package ru.arc.commands

import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage

object MainMenuCommand : CommandExecutor, TabCompleter {
    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> {
        if (sender !is Player || args.size != 1) return emptyList()
        val options = HelpCenterPage.WARDROBE.aliases
        if (args[0].isBlank()) return listOf(options.first())
        return options.filter { it.startsWith(args[0], ignoreCase = true) }
    }

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val page = when {
            args.isEmpty() -> HelpCenterPage.ROOT
            args.size == 1 && HelpCenterPage.from(args[0]) == HelpCenterPage.WARDROBE -> HelpCenterPage.WARDROBE
            else -> return false
        }
        val player = sender as? Player ?: run {
            sender.sendMessage("Эта команда доступна только игроку.")
            return true
        }
        return HelpCenterModule.open(player, page)
    }
}

/** Both labels enter the same self-service dialog. Legacy arguments never target another player. */
object SkinMenuCommand : CommandExecutor, TabCompleter {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) {
            sender.sendMessage("Эта команда доступна только игроку.")
            return true
        }
        if (!HelpCenterModule.open(sender, HelpCenterPage.SKINS)) sender.sendMessage("Гардероб временно недоступен.")
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>) =
        emptyList<String>()
}

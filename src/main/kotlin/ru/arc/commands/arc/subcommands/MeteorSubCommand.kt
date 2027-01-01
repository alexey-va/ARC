package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.tabComplete
import ru.arc.meteor.MeteorModule

internal object MeteorSubCommand : SubCommand {
    override val configKey = "meteor"
    override val permission = AdminSubCommand.permission
    override val playerOnly = false
    override val defaultDescription = "Управление падением метеора на Выживании"
    override val defaultUsage = "/arc meteor [status|start|stop]"
    private val actions = listOf("status", "start", "stop")

    override fun isAvailable() = MeteorModule.available()

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        if (!AdminSubCommand.canUse(sender)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }
        val action = args.firstOrNull()?.lowercase() ?: "status"
        if (args.size > 1 || action !in actions) sendUsage(sender)
        else sender.sendMessage(Component.text(MeteorModule.command(action, sender as? Player)))
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> =
        if (args.size == 1 && AdminSubCommand.canUse(sender) && isAvailable()) actions.tabComplete(args[0]) else emptyList()
}

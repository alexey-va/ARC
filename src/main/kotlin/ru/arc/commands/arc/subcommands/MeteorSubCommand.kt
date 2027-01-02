package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.tabComplete
import ru.arc.meteor.MeteorModule
import ru.arc.meteor.MeteorType

internal object MeteorSubCommand : SubCommand {
    override val configKey = "meteor"
    override val permission = AdminSubCommand.permission
    override val playerOnly = false
    override val defaultDescription = "Управление падением метеора на Выживании"
    override val defaultUsage = "/arc meteor status | types | start [ember|frost|void] | stop"
    private val actions = listOf("status", "types", "start", "stop")
    private val types = MeteorType.entries.associateBy { it.id }

    fun valid(args: Array<String>): Boolean = when (args.size) {
        0 -> true
        1 -> args[0].lowercase() in actions
        2 -> args[0].equals("start", true) && args[1].lowercase() in types
        else -> false
    }

    override fun isAvailable() = MeteorModule.available()

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        if (!AdminSubCommand.canUse(sender)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }
        val action = args.firstOrNull()?.lowercase() ?: "status"
        when {
            !valid(args) -> sendUsage(sender)
            action == "types" -> MeteorType.entries.forEach { sender.sendMessage(it.description()) }
            else -> {
                val type = args.getOrNull(1)?.let { types.getValue(it.lowercase()) }
                sender.sendMessage(Component.text(MeteorModule.command(action, sender as? Player, type)))
            }
        }
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> {
        if (!AdminSubCommand.canUse(sender) || !isAvailable()) return emptyList()
        return when {
            args.size == 1 -> actions.tabComplete(args[0])
            args.size == 2 && args[0].equals("start", true) -> types.keys.toList().tabComplete(args[1])
            else -> emptyList()
        }
    }
}

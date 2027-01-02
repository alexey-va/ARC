package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.commands.arc.subcommands.MeteorSubCommand
import ru.arc.meteor.MeteorModule
import ru.arc.meteor.MeteorType

internal object MeteorRoot : OperatorActions {
    override fun allowed(player: Player) = player.hasSubcommandAccess(MeteorSubCommand)

    override fun admin(sender: CommandSender) {
        if (!MeteorModule.available()) return sender.operatorHeader("Метеор доступен на Выживании.")
        sender.operatorHeader(MeteorModule.command("status", null))
        sender.operatorHint("/arcmeteors status", "состояние боя и место падения")
        sender.operatorHint("/arcmeteors types", "виды метеоров и добыча")
        sender.operatorHint("/arcmeteors start", "случайный метеор с наградой")
        MeteorType.entries.forEach { sender.operatorHint("/arcmeteors start ${it.id}", it.title) }
        sender.operatorHint("/arcmeteors stop", "завершить бой без награды")
    }

    override fun debug(sender: ConsoleCommandSender) {
        sender.sendMessage(Component.text("meteor available=${MeteorModule.available()} server=${ARC.serverName} " +
            "drained=${MeteorModule.drained().isDone} status=${MeteorModule.command("status", null)}"))
    }

    override fun execute(sender: CommandSender, args: Array<String>) {
        if (!MeteorModule.available()) return sender.operatorHeader("Метеор доступен на Выживании.")
        if (!MeteorSubCommand.valid(args)) {
            return sender.sendMessage(CommandConfig.usage("/arcmeteors status | types | start [ember|frost|void] | stop"))
        }
        sender.runOperatorAction(MeteorSubCommand, args)
    }

    override fun complete(sender: CommandSender, args: Array<String>) = MeteorSubCommand.tabComplete(sender, args)
}

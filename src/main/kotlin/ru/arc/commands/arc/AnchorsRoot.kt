package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.travelanchors.TravelAnchorSubCommand
import ru.arc.travelanchors.TravelAnchorsModule

internal object AnchorsRoot : OperatorActions {
    override fun allowed(player: Player) =
        player.hasPermission("arc.admin") || player.canRunOperatorAction(TravelAnchorSubCommand)

    override fun admin(sender: CommandSender) {
        if (!TravelAnchorSubCommand.isAvailable()) {
            return sender.operatorHeader("Путевые якоря на этом сервере недоступны")
        }
        if (!sender.canRunOperatorAction(TravelAnchorSubCommand)) {
            return sender.operatorHeader("Путевые якоря · выдача недоступна")
        }
        val console = sender.isLocalConsole()
        val target = if (console) " <ник> [количество]" else ""
        sender.operatorHeader(if (console) "Путевые якоря · выдача игроку" else "Путевые якоря · без ника выдача себе")
        sender.operatorHint("/arcanchors give$target", "личный якорь")
        sender.operatorHint("/arcanchors public$target", "общий якорь")
        sender.operatorHint("/arcanchors staff$target", "жезл перехода")
    }

    override fun debug(sender: ConsoleCommandSender) {
        sender.sendMessage(Component.text("${TravelAnchorsModule.diagnostics()} " +
            "permission=${TravelAnchorSubCommand.permission ?: "none"} playerOnly=${TravelAnchorSubCommand.playerOnly}"))
    }

    override fun execute(sender: CommandSender, args: Array<String>) {
        sender.runOperatorAction(TravelAnchorSubCommand, args)
    }

    override fun complete(sender: CommandSender, args: Array<String>): List<String> {
        if (!sender.canRunOperatorAction(TravelAnchorSubCommand)) return emptyList()
        return TravelAnchorSubCommand.tabComplete(sender, args).orEmpty()
    }
}

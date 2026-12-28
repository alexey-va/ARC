package ru.arc.commands.arc.subcommands

import org.bukkit.command.CommandSender
import ru.arc.board.BoardManager
import ru.arc.board.agreements.AgreementActions
import ru.arc.board.agreements.AgreementDialogs
import ru.arc.board.guis.BoardGuiFactory
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.player
import ru.arc.util.TextUtil
import java.util.UUID

object BoardSubCommand : SubCommand {

    override val configKey = "board"
    override val defaultName = "board"
    override val defaultPermission = "arc.board"
    override val defaultDescription = "Объявления игроков и договоры"
    override val defaultUsage = "/arc board [new|mine|deals|offer [ник]]"
    override val defaultPlayerOnly = true

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val player = sender.player ?: return true
        if (!BoardManager.isAvailable()) {
            player.sendMessage(TextUtil.mm("<red>Доска объявлений временно недоступна."))
            return true
        }
        val target = args.getOrNull(1)?.takeIf { it.length == 36 }?.let {
            runCatching { UUID.fromString(it) }.getOrNull()
        }
        when (args.firstOrNull()?.lowercase()) {
            null -> BoardGuiFactory.open(player)
            "new" -> BoardGuiFactory.openCreate(player)
            "mine" -> BoardGuiFactory.openMine(player)
            "deals" -> AgreementDialogs.open(player)
            "offer" -> AgreementDialogs.create(player, args.getOrNull(1))
            "deal" -> if (target != null) AgreementDialogs.openDetail(player, target) else AgreementDialogs.open(player)
            "show" -> if (target != null) BoardGuiFactory.openEntry(player, target) else BoardGuiFactory.open(player)
            "reports" -> if (player.hasPermission("arc.board.admin")) BoardGuiFactory.openReports(player)
                else player.sendMessage(CommandConfig.noPermission())
            "disputes" -> if (AgreementActions.canArbitrate(player)) AgreementDialogs.openDisputes(player)
                else player.sendMessage(CommandConfig.noPermission())
            else -> sendUsage(sender)
        }
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> {
        val player = sender.player ?: return emptyList()
        if (!player.hasPermission(defaultPermission) || args.size != 1) return emptyList()
        return buildList {
            addAll(listOf("new", "mine", "deals", "offer"))
            if (AgreementActions.canArbitrate(player)) add("disputes")
            if (player.hasPermission("arc.board.admin")) add("reports")
        }.filter { it.startsWith(args[0], ignoreCase = true) }
    }
}

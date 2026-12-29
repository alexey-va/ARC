package ru.arc.commands.arc.subcommands

import org.bukkit.command.CommandSender
import ru.arc.blokbank.BankActions
import ru.arc.blokbank.ui.BankDialogs
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.player

object BlokBankSubCommand : SubCommand {
    override val configKey = "blokbank"
    override val defaultName = "blokbank"
    override val defaultPermission = "arc.board"
    override val defaultDescription = "Вклады по отраслям и выписка БлокБанка"
    override val defaultUsage = "/blokbank [demo]"
    override val defaultPlayerOnly = true

    override fun isAvailable() = BankActions.available()

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val player = sender.player ?: return true
        when {
            args.isEmpty() -> BankDialogs.open(player)
            args.size == 1 && args[0].equals("demo", ignoreCase = true) -> BankDialogs.open(player, demo = true)
            else -> sendUsage(sender)
        }
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>) =
        if (args.size == 1 && "demo".startsWith(args[0], ignoreCase = true)) listOf("demo") else emptyList()
}

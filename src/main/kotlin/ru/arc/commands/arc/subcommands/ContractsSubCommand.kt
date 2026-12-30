package ru.arc.commands.arc.subcommands

import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.isLocalConsole
import ru.arc.integrations.contracts.contractsService
import ru.arc.util.TextUtil

/** Public contract status plus NPC-owned grouped resource menus. */
object ContractsSubCommand : SubCommand {
    override val configKey = "contracts"
    override val defaultName = "contracts"
    override val defaultPermission: String? = null
    override val defaultDescription = "Открыть Книгу заказов или найти покупателя на вещи из инвентаря"
    override val defaultUsage =
        "/arc contracts [inventory|hand|status|open <группа>|donate <этап> <сумма>|pass <данж>|launch <данж>|trophy <количество>]"
    override val defaultPlayerOnly = false

    override fun isAvailable(): Boolean = contractsService()?.isAvailable == true

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        if (!allowed(sender, args)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }
        val service = contractsService()
        if (service == null) sender.sendMessage(TextUtil.mm("<red>Контракты сейчас недоступны."))
        else service.execute(sender, args)
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String>? =
        if (allowed(sender, args)) contractsService()?.complete(sender, args).orEmpty() else emptyList()

    internal fun operatorAction(action: String?) = action.equals("debug", true) || action.equals("admin", true)

    private fun allowed(sender: CommandSender, args: Array<String>): Boolean = when (args.firstOrNull()?.lowercase()) {
        "debug" -> sender.isLocalConsole()
        "admin" -> sender.isLocalConsole() || sender is Player && sender.isOnline && sender.hasPermission("arccontracts.admin")
        else -> true
    }
}

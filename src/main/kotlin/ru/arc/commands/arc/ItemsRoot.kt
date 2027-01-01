package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.subcommands.ItemsCatalogSubCommand
import ru.arc.itemcatalog.ItemsCatalogModule

internal object ItemsRoot : OperatorActions {
    override fun allowed(player: Player) = player.hasSubcommandAccess(ItemsCatalogSubCommand) || player.hasPermission("arc.admin")

    override fun canAdmin(player: Player) = player.hasPermission("arc.admin") || canGive(player)

    fun canGive(player: Player) = ItemsCatalogModule.catalogController?.canIssueById(player) == true &&
        player.canRunOperatorAction(ItemsCatalogSubCommand)

    override fun open(sender: CommandSender) {
        if (sender is Player && sender.hasSubcommandAccess(ItemsCatalogSubCommand)) {
            sender.runOperatorAction(ItemsCatalogSubCommand, emptyArray())
        } else admin(sender)
    }

    override fun admin(sender: CommandSender) {
        val snapshot = ItemsCatalogModule.currentSnapshot()
        val rewards = ItemsCatalogModule.activeRewardSettings()?.visibleEntryCount ?: 0
        sender.operatorHeader("Каталог · предметов ${snapshot?.registryItemIds?.size ?: 0} · наград $rewards")
        if (sender !is Player || !sender.canRunOperatorAction(ItemsCatalogSubCommand)) return
        if (snapshot != null) sender.operatorHint("/arcitems catalog", "открыть каталог предметов")
        if (rewards > 0) sender.operatorHint("/arcitems rewards", "открыть каталог наград")
        if (canGive(sender)) sender.operatorHint("/arcitems give <ID>", "получить предмет по полному ID через Tab")
    }

    override fun debug(sender: ConsoleCommandSender) {
        val snapshot = ItemsCatalogModule.currentSnapshot()
        val issues = snapshot?.issues.orEmpty().map { it.code }.distinct().take(6)
        sender.sendMessage(Component.text("items controller=${ItemsCatalogModule.catalogController != null} " +
            "registry=${snapshot?.registryItemIds?.size ?: 0} categories=${snapshot?.categoryCount ?: 0} " +
            "rewards=${ItemsCatalogModule.activeRewardSettings()?.visibleEntryCount ?: 0} " +
            "issues=${snapshot?.issues?.size ?: 0} codes=${issues.joinToString(",").ifEmpty { "none" }}"))
    }

    override fun execute(sender: CommandSender, args: Array<String>) {
        when (args.first().lowercase()) {
            "catalog", "rewards" -> {
                if (args.size != 1) return sender.sendMessage(CommandConfig.usage("/arcitems [rewards]"))
                val tail = if (args.first().equals("rewards", true)) arrayOf("rewards") else emptyArray()
                sender.runOperatorAction(ItemsCatalogSubCommand, tail)
            }
            "give" -> {
                if (sender !is Player) return sender.sendMessage(CommandConfig.playerOnly())
                if (!canGive(sender)) return sender.sendMessage(CommandConfig.noPermission())
                if (args.size != 2) return sender.sendMessage(CommandConfig.usage("/arcitems give <ID>"))
                ItemsCatalogModule.catalogController?.issueById(sender, args[1].lowercase())
            }
            else -> sender.sendMessage(CommandConfig.usage("/arcitems [rewards]"))
        }
    }

    override fun complete(sender: CommandSender, args: Array<String>): List<String> {
        if (sender !is Player || !sender.canRunOperatorAction(ItemsCatalogSubCommand)) return emptyList()
        return when {
            args.size == 1 -> buildList {
                add("catalog")
                if ((ItemsCatalogModule.activeRewardSettings()?.visibleEntryCount ?: 0) > 0) add("rewards")
                if (canGive(sender)) add("give")
            }
            args.size == 2 && args.first().equals("give", true) ->
                ItemsCatalogModule.catalogController?.suggestIds(sender, args.last()).orEmpty()
            else -> emptyList()
        }
    }
}

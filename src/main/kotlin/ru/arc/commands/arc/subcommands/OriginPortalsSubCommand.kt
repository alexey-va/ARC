package ru.arc.commands.arc.subcommands

import org.bukkit.command.CommandSender
import ru.arc.commands.arc.SubCommand
import ru.arc.integrations.origin.originService
import ru.arc.origin.api.ArcOriginCommands.CommandId
import ru.arc.util.TextUtil

object OriginPortalsSubCommand : SubCommand {
    override val configKey = "originportals"
    override val defaultName = "originportals"
    override val defaultPermission = "arc.origin.portals.admin"
    override val permission: String get() = super.permission ?: defaultPermission
    override val defaultDescription = "Настроить порталы Origin"
    override val defaultUsage = "/arc originportals move <survival|mining|vanilla|gallery_exit|furniture_entry|adventure_guild|casino|farm|mine|lumbermill>"
    override val defaultPlayerOnly = true

    override fun isAvailable(): Boolean = originService() != null

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val service = originService()
        if (service == null) {
            sender.sendMessage(TextUtil.mm("<red>Сервисы Origin сейчас недоступны."))
            return true
        }
        return service.execute(CommandId.ORIGIN_PORTALS, sender, args)
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String>? =
        originService()?.tabComplete(CommandId.ORIGIN_PORTALS, sender, args)
}

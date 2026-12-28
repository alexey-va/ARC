package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.backpacks.BackpacksModule
import ru.arc.board.BoardManager
import ru.arc.board.agreements.AgreementActions
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.hasSubcommandAccess
import ru.arc.commands.arc.isLocalConsole
import ru.arc.config.ArcRuntimeProfile
import ru.arc.core.ModuleRegistry
import ru.arc.invsnapshots.SNAPSHOT_VIEW_PERMISSION

internal object AdminSubCommand : SubCommand {
    override val configKey = "admin"
    override val permission = "arc.admin"
    override val playerOnly = false
    override val defaultDescription = "Состояние сервера и команды администратора"

    fun canUse(sender: CommandSender) = sender.isLocalConsole() || sender is Player && sender.isOnline && sender.hasPermission(permission)

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        if (!canUse(sender)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }
        if (args.isNotEmpty()) {
            if (sender.isLocalConsole() && args.first().equals("board-payment", ignoreCase = true)) return ru.arc.board.BoardReconciliation.resolve(sender, args.drop(1))
            sendUsage(sender)
            return true
        }
        val plugin = ARC.instance
        val modules = ModuleRegistry.getRuntimeStatuses()
        val message = when (plugin.runtimeState()) {
            "failed" -> "ошибка запуска"
            "stopped" -> "остановлен"
            "reloading" -> "обновляет настройки"
            "ready" -> if (modules.all { it.ready }) "работает" else "не готовы модули — ${modules.count { !it.ready }}"
            else -> "запускается"
        }
        sender.sendMessage(Component.text("ARC ${plugin.pluginMeta.version} · $message · в игре ${plugin.server.onlinePlayers.size}", NamedTextColor.GOLD))

        fun hint(command: SubCommand, description: String, argument: String = "") {
            if (!sender.hasSubcommandAccess(command) || (command.playerOnly && sender !is Player)) return
            val label = "/arc ${command.name}"
            sender.sendMessage(Component.text(label + argument, NamedTextColor.WHITE)
                .clickEvent(ClickEvent.suggestCommand(if (argument.isEmpty()) label else "$label "))
                .append(Component.text(" — $description", NamedTextColor.GRAY)))
        }
        if (plugin.runtimeProfile == ArcRuntimeProfile.FULL) {
            if (sender is Player && sender.hasPermission(SNAPSHOT_VIEW_PERMISSION)) {
                hint(InvlistSubCommand, "история инвентаря", " <игрок>")
            }
            if (sender is Player) {
                hint(SchedulesSubCommand, "расписание команд")
                if (BackpacksModule.isAvailable()) hint(BackpackSubCommand, "рюкзак и чармы")
                if (BoardManager.isAvailable() && sender.hasPermission("arc.board")) {
                    fun boardLink(path: String, caption: String) {
                        val command = "/arc board $path"
                        sender.sendMessage(Component.text(command, NamedTextColor.WHITE)
                            .clickEvent(ClickEvent.runCommand(command))
                            .append(Component.text(" — $caption", NamedTextColor.GRAY)))
                    }
                    if (AgreementActions.canArbitrate(sender)) boardLink("disputes", "Разобрать споры")
                    if (sender.hasPermission("arc.board.admin")) boardLink("reports", "Разобрать жалобы")
                }
            } else hint(AuditSubCommand, "история операций", " <игрок>")
        }
        hint(ReloadSubCommand, "перечитать настройки ARC")
        return true
    }
}

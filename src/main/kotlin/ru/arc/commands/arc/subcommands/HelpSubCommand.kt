package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.config.ArcRuntimeProfile
import ru.arc.commands.arc.ArcCommand
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.hasSubcommandAccess
import ru.arc.commands.arc.player
import ru.arc.commands.arc.tabComplete
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage

/**
 * /arc help - показывает список всех доступных субкоманд с описаниями.
 *
 * Клик по команде вставляет её в чат.
 */
object HelpSubCommand : SubCommand {

    override val configKey = "help"
    override val defaultName = "help"
    override val defaultPermission = null // Доступно всем
    override val defaultDescription = "Показать справку по командам"
    override val defaultUsage = "/arc help [раздел|команда]"

    internal fun openPage(player: Player, page: HelpCenterPage): Boolean {
        if (!player.hasSubcommandAccess(this)) player.sendMessage(CommandConfig.noPermission())
        else if (!HelpCenterModule.open(player, page)) unavailable(player)
        return true
    }

    private fun unavailable(player: Player) {
        player.sendMessage(Component.text("Справка сейчас недоступна. Попробуйте позже.", NamedTextColor.WHITE))
    }

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val player = sender.player
        if (player != null && ARC.plugin?.runtimeProfile != ArcRuntimeProfile.ISOLATED) {
            val query = args.joinToString(" ").trim()
            val page = if (query.isEmpty()) HelpCenterPage.HELP else HelpCenterPage.from(query)
            val opened = if (page != null) HelpCenterModule.open(player, page) else HelpCenterModule.search(player, query)
            if (!opened) {
                // A handled Bukkit command can still fail to render the builder panel.
                if (page == HelpCenterPage.BUILDER && openBuilderProjects(player)) return true
                unavailable(player)
            }
            return true
        }
        if (args.isNotEmpty()) {
            // Справка по конкретной команде
            showCommandHelp(sender, args[0])
            return true
        }

        // Список всех команд
        showAllCommands(sender)
        return true
    }

    private fun openBuilderProjects(player: Player): Boolean {
        val builder = player.server.getPluginCommand("arcbuilder:builder") ?: return false
        if (builder.plugin.name != "ArcBuilder" || !builder.plugin.isEnabled || !builder.testPermissionSilent(player)) return false
        return builder.execute(player, "builder", arrayOf("projects"))
    }

    private fun showAllCommands(sender: CommandSender) {
        sender.sendMessage(Component.empty())
        sender.sendMessage(
            Component.text("═══ ", NamedTextColor.GOLD)
                .append(Component.text("ARC Команды", NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(" ═══", NamedTextColor.GOLD))
        )
        sender.sendMessage(Component.empty())

        // Получаем все уникальные субкоманды
        val commands = getAvailableCommands(sender)

        commands.sortedBy { it.name }.forEach { cmd ->
            val line = Component.text("  ")
                .append(Component.text("▸ ", NamedTextColor.GOLD))
                .append(
                    Component.text("/arc ${cmd.name}", NamedTextColor.WHITE)
                        .clickEvent(ClickEvent.suggestCommand("/arc ${cmd.name} "))
                        .hoverEvent(
                            HoverEvent.showText(
                                Component.text("Клик для вставки\n", NamedTextColor.GRAY)
                                    .append(Component.text(cmd.usage, NamedTextColor.YELLOW))
                            )
                        )
                )
                .append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                .append(Component.text(cmd.description.ifEmpty { "Нет описания" }, NamedTextColor.GRAY))

            sender.sendMessage(line)
        }

        sender.sendMessage(Component.empty())
        sender.sendMessage(
            Component.text("  Подробнее: ", NamedTextColor.GRAY)
                .append(
                    Component.text("/arc help <команда>", NamedTextColor.YELLOW)
                        .clickEvent(ClickEvent.suggestCommand("/arc help "))
                )
        )
        sender.sendMessage(Component.empty())
    }

    private fun showCommandHelp(sender: CommandSender, commandName: String) {
        val cmd = getAvailableCommands(sender).find {
            it.name.equals(commandName, ignoreCase = true) ||
                it.aliases.any { alias -> alias.equals(commandName, ignoreCase = true) }
        }

        if (cmd == null) {
            sender.sendMessage(CommandConfig.arcUnknownCommand(commandName))
            return
        }

        sender.sendMessage(Component.empty())
        sender.sendMessage(
            Component.text("═══ ", NamedTextColor.GOLD)
                .append(Component.text("/arc ${cmd.name}", NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(" ═══", NamedTextColor.GOLD))
        )
        sender.sendMessage(Component.empty())

        // Описание
        sender.sendMessage(
            Component.text("  Описание: ", NamedTextColor.GRAY)
                .append(Component.text(cmd.description.ifEmpty { "Нет описания" }, NamedTextColor.WHITE))
        )

        // Использование
        sender.sendMessage(
            Component.text("  Синтаксис: ", NamedTextColor.GRAY)
                .append(
                    Component.text(cmd.usage, NamedTextColor.YELLOW)
                        .clickEvent(ClickEvent.suggestCommand(cmd.usage.split(" ").take(3).joinToString(" ") + " "))
                )
        )

        // Право доступа
        val permission = if (cmd === DebugSubCommand) "локальная консоль" else cmd.permission ?: "нет"
        sender.sendMessage(
            Component.text("  Право: ", NamedTextColor.GRAY)
                .append(Component.text(permission, NamedTextColor.AQUA))
        )

        // Алиасы
        if (cmd.aliases.isNotEmpty()) {
            sender.sendMessage(
                Component.text("  Алиасы: ", NamedTextColor.GRAY)
                    .append(Component.text(cmd.aliases.joinToString(", "), NamedTextColor.WHITE))
            )
        }

        // Только для игрока?
        if (cmd.playerOnly) {
            sender.sendMessage(
                Component.text("  ⚠ ", NamedTextColor.YELLOW)
                    .append(Component.text("Только для игроков", NamedTextColor.GRAY))
            )
        }

        sender.sendMessage(Component.empty())
    }

    /**
     * Returns list of commands available to the sender.
     */
    private fun getAvailableCommands(sender: CommandSender): List<SubCommand> {
        if (ARC.plugin?.runtimeProfile != ArcRuntimeProfile.FULL) {
            return ArcCommand.INSTANCE.availableSubcommands(sender)
        }
        return listOf(
            HelpSubCommand,
            DialogDemoSubCommand,
            ReloadSubCommand,
            AdminSubCommand,
            DebugSubCommand,
            BoardSubCommand,
            BaltopSubCommand,
            AuditSubCommand,
            RepoSubCommand,
            EmshopSubCommand,
            JobsboostsSubCommand,
            LoggerSubCommand,
            JoinMessageSubCommand,
            QuitMessageSubCommand,
            RespawnOnRtpSubCommand,
            FirstRtpSubCommand,
            LocationPoolSubCommand,
            HuntSubCommand,
            TreasuresSubCommand,
            TestSubCommand,
            BladeTestSubCommand,
            EliteLootSubCommand,
            StoreSubCommand,
            GiveBoostSubCommand,
            GiveSubCommand,
            PouchSubCommand,
            SoundFollowSubCommand,
            RadioSubCommand,
            SchedulesSubCommand,
        ).filter { it.isAvailable() && sender.hasSubcommandAccess(it) }
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String>? {
        return when (args.size) {
            1 -> (
                listOf("guide", "dungeons-guide", "commands", "travel", "privat", "пилон", "pylon") +
                    getAvailableCommands(sender).map { it.name }
                ).distinct().tabComplete(args[0])
            else -> null
        }
    }
}

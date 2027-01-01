package ru.arc.commands.arc

import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.ARC
import ru.arc.config.ArcRuntimeProfile
import ru.arc.commands.arc.subcommands.AdminSubCommand
import ru.arc.commands.arc.subcommands.DialogDemoSubCommand
import ru.arc.commands.arc.subcommands.DecorInteractionSubCommand
import ru.arc.commands.arc.subcommands.ServerSubCommand
import ru.arc.commands.arc.subcommands.ChargesSubCommand
import ru.arc.commands.arc.subcommands.ClaimBlockSubCommand
import ru.arc.commands.arc.subcommands.UnbindSubCommand
import ru.arc.commands.arc.subcommands.AuditSubCommand
import ru.arc.commands.arc.subcommands.AuctionPedestalSubCommand
import ru.arc.commands.arc.subcommands.BaltopSubCommand
import ru.arc.commands.arc.subcommands.BackpackSubCommand
import ru.arc.commands.arc.subcommands.BlokBankSubCommand
import ru.arc.commands.arc.subcommands.BoardSubCommand
import ru.arc.commands.arc.subcommands.BrewerySubCommand
import ru.arc.commands.arc.subcommands.BuySubCommand
import ru.arc.commands.arc.subcommands.ChatSubCommand
import ru.arc.commands.arc.subcommands.ClassGrantSubCommand
import ru.arc.commands.arc.subcommands.CommandHideSubCommand
import ru.arc.commands.arc.subcommands.ContractsSubCommand
import ru.arc.commands.arc.subcommands.DebugSubCommand
import ru.arc.commands.arc.subcommands.EliteLootSubCommand
import ru.arc.commands.arc.subcommands.EmshopSubCommand
import ru.arc.commands.arc.subcommands.FirstRtpSubCommand
import ru.arc.commands.arc.subcommands.FurnitureSubCommand
import ru.arc.commands.arc.subcommands.GiveBoostSubCommand
import ru.arc.commands.arc.subcommands.GiveSubCommand
import ru.arc.commands.arc.subcommands.GraveSubCommand
import ru.arc.commands.arc.subcommands.HelpSubCommand
import ru.arc.commands.arc.subcommands.HuntSubCommand
import ru.arc.commands.arc.subcommands.MeteorSubCommand
import ru.arc.commands.arc.subcommands.InvestigationSubCommand
import ru.arc.commands.arc.subcommands.InvlistSubCommand
import ru.arc.commands.arc.subcommands.ItemsCatalogSubCommand
import ru.arc.commands.arc.subcommands.JobsboostsSubCommand
import ru.arc.commands.arc.subcommands.JoinMessageSubCommand
import ru.arc.commands.arc.subcommands.LocationPoolSubCommand
import ru.arc.commands.arc.subcommands.LandsSubCommand
import ru.arc.commands.arc.subcommands.NpcChatSubCommand
import ru.arc.commands.arc.subcommands.NpcCycleSubCommand
import ru.arc.commands.arc.subcommands.WorkshopSubCommand
import ru.arc.commands.arc.subcommands.OnboardingSubCommand
import ru.arc.commands.arc.subcommands.OriginPortalsSubCommand
import ru.arc.commands.arc.subcommands.LoggerSubCommand
import ru.arc.commands.arc.subcommands.PouchSubCommand
import ru.arc.commands.arc.subcommands.ProductPathSubCommand
import ru.arc.commands.arc.subcommands.QuitMessageSubCommand
import ru.arc.commands.arc.subcommands.RadioSubCommand
import ru.arc.commands.arc.subcommands.ReloadSubCommand
import ru.arc.commands.arc.subcommands.RepoSubCommand
import ru.arc.commands.arc.subcommands.RespawnOnRtpSubCommand
import ru.arc.commands.arc.subcommands.RestartSubCommand
import ru.arc.commands.arc.subcommands.RtpSubCommand
import ru.arc.commands.arc.subcommands.SchedulesSubCommand
import ru.arc.commands.arc.subcommands.SoundFollowSubCommand
import ru.arc.commands.arc.subcommands.StoreSubCommand
import ru.arc.commands.arc.subcommands.TestSubCommand
import ru.arc.commands.arc.subcommands.TreasuresSubCommand
import ru.arc.travelanchors.GiveTravelAnchorSubCommand
import ru.arc.travelanchors.GiveTravelStaffSubCommand
import ru.arc.travelanchors.TravelAnchorSubCommand
import ru.arc.playertransfer.PlayerTransferSubCommand

/**
 * Main /arc command that routes to subcommands.
 * All subcommand logic is delegated to individual [SubCommand] implementations.
 */
class ArcCommand(private val profile: ArcRuntimeProfile = ArcRuntimeProfile.FULL) :
    CommandExecutor,
    TabCompleter {
    private val subcommands = mutableMapOf<String, SubCommand>()

    // Legacy command is no longer needed - all subcommands are now in Kotlin

    init {
        if (profile == ArcRuntimeProfile.ISOLATED) {
            register(HelpSubCommand, AdminSubCommand, DebugSubCommand, ReloadSubCommand, RestartSubCommand)
        } else {
            // Register all subcommands
            register(
                HelpSubCommand, // Help first for discoverability
                DialogDemoSubCommand,
                BuySubCommand,
                ReloadSubCommand,
                AdminSubCommand,
                DebugSubCommand,
                BoardSubCommand,
                BlokBankSubCommand,
                ChatSubCommand,
                ClassGrantSubCommand(),
                CommandHideSubCommand(),
                ContractsSubCommand,
                InvestigationSubCommand,
                InvlistSubCommand,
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
                OnboardingSubCommand,
                OriginPortalsSubCommand,
                AuctionPedestalSubCommand,
                GraveSubCommand,
                RtpSubCommand,
                LocationPoolSubCommand,
                FurnitureSubCommand,
                BrewerySubCommand,
                HuntSubCommand,
                MeteorSubCommand,
                TreasuresSubCommand,
                ProductPathSubCommand,
                NpcChatSubCommand,
                NpcCycleSubCommand,
                WorkshopSubCommand,
                // New subcommands
                TestSubCommand,
                ru.arc.commands.arc.subcommands.StaffTestSubCommand,
                ru.arc.commands.arc.subcommands.BladeTestSubCommand,
                EliteLootSubCommand,
                StoreSubCommand,
                BackpackSubCommand,
                ItemsCatalogSubCommand,
                LandsSubCommand,
                PlayerTransferSubCommand,
                DecorInteractionSubCommand,
                ServerSubCommand,
                ChargesSubCommand,
                ClaimBlockSubCommand,
                UnbindSubCommand,
                GiveBoostSubCommand,
                GiveSubCommand,
                TravelAnchorSubCommand,
                GiveTravelAnchorSubCommand,
                GiveTravelStaffSubCommand,
                PouchSubCommand,
                SoundFollowSubCommand,
                RadioSubCommand,
                SchedulesSubCommand,
                RestartSubCommand,
            )
        }
    }

    private fun register(vararg commands: SubCommand) {
        for (cmd in commands) {
            subcommands[cmd.name.lowercase()] = cmd
            cmd.aliases.forEach { alias ->
                subcommands[alias.lowercase()] = cmd
            }
        }
    }

    override fun onCommand(
        sender: CommandSender,
        command: Command,
        label: String,
        args: Array<String>,
    ): Boolean {
        if (args.isEmpty()) {
            if (sender is Player && profile == ArcRuntimeProfile.FULL) {
                return HelpSubCommand.openPage(sender, HelpCenterPage.HELP)
            }
            sender.sendMessage(CommandConfig.arcUsage())
            sender.sendMessage(CommandConfig.get("arc.help-hint", "<gray>Справка: <white>/arc help"))
            return true
        }

        val subName = args[0].lowercase()
        val subCommand = subcommands[subName]

        if (subCommand == null || !availableFor(subCommand, args)) {
            sender.sendMessage(CommandConfig.arcUnknownCommand(subName))
            sender.sendMessage(CommandConfig.arcAvailable(getAvailableSubcommandNames(sender).sorted().joinToString(", ")))
            return true
        }

        val subArgs = args.drop(1).toTypedArray()
        val publicFurnitureAction =
            subCommand === FurnitureSubCommand && FurnitureSubCommand.isPublicAction(subArgs)
        // Guide/gallery/recipes are public. The workbench and cleanup require administrative access.
        if (!publicFurnitureAction && !sender.hasSubcommandAccess(subCommand, subArgs)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }

        // Furniture keeps its player-only metadata for the existing radius command;
        // its explicit cleanup-at action performs a stricter local-console check.
        // Check player-only
        if (
            subCommand.playerOnly && sender.player == null &&
            !(subCommand === FurnitureSubCommand && FurnitureSubCommand.allowsConsole(subArgs))
        ) {
            sender.sendMessage(CommandConfig.playerOnly())
            return true
        }

        // Execute subcommand with remaining args
        return subCommand.execute(sender, subArgs)
    }

    /**
     * Returns unique subcommand names (excludes aliases to avoid duplicates).
     */
    private fun getAvailableSubcommandNames(sender: CommandSender): List<String> =
        subcommands.values
            .filter { it.isAvailable() && canComplete(sender, it) && suggestAtRoot(sender, it) }
            .map { it.name }
            .distinct()

    fun availableSubcommands(sender: CommandSender): List<SubCommand> =
        subcommands.values.distinct().filter { it.isAvailable() && sender.hasSubcommandAccess(it) && suggestAtRoot(sender, it) }

    // Keep discovered side stories callable by their own links while the introductory story is private.
    private fun suggestAtRoot(sender: CommandSender, command: SubCommand): Boolean =
        command !== OnboardingSubCommand || OnboardingSubCommand.suggestAtRoot(sender)

    override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        label: String,
        args: Array<String>,
    ): List<String> {
        if (args.isEmpty()) return emptyList()

        // First arg - show subcommand names with smart sorting
        if (args.size == 1) {
            val input = args[0]
            val prefix = input.lowercase()
            val available =
                subcommands.entries
                    .filter {
                        it.key.startsWith(prefix) && canComplete(sender, it.value) && it.value.isAvailable() && suggestAtRoot(sender, it.value) &&
                            (!it.value.playerOnly || sender.player != null ||
                                (it.value === FurnitureSubCommand && sender.isLocalConsole()))
                    }
                    .map { it.key }

            return available.tabComplete(input)
        }

        val subName = args[0].lowercase()

        // Delegate to subcommand
        val subCommand = subcommands[subName]?.takeIf { availableFor(it, args) } ?: return emptyList()

        if (!canComplete(sender, subCommand)) return emptyList()

        val subArgs = args.drop(1).toTypedArray()
        if (subCommand.playerOnly && sender.player == null &&
            !(subCommand === FurnitureSubCommand && sender.isLocalConsole())
        ) return emptyList()
        // Bukkit interprets null as its generic online-player completion.
        return subCommand.tabComplete(sender, subArgs).orEmpty().tabComplete(subArgs.last())
    }

    // A degraded provider can still explain its state. Denied diagnostics must not query it.
    private fun availableFor(command: SubCommand, args: Array<String>): Boolean =
        command === ContractsSubCommand && ContractsSubCommand.operatorAction(args.getOrNull(1)) || command.isAvailable()

    private fun canComplete(sender: CommandSender, subCommand: SubCommand): Boolean =
        sender.hasSubcommandAccess(subCommand) ||
            (sender.player != null && subCommand === FurnitureSubCommand)

    companion object {
        private val fullInstance by lazy { ArcCommand(ArcRuntimeProfile.FULL) }
        private val isolatedInstance by lazy { ArcCommand(ArcRuntimeProfile.ISOLATED) }

        /** One command dispatcher per startup composition. */
        val INSTANCE: ArcCommand
            get() = when (ARC.plugin?.runtimeProfile) {
                ArcRuntimeProfile.ISOLATED -> isolatedInstance
                else -> fullInstance
            }
    }
}

internal fun CommandSender.hasSubcommandAccess(subCommand: SubCommand, args: Array<String>? = null): Boolean =
    when (subCommand) {
        DebugSubCommand -> isLocalConsole()
        AdminSubCommand, MeteorSubCommand -> AdminSubCommand.canUse(this)
        // Browsing the trade menu uses help access. Purchases and item completion still require shop access.
        BuySubCommand -> if (this is Player && args?.isEmpty() == true) hasSubcommandAccess(HelpSubCommand)
            else checkPermission(subCommand.permission)
        else -> checkPermission(subCommand.permission)
    }

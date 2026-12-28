package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import ru.arc.ARC
import ru.arc.backpacks.BackpacksModule
import ru.arc.bschests.PersonalLootModule
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.isLocalConsole
import ru.arc.config.ArcRuntimeProfile
import ru.arc.core.ModuleRegistry
import ru.arc.enchanting.EnchantingModule
import ru.arc.enchanting.advancedLoreStatus
import ru.arc.graves.GravesModule
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.citizens.ArcNpcHologramModule
import ru.arc.landsui.LandsUiModule

internal object DebugSubCommand : SubCommand {
    override val configKey = "debug"
    override val permission: String? = null // Local console identity is mandatory, including on aliases.
    override val playerOnly = false
    override val defaultDescription = "Состояние ARC и зависимостей в локальной консоли"
    override val defaultUsage get() = "/arc $name [modules|storage|items|world|board]"

    private val sections = listOf("modules", "storage", "items", "world", "board")

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> =
        if (sender.isLocalConsole() && args.size == 1) sections else emptyList()

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        if (!sender.isLocalConsole()) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }
        val section = args.firstOrNull()?.lowercase()
        if (section == "board") return ru.arc.board.BoardReconciliation.inspect(sender, args.drop(1))
        if (args.size > 1 || section != null && section !in sections) {
            sendUsage(sender)
            return true
        }
        fun line(text: String) = sender.sendMessage(Component.text(text))
        val plugin = ARC.instance
        val full = plugin.runtimeProfile == ArcRuntimeProfile.FULL
        line("ARC=${plugin.pluginMeta.version} server=${ARC.serverName ?: "unknown"} profile=${plugin.runtimeProfile} " +
            "state=${plugin.runtimeState()} online=${plugin.server.onlinePlayers.size} worlds=${plugin.server.worlds.size}")
        if (section == null || section == "modules") {
            val modules = ModuleRegistry.getRuntimeStatuses()
            val selected = if (section == null) modules.filter { !it.ready || it.failures > 0 } else modules
            val limit = if (section == null) 5 else 100
            line("modules=${modules.size} ready=${modules.count { it.ready }} failures=${modules.sumOf { it.failures }} omitted=${(selected.size - limit).coerceAtLeast(0)}")
            selected.take(limit).forEach {
                line("module=${it.name} ready=${it.ready} failures=${it.failures} initMs=${it.initDurationMs ?: "-"} reloadMs=${it.reloadDurationMs ?: "-"}")
            }
        }
        if (section == null || section == "storage") {
            val services = plugin.sharedServiceSnapshot()
            line(if (services.isEmpty()) "sharedServices=unavailable" else services.entries.joinToString(" ") { "${it.key}=${it.value}" })
            if (full) line(GravesModule.diagnostics())
            if (full) HookRegistry.adaptHook?.let { line(it.diagnostics()) }
        }
        if (!full) {
            if (section == "items" || section == "world") line("$section=unavailable")
            return true
        }
        if (section == null || section == "items") {
            val advancedEnchantments = when (Bukkit.getPluginManager().getPlugin("AdvancedEnchantments")?.isEnabled) {
                true -> "enabled"
                false -> "disabled"
                null -> "absent"
            }
            line("AdvancedEnchantments=$advancedEnchantments · ${advancedLoreStatus()}")
            if (section == "items") {
                line(EnchantingModule.treeBreakDiagnostics())
                line(PersonalLootModule.diagnostics())
                line(HookRegistry.auctionHook?.diagnostics() ?: "auctionRotation=unavailable")
                line(BackpacksModule.diagnostics())
            }
            line(ARC.hookRegistry?.itemPresentationListener?.diagnostics() ?: "inventoryRefresh=off")
        }
        if (section == null || section == "world") {
            line(HookRegistry.ignoreVisibility?.diagnostics() ?: "ignore=off")
            line(LandsUiModule.claimTool?.diagnostics() ?: "claims=off")
            line(HookRegistry.myWorldsHook?.commandStatus() ?: "myWorldsCommands=off")
            val structures = ARC.hookRegistry?.bsListener
            line(structures?.diagnostics() ?: "BetterStructures=off")
            if (section == "world") structures?.queueDiagnostics()?.let(::line)
            line(ArcNpcHologramModule.debugSnapshot()?.let {
                "npcHolograms stacks=${it.stacks} activeLayers=${it.activeLayers} createdLayers=${it.createdLayers} " +
                    "invalidatedLayers=${it.invalidatedLayers} rejectedSpawns=${it.rejectedSpawns}"
            } ?: "npcHolograms=off")
        }
        return true
    }
}

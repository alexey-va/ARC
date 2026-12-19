package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.config.ArcRuntimeProfile
import ru.arc.enchanting.advancedLoreStatus
import ru.arc.landsui.LandsUiModule
import ru.arc.hooks.HookRegistry

internal object DebugSubCommand : SubCommand {
    const val ADMIN_PERMISSION = "arc.admin"
    override val configKey = "debug"
    override val permission = ADMIN_PERMISSION
    override val playerOnly = false
    override val defaultDescription = "Диагностика ARC и обновления лора зачарований"

    override fun isAvailable(): Boolean = (ARC.plugin?.runtimeProfile ?: ArcRuntimeProfile.FULL) == ArcRuntimeProfile.FULL

    fun canUse(sender: CommandSender): Boolean = when (sender) {
        is Player -> sender.hasPermission(ADMIN_PERMISSION)
        is ConsoleCommandSender -> sender !is RemoteConsoleCommandSender
        else -> false
    }

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        if (!canUse(sender)) {
            sender.sendMessage(CommandConfig.noPermission())
            return true
        }
        if (args.isNotEmpty()) {
            sendUsage(sender)
            return true
        }

        val advancedEnchantments = when (Bukkit.getPluginManager().getPlugin("AdvancedEnchantments")?.isEnabled) {
            true -> "enabled"
            false -> "disabled"
            null -> "absent"
        }
        val version = ARC.instance.pluginMeta.version
        val claims = LandsUiModule.claimTool?.let { " · ${it.diagnostics()}" }.orEmpty()
        sender.sendMessage(Component.text("ARC=$version · AdvancedEnchantments=$advancedEnchantments · ${advancedLoreStatus()}$claims"))
        sender.sendMessage(Component.text(HookRegistry.ignoreVisibility?.diagnostics() ?: "ignore=off"))
        HookRegistry.myWorldsHook?.commandStatus()?.let { sender.sendMessage(Component.text(it)) }
        ARC.hookRegistry?.bsListener?.diagnostics()?.let { sender.sendMessage(Component.text(it)) }
        return true
    }
}

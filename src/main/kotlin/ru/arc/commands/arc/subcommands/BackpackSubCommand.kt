package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import ru.arc.backpacks.BackpacksModule
import ru.arc.commands.arc.SubCommand
import ru.arc.gui.ArcMenus

object BackpackSubCommand : SubCommand {
    override val configKey = "backpack"
    override val defaultDescription = "Открыть снаряжение рюкзака"
    override val defaultUsage = "/arc backpack [open]"
    override val defaultPlayerOnly = true

    override fun isAvailable(): Boolean = BackpacksModule.isAvailable()

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val player = requirePlayer(sender) ?: return true
        val opened = when {
            args.isEmpty() -> {
                ArcMenus.beginDialogFlow(player)
                BackpacksModule.openManagement(player)
            }
            args.size == 1 && args[0].equals("open", ignoreCase = true) -> BackpacksModule.openEquipped(player)
            else -> {
                sendUsage(sender)
                return true
            }
        }
        if (!opened) player.sendMessage(Component.text("Здесь нельзя открыть рюкзак.", NamedTextColor.RED))
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> =
        if (args.size == 1 && "open".startsWith(args[0], ignoreCase = true)) listOf("open") else emptyList()
}

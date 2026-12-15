package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.backpacks.BackpacksModule
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.gui.ArcMenus

object BackpackSubCommand : SubCommand {
    const val GIVE_PERMISSION = "arc.backpack.give"

    override val configKey = "backpack"
    override val defaultDescription = "Открыть снаряжение рюкзака"
    override val defaultUsage = "/arc backpack [open]"
    override val defaultPlayerOnly = true

    override fun isAvailable(): Boolean = BackpacksModule.isAvailable()

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val player = requirePlayer(sender) ?: return true
        if (args.firstOrNull().equals("give", ignoreCase = true)) {
            when {
                !player.hasPermission(GIVE_PERMISSION) -> player.sendMessage(CommandConfig.noPermission())
                args.size != 1 -> player.sendMessage(CommandConfig.usage("/arc backpack give"))
                else -> give(player)
            }
            return true
        }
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

    private fun give(player: Player) {
        if (!player.isOnline || player.isDead) return
        val slot = player.inventory.firstEmpty()
        if (slot !in 0..35) {
            player.sendMessage(Component.text("Освободите одну ячейку в инвентаре.", NamedTextColor.RED))
            return
        }
        val backpack = BackpacksModule.activeItems?.starter()
        if (backpack == null) {
            player.sendMessage(Component.text("Рюкзак пока недоступен. Попробуйте позже.", NamedTextColor.RED))
            return
        }
        player.inventory.setItem(slot, backpack)
        player.sendMessage(Component.text("Рюкзак в инвентаре. Возьмите его в руку и нажмите ПКМ.", NamedTextColor.GREEN))
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> {
        val prefix = args.singleOrNull() ?: return emptyList()
        return buildList {
            if ("open".startsWith(prefix, ignoreCase = true)) add("open")
            if ("give".startsWith(prefix, ignoreCase = true) && sender is Player && sender.hasPermission(GIVE_PERMISSION)) add("give")
        }
    }
}

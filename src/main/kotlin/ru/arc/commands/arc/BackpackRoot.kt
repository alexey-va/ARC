package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.backpacks.BackpackCharm
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackKind
import ru.arc.backpacks.BackpackModuleType
import ru.arc.backpacks.BackpackTier
import ru.arc.backpacks.BackpacksModule
import ru.arc.commands.arc.subcommands.BackpackSubCommand.GIVE_PERMISSION
import ru.arc.util.Logging.info

internal object BackpackRoot : OperatorActions {
    override fun allowed(player: Player) = player.hasPermission(GIVE_PERMISSION) || player.hasPermission("arc.admin")

    private fun canGive(sender: CommandSender) =
        sender.isLocalConsole() || sender is Player && sender.isOnline && sender.hasPermission(GIVE_PERMISSION)

    private fun custom(sender: CommandSender) = sender.isLocalConsole() || sender.hasPermission("arc.admin")

    override fun admin(sender: CommandSender) {
        if (!BackpacksModule.isAvailable()) return sender.operatorHeader("Рюкзаки на этом сервере недоступны")
        sender.operatorHeader("Рюкзаки · дизайнов ${BackpackDesign.entries.size} · до ${BackpackTier.entries.last().capacity}")
        if (sender is Player) sender.operatorHint("/backpack", "снаряжение и улучшения")
        if (!canGive(sender)) return
        if (!custom(sender)) return sender.operatorHint("/arcbackpack give", "пустой рюкзак на 9 ячеек")
        val target = if (sender.isLocalConsole()) " <ник>" else ""
        sender.operatorHint("/arcbackpack give mimic 6$target", "рюкзак · выберите дизайн и уровень через Tab")
        sender.operatorHint("/arcbackpack charm step$target", "чарм «Высокий шаг»")
        sender.operatorHint("/arcbackpack module collector$target", "модуль автосбора")
    }

    override fun debug(sender: ConsoleCommandSender) {
        sender.sendMessage(Component.text(BackpacksModule.diagnostics()))
    }

    override fun execute(sender: CommandSender, args: Array<String>) {
        val console = sender.isLocalConsole()
        val end = if (console) args.size - 1 else args.size
        val action = args.firstOrNull()?.lowercase()
        if (!canGive(sender) || !custom(sender) && (action != "give" || end != 1)) {
            return sender.sendMessage(CommandConfig.noPermission())
        }
        val items = BackpacksModule.activeItems ?: return error(sender, "Рюкзаки на этом сервере недоступны.")
        val id = args.getOrNull(1)?.lowercase()
        val build: () -> ItemStack? = when (action) {
            "give" -> {
                // A design such as "mimic" can also be the name of an online player.
                val syntax = if (console) "give <дизайн> <1–6>" else "give [дизайн] [1–6]"
                if (end !in 1..3 || console && end != 3) return usage(sender, syntax)
                val design = if (end == 1) BackpackDesign.BEAR else
                    BackpackDesign.entries.find { it.id == id } ?: return usage(sender, syntax)
                val tier = if (end < 3) BackpackTier.ONE else
                    BackpackTier.entries.find { (it.ordinal + 1).toString() == args[2] }
                        ?: return usage(sender, syntax)
                ({ items.create(BackpackKind(design, tier)) })
            }
            "charm" -> {
                val charm = BackpackCharm.entries.find { it.name.equals(id, true) && end == 2 }
                    ?: return usage(sender, "charm <чарм>")
                charm::item
            }
            "module" -> {
                val module = BackpackModuleType.entries.find { it.name.equals(id, true) && end == 2 }
                    ?: return usage(sender, "module <модуль>")
                module::item
            }
            else -> return admin(sender)
        }
        val target = if (console) sender.server.getPlayerExact(args.last()) else sender as? Player
        if (target == null || !target.isOnline || target.isDead) return error(sender, "Игрок недоступен на этом сервере.")
        val inventory = target.inventory
        val slot = inventory.firstEmpty()
        if (slot !in 0..35) return error(sender, "Нужна свободная ячейка в инвентаре.")
        val item = build() ?: return error(sender, "Эта модель рюкзака недоступна. Выберите другой дизайн.")
        if (!target.isOnline || target.isDead || inventory.getItem(slot)?.type?.isAir == false) {
            return error(sender, "Инвентарь изменился. Повторите команду.")
        }
        inventory.setItem(slot, item)
        info("Backpack equipment granted: player={} action={} console={}", target.uniqueId, args.take(end).joinToString(" "), console)
        val name = item.itemMeta.displayName() ?: Component.text(item.type.name)
        target.sendMessage(Component.text("В инвентаре · ", NamedTextColor.GREEN).append(name))
        if (console) sender.sendMessage(Component.text("Выдано ${target.name} · ").append(name))
    }

    private fun usage(sender: CommandSender, action: String) {
        val target = if (sender.isLocalConsole()) " <ник>" else ""
        error(sender, "/arcbackpack $action$target")
    }

    private fun error(sender: CommandSender, text: String) {
        sender.sendMessage(Component.text(text, NamedTextColor.RED))
    }

    override fun complete(sender: CommandSender, args: Array<String>): List<String> {
        if (args.isEmpty() || !canGive(sender) || !BackpacksModule.isAvailable()) return emptyList()
        if (args.size == 1) return if (custom(sender)) listOf("give", "charm", "module") else listOf("give")
        if (!custom(sender)) return emptyList()
        fun targets() = if (sender.isLocalConsole()) onlinePlayerNames() else emptyList()
        val ids = when (args[0].lowercase()) {
            "give" -> BackpackDesign.entries.map { it.id }
            "charm" -> BackpackCharm.entries.map { it.name.lowercase() }
            "module" -> BackpackModuleType.entries.map { it.name.lowercase() }
            else -> return emptyList()
        }
        val pack = args[0].equals("give", true)
        if (args.size == 2) return ids
        if (args[1].lowercase() !in ids) return emptyList()
        val levels = BackpackTier.entries.map { (it.ordinal + 1).toString() }
        return when {
            args.size == 3 -> if (pack) levels else targets()
            args.size == 4 && pack && args[2] in levels -> targets()
            else -> emptyList()
        }
    }
}

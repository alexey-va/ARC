package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.onlinePlayerNames
import ru.arc.commands.arc.tabComplete
import ru.arc.dungeons.api.ArcDungeonsService.MIN_TEST_BLADE_LEVEL
import ru.arc.dungeons.dungeonService

internal object BladeTestSubCommand : SubCommand {
    override val configKey = "bladetest"
    override val defaultPermission = "arc.test"
    override val defaultDescription = "Выдать пробные клинки с приёмами"
    override val defaultUsage = "/arc bladetest [стиль] [ур.] [ник]"

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val service = dungeonService()
        val maximum = service?.maxTestBladeLevel() ?: 0
        if (service == null || maximum < MIN_TEST_BLADE_LEVEL) {
            sender.sendMessage(CommandConfig.get("bladetest.unavailable", "<red>Пробные клинки сейчас недоступны."))
            return true
        }
        val selection = args.firstOrNull()?.lowercase() ?: "all"
        val styles = service.bladeStyleIds().filter { selection == "all" || selection == it }
        if (styles.isEmpty() || args.size > 3) {
            sendUsage(sender)
            return true
        }

        // Like stafftest, allow a name immediately after the style. Numeric names need an explicit level.
        val second = args.getOrNull(1)
        val nameOnly = args.size == 2 && second != null && second.any { it.isLetter() || it == '_' }
        val level = if (second == null || nameOnly) MIN_TEST_BLADE_LEVEL else second.toIntOrNull()
        if (level == null || level !in MIN_TEST_BLADE_LEVEL..maximum) {
            sender.sendMessage(CommandConfig.get("bladetest.level",
                "<red>Укажите целый уровень от <min> до <max>.",
                TagResolver.resolver(Placeholder.unparsed("min", MIN_TEST_BLADE_LEVEL.toString()),
                    Placeholder.unparsed("max", maximum.toString()))))
            return true
        }
        val name = if (nameOnly) second else args.getOrNull(2)
        val target = if (name != null) getOnlinePlayer(sender, name) else sender as? Player
        if (target == null) {
            if (name == null) sendUsage(sender)
            return true
        }

        val inventory = target.inventory
        val slots = inventory.storageContents.mapIndexedNotNull { slot, item ->
            slot.takeIf { item == null || item.type.isAir }
        }
        val player = Placeholder.unparsed("player", target.name)
        if (slots.size < styles.size) {
            sender.sendMessage(CommandConfig.get("bladetest.space",
                "<yellow>У <player> свободно ячеек — <free>, нужно — <required>.",
                TagResolver.resolver(player, Placeholder.unparsed("free", slots.size.toString()),
                    Placeholder.unparsed("required", styles.size.toString()))))
            return true
        }
        val blades = service.createTestBlades(target, styles, level)
        if (blades.size != styles.size || blades.any { it.type.isAir || it.amount != 1 } ||
            !target.isOnline || slots.take(blades.size).any { inventory.getItem(it)?.type?.isAir == false }) {
            sender.sendMessage(CommandConfig.get("bladetest.failed", "<red>Не удалось подготовить клинки. Ничего не выдано."))
            return true
        }
        blades.forEachIndexed { index, blade -> inventory.setItem(slots[index], blade) }
        val grant = TagResolver.resolver(player, Placeholder.unparsed("count", blades.size.toString()),
            Placeholder.unparsed("level", level.toString()))
        target.sendMessage(CommandConfig.get("bladetest.given",
            "<green>Пробные клинки · <count> шт. · ур. <level>", grant))
        target.sendMessage(CommandConfig.get("bladetest.keys",
            "<aqua>Q <white>приём  <aqua>F <white>парирование  <aqua>ЛКМ <white>ответ по нападавшему"))
        if (sender != target) sender.sendMessage(CommandConfig.get("bladetest.sent",
            "<green>Клинки для <player> · <count> шт. · ур. <level>", grant))
        return true
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> {
        val service = dungeonService() ?: return emptyList()
        val maximum = service.maxTestBladeLevel()
        if (maximum < MIN_TEST_BLADE_LEVEL || args.size !in 1..3) return emptyList()
        val choices = listOf("all") + service.bladeStyleIds()
        if (args.size == 1) return choices.tabComplete(args[0])
        if (args[0].lowercase() !in choices) return emptyList()
        val levels = MIN_TEST_BLADE_LEVEL..maximum
        if (args.size == 3 && args[1].toIntOrNull() !in levels) return emptyList()
        val values = if (args.size == 2) {
            listOf(MIN_TEST_BLADE_LEVEL, 40, 60, 80, 100, maximum).filter { it in levels }.distinct().map { it.toString() } +
                onlinePlayerNames().filterNot { it.all(Char::isDigit) }
        } else onlinePlayerNames()
        return values.tabComplete(args.last())
    }
}

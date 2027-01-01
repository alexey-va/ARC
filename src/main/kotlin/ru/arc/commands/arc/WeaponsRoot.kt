package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.subcommands.BladeTestSubCommand
import ru.arc.commands.arc.subcommands.StaffTestSubCommand
import ru.arc.dungeons.api.ArcDungeonsService.MIN_TEST_BLADE_LEVEL
import ru.arc.dungeons.dungeonService

internal object WeaponsRoot : OperatorActions {
    private val actions = mapOf("blade" to BladeTestSubCommand, "staff" to StaffTestSubCommand)

    override fun allowed(player: Player) =
        player.hasPermission("arc.admin") || actions.values.any { player.canRunOperatorAction(it) }

    override fun admin(sender: CommandSender) {
        val service = dungeonService() ?: return sender.operatorHeader("Оружие · ArcDungeons сейчас недоступен")
        val maximum = service.maxTestBladeLevel()
        val styles = if (maximum >= MIN_TEST_BLADE_LEVEL) service.bladeStyleIds() else emptyList()
        val spells = if (service.staffSpellsReady()) service.staffSpellIds() else emptyList()
        val blades = if (styles.isEmpty()) "клинки недоступны" else "клинков ${styles.size}"
        val staffs = if (spells.isEmpty()) "посохи недоступны" else "посохов ${spells.size}"
        sender.operatorHeader("Пробное оружие · $blades · $staffs")
        val target = if (sender.isLocalConsole()) " <ник>" else ""
        if (styles.isNotEmpty() && sender.canRunOperatorAction(BladeTestSubCommand)) {
            sender.operatorHint("/arcweapons blade all$target", "все клинки · ур. $MIN_TEST_BLADE_LEVEL")
            if ("dragon" in styles && maximum >= 60) {
                sender.operatorHint("/arcweapons blade dragon 60$target", "Нефритовый дракон · стиль и уровень через Tab")
            }
        }
        if (spells.isNotEmpty() && sender.canRunOperatorAction(StaffTestSubCommand)) {
            sender.operatorHint("/arcweapons staff all$target", "все посохи · выберите заклинание через Tab")
        }
    }

    override fun debug(sender: ConsoleCommandSender) {
        val service = dungeonService() ?: return sender.sendMessage(Component.text("weapons=unavailable provider=ArcDungeons"))
        sender.sendMessage(Component.text("weapons=ArcDungeons nativeReady=${service.nativeReady()} " +
            "bladeStyles=${service.bladeStyleIds().size} maxBladeLevel=${service.maxTestBladeLevel()} " +
            "staffSpells=${service.staffSpellIds().size} staffReady=${service.staffSpellsReady()}"))
    }

    override fun execute(sender: CommandSender, args: Array<String>) {
        val command = actions[args.firstOrNull()?.lowercase()] ?: return admin(sender)
        sender.runOperatorAction(command, args.drop(1).toTypedArray())
    }

    fun canUse(sender: CommandSender, command: SubCommand): Boolean {
        val service = dungeonService() ?: return false
        val ready = when (command) {
            BladeTestSubCommand -> service.maxTestBladeLevel() >= MIN_TEST_BLADE_LEVEL
            StaffTestSubCommand -> service.staffSpellsReady()
            else -> false
        }
        return ready && sender.canRunOperatorAction(command)
    }

    override fun complete(sender: CommandSender, args: Array<String>): List<String> {
        if (args.isEmpty()) return emptyList()
        fun ready(command: SubCommand) = canUse(sender, command)
        if (args.size == 1) return actions.filterValues(::ready).keys.toList()
        val command = actions[args.first().lowercase()]?.takeIf(::ready) ?: return emptyList()
        return command.tabComplete(sender, args.drop(1).toTypedArray()).orEmpty()
    }
}

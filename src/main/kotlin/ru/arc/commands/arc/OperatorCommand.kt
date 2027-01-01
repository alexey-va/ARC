package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import ru.arc.ARC

internal interface OperatorActions {
    fun allowed(player: Player): Boolean
    fun canAdmin(player: Player): Boolean = true
    fun open(sender: CommandSender) = admin(sender)
    fun admin(sender: CommandSender)
    fun debug(sender: ConsoleCommandSender)
    fun execute(sender: CommandSender, args: Array<String>)
    fun complete(sender: CommandSender, args: Array<String>): List<String>
}

/** Bare actions and the optional admin prefix share permissions and completion. */
internal class OperatorCommand(private val actions: OperatorActions) : TabExecutor {
    private fun allowed(sender: CommandSender) =
        sender.isLocalConsole() || sender is Player && sender.isOnline && actions.allowed(sender)

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val nested = args.firstOrNull().equals("admin", true)
        val tail = if (nested) args.drop(1).toTypedArray() else args
        when {
            tail.firstOrNull().equals("debug", true) -> {
                if (!sender.isLocalConsole()) sender.sendMessage(CommandConfig.noPermission())
                else if (tail.size != 1) sender.sendMessage(CommandConfig.usage("/${command.name} debug"))
                else {
                    val plugin = ARC.instance
                    sender.sendMessage(Component.text("ARC=${plugin.pluginMeta.version} state=${plugin.runtimeState()}"))
                    actions.debug(sender as ConsoleCommandSender)
                }
            }
            !allowed(sender) || nested && sender is Player && !actions.canAdmin(sender) ->
                sender.sendMessage(CommandConfig.noPermission())
            args.isEmpty() -> actions.open(sender)
            tail.isEmpty() -> actions.admin(sender)
            else -> actions.execute(sender, tail)
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, label: String, args: Array<String>): List<String> {
        if (args.isEmpty()) return emptyList()
        val nested = args.size > 1 && args[0].equals("admin", true)
        val tail = if (nested) args.drop(1).toTypedArray() else args
        if (tail.first().equals("debug", true) && (!sender.isLocalConsole() || tail.size > 1)) return emptyList()
        if (!allowed(sender)) return emptyList()
        val admin = sender !is Player || actions.canAdmin(sender)
        if (nested && !admin) return emptyList()
        return buildList {
            if (tail.size == 1) {
                if (!nested && admin) add("admin")
                if (sender.isLocalConsole()) add("debug")
            }
            addAll(actions.complete(sender, tail))
        }.tabComplete(tail.last())
    }
}

/** Apply the same configured action gates as /arc, including the sender and the owning module. */
internal fun CommandSender.canRunOperatorAction(command: SubCommand): Boolean =
    (isLocalConsole() || this is Player && isOnline) && hasSubcommandAccess(command) &&
        (!command.playerOnly || this is Player) && command.isAvailable()

internal fun CommandSender.runOperatorAction(command: SubCommand, args: Array<String>) {
    when {
        !(isLocalConsole() || this is Player && isOnline) || !hasSubcommandAccess(command, args) ->
            sendMessage(CommandConfig.noPermission())
        command.playerOnly && this !is Player -> sendMessage(CommandConfig.playerOnly())
        !command.isAvailable() -> operatorHeader("Здесь это действие сейчас недоступно.")
        else -> command.execute(this, args)
    }
}

internal fun CommandSender.operatorHeader(title: String) = sendMessage(Component.text(title, NamedTextColor.GOLD))

internal fun CommandSender.operatorHint(command: String, description: String) {
    sendMessage(Component.text(command, NamedTextColor.WHITE)
        .clickEvent(ClickEvent.suggestCommand(command.substringBefore('<')))
        .append(Component.text(" — $description", NamedTextColor.GRAY)))
}

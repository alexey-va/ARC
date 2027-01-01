package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.ai.GPTManager
import ru.arc.commands.arc.subcommands.NpcChatSubCommand
import ru.arc.commands.arc.subcommands.NpcCycleSubCommand
import ru.arc.hooks.HookRegistry

internal object NpcRoot : OperatorActions {
    private val actions = mapOf("cycle" to NpcCycleSubCommand, "chat" to NpcChatSubCommand)

    override fun allowed(player: Player) = player.hasPermission("arc.admin")

    fun canCycle(player: Player) = allowed(player) && ARC.plugin != null &&
        NpcCycleSubCommand.isAvailable() && player.canRunOperatorAction(NpcCycleSubCommand)

    fun canChat(player: Player) = allowed(player) && ARC.plugin != null && HookRegistry.citizensHook != null &&
        GPTManager.isRunning() && player.world.name == NpcChatSubCommand.ORIGIN_WORLD &&
        player.canRunOperatorAction(NpcChatSubCommand)

    private fun canStop(player: Player) =
        GPTManager.getConversations(player).isNotEmpty() && player.canRunOperatorAction(NpcChatSubCommand)

    override fun admin(sender: CommandSender) {
        val cycles = sender.canRunOperatorAction(NpcCycleSubCommand)
        sender.operatorHeader(if (cycles) "NPC · циклы Origin доступны" else "NPC · циклы Origin недоступны")
        if (cycles) {
            sender.operatorHint("/arcnpc cycle list", "посмотреть сцены и циклы")
            sender.operatorHint("/arcnpc cycle status", "проверить состояние циклов")
            sender.operatorHint("/arcnpc cycle <сцена> <цикл>", "запустить цикл")
        }
        if (sender is Player && canChat(sender)) {
            sender.operatorHint("/arcnpc chat start <роль>", "подойдите к жителю в Origin и выберите роль через Tab")
        }
        if (sender is Player && canStop(sender)) {
            sender.operatorHint("/arcnpc chat stop all", "завершить текущие разговоры")
        }
    }

    override fun debug(sender: ConsoleCommandSender) {
        sender.sendMessage(Component.text(
            "npc originProvider=${NpcCycleSubCommand.isAvailable()} citizens=${HookRegistry.citizensHook != null} " +
                "chatRunning=${GPTManager.isRunning()} chatExecutor=${GPTManager.hasActiveExecutor()}",
        ))
    }

    override fun execute(sender: CommandSender, args: Array<String>) {
        val command = actions[args.first().lowercase()] ?: return admin(sender)
        sender.runOperatorAction(command, args.drop(1).toTypedArray())
    }

    override fun complete(sender: CommandSender, args: Array<String>): List<String> {
        if (args.isEmpty()) return emptyList()
        val start = sender is Player && canChat(sender)
        val available = actions.filterValues { command ->
            when (command) {
                NpcChatSubCommand -> start || sender is Player && canStop(sender)
                else -> sender.canRunOperatorAction(command)
            }
        }
        if (args.size == 1) return available.keys.toList()
        val command = available[args.first().lowercase()] ?: return emptyList()
        if (command === NpcChatSubCommand && !start) {
            if (args.size == 2) return listOf("stop")
            if (!args[1].equals("stop", true)) return emptyList()
        }
        return command.tabComplete(sender, args.drop(1).toTypedArray()).orEmpty()
    }
}

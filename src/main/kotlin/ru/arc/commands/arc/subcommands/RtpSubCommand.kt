package ru.arc.commands.arc.subcommands

import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.tabComplete
import ru.arc.rtp.BackendRtpRequest
import ru.arc.rtp.NetworkRtpMode
import ru.arc.rtp.RtpWorldBinding
import ru.arc.rtp.currentRtpWorlds
import ru.arc.util.TextUtil

internal class RtpCommandHandler(
    private val send: (Player, BackendRtpRequest) -> Unit,
    private val reject: (CommandSender) -> Unit,
    private val worlds: () -> RtpWorldBinding = ::currentRtpWorlds,
) {
    fun execute(
        sender: CommandSender,
        args: Array<String>,
    ): Boolean {
        val player =
            sender as? Player
                ?: run {
                    reject(sender)
                    return true
                }
        val onlyIfFirstCount = args.count { it.equals(ONLY_IF_FIRST_FLAG, ignoreCase = true) }
        val worldArgs = args.filterNot { it.equals(ONLY_IF_FIRST_FLAG, ignoreCase = true) }
        if (onlyIfFirstCount > 1 || worldArgs.size > 1) {
            reject(sender)
            return true
        }
        val binding = worlds()
        val worldName = worldArgs.singleOrNull()?.trim()?.lowercase() ?: binding.defaultSelector
        if (worldName == null || worldName !in binding.destinations) {
            reject(sender)
            return true
        }
        val mode =
            if (onlyIfFirstCount == 1) {
                NetworkRtpMode.FIRST_ENTRY
            } else {
                NetworkRtpMode.REGULAR
            }
        send(player, BackendRtpRequest.create(player.uniqueId, worldName, mode))
        return true
    }

    fun tabComplete(args: Array<String>): List<String>? {
        val selectors = worlds().destinations.keys.toList()
        if (selectors.isEmpty()) return emptyList()
        return when (args.size) {
            1 -> (selectors + ONLY_IF_FIRST_FLAG).tabComplete(args[0])
            2 ->
                if (args[0].equals(ONLY_IF_FIRST_FLAG, ignoreCase = true)) {
                    selectors.tabComplete(args[1])
                } else if (args[0].lowercase() in selectors) {
                    listOf(ONLY_IF_FIRST_FLAG).tabComplete(args[1])
                } else emptyList()
            else -> null
        }
    }
}

object RtpSubCommand : SubCommand {
    override val configKey = "rtp"
    override val defaultName = "rtp"
    override val defaultDescription = "Запустить сетевой RTP"
    override val defaultUsage: String
        get() = "/arc rtp [${currentRtpWorlds().destinations.keys.reversed().joinToString("|")}] [$ONLY_IF_FIRST_FLAG]"
    override val defaultPlayerOnly = true

    private val handler =
        RtpCommandHandler(
            send = { player, request ->
                ARC.pluginMessenger?.sendBackendRtpRequest(player, request)
                    ?: player.sendMessage(TextUtil.mm("<red>Сетевой RTP временно недоступен."))
            },
            reject = { sender -> sendUsage(sender) },
        )

    override fun execute(
        sender: CommandSender,
        args: Array<String>,
    ): Boolean = handler.execute(sender, args)

    override fun tabComplete(
        sender: CommandSender,
        args: Array<String>,
    ): List<String>? = handler.tabComplete(args)
}

private const val ONLY_IF_FIRST_FLAG = "--only-if-first"

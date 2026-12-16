package ru.arc.integrations.origin

import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.network.NetworkPlayerName
import ru.arc.origin.api.ArcOriginPilloryAudience
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.util.TextUtils
import ru.arc.xaction.XCondition
import ru.arc.xserver.XActionManager
import ru.arc.xserver.XMessage

internal class OriginPilloryAudience(
    private val publish: (XMessage) -> Unit = XActionManager::publish,
) : ArcOriginPilloryAudience {
    override fun announce(player: Player) {
        if (ARC.serverName != "spawn") return
        val name = NetworkPlayerName.parseOrNull(player.name)?.value ?: return
        val message = XMessage(
            type = XMessage.Type.CHAT,
            serializedMessage = invitation(name),
            serializationType = XMessage.SerializationType.MINI_MESSAGE,
            conditions = listOf(XCondition.ofPermission("arc.chat.notify")),
            announceData = XMessage.AnnounceData(targetServers = setOf("spawn", "survival")),
        )
        if (name.startsWith("CodexQA_", ignoreCase = true)) message.deliverTo(player)
        else publish(message)
    }

    private fun invitation(name: String): String {
        // Match modules/announce.yml: a 25 px tomato anchored on row three, text at x = 31.
        fun gap(pixels: Int) = TextUtils.plain(DialogTextLayout.spacing.padding(pixels))
        fun link(text: String) =
            """<click:run_command:"/spawn"><hover:show_text:"Нажми, чтобы попасть на спавн.">$text</hover></click>"""
        val indent = gap(31)
        val tomato = "${gap(1)}<white>\uE539</white>${gap(5)}"
        return "<newline>$indent" + link("<#F28E85>На спавне наказан $name!</#F28E85>") +
            "<newline>$indent" + link("<#E8DFD2>Приходи закидать его тухлыми помидорами!</#E8DFD2>") +
            "<newline>$tomato" + link("<#E8DFD2>На спавн — </#E8DFD2><#FFB2A8>/spawn</#FFB2A8>") +
            "<newline>"
    }
}

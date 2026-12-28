package ru.arc.chat

import io.papermc.paper.event.player.AsyncChatEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import ru.arc.core.sync
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** ProxyARC forwards the same absolute deadline on reconnect and backend transfers. */
internal class FirstJoinChatDelay(
    private val isPublicChat: (Player, Component) -> Boolean = { _, _ -> true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private companion object {
        // Allow five seconds of clock skew between the proxy and Paper.
        const val MAX_FORWARD_WINDOW_MS = 180_000L + 5_000L
    }

    private val deadlines = ConcurrentHashMap<UUID, Long>()

    // Snapshot once on the main thread, before later skin changes can replace the profile.
    fun join(player: Player) {
        val deadline = player.playerProfile.properties.singleOrNull { it.name == "arc_chat_until" }?.value?.toLongOrNull()
        val timestamp = now()
        if (deadline != null && deadline > timestamp && deadline <= timestamp + MAX_FORWARD_WINDOW_MS) {
            deadlines[player.uniqueId] = deadline
        } else {
            deadlines.remove(player.uniqueId)
        }
    }

    fun quit(player: Player) {
        deadlines.remove(player.uniqueId)
    }

    fun reject(event: AsyncChatEvent): Boolean {
        val player = event.player
        val deadline = deadlines[player.uniqueId] ?: return false
        val remaining = deadline - now()
        if (remaining <= 0) {
            deadlines.remove(player.uniqueId, deadline)
            return false
        }
        if (!isPublicChat(player, event.message())) return false

        event.isCancelled = true
        val seconds = (remaining + 999) / 1000
        val time = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        sync {
            if (player.isOnline) {
                player.sendMessage(
                    Component.text("Писать в чат можно через ", NamedTextColor.GRAY)
                        .append(Component.text(time, NamedTextColor.YELLOW)),
                )
            }
        }
        return true
    }
}

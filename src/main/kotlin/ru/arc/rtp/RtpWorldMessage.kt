package ru.arc.rtp

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.TextColor

internal fun rtpWorldMessage(commands: List<String>, reason: String = "В этом мире RTP запрещён."): Component {
    val message = Component.text()
        .append(Component.text(reason, TextColor.color(0xFF9787)))
    val linkColor = TextColor.color(0x9DDCF5)
    for (world in commands) {
        val command = "/ртп $world"
        message.appendNewline().append(Component.text("  "))
            .append(Component.text(command, linkColor).clickEvent(ClickEvent.runCommand(command)))
    }
    return message.build()
}

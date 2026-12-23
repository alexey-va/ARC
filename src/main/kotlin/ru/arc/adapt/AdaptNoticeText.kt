package ru.arc.adapt

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration

internal fun adaptPoints(points: Int): String {
    val noun = when {
        points % 100 in 11..14 -> "очков"
        points % 10 == 1 -> "очко"
        points % 10 in 2..4 -> "очка"
        else -> "очков"
    }
    return "$points $noun"
}

internal fun adaptNoticeText(points: Int): Component {
    require(points > 0)
    val gold = TextColor.color(0xF4D87A)
    return Component.text("✦ ", gold).decoration(TextDecoration.ITALIC, false)
        .append(Component.text("Вы получили ", TextColor.color(0xE6FFF3)))
        .append(Component.text("${adaptPoints(points)} навыков! "))
        .append(Component.text("[Распределить]", TextColor.color(0x90DFC8))
            .hoverEvent(Component.text("Открыть /skills и посмотреть стоимость способностей."))
            .clickEvent(ClickEvent.runCommand("/skills")))
}

package ru.arc.itemcatalog

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor

/** Vanilla anchors chest titles at (8,6). Paint the 176×126 workshop, then return to x=8. */
internal object WorkshopBookTitle {
    private val cover = Component.text("\uE110\uE111\uE112", NamedTextColor.WHITE)
        .font(Key.key("arc:workshop")).shadowColor(ShadowColor.none())

    fun render(heading: String, level: Int, creative: Boolean = false): Component = Component.empty()
        .append(cover)
        .append(Component.text(heading, TextColor.color(0xFFF1CD)))
        .append(Component.text(" · ", TextColor.color(0xC19B72)))
        .append(Component.text(if (creative) "Креатив" else "Ур. $level", TextColor.color(0x9DE4D9)))
}

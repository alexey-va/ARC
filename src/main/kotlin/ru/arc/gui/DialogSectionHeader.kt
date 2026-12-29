package ru.arc.gui

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.Glyph
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton

/** One heading painted across two native grid cells. Width is the size of one button. */
internal object DialogSectionHeader {
    const val GAP = 2

    fun buttons(
        theme: DialogDecoration?, width: Int, id: String, title: Component, hint: Component,
        expanded: Boolean, highlighted: Boolean, icon: Int, toggle: () -> Unit,
    ): List<PaperDialogButton> {
        val labels = headerLabels(theme, width, title, expanded, highlighted, icon) ?: (title to hint)
        return listOf(
            PaperDialogButton(PaperDialogActionId.of(id), labels.first.bounded(), hint, width) { toggle() },
            PaperDialogButton(PaperDialogActionId.of("${id}_right"), labels.second.bounded(), hint, width) { toggle() },
        )
    }

    fun decorations(
        theme: DialogDecoration?, width: Int, id: String, title: Component, highlighted: Boolean, icon: Int,
    ): List<PaperDialogButton> {
        val labels = headerLabels(theme, width, title, null, highlighted, icon) ?: (title to Component.empty())
        return listOf(
            PaperDialogButton.decoration(PaperDialogActionId.of(id), labels.first.bounded(), width),
            PaperDialogButton.decoration(PaperDialogActionId.of("${id}_right"), labels.second.bounded(), width),
        )
    }

    // Long rules alternate ink and spacers. Preserve the final advance across the 64-child wire limit.
    private fun Component.bounded(): Component {
        if (children().size <= 64) return this
        return children(children().chunked(32).map { Component.empty().children(it) })
    }

    private fun headerLabels(
        theme: DialogDecoration?, width: Int, title: Component, expanded: Boolean?, highlighted: Boolean, icon: Int,
    ): Pair<Component, Component>? {
        if (theme == null) return null
        val length = DialogTextLayout.naturalWidth(title) ?: return null
        val totalWidth = 2 * width + GAP
        val inner = width - 4
        // Keep the original Lands limit and leave the icon and arrow clear on compact grids.
        if (length !in 1..minOf(260, totalWidth - 4 - 2 * 41)) return null
        val base = if (highlighted) 0xF9000 else 0xF9018
        val fill = Glyph(base + 1, 17)
        val ink = TextColor.color(if (highlighted) 0x81C5A3 else 0x75B5D9)
        val line = Component.text("─", ink)
        // The native line advances 9px but has only 8px of ink.
        fun DialogDecoration.Row.rule(start: Int, end: Int) {
            for (x in start until end step 8) at(minOf(x, end - 8), line, 9)
        }
        val arrow = Component.text(if (expanded == true) "⌵" else "▶", TextColor.color(if (highlighted) 0xB6F5C8 else 0xA6E5FE))
            .decoration(TextDecoration.BOLD, expanded == true)
        val arrowWidth = if (expanded == true) 9 else 7
        val left = (totalWidth - 4 - length) / 2
        val right = left - width - GAP
        // Meet halfway across the 2px gutter. Draw the title once, after both background halves.
        return theme.buttonLabel(width) {
            at(-1, Glyph(base, 16))
            tile(14, inner + 3, fill)
            placeDialogIcon(icon, width)
            rule(31, left - 10)
        } to theme.buttonLabel(width) {
            tile(-3, inner - 14, fill)
            at(inner - 14, Glyph(base + 3, 15))
            at(right, title, length)
            rule(right + length + 10, inner - 31)
            if (expanded != null) at(inner - 15 - arrowWidth / 2, arrow, arrowWidth)
            else placeDialogIcon(icon, width, right = true)
        }
    }
}

internal fun DialogDecoration.Row.placeDialogIcon(point: Int, width: Int, right: Boolean = false) {
    val inner = width - 4
    if (buttonIcon(point, if (right) width else null)) return
    if (point < 0x100000) return at(if (right) inner - 22 else 11, Glyph(point, 11))
    val field = Component.text(Character.toString(point), NamedTextColor.WHITE)
        .font(Key.key("arc:dialog_field_icons"))
    val advance = DialogTextLayout.naturalWidth(field) ?: 9
    at(if (right) inner - 11 - advance else 11, field, advance)
}

package ru.arc.landsui

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.Glyph
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton

/** Paper uses one flat grid. Each header spans two neighbouring cells with the same action. */
internal class LandsHomeLayout(private val theme: DialogDecoration?) {
    private val cells = mutableListOf<PaperDialogButton>()

    fun buttons(): List<PaperDialogButton> = cells

    fun heading(id: String, title: Component, hint: Component, expanded: Boolean, toggle: () -> Unit) {
        val lands = id == "settlements"
        val labels = headerLabels(lands, title, expanded) ?: (title to hint)
        cells += PaperDialogButton(PaperDialogActionId.of(id), labels.first.bounded(), hint, WIDTH) { toggle() }
        cells += PaperDialogButton(PaperDialogActionId.of("${id}_right"), labels.second.bounded(), hint, WIDTH) { toggle() }
    }

    // Long rules alternate ink and spacers. Preserve the final advance across the 64-child wire limit.
    private fun Component.bounded(): Component {
        if (children().size <= 64) return this
        return children(children().chunked(32).map { Component.empty().children(it) })
    }

    fun section(id: String, title: Component, highlighted: Boolean = false) {
        finishSection(id)
        val labels = headerLabels(highlighted, title, null) ?: (title to Component.empty())
        cells += PaperDialogButton.decoration(PaperDialogActionId.of(id), labels.first.bounded(), WIDTH)
        cells += PaperDialogButton.decoration(PaperDialogActionId.of("${id}_right"), labels.second.bounded(), WIDTH)
    }

    fun add(button: PaperDialogButton) {
        cells += button.copy(width = WIDTH)
    }

    private fun headerLabels(lands: Boolean, title: Component, expanded: Boolean?): Pair<Component, Component>? {
        if (theme == null) return null
        val length = DialogTextLayout.naturalWidth(title) ?: return null
        if (length !in 1..260) return null
        val base = if (lands) 0xF9000 else 0xF9018
        val fill = Glyph(base + 1, 17)
        val ink = TextColor.color(if (lands) 0x81C5A3 else 0x75B5D9)
        val line = Component.text("─", ink)
        // The native line advances 9px but has only 8px of ink.
        fun DialogDecoration.Row.rule(start: Int, end: Int) {
            for (x in start until end step 8) at(minOf(x, end - 8), line, 9)
        }
        val arrow = Component.text(if (expanded == true) "⌵" else "▶", TextColor.color(if (lands) 0xB6F5C8 else 0xA6E5FE))
            .decoration(TextDecoration.BOLD, expanded == true)
        val arrowWidth = if (expanded == true) 9 else 7
        val left = (TOTAL_WIDTH - 4 - length) / 2
        val right = left - WIDTH - GAP
        // Meet halfway across the 2px gutter. Draw the title once, after both background halves.
        return theme.buttonLabel(WIDTH) {
            at(-1, Glyph(base, 16))
            tile(14, INNER + 3, fill)
            placeIcon(if (lands) 0x10A003 else 0xF9069)
            rule(31, left - 10)
        } to theme.buttonLabel(WIDTH) {
            tile(-3, INNER - 14, fill)
            at(INNER - 14, Glyph(base + 3, 15))
            at(right, title, length)
            rule(right + length + 10, INNER - 31)
            if (expanded != null) at(INNER - 15 - arrowWidth / 2, arrow, arrowWidth)
            else placeIcon(if (lands) 0x10A003 else 0xF9069, right = true)
        }
    }

    fun settlement(button: PaperDialogButton, name: String, owner: String, selected: Boolean) {
        val label = Component.text(name, if (selected) TextColor.color(0xA9F6A2) else NamedTextColor.WHITE)
        val by = Component.text(owner, TextColor.color(0xE8DFD2))
        val length = DialogTextLayout.naturalWidth(label)
        val ownerWidth = DialogTextLayout.naturalWidth(by)
        // Full names also live in the tooltip. Never let a long name run into the owner or arrow.
        val face = if (theme == null) button.label else if (length == null || length > ARROW_X - TEXT_X - 4) {
            if (selected) check.append(Component.space()).append(label) else label
        } else theme.buttonLabel(WIDTH) {
            if (selected) at(12, check, 7)
            at(TEXT_X, label, length)
            if (ownerWidth != null && TEXT_X + length + 8 <= INNER - TEXT_X - ownerWidth) {
                at(INNER - TEXT_X - ownerWidth, by, ownerWidth)
            }
            at(ARROW_X, arrow, 4)
        }
        cells += button.copy(width = WIDTH, label = face)
    }

    fun action(button: PaperDialogButton, icon: Int) {
        cells += decorated(button, icon)
    }

    fun decorated(button: PaperDialogButton, icon: Int, accent: Boolean = false): PaperDialogButton {
        val caption = button.label.replaceText { it.match(" ?›$").replacement(Component.empty()).once() }
        val length = DialogTextLayout.naturalWidth(caption)
        val textX = DialogDecoration.BUTTON_TEXT_X
        val face = if (theme == null || length == null) button.label
        else if (accent) {
            val frame = DialogDecoration.ButtonFrame(Glyph(0xF9000, 16), Glyph(0xF9001, 17), Glyph(0xF9003, 15))
            theme.iconButtonLabel(caption, WIDTH, icon, frame)
                ?: theme.buttonLabel(caption, WIDTH, frame, Glyph(icon, 11))
        } else if (length > ARROW_X - textX - 4) button.label
        else theme.buttonLabel(WIDTH) {
            placeIcon(icon)
            at(textX, caption, length)
            if (button.id.value != "claim_get") at(ARROW_X, arrow, 4)
        }
        return button.copy(width = WIDTH, label = face)
    }

    fun finishSection(id: String) {
        if (cells.size % 2 == 0) return
        val label = theme?.buttonLabel(WIDTH) { at(-2, Glyph(0xF9090, WIDTH + 1)) }
            ?.shadowColor(ShadowColor.none()) ?: Component.empty()
        cells += PaperDialogButton.decoration(PaperDialogActionId.of("fill_$id"), label, WIDTH)
    }

    private fun DialogDecoration.Row.placeIcon(point: Int, right: Boolean = false) {
        if (buttonIcon(point, if (right) WIDTH else null)) return
        if (point < 0x100000) return at(if (right) INNER - 22 else 11, Glyph(point, 11))
        val field = Component.text(Character.toString(point), NamedTextColor.WHITE)
            .font(Key.key("arc:dialog_field_icons"))
        val advance = DialogTextLayout.naturalWidth(field) ?: 9
        at(if (right) INNER - 11 - advance else 11, field, advance)
    }

    companion object {
        const val WIDTH = 202
        private const val GAP = 2
        const val TOTAL_WIDTH = 2 * WIDTH + GAP
        private const val INNER = WIDTH - 4
        private const val TEXT_X = 29
        private const val ARROW_X = INNER - 16
        private val arrow = Component.text("›", NamedTextColor.WHITE)
        private val check = Component.text("✔", TextColor.color(0x9BD48D))
    }
}

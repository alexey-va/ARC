package ru.arc.landsui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import ru.arc.gui.DialogSectionHeader
import ru.arc.gui.DialogVillageFiller
import ru.arc.gui.placeDialogIcon
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.Glyph
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogButton

/** Paper uses one flat grid. Each header spans two neighbouring cells with the same action. */
internal class LandsHomeLayout(private val theme: DialogDecoration?) {
    private val cells = mutableListOf<PaperDialogButton>()

    fun buttons(): List<PaperDialogButton> = cells

    fun heading(id: String, title: Component, hint: Component, expanded: Boolean, toggle: () -> Unit) {
        val highlighted = id == "settlements"
        cells += DialogSectionHeader.buttons(theme, WIDTH, id, title, hint, expanded, highlighted, headerIcon(highlighted), toggle)
    }

    fun section(id: String, title: Component, highlighted: Boolean = false) {
        finishSection(id)
        cells += DialogSectionHeader.decorations(theme, WIDTH, id, title, highlighted, headerIcon(highlighted))
    }

    private fun headerIcon(highlighted: Boolean) = if (highlighted) 0x10A003 else 0xF9069

    fun add(button: PaperDialogButton) {
        cells += button.copy(width = WIDTH)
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
            placeDialogIcon(icon, WIDTH)
            at(textX, caption, length)
            if (button.id.value != "claim_get") at(ARROW_X, arrow, 4)
        }
        return button.copy(width = WIDTH, label = face)
    }

    fun finishSection(id: String) {
        if (cells.size % 2 == 0) return
        cells += DialogVillageFiller.button(theme, "fill_$id")
    }

    companion object {
        const val WIDTH = DialogVillageFiller.WIDTH
        const val TOTAL_WIDTH = 2 * WIDTH + DialogSectionHeader.GAP
        private const val INNER = WIDTH - 4
        private const val TEXT_X = 29
        private const val ARROW_X = INNER - 16
        private val arrow = Component.text("›", NamedTextColor.WHITE)
        private val check = Component.text("✔", TextColor.color(0x9BD48D))
    }
}

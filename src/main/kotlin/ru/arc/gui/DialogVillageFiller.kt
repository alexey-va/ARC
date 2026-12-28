package ru.arc.gui

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.Glyph
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton

/** Both sizes use /privat's village.png. Never scale the surrounding grid beyond the viewport. */
internal object DialogVillageFiller {
    const val WIDTH = 202
    const val COMPACT = 143
    const val HALF = (WIDTH - 2) / 2

    private val bottom = Component.text(Character.toString(0xF2003), NamedTextColor.BLACK).font(Key.key("arc:pylon"))
    private val matte = Component.text(Character.toString(0xF5015), NamedTextColor.BLACK).font(Key.key("arc:skills"))

    private fun landscape(theme: DialogDecoration?, width: Int) = theme?.buttonLabel(width) {
        // Cover the native hover line below the bitmap. Only the landscape is visible on the black base.
        if (width == COMPACT) {
            at(-2, bottom, 87)
            at(55, bottom, 87)
            at(-2, matte, 142)
            at(0, matte, 142)
            at(-1, Glyph(0xF9091, 142))
        } else {
            // Like the Lands heading, span two empty cells by painting once on the final widget.
            val x = width - WIDTH - 2
            at(x, bottom, 87)
            at(x + 58, bottom, 87)
            at(x + 116, bottom, 87)
            at(x, Glyph(0xF9090, WIDTH + 1))
        }
    }?.shadowColor(ShadowColor.none()) ?: Component.empty()

    fun button(theme: DialogDecoration?, id: String) =
        PaperDialogButton.decoration(PaperDialogActionId.of(id), landscape(theme, WIDTH), WIDTH)

    fun compact(theme: DialogDecoration?, id: String) =
        PaperDialogButton.decoration(PaperDialogActionId.of(id), landscape(theme, COMPACT), COMPACT)

    fun pair(theme: DialogDecoration?, id: String) = listOf(
        PaperDialogButton.decoration(PaperDialogActionId.of("${id}_0"), Component.empty(), HALF),
        PaperDialogButton.decoration(PaperDialogActionId.of("${id}_1"), landscape(theme, HALF), HALF),
    )
}

package ru.arc.gui

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.Glyph
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton

private val panoramaFont = Key.key("arc:lands_panorama")

internal fun settlementPanorama(stage: Int, large: Boolean): Component {
    // BitmapProvider trims the right transparent edge. Restore the image to 144 or 288 pixels.
    val code = (if (large) 0x10C010 else 0x10C000) + stage.coerceIn(0, 4)
    return Component.text(Character.toString(code), NamedTextColor.WHITE)
        .font(panoramaFont).shadowColor(ShadowColor.none())
        .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, false)
        .append(DialogTextLayout.spacing.padding(if (large) 9 else 4))
}

/** All sizes use /privat's village.png. Never scale the surrounding grid beyond the viewport. */
internal object DialogVillageFiller {
    const val WIDTH = 202
    const val COMPACT = 143
    const val NARROW = 98
    const val HALF = (WIDTH - 2) / 2

    private val bottom = Component.text(Character.toString(0xF2003), NamedTextColor.BLACK).font(Key.key("arc:pylon"))
    private val matte = Component.text(Character.toString(0xF5015), NamedTextColor.BLACK).font(Key.key("arc:skills"))

    private fun landscape(theme: DialogDecoration?, width: Int) = theme?.buttonLabel(width) {
        // Cover the native hover line below the bitmap. Only the landscape is visible on the black base.
        if (width == NARROW) {
            at(-2, bottom, 87)
            at(10, bottom, 87)
            at(-2, Glyph(0xF9092, NARROW + 1))
        } else if (width in COMPACT until WIDTH) {
            at(-2, bottom, 87)
            at(width - 88, bottom, 87)
            at(-2, matte, 142)
            at(width - COMPACT, matte, 142)
            at((width - COMPACT) / 2 - 1, Glyph(0xF9091, 142))
        } else {
            // Like the Lands heading, span two empty cells by painting once on the final widget.
            val start = minOf(0, width - WIDTH) - 2
            val x = start + (width - WIDTH).coerceAtLeast(0) / 2
            at(start, bottom, 87)
            at(x + 58, bottom, 87)
            at(width - 88, bottom, 87)
            at(x, Glyph(0xF9090, WIDTH + 1))
        }
    }?.shadowColor(ShadowColor.none()) ?: Component.empty()

    /** Keep the landscape at native size, centred within a wider menu column. */
    fun inCell(theme: DialogDecoration?, id: String, width: Int) =
        PaperDialogButton.decoration(PaperDialogActionId.of(id), landscape(theme, width), width)

    fun button(theme: DialogDecoration?, id: String) =
        PaperDialogButton.decoration(PaperDialogActionId.of(id), landscape(theme, WIDTH), WIDTH)

    fun compact(theme: DialogDecoration?, id: String) =
        PaperDialogButton.decoration(PaperDialogActionId.of(id), landscape(theme, COMPACT), COMPACT)

    fun narrow(theme: DialogDecoration?, id: String) =
        PaperDialogButton.decoration(PaperDialogActionId.of(id), landscape(theme, NARROW), NARROW)

    fun pair(theme: DialogDecoration?, id: String) = listOf(
        PaperDialogButton.decoration(PaperDialogActionId.of("${id}_0"), Component.empty(), HALF),
        PaperDialogButton.decoration(PaperDialogActionId.of("${id}_1"), landscape(theme, HALF), HALF),
    )
}

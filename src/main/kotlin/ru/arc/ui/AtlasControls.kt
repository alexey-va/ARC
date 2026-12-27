package ru.arc.ui

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor.WHITE
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton

/** The illustrated journals share the fishing atlas's 143 + 2 + 143 pixel action grid. */
internal object AtlasControls {
    const val HALF = 143
    const val WIDE = 250
    private const val EXIT = 92
    private val controls = Key.key("arc:fishing")
    private val theme = DialogDecoration.library()
    private val plain = TextDecoration.values().associateWith { TextDecoration.State.FALSE }

    fun glyph(point: Int, font: Key = controls): Component =
        Component.text(String(Character.toChars(point)), WHITE).font(font).decorations(plain)
            .shadowColor(ShadowColor.none())

    fun frame(width: Int, draw: DialogDecoration.Row.() -> Unit): Component =
        theme.buttonLabel(width, draw).color(WHITE).decoration(TextDecoration.ITALIC, false)

    private fun text(label: String, color: Int = 0xF4EEE0) =
        Component.text(label, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun caption(width: Int, sprite: Int, center: Int, label: String, color: Int) = frame(width) {
        at(-1, glyph(sprite), width - 1)
        val piece = text(label, color)
        val size = requireNotNull(DialogTextLayout.naturalWidth(piece))
        at(center - size / 2, piece, size)
    }

    /** At either end both arrows stay in place and the tooltip explains the wrap. */
    fun turns(page: Int, pages: Int, illustrated: Boolean, picture: (Component, Component) -> Component,
              click: (Int) -> Unit, directional: Boolean = false): List<PaperDialogButton> {
        if (pages <= 1) return emptyList()
        return listOf(true, false).map { previous ->
            val to = (page + if (previous) -1 else 1).mod(pages)
            val label = when {
                previous && to == pages - 1 -> "На последнюю страницу"
                !previous && to == 0 -> "На первую страницу"
                previous -> "Предыдущая страница"
                else -> "Следующая страница"
            }
            val id = if (previous) "previous" else "next"
            val target = when {
                !directional -> "Страница ${to + 1}"
                previous -> "Предыдущая"
                else -> "Следующая"
            }
            val fallback = text(if (previous) "‹ $target" else "$target ›", 0x92BED8)
            val face = if (!illustrated) fallback else picture(fallback, caption(HALF,
                if (previous) 0xE1D3 else 0xE1D4, if (previous) 76 else 63, target, 0xFFE6A5))
            PaperDialogButton(PaperDialogActionId.of(id), face, text(label), HALF) { click(to) }
        }
    }

    fun exit(back: Boolean, picture: (Component, Component) -> Component, click: () -> Unit = {}): PaperDialogButton {
        val label = if (back) "Назад" else "Закрыть"
        val face = caption(EXIT, if (back) 0xE16A else 0xE169, 49, label, 0xFFFFFF)
        return PaperDialogButton(PaperDialogActionId.of(if (back) "back" else "close_menu"),
            picture(text(label), face), Component.empty(), EXIT, closeDialogBeforeAction = !back) { click() }
    }
}

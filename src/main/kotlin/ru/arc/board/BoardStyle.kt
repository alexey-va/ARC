package ru.arc.board

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.boss.BarColor
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTextLayout

/** Retain the stored colour as a stable wire key, including listings created before styles. */
internal enum class BoardStyle(val key: BarColor, val title: String, val accent: Int, val row: Int) {
    OAK(BarColor.YELLOW, "Дуб", 0xffd281, 0),
    MINT(BarColor.GREEN, "Мята", 0x80ebd7, 1),
    ICE(BarColor.BLUE, "Лёд", 0x84caff, 2),
    NIGHT(BarColor.PURPLE, "Полночь", 0xc6acff, 3),
    RUBY(BarColor.RED, "Рубин", 0xff9481, 4),
    ROSE(BarColor.PINK, "Роза", 0xffaacc, 5),
    STEEL(BarColor.WHITE, "Сталь", 0xe0edff, 6);

    val caption get() = Component.text(title, TextColor.color(accent))

    fun frame(content: Component, theme: DialogDecoration?, order: Boolean = false): Component {
        if (theme == null) return content
        val width = DialogTextLayout.naturalWidth(content)?.takeIf { it in 1..MAX_TEXT } ?: return content
        val padding = if (order) ORDER_PADDING else PADDING
        val inner = (width + 2 * padding).coerceIn(TILE, MAX_TEXT)
        return frame(theme, inner) { at(TILE + (inner - width) / 2, content, width) }
    }

    fun frame(theme: DialogDecoration, inner: Int, draw: DialogDecoration.Row.() -> Unit): Component {
        fun piece(index: Int) = Component.text(Character.toString(0xf9300 + row * 3 + index), NamedTextColor.WHITE)
            .font(Key.key("arc:board")).shadowColor(ShadowColor.none())
        return theme.buttonLabel(inner + 2 * TILE + 4) {
            at(0, piece(0), TILE + 1)
            val fill = piece(1)
            // The final opaque tile overlaps its predecessor without crossing either cap.
            for (x in 0 until inner step TILE) at(TILE + minOf(x, inner - TILE), fill, TILE + 1)
            at(TILE + inner, piece(2), TILE + 1)
            draw()
        }
    }

    companion object {
        const val TILE = 14
        private const val PADDING = 3
        private const val ORDER_PADDING = 12
        // Leave four pixels on each side at the minimum 320px GUI width.
        const val MAX_FRAME = 312
        const val MAX_TEXT = MAX_FRAME - 2 * TILE
        fun from(key: BarColor?) = entries.firstOrNull { it.key == key } ?: OAK
    }
}

package ru.arc.board

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import ru.arc.paper.menu.DialogTextLayout
import java.text.Normalizer

/** A public line is never a MiniMessage template, command or pack glyph. */
internal fun boardText(raw: String, limit: Int, optional: Boolean = false): String? {
    if (raw.length > limit || raw.any { char ->
            char == '§' || char.isISOControl() || char.isSurrogate() ||
                char.category == CharCategory.FORMAT || char.category == CharCategory.PRIVATE_USE ||
                char.category == CharCategory.UNASSIGNED || char.category == CharCategory.LINE_SEPARATOR ||
                char.category == CharCategory.PARAGRAPH_SEPARATOR
        }) return null
    val line = Normalizer.normalize(raw.trim().replace(SPACES, " "), Normalizer.Form.NFC)
    return line.takeIf { it.length <= limit && (it.any { c -> !c.isWhitespace() } || optional) }
}

private val SPACES = Regex("[\\p{Zs} ]+")

private fun lineWidth(value: String) = DialogTextLayout.naturalWidth(Component.text(value)) ?: value.length * 9

private fun fitted(text: String, width: Int): String {
    if (lineWidth(text) <= width) return text
    val suffix = "…"
    var low = 0
    var high = text.length
    while (low < high) {
        val mid = (low + high + 1) / 2
        if (lineWidth(text.take(mid) + suffix) <= width) low = mid else high = mid - 1
    }
    return text.take(low).trimEnd() + suffix
}

internal fun boardHeadline(author: String, title: String, commandOnNewLine: Boolean = false, route: String = "/board", style: BoardStyle = BoardStyle.OAK): Component {
    // The minimum vanilla GUI is 320 px wide. Keep the route visible even for wide Cyrillic titles.
    val room = BoardStyle.MAX_TEXT - lineWidth("  ·    /board")
    val byline = fitted(author, (room - lineWidth(title)).coerceAtLeast(72))
    val headline = fitted(title, room - lineWidth(byline))
    return Component.text(byline, TextColor.color(style.accent))
        .append(Component.text("  ·  ", TextColor.color(0xAFA899)))
        .append(Component.text(headline, TextColor.color(0xFFF3DC)))
        .append(Component.text((if (commandOnNewLine) "\n" else "  ") + route, TextColor.color(0x93E3C5)))
}

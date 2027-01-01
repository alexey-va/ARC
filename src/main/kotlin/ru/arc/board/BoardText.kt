package ru.arc.board

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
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

// Budget for the visible command even when the network carries its longer alias.
private val headlineRoom by lazy { BoardStyle.MAX_TEXT - lineWidth("  ·    /board") }

internal fun boardHeadline(author: String, title: String, route: String = "/board", style: BoardStyle = BoardStyle.OAK): Component {
    val byline = fitted(author, (headlineRoom - lineWidth(title)).coerceAtLeast(72))
    val headline = fitted(title, headlineRoom - lineWidth(byline))
    return headlineLine(byline, Component.text(headline), route, style)
}

internal fun contractHeadline(item: String, unitPriceMinor: Long): Component {
    val price = money(unitPriceMinor)
    val name = fitted(item, headlineRoom - lineWidth("$price💰"))
    val amount = Component.text(price).append(Component.text("💰", NamedTextColor.WHITE))
    return headlineLine(name, amount, BOARD_WIRE_ROUTE, BoardStyle.OAK)
}

private fun headlineLine(lead: String, detail: Component, route: String, style: BoardStyle): Component =
    Component.text(lead, TextColor.color(style.accent))
        .append(Component.text("  ·  ", TextColor.color(0xAFA899)))
        .append(detail.color(TextColor.color(0xFFF3DC)))
        .append(Component.text("  $route", TextColor.color(0x93E3C5)))

package ru.arc.board

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import ru.arc.helpcenter.pylonPicture
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.xserver.XMessage

/** Only the item moves. Keep both ends readable even for a short configured lifetime. */
internal class OrderMarquee private constructor(
    private val theme: DialogDecoration,
    private val fallback: Component,
    private val item: String,
    private val prefix: Component,
    private val suffix: Component,
    private val start: Int,
    private val end: Int,
    private val boundaries: IntArray,
    private val pixels: IntArray,
) {
    private val distance = pixels.last() - (end - start)
    private var lastOffset = -1
    private var lastTitle: Component = fallback

    fun title(elapsed: Int, duration: Int): Component {
        val pause = minOf(28, duration / 5)
        val travel = minOf(distance * 2, duration - 2 * pause)
        val half = pause + travel
        val phase = elapsed % (2 * half)
        val step = (phase % half - pause).coerceAtLeast(0) * distance / travel
        val offset = if (phase < half) step else distance - step
        // All viewers of this broadcast share one title per position.
        if (offset != lastOffset) {
            lastTitle = pylonPicture(fallback, render(offset))
            lastOffset = offset
        }
        return lastTitle
    }

    private fun render(offset: Int): Component {
        // Minecraft cannot clip a glyph. Omit partial ones and preserve the pixel origin of the rest.
        val first = pixels.indexOfFirst { it >= offset }
        val last = pixels.indexOfLast { it <= offset + end - start }
        val name = Component.text(item.substring(boundaries[first], boundaries[last]), TextColor.color(0xFFF3DC))
        return BoardStyle.OAK.frame(theme, BoardStyle.MAX_TEXT) {
            at(BoardStyle.TILE, prefix, start)
            at(BoardStyle.TILE + start + pixels[first] - offset, name, pixels[last] - pixels[first])
            at(BoardStyle.TILE + end, suffix, BoardStyle.MAX_TEXT - end)
        }
    }

    companion object {
        private val grapheme = Regex("\\X")

        fun create(order: XMessage.BoardOrder, theme: DialogDecoration, fallback: Component): OrderMarquee? {
            val item = order.item.takeIf { it.length in 1..256 } ?: return null
            val prefix = orderPrefix(" · ")
            val suffix = orderSuffix(money(order.priceMinor), " · ")
            val start = DialogTextLayout.naturalWidth(prefix) ?: return null
            val end = BoardStyle.MAX_TEXT - (DialogTextLayout.naturalWidth(suffix) ?: return null)
            val width = DialogTextLayout.naturalWidth(Component.text(item)) ?: return null
            if (width <= end - start) return null
            val boundaries = grapheme.findAll(item).map { it.range.first }.toList().plus(item.length).toIntArray()
            val pixels = IntArray(boundaries.size)
            for (i in 1..boundaries.lastIndex) {
                val part = item.substring(boundaries[i - 1], boundaries[i])
                val advance = DialogTextLayout.naturalWidth(Component.text(part)) ?: return null
                if (advance !in 1..(end - start)) return null
                pixels[i] = pixels[i - 1] + advance
            }
            if (pixels.last() != width) return null
            return OrderMarquee(theme, fallback, item, prefix, suffix, start, end, boundaries, pixels)
        }
    }
}

package ru.arc.adapt

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.Glyph
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.text.TextAlignment
import ru.arc.text.TextLayoutResult
import ru.arc.ui.ControlIcons
import ru.arc.ui.AtlasControls
import ru.arc.ui.AtlasControls.HALF
import ru.arc.ui.AtlasControls.frame
import kotlin.math.roundToInt

/** A pack with the matching font selects argument two. Older clients display the ordinary first argument. */
internal fun skillPicture(plain: Component, art: Component): Component =
    Component.translatable("arc.ui.skills.atlas", "%s", plain, art)

internal object AdaptArt {
    const val INK = 0xEFE9FA
    const val WHITE = 0xFFFFFF
    const val GOLD = 0xFFDD8A
    const val VIOLET = 0xD4B4FF
    const val GREEN = 0x97F1C3
    const val RED = 0xFF9B91
    const val MUTED = 0xC6BCDE
    const val BLUE_BUTTON = 0xE16E
    const val GREEN_BUTTON = 0xE164
    const val RED_BUTTON = 0xE168
    const val HALF_BLUE = 0xE1D6
    const val HALF_GREEN = 0xE1D5
    private const val BASE = 0xF5000
    private val skills = Key.key("arc:skills")

    // Bitmap advances depend on the last opaque column at each size, including a trailing pixel.
    private data class Sprite(val index: Int, val small: Int, val large: Int, val hint: String)

    private val sprites = requireNotNull(javaClass.getResourceAsStream("/adapt/skills.tsv"))
        .bufferedReader(Charsets.UTF_8).useLines { rows ->
            rows.associate {
                val (id, index, small, large, hint) = it.split('\t')
                id to Sprite(index.toInt(), small.toInt() + 1, large.toInt() + 1, hint)
            }
        }

    fun hint(skill: AdaptSkillView) = sprites[skill.id]?.hint ?: skill.description.substringBefore(". ")

    fun text(value: Any, color: Int = INK): Component =
        Component.text(value.toString(), TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun glyph(offset: Int) = AtlasControls.glyph(BASE + offset, skills)

    fun width(s: String) = DialogTextLayout.naturalWidth(text(s)) ?: Int.MAX_VALUE

    fun fit(s: String, max: Int): String {
        if (width(s) <= max) return s
        var end = s.length
        while (end > 0) {
            end = s.offsetByCodePoints(end, -1)
            val clipped = s.take(end).trimEnd() + "…"
            if (width(clipped) <= max) return clipped
        }
        return "…"
    }

    private fun DialogDecoration.Row.write(x: Int, value: String, color: Int, hover: Component? = null) {
        val label = text(value, color)
        val advance = DialogTextLayout.naturalWidth(label) ?: return
        at(x, if (hover == null) label else label.hoverEvent(hover), advance)
    }

    private fun DialogDecoration.Row.center(x: Int, value: String, color: Int, hover: Component? = null) =
        write(x - width(value) / 2, value, color, hover)

    private fun DialogDecoration.Row.icon(x: Int, id: String, large: Boolean = false, tip: Component? = null) {
        val sprite = sprites[id] ?: sprites.getValue("enchanting")
        val image = glyph((if (large) 0x80 else 0x40) + sprite.index)
        at(x, if (tip == null) image else image.hoverEvent(tip), if (large) sprite.large else sprite.small)
    }

    fun title(caption: String) = frame(258) {
        at(0, glyph(0), 255)
        center(127, fit(caption, 180), GOLD)
    }

    fun control(label: String, skin: Int, button: Int, icon: String? = null) = frame(button) {
        at(-1, AtlasControls.glyph(skin), button - 1)
        if (icon != null) icon(6, icon)
        val limit = if (button == HALF) 86 else 183
        center(if (button == HALF) 70 else 123, fit(label, limit), WHITE)
    }

    fun entryMark(ready: Boolean, full: Boolean) = when {
        ready -> "+"
        full -> "✔"
        else -> ""
    }

    /** Three native columns, including the two 2px gutters and 10px window margins at GUI 320. */
    fun indexWidth(index: Int) = when (index % 3) {
        0 -> 105
        1 -> 79
        else -> 112
    }

    // Keep an 18px icon slot and reserve 12px for a mark and the frame, even when locked.
    private const val INDEX_PADDING = 30

    /** Swap only captions that would be clipped, with the closest mutually suitable cell.
     * The order never depends on a player's points or ranks. Search and sidebar keep provider order. */
    fun indexSkills(skills: List<AdaptSkillView>): List<AdaptSkillView> {
        val cells = skills.map { it to width(it.name) }.toMutableList()
        for (i in cells.indices) {
            val available = indexWidth(i) - INDEX_PADDING
            val required = cells[i].second
            if (required <= available) continue
            val other = cells.indices.filter { j ->
                cells[j].second <= available && required <= indexWidth(j) - INDEX_PADDING
            }.minByOrNull { kotlin.math.abs(i - it) } ?: continue
            java.util.Collections.swap(cells, i, other)
        }
        return cells.map { it.first }
    }

    fun indexButton(button: Int, name: String, skillId: String?, mark: String, color: Int) = frame(button) {
        val base = when {
            skillId == null -> 0xF9018 // Search
            mark == "+" -> 0xF9000
            else -> 0xF9034
        }
        val end = button - 4
        at(-1, Glyph(base, 16))
        tile(14, end - 14, Glyph(base + 1, 17))
        at(end - 14, Glyph(base + 3, 15))

        icon(1, skillId ?: "discovery")
        val space = if (skillId == null) end - 19 else button - INDEX_PADDING
        write(18, fit(name, space), color)
        if (mark.isNotEmpty()) write(end - 1 - width(mark), mark, color)
    }.compact() // Coalesce the tiled frame and spacing into a single font run per button.

    fun entry(name: String, value: String, skillId: String?, ready: Boolean, full: Boolean, learned: Boolean) = frame(HALF) {
        val row = when {
            skillId == null -> if (ready) 7 else 6
            ready -> 4
            full -> 5
            else -> 3
        }
        at(-1, glyph(row), HALF - 1)
        if (skillId != null) icon(3, skillId)
        // The inset starts at x=107. Marks belong to the name field, never to the counter.
        val counter = fit(value, 31)
        val advance = width(counter)
        val counterX = maxOf(114, 123 - advance / 2).coerceAtMost(HALF - 4 - advance)
        val mark = entryMark(ready, full)
        val markX = 100
        val tone = when {
            ready -> GREEN
            full || learned -> VIOLET
            else -> WHITE
        }
        // A few two-word captions need a 2px word space to clear the frame at both ends.
        if (skillId == null && width(name) in 98..100 && ' ' in name) {
            val first = name.substringBefore(' ')
            write(1, first, tone)
            write(1 + width(first) + 2, name.substringAfter(' '), tone)
        } else {
            val left = if (skillId == null) (markX - 1 - width(name)).coerceIn(2, 5)
                else (markX - width(name)).coerceIn(18, 25)
            write(left, fit(name, markX - left), tone)
        }
        if (mark.isNotEmpty()) write(markX, mark, tone)
        write(counterX, counter, if (tone == WHITE) GOLD else tone)
    }

    fun inscription(label: String) = frame(HALF) {
        at(-1, glyph(21), HALF - 1)
        center(70, fit(label, 96), MUTED)
    }

    private fun DialogDecoration.Row.background(first: Int) {
        at(0, glyph(first), 145)
        at(144, glyph(first + 1), 145)
    }

    /** The inset uses one nine-pixel native line per slice, with the borders outside the text. */
    fun prose(value: Component): PaperDialogBody {
        val wrapped = DialogTextLayout.layout(value, TextAlignment.LEFT, 276) as? TextLayoutResult.Aligned
            ?: return PaperDialogBody(value, 296)
        val rows = mutableListOf<Component>()
        var line = Component.text()
        fun finish() {
            val image = when {
                wrapped.lineCount == 1 -> 19
                rows.isEmpty() -> 13
                rows.size == wrapped.lineCount - 1 -> 17
                else -> 15
            }
            rows.add(frame(293) {
                background(image)
                at(10, ControlIcons.body(line.build()), 268)
            })
            line = Component.text()
        }
        for (piece in wrapped.component.children()) {
            if (piece == Component.newline()) finish() else line.append(piece)
        }
        finish()
        return PaperDialogBody(skillPicture(value, Component.join(JoinConfiguration.newlines(), rows)), 300)
    }

    /** The screen body is measured before the client applies negative spacing. Allow the last bitmap advance. */
    private fun panel(lines: Int, fallback: Component, base: Int, draw: DialogDecoration.Row.(Int) -> Unit): PaperDialogBody {
        val rows = List(lines) { n ->
            frame(293) {
                if (n == 0) background(base)
                draw(n)
            }
        }
        return PaperDialogBody(skillPicture(fallback, Component.join(JoinConfiguration.newlines(), rows)), 300)
    }

    fun overview(fallback: Component, left: Pair<String, String>, right: Pair<String, String>, accent: Int,
                 hover: Component = fallback) =
        panel(2, fallback, 1) { n ->
            if (n == 0) {
                at(129, glyph(12).hoverEvent(hover), 29)
                center(61, fit(left.first, 110), GOLD, hover)
                center(227, fit(right.first, 110), GOLD, hover)
            } else {
                center(61, fit(left.second, 110), VIOLET, hover)
                center(227, fit(right.second, 110), accent, hover)
            }
        }

    private fun filled(ratio: Double, cells: Int, edge: Int = 1) = when {
        ratio <= 0.0 -> 0
        ratio >= 1.0 -> cells
        else -> (ratio * cells).roundToInt().coerceIn(edge, cells - edge)
    }

    fun plainProgress(amount: String, ratio: Double?, available: Int): Component {
        val label = text(amount, VIOLET)
        if (ratio == null) return label
        val cells = minOf(54, (available - width(amount) - 4) / width("|"))
        if (cells < 2) return label
        val fill = filled(ratio, cells)
        return text("|".repeat(fill), VIOLET).append(text("|".repeat(cells - fill), 0x756195))
            .appendSpace().append(label)
    }

    private fun DialogDecoration.Row.meter(
        x: Int, end: Int, amount: String, ratio: Double?, hover: Component?,
    ) {
        val pixels = minOf(112, end - x - width(amount) - 6)
        if (ratio == null || pixels < 16) return write(x, fit(amount, end - x), VIOLET, hover)
        val fill = filled(ratio, pixels, edge = 2)
        // Each tile has 8px of colour and a 1px right border. Overlap the last tile of
        // each run to end at the measured pixel. The track masks fills shorter than one tile.
        if (fill in 1..7) at(x, glyph(11), 10)
        for (i in fill until pixels step 8) at(x + minOf(i, pixels - 8), glyph(10), 10)
        if (fill >= 8) for (i in 0 until fill step 8) at(x + minOf(i, fill - 8), glyph(11), 10)
        write(x + pixels + 6, amount, VIOLET, hover)
    }

    /** A sixth row of buttons leaves only two native text baselines above the grid. */
    fun compactSkill(
        fallback: Component, hint: String, points: String, amount: String, ratio: Double?,
        status: Pair<String, Int>, hover: Component,
    ) = panel(2, fallback, 13) { n ->
        if (n == 0) {
            write(8, hint, WHITE, hover)
            write(281 - width(points), points, GOLD, hover)
        } else {
            background(17)
            val right = 281 - width(status.first)
            meter(8, right - 7, amount, ratio, hover)
            write(right, status.first, status.second, hover)
        }
    }

    /** The middle baseline is reserved for the engraved rule. Rows 1–2 and 4–5 form separate text bands. */
    fun card(fallback: Component, skillId: String, lines: List<Pair<String, Int>>, progress: Double? = null,
             hover: Component? = null): PaperDialogBody = panel(5, fallback, 8) { n ->
        if (n == 0) icon(10, skillId, large = true, tip = hover)
        if (n != 2) {
            val (line, color) = lines[if (n < 2) n else n - 1]
            if (n == 1 && progress != null) meter(57, 279, line, progress, hover)
            else write(57, fit(line, 222), color, hover)
        }
    }
}

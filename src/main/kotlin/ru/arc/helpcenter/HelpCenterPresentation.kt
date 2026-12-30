package ru.arc.helpcenter

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags
import ru.arc.board.BoardQuote
import ru.arc.board.guis.BoardIcon
import ru.arc.board.guis.coins
import ru.arc.board.guis.duration
import ru.arc.gui.DialogVillageFiller
import ru.arc.gui.settlementPanorama
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogNumberRangeInput
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.text.TextAlignment
import ru.arc.text.TextLayoutResult
import ru.arc.ui.ControlIcons

/** Native HelpCenter text compositions; utility buttons are styled at the shared ARC dialog boundary. */
internal class HelpCenterPresentation(fontKey: String) {
    constructor(settings: HelpCenterSettings) : this(settings.decorationFont)

    private val font: Key? = fontKey.takeIf(String::isNotEmpty)?.let { Key.key(it) }
    private val decoration = font?.let {
        DialogDecoration(it, 0xF9F00, 0xF9F10)
    }
    private val prose = TextColor.color(0xe8dfd2)
    private val corners = DialogDecoration.Corners(glyph(0xF9100, 13), glyph(0xF9101, 13), glyph(0xF9102, 13), glyph(0xF9103, 13))
    private val divider = DialogDecoration.Divider(glyph(0xF9104, 13), glyph(0xF9106, 13), glyph(0xF9105, 13))

    /** Explicit opaque summary; the existing font opt-out keeps portable native facts. */
    fun filledFacts(rows: List<List<Pair<Component, Component>>>, width: Int): PaperDialogBody = filledFacts(rows, width, null)

    fun filledFacts(rows: List<List<Pair<Component, Component>>>, width: Int, skin: DialogTables.PanelSkin?): PaperDialogBody {
        if (decoration == null || rows.isEmpty()) return facts(rows, width)
        val cells = if (rows.all { it.size == 1 }) rows.map { row -> listOf(row.single().first, row.single().second) }
            else rows.map { row -> row.map(::field) }
        val weights = List(cells.first().size) { 1 }
        return if (skin == null) DialogTables.filledBody(cells, null, width, weights)
        else DialogTables.filledBody(cells, null, width, weights, skin)
    }

    private fun field(pair: Pair<Component, Component>) = Component.empty().color(prose)
        .append(pair.first).append(Component.text(": ")).append(pair.second)

    fun fieldLabel(icon: DialogDecoration.FieldIcon, label: Component): Component =
        if (decoration == null) label else DialogDecoration.fieldLabel(icon, label)

    /** Content-fitted facts retain close label/value pairs; the font opt-out has no private glyphs. */
    fun compactFacts(facts: List<Pair<Component, Component>>, width: Int, skin: DialogTables.PanelSkin): PaperDialogBody =
        if (decoration == null) PaperDialogBody(lines(facts.map(::field)), width)
        else DialogTables.factsBody(facts.map { (label, value) -> label.append(Component.text(":")) to value },
            DialogTables.FactsLayout.ROWS, DialogTables.PanelSpec(skin, width, 1, true))

    /** Align the authored dash with its description. Keep custom prose on the original panel path. */
    internal fun commandTable(text: Component, width: Int, fitContent: Boolean = true): PaperDialogBody {
        if (width < 9) return PaperDialogBody(text, width)
        val rows = textRows(text) ?: return panel(text, width)
        if (rows.singleOrNull()?.isEmpty() == true) return PaperDialogBody(text, width)
        val commands = rows.map { commandRow(it) ?: return panel(text, width) }
        val body = DialogTables.factsBody(commands, DialogTables.FactsLayout.ROWS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.NAVY, width, 1, fitContent))
        if (decoration == null) return PaperDialogBody(text, body.width)
        // Unframed facts insert " · " before the value, which would duplicate the authored separator.
        return if (body.text.children().firstOrNull()?.font() != null) body else PaperDialogBody(text, width)
    }

    private fun commandRow(row: List<TextComponent>): Pair<Component, Component>? {
        val line = row.joinToString("") { it.content() }
        val separator = line.indexOf(" — ")
        if (!line.startsWith('/') || separator < 2 || line.substring(separator + 3).isBlank()) return null

        // The delimiter may cross styled runs. Replace only the space before the dash with the column gap.
        val command = Component.text()
        val description = Component.text()
        var remaining = separator
        for (span in row) {
            val part = span.content()
            when {
                remaining < 0 -> description.append(span)
                remaining >= part.length -> command.append(span)
                else -> {
                    command.append(span.content(part.take(remaining)))
                    description.append(span.content(part.drop(remaining + 1)))
                }
            }
            remaining -= part.length
        }
        return command.build() to description.build()
    }

    /** Same name column on every row. The fallback stays readable with custom fonts and very long names. */
    fun homeRow(name: Component, tag: Component, width: Int, fallback: Component): Component {
        val theme = decoration ?: return fallback
        val left = DialogTextLayout.naturalWidth(name) ?: return fallback
        val right = DialogTextLayout.naturalWidth(tag) ?: return fallback
        val gap = width - 4 - DialogDecoration.BUTTON_TEXT_X - 12 - left - right
        if (gap < 6) return fallback
        val content = Component.empty().append(name).append(DialogTextLayout.spacing.padding(gap)).append(tag)
        return theme.iconButtonLabel(content, width, 0x10A002) ?: fallback
    }

    /** Status occupies the icon slot. A long player name must never move its starting column. */
    fun homeOwnerRow(name: String, status: Component, count: Component, width: Int, fallback: Component): Component {
        if (decoration == null) return fallback
        val spacing = DialogTextLayout.spacing
        val mark = DialogTextLayout.naturalWidth(status) ?: return fallback
        val number = DialogTextLayout.naturalWidth(count) ?: return fallback
        val room = width - 4 - DialogDecoration.BUTTON_TEXT_X - 2 - number
        val display = if (name.length > 17) name.take(8) + "…" + name.takeLast(4) else name
        var length = display.length
        var nick: Component
        var pixels: Int
        do {
            nick = Component.text(if (length == display.length) display else display.take(length) + "…")
            pixels = DialogTextLayout.naturalWidth(nick) ?: return fallback
            length--
        } while (pixels + 4 > room && length > 0)
        return Component.empty()
            .append(spacing.padding(14)).append(status)
            .append(spacing.padding(DialogDecoration.BUTTON_TEXT_X - 14 - mark)).append(nick)
            .append(spacing.padding(room - pixels)).append(count).append(spacing.padding(2))
    }

    fun highlights(facts: List<Pair<Component, Component>>, width: Int, columns: Int): PaperDialogBody =
        if (decoration == null) PaperDialogBody(lines(facts.map(::field)), width)
        else DialogTables.factsBody(facts, DialogTables.FactsLayout.METRICS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.NAVY, width, columns, false))

    fun groupedFacts(groups: List<DialogTables.FactsGroup>, width: Int, skin: DialogTables.PanelSkin): PaperDialogBody =
        if (decoration == null) PaperDialogBody(lines(groups.flatMap { listOf(it.title) + it.facts.map(::field) }), width)
        else DialogTables.groupedFactsBody(groups.map { group -> group.copy(facts = group.facts.map { (label, value) ->
            label.append(Component.text(":")) to value
        }) }, DialogTables.PanelSpec(skin, width, 2, true))

    /** Labels share a left edge and values a right edge within each measured column. */
    fun facts(rows: List<List<Pair<Component, Component>>>, width: Int, corners: Boolean = false): PaperDialogBody {
        val contentWidth = width - 40 // Native padding plus the existing 16px open-corner inset.
        val gutter = 24
        fun fallback() = PaperDialogBody(lines(rows.flatten().map(::field)), width)
        val rendered = rows.flatMap { row ->
            if (row.isEmpty()) return@flatMap emptyList()
            val available = contentWidth - gutter * (row.size - 1)
            val widths = row.indices.map { available / row.size + if (it == row.lastIndex) available % row.size else 0 }
            val cells = row.mapIndexed { index, pair ->
                val labelWidth = minOf(88, widths[index] * 2 / 5)
                val valueWidth = widths[index] - labelWidth - 8
                val label = Component.empty().color(prose).append(pair.first).append(Component.text(":"))
                val value = Component.empty().color(prose).append(pair.second)
                val labels = alignedLines(label, labelWidth, TextAlignment.LEFT) ?: return fallback()
                val values = alignedLines(value, valueWidth, TextAlignment.RIGHT) ?: return fallback()
                List(maxOf(labels.size, values.size)) { line ->
                    Component.empty().append(labels.getOrElse(line) { DialogTextLayout.spacing.padding(labelWidth) })
                        .append(DialogTextLayout.spacing.padding(8))
                        .append(values.getOrElse(line) { DialogTextLayout.spacing.padding(valueWidth) })
                }
            }
            List(cells.maxOf { it.size }) { line ->
                Component.empty().children(cells.flatMapIndexed { index, cell ->
                    (if (index == 0) emptyList() else listOf(DialogTextLayout.spacing.padding(gutter))) +
                        cell.getOrElse(line) { DialogTextLayout.spacing.padding(widths[index]) }
                })
            }
        }
        val content = lines(rendered)
        return if (corners && decoration != null) decoration.openCorners(content, width, this.corners)
        else PaperDialogBody(inset(rendered), width)
    }

    /** The large landscape occupies twelve native rows. Keep both captions above their own hitbox. */
    fun worldChoice(left: Component, right: Component, fallback: Component): PaperDialogBody {
        fun plain() = PaperDialogBody(fallback, 298)
        if (decoration == null) return plain()
        val captions = listOf(left, right).map {
            alignedLines(it, 144, TextAlignment.CENTER)?.takeIf { rows -> rows.size <= 2 } ?: return plain()
        }
        val gap = DialogTextLayout.spacing.padding(2)
        val blank = DialogTextLayout.spacing.padding(144)
        val rows = List(captions.maxOf { it.size }) { i ->
            captions[0].getOrElse(i) { blank }.append(gap).append(captions[1].getOrElse(i) { blank })
        }
        return travelScene(lines(rows), stage = 2)
    }

    fun travelScene(caption: Component, stage: Int): PaperDialogBody {
        val content = if (decoration == null) caption else Component.empty()
            .append(settlementPanorama(stage, large = true))
            .append(Component.text("\n".repeat(12))).append(caption)
        return PaperDialogBody(content, 298)
    }

    private fun alignedLines(text: Component, width: Int, alignment: TextAlignment): List<Component>? {
        if (width < 1) return null
        val result = DialogTextLayout.layout(text, alignment, width + 8) as? TextLayoutResult.Aligned ?: return null
        return textRows(result.component)?.map { Component.empty().children(it) }
    }

    /** Preserve inherited styles at line breaks. Leave non-text components to the native renderer. */
    private fun textRows(text: Component): List<List<TextComponent>>? {
        val rows = mutableListOf(mutableListOf<TextComponent>())
        fun split(node: Component, inherited: Style): Boolean {
            if (node !is TextComponent) return false
            val style = node.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET)
            node.content().split('\n').forEachIndexed { index, part ->
                if (index > 0) rows.add(mutableListOf())
                if (part.isNotEmpty()) rows.last().add(Component.text(part).style(style))
            }
            return node.children().all { split(it, style) }
        }
        return if (split(text, Style.empty())) rows else null
    }

    private fun lines(rows: List<Component>) = Component.empty().children(rows.flatMapIndexed { index, row ->
        if (index == 0) listOf(row) else listOf(Component.newline(), row)
    })

    private fun inset(rows: List<Component>) = lines(rows.map {
        Component.empty().append(DialogTextLayout.spacing.padding(16)).append(it)
            .append(DialogTextLayout.spacing.padding(16))
    })

    /** Long explanations keep a common reading edge instead of centering every wrapped line. */
    fun paragraph(text: Component, width: Int): PaperDialogBody {
        if (decoration == null) return PaperDialogBody(text, width)
        val rows = alignedLines(text, width - 40, TextAlignment.LEFT) ?: return PaperDialogBody(text, width)
        return PaperDialogBody(inset(rows), width)
    }

    /** Substantive copy needs a complete fill over the world, rather than an outline. */
    fun panel(text: Component, width: Int, skin: DialogTables.PanelSkin = DialogTables.PanelSkin.NAVY): PaperDialogBody =
        if (decoration == null) paragraph(text, width)
        else DialogTables.filledBody(listOf(listOf(text)), null, width, listOf(1), skin)

    fun callout(text: Component, width: Int): PaperDialogBody = panel(text, width)

    /** Match the /privat cell at 320px. Reserve the icon inset in both font modes so actions never move. */
    fun compactScreen(
        id: String,
        title: Component,
        body: List<PaperDialogBody>,
        buttons: List<PaperDialogButton>,
        exitButton: PaperDialogButton? = null,
        numberInputs: List<PaperDialogNumberRangeInput> = emptyList(),
    ): PaperDialogScreen {
        val paired = buttons.all {
            (DialogTextLayout.naturalWidth(it.label) ?: Int.MAX_VALUE) <= DialogVillageFiller.COMPACT - ICON_INSET
        }
        val width = if (paired) DialogVillageFiller.COMPACT else GRID_WIDTH
        val grid = buttons.mapTo(mutableListOf()) { sizeAction(it, width) }
        if (paired && grid.size % 2 != 0) grid.add(DialogVillageFiller.compact(decoration, "fill_end"))
        return PaperDialogScreen(
            id = id, title = title, body = body, numberInputs = numberInputs,
            buttons = grid, columns = if (paired) 2 else 1, exitButton = exitButton,
        )
    }

    /** Apply the same width and type hierarchy in the directory, individual articles and chapter views. */
    fun guideScreen(
        id: String,
        title: Component,
        body: List<Component>,
        buttons: List<PaperDialogButton>,
        exitButton: PaperDialogButton? = null,
        skin: DialogTables.PanelSkin = DialogTables.PanelSkin.NAVY,
    ): PaperDialogScreen {
        if (id == "help.catalog" || id == "help.dungeons.guide" || id.startsWith("help.dungeons.guide.")) {
            return compactScreen(id, title, body.map { guidePanel(it, skin) }, buttons, exitButton)
        }
        // Leave four pixels on each side so Minecraft never scrolls an ordinary label on hover.
        val paired = buttons.size >= 2 && buttons.all {
            (DialogTextLayout.naturalWidth(it.label) ?: Int.MAX_VALUE) <= COLUMN_WIDTH - 8
        }
        return PaperDialogScreen(
            id = id,
            title = guideTitle(title),
            externalTitle = title,
            body = body.map { guidePanel(it, skin) },
            buttons = buttons.map { sizeAction(it, if (paired) COLUMN_WIDTH else GUIDE_WIDTH - 10) },
            exitButton = exitButton,
            columns = if (paired) 2 else 1,
        )
    }

    fun sizeAction(button: PaperDialogButton, width: Int): PaperDialogButton {
        val point = when (button.id.value) {
            "command_blokbank", "result_blokbank" -> 0x10A01F // A lockbox, distinct from the shop awning.
            "command_board", "guide_board", "result_guide_board" -> BoardIcon.MESSAGE.point
            "command_board_deals", "guide_board_deals", "result_guide_board_deals" -> BoardIcon.CONTRACT.point
            "command_board_mine" -> BoardIcon.PLAYER.point
            "command_board_new" -> BoardIcon.ADD.point
            else -> null
        }
        val label = point?.let { decoration?.iconButtonLabel(button.label, width, it) } ?: button.label
        return button.copy(width = width, label = label)
    }

    private val useHeadings = fontKey == "arc:dialog_ui"

    fun guidePanel(text: Component, skin: DialogTables.PanelSkin = DialogTables.PanelSkin.NAVY) =
        panel(formatGuide(text), GUIDE_WIDTH, skin)

    fun guideTitle(title: Component): Component {
        if (!useHeadings) return title
        // At minimum GUI width the client still needs space for its warning button.
        for (face in listOf(DialogHeading.H2, DialogHeading.H3)) {
            val label = face.apply(title)
            if ((DialogTextLayout.naturalWidth(label) ?: continue) in 1..250) return label
        }
        return title
    }

    fun articleText(guide: HelpCenterGuideText, template: String, board: BoardQuote? = null): Component {
        val terms = if (board == null) TagResolver.empty() else TagResolver.resolver(
            Placeholder.component("price", coins(board.costMinor)),
            Placeholder.unparsed("lifetime", duration(board.lifetimeSeconds.toLong())),
            Placeholder.unparsed("rank", board.unlockRank),
        )
        return MiniMessage.miniMessage().deserialize(template,
            Placeholder.unparsed("description", guide.description),
            Placeholder.component("body", guideFormat.deserialize(guide.body, terms)),
        ).decoration(TextDecoration.ITALIC, false)
    }

    // Work on authored lines before wrapping. Only a separate, accented binding followed by a dash
    // is a table label. Inline controls, ingredients and ordinary sentences keep their own spacing.
    private fun formatGuide(text: Component): Component {
        if (!useHeadings) return text
        val rows = textRows(text) ?: return text
        val controls = rows.map { row ->
            val label = row.firstOrNull() ?: return@map null
            if (label.font() != null || label.hasDecoration(TextDecoration.BOLD) || label.color()?.value() != 0x85dfc4 ||
                row.getOrNull(1)?.content()?.startsWith(" — ") != true) return@map null
            ControlIcons.bindingWidth(label.content())
        }
        val column = controls.filterNotNull().takeIf { it.size >= 2 }?.maxOrNull()?.plus(4)
        val result = mutableListOf<Component>()
        var changed = false
        for ((index, row) in rows.withIndex()) {
            val content = Component.empty().children(row)
            if (column != null && controls[index] != null) {
                // ControlIcons spends only this cell's padding when the text becomes keycaps.
                val width = DialogTextLayout.naturalWidth(row.first())
                val total = DialogTextLayout.naturalWidth(content)
                if (width != null && width < column && total != null && total + column - width <= GUIDE_CONTENT_WIDTH) {
                    result += Component.empty().append(row.first()).append(DialogTextLayout.spacing.padding(column - width))
                        .append(Component.empty().children(row.drop(1)))
                    changed = true
                    continue
                }
            }
            val heading = row.isNotEmpty() && index < rows.lastIndex && row.all {
                it.font() == null && (it.color()?.value() == 0xf4bd6a || it.hasDecoration(TextDecoration.BOLD))
            } && row.any { it.content().any(Char::isLetter) }
            val label = if (heading) DialogHeading.H3.apply(content.children(
                row.map { it.decoration(TextDecoration.BOLD, false) }
            )) else null
            if (label == null || (DialogTextLayout.naturalWidth(label) ?: Int.MAX_VALUE) !in 1..GUIDE_CONTENT_WIDTH) {
                result += content
                continue
            }
            // Two blank lines above a section, one below. Count authored breaks, including the
            // one after the introduction, and never add space before the first line of a panel.
            val missing = when {
                index > 0 && rows[index - 1].isNotEmpty() -> 2
                index > 1 && rows[index - 2].isNotEmpty() -> 1
                else -> 0
            }
            repeat(missing) { result += Component.empty() }
            result += label
            if (rows[index + 1].isNotEmpty()) result += Component.empty()
            changed = true
        }
        return if (changed) lines(result) else text
    }

    companion object {
        const val GRID_WIDTH = DialogVillageFiller.COMPACT * 2 + 2
        const val PANEL_WIDTH = GRID_WIDTH + 10 // Five invisible pixels on each edge of the filled panel.
        const val ICON_INSET = DialogDecoration.BUTTON_TEXT_X + 4
        private const val GUIDE_WIDTH = 300
        private const val GUIDE_CONTENT_WIDTH = GUIDE_WIDTH - 42
        private const val COLUMN_WIDTH = (GUIDE_WIDTH - 2) / 2
        private val guideFormat = MiniMessage.builder().tags(StandardTags.color()).build()
    }

    /** Marks only the diagnostic facts supplied by the planner; no inferred player progress. */
    fun checklist(entries: List<Pair<Boolean, Component>>, width: Int): Component {
        fun fallback() = lines(entries.flatMapIndexed { index, (positive, text) ->
            val item = Component.text(if (positive) "✓ " else "• ").color(prose).append(text)
            if (index == 0) listOf(item) else listOf(Component.empty(), item)
        })
        val painter = decoration ?: return fallback()
        return painter.listBody(entries.map { (positive, text) ->
            DialogDecoration.ListEntry(if (positive) DialogDecoration.Marker.COMPLETE else DialogDecoration.Marker.PENDING, text)
        }, width).text
    }

    fun separator(width: Int): PaperDialogBody? = decoration?.let { PaperDialogBody(it.divider(width, divider), width) }

    /** A compact subject heading between two rules, without adding another framed panel. */
    fun section(title: Component, width: Int, style: DialogDecoration.HeadingStyle = DialogDecoration.HeadingStyle.PLAIN): PaperDialogBody =
        decoration?.headingBody(title, width, style) ?: PaperDialogBody(title, width)

    private fun glyph(point: Int, advance: Int) = DialogDecoration.Glyph(point, advance)
}

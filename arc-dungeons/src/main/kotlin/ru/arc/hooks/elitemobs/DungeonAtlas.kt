package ru.arc.hooks.elitemobs

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor.WHITE
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

/** Layout shared by the adventure journal, the local panel and their children. */
internal object DungeonAtlas {
    const val HALF = 143
    const val GRID = 288
    const val WIDE = 250
    const val ROWS_PER_PAGE = 10
    const val CARDS_PER_PAGE = ROWS_PER_PAGE * 2
    private const val KEY = "arc.ui.dungeons.atlas"
    private const val CREAM = 0xffe6a5
    private const val MINT = 0x99f1c9
    private const val PROSE = 0xf4eee0
    private const val NAME_X = 38
    private const val VALUE_END = 124
    private val controls = Key.key("arc:fishing")
    private val theme = DialogDecoration.library()
    private val neutral = TextDecoration.values().associateWith { TextDecoration.State.FALSE }
    private val plain = PlainTextComponentSerializer.plainText()

    // Velocity applies the pack independently of the backend's resource-pack status.
    // Only clients with this exact artwork know the translation selecting the second argument.
    fun picture(fallback: Component, artwork: Component): Component =
        Component.translatable(KEY, "%s", fallback, artwork)

    private fun glyph(point: Int, font: Key = controls): Component =
        Component.text(Character.toString(point), WHITE).font(font).decorations(neutral).shadowColor(ShadowColor.none())

    fun text(value: String, color: Int = PROSE): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun frame(width: Int, draw: DialogDecoration.Row.() -> Unit) =
        theme.buttonLabel(width, draw).color(WHITE).decoration(TextDecoration.ITALIC, false)

    private fun width(value: String): Int = DialogTextLayout.naturalWidth(Component.text(value)) ?: Int.MAX_VALUE

    private fun fit(value: String, limit: Int): String {
        if (width(value) <= limit) return value
        var end = value.length
        while (end > 0) {
            end = value.offsetByCodePoints(end, -1)
            val shortened = value.take(end).trimEnd() + "…"
            if (width(shortened) <= limit) return shortened
        }
        return "…"
    }

    private fun DialogDecoration.Row.center(x: Int, label: String, color: Int = PROSE) {
        val size = width(label)
        if (size != Int.MAX_VALUE) at(x - size / 2, text(label, color), size)
    }

    private fun title(value: Component) = picture(value, frame(258) {
        at(0, glyph(0xF7000, Key.key("arc:dungeons")), 255)
        val label = plain.serialize(value)
        val heading = DialogHeading.H3.apply(text(label, CREAM))
        val size = DialogTextLayout.naturalWidth(heading)
        if (size != null && size in 1..174) at(127 - size / 2, heading, size)
        else center(127, fit(label, 174), CREAM)
    })

    /** Fixed paper for the short summary. Longer pages use the same bronze edge, one line at a time. */
    fun plate(lines: List<Component>, fallback: Component = Component.join(JoinConfiguration.newlines(), lines)): PaperDialogBody {
        val sizes = lines.map { DialogTextLayout.naturalWidth(it) ?: Int.MAX_VALUE }
        if (lines.size < 2 || sizes.any { it > 221 } || lines.any { '\n' in plain.serialize(it) })
            return PaperDialogBody(fallback, GRID)
        val fixed = lines.size == 2 || lines.size == 4
        val rows = lines.mapIndexed { index, line ->
            frame(253) {
                val panel = when {
                    fixed && index > 0 -> null
                    fixed -> if (lines.size == 2) 0xE190 else 0xE191
                    index == 0 -> 0xE1D8
                    index == lines.lastIndex -> 0xE1DB
                    else -> 0xE1D9
                }
                if (panel != null) at(0, glyph(panel), 249)
                at(124 - sizes[index] / 2, line, sizes[index])
            }
        }
        return PaperDialogBody(picture(fallback, Component.join(JoinConfiguration.newlines(), rows)), 260)
    }

    fun together(vararg fields: Component?): Component =
        Component.join(JoinConfiguration.separator(text("   ·   ", 0x91bcd5)), fields.filterNotNull())

    /** Keep short objectives on the plate and wrap longer descriptions without dropping a word. */
    fun objective(lines: List<String>, first: (String) -> Component): List<Component> = buildList {
        val prefix = DialogTextLayout.naturalWidth(first("")) ?: 0
        fun finish(value: String) {
            if (value.isNotEmpty()) add(if (isEmpty()) first(value) else text(value))
        }
        for (paragraph in lines.flatMap { it.lines() }) {
            val words = paragraph.trim().split(' ').filter(String::isNotEmpty)
            val full = width(paragraph)
            val indent = if (isEmpty()) prefix else 0
            // Balance the two lines to avoid a single orphaned word.
            val target = if (full > 221 - indent && full <= 404 - indent) (full + indent) / 2 + 20 else 221
            var line = ""
            for (word in words) {
                val joined = if (line.isEmpty()) word else "$line $word"
                if (line.isNotEmpty() && width(joined) > target - (if (isEmpty()) prefix else 0)) {
                    finish(line)
                    line = word
                } else line = joined
            }
            finish(line)
        }
    }

    fun facts(rows: List<Pair<Component, Component>>): PaperDialogBody {
        val fallback = Component.join(JoinConfiguration.newlines(), rows.map { (key, value) -> key.append(text("   ")).append(value) })
        val lengths = rows.map { (key, value) ->
            val label = DialogTextLayout.naturalWidth(key) ?: return PaperDialogBody(fallback, GRID)
            val amount = DialogTextLayout.naturalWidth(value) ?: return PaperDialogBody(fallback, GRID)
            if ('\n' in plain.serialize(key) || '\n' in plain.serialize(value)) return PaperDialogBody(fallback, GRID)
            label to amount
        }
        val labels = lengths.maxOfOrNull { it.first } ?: return PaperDialogBody(fallback, GRID)
        val values = lengths.maxOf { it.second }
        if (rows.size < 2 || labels + values > 202) return PaperDialogBody(fallback, GRID)
        val start = (248 - labels - values - 18) / 2
        val numeric = rows.all { (_, value) -> plain.serialize(value).none(Char::isLetter) }
        val illustrated = rows.mapIndexed { index, (key, value) ->
            frame(253) {
                val panel = when (index) {
                    0 -> 0xE1D8
                    rows.lastIndex -> 0xE1DB
                    else -> 0xE1D9
                }
                at(0, glyph(panel), 249)
                at(start, key, lengths[index].first)
                val valueX = start + labels + 18 + if (numeric) values - lengths[index].second else 0
                at(valueX, value.colorIfAbsent(TextColor.color(MINT)), lengths[index].second)
            }
        }
        return PaperDialogBody(picture(fallback, Component.join(JoinConfiguration.newlines(), illustrated)), 260)
    }

    fun overview(stats: Map<String, String>, crystals: String?, hint: Component? = null): PaperDialogBody {
        val level = stats["combatLevel"] ?: "—"
        val money = crystals ?: "—"
        val quests = stats["activeQuests"] ?: "—"
        val score = stats["score"] ?: "—"
        val first = text("Боевой уровень ", CREAM).append(text(level, MINT))
            .append(text("    ·    ")).append(text(money, 0xdab7ff))
        val second = hint ?: text("Задания ").append(text(quests, MINT)).append(text("    ·    Счёт ")).append(text(score, CREAM))
        return plate(listOf(first.append(text(" 💎", 0xffffff)), second),
            first.append(text(" крист.")).appendNewline().append(second))
    }

    private val icons = mapOf(
        "catalog" to 0x10A015, "quests" to 0x10A018, "party" to 0x10A012,
        "classes" to 0x10A000, "skills" to 0x10A019, "gear" to 0xE5B3,
        "bosses" to 0xE5B1, "shop" to 0x10A013, "lost_loot" to 0x10A01E,
        "travel" to 0x10A011, "stats" to 0x10A001, "guide" to 0x10A01C,
        "current" to 0xE18B, "quit" to 0xF9063,
        "filter_open" to 0x10A004, "filter_instanced" to 0x10A015, "filter_level" to 0x10A001,
        "filter_all" to 0x10A015, "search" to 0xF9066, "reset_search" to 0xF9072,
        "bestiary" to 0x10A01C, "lobbies" to 0x10A012, "guild" to 0x10A004, "shops" to 0x10A013,
        "spawn" to 0x10A004, "entry" to 0x10A011, "return" to 0x10A011, "resume" to 0x10A011,
        "global" to 0x10A015, "start" to 0xE18B, "save" to 0x10A018, "saves" to 0x10A018,
        "perks" to 0x10A019, "books" to 0x10A01C, "all_books" to 0x10A01C, "apply_book" to 0x10A01C,
        "combat" to 0xE18B, "share" to 0x10A012, "skill_boosts" to 0x10A019,
        "refresh" to 0xF9072, "retry" to 0xF9072, "create_party" to 0x10A012, "accept_party" to 0x10A012,
        "invite_party" to 0x10A012, "leave_party" to 0xF9063, "abandon" to 0xF9071,
        "confirm_abandon" to 0xF9071, "remove" to 0xF9071, "autosaves" to 0x10A018,
    )

    /** A number in the left cell, a name in the right cell and the unabridged caption on hover. */
    fun card(button: PaperDialogButton, badge: String, name: String, tint: Int = MINT, includeTitle: Boolean = false): PaperDialogButton {
        val caption = fit(name, 98)
        val art = frame(HALF) {
            at(-1, glyph(0xE1D1), HALF - 1)
            center(16, fit(badge, 30), tint)
            at(NAME_X, text(caption, 0xffffff), width(caption))
            if (width(caption) <= 90) center(133, "›", MINT)
        }
        val fallback = text(badge, tint).append(text("  " + fit(name, 105) + " ›"))
        return button.copy(label = picture(fallback, art), width = HALF,
            tooltip = if (includeTitle || caption != name) withName(button) else button.tooltip)
    }

    /** A separate right-aligned value remains readable across different name lengths and digit counts. */
    fun metric(
        button: PaperDialogButton,
        value: String,
        level: Int? = null,
        tint: Int = CREAM,
        shortName: Component? = null,
    ): PaperDialogButton {
        val name = plain.serialize(button.label).removeSuffix(" ›")
        val amountWidth = width(value)
        val start = VALUE_END - amountWidth
        val room = start - NAME_X - 5
        val caption = fit(if (shortName != null && width(name) > room) plain.serialize(shortName) else name, room)
        val art = frame(HALF) {
            at(-1, glyph(0xE1D1), HALF - 1)
            if (level != null) center(16, fit(level.toString(), 30), tint) else buttonIcon(icons.getValue(button.id.value))
            at(NAME_X, text(caption, 0xffffff), width(caption))
            at(start, text(value, 0xffe6a5), amountWidth)
            center(133, "›", MINT)
        }
        val lead = level?.let { "$it  " }.orEmpty()
        val label = fit(name, HALF - 18 - width(lead) - amountWidth)
        val spaces = ((VALUE_END - width(lead + label) - amountWidth) / 4).coerceIn(1, 28)
        val fallback = text(lead.trimEnd(), tint).append(text(if (level == null) label else "  $label"))
            .append(text(" ".repeat(spaces) + value, CREAM))
            .append(text(" ›", MINT))
        return button.copy(width = HALF, label = picture(fallback, art),
            tooltip = if (caption != name || label != name) withName(button.copy(label = text(name))) else button.tooltip)
    }

    /** A supply purchase is immediate. Fall back to the full-width shop if any price or quantity cannot fit. */
    fun offer(button: PaperDialogButton, name: String, price: String, available: Boolean): PaperDialogButton? {
        if (width(price) > 30 || width(name) > 98 || width("$price  $name") > HALF - 6) return null
        val tint = if (available) 0xe9c1ff else 0xdbac9f
        val art = frame(HALF) {
            at(-1, glyph(0xE1D1), HALF - 1)
            center(16, price, tint)
            at(38, text(name, if (available) 0xffffff else 0xd1b7ab), width(name))
        }
        return button.copy(width = HALF, label = picture(text("$price  $name", tint), art), tooltip = withName(button))
    }

    private fun withName(button: PaperDialogButton) = if (button.tooltip == Component.empty()) button.label
        else button.label.appendNewline().append(button.tooltip)

    private fun pager(button: PaperDialogButton): PaperDialogButton {
        val next = button.id.value == "next"
        val raw = plain.serialize(button.label).removePrefix("‹ ").removeSuffix(" ›")
        val label = if (width(raw) <= 94) raw else if (next) "Следующая" else "Предыдущая"
        return button.copy(width = HALF, label = picture(text(if (next) "$label ›" else "‹ $label"), frame(HALF) {
            at(-1, glyph(if (next) 0xE1D4 else 0xE1D3), HALF - 1)
            center(if (next) 58 else 82, label, CREAM)
        }))
    }

    fun action(
        button: PaperDialogButton,
        point: Int? = icons[button.id.value],
        wide: Boolean = false,
        captionOverride: String? = null,
    ): PaperDialogButton {
        val id = button.id.value
        if ((button.label as? TranslatableComponent)?.key() == KEY) return button
        if (id == "previous" || id == "next") return pager(button)
        val raw = plain.serialize(button.label)
        val locked = raw.startsWith("[Недоступно] ")
        val label = captionOverride ?: when (id) {
            "lost_loot" -> "Моя добыча ›"
            "catalog" -> "Каталог ›"
            "travel" -> if (button.closeDialogBeforeAction && raw.contains("Гильдию")) "В Гильдию" else raw
            "books" -> raw.replace("Книги прохождений", "Книги")
            "return" -> if (locked) "Нет возврата" else "Вернуться"
            "combat" -> "Параметры ›"
            "accept_party" -> "Вступить"
            "reset_search" -> "Очистить поиск"
            "global" -> "Главное меню ›"
            "current" -> "Поход ›"
            else -> raw
        }
        val danger = point == 0xF9063 || point == 0xF9071
        val forward = label.endsWith(" ›") && (!button.closeDialogBeforeAction || id == "lost_loot")
        val name = label.removePrefix("[Недоступно] ").removeSuffix(" ›")
        val color = when {
            locked -> 0xc3b9b1
            danger -> 0xffa099
            name.startsWith("✔") || id.startsWith("enter_") || id == "start" -> MINT
            else -> 0xffffff
        }
        val size = if (wide) WIDE else HALF
        val fallback = if (width(raw) <= size - 6) button.label else text(fit(label, size - 6), color)
        if (wide) {
            // A price, quantity or confirmation is never abbreviated to make room for artwork.
            if (width(name) > 204) return button.copy(width = GRID)
            return button.copy(width = WIDE, label = picture(fallback, frame(WIDE) {
                at(-1, glyph(0xF2004, Key.key("arc:pylon")), 249)
                buttonIcon(point ?: when {
                    id.startsWith("supply_") -> 0x10A013
                    id.startsWith("book_") -> 0x10A01C
                    else -> 0x10A019
                })
                at(35, text(name, color), width(name))
            }))
        }
        val skin = when (id) {
            "catalog", "current", "global" -> 0xE1D5
            "guide", "stats" -> 0xE1D7
            "travel" -> 0xE1D6
            else -> 0xE1D1
        }
        val padded = skin >= 0xE1D5
        val start = if (padded) 33 else 38
        val limit = when {
            padded -> 78
            point == null -> if (forward) 120 else 129
            else -> if (forward) 90 else 98
        }
        val caption = fit(name, limit)
        val art = frame(HALF) {
            if (point == null) {
                at(-1, glyph(0xF5015, Key.key("arc:skills")), HALF - 1)
                center(if (forward) 66 else 70, caption, color)
            }
            else {
                at(-1, glyph(skin), HALF - 1)
                buttonIcon(if (locked) 0xF9063 else point)
                at(start, text(caption, color), width(caption))
            }
            if (!padded && forward) center(133, "›", MINT)
        }
        return button.copy(label = picture(fallback, art), width = HALF,
            tooltip = if (caption == name) button.tooltip else withName(button))
    }

    private fun filler(id: String): PaperDialogButton {
        val landscape = frame(HALF) {
            at(-2, glyph(0xF2003, Key.key("arc:pylon")).color(net.kyori.adventure.text.format.NamedTextColor.BLACK), 87)
            at(55, glyph(0xF2003, Key.key("arc:pylon")).color(net.kyori.adventure.text.format.NamedTextColor.BLACK), 87)
            at(-2, glyph(0xF5015, Key.key("arc:skills")).color(net.kyori.adventure.text.format.NamedTextColor.BLACK), 142)
            at(0, glyph(0xF5015, Key.key("arc:skills")).color(net.kyori.adventure.text.format.NamedTextColor.BLACK), 142)
            at(-1, DialogDecoration.Glyph(0xF9091, 142))
        }.shadowColor(ShadowColor.none())
        return PaperDialogButton.decoration(PaperDialogActionId.of(id), picture(Component.empty(), landscape), HALF)
    }

    private fun exit(button: PaperDialogButton, back: Boolean): PaperDialogButton {
        val label = if (back) "Назад" else "Закрыть"
        val face = frame(92) {
            at(-1, glyph(if (back) 0xE16A else 0xE169), 91)
            center(49, label, 0xffffff)
        }
        return button.copy(label = picture(text(if (back) "‹ Назад" else label), face), width = 92, tooltip = text(label))
    }

    fun present(screen: PaperDialogScreen, back: Boolean): PaperDialogScreen {
        if (!screen.id.startsWith("dungeon.")) return screen
        val wide = screen.columns == 1 && screen.buttons.none { it.id.value == "previous" || it.id.value == "next" }
        val buttons = buildList<PaperDialogButton> {
            var cardsStarted = false
            for (button in screen.buttons) {
                val id = button.id.value
                val firstCard = id.startsWith("dungeon_") && !cardsStarted
                if (firstCard) cardsStarted = true
                // Keep the pager on its own row, with the forward action always on the right.
                val nextOnly = id == "next" && lastOrNull()?.id?.value != "previous"
                if (!wide && size % 2 == 1 && (firstCard || id == "previous" || nextOnly || id == "books"))
                    add(filler("fill_$id"))
                if (nextOnly) add(filler("fill_previous"))
                add(action(button, wide = wide))
            }
            if (!wide && size % 2 == 1) add(filler("fill_tail"))
        }
        return screen.copy(title = title(screen.title), buttons = buttons, columns = if (wide) 1 else 2,
            body = screen.body.map { it.copy(width = minOf(it.width, GRID)) },
            inputs = screen.inputs.map { it.copy(width = minOf(it.width, GRID)) },
            numberInputs = screen.numberInputs.map { it.copy(width = minOf(it.width, GRID)) },
            exitButton = screen.exitButton?.let { exit(it, back) })
    }
}

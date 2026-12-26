package ru.arc.helpcenter

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor.WHITE
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.ui.ControlIcons

/** Every column in a native action grid takes its widest button. Keep the whole grid at 143 + 2 + 143. */
internal object PylonArt {
    const val ROW = 250
    const val HALF = 143
    const val NAME_WIDTH = 94
    const val EXIT = 92
    const val GREEN = 0xE164
    const val BOOK = 0xE165
    const val GOLD = 0xE166
    const val WOOD = 0xE167
    const val RED = 0xE168
    const val BLUE = 0xE16E
    const val CREAM = 0xFFE6A5
    const val MINT = 0x99F1C9
    const val PROSE = 0xF4EEE0
    const val AMBER = 0xFFD579
    const val CYAN = 0x96E9F2
    const val CORAL = 0xFF9480
    private const val BASE = 0xF2000
    private const val ICON = 0xF3000
    private const val LARGE = 0x200
    private const val GRID = 0x400
    private const val TINY = 0x600
    private const val HALF_LEARNED = 0xE1D0
    private const val HALF_ROW = 0xE1D1
    private const val HALF_FACTS = 0xE1D2
    private const val PREVIOUS = 0xE1D3
    private const val NEXT = 0xE1D4
    private const val HALF_GREEN = 0xE1D5
    private const val HALF_BLUE = 0xE1D6
    private const val HALF_WOOD = 0xE1D7
    private val theme = DialogDecoration.library()
    private val font: Key = Key.key("arc:pylon")
    private val controls: Key = Key.key("arc:fishing")
    private val plain = TextDecoration.values().associateWith { TextDecoration.State.FALSE }

    /** Ink ends at the last non-transparent column. Minecraft adds one pixel after scaling. */
    private data class Sprite(val index: Int, val ink: Int) {
        fun width(style: Int) = when (style) {
            LARGE -> ink * 3
            TINY -> (ink + 1) / 2
            else -> ink
        }
    }

    private val sprites = requireNotNull(javaClass.getResourceAsStream("/pylon/illustrations.tsv"))
        .bufferedReader(Charsets.UTF_8).useLines { rows ->
            rows.associate {
                val (id, index, ink) = it.split('\t')
                id to Sprite(index.toInt(), ink.toInt())
            }
        }

    fun listName(ref: String, name: String): String =
        fit(PylonNames.short(ref, name) ?: name, NAME_WIDTH)

    fun text(value: String, color: Int = PROSE): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun glyph(point: Int, family: Key = font) =
        Component.text(String(Character.toChars(point)), WHITE).font(family).decorations(plain)
            .shadowColor(ShadowColor.none())

    private fun frame(width: Int, draw: DialogDecoration.Row.() -> Unit): Component =
        theme.buttonLabel(width, draw).color(WHITE).decoration(TextDecoration.ITALIC, false)

    private fun panel(lines: Int, fallback: Component, width: Int = 248, draw: DialogDecoration.Row.(Int) -> Unit): PaperDialogBody {
        // The client re-wraps at the measured width. Reserve the bitmap's last 1px advance
        // even when a later negative spacer returns to an earlier column.
        val content = List(lines) { row -> frame(width + 5) { draw(row) } }
        return PaperDialogBody(pylonPicture(fallback, Component.join(JoinConfiguration.newlines(), content)), width + 12)
    }

    private fun DialogDecoration.Row.icon(x: Int, ref: String, style: Int = 0, hint: Component? = null) {
        val sprite = sprites[ref] ?: sprites.getValue("book")
        val size = when (style) { LARGE -> 48; TINY -> 8; else -> 16 }
        val ink = sprite.width(style)
        val icon = glyph(ICON + style + sprite.index)
        at(x + (size - ink) / 2, if (hint == null) icon else icon.hoverEvent(hint), ink + 1)
    }

    fun width(s: String) = DialogTextLayout.naturalWidth(text(s)) ?: Int.MAX_VALUE

    /** Never guess the advance of a player-entered character. The full value stays in the input. */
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

    fun wrap(s: String, max: Int, measure: (String) -> Int = ::width): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in s.split(' ')) {
            val joined = if (line.isEmpty()) word else "$line $word"
            if (measure(joined) <= max) line = joined else {
                if (line.isNotEmpty()) lines.add(line)
                line = fit(word, max)
            }
        }
        if (line.isNotEmpty()) lines.add(line)
        return lines
    }

    private fun DialogDecoration.Row.write(x: Int, s: String, color: Int = PROSE) {
        val label = text(s, color)
        DialogTextLayout.naturalWidth(label)?.let { at(x, label, it) }
    }

    private fun DialogDecoration.Row.center(x: Int, s: String, color: Int = PROSE) =
        write(x - width(s) / 2, s, color)

    fun title(value: String) = frame(258) {
        at(0, glyph(BASE), 255)
        center(127, fit(value, 170), CREAM)
    }

    fun header(snapshot: PylonSnapshot, section: String, research: PylonResearch? = null,
               hasBasics: Boolean = false, hasResearch: Boolean = true): PaperDialogBody {
        val known = !snapshot.needsProfile
        val learned = snapshot.researches.count { it.learned }
        val total = snapshot.researches.size
        val study = research != null
        val price = research?.cost?.takeIf { it >= 0 }
        val done = known && research?.learned == true
        val fallback = when {
            !known -> "Для изучения зайдите на Survival."
            !study -> "Изучено $learned из $total · У вас ${pylonPoints(snapshot.points)}"
            done -> "Изучено · ${research.items.size} ${pylonItemUnit(research.items.size)}"
            price != null -> "Технология · ${pylonPoints(price)}     У вас ${pylonPoints(snapshot.points)}"
            else -> "Цена пока неизвестна"
        }
        return panel(2, text(fallback), 288) { line ->
            if (line == 0) {
                at(0, glyph(BASE + 1), 145)
                at(144, glyph(BASE + 2), 145)
                if (known && !study && total > 0) {
                    center(51, fit("Изучено $learned / $total", 89), MINT)
                    val n = when (learned) {
                        0 -> 0
                        total -> 17
                        else -> ((learned * 17 + total / 2) / total).coerceIn(1, 16)
                    }
                    at(8, glyph(BASE + 3), 87)
                    if (n > 0) at(9, Component.text("\uE180".repeat(n), WHITE)
                        .font(controls).shadowColor(ShadowColor.none()), n * 5)
                } else center(51, if (known) "У вас" else "Первый вход", CREAM)
                icon(191, if (study) "book" else "points", GRID)
                center(245, when {
                    !study -> if (known) "Баланс" else "Режим"
                    done -> "Изучено"
                    else -> "Цена"
                }, CREAM)
            } else {
                if (!known) center(51, "на Survival", CYAN)
                else if (study) center(51, fit(pylonPoints(snapshot.points), 89), MINT)
                val right = when {
                    research == null -> if (known) pylonPoints(snapshot.points) else "Просмотр"
                    done -> "${research.items.size} ${pylonItemUnit(research.items.size)}"
                    price != null -> pylonPoints(price)
                    else -> "Неизвестна"
                }
                center(245, fit(right, 68), if (done) MINT else AMBER)
                // The embossed headings sit in the copper band below the second baseline.
                // A third text row would force a scrollbar at 320 × 240.
                fun lettering(x: Int, s: String) {
                    val letters = "АБВГДЕЖЗИКЛМНОПРСТУФХЦЧШЩЫЯ"
                    s.forEachIndexed { index, ch ->
                        val slot = letters.indexOf(ch)
                        if (slot >= 0) at(x + index * 6, glyph(BASE + 64 + slot), 6)
                    }
                }
                lettering(36, section)
                when {
                    study || hasBasics && !hasResearch -> lettering(198, "КРАФТ")
                    section == "ПОИСК" && hasResearch ->
                        lettering(171, if (hasBasics) "ЦЕНА ИЛИ КРАФТ" else "ЦЕНА ТЕХНОЛОГИИ")
                    hasResearch -> {
                        lettering(156, "ЦЕНА")
                        lettering(206, "ВЕЩИ")
                    }
                }
            }
        }
    }

    fun row(ref: String, name: String, status: String = "", learned: Boolean = false) = frame(ROW) {
        at(-1, glyph(BASE + if (learned) 5 else 4), 249)
        icon(6, ref)
        val tail = fit(status, 58)
        val right = 232 - width(tail)
        val limit = right - 32 - if (tail.isEmpty()) 1 else 6
        write(32, shortName(ref, name, limit), if (learned) MINT else 0xFFFFFF)
        write(right, tail, if (learned) MINT else AMBER)
        write(238, "›", MINT)
    }

    // Never lose a purifier's tier, or the choice between two distinct parts. The row
    // tooltip and article always keep the complete installed name.
    private fun shortName(id: String, name: String, limit: Int): String {
        if (width(name) <= limit) return name
        val short = when {
            id == "minecraft:repeater" -> "Повторитель"
            id == "pylon:internal_combustion_engine" -> "Двигатель (ДВС)"
            id == "pylon:fluid_pipe_steel" -> "Стальная труба"
            id == "pylon:fluid_tank_casing_igneous_composite" -> "Секция магматического бака"
            "hydraulic_purifier" in id -> name.replace(" гидрожидкости", "")
            else -> name
        }
        return fit(short, limit)
    }

    fun entry(ref: String, name: String, learned: Boolean) = frame(HALF) {
        at(-1, glyph(if (learned) HALF_LEARNED else HALF_ROW, controls), HALF - 1)
        icon(8, ref)
        write(34, listName(ref, name), if (learned) MINT else 0xFFFFFF)
        write(131, "›", MINT)
    }

    fun facts(status: String, count: Int, learned: Boolean) = frame(HALF) {
        at(-1, glyph(HALF_FACTS, controls), HALF - 1)
        center(23, fit(status, 43), if (learned) MINT else AMBER)
        center(76, count.toString(), CREAM)
        at(106, glyph(BASE + 6), 35)
        icon(115, "chest")
    }

    fun halfControl(label: String, background: Int, ref: String?) = frame(HALF) {
        val skin = when (background) {
            GREEN -> HALF_GREEN
            WOOD, GOLD -> HALF_WOOD
            else -> HALF_BLUE
        }
        at(-1, glyph(skin, controls), HALF - 1)
        if (ref != null) icon(6, ref)
        center(70, fit(label, 82), 0xFFFFFF)
    }

    fun turn(previous: Boolean, page: Int) = frame(HALF) {
        at(-1, glyph(if (previous) PREVIOUS else NEXT, controls), HALF - 1)
        center(if (previous) 76 else 63, "Страница $page", CREAM)
    }

    fun control(label: String, background: Int, ref: String? = null) = frame(ROW) {
        at(-1, glyph(background, controls), 249)
        if (ref != null) icon(6, ref)
        center(123, fit(label, 183), 0xFFFFFF)
    }

    fun exit(back: Boolean) = frame(EXIT) {
        at(-1, glyph(if (back) 0xE16A else 0xE169, controls), EXIT - 1)
        center(49, if (back) "Назад" else "Закрыть", 0xFFFFFF)
    }

    fun card(item: PylonItem, research: PylonResearch?, status: String, hover: HoverEvent<*>?): PaperDialogBody {
        val longName = width(item.name) > 170
        val group = research?.name ?: if (item.isFluid) "Жидкость" else "Базовый предмет"
        val heading = if (longName) item.name else group
        val headingLines = wrap(heading, 147)
        val about = wrap(item.about.orEmpty(), 147)
        val first = (7 - headingLines.size - about.size).coerceAtLeast(0) / 2
        val fallback = listOf(heading, item.about.orEmpty(), if (longName) group else item.originalName, status)
            .filter(String::isNotBlank).joinToString("\n")
        val body = panel(10, text(fallback)) { line ->
            when (line) {
                0 -> {
                    at(0, glyph(BASE + 7), 249)
                    icon(18, item.id, LARGE)
                }
                8 -> center(124, fit(if (longName) group else item.originalName, 226), CYAN)
                9 -> center(124, fit(status, 227), AMBER)
            }
            headingLines.getOrNull(line - first)?.let { write(90, it, CREAM) }
            about.getOrNull(line - first - headingLines.size - 1)?.let { write(90, it) }
        }
        return if (hover == null) body else body.copy(text = body.text.hoverEvent(hover))
    }

    fun recipe(recipe: PylonRecipe, page: Int, total: Int): PaperDialogBody {
        // Six rows fit between the brass rules. The largest mixture puts its seventh
        // ingredient (liquid) in the footer, next to the output, so neither is hidden.
        val liquid = recipe.ingredients.getOrNull(6)
        val parts = recipe.ingredients.take(6)
        val grid = recipe.shape.isNotEmpty()
        val portrait = !grid && parts.all { width(it.name) + width(it.quantity) <= 145 }
        val left = if (grid || portrait) 78 else 10
        val names = parts.map { wrap(it.name, 223 - left - width(it.quantity)) }
        val expanded = names.sumOf { it.size } <= 6
        val legend = parts.flatMapIndexed { i, part ->
            val limit = 223 - left - width(part.quantity)
            val labels = if (expanded) names[i] else listOf(shortName(part.id, part.name, limit))
            labels.mapIndexed { n, name -> Triple(part, name, n == 0) }
        }
        val start = 2 + (6 - legend.size + 1) / 2
        return panel(10, recipeText(recipe)) { line ->
            if (line == 0) {
                at(0, glyph(BASE + 8), 249)
                center(124, fit(recipe.station, 202), CREAM)
            }
            if (line == 1 && portrait) icon(16, recipe.result, LARGE)
            if (line in 2..6 && line % 2 == 0 && grid) {
                val shape = recipe.shape[(line - 2) / 2]
                for (col in 0..2) {
                    val x = 13 + col * 18
                    at(x, glyph(BASE + 9), 19)
                    val part = shape[col].digitToIntOrNull()?.let { recipe.ingredients[it - 1] } ?: continue
                    icon(x + 1, part.id, GRID, text(part.label, CREAM))
                }
            }
            legend.getOrNull(line - start)?.let { (part, name, first) ->
                val hint = text(part.label, CREAM)
                if (first) {
                    icon(left, part.id, TINY, hint)
                    write(239 - width(part.quantity), part.quantity, AMBER)
                }
                at(left + 12, text(name).hoverEvent(hint), width(name))
            }
            if (line == 4 && parts.isEmpty()) write(80, when (recipe.result) {
                "fluid:pylon:liquid_xp" -> "1 очко опыта"
                "fluid:pylon:water" -> "Источник воды снизу"
                else -> "Без расходников"
            }, MINT)
            if (line == 9) {
                val output = when {
                    width(recipe.resultName) > 170 -> recipe.resultName
                    recipe.chance != null -> "Шанс около ${recipe.chance} % · ${recipe.amount}"
                    else -> "Выход · ${recipe.amount}"
                }
                when {
                    liquid != null -> {
                        icon(10, liquid.id, TINY)
                        write(22, liquid.label, AMBER)
                        write(237 - width(output), output, MINT)
                    }
                    total == 1 || width(recipe.resultName) > 170 -> center(124, fit(output, 228), MINT)
                    else -> {
                        val position = "${page + 1} / $total"
                        write(11, fit(output, 181), MINT)
                        write(237 - width(position), position, CREAM)
                    }
                }
            }
        }
    }

    fun recipeText(recipe: PylonRecipe): Component = Component.join(JoinConfiguration.newlines(), buildList {
        add(text(recipe.station, CREAM))
        recipe.shape.forEach { cells ->
            add(text(cells.map { if (it == ' ') "·" else it.toString() }.joinToString("   "), CYAN))
        }
        recipe.ingredients.forEachIndexed { i, part ->
            val prefix = if (recipe.shape.isEmpty()) "" else "${i + 1}. "
            add(text(prefix + part.label))
        }
        val chance = recipe.chance?.let { " · Шанс около $it %" }.orEmpty()
        add(text("${recipe.output}$chance", MINT))
    })

    fun guide(caption: String): PaperDialogBody = panel(10, text(
        "Наведите лупу на камень, песок или палку на земле в пределах 5 блоков.\n" +
            "Удерживайте ПКМ 3 секунды на одной цели. Затем смените материал.\n" +
            "Блок или предмет расходуется.\n$caption"
    )) { line ->
        when (line) {
            0 -> {
                at(0, glyph(BASE + 7), 249)
                icon(18, "loupe", LARGE)
                write(90, "Лупа · до 5 блоков", CREAM)
            }
            1 -> write(90, "Например, изучите")
            2 -> {
                icon(90, "minecraft:stone", TINY)
                write(103, "Камень")
                icon(158, "minecraft:sand", TINY)
                write(171, "Песок")
            }
            3 -> {
                icon(90, "minecraft:stick", TINY)
                write(103, "Палка на земле")
            }
            5 -> {
                write(90, "Держите")
                at(136, ControlIcons.render("ПКМ"), 25)
                write(166, "3 сек.", MINT)
            }
            6 -> write(90, "Не уводите прицел.", CYAN)
            8 -> center(124, "Блок или предмет расходуется", CORAL)
            9 -> center(124, fit(caption, 226), CREAM)
        }
    }

    fun methods(entry: PylonRecipe): List<PaperDialogBody> {
        // Keep each step together. The keycap is 25 px, wider than the three letters of ПКМ.
        fun advance(s: String) = width(s) + (s.split("ПКМ").size - 1) * (25 - width("ПКМ"))
        val pages = mutableListOf<MutableList<List<String>>>(mutableListOf())
        for (note in entry.notes) {
            val lines = wrap(note, 224, ::advance)
            if (pages.last().sumOf { it.size } + lines.size > 6) pages.add(mutableListOf())
            pages.last().add(lines)
        }
        return pages.map { notes ->
            val breaks = 6 - notes.sumOf { it.size }
            val lines = buildList {
                notes.forEachIndexed { i, note ->
                    if (i in 1..breaks) add("")
                    addAll(note)
                }
            }
            val start = 2 + (6 - lines.size + 1) / 2
            val fallback = text(entry.station + "\n" + lines.joinToString("\n") + "\n" + entry.output)
            panel(10, fallback) { line ->
                if (line == 0) {
                    at(0, glyph(BASE + 8), 249)
                    center(124, fit(entry.station, 202), CREAM)
                }
                lines.getOrNull(line - start)?.takeIf(String::isNotEmpty)?.let {
                    val size = advance(it)
                    at(124 - size / 2, ControlIcons.render(text(it)), size)
                }
                if (line == 9) center(124, fit(entry.output, 226), MINT)
            }
        }
    }

    fun caption(name: String, description: String): PaperDialogBody {
        val lines = listOf(text(fit(name, 225), CREAM), text(description))
        return panel(2, text("$name\n$description")) { i ->
            if (i == 0) at(0, glyph(0xE190, controls), 249)
            val label = lines[i]
            val advance = DialogTextLayout.naturalWidth(label) ?: return@panel
            at(124 - advance / 2, label, advance)
        }
    }
}

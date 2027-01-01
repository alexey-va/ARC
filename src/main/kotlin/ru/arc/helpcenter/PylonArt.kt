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
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.ui.ControlIcons

/** Every column in a native action grid takes its widest button. Keep the whole grid at 143 + 2 + 143. */
internal object PylonArt {
    const val ROW = 250
    const val HALF = 143
    const val NAME_WIDTH = 94
    // At x=-1 the row and entry skins end their dividers just before x=30 and x=34.
    private const val NAME_GAP = 4 // One space in the default Minecraft font.
    private const val ROW_NAME_X = 30 + NAME_GAP
    private const val ENTRY_NAME_X = 34 + NAME_GAP
    private const val ENTRY_ARROW_X = ENTRY_NAME_X + NAME_WIDTH + 2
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

    // A native dialog caption cannot embed an ItemStack. Keep the client's
    // chest UVs in the pack and draw each face as one tinted run of strips.
    private fun DialogDecoration.Row.chest(x: Int, ender: Boolean, style: Int, hint: Component?) {
        val tiny = style == TINY
        val half = if (tiny) 3 else 6
        val left = x + if (tiny) 1 else 2
        val mode = when (style) { GRID -> 1; TINY -> 2; else -> 0 }
        val base = 0xF4000 + (if (ender) 256 else 0) + mode * 64
        fun face(start: Int, dx: Int, count: Int, tint: Int, advance: Int = count + 1) {
            val strip = buildString {
                repeat(count) { i ->
                    if (i > 0) appendCodePoint(0xF47FF)
                    appendCodePoint(base + start + i)
                }
            }
            val image = Component.text(strip, TextColor.color(tint)).font(font).decorations(plain)
                .shadowColor(ShadowColor.none())
            at(left + dx, if (hint == null) image else image.hoverEvent(hint), advance)
        }
        face(0, 0, half * 2, 0xFFFFFF)
        for (start in listOf(16, 32)) {
            face(start, 0, half, 0xBABABA)
            face(start + half, half, half, 0x858585)
        }
        face(48, half + if (tiny) 1 else 2, 1, 0xFFFFFF)
    }

    private fun DialogDecoration.Row.icon(x: Int, ref: String, style: Int = 0, hint: Component? = null) {
        val sprite = sprites[ref] ?: sprites.getValue("book")
        val size = when (style) { LARGE -> 48; TINY -> 8; else -> 16 }
        val ink = sprite.width(style)
        val left = x + (size - ink) / 2
        fun part(offset: Int, dx: Int, width: Int, tint: Int? = null) {
            val icon = glyph(ICON + style + sprite.index + offset)
            val image = if (tint == null) icon else icon.color(TextColor.color(tint))
            at(left + dx, if (hint == null) image else image.hoverEvent(hint), width + 1)
        }
        when (ref) {
            "minecraft:chest", "minecraft:ender_chest" -> chest(x, ref == "minecraft:ender_chest", style, hint)
            "minecraft:potion" -> {
                // The only vanilla potion in this catalogue is Healing.
                part(1, 0, 12 * size / 16, 0xF82423)
                part(0, 0, ink)
            }
            else -> part(0, 0, ink)
        }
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
        // H2 pushes the legs of Д into the lower brass rim on this sign.
        val heading = DialogHeading.H3.apply(text(if (value == "Завод") "ЗАВОД" else value, CREAM))
        val width = DialogTextLayout.naturalWidth(heading)
        if (width != null && width in 1..170) at(127 - width / 2, heading, width)
        else center(127, fit(value, 170), CREAM)
    }

    private val pointSprite = sprites.getValue("points")
    private val pointWidth = pointSprite.width(TINY) + 1
    private fun pointGlyph() = glyph(ICON + TINY + pointSprite.index)

    fun points(count: Long, illustrated: Boolean): Component {
        val fallback = text(pylonPoints(count), AMBER)
        return if (!illustrated) fallback else pylonPicture(fallback,
            text("$count ", AMBER).append(pointGlyph()))
    }

    private fun DialogDecoration.Row.sum(x: Int, count: Long) {
        write(x, count.toString(), AMBER)
        at(x + width(count.toString()) + 2, pointGlyph(), pointWidth)
    }

    private fun sumWidth(count: Long) = width(count.toString()) + 2 + pointWidth

    /** Keep meaning and unit together even if the proxy applies the pack between clicks. */
    fun pointControl(label: String, count: Long, background: Int, ref: String?, half: Boolean): Component {
        val size = if (half) HALF else ROW
        return frame(size) {
            val skin = if (!half) background else if (background == GREEN) HALF_GREEN else HALF_BLUE
            at(-1, glyph(skin, controls), size - 1)
            if (ref != null) icon(6, ref)
            val left = if (ref == null) 7 else 29
            val space = size - left - 11
            val number = sumWidth(count)
            val caption = fit(label, space - number - 4)
            val start = left + (space - width(caption) - 4 - number) / 2
            write(start, caption, 0xFFFFFF)
            sum(start + width(caption) + 4, count)
        }
    }

    fun row(ref: String, name: String, status: String = "", learned: Boolean = false) = frame(ROW) {
        at(-1, glyph(BASE + if (learned) 5 else 4), 249)
        icon(6, ref)
        val statusEnd = 232
        val statusGap = 6
        val tail = fit(status, (statusEnd - ROW_NAME_X - statusGap - width(name)).coerceIn(58, 84))
        val right = statusEnd - width(tail)
        val limit = right - ROW_NAME_X - if (tail.isEmpty()) 1 else statusGap
        write(ROW_NAME_X, shortName(ref, name, limit), if (learned) MINT else 0xFFFFFF)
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

    fun entry(ref: String, name: String, learned: Boolean, price: Long?) = frame(HALF) {
        at(-1, glyph(if (learned) HALF_LEARNED else HALF_ROW, controls), HALF - 1)
        when {
            learned -> center(15, "✔", MINT)
            price != null && sumWidth(price) <= 25 -> sum((31 - sumWidth(price)) / 2, price)
            else -> icon(8, ref)
        }
        write(ENTRY_NAME_X, listName(ref, name), if (learned) MINT else 0xFFFFFF)
        write(ENTRY_ARROW_X, "›", MINT)
    }

    fun halfControl(label: String, background: Int, ref: String?) = frame(HALF) {
        val skin = when (background) {
            GREEN -> HALF_GREEN
            WOOD, GOLD -> HALF_WOOD
            else -> HALF_BLUE
        }
        at(-1, glyph(skin, controls), HALF - 1)
        if (ref != null) icon(6, ref)
        center(if (ref == null) 70 else 78, fit(label, if (ref == null) 116 else 99), 0xFFFFFF)
    }

    fun control(label: String, background: Int, ref: String? = null) = frame(ROW) {
        at(-1, glyph(background, controls), 249)
        if (ref != null) icon(6, ref)
        center(123, fit(label, 183), 0xFFFFFF)
    }

    fun card(
        item: PylonItem, research: PylonResearch?, status: String, hover: HoverEvent<*>?,
        snapshot: PylonSnapshot? = null,
    ): PaperDialogBody {
        val group = research?.name ?: if (item.isFluid) "Жидкость" else "Базовый предмет"
        val heading = when {
            width(item.name) > 170 -> item.name
            group == item.name -> "Назначение"
            else -> group
        }
        val price = research?.cost?.takeIf { it >= 0 && (!research.learned || snapshot?.needsProfile == true) }
        val points = snapshot?.takeUnless { it.needsProfile }?.points
        val summary = when {
            points == null -> price?.let { "Цена ${pylonPoints(it)}" }
            price == null -> "У вас ${pylonPoints(points)}"
            else -> "Цена ${pylonPoints(price)} · У вас ${pylonPoints(points)}"
        }
        val fallback = listOfNotNull(heading, item.about, status, summary)
            .filter(String::isNotBlank).joinToString("\n")
        val body = illustratedCard(item.id, heading, item.about.orEmpty(), status, text(fallback)) {
            totals(price, points)
        }
        return if (hover == null) body else body.copy(text = body.text.hoverEvent(hover))
    }

    private fun illustratedCard(
        ref: String, heading: String, description: String, status: String, fallback: Component,
        footer: DialogDecoration.Row.() -> Unit,
    ): PaperDialogBody {
        val headingLines = wrap(heading, 147)
        val about = wrap(description, 147)
        val first = (7 - headingLines.size - about.size).coerceAtLeast(0) / 2
        return panel(10, fallback) { line ->
            when (line) {
                0 -> {
                    at(0, glyph(BASE + 7), 249)
                    icon(18, ref, LARGE)
                }
                8 -> center(124, fit(status, 226), CYAN)
                9 -> footer()
            }
            headingLines.getOrNull(line - first)?.let { write(90, it, CREAM) }
            about.getOrNull(line - first - headingLines.size - 1)?.let { write(90, it) }
        }
    }

    private fun DialogDecoration.Row.totals(price: Long?, points: Long?, note: String = "") {
        val priceWidth = if (price == null) 0 else width("Цена ") + sumWidth(price)
        val balanceWidth = if (points == null) 0 else width("У вас ") + sumWidth(points)
        val gap = if (price != null && points != null) width("    ·    ") else 0
        val span = priceWidth + gap + balanceWidth + width(note)
        var x = 124 - span / 2
        if (span > 226) {
            val summary = listOfNotNull(price?.let { "Цена $it" }, points?.let { "У вас $it" }).joinToString(" · ")
            center(124, fit(summary, 226), AMBER)
            return
        }
        if (price != null) {
            write(x, "Цена ")
            sum(x + width("Цена "), price)
            x += priceWidth
        }
        if (gap > 0) {
            write(x, "    ·    ")
            x += gap
        }
        if (points != null) {
            write(x, "У вас ")
            sum(x + width("У вас "), points)
            x += balanceWidth
        }
        if (note.isNotEmpty()) write(x, note, CYAN)
    }

    /** Keep the compact summary above long lists, which scroll on small screens. */
    fun research(
        research: PylonResearch, snapshot: PylonSnapshot, rows: Int, purpose: String, status: String, fallback: Component,
    ): PaperDialogBody {
        val learned = !snapshot.needsProfile && research.learned
        val price = research.cost?.takeIf { it >= 0 && !learned }
        val points = snapshot.points.takeUnless { snapshot.needsProfile }
        if (rows <= 3) {
            return illustratedCard("tech/${research.id}", "Что можно сделать", purpose, status, fallback) {
                totals(price, points)
            }
        }
        if (rows <= 5) {
            val description = wrap(purpose, 220)
            return panel(4, fallback) { line ->
                if (line == 0) at(0, glyph(0xE191, controls), 249)
                description.getOrNull(line)?.let { center(124, it, CREAM) }
                if (line == 2) center(124, status, CYAN)
                if (line == 3) totals(price, points)
            }
        }
        return strip(purpose, fallback) {
            totals(price, points, when {
                snapshot.needsProfile -> "  ·  Изучение на Выживании"
                learned -> "  ·  Изучено"
                else -> ""
            })
        }
    }

    fun overview(instruction: String, snapshot: PylonSnapshot, fallback: Component) = strip(instruction, fallback) {
        if (snapshot.needsProfile) center(124, "Для изучения зайдите на Выживание.", CYAN)
        else {
            val count = "Изучено ${snapshot.researches.count { it.learned }} из ${snapshot.researches.size}"
            val balance = "    ·    У вас "
            val x = 124 - (width(count + balance) + sumWidth(snapshot.points)) / 2
            write(x, count, MINT)
            write(x + width(count), balance)
            sum(x + width(count + balance), snapshot.points)
        }
    }

    private fun strip(title: String, fallback: Component, footer: DialogDecoration.Row.() -> Unit) =
        panel(2, fallback) { line ->
            if (line == 0) {
                at(0, glyph(0xE190, controls), 249)
                center(124, title, CREAM)
            } else footer()
        }

    private val anySlots = listOf("Положите материалы", "в любые ячейки верстака")

    private fun emptyInput(recipe: PylonRecipe) = when (recipe.result) {
        "fluid:pylon:liquid_xp" -> "1 очко опыта"
        "fluid:pylon:water" -> "Источник воды снизу"
        else -> "Без расходников"
    }

    private fun resultCaption(recipe: PylonRecipe, available: Int = 240): String =
        "Результат · ${recipe.output}".takeIf { width(it) <= available } ?: recipe.output

    private fun PylonIngredient.hint() = if (hasGuide) text(label, CREAM) else null

    /** Four rows of actions leave seven text lines in a 320 × 240 dialog. */
    private fun largeBatch(recipe: PylonRecipe): PaperDialogBody {
        val pairs = recipe.ingredients.chunked(2)
        val right = pairs.maxOf { width(it.getOrNull(1)?.label.orEmpty()) }
        // Each side needs a 2px margin and 12px for the icon. Keep at least 4px between cells.
        val split = minOf(147, 274 - right)
        return panel(7, recipeText(recipe), 288) { line ->
            if (line == 0) {
                at(20, glyph(0xE190, controls), 249)
                center(144, recipe.station, CREAM)
            }
            if (line == 1) center(144, resultCaption(recipe, 236), MINT)
            pairs.getOrNull(line - 3)?.forEachIndexed { column, part ->
                val x = if (column == 0) 2 else split
                val hint = part.hint()
                icon(x, part.id, TINY, hint)
                at(x + 12, text(part.label).hoverEvent(hint), width(part.label))
            }
        }
    }

    /** A shapeless recipe has no required pattern. Show one example, one unit per slot. */
    internal fun displayGrid(recipe: PylonRecipe): List<String> {
        if (!recipe.shapeless) return recipe.shape
        val units = buildString {
            recipe.ingredients.forEachIndexed { index, part ->
                val count = part.amount.toIntOrNull() ?: return emptyList()
                if (count !in 1..(9 - length)) return emptyList()
                repeat(count) { append('1' + index) }
            }
        }
        if (units.isEmpty()) return emptyList()
        val cells = CharArray(9) { ' ' }
        val slots = when (units.length) {
            1 -> intArrayOf(4)
            2 -> intArrayOf(3, 5)
            3 -> intArrayOf(3, 4, 5)
            4 -> intArrayOf(0, 1, 3, 4)
            else -> IntArray(units.length) { it }
        }
        slots.forEachIndexed { index, slot -> cells[slot] = units[index] }
        return cells.concatToString().chunked(3)
    }

    fun recipe(recipe: PylonRecipe, purpose: String = ""): PaperDialogBody {
        val parts = recipe.ingredients
        val layout = displayGrid(recipe)
        val grid = layout.isNotEmpty()
        if (!grid && parts.size >= 6 && recipe.notes.isNotEmpty()) return largeBatch(recipe)
        val portrait = !grid && parts.all { width(it.name) + width(it.quantity) <= 145 }
        val left = if (grid || portrait) 78 else 10
        val names = parts.map { wrap(it.name, 223 - left - width(it.quantity)) }
        val expanded = names.sumOf { it.size } <= 6
        val legend = parts.flatMapIndexed { i, part ->
            val limit = 223 - left - width(part.quantity)
            val labels = if (expanded) names[i] else listOf(shortName(part.id, part.name, limit))
            labels.mapIndexed { n, name -> Triple(part, name, n == 0) }
        }
        // A controller has six different inputs. Keep its placement rule above the grid.
        val compact = recipe.shapeless && (purpose.isNotBlank() || legend.size > 4)
        val heading = if (compact) "${recipe.station} · любые ячейки" else recipe.station
        val instruction = when {
            purpose.isNotBlank() -> purpose.lines().flatMap { wrap(it, 236 - left) }.takeIf { it.size + legend.size <= 6 }.orEmpty()
            recipe.shapeless && !compact -> anySlots
            else -> emptyList()
        }
        val start = 2 + (6 - instruction.size - legend.size + 1) / 2
        return panel(10, recipeText(recipe, purpose = purpose)) { line ->
            if (line == 0) {
                at(0, glyph(BASE + 8), 249)
                center(124, fit(heading, 202), CREAM)
            }
            if (line == 1 && portrait) icon(16, recipe.result, LARGE)
            if (line in 2..6 && line % 2 == 0 && grid) {
                val shape = layout[(line - 2) / 2]
                for (col in 0..2) {
                    val x = 13 + col * 18
                    at(x, glyph(BASE + 9), 19)
                    val part = shape[col].digitToIntOrNull()?.let { recipe.ingredients[it - 1] } ?: continue
                    icon(x + 1, part.id, GRID, part.hint())
                }
            }
            legend.getOrNull(line - start)?.let { (part, name, first) ->
                val hint = part.hint()
                if (first) {
                    icon(left, part.id, TINY, hint)
                    write(239 - width(part.quantity), part.quantity, AMBER)
                }
                at(left + 12, text(name).hoverEvent(hint), width(name))
            }
            instruction.getOrNull(line - (8 - instruction.size))?.let { write(left, it, CYAN) }
            if (line == 4 && parts.isEmpty()) write(80, emptyInput(recipe), MINT)
            if (line == 9) {
                when {
                    recipe.chance != null -> {
                        val chance = "Шанс около ${recipe.chance} %"
                        write(11, resultCaption(recipe, 226 - width(chance) - 6), MINT)
                        write(237 - width(chance), chance, AMBER)
                    }
                    else -> center(124, resultCaption(recipe), MINT)
                }
            }
        }
    }

    fun recipeText(recipe: PylonRecipe, showExample: Boolean = true, purpose: String = ""): Component = Component.join(JoinConfiguration.newlines(), buildList {
        val layout = if (showExample) displayGrid(recipe) else recipe.shape
        val example = recipe.shapeless && layout.isNotEmpty()
        val inline = purpose.isNotBlank() && '\n' !in purpose && !example && width(purpose) + width(recipe.station) + 18 <= 252
        add(text(when {
            example -> "${recipe.station} · Пример раскладки"
            inline -> "${recipe.station} · $purpose"
            else -> recipe.station
        }, CREAM))
        layout.forEach { cells ->
            add(text(cells.map { if (it == ' ') "·" else it.toString() }.joinToString("   "), CYAN))
        }
        recipe.ingredients.forEachIndexed { i, part ->
            val prefix = if (layout.isEmpty()) "" else "${i + 1}. "
            add(text(prefix + part.label))
        }
        if (recipe.ingredients.isEmpty()) add(text(emptyInput(recipe)))
        if (recipe.shapeless) add(text(anySlots.joinToString(" "), CYAN))
        if (purpose.isNotBlank() && !inline) add(text(purpose, CYAN))
        add(text(resultCaption(recipe, 252), MINT))
        recipe.chance?.let { add(text("Шанс около $it %", AMBER)) }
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

    fun methods(entry: PylonRecipe) = instructions(entry.station, entry.notes, resultCaption(entry))

    fun material(part: PylonIngredient, source: PylonMaterial) =
        instructions(source.station, listOf(source.steps), "Нужно · ${part.label}").single()

    private fun instructions(station: String, steps: List<String>, output: String): List<PaperDialogBody> {
        // Keep each step together. The keycap is 25 px, wider than the three letters of ПКМ.
        fun advance(s: String) = width(s) + (s.split("ПКМ").size - 1) * (25 - width("ПКМ"))
        val pages = mutableListOf<MutableList<List<String>>>(mutableListOf())
        for (note in steps) {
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
            val fallback = text(station + "\n" + lines.joinToString("\n") + "\n" + output)
            panel(10, fallback) { line ->
                if (line == 0) {
                    at(0, glyph(BASE + 8), 249)
                    center(124, fit(station, 202), CREAM)
                }
                lines.getOrNull(line - start)?.takeIf(String::isNotEmpty)?.let {
                    val size = advance(it)
                    at(124 - size / 2, ControlIcons.render(text(it)), size)
                }
                if (line == 9) center(124, output, MINT)
            }
        }
    }

    fun caption(name: String, description: String) =
        strip(fit(name, 225), text("$name\n$description")) { center(124, description) }
}

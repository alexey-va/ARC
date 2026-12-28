package ru.arc.ui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogTextLayout
import java.util.regex.Pattern

/** For authored instructions only. Call before inserting names, commands or other player-supplied values. */
internal object ControlIcons {
    private fun mouse(ru: String, en: String, stem: String, side: String) =
        "$ru|$en|$side[ -](?:mouse[ -])?(?:click|button)|" +
            "$stem(?:ый|ий|ым|им|ого|его|ом|ем)\\h+(?:клик(?:а|ом|е)?|щелч(?:ок|ка|ком))|" +
            "$stem(?:ая|яя|ой|ей|ую|юю)\\h+кнопк(?:а|и|е|у|ой)(?:\\h+мыши)?"

    private enum class Control(val words: String, val point: Char, val advance: Int) {
        LMB(mouse("лкм", "lmb", "лев", "left"), '\uE53B', 25),
        RMB(mouse("пкм", "rmb", "прав", "right"), '\uE53C', 25),
        SHIFT("shift|шифт(?:а|ом)?", '\uE53D', 23),
        Q("(?-i:Q)", '\uE53E', 10),
        MMB(mouse("скм", "mmb", "средн", "middle"), '\uE53F', 25),
        CTRL("ctrl", '\uE5B4', 21),
        F("(?-i:F)", '\uE5B5', 10),
        ESC("esc(?:ape)?", '\uE5B6', 17),
        SPACE("space(?:bar)?|пробел(?:ом|а)?", '\uE5B7', 30),
        E("(?-i:E)", '\uE5B8', 10);

        private val glyph = Component.text(point, NamedTextColor.WHITE).font(Style.DEFAULT_FONT)
            .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, false)

        // The pack's translation is "%s". Clients without the pack see the original styled words.
        fun icon(words: String) = Component.translatable("arc.ui.control.${name.lowercase()}", words, glyph)
    }

    // Third-party legacy lore can only carry a bitmap. Bind just the leading mouse
    // key of an authored action, leaving descriptions and translated components alone.
    private fun leadingMouse(line: Component): Control? {
        if (line !is TextComponent) return null
        return when (line.content().firstOrNull()) {
            Control.LMB.point -> Control.LMB
            Control.RMB.point -> Control.RMB
            null -> line.children().firstOrNull()?.let(::leadingMouse)
            else -> null
        }
    }

    fun hasRawMouseHint(line: Component) = leadingMouse(line) != null

    fun bindMouseHint(line: Component): Component {
        val key = leadingMouse(line) ?: return line
        val hint = key.icon(if (key == Control.LMB) "ЛКМ" else "ПКМ")
        return line.replaceText { it.matchLiteral(key.point.toString()).once().replacement(hint) }
    }

    // Consume links and slash-command arguments as opaque ranges. Slashes between buttons are separators.
    private val controls = Pattern.compile(
        """(?iU)(?:\b[a-z][a-z0-9+.-]*://|\bwww\.)\S+|(?<!\w)/\w[^\n·—;]*|""" +
            """(?<![\w§&:])(?:${Control.entries.joinToString("|") { "(${it.words})" }})(?!\w)"""
    )
    private val beforeKey = Regex(
        """(?iU)(?:[·▶+•/]|\b(?:нажм(?:и|ите)|нажа(?:ть|тие|тием)|жми(?:те)?|зажм(?:и|ите)|удерживай(?:те)?|""" +
            """отпусти(?:те)?|клавиш[а-я]*|кнопк[а-я]*|повторное|обычная|press|hold|release))\h*[«"\[]?\h*$"""
    )
    private val afterKey = Regex("""(?iU)^[»"\]]?\h*(?:[—–·:→-]|[,/+]+\h*(?:лкм|пкм|скм|shift|ctrl|[qfe])\b)""")

    private data class Hit(val start: Int, val end: Int, val control: Control) {
        fun extraWidth(text: String, bold: Boolean): Int? {
            val words = Component.text(text.substring(start, end)).decoration(TextDecoration.BOLD, bold)
            return control.advance - (DialogTextLayout.naturalWidth(words) ?: return null)
        }
    }

    private fun hits(text: String) = sequence {
        val match = controls.matcher(text)
        while (match.find()) {
            val control = Control.entries.firstOrNull { match.start(it.ordinal + 1) >= 0 } ?: continue
            // In English menus "shift" can mean a work shift. Treat the lowercase
            // word as a key only in a binding or an explicit key instruction.
            val needsContext = match.end() - match.start() == 1 || control == Control.SPACE ||
                (control == Control.SHIFT && match.group() == "shift")
            if (needsContext) {
                val left = text.substring(maxOf(0, match.start() - 32), match.start())
                val right = text.substring(match.end(), minOf(text.length, match.end() + 24))
                if (left.trimEnd().lastOrNull()?.isDigit() == true ||
                    !beforeKey.containsMatchIn(left) && !afterKey.containsMatchIn(right)) continue
            }
            yield(Hit(match.start(), match.end(), control))
        }
    }

    // Bind trusted template words before MiniMessage inserts names, so a role literally called
    // "Q" remains readable even next to "нажми Q". Never search tag names or their arguments.
    private val templateKey = Regex("""(?U)<[^>]*>|\b(ЛКМ|ПКМ|Q)\b""")
    fun instruction(template: String, vararg fields: TagResolver): Component {
        val tags = mutableMapOf<String, TagResolver>()
        val marked = templateKey.replace(template) {
            val key = when (it.groupValues[1]) {
                "ЛКМ" -> Control.LMB
                "ПКМ" -> Control.RMB
                "Q" -> Control.Q
                else -> return@replace it.value
            }
            val tag = "arc_control_" + key.name.lowercase()
            tags.getOrPut(tag) { Placeholder.component(tag, key.icon(it.value)) }
            "<$tag>"
        }
        return MiniMessage.miniMessage().deserialize(marked, *fields, *tags.values.toTypedArray())
    }

    fun hasControl(text: String) = hits(text).any()
    fun render(text: String) = render(Component.text(text))

    /** Reserve the larger of the plain binding and the translated keycaps before laying out a panel. */
    fun bindingWidth(text: String): Int? {
        val keys = hits(text).iterator()
        if (!keys.hasNext()) return null
        val width = DialogTextLayout.naturalWidth(Component.text(text)) ?: return null
        var extra = 0
        for (key in keys) extra += key.extraWidth(text, false) ?: return null
        return width + extra.coerceAtLeast(0)
    }

    /** Already laid-out ArcCore tables have exact-width cells. Spend only a cell's own trailing
     * whitespace on the wider keycaps. Never move a divider, touch background glyphs or wrap a row. */
    fun body(component: Component): Component = render(component, framed = true)
    fun render(component: Component): Component = render(component, framed = false)

    private class Frame {
        private val whitespace = java.util.TreeMap<Int, Int>()
        private val spans = java.util.TreeMap<Int, Pair<Int, Boolean>>()
        val adjusted = mutableMapOf<Int, String>()

        fun record(start: Int, value: String, bold: Boolean) {
            if (value.isEmpty()) return
            spans[start] = start + value.length to bold
            if (value.codePointAt(0) !in 0xF0F01..0xF0F0A) return
            var width = 0
            for (at in value.indices step 2) {
                val point = value.codePointAt(at)
                if (point !in 0xF0F01..0xF0F0A) return
                width += 1 shl (point - 0xF0F01)
            }
            whitespace[start] = width
        }

        fun fit(text: String, matches: Iterator<Hit>): Iterator<Hit> {
            if (whitespace.isEmpty()) return matches
            // A cell's own padding and the spacer between columns are distinct components.
            val groups = matches.asSequence().groupBy { whitespace.ceilingKey(it.end) }
            return groups.flatMap { (edge, hits) ->
                if (edge == null) return@flatMap emptyList()
                var width = whitespace.getValue(edge)
                val eligible = hits.filter { hit ->
                    val (end, bold) = spans.floorEntry(hit.start)?.value ?: return@filter false
                    if (end < hit.end || '\n' in text.substring(hit.end, edge)) return@filter false
                    width -= hit.extraWidth(text, bold) ?: return@filter false
                    true
                }
                if (width !in 0..1023) return@flatMap emptyList()
                if (width != whitespace[edge]) adjusted[edge] = buildString {
                    for (bit in 9 downTo 0) if ((width and (1 shl bit)) != 0) appendCodePoint(0xF0F01 + bit)
                }
                eligible
            }.iterator()
        }
    }

    private fun render(component: Component, framed: Boolean): Component {
        // Adjacent colours often split a binding into "Shift", " + " and "F". Read their context together,
        // but splice only inside the original text node, retaining click/hover actions and inherited styles.
        fun plain(c: Component) = c is TextComponent && (c.font() == null || c.font() == Style.DEFAULT_FONT)
        val frame = if (framed && component.children().isNotEmpty()) Frame() else null
        fun collect(c: Component, out: StringBuilder, parentBold: Boolean = false) {
            if (!plain(c)) {
                out.append('\n')
                return
            }
            val value = (c as TextComponent).content()
            val bold = when (c.decoration(TextDecoration.BOLD)) {
                TextDecoration.State.NOT_SET -> parentBold
                TextDecoration.State.TRUE -> true
                else -> false
            }
            frame?.record(out.length, value, bold)
            out.append(value)
            c.children().forEach { collect(it, out, bold) }
        }
        if (!plain(component)) return component
        val text = if (component.children().isEmpty()) (component as TextComponent).content()
            else buildString { collect(component, this) }
        val matches = hits(text).iterator()
        if (!matches.hasNext()) return component
        val actions = frame?.fit(text, matches) ?: matches
        val pads = frame?.adjusted
        if (!actions.hasNext()) return component
        var hit: Hit? = actions.next()
        var offset = 0
        fun splice(node: Component): Component {
            if (hit == null && pads.isNullOrEmpty()) return node
            if (!plain(node)) {
                offset++
                return node
            }
            val content = (node as TextComponent).content()
            val start = offset
            offset += content.length
            var tail = start
            if (framed && content.isNotEmpty() && content.codePointAt(0) in 0xF0F01..0xF0F0A) {
                val pad = pads?.remove(start)
                if (pad != null) return node.content(pad).children(node.children().map(::splice))
            }
            if ((hit?.start ?: Int.MAX_VALUE) >= offset && node.children().isEmpty()) return node
            val children = mutableListOf<Component>()
            while (true) {
                val h = hit ?: break
                if (h.start >= offset) break
                hit = if (actions.hasNext()) actions.next() else null
                if (h.end > offset) continue // A phrase spanning two actions must keep both hit areas.
                if (h.start > tail) children += Component.text(text.substring(tail, h.start))
                children += h.control.icon(text.substring(h.start, h.end))
                tail = h.end
            }
            if (tail > start && tail < offset) children += Component.text(text.substring(tail, offset))
            node.children().mapTo(children, ::splice)
            return if (tail == start) node.children(children) else node.content("").children(children)
        }
        val result = splice(component)
        return if (pads.isNullOrEmpty()) result else component
    }
}

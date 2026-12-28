package ru.arc.helpcenter

import com.google.gson.JsonParser
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables

class HelpCenterPresentationTest : FreeSpec({
    fun presentation(font: String) = HelpCenterPresentation(HelpCenterSettings(
        true, 12, 8, 3, emptyMap(), emptyMap(), emptyMap(), emptyMap(), font,
    ))
    "guide typography sizes only headings that fit and preserves ordinary text, actions and opt out" {
        val art = presentation("arc:dialog_ui")
        val title = Component.text("Рюкзак")
        art.guideTitle(title).font() shouldBe Key.key("arc:h2")
        val long = Component.text("Справка ".repeat(9))
        art.guideTitle(long) shouldBe long
        val medium = (12..40).map { Component.text("Ж".repeat(it)) }.first {
            (DialogTextLayout.naturalWidth(it.font(Key.key("arc:h2"))) ?: 0) > 250 &&
                (DialogTextLayout.naturalWidth(it.font(Key.key("arc:h3"))) ?: 251) <= 250
        }
        art.guideTitle(medium).font() shouldBe Key.key("arc:h3")
        val gold = net.kyori.adventure.text.format.TextColor.color(0xf4bd6a)
        val body = Component.text("Сначала ").append(Component.text("сундук", gold))
            .appendNewline().append(Component.text("На земле", gold)).appendNewline()
            .append(Component.text("Открыть настройки"))
        val styled = art.guidePanel(body).text
        val headings = styled.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
            .filter { it.font()?.asString() == "arc:h3" }
        headings.joinToString("") { (it as? TextComponent)?.content().orEmpty() } shouldBe "На земле"
        val tooWide = Component.text("Ж".repeat(90), gold).appendNewline().append(Component.text("Текст"))
        art.guidePanel(tooWide).text.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
            .none { it.font()?.asString() == "arc:h3" } shouldBe true
        presentation("").guideTitle(title) shouldBe title
        presentation("").guidePanel(body).text shouldBe body
        presentation("custom:dialog").guideTitle(title) shouldBe title
    }
    "substantive prose uses a complete filled panel and preserves the portable opt out" {
        val text = Component.text("Опишите задачу своими словами.\nКак защитить дом?")
        val decorated = presentation("arc:dialog_ui").panel(text, 468)
        val visible = PlainTextComponentSerializer.plainText().serialize(decorated.text)
        visible.contains("Опишите задачу своими словами.") shouldBe true
        visible.contains("Как защитить дом?") shouldBe true
        visible.codePoints().anyMatch { it in 0x100000..0x101834 } shouldBe true
        val fallback = presentation("").panel(text, 468)
        PlainTextComponentSerializer.plainText().serialize(fallback.text) shouldBe
            PlainTextComponentSerializer.plainText().serialize(text)
    }
    "diagnostic checklist separates complete entries in decorated and portable presentations" {
        val entries = listOf(true to Component.text("Готово\nПодробности"), false to Component.text("Осталось"))
        val serializer = PlainTextComponentSerializer.plainText()
        serializer.serialize(presentation("").checklist(entries, 180)) shouldBe "✓ Готово\nПодробности\n\n• Осталось"
        val decorated = serializer.serialize(presentation("arc:dialog_ui").checklist(entries, 180))
            .codePoints().toArray().filter { it < 0xE000 }.map { it.toChar() }.joinToString("")
        decorated shouldBe "Готово\nПодробности\n\nОсталось"
    }
    "single field rows retain label and value columns in an opaque detail card" {
        val rows = listOf(
            listOf(Component.text("Заряд") to Component.text("12 / 100")),
            listOf(Component.text("Состояние") to Component.text("Включён")),
        )
        val body = presentation("arc:dialog_ui").filledFacts(rows, 320)
        val visible = PlainTextComponentSerializer.plainText().serialize(body.text)
        listOf("Заряд", "12 / 100", "Состояние", "Включён").forEach { visible.contains(it) shouldBe true }
        visible.contains("Заряд:") shouldBe false
        visible.codePoints().anyMatch { it in 0xFA300..0xFAF1B && (it - 0xFA300) % 16 == 3 } shouldBe true
        presentation("").filledFacts(rows, 320) shouldBe presentation("").facts(rows, 320)
    }

    "filled summary preserves all facts and native coin styling while respecting the font opt-out" {
        val values = listOf("Long_Player_1234", "999", "Исследователь", "123 456 789.99", "3 / 12", "4 (128 чанков)", "survival", "Ванильный мир")
        val labels = listOf("Игрок", "В сети", "Ранг", "Баланс", "Дома", "Приваты", "Сейчас", "Мир")
        val rows = labels.zip(values).mapIndexed { index, (label, value) ->
            Component.text(label) to Component.text(value).let {
                if (index == 3) it.append(Component.text(" 💰", NamedTextColor.WHITE)) else it
            }
        }.chunked(2)
        val body = presentation("arc:dialog_ui").filledFacts(rows, 508)
        body.width shouldBe 508
        val visible = PlainTextComponentSerializer.plainText().serialize(body.text)
        (labels + values).forEach { visible.contains(it) shouldBe true }
        visible.codePoints().anyMatch { it in 0xFA300..0xFAF1B } shouldBe true
        var coins = 0
        fun inspect(node: Component, parent: Style) {
            val style = node.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET)
            (node as TextComponent).content().codePoints().forEach {
                if (it == 0x1F4B0) {
                    coins++
                    style.color() shouldBe NamedTextColor.WHITE
                    style.font() shouldBe Key.key("minecraft:default")
                    style.shadowColor() shouldBe null
                }
            }
            node.children().forEach { inspect(it, style) }
        }
        inspect(body.text, Style.empty())
        coins shouldBe 1
        presentation("").filledFacts(rows, 508) shouldBe presentation("").facts(rows, 508)
    }

    "fact columns have exact pixel starts for long values and retain whole white currency glyphs" {
        val money = Component.text("123 456 789.99").append(Component.text("💰", NamedTextColor.WHITE))
        val body = presentation("arc:dialog_ui").facts(listOf(
            listOf(Component.text("Игрок") to Component.text("Long_Player_1234").decorate(TextDecoration.BOLD),
                Component.text("Баланс") to money),
            listOf(Component.text("Ранг") to Component.text("Исследователь"),
                Component.text("В сети") to Component.text("999")),
        ), 506)
        val fonts = requireNotNull(DialogTextLayout::class.java.getResourceAsStream("/fonts/dialog-font-metrics.json"))
            .bufferedReader().use { JsonParser.parseReader(it).asJsonObject.getAsJsonObject("fonts") }
        val lines = mutableListOf(mutableListOf<Pair<Int, Int>>())
        val widths = mutableListOf<Int>()
        var x = 0
        var coins = 0
        fun measure(node: Component, inherited: Style) {
            val style = node.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET)
            val font = (style.font() ?: Key.key("minecraft:default")).asString()
            val weight = if (style.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE) "bold" else "normal"
            (node as TextComponent).content().codePoints().forEach { point ->
                if (point == '\n'.code) {
                    widths += x; x = 0; lines += mutableListOf<Pair<Int, Int>>()
                } else {
                    lines.last() += point to x
                    x += fonts.getAsJsonObject(font).getAsJsonObject(weight)
                        .get("U+" + point.toString(16).uppercase().padStart(4, '0')).asInt
                    if (point == 0x1F4B0) {
                        style.color() shouldBe NamedTextColor.WHITE
                        coins++
                    }
                }
            }
            node.children().forEach { measure(it, style) }
        }
        measure(body.text, Style.empty()); widths += x
        fun position(row: Int, text: String, end: Boolean = false): Int {
            val value = buildString { lines[row].forEach { appendCodePoint(it.first) } }
            val index = value.indexOf(text)
            (index >= 0) shouldBe true
            val offset = value.codePointCount(0, index) + if (end) text.codePointCount(0, text.length) else 0
            return lines[row][offset].second
        }
        widths shouldBe listOf(498, 498)
        position(0, "Игрок") shouldBe 16
        position(1, "Ранг") shouldBe 16
        position(0, "Баланс") shouldBe 261
        position(1, "В сети") shouldBe 261
        position(0, "Long_Player_1234", end = true) shouldBe 237
        position(1, "Исследователь", end = true) shouldBe 237
        position(0, "123 456 789.99💰", end = true) shouldBe 482
        position(1, "999", end = true) shouldBe 482
        val visible = PlainTextComponentSerializer.plainText().serialize(body.text)
        visible.contains("Long_Player_1234") shouldBe true
        visible.contains("123 456 789.99") shouldBe true
        visible.contains('·') shouldBe false
        coins shouldBe 1
    }

    "compact profile wrappers keep narrow long facts and gate field icons with the existing font opt-in" {
        val decorated = presentation("arc:dialog_ui")
        val portable = presentation("")
        val label = Component.text("Координаты")
        portable.fieldLabel(DialogDecoration.FieldIcon.COORDINATES, label) shouldBe label
        val facts = listOf(
            decorated.fieldLabel(DialogDecoration.FieldIcon.WORLD, Component.text("Мир")) to
                Component.text("Северная мастерская у старой пристани"),
            decorated.fieldLabel(DialogDecoration.FieldIcon.COORDINATES, label) to Component.text("-1234567, 255, 1234567"),
            decorated.fieldLabel(DialogDecoration.FieldIcon.CHAT, Component.text("Чат")) to Component.text("локальный"),
        )
        val body = decorated.compactFacts(facts, 220, DialogTables.PanelSkin.NAVY)
        (body.width <= 220) shouldBe true
        fun letters(value: Component) = PlainTextComponentSerializer.plainText().serialize(value).filter { it.isLetterOrDigit() }
        val expected = facts.flatMap { listOf(it.first, it.second) }.joinToString("") { letters(it) }
        letters(body.text).toList().sorted() shouldBe expected.toList().sorted()
        val plainFacts = listOf(label to Component.text("-1234567, 255, 1234567"))
        val fallback = portable.compactFacts(plainFacts, 220, DialogTables.PanelSkin.NAVY)
        PlainTextComponentSerializer.plainText().serialize(fallback.text) shouldBe "Координаты: -1234567, 255, 1234567"
        val groups = portable.groupedFacts(listOf(DialogTables.FactsGroup(Component.text("Место"), plainFacts)),
            220, DialogTables.PanelSkin.ORNATE)
        PlainTextComponentSerializer.plainText().serialize(groups.text) shouldBe "Место\nКоординаты: -1234567, 255, 1234567"
        val record = com.google.gson.JsonObject().apply {
            addProperty("id", "profile-narrow"); addProperty("width", body.width)
            add("component", JsonParser.parseString(net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(body.text)))
        }
        val path = java.nio.file.Path.of("build/reports/help-center-decoration/presentation-components.json")
        java.nio.file.Files.createDirectories(path.parent)
        java.nio.file.Files.writeString(path, com.google.gson.JsonArray().apply { add(record) }.toString())
    }
})

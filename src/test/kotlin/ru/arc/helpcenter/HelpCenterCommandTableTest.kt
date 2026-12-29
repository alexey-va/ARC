package ru.arc.helpcenter

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody

class HelpCenterCommandTableTest : FreeSpec({
    val presentation = HelpCenterPresentation("arc:dialog_ui")
    val plain = PlainTextComponentSerializer.plainText()
    fun pixels(text: String) = requireNotNull(DialogTextLayout.naturalWidth(Component.text(text)))
    fun commands(rows: List<Pair<String, String>>) = MiniMessage.miniMessage().deserialize(
        rows.joinToString("\n") { (command, description) ->
            "<color:#85dfc4>$command</color> <color:#e8dfd2>— $description</color>"
        }
    )

    val variants = mapOf(
        "Classic" to listOf("/дома" to "список ваших домов"),
        "Survival" to listOf("/создатьдом база" to "сохранить точку дома", "/дом база" to "вернуться домой"),
    )
    for ((name, homes) in variants) {
        "$name aligns the dashes and fits the widest command and description with equal side insets" {
            val rows = listOf(
                "/меню" to "основное меню", "/начало" to "первые шаги",
                "/спавн" to "вернуться на спавн", "/варпы" to "места сервера", "/ртп" to "телепорт в случайное место",
            ) + homes + listOf(
                "/приват" to "защита территории", "/игроки" to "кто сейчас в сети", "/настройки" to "чат и интерфейс",
            )
            val text = commands(rows)
            val labelWidth = rows.maxOf { pixels(it.first) }
            val valueWidth = rows.maxOf { pixels("— ${it.second}") }
            val contentWidth = labelWidth + 8 + valueWidth
            val compact = presentation.commandTable(text, 468)
            val fixed = presentation.commandTable(text, 468, fitContent = false)
            compact.width shouldBe contentWidth + 2 * 12 + 10
            fixed.width shouldBe 468

            for (body in listOf(compact, fixed)) {
                val panelWidth = body.width - 10
                val inset = (panelWidth - contentWidth) / 2
                val lines = plain.serialize(body.text).lines()
                lines.size shouldBe rows.size + 2
                lines.first().codePoints().anyMatch { it == 0x100000 } shouldBe true
                for ((index, row) in rows.withIndex()) {
                    val line = lines[index + 1]
                    line.contains(row.first) shouldBe true
                    line.contains("— ${row.second}") shouldBe true
                    pixels(line) shouldBe panelWidth
                    pixels(line.substringBefore('/')) shouldBe inset
                    pixels(line.substringBefore('—')) shouldBe inset + labelWidth + 8
                }
                val longest = lines.single { it.contains("/ртп") }
                pixels(longest.substringAfter("место")) shouldBe panelWidth - contentWidth - inset
            }
        }
    }

    "split styled spans, inherited colors and a second dash survive the column break" {
        val text = Component.text("/home ", NamedTextColor.GOLD)
            .append(Component.text("база", NamedTextColor.AQUA).decorate(TextDecoration.BOLD))
            .append(Component.text(" — ", NamedTextColor.WHITE))
            .append(Component.text("домой — сразу", NamedTextColor.YELLOW))
            .appendNewline().append(Component.text("/warps — места игроков"))
        val body = presentation.commandTable(text, 468)
        val runs = body.text.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TextComponent>()
        val argument = runs.single { it.content() == "база" }
        argument.color() shouldBe NamedTextColor.AQUA
        argument.hasDecoration(TextDecoration.BOLD) shouldBe true
        runs.single { it.content() == "— " }.color() shouldBe NamedTextColor.WHITE
        runs.single { it.content() == "домой — сразу" }.color() shouldBe NamedTextColor.YELLOW
        runs.single { it.content() == "/warps" }.color() shouldBe NamedTextColor.GOLD
        runs.single { it.content() == "— места игроков" }.color() shouldBe NamedTextColor.GOLD
    }

    "custom prose and mixed rows retain the existing panel without dropping a line" {
        for (text in listOf(
            Component.text("Опишите задачу своими словами.\n\nНапример, как защитить дом?"),
            Component.text("/menu — основное меню\nВыберите раздел"),
            Component.text("/menu — основное меню\n/начало — "),
            Component.translatable("gui.back"),
        )) {
            presentation.commandTable(text, 468) shouldBe presentation.panel(text, 468)
        }
    }

    "empty, undecorated and unmeasurable tables preserve the literal source without a second separator" {
        val text = commands(listOf("/menu" to "основное меню", "/home база" to "вернуться домой"))
        presentation.commandTable(Component.empty(), 468) shouldBe PaperDialogBody(Component.empty(), 468)
        val plainBody = HelpCenterPresentation("").commandTable(text, 468)
        plainBody.text shouldBe text
        plainBody.width shouldBe presentation.commandTable(text, 468).width
        for (width in listOf(1, 45, 58)) {
            presentation.commandTable(text, width) shouldBe PaperDialogBody(text, width)
        }
        val unknown = text.font(Key.key("custom:unknown"))
        presentation.commandTable(unknown, 468) shouldBe PaperDialogBody(unknown, 468)
    }
})

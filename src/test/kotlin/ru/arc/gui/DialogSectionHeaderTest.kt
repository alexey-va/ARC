package ru.arc.gui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.landsui.LandsHomeLayout
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext

class DialogSectionHeaderTest : FreeSpec({
    val theme = DialogDecoration.library()
    val plain = PlainTextComponentSerializer.plainText()
    val warps = listOf(
        Triple("Варпы сервера", true, 0x10A003),
        Triple("Варпы игроков", false, 0x10A012),
    )

    "both compact cells toggle the same section and paint a single caption and state arrow" {
        val click = mockk<PaperDialogClickContext>()
        for ((caption, highlighted, icon) in warps) for (expanded in listOf(true, false)) {
            val hint = Component.text(if (expanded) "Свернуть" else "Развернуть")
            var clicks = 0
            val buttons = DialogSectionHeader.buttons(theme, 143, "warps", Component.text(caption), hint,
                expanded, highlighted, icon) { clicks++ }
            buttons.map { it.id.value } shouldBe listOf("warps", "warps_right")
            buttons.forEachIndexed { index, button ->
                button.width shouldBe 143
                button.tooltip shouldBe hint
                button.label.iterable(ComponentIteratorType.DEPTH_FIRST).all { it.children().size <= 64 } shouldBe true
                button.onClick.handle(click)
                clicks shouldBe index + 1
            }
            val left = plain.serialize(buttons.first().label)
            val right = plain.serialize(buttons.last().label)
            left.codePoints().anyMatch { it == icon } shouldBe true
            left.codePoints().anyMatch { it == if (highlighted) 0xF9000 else 0xF9018 } shouldBe true
            left.contains(caption) shouldBe false
            right.contains(caption) shouldBe true
            right.filter { it == '⌵' || it == '▶' } shouldBe if (expanded) "⌵" else "▶"
        }
    }

    "three compact cells share the toggle and keep the only caption centered inside the middle cell" {
        val click = mockk<PaperDialogClickContext>()
        // The middle cell uses only fill tiles, signed UI spacers, rules and ordinary text.
        fun advance(text: String) = text.codePoints().map { point ->
            when (point) {
                0xF9001, 0xF9019 -> 17
                in 0xF9F00..0xF9F09 -> 1 shl (point - 0xF9F00)
                in 0xF9F10..0xF9F19 -> -(1 shl (point - 0xF9F10))
                else -> DialogTextLayout.glyphWidth(point.toChar())
            }
        }.sum()
        for ((caption, highlighted, icon) in warps) for (expanded in listOf(true, false)) {
            val hint = Component.text(if (expanded) "Свернуть раздел" else "Развернуть раздел")
            var clicks = 0
            val buttons = DialogSectionHeader.threeButtons(theme, 143, "warps", Component.text(caption), hint,
                expanded, highlighted, icon) { clicks++ }
            buttons.map { it.id.value } shouldBe listOf("warps", "warps_center", "warps_right")
            buttons.forEachIndexed { index, button ->
                button.width shouldBe 143
                button.tooltip shouldBe hint
                button.label.iterable(ComponentIteratorType.DEPTH_FIRST).all { it.children().size <= 64 } shouldBe true
                button.onClick.handle(click)
                clicks shouldBe index + 1
            }
            val (left, middle, right) = buttons.map { plain.serialize(it.label) }
            left.codePoints().anyMatch { it == icon } shouldBe true
            left.contains(caption) shouldBe false
            right.contains(caption) shouldBe false
            middle.split(caption).size shouldBe 2
            val x = advance(middle.substringBefore(caption))
            val length = advance(caption)
            advance(middle) shouldBe 139
            x shouldBe (139 - length) / 2
            (x >= 0 && x + length <= 139) shouldBe true
            (left + middle).none { it == '⌵' || it == '▶' } shouldBe true
            right.filter { it == '⌵' || it == '▶' } shouldBe if (expanded) "⌵" else "▶"
        }
    }

    "three plain cells retain the title in the middle when the pack or space is unavailable" {
        val hint = Component.text("Развернуть раздел")
        for ((decoration, title) in listOf(null to Component.text("Варпы игроков"), theme to Component.text("Ш".repeat(30)))) {
            val buttons = DialogSectionHeader.threeButtons(decoration, 143, "warps", title, hint, false, false, 0x10A012) {}
            buttons.map { it.label } shouldBe listOf(hint, title, Component.text("▶"))
            buttons.all { it.tooltip == hint } shouldBe true
        }
    }

    "plain headings keep both targets and static Lands sections remain noninteractive at full width" {
        val title = Component.text("Действия")
        val hint = Component.text("Свернуть")
        val plainButtons = DialogSectionHeader.buttons(null, 143, "actions", title, hint, true, false, 0x10A012) {}
        plainButtons.map { it.label } shouldBe listOf(title, hint)
        plainButtons.map { it.tooltip } shouldBe listOf(hint, hint)
        for (decoration in listOf(theme, null)) {
            val layout = LandsHomeLayout(decoration)
            layout.section("actions", title)
            val buttons = layout.buttons()
            buttons.map { it.id.value } shouldBe listOf("actions", "actions_right")
            for (button in buttons) {
                button shouldBe PaperDialogButton.decoration(button.id, button.label, 202)
                if (decoration != null) plain.serialize(button.label).codePoints().anyMatch { it == 0xF9069 } shouldBe true
            }
            if (decoration == null) buttons.map { it.label } shouldBe listOf(title, Component.empty())
        }
    }
})

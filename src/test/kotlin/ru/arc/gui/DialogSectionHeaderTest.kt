package ru.arc.gui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.landsui.LandsHomeLayout
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext

class DialogSectionHeaderTest : FreeSpec({
    val theme = DialogDecoration.library()
    val plain = PlainTextComponentSerializer.plainText()

    "both compact cells toggle the same section and paint a single caption and state arrow" {
        val click = mockk<PaperDialogClickContext>()
        for ((caption, highlighted, icon) in listOf(
            Triple("Варпы сервера", true, 0x10A003),
            Triple("Варпы игроков", false, 0x10A012),
        )) for (expanded in listOf(true, false)) {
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

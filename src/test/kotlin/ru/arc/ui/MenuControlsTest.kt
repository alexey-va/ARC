package ru.arc.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

class MenuControlsTest : StringSpec({
    fun keys(value: Component) = value.iterable(ComponentIteratorType.DEPTH_FIRST)
        .filterIsInstance<TranslatableComponent>().map { it.key().substringAfterLast('.') }
    val raw = Component.text("Shift + ПКМ — личный ящик")
    val button = PaperDialogButton(PaperDialogActionId.of("use"), Component.text("Q — отменить"),
        Component.text("Нажмите колёсико · СКМ — выбор блока"), width = 126) {}
    val screen = PaperDialogScreen(Component.text("ЛКМ"), id = "help.workshop",
        buttons = listOf(button), body = listOf(PaperDialogBody(raw)),
        inputs = listOf(PaperDialogTextInput(PaperDialogInputId.of("name"), Component.text("Имя"), "ЛКМ — выбор")))

    "dialog keeps actions, widths, titles and text inputs including identical literal key names" {
        val decorated = MenuControls.decorate(screen)
        decorated.title shouldBe screen.title
        decorated.inputs shouldBe screen.inputs
        keys(decorated.body.first().text) shouldBe listOf("shift", "rmb")
        val key = decorated.buttons.single()
        keys(key.label) shouldBe listOf("q")
        keys(key.tooltip) shouldBe listOf("mmb")
        key.copy(label = button.label, tooltip = button.tooltip) shouldBe button
        MenuControls.decorate(decorated) shouldBe decorated
    }

    "user reviews and custom messages survive key-like text even when it looks exactly like a real action" {
        for (prefix in listOf("furniture.forum.thread", "furniture.forum.write", "messages.custom.detail.join",
            "messages.preview.leave")) {
            val userScreen = screen.copy(id = prefix)
            MenuControls.decorate(userScreen) shouldBe userScreen
        }
        listOf("ЛКМ", "Клуб Shift", "Предмет 1 Q", "/say Shift + Q", "minecraft:shift")
            .forEach { text -> MenuControls.hint(Component.text(text)) shouldBe Component.text(text) }
    }

    "framed rules keep exact row width without consuming other columns or crossing line breaks" {
        val phrase = Component.text("ЛКМ — огонь · ПКМ — прицел · F — перезарядка")
        val shift = Component.text("Shift вернёт к отзывам")
        val spacer = DialogTextLayout.spacing
        val row = Component.empty().append(spacer.padding(16)).append(phrase).append(spacer.padding(70))
            .append(spacer.padding(16)).append(Component.newline()).append(shift).append(spacer.padding(1))
        val next = ControlIcons.body(row)
        keys(next).take(3) shouldBe listOf("lmb", "rmb", "f")
        next.children()[0] shouldBe row.children()[0]
        next.children()[2] shouldBe spacer.padding(52)
        next.children()[3] shouldBe spacer.padding(16)
        ControlIcons.body(next) shouldBe next
        val tight = Component.empty().append(phrase).append(spacer.padding(5)).append(spacer.padding(16))
        ControlIcons.body(tight) shouldBe tight
        keys(ControlIcons.body(shift)) shouldBe listOf("shift")
    }

    "typed land names, descriptions and role names remain literal while the authored action is a keycap" {
        for (page in listOf("lands.details", "lands.inspect", "lands.confirm-delete", "lands.role-delete")) {
            val data = screen.copy(id = page, body = listOf(PaperDialogBody(Component.text("Назови поселение Shift"))))
            MenuControls.decorate(data) shouldBe data
        }
        val template = ControlIcons.instruction("<white><role> <gray>и нажми <gold>Q. ЛКМ и ПКМ",
            Placeholder.component("role", Component.text("Shift + Q")))
        keys(template) shouldBe listOf("q", "lmb", "rmb")
        PlainTextComponentSerializer.plainText().serialize(template) shouldBe "Shift + Q и нажми Q. ЛКМ и ПКМ"
        keys(MenuControls.decorate(screen.copy(id = "lands.guide-members")).body.single().text) shouldBe listOf("shift", "rmb")
    }

    "window id and top range must both match, including after a reopen" {
        val window = MenuControls.MenuWindow(54, 7)
        for (id in listOf(-2, -1, 0, 7, 8)) for (slot in -1..90) {
            window.accepts(id, slot) shouldBe (id == 7 && slot in 0..53)
        }
        MenuControls.MenuWindow(54).accepts(0, 1) shouldBe false
    }

    "Pylon previews require an exact registry key, an approved id and an untouched name" {
        val key = Component.translatable("pylon.item.iron_sheet.name")
        val id = "pylon:iron_sheet"
        MenuControls.pylonName(id, key, false) shouldBe Component.text("Железный лист")
        MenuControls.pylonName(id, key, true) shouldBe null
        MenuControls.pylonName(null, key, false) shouldBe null
        MenuControls.pylonName("pylon:copper_sheet", key, false) shouldBe null
        MenuControls.pylonName("other:iron_sheet", key, false) shouldBe null
        MenuControls.pylonName("pylon:unknown", Component.translatable("pylon.item.unknown.name"), false) shouldBe null
        for (name in listOf(null, Component.text("Железный лист"), key.fallback("Iron Sheet"), key.append(Component.text("!")))) {
            MenuControls.pylonName(id, name, false) shouldBe null
        }
    }

    "keyboard, middle click and combined actions keep their fallback in standalone and nested layouts" {
        mapOf("ПКМ замораживает воду" to listOf("rmb"), "RMB a body to inspect it" to listOf("rmb"),
            "Двойной Shift запускает прыжок" to listOf("shift"), "ЛКМ — первая точка" to listOf("lmb"), "ПКМ по основанию" to listOf("rmb"),
            "Нажмите среднюю кнопку мыши" to listOf("mmb"), "Нажмите Shift + F" to listOf("shift", "f"),
            "Повторное Q — бросить" to listOf("q"), "ЛКМ/ПКМ · удар" to listOf("lmb", "rmb"),
            "Нажмите Ctrl + Q" to listOf("ctrl", "q"), "Нажми пробел" to listOf("space"),
            "Двойной ПКМ по метке" to listOf("rmb"), "F + ПКМ" to listOf("f", "rmb"),
        ).forEach { (text, expected) ->
            val original = Component.text(text).clickEvent(ClickEvent.runCommand("/test Shift"))
            val result = MenuControls.hint(original)
            keys(result) shouldBe expected
            PlainTextComponentSerializer.plainText().serialize(result) shouldBe text
            result.clickEvent() shouldBe original.clickEvent()
            MenuControls.hint(result) shouldBe result
        }
    }
})

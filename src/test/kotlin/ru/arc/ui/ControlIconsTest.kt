package ru.arc.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextDecoration

class ControlIconsTest : StringSpec({
    fun icons(value: Component) = value.iterable(ComponentIteratorType.DEPTH_FIRST)
        .filterIsInstance<TranslatableComponent>().filter { it.key().startsWith("arc.ui.control.") }
    fun keys(text: String) = icons(ControlIcons.render(text)).map { it.key().substringAfterLast('.') }

    "the pack supplies one white unstyled glyph per binding and retains the original no-pack text" {
        val text = "ЛКМ/ПКМ · Shift + Q · СКМ · Ctrl + F · Esc · Пробел — прыжок · E — вещи"
        val rows = icons(ControlIcons.render(text))
        rows.map { it.key().removePrefix("arc.ui.control.") } shouldBe
            listOf("lmb", "rmb", "shift", "q", "mmb", "ctrl", "f", "esc", "space", "e")
        rows.map { it.fallback() } shouldBe listOf("ЛКМ", "ПКМ", "Shift", "Q", "СКМ", "Ctrl", "F", "Esc", "Пробел", "E")
        rows.map {
            val icon = it.arguments().single().value() as TextComponent
            icon.font() shouldBe Style.DEFAULT_FONT
            icon.color() shouldBe NamedTextColor.WHITE
            icon.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
            icon.decoration(TextDecoration.BOLD) shouldBe TextDecoration.State.FALSE
            icon.content().single()
        }.joinToString("") shouldBe "\uE53B\uE53C\uE53D\uE53E\uE53F\uE5B4\uE5B5\uE5B6\uE5B7\uE5B8"
    }

    "word forms in guides, chest prompts and shortcuts share the same icons" {
        keys("Левый клик · Правой кнопкой мыши · средней кнопкой · средний клик") shouldBe
            listOf("lmb", "rmb", "mmb", "mmb")
        keys("Shift+ЛКМ · ПКМ +1 · ЛКМ −1 · ЛКМ/пробел") shouldBe
            listOf("shift", "lmb", "rmb", "lmb", "lmb", "space")
        keys("Left-click / Right click / Middle mouse button · LMB/RMB · MMB · Escape") shouldBe
            listOf("lmb", "rmb", "mmb", "lmb", "rmb", "mmb", "esc")
        keys("Нажмите Q ещё раз. Обычная клавиша F продолжит менять предметы.") shouldBe listOf("q", "f")
        keys("F + ПКМ · Shift + F: меню · Q — бросить · удерживайте Space и отпустите") shouldBe
            listOf("f", "rmb", "shift", "f", "q", "space")
    }

    "farm shift instructions bind the mouse click and keep the work shift readable" {
        val hint = Component.text("[▶] ").append(Component.text("LMB — ", NamedTextColor.GRAY))
            .append(Component.text("travel to the shift", NamedTextColor.WHITE))
        val result = ControlIcons.render(hint)
        icons(result).map { it.fallback() } shouldBe listOf("LMB")
        result.children().last() shouldBe hint.children().last()
        keys("press shift · shift + Q · Shift + ЛКМ") shouldBe listOf("shift", "shift", "q", "shift", "lmb")
    }

    "a split coloured combination keeps events, the surrounding accent and neighbouring actions" {
        val other = Component.text("Назад", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/go Q"))
        val row = Component.text("🪑 Shift", NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
            .clickEvent(ClickEvent.suggestCommand("/example Shift+F"))
            .hoverEvent(HoverEvent.showText(Component.text("ПКМ от игрока")))
            .append(Component.text(" + ", NamedTextColor.GRAY))
            .append(Component.text("F", NamedTextColor.AQUA))
            .append(Component.text(" — меню"))
            .append(other)
        val output = ControlIcons.render(row)
        output.style() shouldBe row.style()
        icons(output).map { it.fallback() } shouldBe listOf("Shift", "F")
        output.children().first() shouldBe Component.text("🪑 ")
        output.children()[2] shouldBe row.children()[0]
        output.children()[3].color() shouldBe NamedTextColor.AQUA
        output.children().takeLast(2) shouldBe listOf(Component.text(" — меню"), other)
        (ControlIcons.render(output) === output) shouldBe true
    }

    "commands, links, identifiers, lone letters, quantities and non-control descriptions stay literal" {
        for (text in listOf(
            "/cmd Q", "(/cmd Shift)", "/arc items Shift + F", "/warp ПКМ", "https://example.ru?q=Shift&key=ЛКМ",
            "Shifted", "CTRL_Q", "xПКМ", "ПКМ2", "arc:shift", "9bdc84c8-168a-488a-9fd8-5903c7b28f75",
            "Q", "E", "F", "1 Q — цена", "23.5Q", "Уровень E", "Введите пробел между словами",
            "Без пробела", "Средняя ширина кнопки", "Вращай колесо мыши", "Левый рычаг", "ПКМ_игрока"
        )) {
            ControlIcons.hasControl(text) shouldBe false
            val row = Component.text(text)
            (ControlIcons.render(row) === row) shouldBe true
        }
        keys("ЛКМ — /cmd Q · ПКМ — https://host/Shift") shouldBe listOf("lmb", "rmb")
    }

    "a phrase split across distinct actions keeps both hit areas" {
        val first = Component.text("Левая ").clickEvent(ClickEvent.runCommand("/a"))
        val second = Component.text("кнопка мыши").clickEvent(ClickEvent.runCommand("/b"))
        val row = first.append(second).append(Component.text(" · ПКМ"))
        val output = ControlIcons.render(row) as TextComponent
        output.content() shouldBe first.content()
        output.clickEvent() shouldBe first.clickEvent()
        output.children().first() shouldBe second
        icons(output).map { it.fallback() } shouldBe listOf("ПКМ")
    }

    "opaque spans and event payloads are never rewritten" {
        val translated = Component.translatable("example", "ПКМ", Component.text("Shift+F"))
        val custom = Component.text("Arc").font(Key.key("arc:ui")).append(Component.text("ЛКМ"))
        val row = Component.empty().append(custom).append(translated).append(Component.text("Q — меню"))
        val result = ControlIcons.render(row)
        result.children().take(2) shouldBe listOf(custom, translated)
        icons(result).map { it.fallback() } shouldBe listOf("Q")
        val styled = Component.text("ПКМ").font(Key.key("arc:ui"))
        (ControlIcons.render(styled) === styled) shouldBe true
    }
})

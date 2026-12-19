package ru.arc.dungeons.api

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer

internal fun Component.compassFallback() = (this as TranslatableComponent).arguments()[0].value() as TextComponent

// Loading and other native status lines are ordinary text, without a compass translation.
internal fun Component.compassText(): String = PlainTextComponentSerializer.plainText()
    .serialize(if (this is TranslatableComponent) compassFallback() else this)

/** Decode the pack contract independently of the renderer. Every bitmap must cancel its own advance. */
internal fun Component.compassIcons(): List<Pair<Int, Char>> {
    val strip = this as TranslatableComponent
    strip.key() shouldBe "arc.ui.compass.strip"
    strip.fallback() shouldBe "%s"
    strip.arguments().size shouldBe 2
    val themed = strip.arguments()[1].value() as TextComponent
    themed.font()?.asString() shouldBe "arc:compass"
    themed.color() shouldBe NamedTextColor.WHITE
    themed.shadowColor() shouldBe ShadowColor.none()
    themed.decoration(TextDecoration.BOLD) shouldBe TextDecoration.State.FALSE
    themed.children().isEmpty() shouldBe true
    val text = themed.content()
    text.take(2) shouldBe "\uE200\uE210"
    val icons = mutableListOf<Pair<Int, Char>>()
    var x = 0
    var index = 2
    while (index < text.length) {
        val code = text[index++]
        if (code in '\uE220'..'\uE227') {
            x += 1 shl (code - '\uE220')
            continue
        }
        val glyph = when (code) {
            in '\uE201'..'\uE20F' -> "◇←→↑↓↕☠⚔□!⚑○♧↔★"[code - '\uE201']
            in '\uE230'..'\uE23A' -> "SWNE▲¤+×÷≡●"[code - '\uE230']
            else -> error("Unexpected compass glyph U+${code.code.toString(16)}")
        }
        text[index++].code shouldBe code.code + 0x10
        icons += x + 4 to glyph
    }
    x shouldBe 240
    icons.zipWithNext().all { (a, b) -> b.first - a.first >= 9 } shouldBe true
    return icons
}

class CompassStripTest : FreeSpec({
    fun strip(yaw: Float, markers: List<CompassStrip.Marker> = emptyList()) = CompassStrip.render(yaw, markers)
    fun selected(yaw: Float, target: Double, glyph: String = "◇") = CompassStrip.render(yaw, target, glyph, 0x9bd48d)

    "cardinals retain Bukkit yaw orientation and the shared strip width" {
        mapOf(0f to 'S', 90f to 'W', 180f to 'N', -90f to 'E').forEach { (yaw, cardinal) ->
            val rendered = strip(yaw)
            rendered.compassText().length shouldBe CompassStrip.WIDTH + 2
            rendered.compassText()[CompassStrip.WIDTH / 2 + 1] shouldBe cardinal
            rendered.compassIcons() shouldBe listOf(119 to cardinal)
        }
        strip(45f).compassIcons() shouldBe emptyList()
    }

    "the fallback groups empty runs and retains every cell's color under one vanilla font" {
        val rendered = strip(0f, listOf(CompassStrip.Marker(16.0, "◇", 0x9bd48d)))
        val fallback = rendered.compassFallback()
        fallback.content() shouldBe "<"
        fallback.font()?.asString() shouldBe "minecraft:default"
        fallback.color()?.value() shouldBe 0xff6b6b
        fallback.children().map { (it as TextComponent).content() to it.color()?.value() } shouldBe listOf(
            " ".repeat(36) to 0xe8dfd2, "S" to 0xff6b6b, " ".repeat(15) to 0xe8dfd2,
            "◇" to 0x9bd48d, " ".repeat(20) to 0xe8dfd2, ">" to 0xff6b6b,
        )
        fallback.children().all { it.font() == null && it.children().isEmpty() } shouldBe true
        rendered.compassIcons() shouldBe listOf(119 to 'S', 167 to '◇')
    }

    "a selected target projects at each degree across the frame and uses compact text" {
        for (offset in -36..36) {
            selected(45f, 45.0 + offset).compassIcons() shouldBe listOf(119 + 3 * offset to '◇')
        }
        val center = selected(0f, 0.0, "✖")
        center.compassText() shouldBe "<${" ".repeat(30)}✖${" ".repeat(30)}>"
        center.compassIcons() shouldBe listOf(119 to '◇')
        val east = selected(350f, 10.0, "✖")
        east.compassText() shouldBe "<${" ".repeat(38)}S${" ".repeat(8)}✖${" ".repeat(13)}>"
        east.compassIcons() shouldBe listOf(149 to 'S', 179 to '◇')
    }

    "farm wheat and the burrow diamond retain the same text even in cells normally skipped" {
        val farm = selected(3f, 6.0, "♧")
        val burrow = selected(3f, 6.0)
        farm.compassText() shouldBe "<${" ".repeat(28)}S     ◇${" ".repeat(28)}>"
        farm.compassFallback() shouldBe burrow.compassFallback()
        farm.compassIcons() shouldBe listOf(110 to 'S', 128 to '♧')
        burrow.compassIcons() shouldBe listOf(110 to 'S', 128 to '◇')
        val ordinary = strip(0f, listOf(CompassStrip.Marker(0.0, "♧", 0x9bd48d)))
        ordinary.compassText()[37] shouldBe '♧'
        ordinary.compassIcons() shouldBe listOf(119 to '◇')
    }

    "an offscreen selected target leaves a turn cue at the matching edge" {
        val left = selected(0f, 250.0, "✖")
        val right = selected(0f, 120.0, "✖")
        left.compassText()[1] shouldBe '←'
        right.compassText().takeLast(2) shouldBe "→>"
        left.compassIcons() shouldBe listOf(11 to '←', 119 to 'S')
        right.compassIcons() shouldBe listOf(119 to 'S', 227 to '→')
    }

    "later markers win their cell and take graphical precedence over adjacent markers and cardinals" {
        val rendered = strip(0f, listOf(
            CompassStrip.Marker(1.0, "□", 1), CompassStrip.Marker(1.0, "☠", 2),
            CompassStrip.Marker(2.0, "⚔", 3), CompassStrip.Marker(4.0, "!", 4),
        ))
        rendered.compassText().substring(37, 42) shouldBe "S☠⚔ !"
        rendered.compassIcons() shouldBe listOf(122 to '☠', 131 to '!')
    }

    "invalid bearings are omitted and yaw wraps across revolutions" {
        val invalid = selected(0f, Double.NaN, "✖")
        invalid.compassText() shouldBe "<${" ".repeat(30)}S${" ".repeat(30)}>"
        invalid.compassIcons() shouldBe strip(0f).compassIcons()
        strip(0f, listOf(CompassStrip.Marker(Double.NaN, "!", 0))) shouldBe strip(0f)
        strip(-10f) shouldBe strip(710f)
    }
})

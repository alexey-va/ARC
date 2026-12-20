package ru.arc.util

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.TestBase
import ru.arc.config.ConfigManager
import java.text.DecimalFormatSymbols
import java.util.concurrent.TimeUnit

class TextUtilTest {
    private val plain = PlainTextComponentSerializer.plainText()

    @Test
    fun `strip removes italics but preserves text and color`() {
        val label = Component.text("Test", NamedTextColor.GOLD)
        val upright = label.decoration(TextDecoration.ITALIC, false)
        assertNull(TextUtil.strip(null))
        assertEquals(upright, TextUtil.strip(label))
        assertEquals(upright, TextUtil.strip(label.decoration(TextDecoration.ITALIC, true)))
        assertEquals(upright, TextUtil.mm("<gold>Test</gold>", true))
    }

    @Test
    fun `amounts preserve the sign and change units only at the thresholds`() {
        val separator = DecimalFormatSymbols.getInstance().decimalSeparator
        for ((amount, expected) in listOf(
            0.0 to "0", 0.00001 to "0", -0.00001 to "0", 0.5 to "0.5", 5.5 to "5.5",
            -100.0 to "-100", 500.5 to "500.5", 999.0 to "999", 1000.0 to "1K",
            1500.0 to "1.5K", 999_000.0 to "999K", 1_000_000.0 to "1M", -1_500_000.0 to "-1.5M",
        )) {
            assertEquals(expected.replace('.', separator), TextUtil.formatAmount(amount), amount.toString())
        }
        assertEquals("0", TextUtil.formatAmount(0.0, 2))
        assertEquals("123", TextUtil.formatAmount(123.456, 2))
        assertEquals("1M", TextUtil.formatAmount(1_234_567.89, 2))
    }

    @Test
    fun `centering adds odd padding on the right and never truncates text`() {
        assertEquals("   Test   ", TextUtil.centerInLore("Test", 10))
        assertEquals("   Test    ", TextUtil.centerInLore("Test", 11))
        assertEquals("Test", TextUtil.centerInLore("Test", 4))
        assertEquals("Test", TextUtil.centerInLore("Test", 3))
        assertEquals("    ", TextUtil.centerInLore("", 4))
    }

    @Test
    fun `color and literal player text survive the supported message conversions`() {
        val red = Component.text("Test", NamedTextColor.RED)
        assertEquals(red, TextUtil.mm("<red>Test</red>"))
        assertEquals(red, TextUtil.legacy("&cTest"))
        assertEquals(red, TextUtil.mm(TextUtil.toMM(red)))
        assertEquals("&cTest", TextUtil.mmToLegacy("<red>Test"))
        assertEquals("&cTest", TextUtil.toLegacy("<label>", "label", "<red>Test"))
        assertEquals(Component.text("<red>Test"), TextUtil.plain("<red>Test"))
        assertEquals(Component.empty(), TextUtil.mm(""))
        assertEquals("Hello World", plain.serialize(TextUtil.mm("Hello {name}", true, "{name}", "World")))
        val resolver = TagResolver.resolver("player", Tag.inserting(Component.text("<red>Alex")))
        assertEquals("<red>Alex", plain.serialize(TextUtil.mm("<player>", resolver)))
    }

    @Test
    fun `wrapping retains words and continues the formatting and indentation on the next line`() {
        assertEquals(emptyList<String>(), TextUtil.splitLoreString(null, 10, 0))
        assertEquals(emptyList<String>(), TextUtil.splitLoreString("", 10, 0))
        assertEquals(listOf("Short text"), TextUtil.splitLoreString("Short text", 10, 0))
        assertEquals(listOf("12345", "  67890"), TextUtil.splitLoreString("12345 67890", 10, 2))
        assertEquals(listOf("<red>one", "<red>  two"), TextUtil.splitLoreString("<red>one two", 10, 2))
        assertEquals(listOf("unbreakable"), TextUtil.splitLoreString("unbreakable", 4, 0))
        assertThrows(IllegalArgumentException::class.java) { TextUtil.splitLoreString("text", 0, 0) }
    }

    @Test
    fun `join inserts a rendered separator only between entries`() {
        val first = Component.text("One")
        assertEquals("", plain.serialize(TextUtil.join(emptySet(), ", ")))
        assertEquals("One", plain.serialize(TextUtil.join(setOf(first), ", ")))
        val labels = linkedSetOf(first, Component.text("Two"), Component.text("Three"))
        assertEquals("One, Two, Three", plain.serialize(TextUtil.join(labels, "<gray>, ")))
    }

    @Test
    fun `player messages give the appropriate reason`() {
        assertTrue("ошибка" in plain.serialize(TextUtil.error()))
        assertTrue("разрешения" in plain.serialize(TextUtil.noPermissions()))
        assertTrue("здесь" in plain.serialize(TextUtil.noWGPermission()))
        assertTrue("игрокам" in plain.serialize(TextUtil.playerOnly()))
        assertEquals("2 часов", plain.serialize(TextUtil.parseTime(120, TimeUnit.MINUTES)))
    }

    @Test
    fun `boss bar color is from the supported palette`() {
        assertTrue(TextUtil.randomBossBarColor() in setOf("red", "blue", "white", "yellow"))
    }
}

class TextUtilTimeTest : TestBase() {
    @Test
    fun `duration components use the configured units and omit zero units`() {
        val config = ConfigManager.of(dataPath, "modules/text.yml")
        config.setString("time-format", "dd HH mm ss")
        config.setString("days", "d")
        config.setString("hours", "h")
        config.setString("minutes", "m")
        config.setString("seconds", "s")
        val plain = PlainTextComponentSerializer.plainText()
        assertEquals("1h", plain.serialize(TextUtil.timeComponent(3600, TimeUnit.SECONDS)))
        assertEquals("1d 2h 3m 4s", plain.serialize(TextUtil.timeComponent(93_784_000, TimeUnit.MILLISECONDS)))
    }
}

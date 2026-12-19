package ru.arc.util

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TranslationKeyFlattenerTest {
    @Test
    fun `item identity keeps nested translation keys and colors without rendering fallback text`() {
        val row = Component.text("A", NamedTextColor.GRAY)
            .append(Component.translatable("enchantment.minecraft.power", "Power").color(NamedTextColor.RED))
            .append(Component.text(" II"))
        val serializer = LegacyComponentSerializer.builder().character('§')
            .flattener(translationKeyFlattener).build()
        assertEquals("§7A§cenchantment.minecraft.power§7 II", serializer.serialize(row))
    }

    @Test
    fun `native non-text nodes keep their value and visit each nested child once`() {
        val row = Component.keybind("key.jump")
            .append(Component.translatable("item.modifiers.mainhand", "Main hand"))
            .append(Component.selector("@s").append(Component.text("!")))
        val serializer = PlainTextComponentSerializer.builder().flattener(translationKeyFlattener).build()
        assertEquals("key.jumpitem.modifiers.mainhand@s!", serializer.serialize(row))
    }
}

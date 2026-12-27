package ru.arc.enchanting

import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime

class FreshAdvancedItemTest {
    @Test
    fun `native name hint tip and roll survive first presentation without reading archived text`() {
        MockBukkitTestRuntime.open().use {
            val key = NamespacedKey("advancedenchantments", "magic")
            val native = ItemStack(Material.GUNPOWDER, 3).apply { editMeta { meta ->
                meta.displayName(Component.text("Магическая пыль"))
                meta.lore(listOf(Component.text("• Успех  +12%"), Component.text("\uE53B Пылью по книге"),
                    Component.empty(), Component.text("Выберите книгу той же редкости.")))
                meta.persistentDataContainer.set(key, PersistentDataType.STRING, "12")
            } }
            val original = native.clone()
            val item = presentFreshAdvancedItem(native, "ELITE")
            assertNotSame(native, item)
            assertEquals(original, native)
            assertEquals(3, item.amount)
            assertEquals("12", item.persistentDataContainer.get(key, PersistentDataType.STRING))
            val lines = requireNotNull(item.itemMeta.lore())
            assertEquals(listOf("• Успех  +12%", "ЛКМ Пылью по книге", "", "Выберите книгу той же редкости."),
                lines.map(PlainTextComponentSerializer.plainText()::serialize))
            val icon = lines[1].iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TranslatableComponent>().single()
            assertEquals("arc.ui.control.lmb", icon.key())
            assertEquals("ЛКМ", icon.fallback())
            assertEquals(Key.key("lzblocks:tooltip/rare"), item.getData(DataComponentTypes.TOOLTIP_STYLE))
            assertEquals(TextDecoration.State.FALSE, item.itemMeta.displayName()!!.decoration(TextDecoration.ITALIC))
            assertTrue(lines.all { it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE })
        }
    }

    @Test
    fun `a newly rolled book keeps its provider fields and unrelated custom frame`() {
        MockBukkitTestRuntime.open().use {
            val key = NamespacedKey("advancedenchantments", "ae_book_success")
            val style = Key.key("server", "bound")
            val native = ItemStack(Material.ENCHANTED_BOOK).apply {
                editMeta { it.persistentDataContainer.set(key, PersistentDataType.INTEGER, 64) }
                setData(DataComponentTypes.TOOLTIP_STYLE, style)
            }
            val item = presentFreshAdvancedItem(native, "LEGENDARY")
            assertEquals(style, item.getData(DataComponentTypes.TOOLTIP_STYLE))
            assertEquals(64, item.persistentDataContainer.get(key, PersistentDataType.INTEGER))
            assertEquals(null, item.itemMeta.lore())
        }
    }
}

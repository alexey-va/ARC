package ru.arc.backpacks

import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackItemsTest {
    @Test
    fun `refresh replaces only the shipped controls line and preserves stored contents`() {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val kind = BackpackKind(BackpackDesign.CAT, BackpackTier.TWO)
            val stack = checkNotNull(items.create(kind))
            val legacy = Component.text("Shift + ЛКМ/ПКМ в воздухе — открыть", NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)
            val customized = legacy.color(NamedTextColor.GOLD)
            val controls = checkNotNull(stack.itemMeta.lore()).single {
                PlainTextComponentSerializer.plainText().serialize(it) == "Shift + ПКМ в воздухе — открыть"
            }
            controls.color()?.value() shouldBe 0x85dfc4
            controls.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
            val payload = byteArrayOf(4, 9, 2, 5)
            val contentsKey = NamespacedKey("arc", "wearable_backpack_contents_v1")
            stack.editPersistentDataContainer { it.set(contentsKey, PersistentDataType.BYTE_ARRAY, payload) }
            stack.editMeta { it.lore(listOf(customized, legacy, customized)) }

            items.refreshControls(stack) shouldBe true
            stack.itemMeta.lore() shouldBe listOf(customized, controls, customized)
            items.kind(stack) shouldBe kind
            stack.persistentDataContainer.get(contentsKey, PersistentDataType.BYTE_ARRAY)!!.toList() shouldBe payload.toList()
            items.refreshControls(stack) shouldBe false
            val ordinary = ItemStack(Material.PAPER).apply { editMeta { it.lore(listOf(legacy)) } }
            items.refreshControls(ordinary) shouldBe false
            ordinary.itemMeta.lore() shouldBe listOf(legacy)
        }
    }
}

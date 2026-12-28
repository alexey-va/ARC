package ru.arc.hooks.zauction

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.arc.enchanting.advancedBookProviderReady
import ru.arc.enchanting.createFreshAdvancedBook
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.treasure.core.AeArg
import ru.arc.treasure.core.AeNativeItems

class AdvancedAuctionItemsTest {
    @Test
    fun `native book rolls and tooltip survive listing without a player or owner`() {
        MockBukkitTestRuntime.open().use {
            assertNull(AdvancedAuctionItems.create("ae:book_aquatic_1"))
            mockkStatic(::advancedBookProviderReady)
            try {
                every { advancedBookProviderReady() } returns true
                val offers = SpecialOffer.entries.filter { it.key.startsWith("ae:book_") }
                assertEquals(14, offers.size)
                for ((index, offer) in offers.withIndex()) {
                    val id = offer.key.removePrefix("ae:book_").substringBeforeLast('_')
                    val level = offer.key.substringAfterLast('_').toInt()
                    val native = book(id, level, if (index % 2 == 0) 40 else 80)
                    every { createFreshAdvancedBook(id, level, null) } returns native
                    val listed = checkNotNull(AdvancedAuctionItems.create(offer.key))
                    assertEquals(native, listed)
                    assertEquals(native.itemMeta.lore(), listed.itemMeta.lore())
                    assertEquals(offer.key, AdvancedAuctionItems.identify(listed.clone()))
                }
                val restricted = book().apply {
                    editPersistentDataContainer { it.set(NamespacedKey("arc", "owner_uuid"), PersistentDataType.STRING, "bound") }
                }
                every { createFreshAdvancedBook("aquatic", 1, null) } returns restricted
                assertNull(AdvancedAuctionItems.create("ae:book_aquatic_1"))
                every { createFreshAdvancedBook("aquatic", 1, null) } returns book("gears")
                assertNull(AdvancedAuctionItems.create("ae:book_aquatic_1"))
                assertNull(AdvancedAuctionItems.create("ae:book_soulbound_1"))
                assertNull(AdvancedAuctionItems.create("ae:book_aquatic_2"))
            } finally {
                unmockkStatic(::advancedBookProviderReady)
            }
        }
    }

    @Test
    fun `ordinary books and malformed or unsafe AE data never match a stock book`() {
        MockBukkitTestRuntime.open().use {
            assertEquals("ae:book_aquatic_1", AdvancedAuctionItems.identify(book()))
            for (item in listOf(
                ItemStack(Material.ENCHANTED_BOOK), book("unknown"), book(level = 2),
                book(success = 39), book(success = 81), book(failure = 2), book().apply { amount = 2 },
                book().apply { editPersistentDataContainer { it.remove(ae("ae_book_success")) } },
                book().apply { editPersistentDataContainer { it.set(ae("ae_book_level"), PersistentDataType.STRING, "1") } },
                book().apply { editPersistentDataContainer { it.set(ae("book"), PersistentDataType.STRING, "legacy") } },
            )) assertNull(AdvancedAuctionItems.identify(item))
        }
    }

    @Test
    fun `supplies require the original factory material markers model group and percentage`() {
        MockBukkitTestRuntime.open().use {
            val white = supply(10036, "whitescroll-item" to "true", "ae_scroll" to "true")
            val black = supply(12011, "blackscroll" to "true", "ae_scroll" to "true", "success" to "60")
            val elite = supply(73013, "magic" to "5", "grouptype" to "ELITE")
            val ultimate = supply(73013, "magic" to "5", "grouptype" to "ULTIMATE")
            assertNull(AdvancedAuctionItems.create("ae:white_scroll"))
            mockkObject(AeNativeItems)
            try {
                every { AeNativeItems.create(match { it.itemName == "whitescroll" && it.args.isEmpty() }, false) } returns listOf(white)
                every { AeNativeItems.create(match {
                    it.itemName == "blackscroll" && it.args == listOf(AeArg.IntRange(60, 60))
                }, false) } returns listOf(black)
                every { AeNativeItems.createMagicDust("ELITE", 5) } returns elite
                every { AeNativeItems.createMagicDust("ULTIMATE", 5) } returns ultimate
                for ((key, item) in mapOf(
                    "ae:white_scroll" to white, "ae:black_scroll_60" to black,
                    "ae:dust_elite_5" to elite, "ae:dust_ultimate_5" to ultimate,
                )) {
                    assertEquals(item, AdvancedAuctionItems.create(key))
                    assertEquals(key, AdvancedAuctionItems.identify(item.clone()))
                }
                every { AeNativeItems.createMagicDust("ELITE", 5) } returns ultimate
                assertNull(AdvancedAuctionItems.create("ae:dust_elite_5"))
                assertNull(AdvancedAuctionItems.create("ae:dust_legendary_5"))
            } finally {
                unmockkObject(AeNativeItems)
            }
            for (item in listOf(
                ItemStack(Material.IRON_INGOT), supply(10036), supply(73023, "whitescroll-item" to "true"),
                supply(12011, "blackscroll" to "true", "success" to "95"),
                supply(73013, "magic" to "3", "grouptype" to "ELITE"),
                supply(73013, "magic" to "5", "grouptype" to "FABLED"),
                supply(10036, "whitescroll-item" to "true", "blackscroll" to "true"),
                supply(10036, "whitescroll-item" to "true", "ae_book" to "aquatic"),
            )) assertNull(AdvancedAuctionItems.identify(item))
        }
    }

    private fun ae(key: String) = NamespacedKey("advancedenchantments", key)

    private fun book(id: String = "aquatic", level: Int = 1, success: Int = 60, failure: Int = 1) =
        ItemStack(Material.ENCHANTED_BOOK).apply {
            editMeta { meta ->
                meta.lore(listOf(Component.text("Успех $success%"), Component.text("Разрушение при неудаче $failure%")))
                val data = meta.persistentDataContainer
                data.set(ae("ae_book"), PersistentDataType.STRING, id)
                data.set(ae("ae_book_level"), PersistentDataType.INTEGER, level)
                data.set(ae("ae_book_success"), PersistentDataType.INTEGER, success)
                data.set(ae("ae_book_failure"), PersistentDataType.INTEGER, failure)
            }
        }

    private fun supply(model: Int, vararg fields: Pair<String, String>) = ItemStack(Material.IRON_INGOT).apply {
        editMeta { meta ->
            meta.setCustomModelData(model)
            meta.lore(listOf(Component.text("Применение")))
            fields.forEach { (key, value) -> meta.persistentDataContainer.set(ae(key), PersistentDataType.STRING, value) }
        }
    }
}

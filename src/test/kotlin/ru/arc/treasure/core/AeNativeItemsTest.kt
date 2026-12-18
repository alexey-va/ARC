package ru.arc.treasure.core

import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkObject
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime

class AeNativeItemsTest {
    @Test
    fun `wild loot dust keeps the native group and boost and rejects private or invalid rewards`() {
        MockBukkitTestRuntime.open().use {
            val factory = mockk<AeNativeItemFactories>()
            val prototype = ItemStack(Material.SUGAR)
            every { factory.magicDust("ELITE", 15) } returns prototype
            val materializer = AeNativeItemMaterializer { factory }
            val reward = requireNotNull(materializer.createMagicDust("ELITE", 15))
            assertEquals(prototype, reward)
            assertFalse(prototype === reward)
            assertNull(materializer.createMagicDust("CHEATER", 15))
            assertNull(materializer.createMagicDust("ELITE", 16))
            prototype.amount = 2
            assertNull(materializer.createMagicDust("ELITE", 15))
            verify(exactly = 2) { factory.magicDust("ELITE", 15) }
        }
    }

    @Test
    fun `accepts only AE versions with verified native factory signatures`() {
        assertTrue(AeNativeItems.supportsPluginVersion("9.24.13"))
        assertTrue(AeNativeItems.supportsPluginVersion("9.24.15"))
        assertTrue(AeNativeItems.supportsPluginVersion("9.25.1"))

        listOf("9.24.12", "9.24.14", "9.24.16", "9.24.15-SNAPSHOT", "9.25.0", "9.25.1-SNAPSHOT", "9.25.2").forEach {
            assertFalse(AeNativeItems.supportsPluginVersion(it))
        }
    }

    @Test
    fun `native rewards must match the requested item group and fixed percentage before cloning`() {
        MockBukkitTestRuntime.open().use {
            fun stack(vararg fields: Pair<String, String>) = ItemStack(Material.PAPER).apply {
                itemMeta = itemMeta.apply {
                    for ((key, value) in fields) {
                        persistentDataContainer.set(NamespacedKey("advancedenchantments", key), PersistentDataType.STRING, value)
                    }
                }
            }
            val dust = stack("magic" to "3", "grouptype" to "ELITE")
            assertTrue(NativeAeKind.MAGIC_DUST.matches(dust, "ELITE", 3))
            assertFalse(NativeAeKind.MAGIC_DUST.matches(dust, "SIMPLE", 3))
            assertFalse(NativeAeKind.MAGIC_DUST.matches(dust, "ELITE", 4))
            val black = stack("blackscroll" to "true", "success" to "87")
            assertTrue(NativeAeKind.BLACK_SCROLL.matches(black, null, 87))
            assertFalse(NativeAeKind.BLACK_SCROLL.matches(black, null, 88))
            val randomizer = stack("randomizationscroll" to "true", "grouptype" to "FABLED")
            assertTrue(NativeAeKind.RANDOMIZATION_SCROLL.matches(randomizer, "FABLED", null))
            assertFalse(NativeAeKind.RANDOMIZATION_SCROLL.matches(randomizer, "SIMPLE", null))
            val white = stack("whitescroll-item" to "true")
            assertTrue(NativeAeKind.WHITE_SCROLL.matches(white, null, null))
            assertFalse(NativeAeKind.HOLY_WHITE_SCROLL.matches(white, null, null))
            assertTrue(NativeAeKind.HOLY_WHITE_SCROLL.matches(stack("holywhitescroll" to "true"), null, null))
            val mixed = stack("whitescroll-item" to "true", "holywhitescroll" to "true")
            assertFalse(NativeAeKind.WHITE_SCROLL.matches(mixed, null, null))
            white.amount = 2
            assertFalse(NativeAeKind.WHITE_SCROLL.matches(white, null, null))
            assertFalse(NativeAeKind.WHITE_SCROLL.matches(ItemStack(Material.AIR), null, null))
        }
    }

    @Test
    fun `supports only the fixed native AE item allowlist and validated args`() {
        val materializer = AeNativeItemMaterializer { null }

        listOf(
            ae("magic", 16, AeArg.RandomTier, AeArg.IntRange(3, 3)),
            ae("whitescroll", 4),
            ae("blackscroll", 2, AeArg.IntRange(95, 95)),
            ae("randomizer", 8, AeArg.RandomTier),
            ae("holywhitescroll", 1),
        ).forEach { assertTrue(materializer.supports(it)) }

        listOf(
            ae("mystery", 1),
            ae("secret", 1, AeArg.RandomTier),
            ae("builderswand", 1),
            ae("magic", 16, AeArg.RandomTier),
            ae("magic", 16, AeArg.RandomTier, AeArg.IntRange(0, 3)),
            ae("magic", 16, AeArg.RandomTier, AeArg.IntRange(3, 3), AeArg.RandomTier),
            ae("blackscroll", 1, AeArg.IntRange(95, 101)),
            ae("randomizer", 8),
            Treasure.Ae(kind = AeKind.RANDOM_BOOK, amount = 3),
            ae("magic", 65, AeArg.RandomTier, AeArg.IntRange(3, 3)),
        ).forEach { assertFalse(materializer.supports(it)) }

        assertFalse(materializer.available())
    }

    @Test
    fun `preview uses deterministic arguments and splits cloned native metadata by stack size`() {
        MockBukkitTestRuntime.open().use {
            val marker = NamespacedKey("arc", "ae-native-test")
            val prototype = ItemStack(Material.EGG).apply {
                itemMeta = itemMeta.apply {
                    persistentDataContainer.set(marker, PersistentDataType.STRING, "native-ae")
                }
            }
            val factory = mockk<AeNativeItemFactories>()
            every { factory.magicDust("SIMPLE", 5) } returns prototype
            val materializer = AeNativeItemMaterializer { factory }

            val rewards =
                materializer.create(
                    ae("magic", 32, AeArg.RandomTier, AeArg.IntRange(3, 7)),
                    preview = true,
                )

            val items = requireNotNull(rewards)
            assertEquals(listOf(16, 16), items.map { it.amount })
            assertTrue(
                items.all {
                    it.itemMeta.persistentDataContainer.get(marker, PersistentDataType.STRING) == "native-ae"
                },
            )
            verify(exactly = 1) { factory.magicDust("SIMPLE", 5) }
        }
    }

    @Test
    fun `grant uses existing AE loot tier and exact fixed dust success`() {
        MockBukkitTestRuntime.open().use {
            val factory = mockk<AeNativeItemFactories>()
            every { factory.magicDust("ELITE", 3) } returns ItemStack(Material.PAPER)
            val materializer = AeNativeItemMaterializer { factory }

            io.mockk.mockkObject(AeLoot)
            try {
                every { AeLoot.randomTier() } returns "ELITE"
                every { AeLoot.rollInt(3, 3) } returns 3

                val result = materializer.create(ae("magic", 16, AeArg.RandomTier, AeArg.IntRange(3, 3)))

                assertEquals(1, result?.size)
                assertEquals(16, result?.single()?.amount)
                verify(exactly = 1) { factory.magicDust("ELITE", 3) }
            } finally {
                unmockkObject(AeLoot)
            }
        }
    }

    @Test
    fun `native factory absence rejects creation without a fake or command fallback`() {
        val materializer = AeNativeItemMaterializer { null }

        assertFalse(materializer.available())
        assertNull(materializer.create(ae("whitescroll", 1)))
    }

    @Test
    fun `allowlisted rewards call their native factory with deterministic preview arguments`() {
        MockBukkitTestRuntime.open().use {
            val prototype = ItemStack(Material.PAPER)
            val factory = mockk<AeNativeItemFactories>()
            every { factory.magicDust("SIMPLE", 4) } returns prototype
            every { factory.whiteScroll() } returns prototype
            every { factory.blackScroll(85) } returns prototype
            every { factory.randomizer("SIMPLE") } returns prototype
            every { factory.holyWhiteScroll() } returns prototype
            val materializer = AeNativeItemMaterializer { factory }
            fun total(treasure: Treasure.Ae): Int =
                requireNotNull(materializer.create(treasure, preview = true)).sumOf { it.amount }

            assertEquals(2, total(ae("magic", 2, AeArg.RandomTier, AeArg.IntRange(3, 5))))
            assertEquals(2, total(ae("whitescroll", 2)))
            assertEquals(3, total(ae("blackscroll", 3, AeArg.IntRange(80, 90))))
            assertEquals(2, total(ae("randomizer", 2, AeArg.RandomTier)))
            assertEquals(1, total(ae("holywhitescroll", 1)))

            verify(exactly = 1) { factory.magicDust("SIMPLE", 4) }
            verify(exactly = 1) { factory.whiteScroll() }
            verify(exactly = 1) { factory.blackScroll(85) }
            verify(exactly = 1) { factory.randomizer("SIMPLE") }
            verify(exactly = 1) { factory.holyWhiteScroll() }
            assertTrue(materializer.available())
        }
    }

    private fun ae(
        name: String,
        amount: Int,
        vararg args: AeArg,
    ) =
        Treasure.Ae(
            kind = AeKind.ITEM,
            itemName = name,
            amount = amount,
            args = args.toList(),
        )
}

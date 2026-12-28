package ru.arc.dungeons

import com.magmaguy.elitemobs.MetadataHandler
import com.magmaguy.elitemobs.api.utils.EliteItemManager
import com.magmaguy.elitemobs.config.AdventurersGuildConfig
import com.magmaguy.elitemobs.config.ItemSettingsConfig
import com.magmaguy.elitemobs.config.customitems.CustomItemsConfigFields
import com.magmaguy.elitemobs.config.menus.premade.SkillBonusMenuConfig
import com.magmaguy.elitemobs.items.EliteItemLore
import com.magmaguy.elitemobs.items.ItemTagger
import com.magmaguy.elitemobs.items.customitems.CustomItem
import com.magmaguy.elitemobs.items.upgradesystem.EliteEnchantmentItems
import com.magmaguy.elitemobs.skills.SkillType
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.mockito.Mockito
import ru.arc.enchanting.readEliteBookChances
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.testing.ArcDungeonItemsFixture

class EliteTradeItemsTest : StringSpec({
    "rejects bound or permission-gated definitions before requesting a playerless item" {
        MockBukkitTestRuntime.open().use {
            mockkStatic(CustomItem::class)
            try {
                val definition = tradeDefinition(HUNTER_BOOK, Material.ENCHANTED_BOOK)
                val fields = definition.customItemsConfigFields
                every { CustomItem.getCustomItem(HUNTER_BOOK) } returns definition
                EliteTradeItems.create("elite_lucky_ticket.yml") shouldBe null
                EliteTradeItems.create("primis_blood_temple_chest_drop_spear.yml") shouldBe null
                EliteTradeItems.create("../$HUNTER_BOOK") shouldBe null
                verify(exactly = 0) { CustomItem.getCustomItem(any()) }
                every { fields.isSoulbound } returns true
                EliteTradeItems.create(HUNTER_BOOK) shouldBe null
                every { fields.isSoulbound } returns false
                every { definition.permission } returns "quest.item"
                EliteTradeItems.create(HUNTER_BOOK) shouldBe null
                every { definition.permission } returns ""
                every { fields.isEnabled } returns false
                EliteTradeItems.create(HUNTER_BOOK) shouldBe null
                every { fields.isEnabled } returns true
                every { fields.scriptedItem } returns "other_item"
                EliteTradeItems.create(HUNTER_BOOK) shouldBe null
                verify(exactly = 0) { definition.generateDefaultsItemStack(null, false, null) }
            } finally {
                unmockkStatic(CustomItem::class)
            }
        }
    }

    "a book keeps its native effect and gets its own displayed odds before sale" {
        withTradeRuntime {
            val definition = tradeDefinition(HUNTER_BOOK, Material.ENCHANTED_BOOK)
            val book = nativeSample(HUNTER_BOOK, Material.ENCHANTED_BOOK)
            every { CustomItem.getCustomItem(HUNTER_BOOK) } returns definition
            every { definition.generateDefaultsItemStack(null, false, null) } returns book
            val hunter = mapOf("elitemobs:hunter" to 1)
            every { EliteEnchantmentItems.isEliteEnchantmentBook(any()) } returns true
            every { EliteEnchantmentItems.readBook(any()) } returns hunter
            every { EliteEnchantmentItems.custom(any()) } returns hunter
            every { EliteEnchantmentItems.nativeLevels(any()) } returns emptyMap()
            // EliteItemLore reads the full server configuration. ARC still builds the real book and rolls its odds.
            Mockito.mockConstruction(EliteItemLore::class.java).use {
                val ready = checkNotNull(EliteTradeItems.create(HUNTER_BOOK))
                val odds = checkNotNull(readEliteBookChances(ready))
                (odds.success in 40..80) shouldBe true
                odds.destroyOnFailure shouldBe 1
                ready.lines().any { row -> row.contains("Шанс успеха: ${odds.success}%") } shouldBe true
                ready.lines().any { row -> row.contains("Разрушение при неудаче: 1%") } shouldBe true
                ItemTagger.getCustomItemId(ready) shouldBe HUNTER_BOOK
                readEliteBookChances(ready.clone()) shouldBe odds
                readEliteBookChances(book) shouldBe null
                every { EliteEnchantmentItems.readBook(any()) } returns mapOf("elitemobs:hunter" to 2)
                EliteTradeItems.create(HUNTER_BOOK) shouldBe null
            }
        }
    }

    "a level six spear uses the standard low-level exemption and never loses unexpected owner data" {
        withTradeRuntime {
            val file = "primis_invaders_drop_spear.yml"
            val definition = tradeDefinition(file, Material.IRON_SPEAR, 6)
            val spear = nativeSample(file, Material.IRON_SPEAR)
            ItemTagger.setItemLevel(spear, 6)
            every { CustomItem.getCustomItem(file) } returns definition
            every { definition.generateDefaultsItemStack(null, false, null) } returns spear
            every { EliteEnchantmentItems.nativeLevels(any()) } returns mapOf(Enchantment.IMPALING to 3)
            every { AdventurersGuildConfig.isSkillBasedGearRestriction() } returns true
            every { SkillBonusMenuConfig.getSkillTypeDisplayName(SkillType.SPEARS) } returns "Копья"
            val ready = checkNotNull(EliteTradeItems.create(file))
            ItemTagger.getStoredItemLevel(ready) shouldBe 6
            ready.lines().any { it.contains("Навык не требуется") } shouldBe true
            val owner = NamespacedKey("elitemobs", "soulbind")
            spear.editPersistentDataContainer { it.set(owner, PersistentDataType.STRING, "original") }
            EliteTradeItems.create(file) shouldBe null
            spear.persistentDataContainer.get(owner, PersistentDataType.STRING) shouldBe "original"
            every { definition.generateDefaultsItemStack(null, false, null) } returns nativeSample(file, Material.IRON_SPEAR)
            EliteTradeItems.create(file) shouldBe null
        }
    }
})

private const val HUNTER_BOOK = "enchanted_book_hunter.yml"

private fun tradeDefinition(filename: String, material: Material, level: Int = 0): CustomItem {
    val fields = mockk<CustomItemsConfigFields>()
    every { fields.filename } returns filename
    every { fields.isEnabled } returns true
    every { fields.isSoulbound } returns false
    every { fields.material } returns material
    every { fields.permission } returns ""
    every { fields.scriptedItem } returns null
    every { fields.isProceduralEnchantments } returns false
    every { fields.level } returns level
    return mockk<CustomItem>().also { definition ->
        every { definition.customItemsConfigFields } returns fields
        every { definition.itemType } returns CustomItem.ItemType.UNIQUE
        every { definition.permission } returns ""
        every { definition.scalability } returns if (level > 0) CustomItem.Scalability.LIMITED else CustomItem.Scalability.FIXED
    }
}

private fun nativeSample(filename: String, material: Material) = ItemStack(material).apply {
    editMeta {
        ItemTagger.registerEliteItem(it)
        ItemTagger.registerCustomItemId(it, filename)
    }
}

private fun ItemStack.lines() = itemMeta.lore().orEmpty().map(PlainTextComponentSerializer.plainText()::serialize)

private fun withTradeRuntime(test: () -> Unit) {
    MockBukkitTestRuntime.open().use { runtime ->
        val previous = MetadataHandler.PLUGIN
        MetadataHandler.PLUGIN = runtime.createSimplePlugin("EliteMobs")
        val statics = arrayOf(CustomItem::class, ItemTagger::class, EliteItemManager::class, EliteEnchantmentItems::class,
            AdventurersGuildConfig::class, SkillBonusMenuConfig::class, ItemSettingsConfig::class)
        ArcDungeonItemsFixture(runtime).use {
            try {
                mockkStatic(*statics)
                // MockBukkit lacks the retired CustomItemTagContainer probed by the vendor before reading PDC.
                every { ItemTagger.isEliteItem(any()) } answers {
                    firstArg<ItemStack>().persistentDataContainer.has(ItemTagger.eliteMobsItemNamespacedKey, PersistentDataType.BYTE)
                }
                every { EliteItemManager.isEliteMobsItem(any()) } returns true
                every { ItemSettingsConfig.getWeaponEntry() } returns ""
                every { ItemSettingsConfig.getLoreStructure() } returns emptyList()
                test()
            } finally {
                unmockkStatic(*statics)
                MetadataHandler.PLUGIN = previous
            }
        }
    }
}

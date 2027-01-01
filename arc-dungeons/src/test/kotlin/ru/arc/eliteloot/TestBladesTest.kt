package ru.arc.eliteloot

import com.magmaguy.elitemobs.MetadataHandler
import com.magmaguy.elitemobs.api.utils.EliteItemManager
import com.magmaguy.elitemobs.config.ItemSettingsConfig
import com.magmaguy.elitemobs.config.enchantments.EnchantmentsConfig
import com.magmaguy.elitemobs.items.EliteItemLore
import com.magmaguy.elitemobs.items.ItemTagger
import com.magmaguy.elitemobs.skills.SkillType
import com.magmaguy.elitemobs.skills.WeaponIdentityResolver
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.mockito.Mockito
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.staffspells.bladeGrip
import ru.arc.staffspells.controlKeys
import ru.arc.testing.ArcDungeonItemsFixture
import java.util.UUID

class TestBladesTest : FreeSpec({
    "test blades use native levels and binding with one unique grip and one set of controls per style" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { runtime ->
                val owner = runtime.addPlayer("BladeOwner")
                val host = ArcDungeonItemsFixture(runtime)
                val oldPlugin = MetadataHandler.PLUGIN
                MetadataHandler.PLUGIN = runtime.createSimplePlugin("EliteMobs")
                val statics = arrayOf(EliteItemManager::class, ItemTagger::class, ItemSettingsConfig::class, EnchantmentsConfig::class)
                try {
                    mockkStatic(*statics)
                    // Material's default attributes are not implemented by ItemTypeMock.
                    every { EliteItemManager.getAttackSpeed(any()) } returns 1.6
                    every { EliteItemManager.getBaseDamage(any()) } returns 7.0
                    // MockBukkit lacks the retired CustomItemTagContainer probed before EM reads modern PDC.
                    every { ItemTagger.isEliteItem(any()) } answers {
                        firstArg<ItemStack?>()?.itemMeta?.persistentDataContainer
                            ?.has(ItemTagger.eliteMobsItemNamespacedKey, PersistentDataType.BYTE) == true
                    }
                    every { ItemSettingsConfig.getWeaponEntry() } returns ""
                    every { ItemSettingsConfig.getLoreStructure() } returns emptyList()
                    every { ItemSettingsConfig.getLoreResale() } returns "&6Цена продажи: &a\$resale"
                    every { EnchantmentsConfig.getEnchantment("soulbind.yml") } returns mockk { every { isEnabled } returns true }
                    // The native renderer requires the complete server config. Keep the actual level,
                    // identity, soulbind, material, value and ARC presentation calls.
                    Mockito.mockConstruction(EliteItemLore::class.java).use {
                        val styles = BladeStyle.entries
                        val ids = styles.map { it.id }
                        val swords = prepareTestBlades(ids, 20, owner)
                        swords.size shouldBe 5
                        val serials = mutableSetOf<UUID>()
                        swords.forEachIndexed { index, item ->
                            val style = styles[index]
                            item.type shouldBe Material.DIAMOND_SWORD
                            item.amount shouldBe 1
                            EliteItemManager.isEliteMobsItem(item) shouldBe true
                            ItemTagger.getStoredItemLevel(item) shouldBe 20
                            WeaponIdentityResolver.progressionSkill(item) shouldBe SkillType.SWORDS
                            item.persistentDataContainer.get(lostLootSoulbindKey, PersistentDataType.STRING) shouldBe owner.uniqueId.toString()
                            item.persistentDataContainer.has(lostLootSourceKey) shouldBe false
                            item.itemMeta.displayName()!!.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
                            serials.add(UUID.fromString(bladeSerial(item))) shouldBe true
                            item.editMeta { meta -> meta.lore(listOf(Component.text("Цена продажи: 200"))) }
                            repeat(2) { presentEliteItem(item, owner) }
                            ItemTagger.getItemValue(item) shouldBe 0.0
                            val lines = item.itemMeta.lore().orEmpty().map(PlainTextComponentSerializer.plainText()::serialize)
                            lines.none { it.contains(style.title) } shouldBe true
                            lines.count { it.contains("откат ${style.cooldownSeconds} с") } shouldBe 1
                            item.itemMeta.lore().orEmpty().flatMap(::controlKeys) shouldBe listOf("q", "f", "lmb")
                            item.itemMeta.lore().orEmpty().all {
                                it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE
                            } shouldBe true
                            lines.count { it.contains("Парирование") } shouldBe 1
                            lines.none { it.contains("Цена продажи") } shouldBe true
                            owner.inventory.setItemInMainHand(item)
                            bladeGrip(owner)?.style shouldBe style
                            bladeGrip(owner)?.serial shouldBe bladeSerial(item)
                        }
                        val other = prepareTestBlades(listOf("wolf"), 200, owner).single()
                        ItemTagger.getStoredItemLevel(other) shouldBe 200
                        serials.add(UUID.fromString(bladeSerial(other))) shouldBe true
                        prepareTestBlades(listOf("wolf", "bad"), 20, owner).isEmpty() shouldBe true
                        prepareTestBlades(listOf("wolf", "wolf"), 20, owner).isEmpty() shouldBe true
                        every { EnchantmentsConfig.getEnchantment("soulbind.yml") } returns mockk { every { isEnabled } returns false }
                        prepareTestBlades(ids, 20, owner).isEmpty() shouldBe true
                    }
                } finally {
                    unmockkStatic(*statics)
                    MetadataHandler.PLUGIN = oldPlugin
                    host.close()
                }
            }
        }
    }
})

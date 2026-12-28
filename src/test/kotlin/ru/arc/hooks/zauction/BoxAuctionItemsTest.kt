package ru.arc.hooks.zauction

import com.google.gson.JsonObject
import de.tr7zw.changeme.nbtapi.iface.ReadableItemNBT
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.ops.ItemPresets
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.treasure.core.AeKind
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.TreasurePool
import ru.arc.treasure.core.Treasures
import ru.arc.treasure.pouch.PouchDefinition
import ru.arc.treasure.pouch.PouchOpenPresentation
import ru.arc.treasure.pouch.PouchRewardSource
import ru.arc.treasure.pouch.PouchRolls
import ru.arc.treasure.pouch.Pouches
import ru.arc.util.customModelDataOrNull

class BoxAuctionItemsTest : StringSpec({
    "native pouches require their complete item-only pools and exact opening contract" {
        MockBukkitTestRuntime.open().use {
            withBoxData { tags, pools ->
                val gear = Treasure.Item(ItemStack(Material.DIAMOND_SWORD))
                for ((id, model, sources) in listOf(
                    Triple("lootbox_armory", 73020, listOf("weapons", "supplies")),
                    Triple("lootbox_guardian", 73024, listOf("armor", "supplies")),
                    Triple("lootbox_explorer", 73025, listOf("tools", "supplies")),
                    Triple("lootbox_master", 73029, listOf("weapons", "armor", "tools")),
                )) {
                    val spec = JsonObject().apply {
                        addProperty("material", "IRON_INGOT")
                        addProperty("customModelData", model)
                    }
                    val rewards = sources.map { PouchRewardSource("lootbox_" + it, PouchRolls(1, 1)) }
                    val definition = PouchDefinition(id, null, spec, rewards, PouchOpenPresentation(), rewards.size)
                    every { Pouches.get(id) } returns definition
                    for (source in rewards) pools[source.poolId] = TreasurePool(source.poolId, listOf(gear))
                    tags["arc:pouch_id"] = id
                    val key = "pouch:$id"
                    val stack = checkNotNull(BoxAuctionItems.create(key))
                    stack.type shouldBe Material.IRON_INGOT
                    stack.amount shouldBe 1
                    BoxAuctionItems.identify(stack) shouldBe key
                    val pool = rewards.last().poolId
                    pools.remove(pool)
                    BoxAuctionItems.create(key) shouldBe null
                    pools[pool] = TreasurePool(pool, listOf(gear, Treasure.Money()))
                    BoxAuctionItems.create(key) shouldBe null
                    pools[pool] = TreasurePool(pool, listOf(gear))
                    every { Pouches.get(id) } returns definition.copy(rewards = rewards + rewards.first())
                    BoxAuctionItems.create(key) shouldBe null
                }
                BoxAuctionItems.create("pouch:royal") shouldBe null
                BoxAuctionItems.create("pouch:supplies") shouldBe null
            }
        }
    }

    "native presets keep their pool and roll counts, including models shared with pouches" {
        MockBukkitTestRuntime.open().use { paper ->
            withBoxData { tags, pools ->
                BoxAuctionItems.create("preset:ae_lootbox") shouldBe null
                paper.createSimplePlugin("AdvancedEnchantments")
                for ((id, pool, rolls) in listOf(
                    Triple("enchant_supply", "enchant_supply", 1..1),
                    Triple("ae_lootbox", "ae", 1..2),
                    Triple("ae_lootbox_enchanted", "ae_enchanted", 2..3),
                    Triple("ae_lootbox_master", "ae_master", 3..4),
                )) {
                    val stack = ItemStack(Material.IRON_INGOT).apply {
                        editMeta { meta ->
                            val model = meta.customModelDataComponent
                            model.floats = listOf(73022f + rolls.first)
                            meta.setCustomModelDataComponent(model)
                        }
                    }
                    every { ItemPresets.resolveStacks(id, 1) } returns Result.success(listOf(stack))
                    pools[pool] = TreasurePool(pool, listOf(Treasure.Ae(AeKind.RANDOM_BOOK)))
                    tags.clear()
                    tags["arc:treasure_key"] = pool
                    tags["arc:treasure_rolls_min"] = rolls.first
                    tags["arc:treasure_rolls_max"] = rolls.last
                    val key = "preset:$id"
                    BoxAuctionItems.create(key) shouldBe stack
                    BoxAuctionItems.identify(stack) shouldBe key
                    tags["arc:treasure_rolls_max"] = 64
                    BoxAuctionItems.create(key) shouldBe null
                    tags["arc:treasure_rolls_max"] = rolls.last
                    tags["arc:pouch_id"] = "lootbox_guardian"
                    BoxAuctionItems.identify(stack) shouldBe null
                    tags.remove("arc:pouch_id")
                    stack.editPersistentDataContainer {
                        it.set(NamespacedKey("arc", "owner_uuid"), PersistentDataType.STRING, "owner")
                    }
                    BoxAuctionItems.create(key) shouldBe null
                }
                tags.clear()
                BoxAuctionItems.identify(ItemStack(Material.IRON_INGOT)) shouldBe null
                BoxAuctionItems.create("preset:money_bag") shouldBe null
                BoxAuctionItems.create("preset:enchant_boss_supply") shouldBe null
            }
        }
    }
})

/** MockBukkit has no native custom-data view. Exercise the same root reader as the server. */
private fun withBoxData(test: (MutableMap<String, Any>, MutableMap<String, TreasurePool>) -> Unit) {
    val tags = mutableMapOf<String, Any>()
    val pools = mutableMapOf<String, TreasurePool>()
    val data = mockk<ReadableItemNBT>()
    every { data.hasTag(any()) } answers { firstArg<String>() in tags }
    every { data.getString(any()) } answers { tags[firstArg<String>()] as? String ?: "" }
    every { data.getInteger(any()) } answers { tags[firstArg<String>()] as? Int ?: 0 }
    mockkObject(Treasures, Pouches, ItemPresets, BoxAuctionItems)
    try {
        every { BoxAuctionItems.identify(any()) } answers {
            firstArg<ItemStack>().customModelDataOrNull?.let { BoxAuctionItems.keyFromRoot(it, data) }
        }
        every { Treasures.loadedPools() } answers { pools.values.toList() }
        every { Treasures.getPool(any()) } answers { pools[firstArg<String>()] }
        test(tags, pools)
    } finally {
        unmockkObject(Treasures, Pouches, ItemPresets, BoxAuctionItems)
    }
}

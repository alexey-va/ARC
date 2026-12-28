package ru.arc.hooks.zauction

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.ShapelessRecipe
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.travelanchors.TravelAnchorsModule
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.TreasurePool
import ru.arc.treasure.core.Treasures
import ru.arc.weaving.Cabinet
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class AuctionStockItemsTest : StringSpec({
    "creates only selected empty cabinet kits with their native identity" {
        MockBukkitTestRuntime.open().use {
            for (cabinet in listOf(Cabinet.LIBRARY, Cabinet.TEA, Cabinet.HERBALIST, Cabinet.RELIQUARY,
                Cabinet.GRAMOPHONE, Cabinet.CLOCK)) {
                val stack = checkNotNull(AuctionStockItems.create(cabinet.id))
                stack shouldBe cabinet.item()
                Cabinet.from(stack) shouldBe cabinet
                stack.persistentDataContainer.keys shouldBe setOf(NamespacedKey("arc", "cabinet"))
            }
            AuctionStockItems.create(Cabinet.THRONE.id) shouldBe null
            AuctionStockItems.create("minecraft:diamond") shouldBe null
        }
    }

    "uses the canonical ItemsAdder stack only while both providers are active" {
        MockBukkitTestRuntime.open().use { paper ->
            val models = paper.createSimplePlugin("ItemsAdder")
            val id = "gold_guns:gold_five_seven"
            val prototype = ItemStack(Material.PAPER).apply {
                editMeta { it.customName(Component.text("FN Five-seveN")) }
            }
            val native = mockk<CustomStack>()
            mockkStatic(CustomStack::class)
            try {
                every { CustomStack.getInstance(id) } returns native
                every { CustomStack.byItemStack(any<ItemStack>()) } returns native
                every { native.itemStack } returns prototype
                every { native.namespacedID } returns id
                AuctionStockItems.create(id) shouldBe null

                paper.createSimplePlugin("ArcEvents")
                val listed = checkNotNull(AuctionStockItems.create(id))
                listed shouldBe prototype
                (listed === prototype) shouldBe false
                AuctionStockItems.create("gold_guns:gold_toz_34") shouldBe null

                every { native.namespacedID } returns "gold_guns:gold_g36"
                AuctionStockItems.create(id) shouldBe null
                every { native.namespacedID } returns id
                every { native.itemStack } returns prototype.clone().apply { mark(NamespacedKey("arcevents", "event_item")) }
                AuctionStockItems.create(id) shouldBe null
                every { native.itemStack } returns prototype
                paper.server.pluginManager.disablePlugin(models)
                AuctionStockItems.create(id) shouldBe null
                Cabinet.from(AuctionStockItems.create(Cabinet.LIBRARY.id)) shouldBe Cabinet.LIBRARY
            } finally {
                unmockkStatic(CustomStack::class)
            }
        }
    }

    "copies one treasure weapon with its name model and enchantment" {
        MockBukkitTestRuntime.open().use {
            val poolId = "lootbox_weapons"
            val entryId = "storm_bow"
            val id = "$poolId:$entryId"
            val title = Component.text("Грозовой лук")
            val prototype = ItemStack(Material.BOW, 3).apply {
                editMeta { meta ->
                    meta.customName(title)
                    val model = meta.customModelDataComponent
                    model.floats = listOf(10027f)
                    meta.setCustomModelDataComponent(model)
                    meta.addEnchant(Enchantment.POWER, 4, true)
                }
            }
            var pool: TreasurePool? = TreasurePool(poolId, listOf(Treasure.Item(prototype, id = entryId)))
            mockkObject(Treasures)
            try {
                every { Treasures.loadedPools() } answers { pool?.let(::listOf) }
                every { Treasures.getPool(poolId) } answers { pool }
                val listed = checkNotNull(AuctionStockItems.create(id))
                listed.amount shouldBe 1
                listed.itemMeta.customName() shouldBe title
                listed.itemMeta.customModelDataComponent.floats shouldBe listOf(10027f)
                listed.getEnchantmentLevel(Enchantment.POWER) shouldBe 4
                prototype.amount shouldBe 3

                prototype.mark(NamespacedKey("elitemobs", "soulbind"))
                AuctionStockItems.create(id) shouldBe null
                prototype.persistentDataContainer.has(NamespacedKey("elitemobs", "soulbind")) shouldBe true
                pool = TreasurePool(poolId, listOf(Treasure.Item(ItemStack(Material.BOW), id = entryId)))
                AuctionStockItems.create(id) shouldBe null
                pool = TreasurePool(poolId, listOf(Treasure.Money(10.0, 10.0, id = entryId)))
                AuctionStockItems.create(id) shouldBe null
                pool = null
                AuctionStockItems.create(id) shouldBe null
            } finally {
                unmockkObject(Treasures)
            }
        }
    }

    "furniture uses the exact tradeable model without needing the firearm plugin" {
        MockBukkitTestRuntime.open().use { paper ->
            val furniture = SpecialOffer.entries.filter { it.kind in setOf(Specialty.SEAT, Specialty.FURNITURE, Specialty.OUTDOOR) }
            furniture.size shouldBe 20
            val provider = paper.createSimplePlugin("ItemsAdder")
            val prototype = ItemStack(Material.PAPER).apply { editMeta { it.itemName(Component.text("model")) } }
            val native = mockk<CustomStack>()
            mockkStatic(CustomStack::class)
            try {
                every { CustomStack.getInstance(any<String>()) } returns native
                every { CustomStack.byItemStack(any<ItemStack>()) } returns native
                every { native.itemStack } returns prototype
                for (offer in furniture) {
                    every { native.namespacedID } returns offer.key
                    val issued = checkNotNull(offer.create())
                    (issued === prototype) shouldBe false
                    SpecialOffer.identify(issued) shouldBe offer
                }
                every { native.namespacedID } returns "gold_guns:gold_five_seven"
                furniture.first().create() shouldBe null
                AuctionStockItems.furniture(SpecialOffer.GOLD_FIVE_SEVEN) shouldBe null
                every { native.namespacedID } returns furniture.first().key
                every { native.itemStack } returns prototype.clone().apply { mark(NamespacedKey("arc", "owner")) }
                furniture.first().create() shouldBe null
                paper.server.pluginManager.disablePlugin(provider)
                furniture.first().create() shouldBe null
            } finally {
                unmockkStatic(CustomStack::class)
            }
        }
    }

    "uses an enabled ArcDrawers recipe with the matching material and string marker" {
        MockBukkitTestRuntime.open().use { paper ->
            val marker = NamespacedKey("arcdrawers", "item")
            val plugin = paper.createSimplePlugin("ArcDrawers")
            fun recipe(id: String, result: ItemStack) =
                ShapelessRecipe(NamespacedKey("arcdrawers", id), result).addIngredient(Material.IRON_NUGGET)

            AuctionStockItems.create("arcdrawers:drawer_4") shouldBe null
            for (id in listOf("drawer_1", "drawer_2", "drawer_4", "controller")) {
                val material = if (id == "controller") Material.BLAST_FURNACE else Material.BARREL
                val prototype = ItemStack(material).apply {
                    editMeta { it.itemName(Component.text(id)) }
                    editPersistentDataContainer { it.set(marker, PersistentDataType.STRING, id) }
                }
                paper.server.addRecipe(recipe(id, prototype)) shouldBe true
                val listed = checkNotNull(AuctionStockItems.create("arcdrawers:$id"))
                listed shouldBe prototype
                (listed === prototype) shouldBe false
            }

            val id = "drawer_4"
            val key = "arcdrawers:$id"
            val badStacks = listOf(
                ItemStack(Material.DIRT).apply { editPersistentDataContainer { it.set(marker, PersistentDataType.STRING, id) } },
                ItemStack(Material.BARREL).apply { editPersistentDataContainer { it.set(marker, PersistentDataType.STRING, "drawer_2") } },
                ItemStack(Material.BARREL).apply { mark(marker) },
            )
            for (bad in badStacks) {
                paper.server.removeRecipe(NamespacedKey("arcdrawers", id)) shouldBe true
                paper.server.addRecipe(recipe(id, bad)) shouldBe true
                AuctionStockItems.create(key) shouldBe null
            }
            paper.server.pluginManager.disablePlugin(plugin)
            AuctionStockItems.create("arcdrawers:drawer_1") shouldBe null
        }
    }

    "accepts only a pair from the travel anchor factory and rejects shared or named anchors" {
        MockBukkitTestRuntime.open().use {
            val id = "arc:travel_anchor"
            val pair = ItemStack(Material.LODESTONE, 2).apply { mark(NamespacedKey("arc", "travel_anchor_item")) }
            mockkObject(TravelAnchorsModule)
            try {
                every { TravelAnchorsModule.createTradeAnchorPair() } returns pair
                AuctionStockItems.create(id) shouldBe pair
                every { TravelAnchorsModule.createTradeAnchorPair() } returns pair.asOne()
                AuctionStockItems.create(id) shouldBe null
                every { TravelAnchorsModule.createTradeAnchorPair() } returns ItemStack(Material.LODESTONE, 2)
                AuctionStockItems.create(id) shouldBe null
                for (marker in listOf("travel_anchor_shared_item", "travel_anchor_item_owner", "travel_anchor_name")) {
                    every { TravelAnchorsModule.createTradeAnchorPair() } returns pair.clone().apply {
                        mark(NamespacedKey("arc", marker))
                    }
                    AuctionStockItems.create(id) shouldBe null
                }
                every { TravelAnchorsModule.createTradeAnchorPair() } returns null
                AuctionStockItems.create(id) shouldBe null
            } finally {
                unmockkObject(TravelAnchorsModule)
            }
        }
    }

    "rejects ownership match and lifetime markers without overwriting the stack" {
        MockBukkitTestRuntime.open().use {
            val plain = ItemStack(Material.PAPER).apply {
                editPersistentDataContainer {
                    it.set(NamespacedKey("arcevents", "world_firearm"), PersistentDataType.STRING, "FIVE_SEVEN")
                }
            }
            AuctionStockItems.isTransferable(plain) shouldBe true
            AuctionStockItems.isTransferable(ItemStack.empty()) shouldBe false
            for (key in listOf(
                NamespacedKey("elitemobs", "soulbind"), NamespacedKey("arcevents", "event_item"),
                NamespacedKey("arcevents", "match_id"), NamespacedKey("other", "owner"),
                NamespacedKey("other", "temporary"), NamespacedKey("other", "expires_at"),
            )) {
                val restricted = plain.clone().apply { mark(key) }
                val before = restricted.clone()
                AuctionStockItems.isTransferable(restricted) shouldBe false
                restricted shouldBe before
            }
            val trophy = plain.clone().apply {
                editPersistentDataContainer {
                    it.set(NamespacedKey("arc", "season_trophy"), PersistentDataType.STRING, "arc:winter")
                    it.set(NamespacedKey("arc", "season_trophy_owner"), PersistentDataType.STRING, UUID.randomUUID().toString())
                }
            }
            AuctionStockItems.isTransferable(trophy) shouldBe false
        }
    }

    "rejects factory and transfer calls outside the server thread" {
        MockBukkitTestRuntime.open().use {
            val kit = Cabinet.TEA.item()
            val result = CompletableFuture.supplyAsync {
                AuctionStockItems.create(Cabinet.TEA.id) to AuctionStockItems.isTransferable(kit)
            }.get(5, TimeUnit.SECONDS)
            result.first shouldBe null
            result.second shouldBe false
        }
    }
})

private fun ItemStack.mark(key: NamespacedKey) {
    editPersistentDataContainer { it.set(key, PersistentDataType.BYTE, 1.toByte()) }
}

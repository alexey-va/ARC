package ru.arc.hooks.zauction

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import ru.arc.dungeons.api.ArcDungeonsService
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class EliteAuctionItemsTest : StringSpec({
    "native keys round-trip through the market without a player and remain readable after provider unload" {
        MockBukkitTestRuntime.open().use { runtime ->
            val offers = SpecialOffer.entries.filter { it.key.startsWith("elitemobs:") }
            offers.count { it.material == Material.ENCHANTED_BOOK } shouldBe 14
            offers.size shouldBe 21
            val service = mockk<ArcDungeonsService>()
            val manager = runtime.server.servicesManager
            val plugin = runtime.createSimplePlugin("ArcDungeons")
            EliteAuctionItems.create(offers.first().key) shouldBe null
            manager.register(ArcDungeonsService::class.java, service, plugin, ServicePriority.Normal)
            for (offer in offers) {
                val filename = offer.key.substringAfter(':') + ".yml"
                val native = nativeTradeStack(filename, offer.material)
                every { service.createTradeItem(filename) } returns native
                val listed = checkNotNull(offer.create())
                listed shouldBe native
                EliteAuctionItems.identify(listed.clone()) shouldBe offer.key
                SpecialOffer.identify(listed.clone()) shouldBe offer
            }
            manager.unregister(ArcDungeonsService::class.java, service)
            val saved = nativeTradeStack("enchanted_book_hunter.yml", Material.ENCHANTED_BOOK)
            EliteAuctionItems.identify(saved) shouldBe "elitemobs:enchanted_book_hunter"
            EliteAuctionItems.create("elitemobs:enchanted_book_hunter") shouldBe null
        }
    }

    "rejects foreign, incomplete, restricted and mislabelled items without removing their metadata" {
        MockBukkitTestRuntime.open().use { runtime ->
            val service = mockk<ArcDungeonsService>()
            runtime.server.servicesManager.register(
                ArcDungeonsService::class.java, service, runtime.createSimplePlugin("ArcDungeons"), ServicePriority.Normal,
            )
            val key = "elitemobs:primis_invaders_drop_spear"
            val filename = "primis_invaders_drop_spear.yml"
            for (unknown in listOf("minecraft:primis_invaders_drop_spear", "elitemobs:elite_lucky_ticket", "elitemobs:../$filename")) {
                EliteAuctionItems.create(unknown) shouldBe null
            }
            CompletableFuture.supplyAsync { EliteAuctionItems.create(key) }.get(5, TimeUnit.SECONDS) shouldBe null
            verify(exactly = 0) { service.createTradeItem(any()) }

            val genuine = nativeTradeStack(filename, Material.IRON_SPEAR)
            val restricted = genuine.clone().apply {
                editPersistentDataContainer { it.set(NamespacedKey("elitemobs", "soulbind"), PersistentDataType.STRING, "owner") }
            }
            val wrongMarker = genuine.clone().apply {
                editPersistentDataContainer { it.set(NamespacedKey("elitemobs", "elitemobsitem"), PersistentDataType.INTEGER, 1) }
            }
            val malformed = genuine.clone().apply {
                editPersistentDataContainer { it.set(NamespacedKey("elitemobs", "custom_item_id"), PersistentDataType.BYTE, 1) }
            }
            for (bad in listOf(ItemStack(Material.IRON_SPEAR), wrongMarker, malformed, restricted,
                nativeTradeStack(filename, Material.PAPER), nativeTradeStack("unknown.yml", Material.IRON_SPEAR),
                genuine.clone().apply { amount = 2 })) {
                val before = bad.clone()
                every { service.createTradeItem(filename) } returns bad
                EliteAuctionItems.create(key) shouldBe null
                EliteAuctionItems.identify(bad) shouldBe null
                bad shouldBe before
            }
            every { service.createTradeItem(filename) } returns nativeTradeStack("primis_ice_village_mobs_drop_spear.yml", Material.IRON_SPEAR)
            EliteAuctionItems.create(key) shouldBe null
            every { service.createTradeItem(filename) } returns genuine
            EliteAuctionItems.create(key) shouldBe genuine
        }
    }
})

private fun nativeTradeStack(filename: String, material: Material) = ItemStack(material).apply {
    editPersistentDataContainer {
        it.set(NamespacedKey("elitemobs", "elitemobsitem"), PersistentDataType.BYTE, 1)
        it.set(NamespacedKey("elitemobs", "custom_item_id"), PersistentDataType.STRING, filename)
    }
}

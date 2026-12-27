package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.potion.PotionType
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class DungeonSupplyShopTest : FreeSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "dungeon case generator exposes stable voucher definitions" {
        DungeonCaseRewards.definition("loot_case") shouldBe
            "dungeon-case-v1:loot_case:combat-cap=20:levels=80/60,90/30,100/10:type=random:boss-unique=false"
        DungeonCaseRewards.definition("unknown") shouldBe null
    }

    "defaults include supplies and the merchant scroll" {
        DungeonSupplyShop().list() shouldBe DEFAULT_SUPPLY_OFFERS
    }

    "supplies can be bought once outside a dungeon" {
        val player = paper.addPlayer("prepared-buyer")
        val economy = FakeSupplyEconomy(100.0)
        val offer = SupplyOffer("food", Material.BREAD, 16, 20.0)
        val shop = DungeonSupplyShop(offers = { listOf(offer) }, economy = economy)
        val quote = shop.quote(player, offer)!!

        shop.buy(player, quote, null) shouldBe SupplyResult.BOUGHT
        player.inventory.storageContents.filterNotNull().single { !it.type.isAir }.amount shouldBe 16
        economy.balance(player) shouldBe 80.0
        shop.buy(player, quote, null) shouldBe SupplyResult.CHANGED
        economy.withdraws shouldBe 1
    }

    "entering or leaving a dungeon invalidates an open supply purchase before charging" {
        val player = paper.addPlayer("travelling-buyer")
        val inside = DungeonPanelView(paper.addSimpleWorld("dungeon").uid, DungeonVisit("run"), null)
        var current: DungeonPanelView? = null
        val economy = FakeSupplyEconomy(100.0)
        val offer = SupplyOffer("food", Material.BREAD, 16, 20.0)
        val shop = DungeonSupplyShop({ listOf(offer) }, { current }, economy)
        val quote = shop.quote(player, offer)!!

        current = inside
        shop.buy(player, quote, null) shouldBe SupplyResult.OUTSIDE
        current = null
        shop.buy(player, quote, inside) shouldBe SupplyResult.OUTSIDE
        economy.withdraws shouldBe 0
        player.inventory.storageContents.filterNotNull().filterNot { it.type.isAir } shouldBe emptyList()
    }

    "healing purchase delivers one drinkable healing potion and debits its price" {
        val player = paper.addPlayer("healing-buyer")
        val expected = DungeonPanelView(paper.addSimpleWorld("dungeon").uid, DungeonVisit("run"), null)
        val economy = FakeSupplyEconomy(20.0)
        val shop = DungeonSupplyShop(current = { expected }, economy = economy)
        val offer = shop.list().single { it.id == "healing" }
        val quote = shop.quote(player, offer)!!
        shop.buy(player, quote, expected) shouldBe SupplyResult.BOUGHT
        val delivered = player.inventory.storageContents.filterNotNull().single { !it.type.isAir }
        delivered.type shouldBe Material.POTION
        delivered.amount shouldBe 1
        (delivered.itemMeta as PotionMeta).basePotionType shouldBe PotionType.HEALING
        economy.balance(player) shouldBe 0.0
        economy.withdraws shouldBe 1
    }

    "rejects stale offer and stale dungeon run before charging" {
        val player = paper.addPlayer("buyer")
        val world = paper.addSimpleWorld("dungeon")
        val expected = DungeonPanelView(world.uid, DungeonVisit("run-1"), null)
        val economy = FakeSupplyEconomy(100.0)
        var catalog = listOf(SupplyOffer("food", Material.BREAD, 2, 20.0))
        val shop = DungeonSupplyShop({ catalog }, { expected }, economy)
        val quote = shop.quote(player, catalog.single())!!
        catalog = listOf(SupplyOffer("food", Material.BREAD, 2, 21.0))
        shop.buy(player, quote, expected) shouldBe SupplyResult.ITEM_UNAVAILABLE
        val current = expected.copy(visit = expected.visit.copy(run = "run-2"))
        shop.buy(player, quote, current) shouldBe SupplyResult.OUTSIDE
        economy.withdraws shouldBe 0
    }

    "full storage is rejected without charging" {
        val player = paper.addPlayer("full")
        val world = paper.addSimpleWorld("dungeon")
        repeat(36) { player.inventory.setItem(it, ItemStack(Material.STONE, 64)) }
        val expected = DungeonPanelView(world.uid, DungeonVisit("run"), null)
        val economy = FakeSupplyEconomy(100.0)
        val offer = SupplyOffer("food", Material.BREAD, 2, 20.0)
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy)
        shop.buy(player, shop.quote(player, offer)!!, expected) shouldBe SupplyResult.NO_SPACE
        economy.withdraws shouldBe 0
    }

    "insufficient funds leaves inventory unchanged" {
        val player = paper.addPlayer("poor")
        val world = paper.addSimpleWorld("dungeon")
        val expected = DungeonPanelView(world.uid, DungeonVisit("run"), null)
        val economy = FakeSupplyEconomy(1.0)
        val offer = SupplyOffer("food", Material.BREAD, 2, 20.0)
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy)
        shop.buy(player, shop.quote(player, offer)!!, expected) shouldBe SupplyResult.NO_MONEY
        player.inventory.itemInMainHand.type shouldBe Material.AIR
        economy.withdraws shouldBe 0
    }

    "successful purchase charges once and keeps exact amount" {
        val player = paper.addPlayer("success")
        val world = paper.addSimpleWorld("dungeon")
        val expected = DungeonPanelView(world.uid, DungeonVisit("run"), null)
        val economy = FakeSupplyEconomy(100.0)
        val offer = SupplyOffer("food", Material.BREAD, 16, 20.0)
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy)
        shop.buy(player, shop.quote(player, offer)!!, expected) shouldBe SupplyResult.BOUGHT
        player.inventory.storageContents.filterNotNull().sumOf { if (it.type == Material.BREAD) it.amount else 0 } shouldBe 16
        economy.withdraws shouldBe 1
        shop.buy(player, shop.quote(player, offer)!!, expected) shouldBe SupplyResult.BOUGHT
        economy.withdraws shouldBe 2
    }

    "case odds are exclusive and levels never exceed combat or the case cap" {
        (0..99).groupingBy(::caseBook).eachCount() shouldBe mapOf(
            "critical_strikes" to 40, "ice_breaker" to 30, "lightning" to 20, "flamethrower" to 10)
        (0..99).groupingBy { caseLevel(100, 20, it) }.eachCount() shouldBe mapOf(16 to 60, 18 to 30, 20 to 10)
        (0..99).groupingBy { caseLevel(100, 40, it) }.eachCount() shouldBe mapOf(32 to 60, 36 to 30, 40 to 10)
        (0..99).map { caseLevel(1, 40, it) }.distinct() shouldBe listOf(1)
        (0..99).all { caseLevel(13, 40, it) in 1..13 } shouldBe true
    }

    "case is rolled only at purchase and the same confirmation cannot buy twice" {
        val player = paper.addPlayer("case-buyer")
        val expected = DungeonPanelView(paper.addSimpleWorld("dungeon").uid, DungeonVisit("run"), null)
        val economy = FakeSupplyEconomy(400.0)
        val offer = SupplyOffer("loot_case", Material.CHEST, 1, 200.0)
        var rolls = 0
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy,
            createItem = { _, _ -> ItemStack(Material.CHEST) },
            createReward = { _, _ -> rolls++; ItemStack(Material.IRON_SWORD) })
        val quote = shop.quote(player, offer)!!
        rolls shouldBe 0
        shop.buy(player, quote, expected) shouldBe SupplyResult.BOUGHT
        shop.buy(player, quote, expected) shouldBe SupplyResult.CHANGED
        rolls shouldBe 1
        economy.withdraws shouldBe 1
        player.inventory.storageContents.filterNotNull().single { !it.type.isAir }.type shouldBe Material.IRON_SWORD
    }

    "foreign quote and unavailable reward never charge or deliver the case icon" {
        val player = paper.addPlayer("case-owner")
        val other = paper.addPlayer("other-buyer")
        val expected = DungeonPanelView(paper.addSimpleWorld("dungeon").uid, DungeonVisit("run"), null)
        val economy = FakeSupplyEconomy(400.0)
        val offer = SupplyOffer("loot_case", Material.CHEST, 1, 200.0)
        var rolls = 0
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy,
            createItem = { _, _ -> ItemStack(Material.CHEST) }, createReward = { _, _ -> rolls++; null })
        val quote = shop.quote(player, offer)!!
        shop.buy(other, quote, expected) shouldBe SupplyResult.CHANGED
        rolls shouldBe 0
        shop.buy(player, quote, expected) shouldBe SupplyResult.ITEM_UNAVAILABLE
        economy.withdraws shouldBe 0
        player.inventory.storageContents.filterNotNull().count { !it.type.isAir } shouldBe 0
    }

    "case cannot roll without space or funds" {
        val player = paper.addPlayer("case-full")
        val expected = DungeonPanelView(paper.addSimpleWorld("dungeon").uid, DungeonVisit("run"), null)
        val economy = FakeSupplyEconomy(100.0)
        val offer = SupplyOffer("loot_case", Material.CHEST, 1, 200.0)
        var rolls = 0
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy,
            createItem = { _, _ -> ItemStack(Material.CHEST) }, createReward = { _, _ -> rolls++; ItemStack(Material.IRON_SWORD) })
        val quote = shop.quote(player, offer)!!
        shop.buy(player, quote, expected) shouldBe SupplyResult.NO_MONEY
        repeat(36) { player.inventory.setItem(it, ItemStack(Material.STONE, 64)) }
        shop.buy(player, quote, expected) shouldBe SupplyResult.NO_SPACE
        rolls shouldBe 0
        economy.withdraws shouldBe 0
    }

    "inventory checks read live case markers without copying item metadata" {
        val player = paper.addPlayer("case-check")
        val book = ItemStack(Material.BOOK)
        val item = mockk<ItemStack>()
        every { item.itemMeta } answers { book.itemMeta }
        every { item.persistentDataContainer } answers { book.persistentDataContainer }
        DungeonCaseRewards.foreign(null, player) shouldBe false
        DungeonCaseRewards.foreign(ItemStack(Material.AIR), player) shouldBe false
        DungeonCaseRewards.foreign(item, player) shouldBe false
        book.editMeta {
            it.persistentDataContainer.set(NamespacedKey("arc", "dungeon_case_reward"), PersistentDataType.BYTE, 1)
            it.persistentDataContainer.set(NamespacedKey("elitemobs", "soulbind"), PersistentDataType.STRING, UUID.randomUUID().toString())
        }
        DungeonCaseRewards.foreign(item, player) shouldBe true
        book.editMeta { it.persistentDataContainer.set(NamespacedKey("arc", "dungeon_case_reward"), PersistentDataType.STRING, "legacy") }
        DungeonCaseRewards.foreign(item, player) shouldBe false
        verify(exactly = 0) { item.itemMeta }
    }

    "case book ownership follows native soulbind including legitimate unbinding" {
        val owner = paper.addPlayer("book-owner")
        val other = paper.addPlayer("book-other")
        val book = ItemStack(Material.BOOK)
        book.editMeta {
            it.persistentDataContainer.set(NamespacedKey("arc", "dungeon_case_reward"), PersistentDataType.BYTE, 1)
            it.persistentDataContainer.set(NamespacedKey("elitemobs", "soulbind"), PersistentDataType.STRING, owner.uniqueId.toString())
        }
        DungeonCaseRewards.foreign(book, owner) shouldBe false
        DungeonCaseRewards.foreign(book, other) shouldBe true
        book.editMeta { it.persistentDataContainer.remove(NamespacedKey("elitemobs", "soulbind")) }
        DungeonCaseRewards.foreign(book, other) shouldBe false
    }

    "invalid catalog values are disabled" {
        val shop = DungeonSupplyShop(offers = { listOf(
            SupplyOffer("zero", Material.BREAD, 0, 20.0),
            SupplyOffer("negative", Material.BREAD, 1, -1.0),
            SupplyOffer("nan", Material.BREAD, 1, Double.NaN),
        ) })
        shop.list() shouldBe emptyList()
    }

    "a throwing debit restores the delivered item" {
        val player = paper.addPlayer("debit-failure")
        val world = paper.addSimpleWorld("dungeon")
        val expected = DungeonPanelView(world.uid, DungeonVisit("run"), null)
        val economy = object : DungeonSupplyEconomy {
            override fun balance(player: org.bukkit.entity.Player) = 20.0
            override fun withdraw(player: org.bukkit.entity.Player, amount: Double): Boolean = error("wallet unavailable")
        }
        val offer = SupplyOffer("food", Material.BREAD, 2, 20.0)
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy)
        shop.buy(player, shop.quote(player, offer)!!, expected) shouldBe SupplyResult.PAYMENT_FAILED
        player.inventory.storageContents.filterNotNull().sumOf { if (it.type == Material.BREAD) it.amount else 0 } shouldBe 0
    }

    "quote preserves custom item metadata and metadata changes invalidate it" {
        val player = paper.addPlayer("metadata")
        val world = paper.addSimpleWorld("dungeon")
        val expected = DungeonPanelView(world.uid, DungeonVisit("run"), null)
        val offer = SupplyOffer("scroll", Material.PAPER, 1, 20.0, "merchant")
        val key = NamespacedKey("arc", "supply")
        var marker = "one"
        val economy = FakeSupplyEconomy(100.0)
        val shop = DungeonSupplyShop({ listOf(offer) }, { expected }, economy, createItem = { _, item ->
            ItemStack(item.material, item.amount).also { stack ->
                stack.editMeta { meta ->
                    meta.displayName(Component.text("Scroll"))
                    meta.persistentDataContainer.set(key, PersistentDataType.STRING, marker)
                }
            }
        })
        val quote = shop.quote(player, offer)!!
        marker = "two"
        shop.buy(player, quote, expected) shouldBe SupplyResult.CHANGED
        marker = "one"
        shop.buy(player, quote, expected) shouldBe SupplyResult.BOUGHT
        val delivered = player.inventory.storageContents.filterNotNull().single { it.type == Material.PAPER }
        delivered.itemMeta!!.persistentDataContainer.get(key, PersistentDataType.STRING) shouldBe "one"
    }
})

private class FakeSupplyEconomy(private var funds: Double) : DungeonSupplyEconomy {
    var withdraws = 0
    override fun balance(player: org.bukkit.entity.Player): Double = funds
    override fun withdraw(player: org.bukkit.entity.Player, amount: Double): Boolean {
        if (funds < amount) return false
        funds -= amount
        withdraws++
        return true
    }
}

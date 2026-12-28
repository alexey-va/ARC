package ru.arc.hooks.zauction

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.FireworkMeta
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import ru.arc.config.Config
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.RedisOperations
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import kotlin.random.Random

class AuctionRotationTest : StringSpec({
    "old files stay disabled and a configured account only runs on the spawn leader" {
        val root = Files.createTempDirectory("auction-settings")
        try {
            val file = Files.createDirectories(root.resolve("modules")).resolve("auction.yml")
            Files.writeString(file, "broadcast-items: false\nother: keep\n")
            val old = Config.loadWithBundledDefaults(root, "modules/auction.yml")
            old.bool("broadcast-items") shouldBe false
            old.string("other") shouldBe "keep"
            old.mergeMissingFromBundled("modules/auction.yml") shouldBe false
            AuctionSeller.read(old, "spawn", true) shouldBe null
            val id = UUID.randomUUID()
            fun load(uuid: String): Config {
                Files.writeString(file, "auto-listing:\n  enabled: true\n  seller-name: TestSeller\n  seller-uuid: '$uuid'\n")
                return Config.loadWithBundledDefaults(root, "modules/auction.yml")
            }
            val config = load(id.toString())
            StockExchange.read(config.stringList("auto-listing.exchange")) shouldBe emptyList()
            AuctionSeller.read(config, "spawn", true) shouldBe AuctionSeller(id, "TestSeller")
            AuctionSeller.read(config, "survival", true) shouldBe null
            AuctionSeller.read(config, "spawn", false) shouldBe null
            AuctionSeller.read(config, "lab", true) shouldBe null
            shouldThrow<IllegalArgumentException> { AuctionSeller.read(load("1-2-3-4-5"), "spawn", true) }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "catalog contains plain tradeable stacks and unarmed flight-one rockets" {
        MockBukkitTestRuntime.open().use {
            val lots = AuctionSupplies.catalog
            lots.size shouldBe 360
            lots.map { it.type }.toSet().size shouldBe lots.size
            lots.count { it.featured } shouldBe 95
            SupplyGroup.entries.sumOf { it.perPage } shouldBe 24
            lots.sumOf { it.coins } shouldBe 20996
            lots.sumOf { it.count } shouldBe 2807
            for (lot in lots) {
                val stack = lot.stack()
                stack.amount shouldBe lot.count
                stack.type shouldBe lot.type
                (stack.amount in 1..stack.maxStackSize) shouldBe true
                (lot.coins in 20..250) shouldBe true
                if (lot.type == Material.FIREWORK_ROCKET) {
                    val meta = stack.itemMeta as FireworkMeta
                    meta.power shouldBe 1
                    meta.hasEffects() shouldBe false
                } else stack shouldBe ItemStack(lot.type, lot.count)
            }
        }
    }

    "each new page mixes useful supplies without duplicates and subsequent rotation also offers niche goods" {
        val firstPicks = mutableSetOf<Material>()
        val regularPicks = mutableSetOf<Material>()
        for (seed in 1..50) {
            val random = Random(seed)
            val occupied = mutableSetOf<Material>()
            repeat(2) {
                val page = List(24) {
                    val stock = MarketStock(occupied.size, occupied)
                    val lot = checkNotNull(AuctionSupplies.select(stock, null, true, random) { true })
                    lot.featured shouldBe true
                    firstPicks += lot.type
                    occupied.add(lot.type) shouldBe true
                    lot.group
                }
                page.groupingBy { it }.eachCount() shouldBe SupplyGroup.entries.associateWith { it.perPage }
            }
            AuctionSupplies.select(MarketStock(48, occupied), null, false, random) { true } shouldBe null
            repeat(50) {
                val selected = AuctionSupplies.select(MarketStock(0, emptySet()), null, false, random) { true }
                regularPicks += checkNotNull(selected).type
            }
        }
        firstPicks shouldBe AuctionSupplies.catalog.filter { it.featured }.map { it.type }.toSet()
        (regularPicks.size > 200) shouldBe true
    }

    "other sellers and provider restrictions take precedence over preferred supplies" {
        val stock = MarketStock(46, setOf(Material.GOLDEN_CARROT, Material.DARK_PRISMARINE))
        val remaining = AuctionSupplies.catalog.single { it.type == Material.FLINT }
        AuctionSupplies.select(stock, "ARROW", true, Random(5)) {
            it.type in stock.occupied || it.type == Material.ARROW || it == remaining
        } shouldBe remaining
        AuctionSupplies.select(stock, "ARROW", true, Random(5)) { false } shouldBe null
    }

    "a missing or failed stack read has only one retry and persistent failures remain unpublished" {
        for (missing in listOf(false, true)) {
            var reads = 0
            fun read(): CompletableFuture<Int?> {
                reads++
                return if (missing) CompletableFuture.completedFuture(null)
                else CompletableFuture.failedFuture(IllegalStateException("storage unavailable"))
            }
            readStoredLot { if (reads == 0) read() else CompletableFuture.completedFuture(47).also { reads++ } }
                .join() shouldBe 47
            reads shouldBe 2
            reads = 0
            shouldThrow<CompletionException> { readStoredLot(::read).join() }
            reads shouldBe 2
        }
    }

    "native replacement requires the original return receipt and never adds a third page" {
        val request = StockExchange.read(listOf("85 1798451293 FLOWER_POT LIBRARY_CABINET")).single()
        val f = RotationFixture()
        f.external = MarketStock(47, setOf(request.original.type)) // another lot expired
        f.specials = true
        f.exchanges = listOf(request)
        f.record("v2:${f.now + HOUR}:0:STONE_BRICKS")
        f.start()
        f.step()
        f.retired shouldBe listOf(request)
        f.listings.size shouldBe 0
        f.external = MarketStock(46, emptySet())
        f.now += 6_000
        f.step(6_000)
        f.listings.size shouldBe 0
        f.receipt = true
        f.now += 6_000
        f.step(6_000)
        f.listings.single() shouldBe (request.offer.lot() to f.now + 48 * HOUR)
        f.restart()
        f.now += 60_000
        f.step()
        f.retired.size shouldBe 1
        f.listings.size shouldBe 1
        f.stop()
    }

    "a refused, unavailable, duplicated or unconfirmed exchange cannot create an item" {
        val line = "99 1798451375 IRON_SWORD GOLD_FIVE_SEVEN"
        shouldThrow<IllegalArgumentException> { StockExchange.read(listOf(line, line)) }
        val request = StockExchange.read(listOf(line)).single()
        for (case in listOf("occupied", "other seller", "invalid stack", "reservation", "unknown", "buyer", "empty", "overflow")) {
            val f = RotationFixture()
            f.specials = case != "invalid stack"
            f.refuse = case == "reservation"
            f.exchanges = listOf(request)
            val count = when (case) {
                "empty" -> 0
                "overflow" -> 49
                else -> 48
            }
            f.external = MarketStock(count, emptySet(), if (case == "occupied") setOf(Specialty.GUN) else emptySet())
            f.verified = CompletableFuture.completedFuture(case != "other seller")
            // Keep normal initial stock creation out of this check, including on an empty market.
            f.record("v2:${f.now + HOUR}:0:BREAD")
            f.start()
            f.step()
            if (case == "buyer") f.receipt = true // a different offer filled the reserved slot
            f.now += 65_000
            f.step(3_000)
            f.listings.size shouldBe 0
            if (case !in listOf("unknown", "buyer")) f.retired.size shouldBe 0
            f.stop()
        }
    }

    "all specialty clocks fit after expansion and survive a restart between sales" {
        val f = RotationFixture()
        f.specials = true
        f.record("v2:${f.now}:0:BREAD")
        f.start()
        val kinds = mutableSetOf<Specialty>()
        repeat(Specialty.entries.size) {
            f.step()
            val lot = f.listings.single().first
            kinds.add(checkNotNull(lot.offer).kind) shouldBe true
            f.listings.clear()
            f.now = f.due()
            f.restart()
        }
        kinds shouldBe Specialty.entries.toSet()
        (f.redis.saveOperations.last().entries.values.single()!!.length > 320) shouldBe true
        f.step()
        f.listings.single().first.offer shouldBe null
        f.now += 24 * HOUR
        f.step(3_000)
        (f.listings.last().first.offer != null) shouldBe true
        f.stop()
    }

    "the same base material can carry different native identities and never becomes a plain fallback" {
        SpecialOffer.entries.size shouldBe 115
        SpecialOffer.entries.map { it.key }.toSet().size shouldBe SpecialOffer.entries.size
        SpecialOffer.entries.all { it.name.matches(Regex("[A-Z0-9_]{1,48}")) && it.price > 0 } shouldBe true
        SpecialOffer.entries.map { it.kind }.toSet() shouldBe Specialty.entries.toSet()
        val stock = MarketStock(47, setOf(Material.BARREL), setOf(Specialty.DRAWER))
        stock.accepts(SpecialOffer.DRAWER_4.lot()) shouldBe false
        stock.accepts(SpecialOffer.LIBRARY_CABINET.lot()) shouldBe true
        shouldThrow<IllegalArgumentException> { SpecialOffer.LIBRARY_CABINET.lot().stack() }
        pylonAuctionTitle("pylon:iron_sheet") shouldBe "Железный лист"
        pylonAuctionTitle("other:iron_sheet") shouldBe null
    }

    "native books store a single legal enchantment and do not claim plain or foreign books" {
        MockBukkitTestRuntime.open().use {
            val offers = SpecialOffer.entries.filter { it.key.startsWith("book:") }
            offers.size shouldBe 24
            for (offer in offers) {
                val item = checkNotNull(offer.create()) { offer.key }
                item.type shouldBe Material.ENCHANTED_BOOK
                val meta = item.itemMeta as EnchantmentStorageMeta
                val (enchant, level) = meta.storedEnchants.entries.single()
                level shouldBe enchant.maxLevel
                "book:${enchant.key.key}_$level" shouldBe offer.key
                item.persistentDataContainer.isEmpty shouldBe true
                SpecialOffer.identify(item.clone()) shouldBe offer
            }
            val first = checkNotNull(SpecialOffer.BOOK_FORTUNE_3.create())
            first.editMeta(EnchantmentStorageMeta::class.java) {
                it.addStoredEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 3, false)
            }
            SpecialOffer.identify(first) shouldBe null
            SpecialOffer.identify(ItemStack(Material.ENCHANTED_BOOK)) shouldBe null
            val foreign = checkNotNull(SpecialOffer.BOOK_LOOTING_3.create())
            foreign.editPersistentDataContainer {
                it.set(org.bukkit.NamespacedKey("elitemobs", "soulbind"), org.bukkit.persistence.PersistentDataType.STRING, "owner")
            }
            SpecialOffer.identify(foreign) shouldBe null
        }
    }

    "the deployed six-group record is readable and cannot release an existing gun early" {
        val f = RotationFixture()
        f.specials = true
        val old = listOf("GUN", "RELIC", "CABINET", "DRAWER", "ANCHORS", "PYLON")
        val deadlines = old.joinToString(",") { "$it@${f.now + 24 * HOUR}" }
        f.record("v3:${f.now}:0:GOLD_FIVE_SEVEN:$deadlines")
        f.start()
        f.step()
        val issued = checkNotNull(f.listings.single().first.offer)
        (issued.kind.name in old) shouldBe false
        val saved = f.redis.saveOperations.last().entries.values.single()!!
        saved shouldContain deadlines
        f.stop()
    }

    "legacy timer is migrated once and the existing potato plus 47 new lots fill two mixed pages" {
        val f = RotationFixture()
        f.record("${f.now + 8 * HOUR}:BAKED_POTATO")
        val potato = AuctionSupplies.catalog.single { it.type == Material.BAKED_POTATO }
        f.external = MarketStock(1, setOf(potato.type))
        f.start()
        f.scheduler.advanceMs(44_999)
        f.listings.size shouldBe 0
        f.step(1)
        f.listings.single().second shouldBe f.now + 2 * HOUR
        f.step(3_000)
        f.listings.size shouldBe 1
        repeat(46) { n ->
            if (n == 12) f.restart()
            f.now = f.due()
            f.step(if (n == 12) 45_000 else 3_000)
            f.listings.size shouldBe n + 2
            f.listings.last().second shouldBe f.now + (n + 3) * HOUR
        }
        val visible = listOf(potato) + f.listings.map { it.first }
        visible.map { it.type }.toSet().size shouldBe 48
        for (page in visible.chunked(24)) {
            page.groupingBy { it.group }.eachCount() shouldBe SupplyGroup.entries.associateWith { it.perPage }
        }
        val due = f.due()
        (due - f.now in 30 * 60_000L..45 * 60_000L) shouldBe true
        f.restart()
        f.now = due
        f.step()
        f.listings.size shouldBe 47
        f.external = MarketStock(0, emptySet())
        f.now += 300_000
        f.step()
        f.listings.size shouldBe 48
        f.listings.last().second shouldBe f.now + 48 * HOUR
        f.listings.last().first.group shouldBe SupplyGroup.FOOD
        f.stop()
        f.scheduler.timerCount() shouldBe 0
    }

    "initially full auction stays on the slow schedule even if players withdraw everything" {
        val f = RotationFixture()
        f.external = MarketStock(49, setOf(Material.FIREWORK_ROCKET))
        f.start()
        f.step()
        f.listings.size shouldBe 0
        f.external = MarketStock(0, emptySet())
        f.restart()
        f.now = f.due() - 1
        f.step()
        f.listings.size shouldBe 0
        f.now++
        f.step()
        f.listings.single().second shouldBe f.now + 48 * HOUR
        (f.due() - f.now in 30 * 60_000L..45 * 60_000L) shouldBe true
        f.stop()
    }

    "a migrated or mismatched account cannot publish and a verified seller recovers on a later check" {
        val f = RotationFixture()
        f.verified = CompletableFuture.completedFuture(false)
        f.start()
        f.step()
        f.listings.size shouldBe 0
        f.redis.saveOperations.size shouldBe 0
        f.rotation.diagnostics() shouldContain "failure=seller/"
        f.verified = CompletableFuture.completedFuture(true)
        f.now += 300_000
        f.step()
        f.listings.size shouldBe 1
        f.rotation.diagnostics() shouldContain "failure=-"
        f.stop()
    }

    "an offer arriving during the claim is respected and no empty-market backlog is replayed" {
        val f = RotationFixture()
        f.allowed = false
        f.start()
        f.step()
        f.redis.saveOperations.size shouldBe 0
        f.now += 86_400_000
        f.allowed = true
        f.afterClaim = { f.external = MarketStock(48, emptySet()) }
        f.step()
        f.listings.size shouldBe 0
        f.afterClaim = {}
        f.external = MarketStock(0, emptySet())
        f.now = f.due() + 3 * 86_400_000
        f.step()
        f.listings.size shouldBe 1
        f.stop()
    }

    "two contenders observe the same old value and a lost listing reply is never replayed on reload" {
        val f = RotationFixture()
        f.failAfterCreate = true
        f.start()
        val second = f.newRotation()
        second.start()
        f.step()
        f.redis.saveOperations.size shouldBe 1
        f.listings.size shouldBe 1
        f.stop()
        second.close()
        f.start()
        f.step()
        f.listings.size shouldBe 1
        f.stop()
    }

    "loss of the schedule store or a malformed record cannot produce an unthrottled issue" {
        val f = RotationFixture()
        f.redis.failOnSave = true
        f.start()
        f.step()
        f.listings.size shouldBe 0
        f.redis.failOnSave = false
        f.now += 300_000
        f.step()
        f.listings.size shouldBe 1
        for (bad in listOf("bad", "-5:ARROW", "v2:3:48:ARROW", "v2:3:-1:ARROW", "v3:3:1:ARROW")) {
            f.record(bad)
            f.restart()
            f.step()
            f.listings.size shouldBe 1
            f.rotation.diagnostics() shouldContain "failure=reading/"
        }
        f.stop()
    }

    "closing while the UUID check is pending invalidates the callback before claiming" {
        val f = RotationFixture()
        f.verified = CompletableFuture()
        f.start()
        f.step()
        f.stop()
        f.verified.complete(true)
        f.step()
        f.redis.saveOperations.size shouldBe 0
        f.listings.size shouldBe 0
    }
})

private const val HOUR = 3_600_000L

private class RotationFixture : SupplyMarket {
    val scheduler = TestTaskScheduler()
    val redis = InMemoryRedis()
    var now = 1_798_444_804_318L
    var external = MarketStock(0, emptySet())
    var allowed = true
    var verified = CompletableFuture.completedFuture(true)
    var failAfterCreate = false
    var afterClaim: () -> Unit = {}
    val listings = mutableListOf<Pair<SupplyLot, Long>>()
    lateinit var rotation: AuctionRotation

    // Resolve only the test transport on the caller, so timer ticks and races are deterministic.
    private val transport = object : RedisOperations by redis {
        override fun loadMapEntries(key: String, vararg mapKeys: String) =
            redis.loadMapEntries(key, *mapKeys).also { it.join() }
        override fun compareAndSetMapEntry(key: String, mapKey: String, expectedValue: String?, replacementValue: String?) =
            redis.compareAndSetMapEntry(key, mapKey, expectedValue, replacementValue).also {
                if (it.join()) afterClaim()
            }
    }

    var specials = false
    var receipt = false
    var refuse = false
    var exchanges = emptyList<StockExchange>()
    val retired = mutableListOf<StockExchange>()
    override fun retire(exchange: StockExchange): Boolean {
        if (refuse) return false
        retired += exchange
        return true
    }
    override fun returned(exchange: StockExchange) = receipt && exchange in retired
    fun newRotation() = AuctionRotation(transport, this, { now }, Random(22), LifecycleTaskScope(scheduler), exchanges)
    fun start() { rotation = newRotation().also { it.start() } }
    fun stop() = rotation.close()
    fun restart() { stop(); start() }
    fun record(value: String) = redis.setHash("arc.auction.rotation.v1", mapOf("next" to value))
    fun due() = redis.saveOperations.last().entries.values.single()!!.split(':')[1].toLong()
    fun step(millis: Long = 60_000L) {
        scheduler.advanceMs(millis)
        repeat(10) { scheduler.executeImmediate() }
    }

    override fun verifySeller(): CompletableFuture<Boolean> = verified
    override fun isAllowed(lot: SupplyLot) = allowed && (specials || lot.offer == null)
    override fun snapshot() = MarketStock(
        external.listings + listings.size,
        external.occupied + listings.map { it.first.type },
        external.specialties + listings.mapNotNull { it.first.offer?.kind },
    )
    override fun list(lot: SupplyLot, expiresAt: Long): CompletableFuture<Int> {
        listings += lot to expiresAt
        return if (failAfterCreate) CompletableFuture.failedFuture(IllegalStateException("unknown result"))
        else CompletableFuture.completedFuture(listings.size)
    }
}

package ru.arc.hooks.zauction

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.FireworkMeta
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
            val lots = SupplyLot.catalog
            lots.map { it.type }.toSet().size shouldBe 14
            lots.sumOf { it.coins } shouldBe 806
            lots.sumOf { it.count } shouldBe 266
            for (lot in lots) {
                val stack = lot.stack()
                stack.amount shouldBe lot.count
                stack.type shouldBe lot.type
                (stack.amount in 1..stack.maxStackSize) shouldBe true
                (lot.coins in 20..108) shouldBe true
                if (lot.type == Material.FIREWORK_ROCKET) {
                    val meta = stack.itemMeta as FireworkMeta
                    meta.power shouldBe 1
                    meta.hasEffects() shouldBe false
                } else stack shouldBe ItemStack(lot.type, lot.count)
            }
        }
    }

    "existing listings exclude every matching material and two seller listings stop new issues" {
        val occupied = setOf(Material.GOLDEN_CARROT, Material.DARK_PRISMARINE)
        SupplyLot.missing(1, occupied).map { it.type }.toSet() shouldBe SupplyLot.catalog.map { it.type }.toSet() - occupied
        SupplyLot.missing(2, emptySet()) shouldBe emptyList()
        SupplyLot.missing(3, emptySet()) shouldBe emptyList()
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

    "one lot after warm-up, no restart burst, exact next boundary and no consecutive repeats" {
        val f = RotationFixture()
        f.start()
        f.scheduler.advanceMs(44_999)
        f.listings.size shouldBe 0
        f.step(1)
        f.listings.single().second shouldBe f.now + 12 * 3_600_000L
        val due = f.due()
        (due - f.now in 6 * 3_600_000L..10 * 3_600_000L) shouldBe true
        f.restart()
        f.now = due - 1
        f.step()
        f.listings.size shouldBe 1
        f.now = due
        f.step()
        f.listings.size shouldBe 2
        (f.listings[0].first.type != f.listings[1].first.type) shouldBe true
        f.stop()
        f.scheduler.timerCount() shouldBe 0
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
        f.options = emptyList()
        f.start()
        f.step()
        f.redis.saveOperations.size shouldBe 0
        f.now += 86_400_000
        f.options = SupplyLot.catalog
        f.afterClaim = { f.options = emptyList() }
        f.step()
        f.listings.size shouldBe 0
        f.afterClaim = {}
        f.options = SupplyLot.catalog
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
        val stored = f.redis.saveOperations.single()
        f.redis.setHash(stored.key, mapOf(stored.entries.keys.single() to "bad"))
        f.restart()
        f.step()
        f.listings.size shouldBe 1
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

private class RotationFixture : SupplyMarket {
    val scheduler = TestTaskScheduler()
    val redis = InMemoryRedis()
    var now = 1_798_444_804_318L
    var options = SupplyLot.catalog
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

    fun newRotation() = AuctionRotation(transport, this, { now }, Random(22), LifecycleTaskScope(scheduler))
    fun start() { rotation = newRotation().also { it.start() } }
    fun stop() = rotation.close()
    fun restart() { stop(); start() }
    fun due() = redis.saveOperations.last().entries.values.single()!!.substringBefore(':').toLong()
    fun step(millis: Long = 60_000L) {
        scheduler.advanceMs(millis)
        repeat(10) { scheduler.executeImmediate() }
    }

    override fun verifySeller(): CompletableFuture<Boolean> = verified
    override fun available() = options
    override fun list(lot: SupplyLot, expiresAt: Long): CompletableFuture<Int> {
        listings += lot to expiresAt
        return if (failAfterCreate) CompletableFuture.failedFuture(IllegalStateException("unknown result"))
        else CompletableFuture.completedFuture(listings.size)
    }
}

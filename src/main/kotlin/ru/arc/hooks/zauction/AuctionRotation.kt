package ru.arc.hooks.zauction

import org.bukkit.Material
import ru.arc.config.Config
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.redis.RedisOperations
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.random.Random

internal data class AuctionSeller(val id: UUID, val name: String) {
    companion object {
        fun read(config: Config, server: String?, leader: Boolean): AuctionSeller? {
            if (server != "spawn" || !leader || !config.bool("auto-listing.enabled")) return null
            val name = config.string("auto-listing.seller-name")
            val id = config.string("auto-listing.seller-uuid")
            require(name.matches(Regex("[a-zA-Z0-9_]{3,16}"))) { "Invalid auto-listing.seller-name" }
            val uuid = UUID.fromString(id)
            require(uuid.toString() == id && uuid != UUID(0, 0)) { "Invalid auto-listing.seller-uuid" }
            return AuctionSeller(uuid, name)
        }
    }
}

/** Plain supplies only. Prices are in whole Vault coins per stack, never per unit. */
internal data class SupplyLot(val type: Material, val count: Int, val coins: Int) {
    companion object {
        fun missing(sellerListings: Int, occupied: Set<Material>): List<SupplyLot> =
            if (sellerListings >= 2) emptyList() else catalog.filterNot { it.type in occupied }

        val catalog = listOf(
            SupplyLot(Material.DARK_PRISMARINE, 24, 108),
            SupplyLot(Material.TINTED_GLASS, 24, 96),
            SupplyLot(Material.WHITE_CONCRETE, 24, 90),
            SupplyLot(Material.PEARLESCENT_FROGLIGHT, 12, 60),
            SupplyLot(Material.SOUL_LANTERN, 12, 48),
            SupplyLot(Material.SEA_LANTERN, 4, 80),
            SupplyLot(Material.NAME_TAG, 2, 60),
            SupplyLot(Material.LEAD, 4, 20),
            SupplyLot(Material.ARROW, 64, 48),
            SupplyLot(Material.BREAD, 16, 32),
            SupplyLot(Material.BAKED_POTATO, 32, 36),
            SupplyLot(Material.GOLDEN_CARROT, 8, 60),
            SupplyLot(Material.SPECTRAL_ARROW, 16, 32),
            SupplyLot(Material.FIREWORK_ROCKET, 24, 36),
        )
    }
}

internal interface SupplyMarket {
    fun verifySeller(): CompletableFuture<Boolean>
    fun available(): List<SupplyLot>
    fun list(lot: SupplyLot, expiresAt: Long): CompletableFuture<Int>
}

/**
 * Spawn owns the timer. The network-wide compare-and-set spends this interval BEFORE
 * calling zAuctionHouse. A crash or uncertain reply can skip a lot, never replay it.
 * Only one field is retained, even if the configured account changes.
 */
internal class AuctionRotation(
    private val redis: RedisOperations,
    private val market: SupplyMarket,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
) : AutoCloseable {
    private var nextCheck = 0L
    private var busy = false
    private var status = "starting"
    private var lastListing: Int? = null
    private var lastError: String? = null

    fun start() {
        tasks.runTimer(20 * 45L, 20 * 60L) { checkMarket() }
    }

    private fun checkMarket() {
        if (busy || clock() < nextCheck) return
        busy = true
        val token = tasks.token()
        status = "reading"
        val attempt = try {
            redis.loadMapEntries(KEY, FIELD).copy().orTimeout(10, TimeUnit.SECONDS)
                .thenCompose { values -> tasks.callSync(token) { prepare(values.single(), token) } }
                .thenCompose { it }
        } catch (failure: Exception) {
            CompletableFuture.failedFuture(failure)
        }
        attempt.whenCompleteSync(tasks, token) { _, failure ->
            busy = false
            if (failure != null) {
                val reason = "$status/${(failure.cause ?: failure).javaClass.simpleName}"
                if (reason != lastError) warn("Auction rotation paused at {} nextCheckMs={}", reason, nextCheck)
                lastError = reason
                status = "failed"
                nextCheck = maxOf(nextCheck, clock() + RETRY_MS)
            } else {
                if (lastError != null) info("Auction rotation resumed state={}", status)
                lastError = null
            }
        }
    }

    private fun prepare(previous: String?, token: LifecycleTaskScope.Token): CompletableFuture<Unit> {
        val now = clock()
        val last = previous?.let { raw ->
            require(raw.length <= 64)
            val deadline = raw.substringBefore(':').toLong()
            val material = raw.substringAfter(':')
            require(deadline > 0 && material.matches(Regex("[A-Z_]{1,48}")))
            nextCheck = deadline
            if (now < deadline) return idle("waiting", deadline)
            material
        }
        status = "checking"
        val lot = market.available().filterNot { it.type.name == last }.randomOrNull(random)
            ?: return idle("stocked", now + RETRY_MS)
        status = "seller"
        return market.verifySeller().copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { verified ->
            tasks.callSync(token) {
                check(verified) { "Auction seller does not match the configured UUID" }
                reserve(lot, previous, token)
            }.thenCompose { it }
        }
    }

    private fun reserve(lot: SupplyLot, previous: String?, token: LifecycleTaskScope.Token): CompletableFuture<Unit> {
        val due = clock() + random.nextInt(360, 601) * 60_000L
        status = "claiming"
        return redis.compareAndSetMapEntry(KEY, FIELD, previous, "$due:${lot.type.name}")
            .copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { won ->
                tasks.callSync(token) {
                    if (!won) return@callSync idle("contended", clock() + RETRY_MS)
                    nextCheck = due
                    if (lot !in market.available()) return@callSync idle("stocked", due)
                    publish(lot, due, token)
                }.thenCompose { it }
            }
    }

    private fun publish(lot: SupplyLot, due: Long, token: LifecycleTaskScope.Token): CompletableFuture<Unit> {
        status = "listing"
        return market.list(lot, clock() + LIFETIME_MS).copy().orTimeout(60, TimeUnit.SECONDS)
            .thenCompose { id ->
                tasks.callSync(token) {
                    lastListing = id
                    status = "waiting"
                    info("Auction rotation listed id={} material={} amount={} coins={} nextAtMs={}",
                        id, lot.type, lot.count, lot.coins, due)
                }
            }
    }

    private fun idle(state: String, retryAt: Long): CompletableFuture<Unit> {
        status = state
        nextCheck = retryAt
        return CompletableFuture.completedFuture(Unit)
    }

    fun diagnostics() = "auctionRotation=$status nextCheckMs=$nextCheck lastListing=${lastListing ?: "-"} failure=${lastError ?: "-"}"

    override fun close() = tasks.close()

    private companion object {
        const val KEY = "arc.auction.rotation.v1"
        const val FIELD = "next"
        const val RETRY_MS = 5 * 60_000L
        const val LIFETIME_MS = 12 * 60 * 60_000L
    }
}

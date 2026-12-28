package ru.arc.hooks.zauction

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

private data class RotationState(val due: Long, val remaining: Int, val previous: String?) {
    companion object {
        fun read(raw: String?): RotationState {
            if (raw == null) return RotationState(0, STOCK_TARGET, null)
            require(raw.length <= 80)
            val parts = raw.split(':')
            val name = parts.last()
            require(name.matches(Regex("[A-Z_]{1,48}")))
            // 1.4.705 persisted just deadline:material. Keep the existing lot and fill the other slots now.
            if (parts.size == 2 && parts[0].toLong() > 0) return RotationState(0, STOCK_TARGET, name)
            require(parts.size == 4 && parts[0] == "v2")
            val due = parts[1].toLong()
            val remaining = parts[2].toInt()
            require(due > 0 && remaining in 0 until STOCK_TARGET)
            return RotationState(due, remaining, name)
        }
    }
}

internal interface SupplyMarket {
    fun verifySeller(): CompletableFuture<Boolean>
    fun snapshot(): MarketStock
    fun isAllowed(lot: SupplyLot): Boolean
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
        tasks.runTimer(20 * 45L, 20 * 3L) { checkMarket() }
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
        val state = RotationState.read(previous)
        if (now < state.due) return idle("waiting", state.due)
        status = "checking"
        val stock = market.snapshot()
        val remaining = minOf(state.remaining, STOCK_TARGET - stock.listings)
        if (remaining <= 0 && state.remaining > 0) {
            // A full market ends the initial batch, even if players subsequently withdraw their offers.
            val due = now + RETRY_MS
            return redis.compareAndSetMapEntry(KEY, FIELD, previous, "v2:$due:0:${state.previous ?: "NONE"}")
                .copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { won ->
                    tasks.callSync(token) { idle(if (won) "stocked" else "contended", due) }
                }.thenCompose { it }
        }
        val lot = AuctionSupplies.select(stock, state.previous, remaining > 0, random, market::isAllowed)
            ?: return idle("stocked", now + RETRY_MS)
        status = "seller"
        return market.verifySeller().copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { verified ->
            tasks.callSync(token) {
                check(verified) { "Auction seller does not match the configured UUID" }
                reserve(lot, previous, (remaining - 1).coerceAtLeast(0), token)
            }.thenCompose { it }
        }
    }

    private fun reserve(
        lot: SupplyLot,
        previous: String?,
        remaining: Int,
        token: LifecycleTaskScope.Token,
    ): CompletableFuture<Unit> {
        val delay = if (remaining > 0) 3_000L else random.nextInt(30, 46) * 60_000L
        val due = clock() + delay
        status = "claiming"
        return redis.compareAndSetMapEntry(KEY, FIELD, previous, "v2:$due:$remaining:${lot.type.name}")
            .copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { won ->
                tasks.callSync(token) {
                    if (!won) return@callSync idle("contended", clock() + RETRY_MS)
                    nextCheck = due
                    if (!market.snapshot().accepts(lot) || !market.isAllowed(lot)) return@callSync idle("stocked", due)
                    // Stagger the first expirations by an hour. Replacements last the normal 48 hours.
                    val expiresAt = clock() + (STOCK_TARGET - remaining) * HOUR_MS
                    publish(lot, expiresAt, due, token)
                }.thenCompose { it }
            }
    }

    private fun publish(
        lot: SupplyLot,
        expiresAt: Long,
        due: Long,
        token: LifecycleTaskScope.Token,
    ): CompletableFuture<Unit> {
        status = "listing"
        return market.list(lot, expiresAt).copy().orTimeout(60, TimeUnit.SECONDS)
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
        const val HOUR_MS = 3_600_000L
    }
}

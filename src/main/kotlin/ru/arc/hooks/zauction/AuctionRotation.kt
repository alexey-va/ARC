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

private data class RotationState(
    val due: Long,
    val remaining: Int,
    val previous: String?,
    val cooldowns: Map<Specialty, Long> = emptyMap(),
) {
    fun encode(): String {
        val common = "$due:$remaining:${previous ?: "NONE"}"
        if (cooldowns.isEmpty()) return "v2:$common"
        return "v3:$common:" + cooldowns.entries.joinToString(",") { "${it.key}@${it.value}" }
    }

    companion object {
        fun read(raw: String?): RotationState {
            if (raw == null) return RotationState(0, STOCK_TARGET, null)
            // A full v3 record contains one name and a millisecond deadline per active group.
            require(raw.length <= 80 + Specialty.entries.sumOf { it.name.length + 21 })
            val parts = raw.split(':')
            require(parts.size == 2 || parts.size == 4 || parts.size == 5)
            val name = if (parts.size == 2) parts.last() else parts[3]
            require(name.matches(Regex("[A-Z0-9_]{1,48}")))
            // 1.4.705 persisted just deadline:material. Keep the existing lot and fill the other slots now.
            if (parts.size == 2 && parts[0].toLong() > 0) return RotationState(0, STOCK_TARGET, name)
            require(parts.size == 4 && parts[0] == "v2" || parts.size == 5 && parts[0] == "v3")
            val due = parts[1].toLong()
            val remaining = parts[2].toInt()
            require(due > 0 && remaining in 0 until STOCK_TARGET)
            val cooldowns = mutableMapOf<Specialty, Long>()
            if (parts.size == 5) for (value in parts[4].split(',')) {
                val kind = Specialty.valueOf(value.substringBefore('@'))
                val deadline = value.substringAfter('@').toLong()
                require(deadline > 0 && cooldowns.put(kind, deadline) == null)
            }
            return RotationState(due, remaining, name, cooldowns)
        }
    }
}

internal interface SupplyMarket {
    fun verifySeller(): CompletableFuture<Boolean>
    fun snapshot(): MarketStock
    fun isAllowed(lot: SupplyLot): Boolean
    fun retire(exchange: StockExchange): Boolean
    fun returned(exchange: StockExchange): Boolean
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
    exchanges: List<StockExchange> = emptyList(),
) : AutoCloseable {
    private val exchanges = ArrayDeque(exchanges)
    private var returnDeadline = 0L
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
        if (exchanges.isEmpty() && now < state.due) return idle("waiting", state.due)
        status = "checking"
        val stock = market.snapshot()
        val locked = state.cooldowns.filterValues { it > now }
        val request = exchanges.firstOrNull()
        if (request != null) {
            return exchange(request, stock, previous, locked, now, token)
        }
        val remaining = minOf(state.remaining, STOCK_TARGET - stock.listings)
        if (remaining <= 0 && state.remaining > 0) {
            // A full market ends the initial batch, even if players subsequently withdraw their offers.
            val due = now + RETRY_MS
            return redis.compareAndSetMapEntry(KEY, FIELD, previous, RotationState(due, 0, state.previous, locked).encode())
                .copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { won ->
                    tasks.callSync(token) { idle(if (won) "stocked" else "contended", due) }
                }.thenCompose { it }
        }
        val lot = SpecialOffer.select(stock, locked.keys, random, market::isAllowed)
            ?: AuctionSupplies.select(stock, state.previous, remaining > 0, random, market::isAllowed)
            ?: return idle("stocked", now + RETRY_MS)
        status = "seller"
        return market.verifySeller().copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { verified ->
            tasks.callSync(token) {
                check(verified) { "Auction seller does not match the configured UUID" }
                reserve(lot, previous, (remaining - 1).coerceAtLeast(0), locked, token)
            }.thenCompose { it }
        }
    }

    /** A deployment may replace named, previously generated lots. Never select a victim by seller alone. */
    private fun exchange(
        request: StockExchange,
        stock: MarketStock,
        previous: String?,
        locked: Map<Specialty, Long>,
        now: Long,
        token: LifecycleTaskScope.Token,
    ): CompletableFuture<Unit> {
        val lot = request.offer.lot()
        fun advance() {
            exchanges.removeFirst()
            returnDeadline = 0
        }
        if (returnDeadline != 0L && !market.returned(request)) {
            if (now < returnDeadline) return idle("returning", now + 3_000)
            warn("Auction rotation could not confirm return id={}, skipping replacement", request.id)
            advance()
            return idle("unconfirmed", now + 3_000)
        }
        val returning = returnDeadline != 0L
        // An unrelated auction can expire while the batch is running. Each return still needs its exact receipt.
        val ready = if (returning) stock.accepts(lot) else stock.listings in 1..STOCK_TARGET
        if (!ready || request.offer.kind in locked || request.offer.kind in stock.specialties || !market.isAllowed(lot)
        ) {
            info("Auction exchange skipped id={} offer={} stock={} returned={}", request.id, request.offer, stock.listings, returning)
            advance()
            return idle("skipped", now + 3_000)
        }
        status = "seller"
        return market.verifySeller().copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { verified ->
            tasks.callSync(token) {
                check(verified) { "Auction seller does not match the configured UUID" }
                if (returning) {
                    advance()
                    return@callSync reserve(lot, previous, 0, locked, token)
                }
                val live = market.snapshot()
                if (live.listings !in 1..STOCK_TARGET || request.offer.kind in live.specialties ||
                    !market.isAllowed(lot) || !market.retire(request)
                ) {
                    info("Auction exchange no longer eligible id={} offer={}", request.id, request.offer)
                    advance()
                    return@callSync idle("skipped", now + 3_000)
                }
                info("Auction rotation requested native return id={} replacement={}", request.id, request.offer.key)
                returnDeadline = clock() + 60_000
                idle("returning", clock() + 3_000)
            }.thenCompose { it }
        }
    }

    private fun reserve(
        lot: SupplyLot,
        previous: String?,
        remaining: Int,
        locked: Map<Specialty, Long>,
        token: LifecycleTaskScope.Token,
    ): CompletableFuture<Unit> {
        val delay = if (remaining > 0) 3_000L else random.nextInt(30, 46) * 60_000L
        val due = clock() + delay
        status = "claiming"
        val cooldowns = lot.offer?.let { locked + (it.kind to clock() + 24 * HOUR_MS) } ?: locked
        val state = RotationState(due, remaining, lot.offer?.name ?: lot.type.name, cooldowns)
        return redis.compareAndSetMapEntry(KEY, FIELD, previous, state.encode())
            .copy().orTimeout(10, TimeUnit.SECONDS).thenCompose { won ->
                tasks.callSync(token) {
                    if (!won) return@callSync idle("contended", clock() + RETRY_MS)
                    nextCheck = if (exchanges.isEmpty()) due else clock() + 3_000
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
                        id, lot.offer?.name ?: lot.type, lot.count, lot.coins, due)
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

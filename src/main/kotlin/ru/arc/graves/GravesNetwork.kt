package ru.arc.graves

import com.google.gson.Gson
import org.slf4j.LoggerFactory
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.network.BackendServerId
import ru.arc.redis.RedisOperations
import ru.arc.redis.network.ArcTaskRedisRequestTimeoutScheduler
import ru.arc.redis.network.RedisPresenceDirectory
import ru.arc.redis.network.RedisReplayPolicy
import ru.arc.redis.network.RedisRequestReplyChannel
import ru.arc.redis.network.RedisRequestResult
import ru.arc.redis.network.RedisRequestTimeoutScheduler
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonArrayContract
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import ru.arc.redis.safety.RedisWireCodec
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val GRAVE_PREPARE = "PREPARE"
private const val GRAVE_PREPARED = "PREPARED"
private const val ADMIN_PREPARE = "ADMIN_PREPARE"
private const val ADMIN_PREPARED = "ADMIN_PREPARED"
private const val GRAVE_REJECTED = "REJECTED"
private const val GRAVE_REQUEST_TTL_MILLIS = 10_000L

internal data class GraveServerSnapshot(
    val serverId: String = "",
    val publishedAtMillis: Long = 0L,
    val sequence: Long = 0L,
) {
    // v1 readers require this field. Discovery and inventory belong exclusively to SQL.
    val graves: List<Nothing> = emptyList()
}

internal data class GraveTravelMessage(
    val id: String = "",
    val replyTo: String? = null,
    val type: String = "",
    val originServer: String = "",
    val targetServer: String = "",
    val playerId: String = "",
    val graveId: String = "",
    val quotedPrice: Double = 0.0,
    val createdAtMillis: Long = 0L,
)

private fun GraveTravelMessage.preparedType() = if (type == ADMIN_PREPARE) ADMIN_PREPARED else GRAVE_PREPARED

/**
 * Cross-server availability and transfer preparation.
 *
 * The owning backend/store remains authoritative for grave state. Every public
 * callback or prepare completion is marshalled through this bridge's lifecycle
 * scope; this class never teleports a player or moves money.
 */
internal class GravesNetwork(
    redis: RedisOperations,
    localServer: String,
    private val acceptTransfer: (playerId: UUID, graveId: UUID, quotedPrice: Double) -> Boolean,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    scheduler: TaskScheduler = Tasks.scheduler,
    timeoutScheduler: RedisRequestTimeoutScheduler = ArcTaskRedisRequestTimeoutScheduler,
    private val acceptAdminTransfer: (UUID, UUID) -> Boolean = { _, _ -> false },
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(GravesNetwork::class.java)
    private val serverId = BackendServerId.of(localServer).value
    private val lifecycle = LifecycleTaskScope(scheduler)
    private val lifecycleToken = lifecycle.token()
    private val closed = AtomicBoolean(false)
    private val sequence = AtomicLong(0L)
    private val prepareMonitor = Any()
    private val pendingPrepares = mutableSetOf<CompletableFuture<Boolean>>()

    private val presence = RedisPresenceDirectory(
        redis = redis,
        hashKey = GravesNetworkWire.PRESENCE_HASH,
        codec = GravesNetworkWire.snapshotCodec,
        entryId = GraveServerSnapshot::serverId,
        origin = GraveServerSnapshot::serverId,
        observedAtMillis = GraveServerSnapshot::publishedAtMillis,
        sequence = GraveServerSnapshot::sequence,
        originAllowed = GravesNetworkWire::isSafeServerId,
        entryAllowed = { it.publishedAtMillis <= nowMillis() },
        leaseMillis = PRESENCE_LEASE_MILLIS,
        maxEntries = MAX_SERVERS,
        clockMillis = nowMillis,
    )

    private val travel = RedisRequestReplyChannel(
        redis = redis,
        channel = GravesNetworkWire.TRAVEL_CHANNEL,
        codec = GravesNetworkWire.travelCodec,
        originAllowed = GravesNetworkWire::isSafeServerId,
        requestId = GraveTravelMessage::id,
        replyTo = GraveTravelMessage::replyTo,
        replyAllowed = ::isExactReply,
        timeoutMillis = GRAVE_REQUEST_TTL_MILLIS,
        maxPending = MAX_PENDING_PREPARES,
        timeoutScheduler = timeoutScheduler,
        embeddedOrigin = GraveTravelMessage::originServer,
        replay = RedisReplayPolicy(
            messageId = GraveTravelMessage::id,
            ttlMillis = REPLAY_TTL_MILLIS,
            maxEntries = MAX_REPLAY_ENTRIES,
        ),
        clockMillis = nowMillis,
        onMessage = ::receiveRequest,
        onHandlerFailure = { failure -> log.warn("GRAVES_NETWORK phase=redis-handler server={}", serverId, failure) },
    )

    /** Announce that this backend can receive a transfer request. */
    fun publishPresence(): CompletableFuture<Unit> {
        val snapshot = try {
            val publishedAt = nowMillis()
            require(publishedAt >= 0L) { "Grave snapshot clock must not be negative" }
            GraveServerSnapshot(
                serverId = serverId,
                publishedAtMillis = publishedAt,
                sequence = nextSequence(publishedAt),
            ).also(GravesNetworkWire::validateSnapshot)
        } catch (failure: RuntimeException) {
            return CompletableFuture.failedFuture(failure)
        }
        return presence.publish(snapshot)
    }

    /** Refreshes the leased network snapshot cache. Call on the parent's chosen interval. */
    fun refresh(): CompletableFuture<Unit> =
        if (closed.get()) {
            CompletableFuture.failedFuture(IllegalStateException("Graves network bridge is closed"))
        } else {
            presence.refresh().thenApply { Unit }
        }

    /** Freshly leased server ids, including this node after its first published refresh. */
    fun knownServers(): Set<String> =
        if (closed.get()) emptySet() else presence.snapshot().mapTo(linkedSetOf(), GraveServerSnapshot::serverId)

    /** Requests destination-side validation and pending-join preparation; transfer and payment stay with ARC. */
    fun prepare(
        playerId: UUID,
        graveId: UUID,
        destinationServer: String,
        quotedPrice: Double,
        adminVisit: Boolean = false,
    ): CompletableFuture<Boolean> {
        val target = BackendServerId.parseOrNull(destinationServer)?.value
        val now = nowMillis()
        if (
            closed.get() || target == null || target == serverId || now < 0L ||
            !GravesNetworkWire.isValidPrice(quotedPrice) || (adminVisit && quotedPrice != 0.0)
        ) {
            return CompletableFuture.completedFuture(false)
        }

        val request = GraveTravelMessage(
            id = UUID.randomUUID().toString(),
            type = if (adminVisit) ADMIN_PREPARE else GRAVE_PREPARE,
            originServer = serverId,
            targetServer = target,
            playerId = playerId.toString(),
            graveId = graveId.toString(),
            quotedPrice = canonicalPrice(quotedPrice),
            createdAtMillis = now,
        )
        val result = CompletableFuture<Boolean>()
        synchronized(prepareMonitor) {
            if (closed.get()) return CompletableFuture.completedFuture(false)
            pendingPrepares += result
        }

        try {
            val task = lifecycle.runAsync(lifecycleToken) {
                if (closed.get()) {
                    completePrepare(result, false)
                    return@runAsync
                }
                travel.request(request).whenComplete { reply, failure ->
                    if (closed.get()) return@whenComplete
                    if (reply is RedisRequestResult.InfrastructureFailure) {
                        log.warn(
                            "GRAVES_NETWORK phase={} server={} target={}",
                            reply.phase,
                            serverId,
                            target,
                            reply.cause,
                        )
                    } else if (failure != null) {
                        log.warn("GRAVES_NETWORK phase=prepare-completion server={} target={}", serverId, target, failure)
                    }
                    try {
                        val dispatchResult = lifecycle.runSync(lifecycleToken) {
                            val prepared =
                                failure == null &&
                                    reply is RedisRequestResult.Reply &&
                                    reply.message.type == request.preparedType() &&
                                    GravesNetworkWire.isFresh(
                                        request.createdAtMillis,
                                        nowMillis(),
                                        GRAVE_REQUEST_TTL_MILLIS,
                                    )
                            completePrepare(result, prepared)
                        }
                        if (dispatchResult == null && !closed.get()) {
                            completePrepare(result, false)
                        }
                    } catch (dispatchFailure: RuntimeException) {
                        if (!closed.get()) {
                            log.warn(
                                "GRAVES_NETWORK phase=complete-prepare server={} target={}",
                                serverId,
                                target,
                                dispatchFailure,
                            )
                            completePrepare(result, false)
                        }
                    }
                }
            }
            if (task == null && !closed.get()) completePrepare(result, false)
        } catch (_: RuntimeException) {
            if (!closed.get()) completePrepare(result, false)
        }
        return result
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        lifecycle.close()
        presence.close()
        travel.close()
        val abandoned = synchronized(prepareMonitor) {
            pendingPrepares.toList().also { pendingPrepares.clear() }
        }
        abandoned.forEach { it.complete(false) }
    }

    private fun receiveRequest(message: GraveTravelMessage, transportOrigin: String) {
        if (closed.get()) return
        try {
            lifecycle.runSync(lifecycleToken) {
                if (closed.get()) return@runSync
                handleRequest(message, transportOrigin)
            }
        } catch (failure: RuntimeException) {
            // A closed or unavailable Paper scheduler fails closed; the source request times out.
            if (!closed.get()) log.warn("GRAVES_NETWORK phase=dispatch-request server={}", serverId, failure)
        }
    }

    private fun handleRequest(message: GraveTravelMessage, transportOrigin: String) {
        if (!GravesNetworkWire.isValidInboundRequest(message, transportOrigin, serverId, nowMillis())) return

        val accepted = try {
            val player = UUID.fromString(message.playerId)
            val grave = UUID.fromString(message.graveId)
            if (message.type == ADMIN_PREPARE) acceptAdminTransfer(player, grave)
            else acceptTransfer(player, grave, canonicalPrice(message.quotedPrice))
        } catch (failure: RuntimeException) {
            log.warn(
                "GRAVES_NETWORK phase=accept-transfer server={} request={} player={} grave={}",
                serverId,
                message.id,
                message.playerId,
                message.graveId,
                failure,
            )
            false
        }
        val reply = message.copy(
            id = UUID.randomUUID().toString(),
            replyTo = message.id,
            type = if (
                accepted &&
                GravesNetworkWire.isFresh(message.createdAtMillis, nowMillis(), GRAVE_REQUEST_TTL_MILLIS)
            ) {
                message.preparedType()
            } else {
                GRAVE_REJECTED
            },
            originServer = serverId,
            targetServer = message.originServer,
        )
        try {
            lifecycle.runAsync(lifecycleToken) {
                if (
                    !closed.get() &&
                    GravesNetworkWire.isFresh(message.createdAtMillis, nowMillis(), GRAVE_REQUEST_TTL_MILLIS)
                ) {
                    try {
                        travel.publish(reply)
                    } catch (failure: RuntimeException) {
                        if (!closed.get()) {
                            log.warn(
                                "GRAVES_NETWORK phase=publish-reply server={} request={}",
                                serverId,
                                message.id,
                                failure,
                            )
                        }
                    }
                }
            }
        } catch (failure: RuntimeException) {
            // No ACK is safer than reporting a preparation the source cannot correlate.
            if (!closed.get()) log.warn("GRAVES_NETWORK phase=dispatch-reply server={} request={}", serverId, message.id, failure)
        }
    }

    private fun isExactReply(
        request: GraveTravelMessage,
        reply: GraveTravelMessage,
        transportOrigin: String,
    ): Boolean = GravesNetworkWire.isExactReply(
        request,
        reply,
        transportOrigin,
        nowMillis(),
        GRAVE_REQUEST_TTL_MILLIS,
    )

    private fun completePrepare(result: CompletableFuture<Boolean>, prepared: Boolean) {
        synchronized(prepareMonitor) { pendingPrepares.remove(result) }
        result.complete(prepared)
    }

    private fun nextSequence(observedAt: Long): Long {
        while (true) {
            val previous = sequence.get()
            val next = maxOf(observedAt, if (previous == Long.MAX_VALUE) Long.MAX_VALUE else previous + 1L)
            if (sequence.compareAndSet(previous, next)) return next
        }
    }

    private fun canonicalPrice(value: Double): Double = if (value == 0.0) 0.0 else value

    private companion object {
        const val REPLAY_TTL_MILLIS = 60_000L
        const val PRESENCE_LEASE_MILLIS = 15_000L
        const val MAX_SERVERS = 128
        const val MAX_PENDING_PREPARES = 128
        const val MAX_REPLAY_ENTRIES = 4_096
    }
}

/**
 * Strict, bounded DTO codecs and domain checks for the Graves Redis boundary.
 * Graves-specific fields and policy stay here; arc-core owns the reusable Redis transport and lease mechanics.
 */
internal object GravesNetworkWire {
    const val PRESENCE_HASH = "arc:graves:v1:servers"
    const val TRAVEL_CHANNEL = "arc:graves:v1:travel"

    private const val MAX_SNAPSHOT_BYTES = 1024
    private const val MAX_TRAVEL_BYTES = 4 * 1024

    val snapshotCodec: RedisWireCodec<GraveServerSnapshot> = Utf8BoundedRedisWireCodec(
        delegate = BoundedJsonCodec(
            gson = Gson(),
            type = GraveServerSnapshot::class.java,
            rootContract = JsonObjectContract(
                allowedFields = setOf("serverId", "publishedAtMillis", "sequence", "graves"),
                fieldContracts = mapOf("graves" to JsonArrayContract(maxEntries = 0)),
            ),
            bounds = JsonResourceBounds(
                maxCharacters = MAX_SNAPSHOT_BYTES,
                maxDepth = 3,
                maxContainerEntries = 4,
                maxTotalNodes = 8,
                maxStringCharacters = 128,
            ),
            validate = ::validateSnapshot,
        ),
        maxBytes = MAX_SNAPSHOT_BYTES,
    )

    val travelCodec: RedisWireCodec<GraveTravelMessage> = Utf8BoundedRedisWireCodec(
        delegate = BoundedJsonCodec(
            gson = Gson(),
            type = GraveTravelMessage::class.java,
            rootContract = JsonObjectContract(
                allowedFields = setOf(
                    "id", "replyTo", "type", "originServer", "targetServer", "playerId", "graveId", "quotedPrice", "createdAtMillis",
                ),
                requiredFields = setOf(
                    "id", "type", "originServer", "targetServer", "playerId", "graveId", "quotedPrice", "createdAtMillis",
                ),
            ),
            bounds = JsonResourceBounds(
                maxCharacters = MAX_TRAVEL_BYTES,
                maxDepth = 3,
                maxContainerEntries = 16,
                maxTotalNodes = 32,
                maxStringCharacters = 128,
            ),
            validate = ::validateTravelMessage,
        ),
        maxBytes = MAX_TRAVEL_BYTES,
    )

    fun isSafeServerId(value: String): Boolean = BackendServerId.parseOrNull(value) != null

    fun isValidPrice(value: Double): Boolean =
        value.isFinite() && value >= 0.0

    fun isFresh(createdAtMillis: Long, nowMillis: Long, ttlMillis: Long): Boolean =
        createdAtMillis >= 0L && nowMillis >= createdAtMillis && nowMillis - createdAtMillis <= ttlMillis

    fun validateSnapshot(snapshot: GraveServerSnapshot) {
        require(isSafeServerId(snapshot.serverId)) { "Unsafe grave snapshot server id" }
        require(snapshot.publishedAtMillis >= 0L) { "Grave snapshot timestamp must not be negative" }
        require(snapshot.sequence >= 0L) { "Grave snapshot sequence must not be negative" }
    }

    fun validateTravelMessage(message: GraveTravelMessage) {
        require(isUuid(message.id)) { "Grave travel message id is invalid" }
        message.replyTo?.let { require(isUuid(it)) { "Grave travel correlation id is invalid" } }
        require(
            message.type == GRAVE_PREPARE || message.type == GRAVE_PREPARED || message.type == GRAVE_REJECTED ||
                message.type == ADMIN_PREPARE || message.type == ADMIN_PREPARED,
        ) { "Unknown grave travel message type" }
        if (message.type == ADMIN_PREPARE || message.type == ADMIN_PREPARED) {
            require(message.quotedPrice == 0.0) { "Administrator visits cannot carry a payment" }
        }
        require(isSafeServerId(message.originServer)) { "Unsafe grave travel origin" }
        require(isSafeServerId(message.targetServer)) { "Unsafe grave travel target" }
        require(message.originServer != message.targetServer) { "Grave travel origin and target must differ" }
        require(isUuid(message.playerId)) { "Grave travel player id is invalid" }
        require(isUuid(message.graveId)) { "Grave travel grave id is invalid" }
        require(isValidPrice(message.quotedPrice)) { "Grave travel quote must be finite and nonnegative" }
        require(message.createdAtMillis >= 0L) { "Grave travel timestamp must not be negative" }
    }

    fun isValidInboundRequest(
        message: GraveTravelMessage,
        transportOrigin: String,
        localServer: String,
        nowMillis: Long,
    ): Boolean =
        (message.type == GRAVE_PREPARE || (message.type == ADMIN_PREPARE && message.quotedPrice == 0.0)) &&
            message.replyTo == null &&
            message.originServer == transportOrigin &&
            message.originServer != localServer &&
            message.targetServer == localServer &&
            isFresh(message.createdAtMillis, nowMillis, GRAVE_REQUEST_TTL_MILLIS)

    fun isExactReply(
        request: GraveTravelMessage,
        reply: GraveTravelMessage,
        transportOrigin: String,
        nowMillis: Long,
        ttlMillis: Long,
    ): Boolean =
        (request.type == GRAVE_PREPARE || request.type == ADMIN_PREPARE) &&
            request.replyTo == null &&
            (reply.type == request.preparedType() || reply.type == GRAVE_REJECTED) &&
            reply.replyTo == request.id &&
            reply.originServer == request.targetServer &&
            transportOrigin == request.targetServer &&
            reply.targetServer == request.originServer &&
            reply.playerId == request.playerId &&
            reply.graveId == request.graveId &&
            reply.quotedPrice.toBits() == request.quotedPrice.toBits() &&
            reply.createdAtMillis == request.createdAtMillis &&
            isFresh(request.createdAtMillis, nowMillis, ttlMillis)

    private fun isUuid(value: String): Boolean =
        value.length == 36 && runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    private class Utf8BoundedRedisWireCodec<T : Any>(
        private val delegate: RedisWireCodec<T>,
        private val maxBytes: Int,
    ) : RedisWireCodec<T> {
        override fun encode(value: T): String = delegate.encode(value).also(::requireBounded)

        override fun decode(raw: String): T {
            requireBounded(raw)
            return delegate.decode(raw)
        }

        private fun requireBounded(value: String) {
            require(value.toByteArray(Charsets.UTF_8).size <= maxBytes) { "Grave Redis payload exceeds its byte limit" }
        }
    }
}

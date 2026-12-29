package ru.arc.rtp

import com.google.gson.Gson
import org.bukkit.entity.Player
import org.slf4j.LoggerFactory
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.network.BackendServerId
import ru.arc.redis.RedisOperations
import ru.arc.redis.network.ArcTaskRedisRequestTimeoutScheduler
import ru.arc.redis.network.RedisReplayPolicy
import ru.arc.redis.network.RedisRequestReplyChannel
import ru.arc.redis.network.RedisRequestResult
import ru.arc.redis.network.RedisRequestTimeoutScheduler
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** Only the destination records completed first trips. No menu state can grant travel permission. */
internal object RtpReturnAvailability {
    @Volatile private var network: RtpReturnNetwork? = null

    fun start(redis: RedisOperations, server: String) {
        close()
        network = RtpReturnNetwork(redis, server, currentRtpWorlds().destinations, RtpPlayerRegistry::state)
    }

    fun close() {
        val previous = network
        network = null
        previous?.close()
    }

    fun canReturn(player: Player, selector: String, world: String): CompletableFuture<Boolean> {
        if (!player.isOnline || player.world.name.equals(world, ignoreCase = true) ||
            currentRtpWorlds().destinations[selector] != world) return CompletableFuture.completedFuture(false)
        val id = player.uniqueId
        if (ARC.serverName == RtpReturnNetwork.OWNER) {
            return CompletableFuture.completedFuture(RtpPlayerRegistry.state(id, world)?.hasTeleportedToWorld == true)
        }
        return network?.checkVisit(id, selector, world) ?: CompletableFuture.completedFuture(false)
    }
}

internal data class RtpVisitMessage(
    val id: String,
    val origin: String,
    val target: String,
    val player: String,
    val selector: String,
    val world: String,
    val at: Long,
    val replyTo: String? = null,
    val visited: Boolean? = null,
)

/** A read-only query of the same detached snapshot used by FirstRtpCoordinator. */
internal class RtpReturnNetwork(
    redis: RedisOperations,
    server: String,
    private val destinations: Map<String, String>,
    private val state: (UUID, String) -> PlayerRtpState?,
    private val clock: () -> Long = System::currentTimeMillis,
    scheduler: TaskScheduler = Tasks.scheduler,
    timeouts: RedisRequestTimeoutScheduler = ArcTaskRedisRequestTimeoutScheduler,
) : AutoCloseable {
    private val local = BackendServerId.of(server).value
    private val tasks = LifecycleTaskScope(scheduler, initiallyActive = true)
    private val token = tasks.token()
    private val callers = mutableSetOf<CompletableFuture<Boolean>>()
    private val failed = AtomicBoolean()
    private val channel = RedisRequestReplyChannel(
        redis = redis, channel = CHANNEL, codec = codec,
        originAllowed = { it != local && BackendServerId.parseOrNull(it) != null },
        requestId = RtpVisitMessage::id, replyTo = RtpVisitMessage::replyTo,
        replyAllowed = { query, answer, origin ->
            origin == OWNER && answer.origin == OWNER && answer.target == local &&
                answer.replyTo == query.id && answer.id != query.id && answer.at == query.at &&
                answer.player == query.player && answer.selector == query.selector &&
                answer.world == query.world && fresh(query)
        },
        timeoutMillis = TTL, maxPending = LIMIT, timeoutScheduler = timeouts,
        embeddedOrigin = RtpVisitMessage::origin, clockMillis = clock,
        replay = RedisReplayPolicy(RtpVisitMessage::id, 5000L, 2048),
        onMessage = ::receive, onHandlerFailure = ::report,
    )

    fun checkVisit(player: UUID, selector: String, world: String): CompletableFuture<Boolean> {
        if (destinations[selector] != world || !tasks.isCurrent(token)) return CompletableFuture.completedFuture(false)
        if (local == OWNER) return CompletableFuture.completedFuture(state(player, world)?.hasTeleportedToWorld == true)
        val result = CompletableFuture<Boolean>()
        synchronized(callers) {
            if (!tasks.isCurrent(token) || callers.size >= LIMIT) return CompletableFuture.completedFuture(false)
            callers += result
        }
        result.whenComplete { _, _ -> synchronized(callers) { callers.remove(result) } }
        val query = RtpVisitMessage(UUID.randomUUID().toString(), local, OWNER, player.toString(), selector, world, clock())
        try {
            if (tasks.runAsync(token) {
                if (!fresh(query)) { result.complete(false); return@runAsync }
                channel.request(query).whenComplete { response, failure ->
                    if (failure != null) report(failure)
                    if (response is RedisRequestResult.InfrastructureFailure) report(response.cause)
                    if (response is RedisRequestResult.Reply) failed.set(false)
                    result.complete(tasks.isCurrent(token) && response is RedisRequestResult.Reply && response.message.visited == true)
                }
            } == null) result.complete(false)
        } catch (failure: RuntimeException) {
            report(failure)
            result.complete(false)
        }
        return result
    }

    private fun fresh(message: RtpVisitMessage) = clock() - message.at in 0L..TTL

    private fun receive(query: RtpVisitMessage, origin: String) {
        if (local != OWNER || origin != query.origin || query.target != local || !fresh(query) ||
            destinations[query.selector] != query.world) return
        tasks.runAsync(token) {
            if (!fresh(query)) return@runAsync
            val visited = state(UUID.fromString(query.player), query.world)?.hasTeleportedToWorld == true
            try {
                channel.publish(query.copy(
                    id = UUID.randomUUID().toString(), origin = OWNER, target = origin, replyTo = query.id, visited = visited,
                ))
                failed.set(false)
            } catch (failure: RuntimeException) {
                report(failure)
            }
        }
    }

    private fun report(failure: Throwable) {
        if (tasks.isCurrent(token) && failed.compareAndSet(false, true)) {
            LoggerFactory.getLogger(javaClass).warn("World picker could not verify a previous trip on {}", local, failure)
        }
    }

    override fun close() {
        tasks.close()
        try { channel.close() } finally {
            synchronized(callers) { callers.toList() }.forEach { it.complete(false) }
        }
    }

    companion object {
        const val OWNER = "survival"
        const val CHANNEL = "arc.rtp.visits.v1"
        private const val TTL = 1200L
        private const val LIMIT = 128
        private val fields = setOf("id", "origin", "target", "player", "selector", "world", "at")
        private val worldName = Regex("[a-z0-9._-]{1,96}")
        val codec = BoundedJsonCodec(
            gson = Gson(), type = RtpVisitMessage::class.java,
            rootContract = JsonObjectContract(fields + setOf("replyTo", "visited"), fields),
            bounds = JsonResourceBounds(768, 2, 10, 14, 96),
        ) { message ->
            require(message.at > 0 && message.origin != message.target)
            require(BackendServerId.parseOrNull(message.origin) != null && BackendServerId.parseOrNull(message.target) != null)
            require(message.selector in setOf("vanilla", "mining", SURVIVAL_SELECTOR) && worldName.matches(message.world))
            require(UUID.fromString(message.id).toString() == message.id && UUID.fromString(message.player).toString() == message.player)
            if (message.replyTo == null) require(message.target == OWNER && message.visited == null)
            else require(message.origin == OWNER && message.visited != null && UUID.fromString(message.replyTo).toString() == message.replyTo)
        }
    }
}

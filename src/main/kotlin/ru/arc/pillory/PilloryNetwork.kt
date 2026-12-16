package ru.arc.pillory

import com.google.gson.Gson
import org.slf4j.LoggerFactory
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.network.NetworkPlayerName
import ru.arc.origin.api.ArcOriginPillory.Result
import ru.arc.redis.RedisOperations
import ru.arc.redis.network.ArcTaskRedisRequestTimeoutScheduler
import ru.arc.redis.network.RedisReplayPolicy
import ru.arc.redis.network.RedisRequestReplyChannel
import ru.arc.redis.network.RedisRequestResult
import ru.arc.redis.network.RedisRequestTimeoutScheduler
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonArrayContract
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import java.util.UUID

private val ACTIVE_RETRY_TICKS = longArrayOf(200L, 600L, 1_200L)
private val TRANSFER_RETRY_TICKS = longArrayOf(40L, 80L, 120L)

internal enum class PilloryAction { TARGET, EXECUTE, ACTIVE }

internal data class PilloryPacket(
    val origin: String,
    val destination: String,
    val action: PilloryAction,
    val playerId: String? = null,
    val actor: String = "CONSOLE",
    val language: String = "ru",
    val args: List<String> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Long = System.currentTimeMillis(),
    val replyTo: String? = null,
    val available: Boolean = true,
    val transfer: Boolean = false,
    val message: String = "",
) {
    fun reply(result: Result?) = copy(
        origin = destination, destination = origin, id = UUID.randomUUID().toString(),
        replyTo = id, available = result != null, transfer = result?.transfer() == true, message = result?.message().orEmpty(),
    )

    fun matches(reply: PilloryPacket, source: String): Boolean =
        source == destination && reply.replyTo == id &&
            reply.copy(origin = reply.destination, destination = reply.origin, id = id, replyTo = null,
                available = true, transfer = false, message = "") == this
}

internal object PilloryWire {
    const val CHANNEL = "arc:pillory:v1"
    const val TIMEOUT_MS = 8_000L
    private const val MAX_ARGS = 67
    private val fields = setOf("origin", "destination", "action", "playerId", "actor", "language", "args",
        "id", "createdAt", "replyTo", "available", "transfer", "message")

    fun validArgs(args: List<String>) = args.size <= MAX_ARGS &&
        args.sumOf(String::length) <= 192 && args.all { it.isNotBlank() && it.none(Char::isISOControl) }

    val codec = BoundedJsonCodec(
        gson = Gson(),
        type = PilloryPacket::class.java,
        rootContract = JsonObjectContract(
            allowedFields = fields, requiredFields = fields - "playerId" - "replyTo",
            fieldContracts = mapOf("args" to JsonArrayContract(maxEntries = MAX_ARGS)),
        ),
        bounds = JsonResourceBounds(8_192, maxDepth = 3, maxContainerEntries = MAX_ARGS, maxTotalNodes = 96, maxStringCharacters = 2_048),
        validate = ::validate,
    )

    private fun validate(packet: PilloryPacket) = with(packet) {
        // Velocity may only ask Spawn for the current status of one UUID.
        val proxyCheck = action == PilloryAction.ACTIVE && if (replyTo == null) {
            origin == "proxy" && destination == "spawn"
        } else {
            origin == "spawn" && destination == "proxy"
        }
        require(proxyCheck || (PilloryModule.supported(origin) && PilloryModule.supported(destination) && origin != destination))
        require(createdAt > 0 && UUID.fromString(id).toString() == id)
        if (replyTo != null) require(UUID.fromString(replyTo).toString() == replyTo && replyTo != id)
        else require(available && !transfer && message.isEmpty())
        if (!available) require(!transfer && message.isEmpty())
        require(message.length <= 2_048 && message.none { it.isISOControl() && it != '\n' })
        require(NetworkPlayerName.parseOrNull(actor) != null && (language == "ru" || language == "en") && validArgs(args))
        if (playerId != null) require(UUID.fromString(playerId).toString() == playerId)
        if (action != PilloryAction.TARGET) require((if (replyTo == null) destination else origin) == "spawn")
        if (transfer) require(action != PilloryAction.TARGET && playerId != null)
        when (action) {
            PilloryAction.ACTIVE -> require(playerId != null && args.isEmpty() && actor == "CONSOLE")
            PilloryAction.TARGET, PilloryAction.EXECUTE -> {
                if (action == PilloryAction.TARGET) require(playerId != null)
                if (playerId != null) require(args.firstOrNull()?.lowercase() in PilloryCommand.assignments &&
                    NetworkPlayerName.parseOrNull(args.getOrNull(1)) != null)
            }
        }
    }
}

/** All domain callbacks run on Main. Redis publication, decoding, replay and correlation stay off Main. */
internal class PilloryNetwork(
    redis: RedisOperations,
    private val backend: String,
    private val receive: (PilloryPacket, (Result?) -> Unit) -> Unit,
    scheduler: TaskScheduler = Tasks.scheduler,
    timeoutScheduler: RedisRequestTimeoutScheduler = ArcTaskRedisRequestTimeoutScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(PilloryNetwork::class.java)
    private val tasks = LifecycleTaskScope(scheduler)
    private val channel = RedisRequestReplyChannel(
        redis = redis, channel = PilloryWire.CHANNEL, codec = PilloryWire.codec,
        originAllowed = { it != backend && (PilloryModule.supported(it) || backend == "spawn" && it == "proxy") },
        embeddedOrigin = PilloryPacket::origin,
        requestId = PilloryPacket::id, replyTo = PilloryPacket::replyTo,
        replyAllowed = { request, reply, origin -> request.matches(reply, origin) && fresh(request) },
        timeoutMillis = PilloryWire.TIMEOUT_MS, maxPending = 128, timeoutScheduler = timeoutScheduler,
        replay = RedisReplayPolicy(PilloryPacket::id, ttlMillis = 30_000L, maxEntries = 8_192),
        clockMillis = clock, onMessage = ::inbound,
        onHandlerFailure = { log.warn("PILLORY_NETWORK phase=receive server={} error={}", backend, it.javaClass.simpleName) },
    )

    fun request(packet: PilloryPacket, complete: (Result?) -> Unit) {
        require(packet.origin == backend && packet.replyTo == null)
        tasks.runAsync {
            channel.request(packet).whenComplete { reply, _ ->
                if (reply is RedisRequestResult.InfrastructureFailure) {
                    log.warn("PILLORY_NETWORK phase={} server={} action={}", reply.phase, backend, packet.action)
                }
                tasks.runSync {
                    complete(if (reply is RedisRequestResult.Reply && reply.message.available && fresh(packet)) {
                        Result(reply.message.transfer, reply.message.message)
                    } else null)
                }
            }
        }
    }

    fun retryActive(attempt: Int, recheck: () -> Unit) {
        val delay = ACTIVE_RETRY_TICKS.getOrNull(attempt) ?: return
        tasks.runLater(delay, recheck)
    }

    // A transfer reservation only lives for 20 seconds. Never replay the original command.
    fun retryTransfer(attempt: Int, recheck: () -> Unit) {
        val delay = TRANSFER_RETRY_TICKS.getOrNull(attempt) ?: return
        tasks.runLater(delay, recheck)
    }

    private fun inbound(packet: PilloryPacket, source: String) {
        if (source != packet.origin || packet.destination != backend || !fresh(packet)) return
        tasks.runSync {
            if (!fresh(packet)) return@runSync
            receive(packet) { result ->
                tasks.runAsync {
                    if (!fresh(packet)) return@runAsync
                    try {
                        channel.publish(packet.reply(result))
                    } catch (failure: RuntimeException) {
                        log.warn("PILLORY_NETWORK phase=reply server={} error={}", backend, failure.javaClass.simpleName)
                    }
                }
            }
        }
    }

    private fun fresh(packet: PilloryPacket) = clock() - packet.createdAt in -500L until PilloryWire.TIMEOUT_MS

    override fun close() {
        tasks.close()
        channel.close()
    }
}

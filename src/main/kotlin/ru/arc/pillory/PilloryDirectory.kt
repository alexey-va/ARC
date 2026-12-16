package ru.arc.pillory

import com.google.gson.Gson
import org.bukkit.Server
import org.slf4j.LoggerFactory
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.network.LeasedNetworkDirectory
import ru.arc.network.NetworkPlayerName
import ru.arc.redis.RedisOperations
import ru.arc.redis.network.RedisReplayPolicy
import ru.arc.redis.network.ValidatedRedisTopic
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonArrayContract
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import java.util.UUID

internal data class PilloryTarget(val id: UUID, val name: String, val server: String)
internal data class PilloryMember(val id: UUID, val name: String)
internal data class PilloryRoster(val origin: String, val sentAt: Long, val players: List<PilloryMember>)

/**
 * The proxy's online list includes vanished users. Only a player's own backend can advertise
 * their public name. A full roster replaces that backend's previous lease, including on vanish.
 * These are hints only. TARGET verifies the exact online session again before execution.
 */
internal class PilloryDirectory(
    redis: RedisOperations,
    private val backend: String,
    scheduler: TaskScheduler = Tasks.scheduler,
    private val now: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val tasks = LifecycleTaskScope(scheduler)
    private val remote = LeasedNetworkDirectory<String, List<PilloryTarget>>(TTL_MS, 2, now)
    private val topic = ValidatedRedisTopic.open(
        redis = redis, channel = CHANNEL, codec = codec,
        originAllowed = { it != backend && PilloryModule.supported(it) },
        embeddedOrigin = PilloryRoster::origin,
        replay = RedisReplayPolicy({ "${it.origin}:${it.sentAt}" }, ttlMillis = 5_000L, maxEntries = 64),
        clockMillis = now,
        onMessage = { roster, origin ->
            if (roster.sentAt <= now() + 500L) {
                val players = roster.players.map { PilloryTarget(it.id, it.name, origin) }
                tasks.runSync { remote.observe(origin, origin, players, observedAtMillis = roster.sentAt) }
            }
        },
        onHandlerFailure = { log.warn("PILLORY_DIRECTORY phase=receive server={} error={}", backend, it.javaClass.simpleName) },
    )

    fun start(server: Server) {
        tasks.runTimer(1L, 20L) {
            val players = server.onlinePlayers.asSequence().take(MAX_PLAYERS)
                .filter { NetworkPlayerName.parseOrNull(it.name) != null && visible(it, null) }
                .map { PilloryMember(it.uniqueId, it.name) }.toList()
            val roster = PilloryRoster(backend, now(), players)
            tasks.runAsync {
                runCatching { topic.publish(roster) }.onFailure {
                    log.warn("PILLORY_DIRECTORY phase=publish server={} error={}", backend, it.javaClass.simpleName)
                }
            }
        }
    }

    fun players() = remote.snapshot().flatMap { it.value }

    override fun close() {
        tasks.close()
        topic.close()
        remote.clear()
    }

    companion object {
        const val CHANNEL = "arc:pillory:players:v1"
        const val TTL_MS = 3_000L
        private const val MAX_PLAYERS = 128
        private val log = LoggerFactory.getLogger(PilloryDirectory::class.java)
        val codec = BoundedJsonCodec(
            gson = Gson(), type = PilloryRoster::class.java,
            rootContract = JsonObjectContract(
                setOf("origin", "sentAt", "players"),
                fieldContracts = mapOf("players" to JsonArrayContract(
                    maxEntries = MAX_PLAYERS, elementContract = JsonObjectContract(setOf("id", "name")),
                )),
            ),
            bounds = JsonResourceBounds(16_384, maxDepth = 4, maxContainerEntries = MAX_PLAYERS,
                maxTotalNodes = 400, maxStringCharacters = 36),
            validate = { roster ->
                require(PilloryModule.supported(roster.origin) && roster.sentAt > 0)
                val names = HashSet<String>()
                val ids = HashSet<UUID>()
                for (member in roster.players) {
                    require(NetworkPlayerName.parseOrNull(member.name) != null)
                    require(names.add(member.name.lowercase()) && ids.add(requireNotNull(member.id)))
                }
            },
        )
    }
}

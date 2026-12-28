package ru.arc.helpcenter

import net.william278.huskhomes.BukkitHuskHomes
import net.william278.huskhomes.database.Database
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.metrics.telemetry.PlayerTelemetryModule
import ru.arc.network.NetworkPlayerName
import ru.arc.redis.RedisOperations
import ru.arc.redis.activity.PlayerActivityStore
import ru.arc.sql.SqlConnectionConfig
import ru.arc.sql.SqlRuntime
import ru.arc.sql.SqlSslMode
import ru.arc.telemetry.PlayerTelemetryCursor
import ru.arc.telemetry.PlayerTelemetryPage
import ru.arc.telemetry.PlayerTelemetryQuery
import ru.arc.xserver.playerlist.PlayerManager
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

data class HelpCenterHomeOwner(
    val id: UUID,
    val name: String,
    val homes: Int,
    val online: Boolean = false,
    val activeMillis: Long? = null,
    val lastSeen: Long? = null,
)

/** Enter and close on Paper. Cached storage rows never contain a viewer's visibility decisions. */
internal class HelpCenterHomeDirectory : AutoCloseable {
    private data class Snapshot(
        val source: HomeDirectorySource,
        val expiresAt: Long,
        val rows: CompletableFuture<List<HelpCenterHomeOwner>>,
    )

    @Volatile private var closed = false
    private var snapshot: Snapshot? = null

    fun load(viewer: Player, timeoutSeconds: Long): CompletableFuture<List<HelpCenterHomeOwner>> {
        return try {
            check(!closed)
            val source = homeDirectorySource()
            val online = visibleOnlineNames(viewer)
            val worker = ARC.instance.backgroundOwner()
            val now = System.nanoTime()
            val current = snapshot?.takeIf {
                it.source == source && !it.rows.isCompletedExceptionally && (!it.rows.isDone || now < it.expiresAt)
            } ?: Snapshot(source, now + TimeUnit.SECONDS.toNanos(30), refresh(source, worker, timeoutSeconds))
                .also { snapshot = it }
            // A viewer timeout must not cancel the shared read or another administrator's request.
            current.rows.thenApplyAsync({ rows ->
                check(!closed)
                rankHomeOwners(rows, online)
            }, worker).orTimeout(timeoutSeconds, TimeUnit.SECONDS)
        } catch (_: Exception) {
            CompletableFuture.failedFuture(IllegalStateException("Home directory is unavailable"))
        } catch (_: LinkageError) {
            CompletableFuture.failedFuture(IllegalStateException("Incompatible HuskHomes provider"))
        }
    }

    private fun refresh(
        source: HomeDirectorySource,
        worker: BoundedAsyncExecutor,
        timeoutSeconds: Long,
    ): CompletableFuture<List<HelpCenterHomeOwner>> {
        val redis = ARC.redisManager
        val store = PlayerTelemetryModule.storeOrNull()
        val activity = if (store == null) CompletableFuture.completedFuture(emptyMap<UUID, Long>()) else
            homeDirectoryActivity(System.currentTimeMillis(), minOf(2_000, timeoutSeconds * 700), worker) { request ->
                check(!closed)
                store.query(request)
            }
        val owners = worker.submit {
            check(!closed)
            // ARC drains accepted background work before releasing Core's SQL leases on shutdown.
            SqlRuntime.create(source.config, "ARC-home-directory").use { runtime ->
                runtime.dataSource.connection.use { connection ->
                    connection.isReadOnly = true
                    readHomeOwners(connection, source.query, timeoutSeconds.toInt())
                }
            }
        }
        return owners.thenComposeAsync({ rows ->
            check(!closed)
            val seen = homeDirectoryLastSeen(redis, rows, minOf(750, timeoutSeconds * 250), worker)
            seen.thenCombineAsync(activity, { timestamps, active ->
                rows.mapIndexed { index, owner ->
                    owner.copy(activeMillis = active[owner.id], lastSeen = timestamps.getOrNull(index))
                }
            }, worker)
        }, worker)
    }

    override fun close() {
        closed = true
        snapshot = null
    }
}

private fun visibleOnlineNames(viewer: Player): Map<UUID, String> {
    val names = mutableMapOf<UUID, String>()
    PlayerManager.getPlayerUuids().mapNotNull(PlayerManager::getPlayerData).forEach { names[it.uuid] = it.username }
    for (player in Bukkit.getOnlinePlayers()) {
        if (viewer.canSee(player)) names[player.uniqueId] = player.name else names.remove(player.uniqueId)
    }
    return names
}

private data class HomeDirectorySource(val config: SqlConnectionConfig, val query: String)

private fun homeDirectorySource(): HomeDirectorySource {
    val plugin = checkNotNull(Bukkit.getPluginManager().getPlugin("HuskHomes")) as BukkitHuskHomes
    check(plugin.isEnabled)
    val database = plugin.settings.database
    check(database.type == Database.Type.MYSQL)
    val credentials = database.credentials
    val config = SqlConnectionConfig(
        host = credentials.host, port = credentials.port, database = credentials.database,
        username = credentials.username, password = credentials.password,
        sslMode = homeDirectorySslMode(credentials.host, credentials.parameters),
        minimumIdle = 0, maximumPoolSize = 1, connectionTimeoutMs = 2_000, validationTimeoutMs = 1_000,
        socketTimeoutMs = 5_000,
    )
    return HomeDirectorySource(config, homeDirectorySql(
        database.getTableName(Database.Table.PLAYER_DATA), database.getTableName(Database.Table.HOME_DATA),
    ))
}

internal fun homeDirectorySslMode(host: String, parameters: String): SqlSslMode {
    val options = parameters.removePrefix("?").split('&')
    val loopback = host.lowercase() in setOf("localhost", "127.0.0.1", "::1", "[::1]")
    val tls = options.filter {
        it.substringBefore('=').lowercase() in setOf("usessl", "sslmode", "requiressl", "verifyservercertificate")
    }
    return if (loopback && tls.singleOrNull().equals("useSSL=false", ignoreCase = true)) SqlSslMode.DISABLED
        else SqlSslMode.VERIFY_IDENTITY
}

// HuskHomes 4.9.10 and 4.11.2 expose only public homes in bulk. Both MySQL schemas key players by UUID.
internal fun homeDirectorySql(players: String, homes: String): String {
    val table = Regex("[A-Za-z0-9_]{1,64}")
    require(table.matches(players) && table.matches(homes)) { "Invalid HuskHomes table identifier" }
    return """
        SELECT p.uuid, p.username, COUNT(h.uuid) AS homes
        FROM `$players` AS p
        LEFT JOIN `$homes` AS h ON h.owner_uuid = p.uuid
        GROUP BY p.uuid, p.username
    """.trimIndent()
}

internal fun readHomeOwners(connection: Connection, query: String, timeoutSeconds: Int): List<HelpCenterHomeOwner> =
    connection.prepareStatement(query).use { statement ->
        statement.queryTimeout = timeoutSeconds
        statement.executeQuery().use { rows ->
            buildList {
                while (rows.next()) {
                    val raw = rows.getString("uuid") ?: continue
                    val id = try { UUID.fromString(raw) } catch (_: IllegalArgumentException) { continue }
                    if (!id.toString().equals(raw, ignoreCase = true)) continue
                    val name = NetworkPlayerName.parseOrNull(rows.getString("username"))?.value ?: id.toString()
                    add(HelpCenterHomeOwner(id, name, rows.getInt("homes")))
                }
            }
        }
    }

internal fun rankHomeOwners(
    rows: List<HelpCenterHomeOwner>,
    online: Map<UUID, String>,
): List<HelpCenterHomeOwner> = rows.map { row ->
    val current = online[row.id] ?: return@map row
    row.copy(name = NetworkPlayerName.parseOrNull(current)?.value ?: row.name, online = true)
}.sortedWith(compareByDescending<HelpCenterHomeOwner> { it.online }
    .thenByDescending { it.activeMillis ?: 0L }
    .thenByDescending { it.lastSeen }
    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
    .thenBy { it.id })

internal fun homeDirectoryLastSeen(
    redis: RedisOperations?,
    rows: List<HelpCenterHomeOwner>,
    budgetMillis: Long,
    worker: Executor,
): CompletableFuture<List<Long?>> {
    if (redis == null || rows.isEmpty()) return CompletableFuture.completedFuture(emptyList())
    return try {
        val ids = rows.map { it.id.toString() }.toTypedArray()
        redis.loadMapEntries(PlayerActivityStore.REDIS_KEY, *ids).thenApplyAsync({ values ->
            check(values.size == rows.size)
            val latest = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(5)
            values.map { entry -> entry?.toLongOrNull()?.takeIf { it in 1..latest } }
        }, worker).orTimeout(budgetMillis, TimeUnit.MILLISECONDS).exceptionally { emptyList() }
    } catch (_: Exception) {
        CompletableFuture.completedFuture(emptyList())
    }
}

/** Sum active time only for completed visits whose end falls inside this fixed seven-day window. */
internal fun homeDirectoryActivity(
    now: Long,
    budgetMillis: Long,
    worker: Executor,
    query: (PlayerTelemetryQuery) -> CompletableFuture<PlayerTelemetryPage>,
): CompletableFuture<Map<UUID, Long>> {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMillis)
    val total = mutableMapOf<UUID, Long>()
    val request = PlayerTelemetryQuery(
        fromInclusive = now - TimeUnit.DAYS.toMillis(7), untilExclusive = now,
        source = "player", event = "session.end", limit = 500,
    )
    fun read(cursor: PlayerTelemetryCursor?, remaining: Int): CompletableFuture<Map<UUID, Long>> {
        if (remaining == 0 || System.nanoTime() >= deadline) return CompletableFuture.completedFuture(emptyMap())
        return query(request.copy(cursor = cursor)).thenComposeAsync({ page ->
            if (page.retainedFrom > request.fromInclusive || (page.coverageFrom ?: Long.MAX_VALUE) > request.fromInclusive ||
                page.coverageGapFrom?.let { it in request.fromInclusive until request.untilExclusive } == true
            ) return@thenComposeAsync CompletableFuture.completedFuture(emptyMap())
            for (event in page.events) {
                val id = event.playerId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                val active = event.attributes["activeMs"]?.toLongOrNull()?.takeIf { it >= 0 } ?: continue
                total[id] = Math.addExact(total[id] ?: 0L, active)
            }
            when {
                System.nanoTime() >= deadline -> CompletableFuture.completedFuture(emptyMap())
                page.complete && !page.hasMore -> CompletableFuture.completedFuture(total)
                !page.hasMore || page.nextCursor == null || page.nextCursor == cursor -> CompletableFuture.completedFuture(emptyMap())
                else -> read(page.nextCursor, remaining - 1)
            }
        }, worker)
    }
    // Stop at 16,000 visits. A prefix of the week would create a misleading activity ranking.
    return CompletableFuture.completedFuture(Unit).thenComposeAsync({ read(null, 32) }, worker)
        .completeOnTimeout(emptyMap(), budgetMillis, TimeUnit.MILLISECONDS)
        .exceptionally { emptyMap() }
}

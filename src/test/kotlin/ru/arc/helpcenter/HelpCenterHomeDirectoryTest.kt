package ru.arc.helpcenter

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import ru.arc.redis.RedisOperations
import ru.arc.redis.activity.PlayerActivityStore
import ru.arc.sql.SqlSslMode
import ru.arc.telemetry.PlayerTelemetryCursor
import ru.arc.telemetry.PlayerTelemetryEvent
import ru.arc.telemetry.PlayerTelemetryPage
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class HelpCenterHomeDirectoryTest : StringSpec({
    val first = UUID(0, 1)
    val second = UUID(0, 2)
    val third = UUID(0, 3)
    val now = 1_800_000_000_000L
    val week = TimeUnit.DAYS.toMillis(7)
    val direct = Executor(Runnable::run)

    fun session(player: UUID, active: String, at: Long = now - 1) = PlayerTelemetryEvent(
        occurredAt = at, server = "survival", playerId = player.toString(),
        source = "player", event = "session.end", attributes = mapOf("activeMs" to active),
    )

    fun page(vararg events: PlayerTelemetryEvent, more: Boolean = false) = PlayerTelemetryPage(
        fromInclusive = now - week, untilExclusive = now, coverageFrom = now - week,
        coverageGapFrom = null, retainedFrom = now - week, historyCovered = true,
        events = events.toList(), hasMore = more,
        nextCursor = events.lastOrNull()?.let { PlayerTelemetryCursor(it.occurredAt, it.eventId) },
    )

    "SQL keeps offline players with zero homes and counts private and public homes by UUID even for identical names" {
        // Only the two relevant projections from the embedded HuskHomes MySQL schemas.
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { statement ->
                statement.execute("CREATE TABLE custom_players (uuid CHAR(36) PRIMARY KEY, username VARCHAR(16))")
                statement.execute("CREATE TABLE custom_homes (uuid CHAR(36) PRIMARY KEY, owner_uuid CHAR(36), public BOOLEAN)")
                statement.execute("INSERT INTO custom_players VALUES ('$first','Same'),('$second','Same'),('$third','Other'),('invalid','Broken')")
                statement.execute("INSERT INTO custom_homes VALUES ('a','$first',false),('b','$first',true),('c','$third',false)")
            }
            val rows = readHomeOwners(db, homeDirectorySql("custom_players", "custom_homes"), 2)
            rows.associateBy { it.id } shouldBe mapOf(
                first to HelpCenterHomeOwner(first, "Same", 2),
                second to HelpCenterHomeOwner(second, "Same", 0),
                third to HelpCenterHomeOwner(third, "Other", 1),
            )
        }
    }

    "configured table names cannot escape their MySQL identifiers" {
        for (invalid in listOf("", "db.users", "homes`", "homes; DROP TABLE users", "a".repeat(65))) {
            shouldThrow<IllegalArgumentException> { homeDirectorySql(invalid, "homes") }
            shouldThrow<IllegalArgumentException> { homeDirectorySql("players", invalid) }
        }
    }

    "explicit local useSSL=false is the only allowed TLS downgrade" {
        val parameters = "?autoReconnect=true&useSSL=false&useUnicode=true&characterEncoding=UTF-8"
        homeDirectorySslMode("127.0.0.1", parameters) shouldBe SqlSslMode.DISABLED
        homeDirectorySslMode("localhost", parameters) shouldBe SqlSslMode.DISABLED
        homeDirectorySslMode("mysql.internal", parameters) shouldBe SqlSslMode.VERIFY_IDENTITY
        homeDirectorySslMode("127.0.0.1", "?sslMode=REQUIRED&useSSL=false") shouldBe SqlSslMode.VERIFY_IDENTITY
        homeDirectorySslMode("127.0.0.1", "?useSSL=false&useSSL=true") shouldBe SqlSslMode.VERIFY_IDENTITY
        homeDirectorySslMode("127.0.0.1", "") shouldBe SqlSslMode.VERIFY_IDENTITY
    }

    "network presence is joined by UUID and wins over weekly activity, then last seen and name" {
        val owners = listOf(
            HelpCenterHomeOwner(first, "Same", 5, activeMillis = 9_000, lastSeen = 800),
            HelpCenterHomeOwner(second, "Same", 0),
            HelpCenterHomeOwner(third, "Alpha", 2, activeMillis = 1_000, lastSeen = 900),
            HelpCenterHomeOwner(UUID(0, 4), "Beta", 2, activeMillis = 1_000, lastSeen = 1_000),
            HelpCenterHomeOwner(UUID(0, 5), "Charlie", 1, activeMillis = 1_000, lastSeen = 1_000),
            HelpCenterHomeOwner(UUID(0, 6), "Delta", 1, activeMillis = 0, lastSeen = 400),
        )
        val ranked = rankHomeOwners(owners, mapOf(second to "Renamed", third to "Alpha"))
        ranked.map { it.id } shouldBe listOf(third, second, first, UUID(0, 4), UUID(0, 5), UUID(0, 6))
        ranked[1] shouldBe owners[1].copy(name = "Renamed", online = true)
        ranked[2] shouldBe owners[0]
        rankHomeOwners(listOf(owners[1], owners[0].copy(activeMillis = null, lastSeen = null)), emptyMap())
            .map { it.id } shouldBe listOf(first, second)
    }

    "weekly activity uses one fixed window and adds all visits across cursor pages" {
        val early = session(first, "1000", now - week)
        val late = session(first, "4500")
        val other = session(second, "2000")
        var calls = 0
        val activity = homeDirectoryActivity(now, 1_000, direct) { request ->
            calls++
            request.fromInclusive shouldBe now - week
            request.untilExclusive shouldBe now
            request.source shouldBe "player"
            request.event shouldBe "session.end"
            request.server shouldBe null
            request.playerId shouldBe null
            request.limit shouldBe 500
            request.includeQa shouldBe false
            when (calls) {
                1 -> {
                    request.cursor shouldBe null
                    CompletableFuture.completedFuture(page(early, more = true))
                }
                else -> {
                    request.cursor shouldBe PlayerTelemetryCursor(early.occurredAt, early.eventId)
                    CompletableFuture.completedFuture(page(late, other))
                }
            }
        }
        activity.join() shouldBe mapOf(first to 5_500L, second to 2_000L)
        calls shouldBe 2
    }

    "only fully retained weekly windows are ranked even if the last page itself is complete" {
        val full = page(session(first, "1200"))
        listOf(full.copy(coverageFrom = now - 1), full.copy(coverageGapFrom = now - 10_000),
            full.copy(retainedFrom = now - 1000), full.copy(coverageFrom = null)).forEach { incomplete ->
            homeDirectoryActivity(now, 1_000, direct) { CompletableFuture.completedFuture(incomplete) }
                .join() shouldBe emptyMap()
        }
        homeDirectoryActivity(now, 1_000, direct) {
            CompletableFuture.completedFuture(full.copy(historyCovered = false, coverageGapFrom = now - week - 1, oldestNodeCoverageThrough = now - 5_000))
        }.join() shouldBe mapOf(first to 1200L)
    }

    "an unavailable page, overlong stream, invalid cursor or expired budget discards the entire ranking" {
        val partial = page(session(first, "100"), more = true)
        val failed = homeDirectoryActivity(now, 1_000, direct) { request ->
            if (request.cursor == null) CompletableFuture.completedFuture(partial)
            else CompletableFuture.failedFuture(IllegalStateException())
        }
        failed.join() shouldBe emptyMap()
        homeDirectoryActivity(now, 1_000, direct) { throw IllegalStateException() }.join() shouldBe emptyMap()
        homeDirectoryActivity(now, 1_000, direct) { CompletableFuture.completedFuture(partial.copy(nextCursor = null)) }
            .join() shouldBe emptyMap()
        var pages = 0
        homeDirectoryActivity(now, 1_000, direct) {
            pages++
            CompletableFuture.completedFuture(page(session(first, "100", now - 100 + pages), more = true))
        }.join() shouldBe emptyMap()
        pages shouldBe 32
        val slow = CompletableFuture<PlayerTelemetryPage>()
        homeDirectoryActivity(now, 25, direct) { request ->
            if (request.cursor == null) CompletableFuture.completedFuture(partial) else slow
        }.get(2, TimeUnit.SECONDS) shouldBe emptyMap()
        slow.complete(page(session(second, "1000")))
    }

    "Redis maps a single batch to the original owner order and has independent failure handling" {
        val redis = mockk<RedisOperations>()
        val owners = listOf(HelpCenterHomeOwner(second, "Same", 0), HelpCenterHomeOwner(first, "Same", 5))
        every { redis.loadMapEntries(PlayerActivityStore.REDIS_KEY, second.toString(), first.toString()) } returns
            CompletableFuture.completedFuture(listOf("800", "unavailable"))
        homeDirectoryLastSeen(redis, owners, 100, direct).join() shouldBe listOf(800L, null)
        every { redis.loadMapEntries(PlayerActivityStore.REDIS_KEY, second.toString(), first.toString()) } returns
            CompletableFuture.failedFuture(IllegalStateException())
        homeDirectoryLastSeen(redis, owners, 100, direct).join() shouldBe emptyList()
        homeDirectoryLastSeen(null, owners, 100, direct).join() shouldBe emptyList()
    }
})

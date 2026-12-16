package ru.arc.pillory

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.metadata.MetadataValue
import ru.arc.core.TestTaskScheduler
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.ServerIdentity
import java.util.UUID

class PilloryDirectoryTest : FreeSpec({
    val channel = PilloryDirectory.CHANNEL
    val codec = PilloryDirectory.codec
    val member = PilloryMember(UUID.randomUUID(), "RealName")

    "only public local sessions enter a heartbeat and hiding removes the last name" {
        val server = mockk<Server>()
        every { server.pluginManager.getPlugin("CMI") } returns null
        fun player(name: String, shown: Boolean = true, vanished: Boolean = false): Player {
            val player = mockk<Player>()
            every { player.server } returns server
            every { player.name } returns name
            every { player.uniqueId } returns UUID.randomUUID()
            every { player.isOnline } returns true
            every { player.isVisibleByDefault } returns shown
            val flag = mockk<MetadataValue>()
            every { flag.asBoolean() } returns vanished
            every { player.getMetadata("vanished") } returns listOf(flag)
            return player
        }
        val public = player("Public")
        every { server.onlinePlayers } returns listOf(
            public, player("Invisible", shown = false), player("Vanished", vanished = true), player("bad name"),
        )
        val scheduler = TestTaskScheduler()
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        var time = 10_000L
        PilloryDirectory(redis, "survival", scheduler) { time }.use { directory ->
            directory.start(server)
            scheduler.tick()
            redis.getPublishedMessages().size shouldBe 0
            scheduler.executeImmediate()
            val sent = redis.getPublishedMessages().single()
            sent.channel shouldBe channel
            codec.decode(sent.message) shouldBe PilloryRoster("survival", time, listOf(PilloryMember(public.uniqueId, "Public")))
            directory.players() shouldBe emptyList()
            every { public.isVisibleByDefault } returns false
            time += 1_000L
            scheduler.tick(20)
            scheduler.executeImmediate()
            codec.decode(redis.getPublishedMessages().last().message).players shouldBe emptyList()
        }
        scheduler.timerCount() shouldBe 0
        redis.listenerCount(channel) shouldBe 0
        redis.saveOperations.size shouldBe 0
    }

    "the latest authenticated roster replaces the whole backend and expires from its capture time" {
        var time = 10_000L
        val scheduler = TestTaskScheduler()
        val redis = InMemoryRedis(ServerIdentity { "parkour" })
        val directory = PilloryDirectory(redis, "parkour", scheduler) { time }
        fun receive(roster: PilloryRoster, origin: String = roster.origin) {
            redis.simulateExternalMessage(channel, codec.encode(roster), origin)
            scheduler.executeImmediate()
        }
        val roster = PilloryRoster("spawn", time, listOf(member))
        try {
            receive(roster, "survival")
            receive(roster, "Spawn")
            receive(roster.copy(origin = "parkour"))
            receive(roster.copy(sentAt = time + 501L))
            receive(roster.copy(sentAt = time - PilloryDirectory.TTL_MS))
            directory.players() shouldBe emptyList()
            receive(roster)
            directory.players() shouldBe listOf(PilloryTarget(member.id, member.name, "spawn"))
            time += 100
            receive(roster.copy(sentAt = time, players = emptyList()))
            receive(roster)
            receive(roster.copy(sentAt = time - 1))
            directory.players() shouldBe emptyList()
            val other = roster.copy(origin = "survival", sentAt = time)
            receive(other)
            time += PilloryDirectory.TTL_MS - 1
            directory.players().single().server shouldBe "survival"
            time++
            directory.players() shouldBe emptyList()
            redis.simulateExternalMessage(channel, codec.encode(roster.copy(sentAt = time)), "spawn")
        } finally {
            directory.close()
        }
        scheduler.executeImmediate()
        directory.players() shouldBe emptyList()
        redis.listenerCount(channel) shouldBe 0
    }

    "rejects unsafe names, ambiguous identities and oversized rosters before use" {
        fun encode(vararg players: PilloryMember) = codec.encode(PilloryRoster("spawn", 10_000L, players.toList()))
        shouldThrow<IllegalArgumentException> { encode(member.copy(name = "Player other")) }
        shouldThrow<IllegalArgumentException> { encode(member, member.copy(name = "SecondName")) }
        shouldThrow<IllegalArgumentException> { encode(member, PilloryMember(UUID.randomUUID(), "realname")) }
        val large = List(129) { PilloryMember(UUID.randomUUID(), "Player$it") }
        shouldThrow<IllegalArgumentException> { codec.encode(PilloryRoster("spawn", 10_000L, large)) }
    }
})

package ru.arc.pillory

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.origin.api.ArcOriginPillory.Result
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.ServerIdentity
import java.util.UUID

class PilloryNetworkTest : FreeSpec({
    val user = UUID.randomUUID().toString()
    val now = 50_000L
    fun command() = PilloryPacket("survival", "spawn", PilloryAction.EXECUTE,
        playerId = user, actor = "Moderator", args = listOf("stocks", "Player", "5", "Флуд"), createdAt = now)

    "closed wire format bounds arguments and prevents invalid routes or unrequested transfers" {
        val codec = PilloryWire.codec
        val packet = command()
        codec.decode(codec.encode(packet)) shouldBe packet
        for (kind in listOf("dunk", "spin")) {
            val command = packet.copy(args = listOf(kind, "Player", "5", "--announce", "Флуд"))
            val lookup = command.copy(action = PilloryAction.TARGET, destination = "parkour")
            codec.decode(codec.encode(lookup)) shouldBe lookup
            codec.decode(codec.encode(command)) shouldBe command
        }
        val maximum = packet.copy(args = listOf("hanging", ".Bedrock_12345678", "60", "🎄".repeat(64)))
        codec.decode(codec.encode(maximum)) shouldBe maximum
        listOf(
            packet.copy(args = listOf("list")),
            packet.copy(args = listOf("spin_other", "Player", "5", "Флуд")),
            packet.copy(action = PilloryAction.TARGET, playerId = null, args = listOf("dunk", "Player", "5", "Флуд")),
            packet.copy(args = listOf("release", "Player")),
            packet.copy(args = listOf("cage", "User", "bad\nline")),
            packet.copy(args = listOf("cage", "User", "x".repeat(193))),
            packet.copy(args = listOf("stocks", "User") + List(66) { "a" }),
            packet.copy(playerId = "1-1-1-1-1"),
            packet.copy(origin = "test-node"),
            packet.copy(destination = "parkour"),
            packet.copy(transfer = true),
            packet.copy(available = false),
            packet.reply(null).copy(transfer = true),
            packet.copy(action = PilloryAction.ACTIVE),
            packet.copy(action = PilloryAction.TARGET).reply(Result(true, "invalid")),
            packet.reply(Result(false, "x".repeat(2049))),
        ).forEach { invalid -> shouldThrow<IllegalArgumentException> { codec.encode(invalid) } }
        shouldThrow<IllegalArgumentException> { codec.decode(codec.encode(packet).dropLast(1) + ""","extra":false}""") }
    }

    "Velocity can only check one sentence on Spawn, never execute a command or act as a backend" {
        val request = PilloryPacket("proxy", "spawn", PilloryAction.ACTIVE, playerId = user, createdAt = now)
        val codec = PilloryWire.codec
        val scheduler = TestTaskScheduler()
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val calls = mutableListOf<PilloryPacket>()
        PilloryNetwork(redis, "spawn", { packet, reply ->
            calls += packet
            reply(Result(true, ""))
        }, scheduler, clock = { now }).use {
            redis.deliver(request, "survival")
            redis.deliver(command(), "proxy")
            redis.deliver(request)
            repeat(2) { scheduler.executeImmediate() }
            calls shouldBe listOf(request)
            val reply = redis.packet()
            request.matches(reply, "spawn") shouldBe true
            reply.destination shouldBe "proxy"
            reply.transfer shouldBe true
            listOf(
                command().copy(origin = "proxy"),
                command().copy(action = PilloryAction.TARGET, origin = "proxy"),
                request.copy(destination = "parkour"),
                request.copy(playerId = null),
                request.copy(actor = "Moderator"),
                request.copy(origin = "spawn", destination = "proxy"),
                request.copy(args = listOf("release", "Someone")),
                reply.copy(origin = "parkour"),
            ).forEach { invalid -> shouldThrow<IllegalArgumentException> { codec.encode(invalid) } }
        }
    }

    "only a fresh correctly addressed request reaches Main once and close cancels queued deliveries" {
        val scheduler = TestTaskScheduler()
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val calls = mutableListOf<PilloryPacket>()
        var time = now
        val request = command()
        PilloryNetwork(redis, "spawn", { packet, reply ->
            calls += packet
            reply(Result(true, "Наказание назначено."))
        }, scheduler, clock = { time }).use {
            redis.deliver(request, "parkour")
            redis.deliver(request, "unknown")
            redis.deliver(command().copy(createdAt = now - PilloryWire.TIMEOUT_MS))
            redis.deliver(command().copy(createdAt = now + 5_000L))
            redis.deliver(command().copy(action = PilloryAction.TARGET, destination = "parkour"))
            redis.deliver(request)
            redis.deliver(request)
            calls.size shouldBe 0
            scheduler.executeImmediate()
            calls shouldBe listOf(request)
            redis.getPublishedMessages().size shouldBe 0
            scheduler.executeImmediate()
            val response = redis.packet()
            request.matches(response, "spawn") shouldBe true
            response.transfer shouldBe true
            redis.deliver(command())
            time += PilloryWire.TIMEOUT_MS
            scheduler.executeImmediate()
            calls.size shouldBe 1
            redis.deliver(command().copy(createdAt = time))
        }
        scheduler.executeImmediate()
        calls.size shouldBe 1
        redis.listenerCount(PilloryWire.CHANNEL) shouldBe 0
    }

    "checks every response against the original UUID, actor, arguments and destination before granting a transfer" {
        val scheduler = TestTaskScheduler()
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        val results = mutableListOf<Result?>()
        Tasks.withScheduler(scheduler) {
            PilloryNetwork(redis, "survival", { _, _ -> error("unexpected request") }, clock = { now }).use { network ->
                val request = command()
                network.request(request) { results += it }
                scheduler.executeImmediate()
                redis.packet() shouldBe request
                val result = Result(true, "Ожидает перевода.")
                redis.deliver(request.reply(result), "parkour")
                redis.deliver(request.reply(result).copy(playerId = UUID.randomUUID().toString()))
                redis.deliver(request.reply(result).copy(actor = "Other"))
                redis.deliver(request.reply(result).copy(args = listOf("cage", "Player", "Флуд")))
                redis.deliver(request.reply(result).copy(destination = "parkour"))
                scheduler.executeImmediate()
                results.isEmpty() shouldBe true
                redis.deliver(request.reply(result))
                results.isEmpty() shouldBe true
                scheduler.executeImmediate()
                results shouldBe listOf(result)
                network.request(command()) { results += it }
                scheduler.executeImmediate()
                scheduler.advanceMs(PilloryWire.TIMEOUT_MS)
                scheduler.executeImmediate()
                results shouldBe listOf(result, null)
                redis.deliver(redis.packet().reply(result))
                scheduler.executeImmediate()
                results shouldBe listOf(result, null)
            }
        }
    }
})

internal fun InMemoryRedis.deliver(packet: PilloryPacket, source: String = packet.origin) =
    simulateExternalMessage(PilloryWire.CHANNEL, PilloryWire.codec.encode(packet), source)

internal fun InMemoryRedis.packet() = PilloryWire.codec.decode(getPublishedMessages().last().message)

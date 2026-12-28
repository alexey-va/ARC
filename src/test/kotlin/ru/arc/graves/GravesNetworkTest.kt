package ru.arc.graves

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.core.TestTaskScheduler
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.ServerIdentity
import ru.arc.redis.network.RedisRequestTimeoutHandle
import ru.arc.redis.network.RedisRequestTimeoutScheduler
import java.util.UUID
import java.util.concurrent.TimeUnit

class GravesNetworkTest : FreeSpec({
    val playerId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    val graveId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    val otherGraveId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    val noTimeout = RedisRequestTimeoutScheduler { _, _ -> RedisRequestTimeoutHandle {} }

    "publishes only a v1 presence lease and never accepts inventories as server discovery" {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        var now = 10_000L
        GravesNetwork(redis, "spawn", { _, _, _ -> false }, nowMillis = { now }, scheduler = TestTaskScheduler())
            .use { network ->
                network.publishPresence().get(2, TimeUnit.SECONDS)
                val published = redis.getHash(GravesNetworkWire.PRESENCE_HASH).getValue("spawn")
                GravesNetworkWire.snapshotCodec.decode(published).graves.isEmpty() shouldBe true
                redis.saveMap(
                    GravesNetworkWire.PRESENCE_HASH,
                    mapOf(
                        "survival" to """{"serverId":"survival","publishedAtMillis":10000,"sequence":1,"graves":[]}""",
                        "parkour" to """{"serverId":"parkour","publishedAtMillis":10000,"sequence":1,"graves":[{}]}""",
                    ),
                )
                network.refresh().get(2, TimeUnit.SECONDS)
                network.knownServers() shouldBe setOf("spawn", "survival")
                now += 15_001
                network.knownServers() shouldBe emptySet<String>()
            }
    }

    "keeps styled item summaries and falls back for oversized display names" {
        val styled = """{"text":"Зачарованный меч с древним узором","color":"gold","italic":false}"""
        GraveItem.summary(styled, 64) shouldBe GraveItem(styled, 64)
        GraveItem.summary("x".repeat(10_000), Int.MAX_VALUE) shouldBe GraveItem("""{"text":"Предмет"}""", Int.MAX_VALUE)
    }

    "prepares a fresh inbound transfer on the server scheduler and replies with its exact correlation" {
        val scheduler = TestTaskScheduler()
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        var accepted = false
        GravesNetwork(
            redis = redis,
            localServer = "survival",
            acceptTransfer = { actualPlayer, actualGrave, quote ->
                actualPlayer shouldBe playerId
                actualGrave shouldBe graveId
                quote shouldBe 12.5
                accepted = true
                true
            },
            nowMillis = { 20_000L },
            scheduler = scheduler,
            timeoutScheduler = noTimeout,
        ).use {
            val request = travelRequest(createdAtMillis = 20_000L)
            redis.simulateExternalMessage(
                GravesNetworkWire.TRAVEL_CHANNEL,
                GravesNetworkWire.travelCodec.encode(request),
                originServer = "spawn",
            )

            accepted shouldBe false
            scheduler.executeImmediate()
            accepted shouldBe true
            redis.getPublishedMessages() shouldBe emptyList()

            scheduler.executeImmediate()
            val reply = GravesNetworkWire.travelCodec.decode(redis.getPublishedMessages().single().message)
            reply.type shouldBe "PREPARED"
            reply.replyTo shouldBe request.id
            reply.playerId shouldBe request.playerId
            reply.graveId shouldBe request.graveId
            reply.originServer shouldBe "survival"
            reply.targetServer shouldBe "spawn"
            reply.quotedPrice shouldBe request.quotedPrice
            reply.createdAtMillis shouldBe request.createdAtMillis
        }
    }

    "administrator visits use their own acknowledgement and never admit a paid player request" {
        val source = InMemoryRedis(ServerIdentity { "spawn" })
        val target = InMemoryRedis(ServerIdentity { "survival" })
        val scheduler = TestTaskScheduler()
        var received: Pair<UUID, UUID>? = null
        var personalCalls = 0
        GravesNetwork(source, "spawn", { _, _, _ -> false }, { 25_000L }, scheduler, noTimeout).use { from ->
            GravesNetwork(target, "survival", { _, _, _ -> personalCalls++; false }, { 25_000L }, scheduler, noTimeout,
                acceptAdminTransfer = { who, grave -> received = who to grave; true }).use {
                from.prepare(playerId, graveId, "survival", 100.0, adminVisit = true).get() shouldBe false
                val result = from.prepare(playerId, graveId, "survival", 0.0, adminVisit = true)
                repeat(2) { scheduler.executeImmediate() }
                val request = source.getPublishedMessages().single().message
                val sent = GravesNetworkWire.travelCodec.decode(request)
                sent.type shouldBe "ADMIN_PREPARE"
                sent.quotedPrice shouldBe 0.0
                val channel = GravesNetworkWire.TRAVEL_CHANNEL
                source.simulateExternalMessage(channel, GravesNetworkWire.travelCodec.encode(sent.reply()), originServer = "survival")
                scheduler.executeImmediate()
                result.isDone shouldBe false
                target.simulateExternalMessage(channel, request, originServer = "spawn")
                repeat(2) { scheduler.executeImmediate() }
                received shouldBe (playerId to graveId)
                personalCalls shouldBe 0
                val reply = target.getPublishedMessages().single().message
                GravesNetworkWire.travelCodec.decode(reply).type shouldBe "ADMIN_PREPARED"
                source.simulateExternalMessage(channel, reply, originServer = "survival")
                scheduler.executeImmediate()
                result.get(2, TimeUnit.SECONDS) shouldBe true
            }
        }
    }

    "admin requests with a price, the wrong server or expired correlation fail closed" {
        val request = travelRequest(1_000L).copy(type = "ADMIN_PREPARE", quotedPrice = 0.0)
        runCatching { GravesNetworkWire.travelCodec.encode(request.copy(quotedPrice = 1.0)) }.isFailure shouldBe true
        GravesNetworkWire.isValidInboundRequest(request, "parkour", "survival", 1_000L) shouldBe false
        GravesNetworkWire.isValidInboundRequest(request, "spawn", "survival", 11_001L) shouldBe false
        val personal = request.copy(type = "PREPARE")
        GravesNetworkWire.isExactReply(personal, request.reply().copy(type = "ADMIN_PREPARED"),
            "survival", 1_001L, 10_000L) shouldBe false
    }

    "rejects expired inbound preparation and ignores replies with mismatched grave identity" {
        val scheduler = TestTaskScheduler()
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        var accepted = false
        GravesNetwork(
            redis = redis,
            localServer = "survival",
            acceptTransfer = { _, _, _ -> accepted = true; true },
            nowMillis = { 40_001L },
            scheduler = scheduler,
            timeoutScheduler = noTimeout,
        ).use {
            redis.simulateExternalMessage(
                GravesNetworkWire.TRAVEL_CHANNEL,
                GravesNetworkWire.travelCodec.encode(travelRequest(createdAtMillis = 30_000L)),
                originServer = "spawn",
            )
            scheduler.executeImmediate()
            accepted shouldBe false
            scheduler.executeImmediate()
            redis.getPublishedMessages() shouldBe emptyList()
        }

        val sourceScheduler = TestTaskScheduler()
        val sourceRedis = InMemoryRedis(ServerIdentity { "spawn" })
        GravesNetwork(
            redis = sourceRedis,
            localServer = "spawn",
            acceptTransfer = { _, _, _ -> false },
            nowMillis = { 50_000L },
            scheduler = sourceScheduler,
            timeoutScheduler = noTimeout,
        ).use {
            val prepared = it.prepare(playerId, graveId, "survival", 12.5)
            sourceScheduler.executeImmediate()
            sourceScheduler.executeImmediate()
            val request = GravesNetworkWire.travelCodec.decode(sourceRedis.getPublishedMessages().single().message)

            sourceRedis.simulateExternalMessage(
                GravesNetworkWire.TRAVEL_CHANNEL,
                GravesNetworkWire.travelCodec.encode(
                    request.reply(
                        playerId = playerId.toString(),
                        graveId = otherGraveId.toString(),
                    ),
                ),
                originServer = "survival",
            )
            prepared.isDone shouldBe false

            sourceRedis.simulateExternalMessage(
                GravesNetworkWire.TRAVEL_CHANNEL,
                GravesNetworkWire.travelCodec.encode(request.reply()),
                originServer = "survival",
            )
            sourceScheduler.executeImmediate()
            prepared.get(2, TimeUnit.SECONDS) shouldBe true
        }
    }

    "rejects expired and malformed wire messages" {
        val request = travelRequest(createdAtMillis = 1L)
        GravesNetworkWire.isValidInboundRequest(request, "spawn", "survival", 10_002L) shouldBe false
        runCatching { GravesNetworkWire.travelCodec.decode("""{"id":"bad"}""") }.isFailure shouldBe true
        runCatching {
            GravesNetworkWire.travelCodec.encode(request.copy(quotedPrice = Double.NaN))
        }.isFailure shouldBe true
    }
})

private fun travelRequest(createdAtMillis: Long) = GraveTravelMessage(
    id = UUID.randomUUID().toString(),
    type = "PREPARE",
    originServer = "spawn",
    targetServer = "survival",
    playerId = "11111111-1111-4111-8111-111111111111",
    graveId = "22222222-2222-4222-8222-222222222222",
    quotedPrice = 12.5,
    createdAtMillis = createdAtMillis,
)

private fun GraveTravelMessage.reply(
    playerId: String = this.playerId,
    graveId: String = this.graveId,
) = copy(
    id = UUID.randomUUID().toString(),
    replyTo = this.id,
    type = "PREPARED",
    originServer = targetServer,
    targetServer = originServer,
    playerId = playerId,
    graveId = graveId,
)

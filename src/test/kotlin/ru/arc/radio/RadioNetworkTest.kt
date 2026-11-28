package ru.arc.radio

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.RedisOperations
import ru.arc.redis.ServerIdentity
import java.nio.ByteBuffer
import java.util.Base64
import java.util.UUID

class RadioNetworkTest : FreeSpec({
    val servers = setOf("spawn", "survival", "parkour")
    val channel = RadioNetwork.CHANNEL

    fun batch(target: String? = null, firstFrame: Long = 0, frames: List<ByteArray> = listOf(byteArrayOf(42))) =
        RadioBatch(UUID.randomUUID(), target, "Night_Radio-1", firstFrame, 100, frames)

    "delivers broadcast audio and local terminal packets only from named remote backends" {
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        val received = mutableListOf<Pair<String, RadioBatch>>()
        val frames = List(5) { index -> ByteArray(1_275) { (it + index).toByte() } }
        val audio = batch(frames = frames).copy(track = "a".repeat(64))
        val stop = audio.copy(target = "survival", firstFrame = 5, frames = emptyList())
        RadioNetwork(redis, "survival", servers, { origin, message -> received += origin to message }, { throw it }).use {
            it.publish(audio) shouldBe true
            redis.simulateExternalMessage(channel, RadioBatchCodec.encode(audio), "unknown")
            redis.simulateExternalMessage(channel, RadioBatchCodec.encode(stop.copy(target = "parkour")), "spawn")
            redis.simulateExternalMessage(channel, RadioBatchCodec.encode(stop.copy(target = "unknown")), "spawn")
            redis.simulateExternalMessage(channel, redis.getPublishedMessages().single().message, "spawn")
            redis.simulateExternalMessage(channel, RadioBatchCodec.encode(stop), "spawn")
        }

        received.map { it.first } shouldBe listOf("spawn", "spawn")
        val decodedAudio = received.first().second
        decodedAudio.copy(frames = frames) shouldBe audio
        decodedAudio.frames.map(ByteArray::toList) shouldBe frames.map(ByteArray::toList)
        received.last().second shouldBe stop
        redis.listenerCount(channel) shouldBe 0
    }

    "rejects malformed, truncated and oversized payloads before delivery" {
        val redis = InMemoryRedis()
        val received = mutableListOf<RadioBatch>()
        val audio = batch()
        val wire = RadioBatchCodec.encode(audio)
        val bytes = Base64.getDecoder().decode(wire)
        val packetHeader = bytes.size - Short.SIZE_BYTES - audio.frames.single().size
        val oversizedPacket = (bytes + ByteArray(1_275)).also { ByteBuffer.wrap(it).putShort(packetHeader, 1_276) }
        val malformed = listOf(
            bytes.copyOf(bytes.size - 1),
            bytes + byteArrayOf(0),
            bytes.copyOf().also { it[0] = 2 },
            bytes.copyOf().also { it[packetHeader - 1] = 6 },
            oversizedPacket,
            bytes.copyOf().also { ByteBuffer.wrap(it).putLong(1 + 2 * Long.SIZE_BYTES, -1) },
        ).map(Base64.getEncoder()::encodeToString) + listOf(wire.dropLast(1), "A".repeat(9_000), "!!!!")

        RadioNetwork(redis, "survival", servers, { _, message -> received += message }, { throw it }).use {
            malformed.forEach { redis.simulateExternalMessage(channel, it, "spawn") }
            received.isEmpty() shouldBe true
            redis.simulateExternalMessage(channel, wire, "spawn")
            received.single().id shouldBe audio.id
        }
    }

    "caps pending audio and reserves one stop until exact local echoes arrive" {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val queued = mutableListOf<String>()
        val withoutEcho = object : RedisOperations by redis {
            override fun publish(channel: String, message: String) {
                channel shouldBe RadioNetwork.CHANNEL
                queued += message
            }
        }
        val first = batch(target = "survival")
        val stop = first.copy(firstFrame = 3, frames = emptyList())
        RadioNetwork(withoutEcho, "spawn", servers - "spawn", { _, _ -> error("unexpected radio delivery") }, { throw it }).use {
            it.publish(first) shouldBe true
            it.publish(first) shouldBe false
            it.publish(first.copy(firstFrame = 1)) shouldBe true
            it.publish(first.copy(firstFrame = 2)) shouldBe true
            it.publish(first.copy(firstFrame = 3)) shouldBe false
            it.publish(stop.copy(firstFrame = 0)) shouldBe false
            it.publish(stop) shouldBe true
            it.publish(stop.copy(id = UUID.randomUUID())) shouldBe false
            queued.size shouldBe 4

            redis.simulateExternalMessage(channel, queued.first(), "parkour")
            redis.simulateExternalMessage(channel, RadioBatchCodec.encode(first.copy(sentAt = 99)), "spawn")
            it.publish(first.copy(firstFrame = 3)) shouldBe false
            redis.simulateExternalMessage(channel, queued.first(), "spawn")
            it.publish(first.copy(firstFrame = 3)) shouldBe true
            it.publish(stop.copy(id = UUID.randomUUID())) shouldBe false
            redis.simulateExternalMessage(channel, queued[3], "spawn")
            it.publish(stop.copy(id = UUID.randomUUID())) shouldBe true
        }
        queued.size shouldBe 6
    }

    "rejects invalid publication and releases a permit when Redis rejects synchronously" {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val failures = mutableListOf<Throwable>()
        val transportFailure = IllegalStateException("simulated Redis failure")
        val audio = batch(target = "survival")
        var reject = true
        val transport = object : RedisOperations by redis {
            override fun publish(channel: String, message: String) {
                if (reject) throw transportFailure
                redis.publish(channel, message)
            }
        }
        RadioNetwork(transport, "spawn", servers, { _, _ -> error("unexpected radio delivery") }, { failures += it }).use {
            it.publish(audio.copy(target = "unknown")) shouldBe false
            it.publish(audio.copy(track = "../outside")) shouldBe false
            it.publish(audio.copy(firstFrame = Long.MAX_VALUE)) shouldBe false
            it.publish(audio) shouldBe false
            failures.size shouldBe 4
            failures.last() shouldBe transportFailure
            redis.getPublishedMessages().size shouldBe 0

            reject = false
            it.publish(audio) shouldBe true
            redis.getPublishedMessages().size shouldBe 1
            it.close()
            it.publish(audio) shouldBe false
        }
    }
})

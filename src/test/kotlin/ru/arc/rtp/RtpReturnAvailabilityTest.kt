package ru.arc.rtp

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.core.TestTaskScheduler
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.ServerIdentity
import ru.arc.redis.network.RedisRequestTimeoutHandle
import ru.arc.redis.network.RedisRequestTimeoutScheduler
import java.util.UUID
import java.util.concurrent.TimeUnit

class RtpReturnAvailabilityTest : FreeSpec({
    val player = UUID.randomUUID()
    val worlds = mapOf("vanilla" to "vanilla", "mining" to "mining")

    "Spawn asks Survival for a completed visit to this world, including after a reset" {
        val spawn = InMemoryRedis(ServerIdentity { "spawn" })
        val survival = InMemoryRedis(ServerIdentity { "survival" })
        val ui = TestTaskScheduler()
        val owner = TestTaskScheduler()
        val timers = VisitTimers()
        val visited = mutableSetOf<String>()
        val state = { id: UUID, world: String ->
            id shouldBe player
            PlayerRtpState(visited.isNotEmpty(), world in visited)
        }
        RtpReturnNetwork(survival, "survival", worlds, state, { 4000L }, owner, timers).use { local ->
            RtpReturnNetwork(spawn, "spawn", worlds, { _, _ -> error("Do not read spawn's registry") },
                { 4000L }, ui, timers).use { remote ->
                fun roundTrip(world: String): Boolean {
                    val result = remote.checkVisit(player, world, world)
                    ui.executeImmediate()
                    survival.simulateExternalMessage(RtpReturnNetwork.CHANNEL, spawn.getPublishedMessages().last().message, "spawn")
                    owner.executeImmediate()
                    spawn.simulateExternalMessage(RtpReturnNetwork.CHANNEL, survival.getPublishedMessages().last().message, "survival")
                    return result.get(1, TimeUnit.SECONDS)
                }
                roundTrip("vanilla") shouldBe false
                visited.add("vanilla")
                roundTrip("vanilla") shouldBe true
                roundTrip("mining") shouldBe false
                local.checkVisit(player, "vanilla", "vanilla").join() shouldBe true
                visited.clear()
                roundTrip("vanilla") shouldBe false
                remote.checkVisit(player, "survival", "world_iris_survival").join() shouldBe false
                remote.checkVisit(player, "mining", "vanilla").join() shouldBe false
                spawn.getPublishedMessages().size shouldBe 4
            }
        }
    }

    "a mismatched player, world, transport, expired reply, timeout or closed menu cannot enable return" {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val ui = TestTaskScheduler()
        val timers = VisitTimers()
        var now = 4000L
        val remote = RtpReturnNetwork(redis, "spawn", worlds, { _, _ -> null }, { now }, ui, timers)
        val pending = remote.checkVisit(player, "vanilla", "vanilla")
        ui.executeImmediate()
        val query = RtpReturnNetwork.codec.decode(redis.getPublishedMessages().single().message)
        fun reply() = query.copy(id = UUID.randomUUID().toString(), replyTo = query.id, target = "spawn",
            origin = "survival", visited = true)
        fun reject(message: RtpVisitMessage, origin: String = "survival") {
            redis.simulateExternalMessage(RtpReturnNetwork.CHANNEL, RtpReturnNetwork.codec.encode(message), origin)
            pending.isDone shouldBe false
        }
        reject(reply(), "parkour")
        reject(reply().copy(player = UUID.randomUUID().toString()))
        reject(reply().copy(world = "mining", selector = "mining"))
        reject(reply().copy(target = "parkour"))
        now += 1_201L
        reject(reply())
        timers.fire()
        pending.join() shouldBe false
        val waiting = remote.checkVisit(player, "vanilla", "vanilla")
        ui.executeImmediate()
        val queued = remote.checkVisit(player, "mining", "mining")
        remote.close()
        waiting.join() shouldBe false
        queued.join() shouldBe false
        remote.checkVisit(player, "vanilla", "vanilla").join() shouldBe false
        shouldThrow<IllegalArgumentException> { RtpReturnNetwork.codec.encode(query.copy(visited = true)) }
    }
})

private class VisitTimers : RedisRequestTimeoutScheduler {
    private val callbacks = mutableListOf<() -> Unit>()
    override fun schedule(delayMillis: Long, action: () -> Unit): RedisRequestTimeoutHandle {
        callbacks += action
        return RedisRequestTimeoutHandle { callbacks.remove(action) }
    }
    fun fire() = callbacks.toList().forEach { it() }
}

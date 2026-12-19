package ru.arc.hooks.cmi

import com.google.gson.Gson
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import ru.arc.redis.InMemoryRedis
import java.util.UUID

class IgnoreMirrorTest : StringSpec({
    val gson = Gson()
    val hash = "arc.player_ignores"
    val owner = UUID.randomUUID()
    val other = UUID.randomUUID()
    val selected = mapOf(other to IgnoreOptions(tab = true, world = true))

    "rapid edits survive the shutdown flush and an explicit empty reset wins over native CMI" {
        val redis = InMemoryRedis()
        val first = IgnoreMirror(redis, gson)
        first.current(owner) shouldBe null
        first.changed(owner, mapOf(other to IgnoreOptions.FULL))
        first.changed(owner, selected)
        first.closeOnWorker()
        val second = IgnoreMirror(redis, gson)
        second.current(owner) shouldBe selected
        second.changed(owner, emptyMap())
        second.closeOnWorker()
        val last = IgnoreMirror(redis, gson)
        last.current(owner) shouldBe emptyMap()
        last.closeOnWorker()
        redis.listenerCount("arc.player_ignores_update") shouldBe 0
    }

    "a notification missed while disconnected is recovered without publishing a synthetic edit" {
        val redis = InMemoryRedis()
        fun stored(version: Long, choices: IgnoreRules) {
            redis.setHash(hash, mapOf(owner.toString() to gson.toJson(IgnoreRecord(owner.toString(), version, choices))))
        }
        stored(1, selected)
        val node = IgnoreMirror(redis, gson)
        stored(2, emptyMap())
        node.refresh(listOf(owner))
        node.closeOnWorker()
        node.current(owner) shouldBe emptyMap()
        redis.getPublishedMessages() shouldBe emptyList()
    }

    "a delayed writer cannot replace a newer persisted reset even if pubsub was unavailable" {
        val redis = InMemoryRedis()
        val node = IgnoreMirror(redis, gson)
        val reset = gson.toJson(IgnoreRecord(owner.toString(), System.currentTimeMillis() + 60_000, emptyMap()))
        redis.setHash(hash, mapOf(owner.toString() to reset))
        node.changed(owner, selected)
        node.closeOnWorker()
        redis.getHash(hash)[owner.toString()] shouldBe reset
        node.current(owner) shouldBe emptyMap()
        redis.getPublishedMessages() shouldBe emptyList()
    }
})

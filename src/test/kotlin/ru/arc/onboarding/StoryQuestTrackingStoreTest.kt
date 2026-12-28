package ru.arc.onboarding

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.redis.InMemoryRedis
import java.util.UUID

class StoryQuestTrackingStoreTest : FreeSpec({
    "selection survives a new store and explicitly clearing it differs from never choosing" {
        val redis = InMemoryRedis()
        val id = UUID.randomUUID()
        val store = StoryQuestTrackingStore(redis)
        store.load(id).join() shouldBe StoryTracking(null, null)
        val tracking = StoryTracking("adventure", StoryGuidance.start("adventure", 0, 1000L))
        store.save(id, tracking).join()
        StoryQuestTrackingStore(redis).load(id).join() shouldBe tracking
        store.save(id, StoryTracking("", null)).join()
        StoryQuestTrackingStore(redis).load(id).join() shouldBe StoryTracking("", null)
        redis.getHash(OptionalQuestStore.HASH_KEY) shouldBe emptyMap()
    }

    "unknown persisted selections fail visibly without overwriting them or any quest progress" {
        val redis = InMemoryRedis()
        val id = UUID.randomUUID()
        redis.setHash(StoryQuestTrackingStore.KEY, mapOf(id.toString() to "foreign_story"))
        val store = StoryQuestTrackingStore(redis)
        runCatching { store.load(id).join() }.isFailure shouldBe true
        runCatching { store.save(id, StoryTracking("foreign_story", null)).join() }.isFailure shouldBe true
        redis.getHash(StoryQuestTrackingStore.KEY)[id.toString()] shouldBe "foreign_story"
    }

    "three idle minutes expire across reconnects and a milestone extends only a visible guide" {
        val id = UUID.randomUUID()
        val redis = InMemoryRedis()
        val store = StoryQuestTrackingStore(redis)
        val start = StoryGuidance.start("first_home", 0, 1_000L)
        start.untilMillis shouldBe 181_000L
        start.advance(0, 160_000L) shouldBe start
        start.advance(1, start.untilMillis) shouldBe start
        store.save(id, StoryTracking("first_home", start)).join()
        val prior = StoryQuestTrackingStore(redis).load(id).join()
        prior.effective(180_999L) shouldBe "first_home"
        prior.effective(181_000L) shouldBe ""
        val progress = start.advance(1, 180_999L)
        progress.untilMillis shouldBe 360_999L
        progress.advance(0, 210_000L) shouldBe progress
        store.advance(id, start, progress).join() shouldBe true
        val restored = StoryQuestTrackingStore(redis).load(id).join()
        restored.effective(181_000L) shouldBe "first_home"
        restored.effective(360_999L) shouldBe ""
        val resumed = StoryGuidance.start("first_home", 1, 480_000L)
        store.save(id, StoryTracking("first_home", resumed)).join()
        store.load(id).join().effective(480_000L) shouldBe "first_home"
    }

    "a delayed milestone cannot override a manual hide, server switch or different quest" {
        val redis = InMemoryRedis()
        val id = UUID.randomUUID()
        val spawn = StoryQuestTrackingStore(redis)
        val survival = StoryQuestTrackingStore(redis)
        val start = StoryGuidance.start("first_home", 0, 1_000L)
        val progress = start.advance(1, 3_000L)
        spawn.save(id, StoryTracking("first_home", start)).join()
        survival.save(id, StoryTracking("", null)).join()
        spawn.advance(id, start, progress).join() shouldBe false
        spawn.load(id).join().effective(4_000L) shouldBe ""
        val farm = StoryTracking("farm", StoryGuidance.start("farm", 0, 8_000L))
        survival.save(id, farm).join()
        spawn.advance(id, start, progress).join() shouldBe false
        spawn.load(id).join() shouldBe farm
    }

    "old selections acquire one deadline without rewriting the legacy field" {
        val redis = InMemoryRedis()
        val id = UUID.randomUUID()
        redis.setHash(StoryQuestTrackingStore.KEY, mapOf(id.toString() to "casino"))
        val store = StoryQuestTrackingStore(redis)
        store.load(id).join() shouldBe StoryTracking("casino", null)
        val next = StoryGuidance.start("casino", 20, 1_000L)
        store.advance(id, null, next).join() shouldBe true
        store.advance(id, null, next.copy(untilMillis = 200_000L)).join() shouldBe false
        store.load(id).join() shouldBe StoryTracking("casino", next)
        redis.getHash(StoryQuestTrackingStore.KEY)[id.toString()] shouldBe "casino"
    }

    "a mixed-version write cannot inherit a different deadline or loop on an existing field" {
        val redis = InMemoryRedis()
        val id = UUID.randomUUID()
        val store = StoryQuestTrackingStore(redis)
        for (companion in listOf("", "casino:10:180000")) {
            val fields = mapOf(id.toString() to "farm", "$id:guidance" to companion)
            redis.setHash(StoryQuestTrackingStore.KEY, fields)
            store.load(id).join() shouldBe StoryTracking("", null)
            redis.getHash(StoryQuestTrackingStore.KEY) shouldBe fields
        }
        val fresh = StoryTracking("farm", StoryGuidance.start("farm", 1, 200_000L))
        store.save(id, fresh).join()
        store.load(id).join() shouldBe fresh
    }

    "no implicit tracking when an acceptance was dismissed before selection was saved" {
        StoryTracking(null, null).effective(0L) shouldBe null
        StoryTracking("", null).effective(0L) shouldBe ""
        StoryTracking("adventure", null).effective(0L) shouldBe "adventure"
    }
})

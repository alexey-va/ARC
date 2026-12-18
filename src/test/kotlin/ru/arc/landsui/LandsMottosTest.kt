package ru.arc.landsui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.RedisOperations
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class LandsMottosTest : FreeSpec({
    "a saved motto is visible on the writing server and follows the land across servers" {
        val redis = InMemoryRedis()
        val spawn = LandsMottos(redis)
        val survival = LandsMottos(redis)

        spawn.get(LAND) shouldBe null
        spawn.save(LAND, null, "Город у реки").result() shouldBe LandsUiChangeResult.APPLIED
        spawn.save(OTHER_LAND, null, "Лес и горы").result() shouldBe LandsUiChangeResult.APPLIED
        spawn.get(LAND) shouldBe "Город у реки"
        survival.refresh().result()
        survival.get(LAND) shouldBe "Город у реки"

        survival.save(LAND, "Город у реки", null).result() shouldBe LandsUiChangeResult.APPLIED
        survival.get(LAND) shouldBe null
        spawn.refresh().result()
        spawn.get(LAND) shouldBe null
        spawn.get(OTHER_LAND) shouldBe "Лес и горы"
    }

    "concurrent edits with the same previous motto preserve the winner on both servers" {
        val redis = InMemoryRedis()
        val spawn = LandsMottos(redis)
        val survival = LandsMottos(redis)
        spawn.save(LAND, null, "Первый девиз").result() shouldBe LandsUiChangeResult.APPLIED
        survival.refresh().result()

        val first = spawn.save(LAND, "Первый девиз", "Свет в горах")
        val second = survival.save(LAND, "Первый девиз", "Вместе у реки")
        setOf(first.result(), second.result()) shouldBe setOf(LandsUiChangeResult.APPLIED, LandsUiChangeResult.STALE)
        val winner = if (first.result() == LandsUiChangeResult.APPLIED) "Свет в горах" else "Вместе у реки"
        spawn.get(LAND) shouldBe winner
        survival.get(LAND) shouldBe winner
    }

    "reading the winner of a conflict preserves an unrelated edit made during the read" {
        val redis = InMemoryRedis()
        val delayed = CompletableFuture<List<String?>>()
        val controlled = object : RedisOperations by redis {
            override fun loadMapEntries(key: String, vararg mapKeys: String) = delayed
        }
        val store = LandsMottos(controlled)
        LandsMottos(redis).save(LAND, null, "У тихой реки").result() shouldBe LandsUiChangeResult.APPLIED
        val conflict = store.save(LAND, null, "У озера")
        conflict.isDone shouldBe false
        store.save(OTHER_LAND, null, "В горах").result() shouldBe LandsUiChangeResult.APPLIED
        delayed.complete(listOf("У тихой реки"))
        conflict.result() shouldBe LandsUiChangeResult.STALE
        store.get(LAND) shouldBe "У тихой реки"
        store.get(OTHER_LAND) shouldBe "В горах"
    }

    "a failed conflict read does not claim that a newer motto is available" {
        val redis = InMemoryRedis()
        val controlled = object : RedisOperations by redis {
            override fun loadMapEntries(key: String, vararg mapKeys: String) =
                CompletableFuture.failedFuture<List<String?>>(IllegalStateException("unavailable"))
        }
        val store = LandsMottos(controlled)
        store.save(LAND, null, "На ветру").result() shouldBe LandsUiChangeResult.APPLIED
        store.save(LAND, null, "У озера").result() shouldBe LandsUiChangeResult.REJECTED
        store.get(LAND) shouldBe "На ветру"
    }

    "a delayed refresh cannot undo an acknowledged edit" {
        val redis = InMemoryRedis()
        val delayed = CompletableFuture<Map<String, String>>()
        val controlled = object : RedisOperations by redis {
            override fun loadMap(key: String) = delayed
        }
        val store = LandsMottos(controlled)
        store.save(LAND, null, "Старый девиз").result() shouldBe LandsUiChangeResult.APPLIED
        val refresh = store.refresh()
        refresh.isDone shouldBe false

        store.save(LAND, "Старый девиз", "Новый девиз").result() shouldBe LandsUiChangeResult.APPLIED
        delayed.complete(mapOf(LAND to "Старый девиз"))
        refresh.result()
        store.get(LAND) shouldBe "Новый девиз"
    }

    "invalid edits and Redis failures preserve the last confirmed motto" {
        val redis = InMemoryRedis()
        val store = LandsMottos(redis)
        store.save(LAND, null, "Девиз поселения").result() shouldBe LandsUiChangeResult.APPLIED
        store.save(LAND, "Девиз поселения", "Две\nстроки").result() shouldBe LandsUiChangeResult.INVALID
        store.save("unsafe key", null, "Девиз").result() shouldBe LandsUiChangeResult.INVALID
        redis.failOnLoad = true
        store.refresh().result()
        redis.failOnSave = true
        store.save(LAND, "Девиз поселения", null).result() shouldBe LandsUiChangeResult.REJECTED
        store.get(LAND) shouldBe "Девиз поселения"
        redis.saveOperations.size shouldBe 1
        LandsMottos(null).save(LAND, null, "Девиз").result() shouldBe LandsUiChangeResult.REJECTED
    }
}) {
    private companion object {
        const val LAND = "01ARZ3NDEKTSV4RRFFQ69G5FAV"
        const val OTHER_LAND = "01ARZ3NDEKTSV4RRFFQ69G5FAW"
        fun <T> CompletableFuture<T>.result(): T = get(4, TimeUnit.SECONDS)
    }
}

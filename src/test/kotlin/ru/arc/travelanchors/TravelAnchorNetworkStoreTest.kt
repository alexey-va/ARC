package ru.arc.travelanchors

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.ServerIdentity
import ru.arc.util.Common
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class TravelAnchorNetworkStoreTest : FunSpec({
    test("network snapshots are stored by server") {
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        val store = TravelAnchorNetworkStore(redis, "survival", Runnable::run, {}, { _, _ -> })
        val snapshot = TravelAnchorNetworkSnapshot(
            server = "survival",
            anchors = listOf(TravelAnchorNetworkEntry("survival", "world", 1, 64, 2, "GrocerMC", "Дом", true)),
        )

        store.publish(snapshot).get(2, TimeUnit.SECONDS)

        val stored = redis.getHash(TravelAnchorNetworkStore.ANCHORS_HASH).getValue("survival")
        Common.gson.fromJson(stored, TravelAnchorNetworkSnapshot::class.java) shouldBe snapshot
    }

    test("shared anchor snapshots are accepted without an owner") {
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        val store = TravelAnchorNetworkStore(redis, "survival", Runnable::run, {}, { _, _ -> })
        val snapshot = TravelAnchorNetworkSnapshot(
            server = "survival",
            anchors = listOf(TravelAnchorNetworkEntry("survival", "world", 4, 70, 9, "", "Общий", false, true)),
        )

        store.publish(snapshot).get(2, TimeUnit.SECONDS)

        Common.gson.fromJson(
            redis.getHash(TravelAnchorNetworkStore.ANCHORS_HASH).getValue("survival"),
            TravelAnchorNetworkSnapshot::class.java,
        ) shouldBe snapshot
    }

    test("legacy snapshots without shared are loaded as personal anchors") {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        redis.setHash(
            TravelAnchorNetworkStore.ANCHORS_HASH,
            mapOf(
                "survival" to """{"server":"survival","anchors":[{"server":"survival","world":"world","x":1,"y":64,"z":2,"owner":"GrocerMC","name":"Дом","public":true}]}""",
            ),
        )
        val loaded = CompletableFuture<TravelAnchorNetworkSnapshot>()
        val store = TravelAnchorNetworkStore(redis, "spawn", Runnable::run, loaded::complete, { _, _ -> })

        store.start()

        loaded.get(2, TimeUnit.SECONDS) shouldBe TravelAnchorNetworkSnapshot(
            server = "survival",
            anchors = listOf(TravelAnchorNetworkEntry("survival", "world", 1, 64, 2, "GrocerMC", "Дом", true, false)),
        )
    }

    val invited = TravelAnchorNetworkEntry("spawn", "world", 1, 64, 2, "GrocerMC", "Дом", guests = setOf("friend"))
    val second = invited.copy(x = 3, guests = null)
    val catalog = TravelAnchorNetworkSnapshot("spawn", listOf(invited, second))

    test("one-anchor guests survive bootstrap without changing the strict legacy catalog or owner access") {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val writer = TravelAnchorNetworkStore(redis, "spawn", Runnable::run, {}, { _, _ -> })
        writer.publish(catalog).get(2, TimeUnit.SECONDS)

        redis.getHash(TravelAnchorNetworkStore.ANCHORS_HASH).getValue("spawn") shouldBe
            Common.gson.toJson(catalog.copy(anchors = listOf(invited.copy(guests = null), second)))
        redis.getHash(TravelAnchorNetworkStore.ACCESS_HASH).isEmpty() shouldBe true
        val loaded = CompletableFuture<TravelAnchorNetworkSnapshot>()
        val reader = TravelAnchorNetworkStore(redis, "parkour", Runnable::run, loaded::complete, { _, _ -> })
        reader.start()
        loaded.get(2, TimeUnit.SECONDS) shouldBe catalog
        reader.allowsGuest(invited, "Friend").get(2, TimeUnit.SECONDS) shouldBe true
        reader.allowsGuest(second, "Friend").get(2, TimeUnit.SECONDS) shouldBe false
        reader.allowsGuest(invited, "Other").get(2, TimeUnit.SECONDS) shouldBe false
    }

    test("a later revocation wins over a pending grant and invalidates a previously opened route") {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val applied = LinkedBlockingQueue<Runnable>()
        val loaded = mutableListOf<TravelAnchorNetworkSnapshot>()
        val store = TravelAnchorNetworkStore(redis, "spawn", applied::add, loaded::add, { _, _ -> })
        val revoked = catalog.copy(anchors = listOf(invited.copy(guests = null), second))
        val granting = store.publish(catalog)
        val revoking = store.publish(revoked)
        granting.get(2, TimeUnit.SECONDS)
        revoking.get(2, TimeUnit.SECONDS)
        redis.getPublishedMessages().size shouldBe 2
        store.allowsGuest(invited, "Friend").get(2, TimeUnit.SECONDS) shouldBe false
        val callbacks = List(2) { checkNotNull(applied.poll(2, TimeUnit.SECONDS)) }
        callbacks.asReversed().forEach(Runnable::run)
        loaded shouldBe listOf(revoked)
    }

    test("malformed guests and stale owner cannot grant entry or hide the legacy catalog") {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val writer = TravelAnchorNetworkStore(redis, "spawn", Runnable::run, {}, { _, _ -> })
        writer.publish(catalog).get(2, TimeUnit.SECONDS)
        val legacy = catalog.copy(anchors = listOf(invited.copy(guests = null), second))
        listOf(invited.copy(owner = "Other"), invited.copy(guests = setOf("friend", "bad name"))).forEach { entry ->
            redis.setHash(TravelAnchorNetworkStore.GUESTS_HASH, mapOf("spawn" to Common.gson.toJson(
                catalog.copy(anchors = listOf(entry)),
            )))
            val loaded = CompletableFuture<TravelAnchorNetworkSnapshot>()
            val reader = TravelAnchorNetworkStore(redis, "parkour", Runnable::run, loaded::complete, { _, _ -> })
            reader.start()
            loaded.get(2, TimeUnit.SECONDS) shouldBe legacy
            reader.allowsGuest(invited, "Friend").get(2, TimeUnit.SECONDS) shouldBe false
        }
        redis.failOnLoad = true
        writer.allowsGuest(invited, "Friend").get(2, TimeUnit.SECONDS) shouldBe false
    }

    test("guest publication checks names, scope and both input limits and recovers on a valid update") {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val store = TravelAnchorNetworkStore(redis, "spawn", Runnable::run, {}, { _, _ -> })
        val limit = (100..355).mapTo(linkedSetOf(), Int::toString)
        listOf(
            invited.copy(guests = setOf("bad name")),
            invited.copy(owner = "", shared = true),
            invited.copy(guests = limit + "356"),
            invited.copy(guests = limit - "100" + "longer"),
        ).forEach { invalid ->
            shouldThrow<ExecutionException> {
                store.publish(catalog.copy(anchors = listOf(invalid))).get(2, TimeUnit.SECONDS)
            }.cause.shouldBeInstanceOf<IllegalArgumentException>()
        }
        val valid = invited.copy(guests = limit)
        store.publish(catalog.copy(anchors = listOf(valid))).get(2, TimeUnit.SECONDS)
        store.allowsGuest(valid, "355").get(2, TimeUnit.SECONDS) shouldBe true
    }

    test("migration seeds missing owners once and never restores revoked network guests after restart") {
        val redis = InMemoryRedis(ServerIdentity { "spawn" })
        val writer = TravelAnchorNetworkStore(redis, "spawn", Runnable::run, {}, { _, _ -> })
        writer.seedAccess("Owner", setOf("Friend")).get(2, TimeUnit.SECONDS) shouldBe setOf("friend")
        writer.allowsNetworkGuest("Owner", "Friend").get(2, TimeUnit.SECONDS) shouldBe true
        writer.setPortalsEnabled("Owner", false).get(2, TimeUnit.SECONDS)
        writer.replaceAccess("Owner", emptySet()).get(2, TimeUnit.SECONDS)
        writer.close()
        val before = redis.getHash(TravelAnchorNetworkStore.ACCESS_HASH)
        val events = redis.getPublishedMessages().size
        var members: Set<String>? = null
        var portals = true
        val reader = TravelAnchorNetworkStore(redis, "spawn", Runnable::run, {},
            { _, players -> members = players }, { _, enabled -> portals = enabled })
        reader.seedAccess("Owner", setOf("Friend")).get(2, TimeUnit.SECONDS) shouldBe emptySet()
        members shouldBe emptySet<String>()
        portals shouldBe false
        redis.getHash(TravelAnchorNetworkStore.ACCESS_HASH) shouldBe before
        redis.getPublishedMessages().size shouldBe events
        reader.allowsNetworkGuest("Owner", "Friend").get(2, TimeUnit.SECONDS) shouldBe false
        redis.failOnLoad = true
        reader.allowsNetworkGuest("Owner", "Friend").get(2, TimeUnit.SECONDS) shouldBe false
    }

    test("public access grants merge instead of overwriting existing players") {
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        redis.setHash(
            TravelAnchorNetworkStore.ACCESS_HASH,
            mapOf("grocermc" to Common.gson.toJson(mapOf("players" to setOf("friend")))),
        )
        val applied = mutableSetOf<String>()
        val store = TravelAnchorNetworkStore(redis, "survival", Runnable::run, {}, { _, players -> applied.addAll(players) })

        val result = store.grantAccess("GrocerMC", "Visitor").get(2, TimeUnit.SECONDS)

        result.shouldContainAll("friend", "visitor")
        applied.shouldContainAll("friend", "visitor")
    }

    test("legacy access snapshots keep portals enabled") {
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        redis.setHash(
            TravelAnchorNetworkStore.ACCESS_HASH,
            mapOf("grocermc" to """{"players":["Friend"]}"""),
        )
        val portalsEnabled = CompletableFuture<Boolean>()
        val store = TravelAnchorNetworkStore(
            redis,
            "survival",
            Runnable::run,
            {},
            { _, _ -> },
            { _, enabled -> portalsEnabled.complete(enabled) },
        )

        store.start()

        portalsEnabled.get(2, TimeUnit.SECONDS) shouldBe true
        store.allowsNetworkGuest("GrocerMC", "friend").get(2, TimeUnit.SECONDS) shouldBe true
    }

    test("portal preference preserves access players") {
        val redis = InMemoryRedis(ServerIdentity { "survival" })
        redis.setHash(
            TravelAnchorNetworkStore.ACCESS_HASH,
            mapOf("grocermc" to Common.gson.toJson(mapOf("players" to setOf("friend")))),
        )
        var appliedPlayers = emptySet<String>()
        var appliedPortalsEnabled = true
        val store = TravelAnchorNetworkStore(
            redis,
            "survival",
            Runnable::run,
            {},
            { _, players -> appliedPlayers = players },
            { _, enabled -> appliedPortalsEnabled = enabled },
        )

        store.setPortalsEnabled("GrocerMC", false).get(2, TimeUnit.SECONDS) shouldBe false
        store.grantAccess("GrocerMC", "visitor").get(2, TimeUnit.SECONDS)
        store.replaceAccess("GrocerMC", setOf("builder")).get(2, TimeUnit.SECONDS)

        appliedPlayers shouldBe setOf("builder")
        appliedPortalsEnabled shouldBe false
        val stored = Common.gson.fromJson(
            redis.getHash(TravelAnchorNetworkStore.ACCESS_HASH).getValue("grocermc"),
            Map::class.java,
        )
        stored["portalsDisabled"] shouldBe true
    }
})

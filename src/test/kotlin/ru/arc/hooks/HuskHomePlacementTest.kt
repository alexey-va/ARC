package ru.arc.hooks

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Area
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.william278.huskhomes.BukkitHuskHomes
import net.william278.huskhomes.api.HuskHomesAPI
import net.william278.huskhomes.event.HomeCreateEvent
import net.william278.huskhomes.event.HomeEditEvent
import net.william278.huskhomes.position.Home
import net.william278.huskhomes.position.Position
import net.william278.huskhomes.position.PositionMeta
import net.william278.huskhomes.user.OnlineUser
import net.william278.huskhomes.user.User
import org.bukkit.Location
import ru.arc.core.TestTaskScheduler
import ru.arc.hooks.lands.LandsHook
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CompletableFuture

class HuskHomePlacementTest : StringSpec({
    "Spawn refuses new homes, overwrites and relocations even for a trusted operator on another map" {
        withHomePlacement {
            player.isOp = true
            trusted += owner.uuid
            every { api.server } returns "spawn"
            val spawn = Position.at(target, "spawn")
            create(spawn).isCancelled shouldBe true
            PlainTextComponentSerializer.plainText().serialize(checkNotNull(player.nextComponentMessage())) shouldBe
                "На спавне нельзя ставить дом. Установите его на сервере выживания."
            val original = home(target, owner)
            val relocated = home(spawn, owner)
            paper.callEvent(HomeEditEvent(relocated, original, actor)).isCancelled shouldBe true
            val renamed = original.copy().apply { meta.name = "renamed" }
            paper.callEvent(HomeEditEvent(renamed, original, actor)).isCancelled shouldBe false
            scheduler.pendingCount() shouldBe 0
        }
    }

    "a Spawn bed cannot save a first home through the direct API, including without a Lands hook" {
        withHomePlacement {
            every { api.server } returns "spawn"
            val spawn = Position.at(target, "spawn")
            every { api.adaptPosition(bed) } returns spawn
            every { api.adaptUser(player) } returns actor
            every { api.createHome(actor, "home", spawn) } returns CompletableFuture()
            trusted += owner.uuid
            hook.createDefaultHome(player, bed) { error("unexpected home save") }
            verify(exactly = 0) { api.createHome(any(), any(), any()) }
            PlainTextComponentSerializer.plainText().serialize(checkNotNull(player.nextComponentMessage())) shouldBe
                "На спавне нельзя ставить дом. Установите его на сервере выживания."
            HookRegistry.landsHook = null
            create(Position.at(outside, "spawn")).isCancelled shouldBe true
            verify(exactly = 0) { api.getLocation(any()) }
        }
    }

    "native creation and overwrite check the destination subarea before the confirmation monitor" {
        withHomePlacement {
            create(target).isCancelled shouldBe true
            scheduler.pendingCount() shouldBe 0
            PlainTextComponentSerializer.plainText().serialize(checkNotNull(player.nextComponentMessage())) shouldBe
                "В этом привате вам нельзя ставить дом."

            create(outside).isCancelled shouldBe false
            trusted += owner.uuid
            create(target).isCancelled shouldBe false
        }
    }

    "relocation uses the home owner's trust, without restricting metadata or moving out of a claim" {
        withHomePlacement {
            val outsider = User.of(UUID.randomUUID(), "Outsider")
            trusted += player.uniqueId
            val original = home(outside, outsider)
            val moved = home(target, outsider)
            paper.callEvent(HomeEditEvent(moved, original, actor)).isCancelled shouldBe true
            paper.callEvent(HomeEditEvent(original, moved, actor)).isCancelled shouldBe false
            val renamed = moved.copy().apply { meta.name = "renamed" }
            paper.callEvent(HomeEditEvent(renamed, moved, actor)).isCancelled shouldBe false
            trusted += outsider.uuid
            paper.callEvent(HomeEditEvent(moved, original, actor)).isCancelled shouldBe false
        }
    }

    "a missing Lands hook or an unresolved server cannot turn a claimed target into wilderness" {
        withHomePlacement {
            create(Position.at(target, "other")).isCancelled shouldBe true
            HookRegistry.landsHook = null
            create(target).isCancelled shouldBe true
        }
    }

    "bed creation skips the direct API on denial and reports success only after a completed save" {
        withHomePlacement {
            val saved = CompletableFuture<Home>()
            every { api.adaptPosition(bed) } returns target
            every { api.adaptUser(player) } returns actor
            every { api.createHome(actor, "home", target) } returns saved
            var notifications = 0
            hook.createDefaultHome(player, bed) { notifications++ }
            verify(exactly = 0) { api.createHome(any(), any(), any()) }
            trusted += owner.uuid
            hook.createDefaultHome(player, bed) { notifications++ }
            verify(exactly = 1) { api.createHome(actor, "home", target) }
            notifications shouldBe 0
            val created = home(target, owner)
            val read = CompletableFuture<Optional<Home>>()
            every { api.getHome(created.uuid) } returns read
            saved.complete(created)
            scheduler.executeImmediate()
            notifications shouldBe 0
            read.complete(Optional.of(created))
            scheduler.executeImmediate()
            notifications shouldBe 1
        }
    }

    "a missing bed home after a completed write is not reported as saved" {
        withHomePlacement {
            trusted += owner.uuid
            val created = home(target, owner)
            every { api.adaptPosition(bed) } returns target
            every { api.adaptUser(player) } returns actor
            every { api.createHome(actor, "home", target) } returns CompletableFuture.completedFuture(created)
            every { api.getHome(created.uuid) } returns CompletableFuture.completedFuture(Optional.empty())
            var notifications = 0
            hook.createDefaultHome(player, bed) { notifications++ }
            scheduler.executeImmediate()
            notifications shouldBe 0
            PlainTextComponentSerializer.plainText().serialize(checkNotNull(player.nextComponentMessage())) shouldBe
                "Не удалось сохранить дом. Попробуйте позже."
        }
    }
})

private fun withHomePlacement(test: HomePlacementFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val previous = HookRegistry.landsHook
        mockkStatic(HuskHomesAPI::class)
        try {
            val fixture = HomePlacementFixture(paper)
            fixture.hook.use { fixture.test() }
        } finally {
            HookRegistry.landsHook = previous
            unmockkStatic(HuskHomesAPI::class)
        }
    }
}

private class HomePlacementFixture(val paper: MockBukkitTestRuntime) {
    val player = paper.addPlayer("HomeVisitor")
    val owner = User.of(player.uniqueId, player.name)
    val actor = mockk<OnlineUser> {
        every { uuid } returns player.uniqueId
        every { audience } returns player
    }
    val bed = Location(player.world, -0.5, 65.0, 3.5)
    val target = BukkitHuskHomes.Adapter.adapt(bed, "survival")
    val outside = BukkitHuskHomes.Adapter.adapt(bed.clone().subtract(0.0, 1.0, 0.0), "survival")
    val trusted = mutableSetOf<UUID>()
    val scheduler = TestTaskScheduler()
    val hook = HuskHomesHook(HuskHomeCreationConfirmation(scheduler = { scheduler })) { _, _ -> }
    val api = mockk<HuskHomesAPI>()

    init {
        paper.createSimplePlugin("Lands")
        val area = mockk<Area>()
        every { area.isTrusted(any()) } answers { firstArg<UUID>() in trusted }
        val lands = mockk<LandsIntegration>()
        every { lands.getArea(any()) } returns null // The destination is no longer loaded.
        every { lands.getUnloadedArea(any()) } answers {
            val at = firstArg<Location>()
            if (at.blockX == -1 && at.blockY == 65 && at.blockZ == 3) area else null
        }
        HookRegistry.landsHook = LandsHook(lands)
        every { HuskHomesAPI.getInstance() } returns api
        every { api.server } returns "survival"
        every { api.getLocation(any()) } answers { BukkitHuskHomes.Adapter.adapt(firstArg<Position>()) }
        paper.server.pluginManager.registerEvents(hook, paper.createSimplePlugin("HomeProtection"))
    }

    fun create(position: Position) = paper.callEvent(HomeCreateEvent(owner, "home", position, actor))

    fun home(position: Position, user: User): Home = Home.from(position, PositionMeta.create("home", ""), user)
}

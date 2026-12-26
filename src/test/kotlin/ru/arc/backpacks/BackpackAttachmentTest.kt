package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Horse
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.cosmetics.WardrobeVisibility
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.playerseat.SeatPassengerView
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Level
import java.util.logging.Logger

class BackpackAttachmentTest : FunSpec({
    test("walking, a delayed turn, a world change and foreign mounts keep the same native attachments") {
        withBackpacks {
            val wearer = actor(1)
            var x = 0.0
            every { wearer.location } answers { Location(world, x, 60.0, 0.0) }
            wear(wearer)
            val (shared, own) = models
            verify { shared.handle.hideFrom(wearer); own.handle.showTo(wearer) }
            repeat(40) {
                x += 1.0
                clock.tick()
            }
            for (model in models) model.durations shouldBe listOf(0)
            every { wearer.bodyYaw } returns 15f
            clock.tick()
            paper.performTicks(5)
            every { wearer.bodyYaw } returns 20f
            clock.tick()
            world = paper.addSimpleWorld("arrived")
            wear(wearer)
            val horse = mockk<Horse> {
                every { entityId } returns 45
                every { bodyYaw } returns 25f
            }
            every { wearer.vehicle } returns horse
            clock.tick(3)
            models.size shouldBe 2
            val pose = WornPose(kind.tier, 25f, 0f, 1.8f, 1f, false)
            shared.poses.last() shouldBe kind.wearTransform(BackpackPosition.BACK, pose)
            own.poses.last() shouldBe kind.wearTransform(BackpackPosition.BACK, pose, selfView = true)
            for (model in models) {
                model.durations shouldBe listOf(0, 1, 0, 0, 0)
                verify(exactly = 1) { model.handle.attachTo(wearer) }
                verify(exactly = 0) { model.handle.teleport(any()); model.handle.detach(); model.handle.remove() }
            }
            verify(exactly = 0) { wearer.passengers; wearer.addPassenger(any()); wearer.eject() }
        }
    }

    test("an unavailable pose cannot strand a display or block the next wearer, and recovers on an ordinary tick") {
        withBackpacks {
            val failed = actor(1)
            val other = actor(2)
            every { failed.bodyYaw } throws IllegalStateException("pose unavailable")
            wear(failed)
            wear(other)
            every { other.bodyYaw } returns 27f
            clock.tick(6)
            gates.first()(failed) shouldBe false
            models.take(2).forEach {
                it.poses.size shouldBe 0
                verify(exactly = 1) { it.handle.attachTo(failed) }
            }
            models.last().durations shouldBe listOf(0, 1)
            verify(exactly = 1) { log.log(Level.WARNING, any<String>(), any<Throwable>()) }
            every { failed.bodyYaw } returns 125f
            clock.tick(2)
            gates.first()(failed) shouldBe true
            models.take(2).forEach { it.durations shouldBe listOf(0) }
            models.size shouldBe 4
        }
    }

    test("only the seat's carriers get a miniature, including when a stationary tower changes") {
        withBackpacks {
            val wearer = actor(1)
            val carrier = actor(2)
            val lower = actor(3)
            val seat = mockk<SeatPassengerView>()
            every { wearer.vehicle } returns carrier
            every { seat.carriersOf(wearer) } returns setOf(carrier.uniqueId)
            seats[wearer.uniqueId] = seat
            wear(wearer)
            val small = models.last()
            gates.first()(carrier) shouldBe false
            gates.first()(lower) shouldBe true
            gates.last()(carrier) shouldBe true
            gates.last()(lower) shouldBe false
            every { seat.carriersOf(wearer) } answers { setOf(carrier.uniqueId, lower.uniqueId) }
            clock.tick(5)
            gates.size shouldBe 3
            gates.first()(lower) shouldBe false
            gates.last()(lower) shouldBe true
            small.poses.size shouldBe 1
            verify(exactly = 1) { small.handle.attachTo(wearer) }
            seats.clear()
            every { wearer.vehicle } returns null
            clock.tick(2)
            verify(exactly = 1) { small.handle.remove() }
            gates.first()(carrier) shouldBe true
            models.size shouldBe 3
        }
    }
})

private class RecordedPack(item: ItemStack) {
    val handle = mockk<PacketItemDisplay>(relaxed = true)
    val poses = mutableListOf<Transformation>()
    val durations = mutableListOf<Int>()

    init {
        every { handle.itemStack } returns item
        every { handle.transformation = capture(poses) } returns Unit
        every { handle.interpolationDuration = capture(durations) } returns Unit
    }
}

private class BackpackScene(val paper: MockBukkitTestRuntime, val clock: TestTaskScheduler) : AutoCloseable {
    var world = paper.addSimpleWorld("departure")
    val log = mockk<Logger>(relaxed = true)
    val models = mutableListOf<RecordedPack>()
    val gates = mutableListOf<(Player) -> Boolean>()
    val seats = mutableMapOf<UUID, SeatPassengerView>()
    val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
    private val scope = LifecycleTaskScope()
    private val work = BudgetedTaskQueue(scope, nanoTime = { 0L })
    private val displays: BackpackDisplays

    init {
        val plugin = mockk<Plugin> { every { logger } returns log }
        val owner = mockk<PaperPacketDisplays>()
        every { owner.spawnItem(any(), any()) } answers { RecordedPack(secondArg()).also(models::add).handle }
        every { owner.createAudienceGroup(capture(gates)) } answers { mockk<PacketDisplayAudienceGroup>(relaxed = true) }
        every { owner.closeAsync() } returns CompletableFuture.completedFuture(null)
        val items = BackpackItems { ItemStack(Material.PAPER) }
        displays = BackpackDisplays(plugin, items, work, { seats[it.uniqueId] }) { owner }
    }

    fun actor(id: Int): Player {
        val player = mockk<Player>()
        every { player.uniqueId } returns UUID(0, id.toLong())
        every { player.entityId } returns id
        every { player.world } answers { world }
        every { player.location } answers { Location(world, 0.0, 60.0, 0.0) }
        every { player.height } returns 1.8
        every { player.pose } returns Pose.STANDING
        every { player.bodyYaw } returns 0f
        every { player.vehicle } returns null
        every { player.getAttribute(Attribute.SCALE) } returns null
        every { player.isOnline } returns true
        every { player.isDead } returns false
        return player
    }

    fun wear(player: Player) = displays.wear(player, kind, BackpackPosition.BACK)
    override fun close() {
        displays.close().join()
        work.close()
        scope.close()
    }
}

private fun withBackpacks(test: BackpackScene.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val clock = TestTaskScheduler()
        Tasks.withScheduler(clock) {
            mockkObject(WardrobeVisibility) {
                every { WardrobeVisibility.obscured(any()) } returns false
                every { WardrobeVisibility.hideOwn(any()) } returns false
                every { WardrobeVisibility.hideOthers(any()) } returns false
                BackpackScene(paper, clock).use { it.test() }
            }
        }
    }
}

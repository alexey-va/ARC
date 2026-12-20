package ru.arc.weaving

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.papermc.paper.math.Position
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventPriority
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.util.BoundingBox
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.bukkit.util.VoxelShape
import ru.arc.core.BukkitEventBus
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class ThroneSeatsTest : StringSpec({
    "mounts on a hidden marker aligned with the cushion in every orientation" {
        withThrone {
            val yaws = mapOf(BlockFace.SOUTH to 0f, BlockFace.WEST to 90f, BlockFace.NORTH to 180f, BlockFace.EAST to -90f)
            for ((facing, yaw) in yaws) {
                sit(facing) shouldBe true
                placement.captured shouldBe Location(world, -2.5 + facing.modX * .06, 65.07, 13.5 + facing.modZ * .06, yaw, 0f)
                vehicle shouldBe carrier
                verify { rider.setRotation(yaw, 12f) }
                seats.remove(base)
                seats.occupied(base) shouldBe false
            }
            verify(exactly = 4) {
                carrier.isMarker = true
                carrier.isVisible = false
                carrier.isPersistent = false
                carrier.setGravity(false)
            }
            verify(exactly = 0) {
                rider.allowFlight = any()
                rider.isFlying = any()
            }
        }
    }

    "leaves an existing vehicle and a player-mounted rider alone" {
        withThrone {
            val other = mockk<Entity>()
            vehicle = other
            sit() shouldBe false
            vehicle shouldBe other
            vehicle = null
            every { rider.passengers } returns listOf(other)
            sit() shouldBe false
            verify(exactly = 0) { world.createEntity(any(), ArmorStand::class.java) }
        }
    }

    "keeps one rider per throne and rejects putting another passenger on the rider" {
        withThrone {
            val other = mockk<Player>()
            sit() shouldBe true
            seats.sit(other, base, BlockFace.SOUTH) shouldBe false
            paper.callEvent(EntityMountEvent(other, carrier)).isCancelled shouldBe true
            paper.callEvent(EntityMountEvent(other, rider)).isCancelled shouldBe true
            vehicle shouldBe carrier
            verify(exactly = 1) { world.createEntity(any(), ArmorStand::class.java) }
        }
    }

    "does not spawn through a wall or under a blocked exit" {
        withThrone {
            val hit = RayTraceResult(Vector(-3.0, 65.5, 13.5))
            rayHit = hit
            sit() shouldBe false
            rayHit = null
            every { head.isEmpty } returns false
            sit() shouldBe false
            every { head.isEmpty } returns true
            every { shape.boundingBoxes } returns listOf(BoundingBox(0.0, 0.5, 0.0, 1.0, 1.0, 1.0))
            sit() shouldBe false
            verify(exactly = 0) { world.createEntity(any(), ArmorStand::class.java) }
        }
    }

    "removes a spawned marker when another plugin cancels mounting" {
        withThrone {
            val guard = BukkitEventBus(paper.createSimplePlugin("MountGuard"))
            guard.register(EntityMountEvent::class, EventPriority.HIGH) { it.isCancelled = true }
            sit() shouldBe false
            vehicle shouldBe null
            seats.occupied(base) shouldBe false
            verify(exactly = 1) { carrier.remove() }
            guard.unregisterAll()
            sit() shouldBe true
        }
    }

    "waits for native dismount to finish and preserves a cancelled dismount" {
        withThrone {
            sit() shouldBe true
            paper.callEvent(EntityDismountEvent(rider, carrier).apply { isCancelled = true })
            scheduler.tick()
            seats.occupied(base) shouldBe true
            verify(exactly = 0) { carrier.remove() }

            paper.callEvent(EntityDismountEvent(rider, carrier))
            verify(exactly = 0) { carrier.remove() }
            vehicle = null
            scheduler.tick()
            seats.occupied(base) shouldBe false
            verify(exactly = 1) { carrier.remove() }
            sit() shouldBe true
        }
    }

    "the automaton waits for the departing rider to step off the cushion" {
        withThrone {
            val position = Location(world, -2.5, 65.0, 13.5)
            every { rider.location } returns position
            seats.hideFigure(base) shouldBe false
            sit() shouldBe true
            seats.hideFigure(base) shouldBe true
            paper.callEvent(EntityDismountEvent(rider, carrier))
            vehicle = null
            repeat(8) { scheduler.tick() }
            seats.occupied(base) shouldBe false
            seats.hideFigure(base) shouldBe true
            position.z += 1.0
            repeat(12) { scheduler.tick() }
            seats.hideFigure(base) shouldBe false
        }
    }

    "releases the native link and occupancy on quit, world change, or close" {
        withThrone {
            sit() shouldBe true
            paper.callEvent(PlayerQuitEvent(rider, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
            seats.occupied(base) shouldBe false
            vehicle shouldBe null
            sit() shouldBe true
            paper.callEvent(PlayerChangedWorldEvent(rider, world))
            seats.occupied(base) shouldBe false
            vehicle shouldBe null
            sit() shouldBe true
            seats.close()
            seats.occupied(base) shouldBe false
            vehicle shouldBe null
            sit() shouldBe false
            verify(exactly = 3) { carrier.remove() }
        }
    }
})

private fun withThrone(run: ThroneFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val scheduler = TestTaskScheduler()
        Tasks.withScheduler(scheduler) {
            ThroneFixture(paper, scheduler).use { it.run() }
        }
    }
}

private class ThroneFixture(val paper: MockBukkitTestRuntime, val scheduler: TestTaskScheduler) : AutoCloseable {
    val world = mockk<World>()
    val base = mockk<Block>()
    val head = mockk<Block>()
    val shape = mockk<VoxelShape>()
    val rider = mockk<Player>()
    val carrier = mockk<ArmorStand>(relaxed = true)
    val placement = slot<Location>()
    val seats = ThroneSeats(paper.createSimplePlugin("ThroneSeats"))
    var vehicle: Entity? = null
    var rayHit: RayTraceResult? = null
    private var valid = false

    init {
        val upper = mockk<Block>()
        every { base.world } returns world
        every { base.type } returns Material.BARREL
        every { base.x } returns -3
        every { base.y } returns 64
        every { base.z } returns 13
        every { base.getRelative(BlockFace.UP) } returns upper
        every { upper.isEmpty } returns true
        every { upper.getRelative(BlockFace.UP) } returns head
        every { head.isEmpty } returns true
        every { head.collisionShape } returns shape
        every { shape.boundingBoxes } returns emptyList()
        every { world.getBlockAt(any<Int>(), any(), any()) } returns head
        every { world.uid } returns UUID.randomUUID()
        every { world.isChunkLoaded(any<Int>(), any()) } returns true
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.rayTraceBlocks(any<Position>(), any(), any(), any(), any(), any()) } answers { rayHit }
        every { rider.world } returns world
        every { rider.gameMode } returns GameMode.SURVIVAL
        every { rider.isOnline } returns true
        every { rider.isDead } returns false
        every { rider.isSneaking } returns false
        every { rider.isInsideVehicle } answers { vehicle != null }
        every { rider.passengers } returns emptyList()
        every { rider.vehicle } answers { vehicle }
        every { rider.isChunkSent(any<Long>()) } returns true
        every { rider.eyeLocation } returns Location(world, -4.5, 65.62, 13.5)
        every { rider.pitch } returns 12f
        every { rider.getAttribute(Attribute.SCALE) } returns null
        every { rider.setRotation(any<Float>(), any<Float>()) } returns Unit
        every { world.createEntity(capture(placement), ArmorStand::class.java) } returns carrier
        every { carrier.spawnAt(any()) } answers { valid = true; true }
        every { carrier.isValid } answers { valid }
        every { carrier.isEmpty } answers { vehicle != carrier }
        every { carrier.addPassenger(rider) } answers {
            if (paper.callEvent(EntityMountEvent(rider, carrier)).isCancelled) false
            else {
                vehicle = carrier
                true
            }
        }
        every { carrier.remove() } answers {
            valid = false
            vehicle = null
        }
        seats.start()
    }

    fun sit(facing: BlockFace = BlockFace.SOUTH) = seats.sit(rider, base, facing)

    override fun close() = seats.close()
}

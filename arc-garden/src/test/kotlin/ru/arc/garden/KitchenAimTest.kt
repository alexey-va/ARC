package ru.arc.garden

import dev.lone.itemsadder.api.CustomFurniture
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeInstance
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.BoundingBox
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import kotlin.math.abs

class KitchenAimTest : StringSpec({
    "the cauldron rim, hanger and rail on the measured root have distinct gaps" {
        val pot = KitchenStation.POT
        val rim = requireNotNull(front(pot, .0, 1.4))
        (abs(rim - 2.59375) < 1e-6) shouldBe true
        front(pot, .0, 1.4, reach = rim - .001) shouldBe null
        (front(pot, .0, 1.4, reach = rim + .001) != null) shouldBe true
        (front(pot, .0, 1.62) != null) shouldBe true
        front(pot, .30, 1.62) shouldBe null
        (front(pot, .90, 1.30) != null) shouldBe true
        (front(pot, 1.25, 1.91) != null) shouldBe true
        front(pot, 1.25, 1.60) shouldBe null
    }

    "the high grill and asymmetric crank follow actual and quarter-turn display yaws" {
        val grill = KitchenStation.GRILL
        (front(grill, .0, 2.10, yaw = 173.7f) != null) shouldBe true
        front(grill, .0, 2.17, yaw = 173.7f) shouldBe null
        (front(grill, -1.49, 1.84, yaw = 173.7f) != null) shouldBe true
        front(grill, 1.49, 1.84, yaw = 173.7f) shouldBe null
        (front(grill, 1.49, 1.84, yaw = 0f) != null) shouldBe true
        front(grill, 1.49, 1.15, yaw = 0f) shouldBe null
        front(grill, 1.49, 1.84, yaw = 90f) shouldBe null
        (front(grill, .0, 1.84, yaw = 90f, reach = 1.4) != null) shouldBe true
    }

    "the overhanging tabletop and angled feet leave empty space under the corners" {
        val table = KitchenStation.TABLE
        (front(table, .94, .80) != null) shouldBe true
        front(table, .98, .80) shouldBe null
        front(table, .94, .05) shouldBe null
        (front(table, .57, .05) != null) shouldBe true
        front(table, .25, 1.01) shouldBe null
    }

    "both buttons reach just the nearest root over air or a more distant block" {
        withAim {
            val behind = root(0.5)
            every { world.getNearbyEntities(any<BoundingBox>(), any()) } returns listOf(behind, target)
            for (action in listOf(Action.LEFT_CLICK_AIR, Action.RIGHT_CLICK_AIR, Action.LEFT_CLICK_BLOCK, Action.RIGHT_CLICK_BLOCK)) {
                val block = if (action == Action.LEFT_CLICK_BLOCK || action == Action.RIGHT_CLICK_BLOCK) Material.STONE else null
                val event = click(action, block)
                aim.interact(event)
                event.useItemInHand() shouldBe Event.Result.DENY
            }
            buttons shouldBe listOf(true, false, true, false)
        }
    }

    "a wall or an unloaded ray corridor blocks the action before any service call" {
        withAim {
            every { world.rayTraceBlocks(any<Location>(), any(), any(), FluidCollisionMode.NEVER, true) } returns
                RayTraceResult(Vector(20.5, 81.401, 3.5))
            aim.interact(click(Action.RIGHT_CLICK_BLOCK, Material.STONE))
            every { player.eyeLocation } returns Location(world, 20.5, 81.401, -1.5, 0f, 0f)
            every { world.isChunkLoaded(1, -1) } returns false
            aim.interact(click(Action.LEFT_CLICK_AIR))
            buttons shouldBe emptyList()
            verify(exactly = 1) { world.rayTraceBlocks(any<Location>(), any(), any(), FluidCollisionMode.NEVER, true) }
        }
    }

    "direct barrier removal, offhand, cancellations, unrelated displays and declined input stay untouched" {
        withAim {
            val barrier = click(Action.LEFT_CLICK_BLOCK, Material.BARRIER)
            aim.interact(barrier)
            barrier.useInteractedBlock() shouldBe Event.Result.ALLOW
            aim.interact(click(Action.RIGHT_CLICK_AIR, hand = EquipmentSlot.OFF_HAND))
            aim.interact(click(Action.RIGHT_CLICK_AIR).apply { isCancelled = true })
            aim.interact(click(Action.LEFT_CLICK_BLOCK, Material.STONE).apply { setUseInteractedBlock(Event.Result.DENY) })
            verify(exactly = 0) { world.getNearbyEntities(any<BoundingBox>(), any()) }
            every { world.getNearbyEntities(any<BoundingBox>(), any()) } returns listOf(root(1.5, "elitecreatures:forest_tent"))
            aim.interact(click(Action.RIGHT_CLICK_AIR))
            buttons shouldBe emptyList()
            every { world.getNearbyEntities(any<BoundingBox>(), any()) } returns listOf(target)
            accepted = false
            val declined = click(Action.LEFT_CLICK_BLOCK, Material.STONE)
            aim.interact(declined)
            buttons shouldBe listOf(true)
            declined.useInteractedBlock() shouldBe Event.Result.ALLOW
            declined.useItemInHand() shouldBe Event.Result.DEFAULT
        }
    }
})

private fun front(station: KitchenStation, x: Double, y: Double, yaw: Float = -180f, reach: Double = 4.5): Double? {
    val root = Location(null, 20.5, 80.001, 1.5, yaw, 0f)
    return kitchenModelDistance(station, root, root.toVector().add(Vector(x, y, 3.0)), Vector(.0, .0, -1.0), reach)
}

private fun withAim(check: AimFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use {
        mockkStatic(CustomFurniture::class) { AimFixture().check() }
    }
}

private class AimFixture {
    val world = mockk<World>()
    val player = mockk<Player>()
    val target = root(1.5)
    var accepted = true
    val buttons = mutableListOf<Boolean>()
    val aim = KitchenAim { actor, root, station, left ->
        actor shouldBe player
        root shouldBe target
        station shouldBe KitchenStation.POT
        buttons += left
        accepted
    }

    init {
        every { world.name } returns "vanilla"
        every { world.isChunkLoaded(any<Int>(), any()) } returns true
        every { world.getNearbyEntities(any<BoundingBox>(), any()) } returns listOf(target)
        every { world.rayTraceBlocks(any<Location>(), any(), any(), FluidCollisionMode.NEVER, true) } returns null
        every { player.world } returns world
        every { player.eyeLocation } returns Location(world, 20.5, 81.401, 4.5, 180f, 0f)
        val reach = mockk<AttributeInstance>()
        every { reach.value } returns 4.5
        every { player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE) } returns reach
    }

    fun root(z: Double, id: String = KitchenStation.POT.furnitureId): ItemDisplay {
        val root = mockk<ItemDisplay>()
        every { root.world } returns world
        every { root.uniqueId } returns UUID.randomUUID()
        every { root.location } returns Location(world, 20.5, 80.001, z, -180f, 0f)
        every { root.isValid } returns true
        every { root.persistentDataContainer.get(any(), PersistentDataType.STRING) } returns "furniture"
        val furniture = mockk<CustomFurniture>()
        every { furniture.entity } returns root
        every { furniture.namespacedID } returns id
        every { CustomFurniture.byAlreadySpawned(root) } returns furniture
        return root
    }

    fun click(action: Action, material: Material? = null, hand: EquipmentSlot = EquipmentSlot.HAND): PlayerInteractEvent {
        val block = material?.let { mockk<Block>().also { every { it.type } returns material } }
        return PlayerInteractEvent(player, action, null, block, BlockFace.UP, hand)
    }
}

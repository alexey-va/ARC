package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import io.papermc.paper.event.player.PlayerTradeEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockSupport
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.entity.Villager
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.entity.EntityTeleportEvent
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.block.BlockMock
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import java.util.function.Consumer
import java.util.function.Predicate

private val Location.blockKey get() = GardenPos(this)

class GardenerWalkTest : FunSpec({
    test("a quiet adult farmer walks in quarter steps, looks up to greet and disappears on close") {
        walkTest {
            walk.update()
            walk.entityId shouldBe farmer.uniqueId
            GardenerWalk.isWorker(farmer) shouldBe true
            verify {
                farmer.setAdult()
                farmer.profession = Villager.Profession.FARMER
                farmer.setAI(false)
                farmer.setBreed(false)
                farmer.ageLock = true
                farmer.isInvulnerable = true
                farmer.isCollidable = false
                farmer.isSilent = true
                farmer.isPersistent = false
                farmer.canPickupItems = false
                farmer.isCustomNameVisible = false
            }
            val positions = mutableSetOf<Pair<Double, Double>>()
            repeat(80) {
                val before = feet
                val reads = checked.size
                walk.update()
                val after = checkNotNull(walk.location)
                (after.distanceSquared(before) <= .25 * .25) shouldBe true
                (after.distanceSquared(home) <= 9.0) shouldBe true
                (after.x == home.x || after.z == home.z) shouldBe true
                (checked.size - reads <= 6) shouldBe true
                positions.add(after.x - home.x to after.z - home.z)
            }
            positions.containsAll(listOf(0.0 to 3.0, -3.0 to 0.0)) shouldBe true
            val before = feet
            walk.wave(before.clone().add(1.0, 3.0, 0.0))
            feet.yaw shouldBe -90f
            (feet.pitch < 0f) shouldBe true
            repeat(4) { walk.update() }
            feet.distanceSquared(before) shouldBe 0.0
            walk.close()
            walk.close()
            walk.update()
            walk.entityId shouldBe null
            verify(exactly = 1) { farmer.remove() }
        }
    }

    test("a boxed-in farmer looks around and nods at the owner without leaving home") {
        walkTest {
            for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                blocks[home.clone().add(face.direction).blockKey] = Material.STONE
            }
            walk.update()
            walk.wave(farmer.eyeLocation.clone().add(0.0, 0.0, 1.0))
            feet.pitch shouldBe 12f
            val turns = buildSet {
                repeat(35) {
                    walk.update()
                    add(feet.yaw)
                }
            }
            (turns.size >= 4) shouldBe true
            feet.distanceSquared(home) shouldBe 0.0
            verify(exactly = 0) { farmer.teleport(any<Location>()) }
            verify(atLeast = 2) { farmer.swingMainHand() }
        }
    }

    test("a blocked return at the three-block limit cannot push a worker farther out") {
        walkTest {
            repeat(16) { walk.update() }
            feet.z shouldBe home.z + 3.0
            val behind = home.clone().add(0.0, 1.0, 2.0)
            denied = behind.blockKey
            repeat(30) { walk.update() }
            feet.z shouldBe home.z + 3.0
            denied = null
            repeat(20) { walk.update() }
            (feet.z < home.z + 3.0) shouldBe true
        }
    }

    test("a new wall stops the next step, a hole under the farmer removes it instead of jumping home") {
        walkTest {
            repeat(8) { walk.update() }
            feet.z shouldBe home.z + 1.0
            blocks[home.clone().add(0.0, 1.0, 2.0).blockKey] = Material.STONE
            walk.update()
            feet.z shouldBe home.z + 1.0
            blocks[feet.clone().subtract(0.0, 1.0, 0.0).blockKey] = Material.AIR
            walk.update()
            walk.location shouldBe null
            verify(exactly = 4) { farmer.teleport(any<Location>()) }
        }
    }

    test("all support, foot and head cells must be safe and permitted across a block seam") {
        walkTest {
            val seam = home.clone().add(.25, 0.0, 0.0)
            val next = home.clone().add(1.0, 0.0, 0.0)
            fun allowed() = GardenerWalk.canStand(player, seam)
            allowed() shouldBe true
            for (dy in -1..1) {
                denied = next.clone().add(0.0, dy.toDouble(), 0.0).blockKey
                allowed() shouldBe false
            }
            denied = null
            val support = next.clone().subtract(0.0, 1.0, 0.0).blockKey
            for (material in listOf(Material.FARMLAND, Material.DIRT_PATH, Material.MAGMA_BLOCK, Material.WATER, Material.AIR)) {
                blocks[support] = material
                allowed() shouldBe false
            }
            blocks.clear()
            blocks[support] = Material.NOTE_BLOCK
            mockkObject(GardenModels) {
                every { GardenModels.pot(any()) } returns WET
                allowed() shouldBe false
            }
            blocks.clear()
            for (material in listOf(Material.WATER, Material.STONE, Material.NETHER_PORTAL, Material.WHEAT)) {
                blocks[next.blockKey] = material
                allowed() shouldBe false
            }
            blocks.clear()
            fullSupport = false
            allowed() shouldBe false
            fullSupport = true
            furniture = listOf(player)
            allowed() shouldBe true
            furniture = listOf(mockk<ItemDisplay>())
            allowed() shouldBe false
        }
    }

    test("unloaded or offline checks never query the missing chunk or a logged-out player's claims") {
        walkTest {
            val seam = home.clone().apply { x = -.25 }
            missing = -1 to 0
            GardenerWalk.canStand(player, seam) shouldBe false
            checked.isEmpty() shouldBe true
            verify(exactly = 0) { world.getBlockAt(-1, any(), any()) }
            walk.update()
            val count = checked.size
            mockkObject(player) {
                every { player.isOnline } returns false
                GardenerWalk.canStand(player, home) shouldBe false
                walk.update()
            }
            checked.size shouldBe count
            walk.entityId shouldBe null
        }
    }

    test("guard leaves real villagers alone and rejects trade, attacks, leads, vehicles and external teleports") {
        walkTest {
            walk.update()
            val ordinary = mockk<Villager>()
            every { ordinary.persistentDataContainer } returns player.persistentDataContainer
            val plugin = paper.createSimplePlugin("GardenGuard")
            val manager = plugin.server.pluginManager
            manager.registerEvents(GardenerGuard, plugin)
            for (target in listOf(farmer, ordinary)) {
                val blocked = target === farmer
                PlayerInteractEntityEvent(player, target).also(manager::callEvent).isCancelled shouldBe blocked
                PlayerInteractAtEntityEvent(player, target, Vector()).also(manager::callEvent).isCancelled shouldBe blocked
                PlayerTradeEvent(player, target, mockk(), true, true).also(manager::callEvent).isCancelled shouldBe blocked
                PrePlayerAttackEntityEvent(player, target, true).also(GardenerGuard::attack).isCancelled shouldBe blocked
                PlayerLeashEntityEvent(target, player, player, EquipmentSlot.HAND)
                    .also(GardenerGuard::leash).isCancelled shouldBe blocked
                EntityMountEvent(target, player).also(GardenerGuard::mount).isCancelled shouldBe blocked
                EntityMountEvent(player, target).also(GardenerGuard::mount).isCancelled shouldBe blocked
                EntityTeleportEvent(target, feet, home.clone().add(0.0, 0.0, 3.0))
                    .also(GardenerGuard::teleport).isCancelled shouldBe blocked
            }
        }
    }
})

private fun walkTest(check: WalkFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val player = paper.addPlayer("Gardener")
        mockkObject(GardenAccess, player.world) {
            val fixture = WalkFixture(paper, player)
            fixture.walk.use { fixture.check() }
        }
    }
}

private class WalkFixture(val paper: MockBukkitTestRuntime, val player: Player) {
    val world = player.world
    val home = Location(world, .5, 65.0, .5)
    val walk = GardenerWalk(player, home)
    val farmer = mockk<Villager>(relaxed = true)
    var feet = home.clone()
    var fullSupport = true
    var denied: GardenPos? = null
    var missing: Pair<Int, Int>? = null
    var furniture = emptyList<Entity>()
    val blocks = mutableMapOf<GardenPos, Material>()
    val checked = mutableListOf<GardenPos>()

    init {
        val data = mockk<BlockData>()
        every { data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL) } answers { fullSupport }
        val cells = mutableMapOf<GardenPos, Block>()
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers { (firstArg<Int>() to secondArg<Int>()) != missing }
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
            val at = Location(world, firstArg<Int>().toDouble(), secondArg<Int>().toDouble(), thirdArg<Int>().toDouble())
            cells.getOrPut(at.blockKey) {
                mockk<BlockMock> {
                    every { location } returns at
                    every { blockData } returns data
                    every { type } answers { blocks[at.blockKey] ?: if (at.blockY == 64) Material.STONE else Material.AIR }
                }
            }
        }
        every { world.getNearbyEntities(any<BoundingBox>(), any()) } answers {
            furniture.filter(secondArg<Predicate<Entity>>()::test)
        }
        every { GardenAccess.allowed(player, any()) } answers {
            val key = secondArg<Location>().blockKey
            checked.add(key)
            key != denied
        }
        val tags = paper.addPlayer("TagHolder").persistentDataContainer
        every { farmer.persistentDataContainer } returns tags
        every { farmer.uniqueId } returns UUID.randomUUID()
        every { farmer.world } returns world
        every { farmer.isValid } returns true
        every { farmer.location } answers { feet.clone() }
        every { farmer.eyeLocation } answers { feet.clone().add(0.0, 1.62, 0.0) }
        every { farmer.setRotation(any<Float>(), any<Float>()) } answers {
            feet = feet.clone().apply { yaw = firstArg(); pitch = secondArg() }
        }
        every { farmer.teleport(any<Location>()) } answers {
            val to = firstArg<Location>()
            val event = EntityTeleportEvent(farmer, feet, to).also(GardenerGuard::teleport)
            if (!event.isCancelled) feet = to.clone()
            !event.isCancelled
        }
        every { world.spawn(any(), Villager::class.java, false, any()) } answers {
            feet = firstArg<Location>().clone()
            arg<Consumer<Villager>>(3).accept(farmer)
            farmer
        }
    }
}

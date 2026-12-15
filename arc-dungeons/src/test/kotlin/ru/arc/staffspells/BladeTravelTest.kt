@file:Suppress("DEPRECATION") // Exercise the same secondary ground flag as BladeTravel.

package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.attribute.Attribute
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.Openable
import org.bukkit.block.data.Waterlogged
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.block.BlockMock
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class BladeTravelTest : FreeSpec({
    "planning caps distance, clips before a wall and never commits a stale or redirected step" {
        travel {
            val far = target(9.0)
            plan(far) shouldBe target(5.0)
            BladeTravel.dash(player, far) shouldBe false
            val end = requireNotNull(plan(target(4.0)))
            blocks[Triple(3, 65, 0)] = stone
            val shorter = requireNotNull(plan(end))
            shorter.x shouldBe (2.68 plusOrMinus 1e-6)
            BladeTravel.dash(player, end) shouldBe false
            teleports.size shouldBe 0
            shorter.yaw = -50f
            shorter.pitch = 82f
            at.yaw = 75f
            at.pitch = -15f
            cancel = true
            BladeTravel.dash(player, shorter) shouldBe false
            teleports.size shouldBe 1
            at.x shouldBe 0.5
            cancel = false
            BladeTravel.dash(player, shorter) shouldBe true
            at.yaw shouldBe 75f
            at.pitch shouldBe -15f
            teleports.size shouldBe 2
            blocks.clear()
            redirect = true
            BladeTravel.dash(player, target(1.0)) shouldBe false
        }
    }

    "the whole footprint is swept including diagonal corners, gates, trapdoors, fluids and missing support" {
        travel {
            val end = target(2.4)
            blocks[Triple(1, 64, 0)] = stone
            BladeTravel.dash(player, target(2.0, 2.0)) shouldBe false
            blocks.clear()
            for (hazard in listOf(
                air, block(Material.MAGMA_BLOCK), block(Material.LAVA), block(Material.CAMPFIRE),
                block(Material.OAK_SLAB, data = mockk<Waterlogged> { every { isWaterlogged } returns true }),
                block(Material.OAK_FENCE, box = BoundingBox(.3, .0, .3, .7, 1.5, .7)),
            )) {
                blocks[Triple(1, 63, 0)] = hazard
                plan(end) shouldBe null
                BladeTravel.dash(player, end) shouldBe false
                BladeTravel.leap(player, end) shouldBe false
            }
            blocks.clear()
            for (material in listOf(Material.OAK_DOOR, Material.OAK_TRAPDOOR, Material.OAK_FENCE_GATE)) {
                blocks[Triple(1, 64, 0)] = block(material, passable = true, data = mockk<Openable>())
                plan(end) shouldBe null
                BladeTravel.dash(player, end) shouldBe false
            }
            for (material in listOf(Material.LAVA, Material.NETHER_PORTAL, Material.FIRE, Material.POWDER_SNOW)) {
                blocks[Triple(1, 64, 0)] = block(material, passable = true)
                plan(end) shouldBe null
                BladeTravel.leap(player, end) shouldBe false
            }
            teleports.size shouldBe 0
            impulses.size shouldBe 0
        }
    }

    "unknown or changed world, invalid input, vertical travel, unloaded chunks and border overhang fail closed" {
        travel {
            val other = paper.addSimpleWorld("other")
            for (end in listOf(
                Location(null, 2.0, 64.0, 0.0), Location(other, 2.0, 64.0, 0.0),
                target(Double.NaN), target(Double.POSITIVE_INFINITY), target(Double.MAX_VALUE),
                target(1.0).add(0.0, 0.01, 0.0), target(0.0),
            )) {
                plan(end) shouldBe null
                BladeTravel.dash(player, end) shouldBe false
                BladeTravel.leap(player, end) shouldBe false
            }
            at.x = 14.5
            unloaded = 1 to 0
            plan(target(1.25)) shouldBe null
            BladeTravel.dash(player, target(2.0)) shouldBe false
            BladeTravel.leap(player, target(2.0)) shouldBe false
            at.x = 1.5
            unloaded = -1 to 0
            plan(target(-1.25)) shouldBe null
            unloaded = null
            world.worldBorder.size = 6.0
            plan(target(1.25)) shouldBe null
            plan(target(1.0)) shouldBe target(1.0)
            teleports.size shouldBe 0
        }
    }

    "a flat half-slab walkway works, a change in floor height or a blocked starting cell does not" {
        travel {
            val slab = block(Material.STONE_SLAB, box = BoundingBox(.0, .0, .0, 1.0, .5, 1.0))
            blocks[Triple(1, 63, 0)] = slab
            plan(target(1.0)) shouldBe null
            at.y = 63.5
            blocks[Triple(0, 63, 0)] = slab
            val end = target(1.0)
            plan(end) shouldBe end
            blocks[Triple(0, 65, 0)] = stone
            plan(end) shouldBe null
            BladeTravel.dash(player, end) shouldBe false
            blocks.clear()
            at.y = world.maxHeight - 1.0
            plan(target(1.0)) shouldBe null
            at.y = world.minHeight.toDouble()
            plan(target(1.0)) shouldBe null
        }
    }

    "every wolf step uses the current position and the current gate state" {
        travel {
            repeat(2) { BladeTravel.dash(player, target(1.0)) shouldBe true }
            val last = requireNotNull(plan(target(1.0)))
            blocks[Triple(3, 64, 0)] = block(Material.OAK_FENCE_GATE, data = mockk<Openable>())
            BladeTravel.dash(player, last) shouldBe false
            at.x shouldBe 2.5
            teleports.size shouldBe 2
            blocks.clear()
            BladeTravel.dash(player, last) shouldBe true
            at.x shouldBe 3.5
            teleports.size shouldBe 3
        }
    }

    "leap is a single physics impulse with tick-six apex and tick-thirteen landing on a flat floor" {
        travel {
            val end = target(-1.44, 1.92)
            blocks[Triple(0, 67, 1)] = stone
            BladeTravel.leap(player, end) shouldBe false
            blocks.clear()
            BladeTravel.leap(player, target(2.41)) shouldBe false
            BladeTravel.leap(player, end) shouldBe true
            teleports.size shouldBe 0
            val velocity = impulses.single().clone()
            val position = at.clone()
            val heights = mutableListOf<Double>()
            for (tick in 1..13) {
                position.add(velocity)
                heights += position.y - at.y
                val drag = if (tick == 1) .6 * .91 else .91
                velocity.x *= drag
                velocity.z *= drag
                velocity.y = (velocity.y - .08) * .98
            }
            heights.indexOf(heights.max()) + 1 shouldBe 6
            heights.max() shouldBe (1.45 plusOrMinus .01)
            heights.indexOfFirst { it <= 0.0 } + 1 shouldBe 13
            position.x shouldBe (end.x plusOrMinus .001)
            position.z shouldBe (end.z plusOrMinus .001)
        }
    }

    "the helper never launches a fall, rider, flight, spectator or altered gravity" {
        travel {
            val end = target(2.0)
            every { player.isOnGround } returns false
            BladeTravel.leap(player, end) shouldBe false
            BladeTravel.dash(player, end) shouldBe false
            every { player.isOnGround } returns true
            every { player.isInsideVehicle } returns true
            plan(end) shouldBe null
            every { player.isInsideVehicle } returns false
            every { player.isFlying } returns true
            BladeTravel.leap(player, end) shouldBe false
            every { player.isFlying } returns false
            every { player.gameMode } returns GameMode.SPECTATOR
            BladeTravel.dash(player, end) shouldBe false
            every { player.gameMode } returns GameMode.SURVIVAL
            gravity = 0.04
            BladeTravel.leap(player, end) shouldBe false
            gravity = 0.08
            every { player.hasPotionEffect(PotionEffectType.SLOW_FALLING) } returns true
            BladeTravel.leap(player, end) shouldBe false
            every { player.hasPotionEffect(PotionEffectType.SLOW_FALLING) } returns false
            every { player.hasPotionEffect(PotionEffectType.LEVITATION) } returns true
            BladeTravel.leap(player, end) shouldBe false
            impulses.size shouldBe 0
            teleports.size shouldBe 0
        }
    }
})

private fun travel(test: TravelFloor.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { TravelFloor(it).test() }
}

/** MockBukkit doesn't implement Block.isPassable or getCollisionShape. Supply explicit local shapes. */
private class TravelFloor(val paper: MockBukkitTestRuntime) {
    val world = spyk(WorldMock())
    val at = Location(world, .5, 64.0, .5, 28f, 4f)
    val blocks = mutableMapOf<Triple<Int, Int, Int>, BlockMock>()
    val stone = block(Material.STONE)
    val air = block(Material.AIR, passable = true)
    var unloaded: Pair<Int, Int>? = null
    var cancel = false
    var redirect = false
    var gravity = 0.08
    val teleports = mutableListOf<Location>()
    val impulses = mutableListOf<Vector>()
    val player = mockk<Player>(relaxed = true)

    init {
        world.name = "travel"
        paper.server.addWorld(world)
        world.worldBorder.setCenter(0.0, 0.0)
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers { (firstArg<Int>() to secondArg<Int>()) != unloaded }
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
            val x = firstArg<Int>()
            val y = secondArg<Int>()
            val z = thirdArg<Int>()
            check((x shr 4 to (z shr 4)) != unloaded) { "Read an unloaded chunk at $x, $z" }
            blocks[Triple(x, y, z)] ?: if (y == 63) stone else air
        }
        every { player.world } returns world
        every { player.worldBorder } returns null
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.location } answers { at.clone() }
        every { player.isOnline } returns true
        every { player.isValid } returns true
        every { player.isOnGround } returns true
        every { player.hasGravity() } returns true
        every { player.gameMode } returns GameMode.SURVIVAL
        every { player.passengers } returns emptyList()
        every { player.getAttribute(Attribute.GRAVITY) } returns mockk { every { value } answers { gravity } }
        every { player.teleport(any<Location>(), TeleportCause.PLUGIN) } answers {
            val destination = firstArg<Location>()
            teleports += destination
            if (!cancel) {
                at.x = destination.x + if (redirect) .5 else .0
                at.z = destination.z
                at.yaw = destination.yaw
                at.pitch = destination.pitch
            }
            !cancel
        }
        every { player.velocity = any() } answers { impulses += firstArg<Vector>() }
    }

    fun target(x: Double, z: Double = .0): Location = at.clone().add(x, .0, z)
    fun plan(end: Location): Location? = BladeTravel.safeEnd(player, at, end)

    fun block(
        material: Material, passable: Boolean = false, data: BlockData = mockk(),
        box: BoundingBox = BoundingBox(.0, .0, .0, 1.0, 1.0, 1.0),
    ) = mockk<BlockMock> {
        every { type } returns material
        every { isPassable } returns passable
        every { isSolid } returns !passable
        every { isLiquid } returns (material == Material.LAVA || material == Material.WATER)
        every { blockData } returns data
        every { collisionShape } returns mockk { every { boundingBoxes } returns listOf(box) }
    }
}

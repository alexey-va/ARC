package ru.arc.graves

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.WorldBorder
import org.bukkit.block.Block
import org.bukkit.util.BoundingBox
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class GraveDestinationsTest : FunSpec({
    test("death placement retains the anchor while visits choose an adjacent column") {
        withDestinationRuntime {
        val world = destinationWorld()
        val anchor = GraveDestinations.placement(Location(world, .2, 64.7, .8), null)
        anchor shouldBe Location(world, .5, 64.0, .5)
        val visit = GraveDestinations.visit(world, 0, 64, 0)!!
        (visit.blockX != 0 || visit.blockZ != 0) shouldBe true
        GraveDestinations.safe(visit) shouldBe true
        }
    }

    test("death above a drop uses the nearby ledge before the distant last safe position") {
        withDestinationRuntime {
            val world = destinationWorld { x, y, z ->
                if ((x == -1 && y == 0 && z == -2) || (x == 5 && y == 17 && z == 46)) Material.STONE else Material.AIR
            }
            val death = Location(world, .5, 0.0, .5)
            val lastSafe = Location(world, 5.5, 18.0, 46.5)
            GraveDestinations.safe(lastSafe) shouldBe true
            GraveDestinations.placement(death, lastSafe) shouldBe Location(world, -.5, 1.0, -1.5)
        }
    }

    test("placement compares all three axes and still considers the original column four blocks down") {
        withDestinationRuntime {
            val world = destinationWorld { x, y, z ->
                when (Triple(x, y, z)) {
                    Triple(0, 59, 0), Triple(-2, 63, 0), Triple(1, 64, 1) -> Material.STONE
                    else -> Material.AIR
                }
            }
            val death = Location(world, .5, 64.0, .5)
            GraveDestinations.placement(death, null) shouldBe Location(world, 1.5, 65.0, 1.5)
            val occupied = setOf(Block.getBlockKey(1, 65, 1), Block.getBlockKey(-2, 64, 0))
            GraveDestinations.placement(death, null, occupied) shouldBe Location(world, .5, 60.0, .5)
        }
    }

    test("placement skips unloaded chunks, hazards, the world border and the Nether roof") {
        withDestinationRuntime {
            val world = destinationWorld { x, y, z ->
                when {
                    x == 0 && z == 0 && y == 127 -> Material.STONE
                    x == 1 && z == 0 && y == 126 -> Material.MAGMA_BLOCK
                    y == 126 && (x == -1 || z == 1 || (x == 2 && z == 0)) -> Material.STONE
                    else -> Material.AIR
                }
            }
            every { world.environment } returns World.Environment.NETHER
            every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers { firstArg<Int>() == 0 && secondArg<Int>() == 0 }
            every { world.worldBorder.isInside(any<Location>()) } answers { firstArg<Location>().blockZ == 0 }

            val death = Location(world, .5, 128.0, .5)
            GraveDestinations.placement(death, null) shouldBe Location(world, 2.5, 127.0, .5)
            verify(exactly = 0) { world.getBlockAt(-1, any<Int>(), any<Int>()) }
            verify(exactly = 0) { world.getBlockAt(any<Int>(), any<Int>(), 1) }
            verify(exactly = 0) { world.getChunkAt(any<Int>(), any<Int>()) }
        }
    }

    test("the search stays within four blocks and revalidates the last safe position") {
        withDestinationRuntime {
            val world = destinationWorld { x, y, z ->
                if (y == 63 && z == 0 && x in setOf(5, 128, 129)) Material.STONE else Material.AIR
            }
            val death = Location(world, .5, 64.0, .5)
            val lastSafe = Location(world, 128.5, 64.0, .5)
            GraveDestinations.placement(death, lastSafe) shouldBe lastSafe
            GraveDestinations.placement(death, lastSafe.clone().add(1.0, 0.0, 0.0)) shouldBe null
            GraveDestinations.placement(death, lastSafe.clone().add(-1.0, 0.0, 0.0)) shouldBe null
        }
    }

    test("adjacent visits skip unloaded chunks without reading or generating their blocks") {
        withDestinationRuntime {
        val world = destinationWorld()
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers { firstArg<Int>() == 0 && secondArg<Int>() == 0 }

        val visit = GraveDestinations.visit(world, 0, 64, 0)!!

        visit.blockX shouldBe 0
        visit.blockZ shouldBe 1
        verify(exactly = 0) { world.getBlockAt(-1, any<Int>(), any<Int>()) }
        verify(exactly = 0) { world.getBlockAt(any<Int>(), any<Int>(), -1) }
        verify(exactly = 0) { world.getChunkAt(any<Int>(), any<Int>()) }
        }
    }

    test("a visit declines unsafe adjacent terrain rather than falling back inside the tomb") {
        withDestinationRuntime {
        val world = destinationWorld()
        every { world.worldBorder.isInside(any<Location>()) } answers {
            firstArg<Location>().let { it.blockX == 0 && it.blockZ == 0 }
        }
        GraveDestinations.nearby(world, 0, 64, 0)!!.blockX shouldBe 0
        GraveDestinations.visit(world, 0, 64, 0) shouldBe null
        }
    }

    test("neighbouring tomb columns are excluded and dense tombs decline the visit") {
        withDestinationRuntime {
            val world = destinationWorld()
            val neighbour = setOf(-1 to 0)
            val visit = GraveDestinations.visit(world, 0, 64, 0, neighbour)!!
            (visit.blockX to visit.blockZ) shouldBe (0 to -1)
            val dense = (-2..2).flatMap { x -> (-2..2).map { z -> x to z } }.toSet()
            GraveDestinations.visit(world, 0, 64, 0, dense) shouldBe null
        }
    }
})

private fun withDestinationRuntime(test: () -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { test() }
}

private fun destinationWorld(
    materialAt: (Int, Int, Int) -> Material = { _, y, _ -> if (y == 63) Material.STONE else Material.AIR },
): World {
    val world = mockk<World>(relaxed = true)
    val border = mockk<WorldBorder>()
    every { border.isInside(any<Location>()) } returns true
    every { world.worldBorder } returns border
    every { world.uid } returns UUID.randomUUID()
    every { world.minHeight } returns -64
    every { world.maxHeight } returns 320
    every { world.environment } returns World.Environment.NORMAL
    every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
    val blocks = mutableMapOf<Material, Block>()
    every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
        val material = materialAt(firstArg(), secondArg(), thirdArg())
        blocks.getOrPut(material) {
            mockk<Block> {
                every { type } returns material
                every { isPassable } returns (material == Material.AIR)
                every { boundingBox } returns BoundingBox(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
            }
        }
    }
    return world
}

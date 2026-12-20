package ru.arc.util

import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.structure.StructureRotation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockbukkit.mockbukkit.inventory.ItemStackMock
import org.mockbukkit.mockbukkit.world.WorldMock
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoMoreInteractions
import ru.arc.TestBase

class UtilsTest : TestBase() {
    private lateinit var world: WorldMock

    @BeforeEach
    override fun setUpBase() {
        super.setUpBase()
        world = server.addSimpleWorld("test-world")
    }

    @Test
    fun `item batches respect the stack limit and keep metadata without mutating the template`() {
        val template = ItemStackMock(Material.DIAMOND, 10)
        val label = Component.text("Prize")
        template.itemMeta = template.itemMeta.apply { displayName(label) }
        for ((amount, sizes) in listOf(
            5 to listOf(5), 64 to listOf(64), 100 to listOf(64, 36), 128 to listOf(64, 64),
        )) {
            val result = ItemUtils.split(template, amount)
            assertEquals(sizes, result.map { it.amount })
            result.forEach {
                assertNotSame(template, it)
                assertEquals(Material.DIAMOND, it.type)
                assertEquals(label, it.itemMeta.displayName())
            }
            result.first().amount = 1
            assertEquals(10, template.amount)
            if (result.size == 2) assertEquals(sizes.last(), result.last().amount)
        }
    }

    @Test
    fun `non-stackable items stay separate and empty requests yield nothing`() {
        val sword = ItemStackMock(Material.DIAMOND_SWORD, 1)
        assertEquals(List(5) { 1 }, ItemUtils.split(sword, 5).map { it.amount })
        assertTrue(ItemUtils.split(sword, 0).isEmpty())
        assertTrue(ItemUtils.split(sword, -1).isEmpty())
        assertTrue(ItemUtils.split(null, 10).isEmpty())
    }

    @Test
    fun `joining line segments skips only their shared endpoint`() {
        val start = Location(world, 0.0, 0.0, 0.0)
        val end = Location(world, 10.0, 0.0, 0.0)
        for ((density, steps) in listOf(0.1 to 1, 1.0 to 10, 10.0 to 100)) {
            val points = LocationUtils.getLine(start, end, density, false)
            assertEquals(steps + 1, points.size)
            assertEquals(points.drop(1), LocationUtils.getLine(start, end, density, true))
            points.forEachIndexed { index, point ->
                assertEquals(index / density, point.x, 1e-9)
                assertSame(world, point.world)
            }
        }
        assertEquals(listOf(start), LocationUtils.getLine(start, start, 1.0, false))
        assertTrue(LocationUtils.getLine(start, start, 1.0, true).isEmpty())
    }

    @Test
    fun `long diagonals crossing zero reach their target without bending or changing worlds`() {
        val start = Location(world, -5.0, -5.0, -5.0)
        val end = Location(world, 995.0, 995.0, 995.0)
        val line = LocationUtils.getLine(start, end, 1.0, false)
        assertEquals(start, line.first())
        assertEquals(0.0, line.last().distance(end), 1e-8)
        line.zipWithNext().forEach { (previous, point) ->
            assertSame(world, point.world)
            assertTrue(point.x > previous.x)
            assertEquals(point.x, point.y)
            assertEquals(point.x, point.z)
        }
    }

    @Test
    fun `a border outlines all twelve edges in either corner order and leaves the interior empty`() {
        val start = Location(world, 0.0, 0.0, 0.0)
        val end = Location(world, 2.0, 2.0, 2.0)
        val edges = buildSet {
            for (x in 0..2) for (y in 0..2) for (z in 0..2) {
                if (listOf(x, y, z).count { it == 1 } <= 1) add(Location(world, x.toDouble(), y.toDouble(), z.toDouble()))
            }
        }
        assertEquals(edges, LocationUtils.getBorderLocations(start, end, 1).toSet())
        assertEquals(edges, LocationUtils.getBorderLocations(end, start, 1).toSet())
        assertEquals(setOf(start), LocationUtils.getBorderLocations(start, start, 1).toSet())
    }
}

class RandomSelectionTest {
    @Test
    fun `sample without replacement never changes or aliases the source`() {
        val options = listOf("a", "b", "c", "d", "e")
        for (amount in listOf(-1, 0, 1, 3, 5, 6)) {
            val source = options.toTypedArray()
            val sample = RandomUtils.random(source, amount)
            assertNotSame(source, sample)
            assertEquals(amount.coerceIn(0, options.size), sample.size)
            assertEquals(sample.size, sample.toSet().size)
            assertTrue(options.containsAll(sample.toList()))
            if (sample.isNotEmpty()) sample[0] = "changed"
            assertEquals(options, source.toList())
        }
    }

    @Test
    fun `single draws keep map keys and values together and respect collection membership`() {
        val rewards = mapOf("gold" to 10, "silver" to 5, "bronze" to 1)
        // A constant first/last element still satisfies a single membership check.
        val keys = rewards.keys.toTypedArray()
        val values = rewards.values.toList()
        assertEquals(rewards.entries, List(128) { RandomUtils.random(rewards) }.toSet())
        assertEquals(rewards.keys, List(128) { RandomUtils.random(rewards.keys) }.toSet())
        assertEquals(rewards.keys, List(128) { RandomUtils.random(keys) }.toSet())
        assertEquals(values.toSet(), List(128) { RandomUtils.random(values) }.toSet())
        assertEquals("only", RandomUtils.random(arrayOf("only")))
        assertEquals("only", RandomUtils.random(listOf("only")))
        assertEquals(1, RandomUtils.random(mapOf("only" to 1)).value)
    }

    @Test
    fun `a single draw requires at least one choice`() {
        assertThrows<IllegalArgumentException> { RandomUtils.random(emptyArray<String>()) }
        assertThrows<IllegalArgumentException> { RandomUtils.random(emptyList<String>()) }
        assertThrows<IllegalArgumentException> { RandomUtils.random(null as Collection<String>?) }
        assertThrows<IllegalArgumentException> { RandomUtils.random(emptyMap<String, Int>()) }
        assertThrows<IllegalArgumentException> { RandomUtils.random(null as Map<String, Int>?) }
    }
}

class BlockRotationTest {
    @Test
    fun `quarter turns preserve vertical faces and follow the compass clockwise`() {
        val compass = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)
        for ((i, face) in compass.withIndex()) {
            assertEquals(compass[(i + 1) % 4], BlockUtils.rotateFacingClockwise(face))
            assertEquals(compass[(i + 3) % 4], BlockUtils.rotateFacingCounterClockwise(face))
            assertEquals(compass[(i + 2) % 4], BlockUtils.rotateFacing180(face))
        }
        for (face in listOf(BlockFace.UP, BlockFace.DOWN)) {
            assertEquals(face, BlockUtils.rotateFacingClockwise(face))
            assertEquals(face, BlockUtils.rotateFacingCounterClockwise(face))
            assertEquals(face, BlockUtils.rotateFacing180(face))
        }
    }

    @Test
    fun `signed angles rotate the original block data exactly once per supported turn`() {
        // MockBukkit aborts the test on BlockData.rotate. Paper owns the rotation of each material.
        for ((angle, turn) in listOf(
            90 to StructureRotation.CLOCKWISE_90,
            450 to StructureRotation.CLOCKWISE_90,
            -180 to StructureRotation.CLOCKWISE_180,
            -90 to StructureRotation.COUNTERCLOCKWISE_90,
            270 to StructureRotation.COUNTERCLOCKWISE_90,
            0 to null, 360 to null, 45 to null,
        )) {
            val data = mock<BlockData>()
            assertSame(data, BlockUtils.rotateBlockData(data, angle))
            if (turn != null) verify(data).rotate(turn)
            verifyNoMoreInteractions(data)
        }
    }
}

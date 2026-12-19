package ru.arc.hooks.betterstructures

import com.magmaguy.betterstructures.api.BuildPlaceEvent
import com.magmaguy.betterstructures.buildingfitter.FitAnything
import com.magmaguy.betterstructures.config.generators.GeneratorConfigFields.StructureType
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class BSListenerTest {
    @Test
    fun `worlds have separate spacing and the same UUID shares its history`() {
        val listener = BSListener()
        val firstWorldId = UUID.randomUUID()
        val first = world(firstWorldId, "mining")
        val second = world(name = "mining")

        assertFalse(listener.cancelled(first, 0.0, 0.0))
        assertFalse(listener.cancelled(second, 0.0, 0.0))
        for (name in listOf("survival_nether", "vanilla_nether", "world_the_end")) {
            assertFalse(listener.cancelled(world(name = name), 0.0, 0.0))
        }
        assertTrue(listener.cancelled(world(firstWorldId, "mining"), 0.0, 0.0))
        assertTrue(listener.cancelled(second, 0.0, 0.0))
        assertEquals("$diagnosticsPrefix worlds=5 occupiedChunks=5", listener.diagnostics())
    }

    @ParameterizedTest
    @CsvSource("mining, 4", "survival_nether, 4", "vanilla_nether, 4", "world_the_end, 4", "vanilla, 7", "world_nether, 7", "another_world, 7")
    fun `the square includes the world specific radius but not the next chunk`(name: String, radius: Int) {
        val listener = BSListener()
        val world = world(name = name)

        assertFalse(listener.cancelled(world, 0.0, 0.0))
        for ((x, z) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)) {
            assertTrue(listener.cancelled(world, 16.0 * x * radius, 16.0 * z * radius))
        }
        // The rejected candidates above must not occupy the adjacent positions.
        val next = 16.0 * (radius + 1)
        for ((x, z) in listOf(next to 0.0, -next to 0.0, 0.0 to next, 0.0 to -next)) {
            assertFalse(listener.cancelled(world, x, z))
        }
    }

    @Test
    fun `already cancelled candidates leave no occupied chunk`() {
        val listener = BSListener()
        val world = world()
        val cancelled = BuildPlaceEvent(mockk<FitAnything>()).apply { isCancelled = true }
        listener.onStructureGen(cancelled)
        assertTrue(cancelled.isCancelled)
        assertEquals("$diagnosticsPrefix worlds=0 occupiedChunks=0", listener.diagnostics())
        assertFalse(listener.cancelled(world, 0.0, 0.0))

        val handler = BSListener::class.java.getMethod("onStructureGen", BuildPlaceEvent::class.java)
            .getAnnotation(EventHandler::class.java)
        assertEquals(EventPriority.HIGHEST, handler.priority)
        assertTrue(handler.ignoreCancelled)
    }

    @ParameterizedTest
    @ValueSource(strings = ["mining", "vanilla"])
    fun `only surface at or above Y 64 uses the spacing rule`(name: String) {
        val listener = BSListener()
        val world = world(name = name)

        assertFalse(listener.cancelled(world, 0.0, 0.0, y = 63.999))
        assertFalse(listener.cancelled(world, 0.0, 0.0, types = listOf(StructureType.UNDERGROUND_SHALLOW)))
        assertFalse(listener.cancelled(world, 0.0, 0.0, y = 64.0))
        assertTrue(listener.cancelled(world, 0.0, 0.0, types = listOf(StructureType.SURFACE, StructureType.UNDERGROUND_SHALLOW)))
        assertFalse(listener.cancelled(world, 0.0, 0.0, y = 63.999))
        assertFalse(listener.cancelled(world, 0.0, 0.0, types = listOf(StructureType.UNDERGROUND_SHALLOW)))
    }

    @ParameterizedTest
    @CsvSource("mining, 4", "vanilla, 7")
    fun `negative fractional block coordinates floor to the negative chunk`(name: String, radius: Int) {
        val listener = BSListener()
        val world = world(name = name)

        assertFalse(listener.cancelled(world, -0.01, -0.01))
        assertTrue(listener.cancelled(world, -16.0 * (radius + 1), -16.0 * (radius + 1)))
        assertFalse(listener.cancelled(world, 16.0 * radius, 16.0 * radius))
    }

    @Test
    fun `checking spacing and accepting a candidate is atomic`() {
        val listener = BSListener()
        val world = world(name = "world_the_end")
        val candidates = listOf(event(world, 0.0, 0.0), event(world, 16.0, 0.0))
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { pool ->
            val outcomes = candidates.map { candidate ->
                pool.submit {
                    start.await()
                    listener.onStructureGen(candidate)
                }
            }
            start.countDown()
            outcomes.forEach { it.get(5, TimeUnit.SECONDS) }
        }
        assertEquals(1, candidates.count { it.isCancelled })
    }

    // Strict double: touching any world method apart from the name and UUID fails the test.
    private fun world(id: UUID = UUID.randomUUID(), name: String = "another_world"): World = mockk {
        every { uid } returns id
        every { this@mockk.name } returns name
    }

    private val diagnosticsPrefix = "BetterStructures radiusChunks=7 resourceRadiusChunks=4 " +
        "resourceWorlds=mining,survival_nether,vanilla_nether,world_the_end"

    private fun BSListener.cancelled(
        world: World, x: Double, z: Double, y: Double = 64.0,
        types: List<StructureType> = listOf(StructureType.SURFACE),
    ): Boolean = event(world, x, z, y, types).also(::onStructureGen).isCancelled

    private fun event(
        world: World, x: Double, z: Double, y: Double = 64.0,
        types: List<StructureType> = listOf(StructureType.SURFACE),
    ): BuildPlaceEvent {
        val fit = mockk<FitAnything>()
        every { fit.location } returns Location(world, x, y, z)
        every { fit.schematicContainer.generatorConfigFields.structureTypes } returns types
        return BuildPlaceEvent(fit)
    }
}

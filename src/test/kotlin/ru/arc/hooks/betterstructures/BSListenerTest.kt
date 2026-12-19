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
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class BSListenerTest {
    @Test
    fun `worlds have separate spacing and the same UUID shares its history`() {
        val listener = BSListener()
        val firstWorldId = UUID.randomUUID()
        val first = world(firstWorldId)
        val second = world()

        assertFalse(listener.cancelled(first, 0.0, 0.0))
        assertFalse(listener.cancelled(second, 0.0, 0.0))
        assertTrue(listener.cancelled(world(firstWorldId), 0.0, 0.0))
        assertTrue(listener.cancelled(second, 0.0, 0.0))
        assertEquals("BetterStructures radiusChunks=7 worlds=2 occupiedChunks=2", listener.diagnostics())
    }

    @Test
    fun `both sides of the square include seven chunks but not eight`() {
        val listener = BSListener()
        val world = world()

        assertFalse(listener.cancelled(world, 0.0, 0.0))
        for ((x, z) in listOf(7 to 0, -7 to 0, 0 to 7, 0 to -7, 7 to 7, -7 to -7)) {
            assertTrue(listener.cancelled(world, 16.0 * x, 16.0 * z))
        }
        // The rejected candidates above must not prevent acceptance at chunk 8.
        assertFalse(listener.cancelled(world, 128.0, 0.0))
        assertFalse(listener.cancelled(world, -128.0, 0.0))
        assertFalse(listener.cancelled(world, 0.0, 128.0))
        assertFalse(listener.cancelled(world, 0.0, -128.0))
    }

    @Test
    fun `already cancelled candidates leave no occupied chunk`() {
        val listener = BSListener()
        val world = world()
        val cancelled = BuildPlaceEvent(mockk<FitAnything>()).apply { isCancelled = true }
        listener.onStructureGen(cancelled)
        assertTrue(cancelled.isCancelled)
        assertEquals("BetterStructures radiusChunks=7 worlds=0 occupiedChunks=0", listener.diagnostics())
        assertFalse(listener.cancelled(world, 0.0, 0.0))

        val handler = BSListener::class.java.getMethod("onStructureGen", BuildPlaceEvent::class.java)
            .getAnnotation(EventHandler::class.java)
        assertEquals(EventPriority.HIGHEST, handler.priority)
        assertTrue(handler.ignoreCancelled)
    }

    @Test
    fun `only surface at or above Y 64 uses the spacing rule`() {
        val listener = BSListener()
        val world = world()

        assertFalse(listener.cancelled(world, 0.0, 0.0, y = 63.999))
        assertFalse(listener.cancelled(world, 0.0, 0.0, types = listOf(StructureType.UNDERGROUND_SHALLOW)))
        assertFalse(listener.cancelled(world, 0.0, 0.0, y = 64.0))
        assertTrue(listener.cancelled(world, 0.0, 0.0, types = listOf(StructureType.SURFACE, StructureType.UNDERGROUND_SHALLOW)))
        assertFalse(listener.cancelled(world, 0.0, 0.0, y = 63.999))
        assertFalse(listener.cancelled(world, 0.0, 0.0, types = listOf(StructureType.UNDERGROUND_SHALLOW)))
    }

    @Test
    fun `negative fractional block coordinates floor to the negative chunk`() {
        val listener = BSListener()
        val world = world()

        assertFalse(listener.cancelled(world, -0.01, -0.01))
        assertTrue(listener.cancelled(world, -128.0, -128.0))
        assertFalse(listener.cancelled(world, 112.0, 112.0))
    }

    @Test
    fun `checking spacing and accepting a candidate is atomic`() {
        val listener = BSListener()
        val world = world()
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

    // Strict double: touching any world method apart from the UUID fails the test.
    private fun world(id: UUID = UUID.randomUUID()): World = mockk {
        every { uid } returns id
    }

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

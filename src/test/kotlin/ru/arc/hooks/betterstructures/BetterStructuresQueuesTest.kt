package ru.arc.hooks.betterstructures

import com.magmaguy.betterstructures.BetterStructures
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginManager
import org.bukkit.scheduler.BukkitTask
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.ArrayDeque
import java.util.Queue
import java.util.concurrent.ConcurrentLinkedQueue

class BetterStructuresQueuesTest {
    // The compile-only API is 1.7.1. These private static fields match the deployed 2.7.17 layout.
    private object Schematic {
        class PasteOperation
        var pasteQueue: Queue<Any> = ConcurrentLinkedQueue()
        var activePasteOperation: PasteOperation? = null
        var isDistributedPasting = false
        var activePasteTask: BukkitTask? = null
    }

    private object TerrainScanQueue {
        val jobs: MutableMap<Any, Any> = linkedMapOf()
        val synchronousRequests = ArrayDeque<Any>()
    }

    private object NewChunkLoadEvent {
        val deferredNewChunks: MutableSet<Any> = linkedSetOf()
    }

    private val layout = mapOf(
        "com.magmaguy.betterstructures.worldedit.Schematic" to Schematic::class.java,
        "com.magmaguy.betterstructures.listeners.TerrainScanQueue" to TerrainScanQueue::class.java,
        "com.magmaguy.betterstructures.listeners.NewChunkLoadEvent" to NewChunkLoadEvent::class.java,
    )

    private fun read() = BetterStructuresQueues.snapshot("2.7.17", layout::getValue)

    @BeforeEach
    fun clearQueues() {
        Schematic.pasteQueue = ConcurrentLinkedQueue()
        Schematic.activePasteOperation = null
        Schematic.isDistributedPasting = false
        Schematic.activePasteTask = null
        TerrainScanQueue.jobs.clear()
        TerrainScanQueue.synchronousRequests.clear()
        NewChunkLoadEvent.deferredNewChunks.clear()
    }

    @Test
    fun `idle and busy snapshots report just the seven aggregates without taking any work`() {
        assertEquals(
            "BetterStructuresQueues pasteQueue=0 activePasteOperation=false isDistributedPasting=false " +
                "activePasteTask=false terrainScanJobs=0 synchronousRequests=0 deferredNewChunks=0", read(),
        )
        val work = object { override fun toString(): String = throw AssertionError("private payload") }
        Schematic.pasteQueue.add(work)
        Schematic.activePasteOperation = Schematic.PasteOperation()
        Schematic.isDistributedPasting = true
        Schematic.activePasteTask = mockk<BukkitTask>()
        repeat(2) { TerrainScanQueue.jobs[it] = work }
        repeat(3) { TerrainScanQueue.synchronousRequests.add(work) }
        repeat(4) { NewChunkLoadEvent.deferredNewChunks.add(it) }
        repeat(2) {
            assertEquals(
                "BetterStructuresQueues pasteQueue=1 activePasteOperation=true isDistributedPasting=true " +
                    "activePasteTask=true terrainScanJobs=2 synchronousRequests=3 deferredNewChunks=4", read(),
            )
        }
    }

    @Test
    fun `paste count never asks for size or visits more than the displayed lower bound`() {
        val queue = object : ConcurrentLinkedQueue<Any>() {
            var visited = 0
            override val size: Int get() = throw AssertionError("linear size")
            override fun iterator(): MutableIterator<Any> {
                val source = super.iterator()
                return object : MutableIterator<Any> by source {
                    override fun next(): Any {
                        visited++
                        return source.next()
                    }
                }
            }
        }
        Schematic.pasteQueue = queue
        for (total in listOf(255, 256, 4096)) {
            queue.clear()
            repeat(total) { queue.add(it) }
            queue.visited = 0
            assertEquals(if (total < 256) "pasteQueue=255" else "pasteQueue>=256", read().split(' ')[1])
            assertEquals(minOf(256, total), queue.visited)
        }
    }

    @Test
    fun `unknown versions and incompatible fields are unavailable rather than an empty snapshot`() {
        val unavailable = "BetterStructuresQueues=unavailable"
        assertEquals(unavailable, BetterStructuresQueues.snapshot("2.7.18") { throw AssertionError("unexpected lookup") })
        assertEquals(unavailable, BetterStructuresQueues.snapshot("2.7.17") { throw NoClassDefFoundError() })
        assertEquals(unavailable, BetterStructuresQueues.snapshot("2.7.17") { Any::class.java })
        Schematic.pasteQueue = ArrayDeque()
        assertEquals(unavailable, read())
    }

    @Test
    fun `reads only the enabled BetterStructures plugin on the main thread`() {
        mockkStatic(Bukkit::class) {
            val listener = BSListener()
            every { Bukkit.isPrimaryThread() } returns false
            assertNull(listener.queueDiagnostics())
            verify(exactly = 0) { Bukkit.getPluginManager() }
            val manager = mockk<PluginManager>()
            every { Bukkit.isPrimaryThread() } returns true
            every { Bukkit.getPluginManager() } returns manager
            every { manager.getPlugin("BetterStructures") } returns null
            assertNull(listener.queueDiagnostics())
            val other = mockk<Plugin>()
            every { other.isEnabled } returns true
            every { manager.getPlugin("BetterStructures") } returns other
            assertNull(listener.queueDiagnostics())
            verify(exactly = 0) { other.pluginMeta }
            val plugin = mockk<BetterStructures>()
            every { manager.getPlugin("BetterStructures") } returns plugin
            every { plugin.isEnabled } returns false
            assertNull(listener.queueDiagnostics())
            verify(exactly = 0) { plugin.pluginMeta }
            every { plugin.isEnabled } returns true
            every { plugin.pluginMeta.version } returns "1.7.1"
            assertEquals("BetterStructuresQueues=unavailable", listener.queueDiagnostics())
        }
    }
}

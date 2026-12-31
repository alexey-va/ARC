package ru.arc.garden

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.NamespacedKey
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.persistence.PersistentDataType
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.io.File

class GardenStoreTest : StringSpec({
    "a fresh store restores a saved bed and sprinkler from the chunk after the first store closes" {
        withGardenWorld {
            val bed = GardenBed(3, "quality_2", 7, GardenPlant("cherry", 5), 2)
            val sprinkler = GardenSprinkler("sprinkler_2", 4, 1)
            val other = pos.copy(x = -2)
            session { store, _ ->
                val data = checkNotNull(store.get(at))
                data.beds[pos] = bed
                data.sprinklers[other] = sprinkler
                store.save(chunk, data)
                store.loaded shouldBe 1
            }
            session { store, _ ->
                store.loaded shouldBe 1
                val restored = checkNotNull(store.get(at))
                restored.beds shouldBe mapOf(pos to bed)
                restored.sprinklers shouldBe mapOf(other to sprinkler)
                restored.beds.clear()
                restored.sprinklers.clear()
                store.save(chunk, restored)
                store.loaded shouldBe 0
                chunk.persistentDataContainer.has(key) shouldBe false
            }
        }
    }

    "deleting the last migrated bed keeps an empty marker across restarts even with the old file present" {
        withGardenWorld {
            mockkObject(LegacyGarden) {
                every { LegacyGarden.chunks(world.worldFolder, any()) } returns setOf(chunk.x to chunk.z)
                every { LegacyGarden.readIndexed(world.worldFolder, chunk.x, chunk.z) } returns
                    GardenChunk(mutableMapOf(pos to GardenBed(water = 3)))
                session { store, scheduler ->
                    store.migrating shouldBe 1
                    store.get(at) shouldBe null
                    scheduler.tick(2)
                    store.imported shouldBe 1
                    val data = checkNotNull(store.get(at))
                    data.beds.remove(pos) shouldBe GardenBed(water = 3)
                    store.save(chunk, data)
                    store.loaded shouldBe 0
                    chunk.persistentDataContainer.has(key) shouldBe true
                }
                session { store, scheduler ->
                    store.get(at) shouldBe GardenChunk()
                    scheduler.tick(2)
                    store.imported shouldBe 0
                    store.loaded shouldBe 0
                    store.failed shouldBe 0
                }
                verify(exactly = 1) { LegacyGarden.readIndexed(world.worldFolder, chunk.x, chunk.z) }
            }
        }
    }

    "an unknown PDC version blocks writes to that chunk and leaves its neighbour usable" {
        withGardenWorld {
            val bytes = GardenCodec.encode(GardenChunk()).also { it[3] = 3 }
            chunk.persistentDataContainer.set(key, PersistentDataType.BYTE_ARRAY, bytes)
            session { store, _ ->
                store.get(at) shouldBe null
                store.failed shouldBe 1
                shouldThrow<IllegalStateException> { store.save(chunk, GardenChunk()) }
                chunk.persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY) shouldBe bytes
                val next = GardenPos(0, pos.y, pos.z).at(world)
                val neighbour = next.chunk
                val data = checkNotNull(store.get(next))
                data.beds[GardenPos(next)] = GardenBed(water = 2)
                store.save(neighbour, data)
                store.loaded shouldBe 1
            }
        }
    }

    "two loaded minutes on either side of an unload yield one step and one minute after restart" {
        withGardenWorld {
            session { store, scheduler ->
                val ticks = mutableListOf<GardenChunk>()
                store.tick = { _, data -> ticks += data }
                val data = checkNotNull(store.get(at))
                data.beds[pos] = GardenBed(water = 2)
                store.save(chunk, data)
                scheduler.play(120 * 20)
                store.unload(ChunkUnloadEvent(chunk, true))
                world.unloadChunk(chunk.x, chunk.z, true) shouldBe true
                scheduler.play(3 * GROWTH_TICKS)
                ticks.size shouldBe 0
                store.loaded(ChunkLoadEvent(at.chunk, false))
                val restored = checkNotNull(store.get(at))
                restored.elapsedSeconds shouldBe 120
                scheduler.play(120 * 20)
                ticks.size shouldBe 1
                (ticks.single() === restored) shouldBe true
            }
            session { store, _ ->
                checkNotNull(store.get(at)).progressTicks shouldBe 60 * 20
            }
        }
    }

    "a queued growth step survives unload exactly once and only ticks the replacement state" {
        withGardenWorld {
            session { store, scheduler ->
                val ticks = mutableListOf<GardenChunk>()
                store.tick = { _, data -> ticks += data }
                val original = checkNotNull(store.get(at))
                original.beds[pos] = GardenBed(water = 2)
                store.save(chunk, original)
                scheduler.play(GROWTH_TICKS)
                store.unload(ChunkUnloadEvent(chunk, true))
                world.unloadChunk(chunk.x, chunk.z, true) shouldBe true
                scheduler.tick()
                ticks.size shouldBe 0
                store.loaded shouldBe 0
                store.get(at) shouldBe null
                world.isChunkLoaded(chunk.x, chunk.z) shouldBe false

                store.loaded(ChunkLoadEvent(at.chunk, false))
                store.loaded shouldBe 1
                val restored = checkNotNull(store.get(at))
                restored shouldBe original
                store.save(at.chunk, restored)
                scheduler.play(1)
                ticks.size shouldBe 1
                (ticks.single() === restored) shouldBe true
                scheduler.play(GROWTH_TICKS)
                ticks.size shouldBe 2
                (ticks.last() === restored) shouldBe true
            }
        }
    }

    "reindexing retains fractional progress, cancels the old timer and fences an in-flight restart" {
        withGardenWorld {
            session { store, scheduler ->
                val ticks = mutableListOf<GardenChunk>()
                store.tick = { _, data -> ticks += data }
                val data = checkNotNull(store.get(at))
                data.beds[pos] = GardenBed(water = 3)
                store.save(chunk, data)
                scheduler.play(120 * 20 + 7)
                store.reload()
                store.reload()
                store.get(at) shouldBe null
                scheduler.tick(3)
                val restored = checkNotNull(store.get(at))
                restored.elapsedSeconds shouldBe 120
                restored.elapsedTicks shouldBe 7
                store.loaded shouldBe 1
                scheduler.pendingCount() shouldBe 1
                scheduler.play(60 * 20 - 7)
                ticks.size shouldBe 0
                scheduler.play(1)
                ticks.size shouldBe 1
                (ticks.single() === restored) shouldBe true
                store.close()
                scheduler.pendingCount() shouldBe 0
                store.loaded shouldBe 0
                store.get(at) shouldBe null
            }
        }
    }

    "a damaged negative region isolates missing records while valid PDC in both regions survives a rescan" {
        withGardenWorld {
            val file = world.worldFolder.resolve("customcrops/r.-1.-1.mcc")
            file.parentFile.mkdirs()
            file.writeBytes(byteArrayOf(1))
            val oldBed = GardenChunk(mutableMapOf(pos to GardenBed(water = 1)))
            chunk.persistentDataContainer.set(key, PersistentDataType.BYTE_ARRAY, GardenCodec.encode(oldBed))
            val blocked = pos.copy(x = -17).at(world)
            val blockedChunk = blocked.chunk
            val other = pos.copy(x = 0)
            val neighbour = other.at(world).chunk
            val record = GardenChunk(mutableMapOf(other to GardenBed(water = 2)))
            neighbour.persistentDataContainer.set(key, PersistentDataType.BYTE_ARRAY, GardenCodec.encode(record))
            session { store, scheduler ->
                store.failed shouldBe 1
                store.loaded shouldBe 2
                store.get(other.at(world)) shouldBe record
                store.get(blocked) shouldBe null
                shouldThrow<IllegalStateException> { store.save(blockedChunk, GardenChunk()) }
                blockedChunk.persistentDataContainer.has(key) shouldBe false
                val valid = checkNotNull(store.get(at))
                valid shouldBe oldBed
                valid.beds.clear()
                store.save(chunk, valid)
                chunk.persistentDataContainer.has(key) shouldBe true
                file.delete() shouldBe true
                store.reload()
                scheduler.tick(3)
                store.failed shouldBe 0
                store.get(blocked) shouldBe GardenChunk()
                store.get(at) shouldBe GardenChunk()
                store.get(other.at(world)) shouldBe record
            }
        }
    }

    "an unavailable legacy index still opens native records and refuses unverified empty land" {
        withGardenWorld {
            val saved = GardenChunk(mutableMapOf(pos to GardenBed(water = 2)))
            chunk.persistentDataContainer.set(key, PersistentDataType.BYTE_ARRAY, GardenCodec.encode(saved))
            val empty = pos.copy(x = 0).at(world)
            val missing = empty.chunk
            mockkObject(LegacyGarden) {
                every { LegacyGarden.chunks(world.worldFolder, any()) } throws NoClassDefFoundError("missing index reader")
                session { store, _ ->
                    store.failed shouldBe 1
                    store.get(at) shouldBe saved
                    store.get(empty) shouldBe null
                    shouldThrow<IllegalStateException> { store.save(missing, GardenChunk()) }
                    missing.persistentDataContainer.has(key) shouldBe false
                }
            }
        }
    }

    "a missing decoder dependency releases the pending import and leaves the original unacknowledged" {
        withGardenWorld {
            mockkObject(LegacyGarden) {
                every { LegacyGarden.chunks(world.worldFolder, any()) } returns setOf(chunk.x to chunk.z)
                every { LegacyGarden.readIndexed(world.worldFolder, chunk.x, chunk.z) } throws
                    NoClassDefFoundError("missing decoder")
                session { store, scheduler ->
                    store.migrating shouldBe 1
                    scheduler.tick(2)
                    store.migrating shouldBe 0
                    store.failed shouldBe 1
                    store.get(at) shouldBe null
                    chunk.persistentDataContainer.has(key) shouldBe false
                }
            }
        }
    }
})

private fun withGardenWorld(check: GardenStoreFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper -> GardenStoreFixture(paper).check() }
}

private class GardenStoreFixture(paper: MockBukkitTestRuntime) {
    private val plugin = paper.createSimplePlugin("GardenTest")
    // MockBukkit implements chunk PDC and unload/save, but leaves getWorldFolder unimplemented.
    val world = object : WorldMock() {
        override fun getWorldFolder(): File = plugin.dataFolder
    }.apply {
        name = "vanilla"
        paper.server.addWorld(this)
    }
    val pos = GardenPos(-1, 64, -17)
    val at = pos.at(world)
    val chunk = at.chunk
    val key = NamespacedKey("arcgarden", "beds")

    fun TestTaskScheduler.play(ticks: Long) {
        repeat(ticks.toInt()) {
            world.gameTime++
            tick()
        }
    }

    fun session(check: (GardenStore, TestTaskScheduler) -> Unit) {
        val scheduler = TestTaskScheduler()
        LifecycleTaskScope(scheduler).use { tasks ->
            BudgetedTaskQueue(tasks, nanoTime = { 0L }).use { work ->
                val store = GardenStore(plugin, tasks, work)
                store.open(world)
                scheduler.tick(3) // Index read, owning-thread handoff and initial chunk scan.
                try { check(store, scheduler) } finally { store.close() }
            }
        }
    }
}

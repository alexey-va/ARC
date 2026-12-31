package ru.arc.garden

import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldLoadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import java.io.File
import java.util.UUID

/** Loaded state is owned by the main thread. A successful old import always leaves a PDC marker,
 * even when the last plant is removed. Never force-load a chunk to grow a plant or to migrate it. */
internal class GardenStore(
    private val plugin: Plugin,
    private val tasks: LifecycleTaskScope,
    private val work: BudgetedTaskQueue,
) : Listener {
    private val key = NamespacedKey("arcgarden", "beds")
    private class Active(val chunk: Chunk, val data: GardenChunk) {
        // World game time counts ticks, independent of the daylight cycle or wall-clock time.
        var due = chunk.world.gameTime + GROWTH_TICKS - data.progressTicks
        var timer: ScheduledTask? = null

        fun snapshot() {
            val remaining = (due - chunk.world.gameTime).coerceIn(0L, GROWTH_TICKS)
            data.progressTicks = (GROWTH_TICKS - remaining).toInt()
        }
    }

    private class Index {
        var old: Set<Pair<Int, Int>>? = null
        var badRegions: Set<Pair<Int, Int>> = emptySet()
        var failed = false
        val active = mutableMapOf<Long, Active>()
        val pending = mutableMapOf<Long, Any>()
        val errors = mutableSetOf<Long>()

        fun blocked(chunk: Chunk) = failed || (chunk.x shr 5 to (chunk.z shr 5)) in badRegions
    }
    private val worlds = mutableMapOf<UUID, Index>()
    val failed get() = worlds.values.sumOf { it.errors.size + it.badRegions.size + if (it.failed) 1 else 0 }
    val migrating get() = worlds.values.sumOf { it.pending.size }
    val loaded get() = worlds.values.sumOf { it.active.size }
    var imported = 0
        private set
    lateinit var tick: (World, GardenChunk) -> Unit

    private fun <T> read(folder: File, operation: (File) -> T, done: (Result<T>) -> Unit) {
        val token = tasks.token()
        tasks.runAsync(token) {
            val result = try { Result.success(operation(folder)) }
            catch (e: Exception) { Result.failure(e) }
            catch (e: LinkageError) { Result.failure(e) }
            tasks.runSync(token) { done(result) }
        }
    }

    fun open(world: World) {
        if (!gardenWorld(world) || world.uid in worlds) return
        val index = Index()
        worlds[world.uid] = index
        read(world.worldFolder, { folder ->
            val bad = mutableSetOf<Pair<Int, Int>>()
            val old = LegacyGarden.chunks(folder) { x, z -> bad += x to z }
            old to bad
        }) { result ->
            if (worlds[world.uid] !== index) return@read
            val (old, bad) = result.getOrElse {
                index.failed = true
                plugin.logger.severe("Cannot index old garden in ${world.name}: ${it.javaClass.simpleName}")
                emptySet<Pair<Int, Int>>() to emptySet<Pair<Int, Int>>()
            }
            index.old = old
            index.badRegions = bad
            if (bad.isNotEmpty()) plugin.logger.severe(
                "Cannot index ${bad.size} old garden regions in ${world.name}. Only existing PDC records are available there."
            )
            val chunks = world.loadedChunks.iterator()
            if (chunks.hasNext()) work.submit({ worlds[world.uid] === index }) {
                val chunk = chunks.next()
                if (chunk.isLoaded) load(chunk)
                !chunks.hasNext()
            }
        }
    }

    @EventHandler fun worldLoad(event: WorldLoadEvent) = open(event.world)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun worldUnload(event: WorldUnloadEvent) { worlds.remove(event.world.uid)?.let(::stop) }
    @EventHandler fun loaded(event: ChunkLoadEvent) { load(event.chunk) }
    @EventHandler(priority = EventPriority.MONITOR)
    fun unload(event: ChunkUnloadEvent) {
        val index = worlds[event.world.uid] ?: return
        val address = event.chunk.chunkKey
        index.active.remove(address)?.let(::checkpoint)
        index.pending.remove(address)
        index.errors.remove(address)
    }

    fun reload() {
        close()
        plugin.server.worlds.forEach(::open)
    }

    fun close() {
        worlds.values.forEach(::stop)
        worlds.clear()
    }

    private fun stop(index: Index) {
        index.active.values.forEach(::checkpoint)
        index.active.clear()
        index.pending.clear()
    }

    private fun checkpoint(active: Active) {
        active.timer?.cancel()
        if (!active.chunk.isLoaded) return
        active.snapshot()
        try {
            write(active.chunk, active.data)
        } catch (e: Exception) {
            plugin.logger.severe("Cannot save garden timer in ${active.chunk.world.name}: ${e.javaClass.simpleName}")
        }
    }

    /** null means unavailable or still importing. Never treat it as an unused bed. */
    fun get(at: Location): GardenChunk? {
        val world = at.world ?: return null
        if (!world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return null
        return load(at.chunk)
    }

    private fun load(chunk: Chunk): GardenChunk? {
        val index = worlds[chunk.world.uid] ?: return null
        val keyId = chunk.chunkKey
        index.active[keyId]?.let { return it.data }
        val old = index.old ?: return null
        if (keyId in index.errors || keyId in index.pending) return null
        val pdc = chunk.persistentDataContainer
        val x = chunk.x
        val z = chunk.z
        if (pdc.has(key)) {
            val data = try {
                GardenCodec.decode(requireNotNull(pdc.get(key, PersistentDataType.BYTE_ARRAY)), x, z)
            } catch (e: Exception) {
                fault(index, keyId, e)
                return null
            }
            if (data.beds.isNotEmpty() || data.sprinklers.isNotEmpty()) activate(chunk, index, data)
            return data
        }
        if (index.blocked(chunk)) return null
        if ((x to z) !in old) return GardenChunk()
        val token = Any()
        index.pending[keyId] = token
        val world = chunk.world
        read(world.worldFolder, { folder ->
            val data = LegacyGarden.readIndexed(folder, x, z)
            GardenCodec.decode(GardenCodec.encode(data), x, z)
        }) { result ->
            if (worlds[world.uid] !== index || !index.pending.remove(keyId, token) || !chunk.isLoaded) return@read
            val data = result.getOrElse { fault(index, keyId, it); return@read }
            if (!chunk.persistentDataContainer.has(key)) {
                save(chunk, data)
                imported++
            }
        }
        return null
    }

    private fun fault(index: Index, id: Long, failure: Throwable) {
        if (index.errors.add(id)) plugin.logger.severe(
            "Cannot read garden chunk. Leaving the original untouched (${failure.javaClass.simpleName})."
        )
    }

    fun save(chunk: Chunk, data: GardenChunk) {
        val index = requireNotNull(worlds[chunk.world.uid])
        val old = checkNotNull(index.old)
        check(chunk.isLoaded && chunk.chunkKey !in index.errors && chunk.chunkKey !in index.pending)
        val blocked = index.blocked(chunk)
        check(!blocked || chunk.persistentDataContainer.has(key))
        val active = index.active[chunk.chunkKey]
        check(active == null || active.data === data)
        val empty = data.beds.isEmpty() && data.sprinklers.isEmpty()
        if (empty) data.progressTicks = 0 else active?.snapshot()
        if (empty && !blocked && (chunk.x to chunk.z) !in old) chunk.persistentDataContainer.remove(key)
        else write(chunk, data)
        if (empty) index.active.remove(chunk.chunkKey)?.timer?.cancel()
        else if (active == null) activate(chunk, index, data)
    }

    private fun write(chunk: Chunk, data: GardenChunk) {
        chunk.persistentDataContainer.set(key, PersistentDataType.BYTE_ARRAY, GardenCodec.encode(data))
    }

    private fun activate(chunk: Chunk, index: Index, data: GardenChunk) {
        val active = Active(chunk, data)
        index.active[chunk.chunkKey] = active
        schedule(index, active)
    }

    private fun schedule(index: Index, active: Active) {
        val chunk = active.chunk
        val world = chunk.world
        val address = chunk.chunkKey
        fun current() = worlds[world.uid] === index && index.active[address] === active && chunk.isLoaded
        fun enqueue() {
            work.submit(::current) {
                try {
                    if (world.gameTime >= active.due) {
                        // Charge queue latency to the next interval, keeping at most one overdue step.
                        active.due = maxOf(active.due + GROWTH_TICKS, world.gameTime + 1)
                        active.snapshot()
                        tick(world, active.data)
                    }
                } finally {
                    if (current()) schedule(index, active)
                }
                true
            }
        }
        val remaining = active.due - world.gameTime
        if (remaining <= 0) enqueue()
        else active.timer = tasks.runLater(remaining) { if (current()) enqueue() }
    }
}

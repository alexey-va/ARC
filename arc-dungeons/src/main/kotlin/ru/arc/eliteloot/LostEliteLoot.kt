package ru.arc.eliteloot

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Item
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.ItemDespawnEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.entity.ItemSpawnEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.EntitiesLoadEvent
import org.bukkit.event.world.EntitiesUnloadEvent
import org.bukkit.event.world.WorldLoadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.paper.api.ArcNativeCleanupService
import ru.arc.paper.chunk.PaperChunkKey
import ru.arc.paper.chunk.PaperChunkTicketAcquireResult
import ru.arc.paper.chunk.PaperChunkTicketLease
import ru.arc.paper.chunk.PaperChunkTicketRegistry
import ru.arc.logging.ArcLogging as Logging
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

private const val CONVERSION_WORLD = "elitemobs_blueprint_conversion"
private val studioKey = Regex("iris-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

/** Iris is optional. Only its active Studio generator can exempt a temporary key on a full server. */
internal fun irisStudio(world: World): Boolean {
    val key = world.key
    if (key.namespace != "iris" || !studioKey.matches(key.key)) return false
    val generator = world.generator ?: return false
    if (generator.javaClass.name != "art.arcane.iris.platform.generation.BukkitChunkGenerator") return false
    return try {
        generator.javaClass.getMethod("isStudio").invoke(generator) == true
    } catch (_: ReflectiveOperationException) {
        false
    } catch (_: LinkageError) {
        false
    }
}

internal fun lostLootMobSource(source: String?, template: String): Boolean {
    val parts = template.split("\$mob", limit = 2)
    return source != null && parts.size == 2 && source.startsWith(parts[0]) && source.endsWith(parts[1]) &&
        source.length > parts[0].length + parts[1].length
}

/** Native capture is sliced; only a verified journal record permits removal of that exact entity. */
internal class LostEliteLoot(
    private val server: Server,
    private val outbox: LostLootOutbox,
    private val nativeWork: BudgetedTaskQueue,
    private val nativeCleanup: ArcNativeCleanupService,
    private val tickets: PaperChunkTicketRegistry,
    private val protection: LostLootProtection,
    private val isElite: (ItemStack) -> Boolean,
    private val mobSource: () -> String,
    private val nativePrice: (ItemStack) -> Double? = { null },
    private val now: () -> Long = System::currentTimeMillis,
    private val localDungeons: Boolean = true,
    private val studio: (World) -> Boolean = ::irisStudio,
) : Listener, AutoCloseable {
    private class Tracked(
        val item: Item, val key: PaperChunkKey, val chunk: ChunkVisit, val world: WorldVisit,
        var requested: Boolean = false,
    ) {
        var lease: PaperChunkTicketLease? = null
        var pending: CompletableFuture<LostLootRecord>? = null
        var retryAt = 0L
    }
    private class WorldCapture { var scanned = false; var scan: CompletableFuture<Unit>? = null }

    // Identity distinguishes visits even when Paper reloads the same world UUID and chunk coordinates.
    private class ChunkVisit
    private class WorldVisit {
        val chunks = mutableMapOf<PaperChunkKey, ChunkVisit>()
        var capture: WorldCapture? = null
        var itemCount = 0
        var pendingEntityLoads = 0

        fun chunk(key: PaperChunkKey): ChunkVisit = chunks.getOrPut(key, ::ChunkVisit)
    }

    private val tasks = LifecycleTaskScope()
    private var tracked = ConcurrentHashMap<UUID, Tracked>()
    private var quick = ConcurrentHashMap<UUID, Tracked>()
    private val worlds = mutableMapOf<UUID, WorldVisit>()
    private val departed = mutableSetOf<UUID>()
    private val incidents = mutableSetOf<String>()
    private var ticketFailure: Throwable? = null
    private var sweep: CompletableFuture<Unit>? = null
    private var quickSweep: CompletableFuture<Unit>? = null
    private var closed = false
    private var started = false
    private val ready = CompletableFuture<Void>()
    private var completion: CompletableFuture<Void>? = null

    /** Called only after both the continuity guard and this consumer listener are registered. */
    fun start(): CompletableFuture<Void> {
        if (started) return ready.copy()
        started = true
        protection.starting()
        try {
            outbox.start().join()
            protection.attach(outbox.index)
            ready.complete(null)
        } catch (failure: Throwable) {
            ready.completeExceptionally(failure)
            Logging.error("LostEliteLoot local journal unavailable; bound loot remains protected", failure)
        }
        if (localDungeons) scanLoadedWorlds()
        reconcileKnownItems()
        tasks.runTimer(20, 20) { scheduleSweep(false); outbox.publishPending() }
        tasks.runTimer(1, 1) { if (quick.isNotEmpty()) scheduleSweep(true) }
        return ready.copy()
    }

    fun ready(): CompletableFuture<Void> = ready.copy()

    internal fun owner(item: Item): UUID? {
        val owner = nativeBoundOwner(item) ?: return null
        val stack = item.itemStack
        if (!isElite(stack)) return null
        return owner.takeIf {
            lostLootMobSource(stack.itemMeta?.persistentDataContainer?.get(lostLootSourceKey, PersistentDataType.STRING), mobSource())
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun manuallyDropped(event: PlayerDropItemEvent) {
        event.itemDrop.persistentDataContainer.set(lostLootManualKey, PersistentDataType.BYTE, 1)
        tracked[event.itemDrop.uniqueId]?.let { forget(event.itemDrop.uniqueId, it) }
    }

    // Paper reports individual additions for loaded entities as well as fresh drops.
    // No entity-list snapshots or per-chunk jobs are needed on the portable backend.
    @EventHandler(priority = EventPriority.MONITOR)
    fun enteredWorld(event: EntityAddToWorldEvent) {
        val item = event.entity as? Item ?: return
        val world = event.world
        if (closed || (localDungeons && !studio(world)) || server.getWorld(world.uid) !== world) return
        track(item)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun spawned(event: ItemSpawnEvent) {
        if (closed) return
        // Source/soulbind metadata is finished after this event. Inspect it on the next native slice.
        track(event.entity)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun ownerLeft(event: PlayerQuitEvent) {
        if (!closed && tracked.isNotEmpty()) { departed.add(event.player.uniqueId); scheduleSweep(false) }
    }
    @EventHandler(priority = EventPriority.MONITOR)
    fun ownerJoined(event: PlayerJoinEvent) { departed.remove(event.player.uniqueId) }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun despawn(event: ItemDespawnEvent) {
        if (closed || (owner(event.entity) == null && !protection.locked(event.entity))) return
        event.isCancelled = true
        capture(event.entity)
    }

    /** Admission only; no encoding, disk access or worker wait is performed by this callback. */
    internal fun capture(item: Item) {
        if (closed || item.isDead || !item.isValid) return
        track(item, requested = true)?.let { it.retryAt = 0 }
    }

    private fun track(
        item: Item,
        key: PaperChunkKey = item.location.let { PaperChunkKey(item.world.uid, it.blockX shr 4, it.blockZ shr 4) },
        requested: Boolean = false,
    ): Tracked? {
        if (closed) return null
        val world = worlds.getOrPut(key.worldId, ::WorldVisit)
        val chunk = world.chunk(key)
        val id = item.uniqueId
        tracked[id]?.let { old ->
            if (old.item === item && old.key == key && old.world === world && old.chunk === chunk) {
                old.requested = old.requested || requested
                quick[id] = old
                return old
            }
            forget(id, old)
        }
        val value = Tracked(item, key, chunk, world, requested)
        tracked[id] = value
        quick[id] = value
        world.itemCount++
        protection.observed(key.worldId, id)
        return value
    }

    private fun scheduleSweep(fast: Boolean) {
        if (closed || tracked.isEmpty() || outbox.state == LostLootOutbox.State.STARTING) return
        if ((if (fast) quickSweep else sweep)?.isDone == false) return
        val cursor = (if (fast) quick else tracked).entries.iterator()
        val result = nativeWork.submit({ !closed }) {
            if (!cursor.hasNext()) true
            else { val entry = cursor.next(); process(entry.key, entry.value); false }
        }
        if (fast) quickSweep = result else sweep = result
        result.whenComplete { _, failure ->
            if (failure != null && !closed && failure !is CancellationException)
                Logging.error("LostEliteLoot native sweep failed; items retained", failure)
        }
    }

    private fun current(id: UUID, entry: Tracked): Boolean = tracked[id] === entry &&
        worlds[entry.key.worldId] === entry.world && entry.world.chunks[entry.key] === entry.chunk

    private fun process(id: UUID, entry: Tracked) {
        if (tracked[id] !== entry) return
        // The unload callback invalidates the visit without retaining its old entity list.
        if (!current(id, entry)) { forget(id, entry); return }
        val world = server.getWorld(entry.key.worldId)
        if (world == null || !world.isChunkLoaded(entry.key.x, entry.key.z)) { forget(id, entry); return }
        val item = entry.item
        if (item.isDead || !item.isValid) { forget(id, entry); return }
        val position = item.location
        val actualKey = PaperChunkKey(item.world.uid, position.blockX shr 4, position.blockZ shr 4)
        if (actualKey != entry.key) {
            // Motion/teleports transfer retention before any new snapshot is admitted. A late
            // completion belongs to the old identity; the shared UUID index reconciles this one.
            track(item, actualKey, requested = entry.requested)
            return
        }
        val record = outbox.entry(id.toString())
        if (record?.certain == true) { item.remove(); forget(id, entry); return }
        val owner = record?.record?.owner?.let(UUID::fromString) ?: owner(item)
        if (owner == null) {
            if (protection.locked(item)) return // Unknown/corrupt owned record stays protected, never silently released.
            forget(id, entry)
            return
        }
        if (entry.lease == null) {
            // addPluginChunkTicket may load a chunk. The isChunkLoaded check and acquire run in
            // this same native quantum, strictly before the unload event can interleave.
            when (val acquired = tickets.acquire(entry.key)) {
                is PaperChunkTicketAcquireResult.Acquired -> entry.lease = acquired.lease
                is PaperChunkTicketAcquireResult.Failed -> { incident("ticket:$id", acquired.failure); return }
                else -> return
            }
        }
        entry.pending?.let { pending ->
            if (!pending.isDone) return
            entry.pending = null
            try {
                pending.join() // Already completed; never waits for a worker-held lock or I/O.
                if (current(id, entry) && outbox.entry(id.toString())?.certain == true) {
                    item.remove(); forget(id, entry); recovered("capture:$id")
                }
            } catch (failure: Throwable) {
                incident("capture:$id", failure)
                entry.retryAt = now() + 30_000L
            }
            return
        }
        if (outbox.state != LostLootOutbox.State.READY || now() < entry.retryAt) return
        val player = server.getPlayer(owner)
        val abandoned = owner in departed || player == null || !player.isOnline || player.world.uid != entry.key.worldId ||
            player.location.distanceSquared(item.location) > 64.0 * 64.0
        if (!entry.requested && entry.world.capture == null && !abandoned) { quick.remove(id, entry); return }
        try {
            freeze(item)
            val stack = item.itemStack.clone()
            val snapshot = LostLootCapture(id.toString(), owner.toString(), stack.serializeAsBytes(), now(), nativePrice(stack))
            entry.pending = outbox.capture(snapshot)
            quick[id] = entry
        } catch (failure: Throwable) {
            incident("capture:$id", failure)
            entry.retryAt = now() + 30_000L
        }
    }

    private fun freeze(item: Item) {
        item.persistentDataContainer.set(lostLootCaptureKey, PersistentDataType.BYTE, 1)
        item.setCanPlayerPickup(false); item.setCanMobPickup(false); item.setWillAge(false)
        item.isInvulnerable = true; item.setGravity(false); item.velocity = org.bukkit.util.Vector()
    }

    private fun forget(id: UUID, entry: Tracked) {
        if (!tracked.remove(id, entry)) return
        quick.remove(id, entry)
        entry.world.itemCount--
        protection.retired(entry.key.worldId, id)
        try { entry.lease?.close() } catch (failure: Throwable) {
            if (ticketFailure == null) ticketFailure = failure
            incident("ticket-release:$id", failure)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun loaded(event: EntitiesLoadEvent) {
        if (closed || !localDungeons) return
        val nativeWorld = event.world
        if (studio(nativeWorld) || server.getWorld(nativeWorld.name) !== nativeWorld) return
        val key = PaperChunkKey(nativeWorld.uid, event.chunk.x, event.chunk.z)
        val world = worlds.getOrPut(key.worldId, ::WorldVisit)
        val chunk = ChunkVisit()
        world.chunks[key] = chunk
        if (nativeWorld.name == CONVERSION_WORLD && event.entities.none { it is Item }) return
        val cursor = event.entities.iterator()
        world.pendingEntityLoads++
        nativeWork.submit({ !closed && worlds[key.worldId] === world && world.chunks[key] === chunk }) {
            if (!cursor.hasNext() || !nativeWorld.isChunkLoaded(key.x, key.z)) true
            else { val entity = cursor.next(); if (entity is Item) track(entity, key); false }
        }.whenComplete { _, failure ->
            world.pendingEntityLoads--
            if (failure != null && failure !is CancellationException && !closed)
                Logging.error("LostEliteLoot loaded-entity reconciliation was not admitted", failure)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun entitiesUnloading(event: EntitiesUnloadEvent) {
        val nativeWorld = event.world
        if (closed || server.getWorld(nativeWorld.name) !== nativeWorld) return
        val key = PaperChunkKey(nativeWorld.uid, event.chunk.x, event.chunk.z)
        worlds[key.worldId]?.chunks?.remove(key)
        // Paper emits this after entities become inaccessible, before ChunkUnloadEvent (which
        // is not cancellable). Never serialize/capture or retain that stale list asynchronously.
        // Vanilla retains the physical copy; the UUID index suppresses it on a later load.
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun worldUnloading(event: WorldUnloadEvent) {
        val nativeWorld = event.world
        if (closed || server.getWorld(nativeWorld.name) !== nativeWorld) return
        val id = nativeWorld.uid
        if (!localDungeons || studio(nativeWorld)) {
            // The journal and item source may both lag ItemSpawnEvent. Only recheck
            // admitted identities, including any not yet rebound after hotload.
            for (itemId in protection.observedIn(id)) {
                val entry = reconcileItem(itemId, id) ?: continue
                val item = entry.item
                if (item.world !== nativeWorld || !item.isValid || item.isDead) continue
                if (entry.pending == null && !protection.locked(item) && owner(item) == null) continue
                // This attempt owns only drops already present. The caller may
                // abandon its close, so never latch a world-wide capture flag here.
                entry.requested = true
                event.isCancelled = true
            }
            if (event.isCancelled) scheduleSweep(false)
            return
        }
        val world = worlds.getOrPut(id, ::WorldVisit)
        // EliteMobs 10.9.17 creates this scratch world and unloads it in the same tick.
        // Cancelling that single attempt blocks every subsequent blueprint conversion.
        if (nativeWorld.name == CONVERSION_WORLD && world.itemCount == 0 &&
            world.pendingEntityLoads == 0 && nativeWorld.players.isEmpty()) return
        val barrier = world.capture ?: WorldCapture().also { world.capture = it }
        if (barrier.scanned && world.pendingEntityLoads == 0 && world.itemCount == 0) return
        event.isCancelled = true
        if (barrier.scan == null || barrier.scan?.isCompletedExceptionally == true) {
            val scan = scanWorld(nativeWorld, force = true)
            barrier.scan = scan
            scan.whenCompleteSync(tasks) { _, failure ->
                if (!closed && worlds[id] === world && world.capture === barrier) {
                    if (failure == null) { barrier.scanned = true; scheduleSweep(false) }
                    else incident("world:$id", failure)
                }
            }
        }
        scheduleSweep(false)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun worldUnloaded(event: WorldUnloadEvent) {
        val world = event.world
        if (closed || server.getWorld(world.name) !== world) return
        val retired = worlds.remove(world.uid) ?: return
        incidents.remove("world:${world.uid}")
        if (retired.itemCount != 0) scheduleSweep(false)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun worldLoaded(event: WorldLoadEvent) {
        val world = event.world
        if (server.getWorld(world.name) === world) worlds[world.uid]?.capture = null
    }

    private fun reconcileItem(id: UUID, priorWorld: UUID? = null): Tracked? {
        val entry = tracked[id] ?: (server.getEntity(id) as? Item)?.let { track(it) }
        if (priorWorld != null && priorWorld != entry?.key?.worldId) protection.retired(priorWorld, id)
        return entry
    }

    /** Rebind only known UUIDs after hotload. Server.getEntity never requests an unloaded chunk. */
    private fun reconcileKnownItems() {
        val active = protection.observedIds()
        val journal = if (localDungeons) emptyList<String>().iterator() else outbox.index.ids()
        if (!active.hasNext() && !journal.hasNext()) return
        nativeWork.submit({ !closed }) {
            when {
                active.hasNext() -> {
                    val (world, id) = active.next()
                    reconcileItem(id, world)
                }
                journal.hasNext() -> reconcileItem(UUID.fromString(journal.next()))
                else -> return@submit true
            }
            false
        }.whenComplete { _, failure ->
            if (failure != null && !closed && failure !is CancellationException)
                Logging.error("LostEliteLoot item reconciliation was not admitted", failure)
        }
    }

    private fun scanLoadedWorlds() {
        val worlds = server.worlds.iterator()
        nativeWork.submit({ !closed }) {
            if (!worlds.hasNext()) true
            else { scanWorld(worlds.next()); false }
        }
    }

    private fun scanWorld(world: World, force: Boolean = false): CompletableFuture<Unit> {
        if (studio(world) || server.getWorld(world.name) !== world) return CompletableFuture.completedFuture(Unit)
        val worldId = world.uid
        val visit = worlds.getOrPut(worldId, ::WorldVisit)
        val steps = sequence {
            // These two Paper getters create native snapshots atomically; each is one quantum.
            // All classification, metadata inspection and reconciliation after them is sliced.
            val chunks = world.loadedChunks
            yield(Unit)
            for (chunk in chunks) {
                val key = PaperChunkKey(worldId, chunk.x, chunk.z)
                if (!world.isChunkLoaded(key.x, key.z) || !chunk.isEntitiesLoaded) { yield(Unit); continue }
                val chunkVisit = visit.chunk(key)
                val entities = chunk.entities
                yield(Unit)
                for (entity in entities) {
                    if (visit.chunks[key] !== chunkVisit || !world.isChunkLoaded(key.x, key.z)) break
                    if (entity is Item) track(entity, key, requested = force)
                    yield(Unit)
                }
            }
        }.iterator()
        return nativeWork.submit({ !closed && worlds[worldId] === visit }) {
            if (!steps.hasNext()) true else { steps.next(); false }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun merge(event: ItemMergeEvent) {
        if (protection.locked(event.entity) || protection.locked(event.target) || owner(event.entity) != null || owner(event.target) != null)
            event.isCancelled = true
    }

    private fun incident(key: String, failure: Throwable) {
        if (incidents.add(key)) Logging.error("LostEliteLoot operation={} retry=retained", key, failure)
    }
    private fun recovered(key: String) { if (incidents.remove(key)) Logging.info("LostEliteLoot recovered operation={}", key) }

    private var storageCompletion = CompletableFuture.completedFuture<Void>(null)
    fun storageDrained(): CompletableFuture<Void> = storageCompletion.copy()

    /** Host-owned ticket retirement survives consumer disable and waits for accepted local writes. */
    fun closeAsync(finalizer: () -> Unit = {}): CompletableFuture<Void> {
        completion?.let { return it.copy() }
        closed = true
        protection.starting()
        ready.completeExceptionally(CancellationException("Lost loot capture stopped"))
        tasks.close()
        val old = tracked.values.iterator()
        tracked = ConcurrentHashMap(); quick = ConcurrentHashMap()
        worlds.clear()
        val storage = outbox.closeAsync(finalizer)
        storageCompletion = storage
        var releaseFailure: Throwable? = ticketFailure
        val native = if (!old.hasNext()) {
            // The host queue may already be stopped. Storage still drains through allOf below.
            releaseFailure?.let { CompletableFuture.failedFuture<Void>(it) } ?: CompletableFuture.completedFuture<Void>(null)
        } else try {
            nativeCleanup.submit("lost-loot-chunk-tickets") {
                if (!storage.isDone) false
                else if (old.hasNext()) {
                    try { old.next().lease?.close() } catch (failure: Throwable) {
                        if (releaseFailure == null) releaseFailure = failure
                        else if (releaseFailure !== failure) releaseFailure.addSuppressed(failure)
                    }
                    false
                } else { releaseFailure?.let { throw it }; true }
            }.toCompletableFuture()
        } catch (failure: Throwable) { CompletableFuture.failedFuture<Void>(failure) }
        val result = CompletableFuture.allOf(storage, native)
        completion = result
        return result.copy()
    }
    override fun close() { closeAsync() }
}

package ru.arc.enchanting

import org.bukkit.Chunk
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Ageable
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.paper.api.ArcNativeCleanupService
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.particle.PaperViewerParticles
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.function.BooleanSupplier
import java.util.logging.Level

internal fun enchantmentFindReward(roll: Double, boxPercent: Double, keyPercent: Double): EnchantmentFindReward? {
    require(roll.isFinite() && roll in 0.0..<1.0) { "Find random value must be in [0, 1)" }
    val percent = roll * 100.0
    return when {
        percent < keyPercent -> EnchantmentFindReward.KEY
        percent < keyPercent + boxPercent -> EnchantmentFindReward.LOOTBOX
        else -> null
    }
}

internal fun validateEnchantmentFindChances(boxPercent: Double, keyPercent: Double) {
    require(boxPercent.isFinite() && keyPercent.isFinite() && boxPercent >= 0 && keyPercent >= 0 &&
        boxPercent + keyPercent <= 100.0) { "Find chances must be nonnegative and total at most 100 percent" }
}

/**
 * Main-thread owner of persistent host-bound finds and their client-only displays.
 * Each host has its own marker and saved item. Old single-find records stay claimable in place.
 * A claim removes its exact marker before spawning the saved reward. Uncertain spawn outcomes
 * are never replayed. Native chunk/item saves retain
 * vanilla crash/backup boundaries; this is not an atomic cross-inventory crash journal.
 */
internal class EnchantmentVisibleFinds(
    private val plugin: Plugin,
    private val createReward: (EnchantmentFindReward) -> CompletableFuture<ItemStack?>,
    private val displays: PaperPacketDisplays = PaperPacketDisplays(plugin, "ae-visible-finds"),
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    private val readTreasureKey: (ItemStack) -> String? = ::readEnchantmentLootboxTreasureKey,
    private val nativeCleanup: ArcNativeCleanupService = requireNotNull(plugin.server.servicesManager.load(ArcNativeCleanupService::class.java)),
    private val serverStopping: () -> Boolean = { plugin.server.isStopping },
    private val sparks: PaperViewerParticles = PaperViewerParticles(plugin, "ae-visible-finds"),
) : Listener, AutoCloseable {
    private data class Policy(val worlds: Set<String>, val materials: Set<Material>)
    private data class ChunkKey(val world: UUID, val x: Int, val z: Int)
    private data class Position(val world: UUID, val x: Int, val y: Int, val z: Int) {
        val chunk get() = ChunkKey(world, x shr 4, z shr 4)
    }
    private class ChunkState {
        val active = mutableSetOf<Position>()
        val preparing = mutableMapOf<Position, Preparation>()
        var scanned = false
    }
    private data class Find(
        val x: Int, val y: Int, val z: Int, val material: Material, val face: BlockFace,
        val reward: EnchantmentFindReward, val source: EnchantmentFindSource,
        val id: String = UUID.randomUUID().toString(), val legacy: Boolean = false,
    ) {
        val marker = if (legacy) LEGACY_MARKERS.getValue(source) else markerKey(x, y, z)
        val rewardKey = if (legacy) NamespacedKey("arc", "ae_${source.name.lowercase(Locale.ROOT)}_find_item_v1")
            else NamespacedKey("arc", "ae_find_item_v2_${suffix(x, y, z)}")
        val encoded = if (legacy) "1|$x|$y|$z|${material.name}|${face.name}|${reward.name}|$id"
            else "2|$x|$y|$z|${material.name}|${face.name}|${reward.name}|${source.name}|$id"
        fun isAt(block: Block) = block.x == x && block.y == y && block.z == z
    }
    private class Scene(val world: World, val find: Find, val handles: List<PacketItemDisplay>) {
        var outline: PacketBlockDisplay? = null
        var nextSpark = 0L
        var sparkIndex = 0
    }
    private class Preparation(val expectedState: String)
    private data class BreakCapture(
        val event: BlockBreakEvent, val material: Material, val find: Find?,
        val canClaim: Boolean, val creativeTestBreak: Boolean, val afterAccepted: () -> Unit, var drop: BlockDropItemEvent? = null,
    )
    /** Detached native claim: no retired runtime, tasks, configuration, factories or global bindings. */
    private data class ClaimReceipt(
        val event: BlockBreakEvent, val drop: BlockDropItemEvent?, val canClaim: Boolean,
        val creativeTestBreak: Boolean,
        val find: Find, val reward: ItemStack?,
    ) {
        /** Returns true only when this exact durable find was consumed. */
        fun settle(): Boolean {
            val block = event.block
            val world = block.world
            if (event.isCancelled || !world.isChunkLoaded(block.x shr 4, block.z shr 4)) return false
            if (creativeTestBreak && !block.type.isAir) return false
            if (drop == null && block.type == find.material) return false
            val data = block.chunk.persistentDataContainer
            if (data.get(find.marker, PersistentDataType.STRING) != find.encoded) return false
            data.remove(find.marker)
            data.remove(find.rewardKey)
            if (canClaim && event.isDropItems && drop != null && !drop.isCancelled &&
                drop.blockState.type == find.material && reward != null) {
                // The player was eligible at the accepted break. Disconnecting during stop does not revoke it.
                // Remove before entering dropItem: callbacks may have observed an uncertain spawn; never replay.
                world.dropItem(Location(world, find.x + .5, find.y + .5, find.z + .5), reward)
            }
            return true
        }
    }

    private val policies = mutableMapOf<EnchantmentFindSource, Policy>()
    private val active = LinkedHashMap<Position, Scene>()
    private var tick = 0L
    private val chunks = mutableMapOf<ChunkKey, ChunkState>()
    private val restores = BudgetedTaskQueue(tasks)
    private val breaks = mutableMapOf<Position, BreakCapture>()
    private val loggedFailures = mutableSetOf<String>()
    private var closed = false
    private var drain: CompletableFuture<Void>? = null
    @Volatile private var retiredClaims: List<ClaimReceipt> = emptyList()

    init {
        tasks.runTimer(1, 1) { reconcileSlice() }
    }

    fun register(settings: EnchantmentMiningLootSettings) {
        if (settings.survivalBackend) policies[EnchantmentFindSource.MINING] = Policy(settings.worldNames, settings.materials)
    }

    fun register(settings: EnchantmentFarmingLootSettings) {
        if (settings.survivalBackend) policies[EnchantmentFindSource.FARMING] = Policy(settings.worldNames, settings.materials)
    }

    fun isFind(block: Block, source: EnchantmentFindSource): Boolean = guarded("read find", false) {
        loaded(block) && read(block, source) != null
    }

    fun available(block: Block, source: EnchantmentFindSource): Boolean {
        if (closed || !loaded(block) || !validHost(block, source)) return false
        val key = position(block)
        if (key in active || key in breaks || chunks[key.chunk]?.preparing?.containsKey(key) == true) return false
        val data = block.chunk.persistentDataContainer
        return data.isEmpty || !data.has(markerKey(block.x, block.y, block.z)) &&
            LEGACY_MARKERS.values.none { read(block.chunk, it)?.isAt(block) == true }
    }

    /** Captures provenance before eco's deferred cleanup; final native break AND drop must succeed. */
    fun captureBreak(event: BlockBreakEvent, source: EnchantmentFindSource, canClaim: Boolean,
                     creativeTestBreak: Boolean = false, afterAccepted: () -> Unit = {}) {
        if (closed || event.isCancelled || !loaded(event.block)) return
        val position = position(event.block)
        if (position in breaks) return
        val find = read(event.block, source)
        val capture = BreakCapture(event, event.block.type, find, canClaim, creativeTestBreak, afterAccepted)
        breaks[position] = capture
        tasks.runLater(1) {
            if (closed || breaks.remove(position) !== capture) return@runLater
            guarded("complete break", Unit) { completeBreak(capture) }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    fun onBlockDrop(event: BlockDropItemEvent) {
        val capture = breaks[position(event.block)] ?: return
        if (capture.event.player.uniqueId == event.player.uniqueId) capture.drop = event
    }

    /** A pending reward reserves only its host. The item and marker are saved after revalidation. */
    fun reveal(block: Block, source: EnchantmentFindSource, face: BlockFace, reward: EnchantmentFindReward,
               stillEligible: (Block) -> Boolean = { true }) {
        guarded("prepare find", Unit) {
            if (!available(block, source) || !stillEligible(block)) return@guarded
            val world = block.world
            val key = position(block)
            val chunkKey = key.chunk
            val state = chunks.getOrPut(chunkKey, ::ChunkState)
            val preparing = state.preparing
            val find = Find(block.x, block.y, block.z, block.type, face, reward, source)
            val preparation = Preparation(block.blockData.asString)
            preparing[key] = preparation
            val future = try { createReward(reward) } catch (failure: Throwable) {
                preparing.remove(key, preparation)
                throw failure
            }
            // The remote key provider also has a timeout; this bounds the consumer even if it fails to settle.
            val timeout = tasks.runLater(200) { preparing.remove(key, preparation) }
            future.whenCompleteSync(tasks) { item, failure ->
                timeout?.cancel()
                if (closed || chunks[chunkKey] !== state || preparing[key] !== preparation) return@whenCompleteSync
                preparing.remove(key)
                guarded("materialize find", Unit) {
                    if (failure != null) throw IllegalStateException("Reward preparation failed", failure)
                    if (item == null || item.type.isAir || item.amount != 1 ||
                        (reward == EnchantmentFindReward.LOOTBOX && !isEnchantmentLootbox(item, readTreasureKey))) return@guarded
                    if (!world.isChunkLoaded(chunkKey.x, chunkKey.z)) return@guarded
                    val host = world.getBlockAt(find.x, find.y, find.z)
                    if (host.blockData.asString != preparation.expectedState || !available(host, source) || !stillEligible(host)) return@guarded
                    val bytes = item.serializeAsBytes()
                    check(bytes.size in 1..MAX_REWARD_BYTES) { "Find reward exceeds its chunk payload limit" }
                    // All final checks and marker writes share the owning thread.
                    if (closed || !available(host, source) || host.blockData.asString != preparation.expectedState) return@guarded
                    val data = host.chunk.persistentDataContainer
                    data.set(find.rewardKey, PersistentDataType.BYTE_ARRAY, bytes)
                    data.set(find.marker, PersistentDataType.STRING, find.encoded)
                    show(host.chunk, source, find, item)
                }
            }
        }
    }

    private fun completeBreak(capture: BreakCapture) {
        val event = capture.event
        val block = event.block
        if (event.isCancelled || !loaded(block)) return
        val drop = capture.drop
        val player = event.player
        val accepted = capture.canClaim && event.isDropItems && drop != null && !drop.isCancelled && drop.blockState.type == capture.material &&
            (!capture.creativeTestBreak || block.type.isAir) && player.isOnline &&
            (player.gameMode == GameMode.SURVIVAL || capture.creativeTestBreak && player.gameMode == GameMode.CREATIVE) &&
            player.world.uid == block.world.uid
        val find = capture.find
        if (find != null) {
            if (detachClaim(capture)?.settle() == true) hide(position(block))
        } else if (accepted) capture.afterAccepted()
    }

    private fun detachClaim(capture: BreakCapture): ClaimReceipt? {
        val find = capture.find ?: return null
        val block = capture.event.block
        if (!loaded(block) || block.chunk.persistentDataContainer.get(find.marker, PersistentDataType.STRING) != find.encoded) return null
        return ClaimReceipt(capture.event, capture.drop, capture.canClaim, capture.creativeTestBreak,
            find, savedReward(block.chunk, find))
    }

    private fun savedReward(chunk: Chunk, find: Find): ItemStack? {
        val bytes = chunk.persistentDataContainer.get(find.rewardKey, PersistentDataType.BYTE_ARRAY)
        return bytes?.takeIf { it.size in 1..MAX_REWARD_BYTES }?.let { ItemStack.deserializeBytes(it) }?.takeIf {
            !it.type.isAir && it.amount == 1 && (find.reward != EnchantmentFindReward.LOOTBOX || isEnchantmentLootbox(it, readTreasureKey))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChunkLoad(event: ChunkLoadEvent) = restore(event.chunk)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        val state = chunks.remove(key(event.chunk)) ?: return
        state.preparing.clear()
        state.active.forEach(::hide)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMove(event: PlayerMoveEvent) {
        val to = event.to ?: return
        if (event.from.blockX == to.blockX && event.from.blockZ == to.blockZ && event.from.world == to.world) return
        restoreAt(to)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) = restoreAt(event.player.location)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) {
        tasks.runLater(1) { if (!closed && !event.isCancelled) restoreAt(event.player.location) }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        if (closed || policies.keys.none { tracked(event.blockPlaced, it) }) return
        tasks.runLater(1) {
            if (!closed && !event.isCancelled && event.canBuild()) invalidate(event.blockPlaced)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        val blocks = event.blocks.take(MAX_PISTON_BLOCKS).filter { block -> policies.keys.any { tracked(block, it) } }
        if (closed || blocks.isEmpty()) return
        tasks.runLater(1) { if (!closed && !event.isCancelled) blocks.forEach(::invalidate) }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        val blocks = event.blocks.take(MAX_PISTON_BLOCKS).filter { block -> policies.keys.any { tracked(block, it) } }
        if (closed || blocks.isEmpty()) return
        tasks.runLater(1) { if (!closed && !event.isCancelled) blocks.forEach(::invalidate) }
    }

    private fun invalidate(block: Block) = guarded("invalidate host", Unit) {
        if (!loaded(block)) return@guarded
        val key = position(block)
        chunks[key.chunk]?.preparing?.remove(key)
        for (source in policies.keys) {
            read(block, source)?.let { discard(block.chunk, it) }
        }
    }

    private fun tracked(block: Block, source: EnchantmentFindSource): Boolean {
        if (!loaded(block)) return false
        val key = position(block)
        return chunks[key.chunk]?.preparing?.containsKey(key) == true || isFind(block, source)
    }

    private fun restoreAt(location: Location) {
        val world = location.world ?: return
        if (!closed && world.isChunkLoaded(location.blockX shr 4, location.blockZ shr 4)) restore(location.chunk)
    }

    /** Scan once per loaded chunk. Deserializing saved items and creating scenes share one tick budget. */
    private fun restore(chunk: Chunk) = guarded("scan find markers", Unit) {
        if (closed || policies.keys.none { allowsWorld(chunk.world, it) }) return@guarded
        val key = key(chunk)
        if (chunks[key]?.scanned == true || chunk.persistentDataContainer.isEmpty) return@guarded
        val state = chunks.getOrPut(key, ::ChunkState)
        val markers = chunk.persistentDataContainer.keys.filter {
            it.namespace == "arc" && (it.key.startsWith(MARKER_PREFIX) || it in LEGACY_MARKERS.values)
        }.iterator()
        state.scanned = true
        if (!markers.hasNext()) return@guarded
        restores.submit({ chunks[key] === state && chunk.world.isChunkLoaded(key.x, key.z) }) {
            val marker = markers.next()
            guarded("restore find", Unit) { restoreFind(chunk, marker) }
            !markers.hasNext()
        }.whenComplete { _, failure ->
            if (failure != null && failure !is CancellationException) {
                state.scanned = false
                report("restore chunk", failure)
            }
        }
        Unit
    }

    private fun restoreFind(chunk: Chunk, marker: NamespacedKey) {
        val find = read(chunk, marker) ?: return
        val key = Position(chunk.world.uid, find.x, find.y, find.z)
        if (key in active) return
        val block = chunk.world.getBlockAt(find.x, find.y, find.z)
        if (!matches(block, find.source, find)) {
            // A captured break owns disposal until all native listeners have had their say.
            if (key !in breaks) discard(chunk, find)
            return
        }
        val item = savedReward(chunk, find) ?: return
        show(chunk, find.source, find, item)
    }

    private fun show(chunk: Chunk, source: EnchantmentFindSource, find: Find, reward: ItemStack) {
        val key = Position(chunk.world.uid, find.x, find.y, find.z)
        if (closed || key in active) return
        val host = chunk.world.getBlockAt(find.x, find.y, find.z)
        val anchor = Location(chunk.world, find.x + .5, find.y + .5, find.z + .5)
        val poses = if (source == EnchantmentFindSource.MINING) EnchantmentFindGeometry.mining(find.face, find.reward) else {
            val top = EnchantmentFindGeometry.cropVisualTop(host.type) ?: run {
                // Wall-attached cocoa follows its native, facing-dependent centre and outline.
                val bounds = host.boundingBox
                anchor.x = bounds.centerX
                anchor.z = bounds.centerZ
                (bounds.maxY - host.y).toFloat().coerceIn(0f, 1f)
            }
            EnchantmentFindGeometry.farming(top, find.reward, find.face)
        }
        val created = mutableListOf<PacketItemDisplay>()
        try {
            for (pose in poses) {
                val display = displays.spawnItem(anchor.clone().add(pose.offset.x.toDouble(), pose.offset.y.toDouble(), pose.offset.z.toDouble()), reward)
                created += display
                display.apply {
                    itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
                    billboard = Display.Billboard.FIXED
                    brightness = Display.Brightness(12, 12)
                    viewRange = .5f
                    displayWidth = 1f
                    displayHeight = 1f
                    shadowRadius = 0f
                    shadowStrength = 0f
                    interpolationDuration = 0
                    teleportDuration = 0
                    transformation = Transformation(Vector3f(), pose.rotation, pose.itemScale(), Quaternionf(0f, 1f, 0f, 0f))
                }
            }
            chunks.getOrPut(key.chunk, ::ChunkState).active.add(key)
            val scene = Scene(chunk.world, find, created.toList())
            active[key] = scene
            if (source == EnchantmentFindSource.MINING && find.reward == EnchantmentFindReward.LOOTBOX) {
                // Inset the client-only copy 0.002 blocks on each side so the actual surface stays visible.
                guarded("mining outline", Unit) {
                    val outline = displays.spawnBlock(anchor, host.blockData)
                    try {
                        outline.transformation = Transformation(Vector3f(-.498f), Quaternionf(), Vector3f(.996f), Quaternionf())
                        outline.viewRange = .25f
                        outline.glowColorOverride = Color.fromRGB(0xFFBB45)
                        outline.isGlowing = true
                        scene.outline = outline
                    } finally {
                        if (scene.outline == null) outline.remove()
                    }
                }
            }
        } catch (failure: Throwable) {
            chunks[key.chunk]?.scanned = false
            created.forEach { it.remove() }
            throw failure
        }
    }

    /** Eight host checks per tick catch explosions, water, growth resets and edits outside Bukkit's ordinary events. */
    private fun reconcileSlice() {
        if (closed) return
        tick++
        repeat(minOf(HOST_CHECKS_PER_TICK, active.size)) {
            val entry = active.entries.firstOrNull() ?: return
            val key = entry.key
            val scene = entry.value
            val keep = guarded("reconcile host", false) {
                if (!scene.world.isChunkLoaded(key.x shr 4, key.z shr 4)) return@guarded false
                if (key in breaks) return@guarded true
                val host = scene.world.getBlockAt(key.x, key.y, key.z)
                val find = scene.find
                if (host.chunk.persistentDataContainer.get(find.marker, PersistentDataType.STRING) != find.encoded) return@guarded false
                if (matches(host, find.source, find)) {
                    if (scene.outline != null && tick >= scene.nextSpark) {
                        scene.nextSpark = tick + SPARK_INTERVAL
                        guarded("mining spark", Unit) { sparkle(scene) }
                    }
                    return@guarded true
                }
                discard(host.chunk, find)
                false
            }
            if (keep) {
                active.remove(key)
                active[key] = scene
            } else hide(key)
        }
    }

    /** Reuse the bounded host-check loop. Each pulse visits a different embedded item. */
    private fun sparkle(scene: Scene) {
        val at = scene.handles[scene.sparkIndex].location
        scene.sparkIndex = (scene.sparkIndex + 1) % scene.handles.size
        val find = scene.find
        val face = find.face
        // Keep the particle just outside the face even when the item origin is inside the rock.
        if (face.modX != 0) at.x = find.x + .5 + face.modX * .545
        if (face.modY != 0) at.y = find.y + .5 + face.modY * .545
        if (face.modZ != 0) at.z = find.z + .5 + face.modZ * .545
        for (viewer in scene.world.getNearbyPlayers(at, 12.0)) {
            sparks.emit(viewer, at, Particle.ELECTRIC_SPARK, 1, .012, .012, .012, .008)
            sparks.dust(viewer, at, GOLD_DUST, 1, .015, .015, .015, .0)
        }
    }

    private fun matches(block: Block, source: EnchantmentFindSource, find: Find) =
        block.type == find.material && validHost(block, source)

    private fun validHost(block: Block, source: EnchantmentFindSource): Boolean {
        val policy = policies[source] ?: return false
        if (!allowsWorld(block.world, source) || block.type !in policy.materials) return false
        if (source == EnchantmentFindSource.MINING) return true
        val crop = block.blockData as? Ageable ?: return false
        return crop.age == crop.maximumAge
    }

    private fun allowsWorld(world: World, source: EnchantmentFindSource) =
        world.name.lowercase(Locale.ROOT) in policies[source]?.worlds.orEmpty()

    private fun read(block: Block, source: EnchantmentFindSource): Find? {
        val chunk = block.chunk
        if (chunk.persistentDataContainer.isEmpty) return null
        val find = read(chunk, markerKey(block.x, block.y, block.z)) ?: read(chunk, LEGACY_MARKERS.getValue(source))
        return find?.takeIf { it.source == source && it.isAt(block) }
    }

    private fun read(chunk: Chunk, marker: NamespacedKey): Find? {
        val data = chunk.persistentDataContainer
        if (!data.has(marker, PersistentDataType.STRING)) return null
        val raw = data.get(marker, PersistentDataType.STRING) ?: return null
        if (raw.length > 192) return null
        val parts = raw.split('|')
        return try {
            val legacy = parts[0] == "1"
            val source = if (legacy) {
                if (parts.size != 8 || parts[7].toLong() < 0) return null
                LEGACY_MARKERS.entries.firstOrNull { it.value == marker }?.key ?: return null
            } else {
                if (parts.size != 9 || parts[0] != "2" || UUID.fromString(parts[8]).toString() != parts[8]) return null
                EnchantmentFindSource.valueOf(parts[7])
            }
            if (!allowsWorld(chunk.world, source)) return null
            Find(parts[1].toInt(), parts[2].toInt(), parts[3].toInt(), Material.valueOf(parts[4]),
                BlockFace.valueOf(parts[5]), EnchantmentFindReward.valueOf(parts[6]), source, parts.last(), legacy).takeIf {
                it.x shr 4 == chunk.x && it.z shr 4 == chunk.z && it.y in chunk.world.minHeight..<chunk.world.maxHeight &&
                    it.marker == marker && it.encoded == raw && it.material in policies.getValue(source).materials && it.face in FACES
            }
        } catch (_: IllegalArgumentException) { null }
    }

    private fun discard(chunk: Chunk, find: Find) {
        val data = chunk.persistentDataContainer
        if (data.get(find.marker, PersistentDataType.STRING) != find.encoded) return
        data.remove(find.marker)
        data.remove(find.rewardKey)
        hide(Position(chunk.world.uid, find.x, find.y, find.z))
    }

    private fun hide(key: Position) {
        chunks[key.chunk]?.active?.remove(key)
        val scene = active.remove(key) ?: return
        scene.outline?.let { guarded("remove outline", Unit) { it.remove() } }
        scene.handles.forEach { guarded("remove display", Unit) { it.remove() } }
    }

    private fun loaded(block: Block) = block.world.isChunkLoaded(block.x shr 4, block.z shr 4)
    private fun key(chunk: Chunk) = ChunkKey(chunk.world.uid, chunk.x, chunk.z)
    private fun position(block: Block) = Position(block.world.uid, block.x, block.y, block.z)

    private inline fun <T> guarded(reason: String, fallback: T, action: () -> T): T = try { action() }
    catch (failure: Exception) { report(reason, failure); fallback }
    catch (failure: LinkageError) { report(reason, failure); fallback }

    private fun report(reason: String, failure: Throwable) {
        if (loggedFailures.add(reason)) plugin.logger.log(Level.WARNING,
            "AE visible find failed at $reason; further failures of this kind are suppressed until reload", failure)
    }

    fun closeAsync(): CompletableFuture<Void> {
        drain?.let {
            if (serverStopping()) flushRetiredClaimsForServerStop()
            return it.copy()
        }
        val result = CompletableFuture<Void>()
        drain = result
        closed = true
        val claims = breaks.values.mapNotNull { guarded("detach claim", null) { detachClaim(it) } }
        retiredClaims = claims
        restores.close()
        tasks.close()
        chunks.clear()
        breaks.clear()
        active.clear()
        guarded("close sparks", Unit) { sparks.close() }
        // ArcCore's cursor survives Tasks.reset and consumer hotload. It never executes inside the
        // triggering native drop dispatch, so later event cancellation remains authoritative.
        // Full server stop has no next tick; its event loop has already stopped accepting breaks.
        val settlement = settleClaims(claims, nativeCleanup, serverStopping())
        settlement.whenComplete { _, failure -> if (failure == null) retiredClaims = emptyList() }
        val visuals = try { displays.closeAsync() } catch (failure: Throwable) { CompletableFuture.failedFuture<Void>(failure) }
        CompletableFuture.allOf(settlement, visuals).whenComplete { _, failure ->
            if (failure == null) result.complete(null) else result.completeExceptionally(failure)
        }
        return result.copy()
    }

    /** A server stop can overtake an earlier module reload before ArcCore receives its next tick. */
    fun flushRetiredClaimsForServerStop() {
        check(serverStopping()) { "Synchronous retired-claim settlement is only valid after the server starts stopping" }
        // The old queued cursor may still run or fail later. Exact durable-marker removal makes either safe.
        settleClaims(retiredClaims, nativeCleanup, stopping = true).join() // Already completed synchronously; never waits.
        retiredClaims = emptyList()
    }

    override fun close() { closeAsync() }

    private companion object {
        fun settleClaims(claims: List<ClaimReceipt>, cleanup: ArcNativeCleanupService, stopping: Boolean): CompletableFuture<Void> {
            if (claims.isEmpty()) return CompletableFuture.completedFuture(null)
            val remaining = claims.iterator()
            var firstFailure: Throwable? = null
            val step = BooleanSupplier {
                if (remaining.hasNext()) try { remaining.next().settle() } catch (failure: Throwable) {
                    if (firstFailure == null) firstFailure = failure else if (firstFailure !== failure) firstFailure!!.addSuppressed(failure)
                }
                if (remaining.hasNext()) false else {
                    firstFailure?.let { throw it }
                    true
                }
            }
            return try {
                if (stopping) {
                    while (!step.asBoolean) { /* Shutdown cannot promise another tick. */ }
                    CompletableFuture.completedFuture(null)
                } else cleanup.submit("ARC:ae-find-claims", step).toCompletableFuture()
            } catch (failure: Throwable) { CompletableFuture.failedFuture(failure) }
        }

        const val MAX_REWARD_BYTES = 65_536
        const val HOST_CHECKS_PER_TICK = 8
        const val SPARK_INTERVAL = 8L
        val GOLD_DUST = Particle.DustOptions(Color.fromRGB(0xFFD577), .65f)
        const val MAX_PISTON_BLOCKS = 64 // Native pistons move at most twelve; also bound synthetic events.
        val FACES = setOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN)
        val LEGACY_MARKERS = EnchantmentFindSource.entries.associateWith {
            NamespacedKey("arc", "ae_${it.name.lowercase(Locale.ROOT)}_find_v1")
        }
        const val MARKER_PREFIX = "ae_find_v2_"
        fun suffix(x: Int, y: Int, z: Int) = "${x and 15}_${y}_${z and 15}"
        fun markerKey(x: Int, y: Int, z: Int) = NamespacedKey("arc", "$MARKER_PREFIX${suffix(x, y, z)}")
    }
}

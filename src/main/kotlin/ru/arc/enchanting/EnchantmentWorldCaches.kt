package ru.arc.enchanting

import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.itemcatalog.personalTreasureMapLocationUnclaimed
import ru.arc.ops.ItemPresets
import ru.arc.paper.display.PaperPacketDisplays
import java.nio.ByteBuffer
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ThreadLocalRandom
import java.util.logging.Level
import kotlin.math.abs

internal class EnchantmentWorldCacheSettings(
    val survivalBackend: Boolean,
    val enabled: Boolean,
    worldNames: Set<String>,
    val chanceDenominator: Int,
    testOverrides: Map<String, Int> = emptyMap(),
    creativeTestPlayers: Set<String> = emptySet(),
) {
    val worldNames: Set<String> = Collections.unmodifiableSet(worldNames.toSet())
    val testOverrides: Map<String, Int> = immutableEnchantmentFindTestOverrides(testOverrides)
    val creativeTestPlayers: Set<String> = immutableEnchantmentFindCreativePlayers(creativeTestPlayers, this.testOverrides.keys)

    init {
        require(chanceDenominator > 0) { "World-cache chance denominator must be positive" }
        require(testOverrides.values.all { it > 0 }) { "World-cache test chance denominators must be positive" }
        require(worldNames.none(String::isBlank)) { "World-cache world names must not be blank" }
        require(worldNames.map { it.trim().lowercase(Locale.ROOT) }.distinct().size == worldNames.size) {
            "World-cache world names must be unique ignoring case"
        }
    }

    fun denominatorFor(playerName: String): Int = testOverrides[playerName.lowercase(Locale.ROOT)] ?: chanceDenominator

    fun allowsGameMode(playerName: String, gameMode: GameMode): Boolean =
        allowsEnchantmentFindGameMode(playerName, gameMode, creativeTestPlayers)
}

internal data class EnchantmentWorldCacheColumn(val x: Int, val z: Int)

/** One new roll per entry. The inset keeps the whole support check in the loaded chunk. */
internal fun enchantmentWorldCacheColumn(
    chunkX: Int,
    chunkZ: Int,
    chanceDenominator: Int,
    nextInt: (Int) -> Int,
): EnchantmentWorldCacheColumn? {
    require(chanceDenominator > 0)
    if (nextInt(chanceDenominator) != 0) return null
    return EnchantmentWorldCacheColumn((chunkX shl 4) + 2 + nextInt(12), (chunkZ shl 4) + 2 + nextInt(12))
}

internal fun isEnchantmentWorldCacheGround(material: Material): Boolean = material in WORLD_CACHE_GROUND

internal fun singleEnchantmentWorldCacheReward(
    stacks: List<ItemStack>,
    readTreasureKey: (ItemStack) -> String? = ::readEnchantmentLootboxTreasureKey,
): ItemStack? {
    val stack = stacks.singleOrNull()?.takeIf { isEnchantmentLootbox(it, readTreasureKey) } ?: return null
    return stack.clone()
}

/**
 * A chunk retains the exact unclaimed item and its site, never a lifetime claim or cooldown.
 * All displays and their native Interaction are transient. No terrain block is ever replaced.
 */
internal class EnchantmentWorldCaches(
    private val settings: EnchantmentWorldCacheSettings,
    private val plugin: Plugin = ARC.instance,
    private val isNaturalBlock: (Block) -> Boolean = { false },
    private val isUnclaimed: (Location) -> Boolean? = { personalTreasureMapLocationUnclaimed(plugin, it) },
    private val resolveReward: () -> List<ItemStack> = { ItemPresets.resolveStacks("ae_lootbox", 1).getOrThrow() },
    scheduler: TaskScheduler = Tasks.scheduler,
    private val readTreasureKey: (ItemStack) -> String? = ::readEnchantmentLootboxTreasureKey,
    private val nextInt: (Int) -> Int = { ThreadLocalRandom.current().nextInt(it) },
    private val displays: PaperPacketDisplays = PaperPacketDisplays(plugin, "ae-surface-finds"),
    private val spawnInteraction: (Location) -> Interaction = { base ->
        base.world.spawn(base, Interaction::class.java) {
            it.isPersistent = false
            it.interactionWidth = .9f
            it.interactionHeight = .9f
            it.isResponsive = true
        }
    },
    private val showScene: (Location, ItemStack) -> AutoCloseable = { base, item ->
        EnchantmentWorldCacheScene.spawn(displays, base, item)
    },
) : Listener, AutoCloseable {
    private data class ChunkKey(val worldId: UUID, val x: Int, val z: Int)
    private data class Probe(val playerId: UUID, val column: EnchantmentWorldCacheColumn)
    private data class Find(val column: EnchantmentWorldCacheColumn, val groundY: Int, val reward: ItemStack) {
        fun encode(): ByteArray {
            val item = reward.serializeAsBytes()
            require(item.size in 1..MAX_ITEM_BYTES)
            return ByteBuffer.allocate(HEADER_BYTES + item.size).putInt(column.x).putInt(groundY).putInt(column.z).put(item).array()
        }
    }
    private class Target(
        val key: ChunkKey, val find: Find, val bytes: ByteArray, val hitbox: Interaction, val scene: AutoCloseable,
    ) {
        var claiming = false
        fun remove() {
            try { hitbox.remove() } finally { scene.close() }
        }
    }

    private val worlds = settings.worldNames.mapTo(mutableSetOf()) { it.trim().lowercase(Locale.ROOT) }
    private val rewardKey = NamespacedKey(plugin, "ae_surface_find_v1")
    private val pending = LinkedHashMap<ChunkKey, Probe>()
    private val active = LinkedHashMap<ChunkKey, Target>()
    private val clicks = mutableMapOf<UUID, Target>()
    private val tasks = LifecycleTaskScope(scheduler)
    private val token = tasks.token()
    private var scheduled = false
    private var closed = false
    private var drain: CompletableFuture<Void>? = null
    private val failures = mutableSetOf<String>()

    internal fun settingsSnapshot(): EnchantmentWorldCacheSettings = settings

    /** Existing loaded chunks do not fire another ChunkLoadEvent on an ARC reload. */
    fun start() {
        for (world in plugin.server.worlds) {
            if (allowsWorld(world)) world.loadedChunks.forEach(::restore)
        }
        tasks.runTimer(10, 10) { reconcile() }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMove(event: PlayerMoveEvent) {
        if (closed || !settings.enabled || !settings.survivalBackend || event.isCancelled) return
        val to = event.to ?: return
        val from = event.from
        val world = to.world ?: return
        val cx = to.blockX shr 4
        val cz = to.blockZ shr 4
        if (from.world?.uid == world.uid && (from.blockX shr 4) == cx && (from.blockZ shr 4) == cz) return
        val player = event.player
        if (!allowsWorld(world) || !eligible(player)) return
        val key = ChunkKey(world.uid, cx, cz)
        if (key in active || !world.isChunkLoaded(cx, cz)) return
        val chunk = world.getChunkAt(cx, cz)
        if (chunk.persistentDataContainer.has(rewardKey)) {
            restore(chunk)
            return
        }
        val column = enchantmentWorldCacheColumn(cx, cz, settings.denominatorFor(player.name), nextInt) ?: return
        pending[key] = Probe(player.uniqueId, column)
        scheduleNext()
    }

    private fun scheduleNext() {
        if (closed || scheduled || pending.isEmpty()) return
        scheduled = true
        tasks.runLater(token, 1) {
            scheduled = false
            val iterator = pending.entries.iterator()
            if (!iterator.hasNext()) return@runLater
            val (key, probe) = iterator.next()
            iterator.remove()
            guarded("probe") { inspect(key, probe) }
            scheduleNext()
        }
    }

    private fun inspect(key: ChunkKey, probe: Probe) {
        val world = plugin.server.getWorld(key.worldId) ?: return
        val player = plugin.server.getPlayer(probe.playerId) ?: return
        if (key in active || !playerAtChunk(player, key) || !allowsWorld(world) || !world.isChunkLoaded(key.x, key.z)) return
        val (x, z) = probe.column
        val groundY = world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE)
        if (abs(player.location.y - (groundY + 1.0)) > MAX_HEIGHT_DIFFERENCE || !safeColumn(world, key, probe.column, groundY)) return
        val item = singleEnchantmentWorldCacheReward(resolveReward(), readTreasureKey)
            ?: error("ae_lootbox must resolve to one physical AE box")
        val find = Find(probe.column, groundY, item)
        val bytes = find.encode()
        if (closed || !playerAtChunk(player, key) || abs(player.location.y - (groundY + 1.0)) > MAX_HEIGHT_DIFFERENCE) return
        present(world, key, find, bytes, player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChunkLoad(event: ChunkLoadEvent) = restore(event.chunk)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        val key = ChunkKey(event.world.uid, event.chunk.x, event.chunk.z)
        pending.remove(key)
        active[key]?.let(::retire)
    }

    private fun restore(chunk: org.bukkit.Chunk) {
        if (closed || !settings.survivalBackend || !settings.enabled || !allowsWorld(chunk.world)) return
        val key = ChunkKey(chunk.world.uid, chunk.x, chunk.z)
        if (key in active || !chunk.persistentDataContainer.has(rewardKey)) return
        guarded("restore") {
            val bytes = chunk.persistentDataContainer.get(rewardKey, PersistentDataType.BYTE_ARRAY) ?: return@guarded
            require(bytes.size in (HEADER_BYTES + 1)..(HEADER_BYTES + MAX_ITEM_BYTES))
            val input = ByteBuffer.wrap(bytes)
            val x = input.int
            val groundY = input.int
            val z = input.int
            require((x shr 4) == key.x && (z shr 4) == key.z && (x and 15) in 2..13 && (z and 15) in 2..13)
            val reward = ItemStack.deserializeBytes(bytes.copyOfRange(HEADER_BYTES, bytes.size))
            require(isEnchantmentLootbox(reward, readTreasureKey))
            present(chunk.world, key, Find(EnchantmentWorldCacheColumn(x, z), groundY, reward), bytes, null)
        }
    }

    private fun present(world: World, key: ChunkKey, find: Find, bytes: ByteArray, discoverer: Player?) {
        if (closed || key in active || !safeColumn(world, key, find.column, find.groundY)) return
        val data = world.getChunkAt(key.x, key.z).persistentDataContainer
        val base = Location(world, find.column.x + .5, find.groundY + 1.0, find.column.z + .5)
        val hitbox = spawnInteraction(base)
        var scene: AutoCloseable? = null
        var installed = false
        try {
            if (!hitbox.isValid || closed || key in active) return
            scene = showScene(base, find.reward.clone())
            // Spawning an entity may re-enter plugin code, cancel placement or retire this generation.
            if (closed || key in active || !hitbox.isValid || !safeColumn(world, key, find.column, find.groundY)) return
            if (discoverer == null) {
                if (!bytes.contentEquals(data.get(rewardKey, PersistentDataType.BYTE_ARRAY))) return
            } else {
                if (!playerAtChunk(discoverer, key) || abs(discoverer.location.y - base.y) > MAX_HEIGHT_DIFFERENCE || data.has(rewardKey)) return
                data.set(rewardKey, PersistentDataType.BYTE_ARRAY, bytes)
            }
            val target = Target(key, find, bytes, hitbox, scene)
            active[key] = target
            clicks[hitbox.uniqueId] = target
            installed = true
        } finally {
            if (!installed) try { hitbox.remove() } finally { scene?.close() }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onUseAt(event: PlayerInteractAtEntityEvent) = onUse(event)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onUse(event: PlayerInteractEntityEvent) {
        if (closed || event.isCancelled) return
        val target = clicks[event.rightClicked.uniqueId] ?: return
        if (target.hitbox !== event.rightClicked) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND || target.claiming) return
        target.claiming = true
        try {
            guarded("collect") { collect(event.player, target) }
        } finally { target.claiming = false }
    }

    private fun collect(player: Player, target: Target) {
        val key = target.key
        val world = player.world
        val find = target.find
        if (!eligible(player) || world.uid != key.worldId || !target.hitbox.isValid ||
            !world.isChunkLoaded(key.x, key.z) || !player.hasLineOfSight(target.hitbox) ||
            !safeColumn(world, key, find.column, find.groundY)
        ) return
        val data = world.getChunkAt(key.x, key.z).persistentDataContainer
        if (closed || active[key] !== target || !target.bytes.contentEquals(data.get(rewardKey, PersistentDataType.BYTE_ARRAY))) return
        // Exactly one item. A returned remainder proves that nothing moved. An uncertain inventory
        // exception must not replay a possibly successful grant, including across chunk reloads.
        data.remove(rewardKey)
        var consumed = true
        try {
            if (player.inventory.addItem(find.reward.clone()).isNotEmpty()) {
                data.set(rewardKey, PersistentDataType.BYTE_ARRAY, target.bytes)
                consumed = false
                player.sendActionBar(Component.text("Освободите место в инвентаре"))
                return
            }
            player.playSound(player.location, "entity.item.pickup", .8f, 1.15f)
        } finally {
            if (consumed) retire(target)
        }
    }

    private fun eligible(player: Player) = player.isOnline && !player.isDead && settings.allowsGameMode(player.name, player.gameMode)

    private fun retire(target: Target) {
        if (!active.remove(target.key, target)) return
        clicks.remove(target.hitbox.uniqueId, target)
        guarded("remove") { target.remove() }
    }

    private fun reconcile() {
        repeat(minOf(active.size, 16)) {
            val target = active.values.firstOrNull() ?: return
            val key = target.key
            active.remove(key)
            active[key] = target
            guarded("check support") {
                val world = plugin.server.getWorld(key.worldId)
                if (world == null || !world.isChunkLoaded(key.x, key.z) || !target.hitbox.isValid) {
                    retire(target)
                    return@guarded
                }
                val (x, z) = target.find.column
                val y = target.find.groundY
                if (!isEnchantmentWorldCacheGround(world.getBlockAt(x, y, z).type) ||
                    world.getBlockAt(x, y + 1, z).type != Material.AIR || world.getBlockAt(x, y + 2, z).type != Material.AIR
                ) {
                    val data = world.getChunkAt(key.x, key.z).persistentDataContainer
                    if (target.bytes.contentEquals(data.get(rewardKey, PersistentDataType.BYTE_ARRAY))) data.remove(rewardKey)
                    retire(target)
                }
            }
        }
    }

    private fun safeColumn(world: World, key: ChunkKey, column: EnchantmentWorldCacheColumn, groundY: Int): Boolean {
        if (!world.isChunkLoaded(key.x, key.z) || groundY < world.minHeight || groundY > world.maxHeight - 3) return false
        val (x, z) = column
        val ground = world.getBlockAt(x, groundY, z)
        if (!isNaturalBlock(ground)) return false
        for (y in groundY..groundY + 2) {
            if (isUnclaimed(Location(world, x.toDouble(), y.toDouble(), z.toDouble())) != true) return false
        }
        // Read physical occupancy after provider calls, so even a reentrant callback cannot authorize overwriting a block.
        if (!world.isChunkLoaded(key.x, key.z) || !isEnchantmentWorldCacheGround(ground.type)) return false
        val target = world.getBlockAt(x, groundY + 1, z)
        if (target.type != Material.AIR || world.getBlockAt(x, groundY + 2, z).type != Material.AIR) return false
        if (!world.worldBorder.isInside(Location(world, x + 0.5, groundY + 1.0, z + 0.5))) return false
        // The 2..13 inset keeps this fixed 3x3x3 neighbourhood entirely inside the already loaded chunk.
        for (dx in -1..1) for (dz in -1..1) for (dy in 0..2) {
            if (dx == 0 && dz == 0) continue
            if (world.getBlockAt(x + dx, groundY + dy, z + dz).type in WORLD_CACHE_CONTAINERS) return false
        }
        return true
    }

    private fun playerAtChunk(player: Player, key: ChunkKey): Boolean {
        if (!player.isOnline || player.isDead || !settings.allowsGameMode(player.name, player.gameMode)) return false
        val location = player.location
        return location.world?.uid == key.worldId && (location.blockX shr 4) == key.x && (location.blockZ shr 4) == key.z
    }

    private fun allowsWorld(world: World): Boolean = world.name.lowercase(Locale.ROOT) in worlds

    private inline fun guarded(operation: String, action: () -> Unit) {
        try { action() }
        catch (failure: Exception) { report(operation, failure) }
        catch (failure: LinkageError) { report(operation, failure) }
    }

    private fun report(operation: String, failure: Throwable) {
        if (failures.add(operation)) plugin.logger.log(Level.WARNING, "AE world-cache $operation failed", failure)
    }

    fun closeAsync(): CompletableFuture<Void> {
        drain?.let { return it }
        closed = true
        tasks.close()
        pending.clear()
        HandlerList.unregisterAll(this)
        active.values.toList().forEach(::retire)
        return displays.closeAsync().also { drain = it }
    }

    override fun close() { closeAsync() }

    private companion object {
        const val HEADER_BYTES = 3 * Int.SIZE_BYTES
        const val MAX_ITEM_BYTES = 65_536
        const val MAX_HEIGHT_DIFFERENCE = 12.0
    }
}

private val WORLD_CACHE_GROUND = setOf(
    Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.ROOTED_DIRT, Material.PODZOL,
    Material.MYCELIUM, Material.MOSS_BLOCK, Material.STONE, Material.DEEPSLATE, Material.ANDESITE,
    Material.DIORITE, Material.GRANITE, Material.TUFF, Material.CALCITE, Material.SAND, Material.RED_SAND,
    Material.GRAVEL, Material.CLAY, Material.SNOW_BLOCK, Material.TERRACOTTA,
)

private val WORLD_CACHE_CONTAINERS = setOf(
    Material.CHEST, Material.BARREL, Material.HOPPER, Material.DROPPER, Material.DISPENSER,
    Material.FURNACE, Material.BLAST_FURNACE, Material.SMOKER, Material.BREWING_STAND,
    Material.CRAFTER, Material.CHISELED_BOOKSHELF, Material.DECORATED_POT,
) + Material.entries.filter { it.name.endsWith("_CHEST") || it.name.endsWith("SHULKER_BOX") || it.name.endsWith("_SHELF") }

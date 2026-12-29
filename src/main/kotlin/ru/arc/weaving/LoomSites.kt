package ru.arc.weaving

import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldguard.WorldGuard
import com.sk89q.worldguard.bukkit.WorldGuardPlugin
import com.sk89q.worldguard.protection.flags.Flags as WGFlags
import com.sk89q.worldguard.protection.flags.StateFlag
import dev.lone.itemsadder.api.CustomBlock
import dev.lone.itemsadder.api.ItemsAdder
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags as LandsFlags
import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Light
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.protection.PaperBlockProtection
import java.util.concurrent.CancellationException
import java.util.logging.Level

/** Chunk PDC records the machine footprint, never an item or a half-finished craft. */
internal class LoomSites(
    private val plugin: Plugin,
    private val work: BudgetedTaskQueue,
    private val display: LoomDisplay,
    private val stop: (Block) -> Unit,
) {
    private val key = NamespacedKey(plugin, "home_looms")
    private val lands by lazy { LoomLands(plugin) }
    private val sites = LinkedHashMap<Block, Site>()
    private val byChunk = mutableMapOf<Address, MutableSet<Site>>()
    private var warnedItemsAdder = false

    private data class Address(val world: World, val x: Int, val z: Int) {
        fun loaded() = world.isChunkLoaded(x, z)
    }

    /** The anchor is the front row's centre. Compute bounds without looking up any neighbouring block. */
    private class Site(val base: Block, val facing: BlockFace, val type: LoomType, val museum: Boolean = false) {
        val x = axis(base.x, facing.modX)
        val z = axis(base.z, facing.modZ)
        val y = base.y until base.y + type.height
        val chunks = chunksAround(0)
        var visible = false

        private fun axis(origin: Int, direction: Int): IntRange = when (direction) {
            0 -> (origin - type.width / 2)..(origin + type.width / 2)
            1 -> (origin - type.depth + 1)..origin
            else -> origin until origin + type.depth
        }

        fun chunksAround(padding: Int) = buildList {
            for (cx in ((x.first - padding) shr 4)..((x.last + padding) shr 4)) {
                for (cz in ((z.first - padding) shr 4)..((z.last + padding) shr 4)) add(Address(base.world, cx, cz))
            }
        }

        fun overlaps(other: Site) = this !== other && x.intersects(other.x) && y.intersects(other.y) && z.intersects(other.z)
        private fun IntRange.intersects(other: IntRange) = first <= other.last && other.first <= last

        // Never evaluate these until every part of the footprint is loaded and inside the build height.
        val cells by lazy(LazyThreadSafetyMode.NONE) {
            buildList { for (h in y) for (a in x) for (b in z) add(base.world.getBlockAt(a, h, b)) }
        }
        private val floor by lazy(LazyThreadSafetyMode.NONE) {
            cells.take(type.width * type.depth).map { it.getRelative(BlockFace.DOWN) }
        }

        fun supported() = floor.all { it.isSolid }
        fun clear() = cells.all { it == base || it.type.isAir || isAnchorLight(it) }

        // ItemsAdder writes light_level: 6 against the REAL block after CustomBlockPlaceEvent.
        private fun isAnchorLight(cell: Block): Boolean {
            if (cell.type != Material.LIGHT || base.getFace(cell)?.isCartesian != true) return false
            val light = cell.blockData as? Light ?: return false
            return light.level == 6 && !light.isWaterlogged
        }

        fun fitsHeight() = y.first > base.world.minHeight && y.last < base.world.maxHeight
        fun insideBorder() = base.world.worldBorder.let { border ->
            border.isInside(cells.first().location.toCenterLocation()) && border.isInside(cells.last().location.toCenterLocation())
        }
    }

    operator fun contains(base: Block) = base in sites
    fun type(base: Block): LoomType? = sites[base]?.type
    fun museum(base: Block) = sites[base]?.museum == true

    /** A world scene may restore its block after the chunk was already loaded. */
    fun restoreMuseum(base: Block): Boolean {
        if (!MuseumBench.matches(base)) return false
        if (base !in sites) register(Site(base, BlockFace.NORTH, LoomType.ASSEMBLY, museum = true))
        return museum(base)
    }

    /** A recipe card from a removed station cannot operate its replacement at the same coordinates. */
    fun visit(base: Block): () -> Boolean {
        val site = sites[base]
        return { site != null && sites[base] === site }
    }
    fun occupied(block: Block) = byChunk[block.address()]?.any { block.x in it.x && block.z in it.z && block.y in it.y } == true

    private fun overlaps(site: Site) = site.chunks.any { byChunk[it]?.any(site::overlaps) == true }

    fun issue(player: Player, base: Block, facing: BlockFace, type: LoomType): String? =
        placementIssue(player, Site(base, facing, type))

    /** No chunk scan. Only an uncancelled click on a verified, existing IA block can adopt it. */
    fun recover(player: Player, base: Block, type: LoomType): String? {
        if (anchorType(base) != type) return "Не удалось проверить основание станка"
        val site = Site(base, player.facing.oppositeFace, type)
        placementIssue(player, site)?.let { return it }
        if (!allowed(player, site.cells, placing = false)) return "Здесь нельзя пользоваться станком"
        place(base, site.facing, type)
        return null
    }

    fun cabinetSpace(player: Player, cells: List<Block>): Boolean =
        cells.none { occupied(it) || PaperBlockProtection.isProtected(it) } &&
            allowed(player, cells, placing = true, material = Material.BARREL)

    private fun placementIssue(player: Player, site: Site): String? {
        // A neighbouring, not-yet-loaded anchor could project into this footprint.
        if (!site.chunksAround(maxReach).all { it.loaded() }) return "Дождись загрузки площадки"
        obstruction(site)?.let { return it }
        if (player.world != site.base.world || site.cells.any { PaperBlockProtection.isProtected(it) } ||
            !allowed(player, site.cells, placing = true)
        ) return "Здесь нельзя поставить станок"
        return null
    }

    fun obstruction(base: Block): String? = sites[base]?.let { obstruction(it) }

    private fun obstruction(site: Site): String? {
        val type = site.type
        return when {
            !site.chunks.all { it.loaded() } -> "Дождись загрузки площадки"
            !site.fitsHeight() || overlaps(site) || !site.clear() ->
                "Освободи площадку ${type.width}×${type.depth} высотой ${type.height} бл."
            !site.supported() -> "Нужен сплошной пол ${type.width}×${type.depth} под станком"
            !site.insideBorder() -> "Станок выходит за границу мира"
            else -> null
        }
    }

    fun place(base: Block, facing: BlockFace, type: LoomType) {
        if (base in sites || !base.address().loaded()) return
        val data = base.chunk.persistentDataContainer
        val positions = data.get(key, PersistentDataType.INTEGER_ARRAY) ?: intArrayOf()
        val entry = encode(base, facing, type)
        val existing = positions.firstOrNull { (position(it) shr 2) == (position(entry) shr 2) && entryType(it) != null }
        if (existing == null) data.set(key, PersistentDataType.INTEGER_ARRAY, positions + entry)
        register(base, existing ?: entry)
    }

    fun discover(chunk: Chunk) {
        val address = Address(chunk.world, chunk.x, chunk.z)
        val entries = chunk.persistentDataContainer.get(key, PersistentDataType.INTEGER_ARRAY)
        // Reserve volumes before yielding, including while the ItemsAdder registry is still loading.
        if (entries != null) for (entry in entries) {
            val base = blockAt(chunk, entry) ?: continue
            if (base !in sites) register(base, entry)
        }
        // This fixed exhibit is owned by a world scene. It never writes a player placement record.
        MuseumBench.anchor(chunk)?.let(::restoreMuseum)
        val pending = byChunk[address]?.toList()?.iterator() ?: return
        work.submit({ chunk.isLoaded }) {
            val site = pending.next()
            if (sites[site.base] === site) refresh(site.base)
            !pending.hasNext()
        }.whenComplete { _, failure ->
            if (failure != null && failure !is CancellationException) {
                plugin.logger.log(Level.WARNING, "Could not restore a home loom", failure)
            }
        }
    }

    fun unload(chunk: Chunk) {
        val address = Address(chunk.world, chunk.x, chunk.z)
        for (site in byChunk[address]?.toList().orEmpty()) {
            // Keep protecting any loaded wing even if the anchor chunk itself goes away.
            if (site.chunks.any { it != address && it.loaded() }) hide(site) else forget(site)
        }
    }

    fun unloadWorld(world: World) {
        sites.values.filter { it.base.world == world }.forEach(::forget)
    }

    private fun register(base: Block, entry: Int) {
        val type = entryType(entry) ?: return // Leave unknown records untouched for newer versions.
        register(Site(base, directions[entry and 3], type))
    }

    private fun register(site: Site) {
        sites[site.base] = site
        site.chunks.forEach { byChunk.getOrPut(it) { mutableSetOf() }.add(site) }
    }

    private fun hide(site: Site) {
        if (!site.visible) return
        site.visible = false
        stop(site.base)
        display.remove(site.base)
    }

    private fun forget(site: Site) {
        hide(site)
        sites.remove(site.base)
        for (address in site.chunks) {
            val members = byChunk.getValue(address)
            members.remove(site)
            if (members.isEmpty()) byChunk.remove(address)
        }
    }

    /** Round-robin check catches edits without a Bukkit break event, with constant idle work. */
    fun inspectOne() {
        val oldest = sites.entries.firstOrNull() ?: return
        val base = oldest.key
        sites.putLast(base, oldest.value)
        refresh(base)
    }

    fun usable(player: Player, base: Block) =
        player.world == base.world && refresh(base) && (museum(base) || allowed(player, sites.getValue(base).cells, placing = false))

    fun refresh(base: Block): Boolean {
        val site = sites[base] ?: return false
        if (!base.address().loaded()) {
            if (site.chunks.none { it.loaded() }) forget(site) else hide(site)
            return false
        }
        val matches = if (site.museum) MuseumBench.matches(base) else readAnchor(base) {
            if (CustomBlock.isInRegistry(site.type.id)) CustomBlock.byAlreadyPlaced(base)?.namespacedID == site.type.id
            else null
        }
        if (matches == false) {
            if (site.museum) {
                forget(site)
                return false
            }
            val data = base.chunk.persistentDataContainer
            val positions = data.get(key, PersistentDataType.INTEGER_ARRAY) ?: intArrayOf()
            val entry = encode(base, site.facing, site.type)
            val left = positions.filterNot { it == entry }
            if (left.isEmpty()) data.remove(key) else data.set(key, PersistentDataType.INTEGER_ARRAY, left.toIntArray())
            // A different physical machine must pass placement checks before it can be adopted.
            forget(site)
            return false
        }
        val visible = matches == true && obstruction(site) == null
        if (!visible) hide(site)
        else if (!site.visible) {
            display.show(base, site.facing, site.type)
            site.visible = true
        }
        return visible
    }

    fun anchorType(base: Block): LoomType? = readAnchor(base) {
        LoomType.byId(CustomBlock.byAlreadyPlaced(base)?.namespacedID)?.takeIf { CustomBlock.isInRegistry(it.id) }
    }

    // Null means the registry cannot yet confirm or disprove an anchor. Keep the saved position.
    @Suppress("DEPRECATION") // The 3.x API marks the 4.x readiness check deprecated.
    private inline fun <T> readAnchor(base: Block, read: () -> T?): T? = try {
        if (base.address().loaded() && plugin.server.pluginManager.isPluginEnabled("ItemsAdder") && ItemsAdder.areItemsLoaded()) {
            read()
        } else null
    } catch (failure: Throwable) {
        if (failure !is RuntimeException && failure !is LinkageError) throw failure
        if (!warnedItemsAdder) {
            warnedItemsAdder = true
            plugin.logger.log(Level.WARNING, "Could not verify an ItemsAdder loom", failure)
        }
        null
    }

    private fun allowed(
        player: Player, cells: List<Block>, placing: Boolean, material: Material = Material.LOOM,
    ): Boolean {
        try {
            val plugins = plugin.server.pluginManager
            plugins.getPlugin("WorldGuard")?.let {
                if (!it.isEnabled) return false
                val platform = WorldGuard.getInstance().platform
                val user = WorldGuardPlugin.inst().wrapPlayer(player)
                if (!platform.sessionManager.hasBypass(user, BukkitAdapter.adapt(player.world))) {
                    val query = platform.regionContainer?.createQuery() ?: return false
                    val flags = if (placing) arrayOf(WGFlags.BLOCK_PLACE) else arrayOf(WGFlags.INTERACT, WGFlags.USE)
                    val interaction = if (placing) null else
                        WorldGuard.getInstance().flagRegistry.get("ia-placed-block-interact") as? StateFlag
                    for (cell in cells) {
                        val at = BukkitAdapter.adapt(cell.location)
                        if (!query.testBuild(at, user, *flags)) return false
                        if (interaction != null && query.queryState(at, user, interaction) == StateFlag.State.DENY) return false
                    }
                }
            }
            plugins.getPlugin("Lands")?.let {
                if (!it.isEnabled || !lands.allowed(player, cells, placing, material)) return false
            }
            return true
        } catch (_: Exception) {
            return false
        } catch (_: LinkageError) {
            return false
        }
    }

    companion object {
        private val directions = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)
        // The original two type bits stay at 31..30. Bit 29 extends the code without moving them.
        private val typeMasks = mapOf(
            LoomType.HOME to 0,
            LoomType.TABLE to (1 shl 30),
            LoomType.BROAD to (2 shl 30),
            LoomType.JACQUARD to (3 shl 30),
            LoomType.CARPENTER to (1 shl 29),
            LoomType.PRESS to ((1 shl 29) or (1 shl 30)),
            LoomType.ASSEMBLY to ((1 shl 29) or (2 shl 30)),
        )
        private val typesByMask = typeMasks.entries.associate { (type, mask) -> mask to type }
        private val maxReach = typeMasks.keys.maxOf { maxOf(it.width / 2, it.depth - 1) }

        private fun Block.address() = Address(world, x shr 4, z shr 4)

        internal fun footprint(base: Block, facing: BlockFace, type: LoomType = LoomType.HOME): List<Block> =
            Site(base, facing, type).cells

        // XOR with the sign extension of Y keeps all legacy records byte-identical, including below Y=0.
        internal fun encode(base: Block, facing: BlockFace, type: LoomType = LoomType.HOME): Int {
            val packed = (base.y shl 10) or ((base.z and 15) shl 6) or ((base.x and 15) shl 2) or directions.indexOf(facing)
            return packed xor typeMasks.getValue(type)
        }

        private fun position(entry: Int) = (entry shl 3) shr 3
        internal fun entryType(entry: Int): LoomType? = typesByMask[entry xor position(entry)]

        internal fun blockAt(chunk: Chunk, value: Int): Block? {
            val y = position(value) shr 10
            if (y !in chunk.world.minHeight until chunk.world.maxHeight - 1) return null
            return chunk.getBlock((value shr 2) and 15, y, (value shr 6) and 15)
        }
    }
}

// A lazy lambda returning LandsIntegration would still resolve that class when LoomSites starts.
private class LoomLands(plugin: Plugin) {
    private val lands = LandsIntegration.of(plugin)

    fun allowed(player: Player, cells: List<Block>, placing: Boolean, material: Material): Boolean {
        val world = lands.getWorld(player.world) ?: return true
        val user = lands.getLandPlayer(player.uniqueId) ?: return false
        val flag = if (placing) LandsFlags.BLOCK_PLACE else LandsFlags.INTERACT_MECHANISM
        return cells.all { world.hasRoleFlag(user, it.location, flag, material, false) }
    }
}

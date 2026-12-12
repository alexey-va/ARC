package ru.arc.weaving

import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldguard.WorldGuard
import com.sk89q.worldguard.bukkit.WorldGuardPlugin
import com.sk89q.worldguard.protection.flags.Flags as WGFlags
import dev.lone.itemsadder.api.CustomBlock
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags as LandsFlags
import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.protection.PaperBlockProtection
import java.util.concurrent.CancellationException
import java.util.logging.Level

/** Paper persists only position and orientation, never an item or a half-finished craft. */
internal class LoomSites(
    private val plugin: Plugin,
    private val work: BudgetedTaskQueue,
    private val display: LoomDisplay,
    private val stop: (Block) -> Unit,
) {
    private val key = NamespacedKey(plugin, "home_looms")
    private val lands by lazy { LandsIntegration.of(plugin) }
    private val occupied = mutableMapOf<Block, Block>()
    private val sites = LinkedHashMap<Block, Site>()
    private class Site(val facing: BlockFace, val cells: List<Block>, var visible: Boolean = false)

    operator fun contains(base: Block) = base in sites
    fun occupied(block: Block) = block in occupied

    fun issue(player: Player, base: Block, facing: BlockFace): String? {
        val world = base.world
        if (base.y <= world.minHeight || base.y + 1 >= world.maxHeight) return NO_ROOM
        val cells = footprint(base, facing)
        if (cells.any { it in occupied || !it.loaded() || (it != base && !it.type.isAir) }) return NO_ROOM
        if (cells.any { it.y == base.y && !it.getRelative(BlockFace.DOWN).isSolid }) return "Нужна опора под всей шириной станка"
        if (cells.any { !world.worldBorder.isInside(it.location.toCenterLocation()) || PaperBlockProtection.isProtected(it) } ||
            !allowed(player, cells, placing = true)
        ) return "Здесь нельзя поставить станок"
        return null
    }

    fun place(base: Block, facing: BlockFace) {
        if (base in sites) return
        val data = base.chunk.persistentDataContainer
        val positions = data.get(key, PersistentDataType.INTEGER_ARRAY) ?: intArrayOf()
        val entry = encode(base, facing)
        // A click can arrive while a loaded chunk is waiting its turn in the discovery queue.
        val existing = positions.firstOrNull { (it shr 2) == (entry shr 2) }
        if (existing == null) data.set(key, PersistentDataType.INTEGER_ARRAY, positions + entry)
        register(base, if (existing == null) facing else directions[existing and 3])
    }

    fun discover(chunk: Chunk) {
        val positions = chunk.persistentDataContainer.get(key, PersistentDataType.INTEGER_ARRAY) ?: return
        val entries = positions.iterator()
        if (!entries.hasNext()) return
        work.submit({ chunk.isLoaded }) {
            val encoded = entries.nextInt()
            val base = blockAt(chunk, encoded)
            if (base != null && base !in sites &&
                chunk.persistentDataContainer.get(key, PersistentDataType.INTEGER_ARRAY)?.contains(encoded) == true
            ) {
                register(base, directions[encoded and 3])
                refresh(base)
            }
            !entries.hasNext()
        }.whenComplete { _, failure ->
            if (failure != null && failure !is CancellationException) {
                plugin.logger.log(Level.WARNING, "Could not restore a home loom", failure)
            }
        }
    }

    fun unload(chunk: Chunk) {
        val positions = chunk.persistentDataContainer.get(key, PersistentDataType.INTEGER_ARRAY) ?: return
        for (encoded in positions) blockAt(chunk, encoded)?.let(::forget)
    }

    fun unloadWorld(world: org.bukkit.World) {
        sites.keys.filter { it.world == world }.forEach(::forget)
    }

    private fun register(base: Block, facing: BlockFace) {
        val cells = footprint(base, facing)
        sites[base] = Site(facing, cells)
        cells.forEach { occupied[it] = base }
    }

    private fun forget(base: Block) {
        val site = sites.remove(base) ?: return
        site.cells.forEach { occupied.remove(it, base) }
        stop(base)
        display.remove(base)
    }

    /** Round-robin check catches edits without a Bukkit break event, with constant idle work. */
    fun inspectOne() {
        val oldest = sites.entries.firstOrNull() ?: return
        val base = oldest.key
        sites.putLast(base, oldest.value)
        refresh(base)
    }

    fun usable(player: Player, base: Block) = refresh(base) && allowed(player, sites.getValue(base).cells, placing = false)

    fun refresh(base: Block): Boolean {
        val site = sites[base] ?: return false
        if (!base.loaded()) {
            forget(base)
            return false
        }
        // Never erase a valid record while ItemsAdder is starting or replacing its registry.
        val ready = plugin.server.pluginManager.isPluginEnabled("ItemsAdder") && CustomBlock.isInRegistry(LOOM_ID)
        if (ready && CustomBlock.byAlreadyPlaced(base)?.namespacedID != LOOM_ID) {
            val data = base.chunk.persistentDataContainer
            val positions = data.get(key, PersistentDataType.INTEGER_ARRAY) ?: intArrayOf()
            val left = positions.filterNot { it == encode(base, site.facing) }
            if (left.isEmpty()) data.remove(key) else data.set(key, PersistentDataType.INTEGER_ARRAY, left.toIntArray())
            forget(base)
            return false
        }
        val visible = ready && site.cells.all { it.loaded() && (it == base || it.type.isAir) }
        if (visible && !site.visible) display.show(base, site.facing)
        if (!visible && site.visible) {
            stop(base)
            display.remove(base)
        }
        site.visible = visible
        return visible
    }

    private fun allowed(player: Player, cells: List<Block>, placing: Boolean): Boolean {
        try {
            val plugins = plugin.server.pluginManager
            plugins.getPlugin("WorldGuard")?.let {
                if (!it.isEnabled) return false
                val platform = WorldGuard.getInstance().platform
                val user = WorldGuardPlugin.inst().wrapPlayer(player)
                if (!platform.sessionManager.hasBypass(user, BukkitAdapter.adapt(player.world))) {
                    val query = platform.regionContainer?.createQuery() ?: return false
                    val flags = if (placing) arrayOf(WGFlags.BLOCK_PLACE) else arrayOf(WGFlags.INTERACT, WGFlags.USE)
                    if (cells.any { !query.testBuild(BukkitAdapter.adapt(it.location), user, *flags) }) return false
                }
            }
            plugins.getPlugin("Lands")?.let {
                if (!it.isEnabled) return false
                val world = lands.getWorld(player.world) ?: return true
                val user = lands.getLandPlayer(player.uniqueId) ?: return false
                val flag = if (placing) LandsFlags.BLOCK_PLACE else LandsFlags.INTERACT_MECHANISM
                if (cells.any { !world.hasRoleFlag(user, it.location, flag, Material.LOOM, false) }) return false
            }
            return true
        } catch (_: Exception) {
            return false
        } catch (_: LinkageError) {
            return false
        }
    }

    companion object {
        private const val NO_ROOM = "Освободи 3 блока в ширину и 2 в высоту"
        private val directions = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)

        private fun Block.loaded(): Boolean = world.isChunkLoaded(x shr 4, z shr 4)

        internal fun footprint(base: Block, facing: BlockFace): List<Block> = buildList {
            for (height in 0..1) for (side in -1..1) add(base.getRelative(side * facing.modZ, height, side * facing.modX))
        }

        internal fun encode(base: Block, facing: BlockFace) =
            (base.y shl 10) or ((base.z and 15) shl 6) or ((base.x and 15) shl 2) or directions.indexOf(facing)

        internal fun blockAt(chunk: Chunk, value: Int): Block? {
            val y = value shr 10
            if (y !in chunk.world.minHeight until chunk.world.maxHeight - 1) return null
            return chunk.getBlock((value shr 2) and 15, y, (value shr 6) and 15)
        }
    }
}

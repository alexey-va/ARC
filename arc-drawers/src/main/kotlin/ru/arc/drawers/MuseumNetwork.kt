package ru.arc.drawers

import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Dropper
import org.bukkit.block.TileState
import org.bukkit.block.data.Directional
import org.bukkit.persistence.PersistentDataType.BYTE

/** Only this marked pair may bypass Spawn's container protection. Both blocks share one chunk. */
internal object MuseumNetwork {
    private const val X = -19
    private const val Y = 73
    private const val Z = -60
    private const val DISKS = 2
    private val marker = NamespacedKey("arcdrawers", "museum_network")
    private val bay = NamespacedKey("arcdrawers", "museum_disk")

    fun inMuseum(chunk: Chunk) = chunk.x == X shr 4 && chunk.z == Z shr 4 && chunk.world.name == MuseumDrawer.WORLD

    fun owns(block: Block): Boolean {
        if (block.y != Y || block.z != Z || block.x !in X..X + 1 || block.world.name != MuseumDrawer.WORLD ||
            !block.world.isChunkLoaded(X shr 4, Z shr 4)) return false
        val controller = block.x == X
        if (block.type != (if (controller) Material.BLAST_FURNACE else Material.DROPPER)) return false
        return (block.getState(false) as? TileState)?.persistentDataContainer?.get(marker, BYTE) ==
            (if (controller) 1 else 2).toByte()
    }

    fun controller(block: Block): Block = if (block.x == X) block else block.getRelative(BlockFace.WEST)

    /** Never refill an existing rack or adopt a visitor's disk, even after a partial installation. */
    fun install(chunk: Chunk, serverName: String, store: DrawerStore, items: DrawerItems): Boolean {
        if (serverName != "spawn" || !inMuseum(chunk)) return false
        val controller = chunk.getBlock(X and 15, Y, Z and 15)
        val rack = controller.getRelative(BlockFace.EAST)
        if (store.find(controller) != null || store.find(rack) != null) return false
        if (controller.type == Material.AIR && rack.type == Material.AIR) {
            val disks = List(DISKS) { i ->
                items.create(DrawerItem.DISK).apply {
                    editMeta { it.persistentDataContainer.set(bay, BYTE, (i + 1).toByte()) }
                }
            }
            controller.setType(Material.BLAST_FURNACE, false)
            val furnace = controller.state as TileState
            furnace.blockData = (furnace.blockData as Directional).apply { facing = BlockFace.SOUTH }
            furnace.persistentDataContainer.set(marker, BYTE, 1)
            if (!furnace.update(false, false)) return false
            store.setController(controller, true)
            rack.setType(Material.DROPPER, false)
            val dropper = rack.state as Dropper
            dropper.blockData = (dropper.blockData as Directional).apply { facing = BlockFace.SOUTH }
            dropper.persistentDataContainer.set(marker, BYTE, 2)
            disks.forEachIndexed { index, item -> dropper.snapshotInventory.setItem(index, item) }
            if (!store.disks.mark(dropper)) return false
        }
        if (!owns(controller) || !store.isController(controller) || !owns(rack)) return false
        val dropper = store.disks.rack(rack) ?: return false
        return complete(dropper, store.disks.mounted(dropper))
    }

    /** Require the original two marked bays, including their current contents, before serving a view. */
    fun complete(dropper: Dropper, mounted: Map<Int, DiskStorage.Mounted>): Boolean {
        if (mounted.size != DISKS || !owns(dropper.block)) return false
        val inventory = dropper.inventory
        for (i in 0 until inventory.size) {
            val live = inventory.getItem(i)
            if (i >= DISKS) {
                if (live != null && !live.isEmpty) return false
            } else if (live == null || live.persistentDataContainer.get(bay, BYTE) != (i + 1).toByte() ||
                live != mounted[i]?.item) return false
        }
        return true
    }
}

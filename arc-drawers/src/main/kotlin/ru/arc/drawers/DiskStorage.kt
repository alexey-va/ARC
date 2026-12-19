package ru.arc.drawers

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.Dropper
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.logging.Level

/** A disk is the only copy of its stock. The native dropper holds nine real, movable items. */
internal class DiskStorage(private val plugin: Plugin) {
    internal data class Mounted(val item: ItemStack, val drawer: Drawer)

    private val marker = NamespacedKey(plugin, "disk_rack")
    private val type = NamespacedKey(plugin, "item")
    private val header = NamespacedKey(plugin, "disk_header")
    private val samples = List(DrawerLayout.DISK.slotCount) { NamespacedKey(plugin, "disk_sample_$it") }

    fun mark(rack: Dropper): Boolean {
        rack.persistentDataContainer.set(marker, PersistentDataType.BYTE, 1)
        rack.customName(DrawerText.message("disk_rack"))
        return rack.update(false, false)
    }

    fun rack(block: Block): Dropper? {
        if (block.type != Material.DROPPER) return null
        return (block.getState(false) as? Dropper)?.takeIf { it.persistentDataContainer.has(marker, PersistentDataType.BYTE) }
    }

    fun isDisk(item: ItemStack?) = item?.amount == 1 && DrawerItem.identify(item, type) == DrawerItem.DISK

    fun read(item: ItemStack): Mounted {
        require(isDisk(item))
        val data = item.persistentDataContainer
        val bytes = requireNotNull(data.get(header, PersistentDataType.BYTE_ARRAY))
        val drawer = DrawerHeader.decode(bytes, disk = true) { index ->
            data.get(samples[index], PersistentDataType.BYTE_ARRAY)?.let { payload ->
                require(payload.size in 1..MAX_SAMPLE_BYTES)
                val sample = ItemStack.deserializeBytes(payload)
                require(!sample.isEmpty && sample.amount == 1 && !isDisk(sample))
                DrawerSample(sample)
            }
        }
        return Mounted(item.clone(), drawer)
    }

    fun mounted(rack: Dropper): MutableMap<Int, Mounted> {
        val result = mutableMapOf<Int, Mounted>()
        rack.inventory.contents.forEachIndexed { index, item ->
            if (item != null && isDisk(item)) {
                try {
                    result[index] = read(item)
                } catch (failure: Exception) {
                    // Leave the unreadable disk in the rack, recoverable by the owner.
                    plugin.logger.log(Level.WARNING, "Cannot read storage disk in bay $index at ${rack.location}", failure)
                }
            }
        }
        return result
    }

    /** Serialize only a newly assigned sample. Count-only writes change the compact header and tooltip. */
    fun updated(before: Mounted, next: Drawer, index: Int): Mounted? {
        val old = before.drawer.slots[index].sample
        val sample = next.slots[index].sample
        val bytes = if (old !== sample && sample != null) {
            val item = sample.item
            // Never make a disk a recursive bag. Physical barrels retain their ordinary item rules.
            val meta = item.itemMeta
            if (isDisk(item) || Tag.SHULKER_BOXES.isTagged(item.type) ||
                meta is BlockStateMeta && meta.hasBlockState() || meta is BundleMeta && meta.hasItems()) return null
            item.serializeAsBytes().takeIf { it.size <= MAX_SAMPLE_BYTES } ?: return null
        } else null
        val disk = before.item.clone()
        disk.editMeta { meta ->
            val data = meta.persistentDataContainer
            data.set(header, PersistentDataType.BYTE_ARRAY, DrawerHeader.encode(next))
            if (old !== sample) {
                if (bytes == null) data.remove(samples[index])
                else data.set(samples[index], PersistentDataType.BYTE_ARRAY, bytes)
            }
            meta.lore(diskLore(next.slots.count { it.count > 0 }, next.slots.sumOf { it.count }))
        }
        return Mounted(disk, next)
    }

    private companion object {
        // A portable item may cross the network in a window full of other disks.
        const val MAX_SAMPLE_BYTES = 4096
    }
}

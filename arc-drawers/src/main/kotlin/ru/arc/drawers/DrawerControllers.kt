package ru.arc.drawers

import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import java.util.UUID

internal data class ControllerDeposit(val consumed: Int, val discarded: Int, val diskRejected: Boolean = false) {
    val stored get() = consumed - discarded
}

internal data class ControllerStock(val item: ItemStack, val count: Int)

internal data class ControllerOverview(
    val drawers: Set<Block>, val slots: Int, val occupied: Int, val racks: Int = 0, val disks: Int = 0,
)

/** Main-thread index of connected drawers. Neither topology discovery nor item routing has a tick task. */
internal class DrawerControllers(private val store: DrawerStore, private val refresh: (Block, Drawer, Int) -> Unit) : AutoCloseable {
    private data class ChunkPosition(val world: UUID, val x: Int, val z: Int)
    private data class Slot(val block: Block, val index: Int, val bay: Int? = null)
    private data class Candidate(val slot: Slot, val drawer: Drawer, val room: Int)
    private data class Entry(val key: ItemStack?, val count: Int, val writable: Boolean, val voiding: Boolean)

    private class Network(val controller: Block, var revision: Long) {
        val museum = MuseumNetwork.owns(controller)
        val parents = LinkedHashMap<Block, Block>()
        val chunks = HashSet<ChunkPosition>()
        val racks = HashMap<Block, MutableMap<Int, DiskStorage.Mounted>>()
        val stored = LinkedHashMap<ItemStack, LinkedHashMap<Slot, Int>>()
        // Null denotes an unassigned, unlocked compartment. Automation never requests it.
        val writable = HashMap<ItemStack?, LinkedHashSet<Slot>>()
        val voiding = HashMap<ItemStack, LinkedHashSet<Slot>>()
        lateinit var overview: ControllerOverview
        var dirty = false
    }

    private var revision = 0L
    private val networks = HashMap<Block, Network>()
    private val watchingChunks = HashMap<ChunkPosition, MutableSet<Network>>()
    private val watchingDrawers = HashMap<Block, MutableSet<Network>>()

    val size: Int get() = networks.size
    // A rack may be shared. Bound both loops, and never rebuild a dirty network for diagnostics.
    val indexedRacks: Int? get() {
        if (networks.size > 64) return null
        val racks = HashSet<Block>()
        var remaining = 128
        for (network in networks.values) {
            if (network.dirty) continue
            remaining -= network.racks.size
            if (remaining < 0) return null
            racks.addAll(network.racks.keys)
        }
        return racks.size
    }

    // Racks are actual Bukkit inventories. Re-read all nine bays after a native transfer.
    fun rackChanged(block: Block) {
        watchingChunks[chunkOf(block)]?.forEach { it.dirty = true }
    }

    fun revision(controller: Block): Long? = current(controller)?.revision

    fun stock(controller: Block, allows: (Block) -> Boolean): List<ControllerStock>? {
        val network = current(controller) ?: return null
        return network.stored.mapNotNull { (item, slots) ->
            val total = slots.entries.sumOf { (slot, count) -> if (allows(slot.block)) count else 0 }
            if (total > 0) ControllerStock(item, total) else null
        }
    }

    /** Drain the smallest matching stocks first so an unlocked cell can be reused. */
    fun take(controller: Block, item: ItemStack, amount: Int, allows: (Block) -> Boolean, credit: (Int) -> Unit): Int {
        require(amount in 1..item.maxStackSize)
        val network = current(controller) ?: return 0
        val key = item.asOne()
        val slots = network.stored[key] ?: return 0
        var remaining = amount
        // Saving a drawer also mutates the index. Only the matching slots need a snapshot.
        for ((slot, _) in slots.entries.sortedBy { it.value }) {
            if (!allows(slot.block)) continue
            val drawer = connected(network, slot) ?: break
            val source = drawer.slots.getOrNull(slot.index) ?: break
            if (source.sample?.item != key || source.count <= 0) break
            val moved = minOf(remaining, source.count)
            val next = drawer.take(slot.index, moved)
            if (!save(network, slot, next, drawer)) break
            credit(moved)
            remaining -= moved
            if (slot.bay == null) refresh(slot.block, next, slot.index)
            if (remaining == 0) break
        }
        return amount - remaining
    }

    fun overview(controller: Block): ControllerOverview? = current(controller)?.overview

    fun accepts(controller: Block, item: ItemStack): Boolean {
        val network = current(controller) ?: return false
        val key = item.asOne()
        return key in network.writable || key in network.voiding
    }

    /** Player transfers bypass void upgrades and debit only after each individual write. */
    fun insert(
        controller: Block,
        item: ItemStack,
        amount: Int,
        allows: ((Block) -> Boolean)? = null,
        assign: Boolean = false,
        debit: (Int) -> Unit = {},
    ): ControllerDeposit {
        require(amount > 0)
        var network = current(controller) ?: return ControllerDeposit(0, 0)
        val key = item.asOne()
        var remaining = amount
        var discarded = 0
        var allowDisks = true
        while (remaining > 0) {
            val destination = choose(network, key, allows, assign, allowDisks) ?: break
            // choose can rebuild after a native change that did not fire a Bukkit block event.
            network = networks.getValue(controller)
            val (slot, drawer, room) = destination
            // Fill all usable space before a matching overflow upgrade is allowed to discard anything.
            val wanted = if (room > 0) minOf(room, remaining) else remaining
            val result = drawer.insert(slot.index, key, wanted) ?: break
            if (!save(network, slot, result.drawer, drawer)) {
                if (network.dirty) break
                // A portable disk cannot store a nested container or an oversized native item.
                allowDisks = false
                continue
            }
            debit(result.consumed)
            remaining -= result.consumed
            discarded += result.discarded
            if (slot.bay == null && result.drawer !== drawer) refresh(slot.block, result.drawer, slot.index)
        }
        return ControllerDeposit(amount - remaining, discarded, diskRejected = !allowDisks && remaining > 0)
    }

    fun drawerChanged(block: Block, previous: Drawer?, next: Drawer?) {
        if (previous == null || next == null) {
            watchingChunks[chunkOf(block)]?.forEach { it.dirty = true }
            return
        }
        changed(block, previous, next, null)
    }

    private fun save(network: Network, slot: Slot, next: Drawer, previous: Drawer): Boolean {
        val bay = slot.bay
        if (bay == null) {
            store.save(slot.block, next, previous)
            return true
        }
        val disk = network.racks.getValue(slot.block).getValue(bay)
        val updated = store.disks.updated(disk, next, slot.index) ?: return false
        val rack = store.disks.rack(slot.block)
        if (rack == null || rack.inventory.getItem(bay) != disk.item) {
            rackChanged(slot.block)
            return false
        }
        rack.inventory.setItem(bay, updated.item)
        for (watcher in watchingDrawers[slot.block].orEmpty()) {
            if (watcher.dirty) continue
            val bays = watcher.racks[slot.block]
            if (bays == null || bays[bay]?.item != disk.item) watcher.dirty = true
            else bays[bay] = updated
        }
        changed(slot.block, previous, next, bay)
        return true
    }

    private fun changed(block: Block, previous: Drawer, next: Drawer, bay: Int?) {
        val watchers = watchingDrawers[block] ?: return
        val occupiedChange = next.slots.count { it.count > 0 } - previous.slots.count { it.count > 0 }
        if (occupiedChange != 0) for (network in watchers) {
            if (network.dirty) continue
            val before = network.overview
            network.overview = before.copy(occupied = before.occupied + occupiedChange)
        }
        val rulesChanged = previous.capacity != next.capacity || previous.voidOverflow != next.voidOverflow || previous.locked != next.locked
        for (index in next.slots.indices) {
            if (!rulesChanged && previous.slots[index] === next.slots[index]) continue
            val before = entry(previous, index)
            val after = entry(next, index)
            if (before == after) continue
            val slot = Slot(block, index, bay)
            for (network in watchers) {
                if (network.dirty) continue
                network.revision = ++revision
                // Keep destination priority stable while hoppers are filling a cell.
                if (before != null && after != null && before.key == after.key && before.count > 0 &&
                    after.count > 0 && before.writable == after.writable && before.voiding == after.voiding) {
                    network.stored.getValue(requireNotNull(after.key))[slot] = after.count
                } else {
                    removeEntry(network, slot, before)
                    addEntry(network, slot, after)
                }
            }
        }
    }

    fun chunkChanged(chunk: Chunk, unloading: Boolean = false) {
        val position = ChunkPosition(chunk.world.uid, chunk.x, chunk.z)
        val watchers = watchingChunks[position] ?: return
        if (unloading) {
            watchers.filter { chunkOf(it.controller) == position }.forEach { remove(it.controller) }
        }
        watchingChunks[position]?.forEach { it.dirty = true }
    }

    fun worldUnloaded(world: UUID) {
        networks.keys.filter { it.world.uid == world }.forEach(::remove)
    }

    fun remove(controller: Block) {
        val network = networks.remove(controller) ?: return
        network.chunks.forEach { unwatch(watchingChunks, it, network) }
        network.parents.keys.forEach { unwatch(watchingDrawers, it, network) }
    }

    override fun close() {
        networks.clear()
        watchingChunks.clear()
        watchingDrawers.clear()
    }

    private fun current(controller: Block): Network? {
        if (!store.isController(controller)) {
            remove(controller)
            return null
        }
        val network = networks[controller]?.takeUnless { it.dirty || it.museum != MuseumNetwork.owns(controller) }
            ?: discover(controller)
        if (network.museum) {
            val (block, mounted) = network.racks.entries.singleOrNull() ?: return null
            val rack = store.disks.rack(block) ?: return null
            if (!MuseumNetwork.complete(rack, mounted)) return null
        }
        return network
    }

    private fun choose(
        network: Network, key: ItemStack, allows: ((Block) -> Boolean)?, assign: Boolean, allowDisks: Boolean,
    ): Candidate? {
        var current = network
        repeat(2) {
            fun first(slots: Set<Slot>?) = slots?.firstOrNull {
                (allowDisks || it.bay == null) && allows?.invoke(it.block) != false
            }
            val slot = first(current.writable[key])
                ?: when {
                    allows == null -> first(current.voiding[key])
                    assign -> first(current.writable[null])
                    else -> null
                } ?: return null
            val target = connected(current, slot)
            val cell = target?.slots?.getOrNull(slot.index)
            if (target != null && cell != null &&
                (cell.sample?.item == key || (assign && cell.sample == null && !target.locked))) {
                val room = target.limit(key) - cell.count
                if (room > 0 || (allows == null && target.voidOverflow)) return Candidate(slot, target, room)
            }
            if (it == 0) current = discover(network.controller)
        }
        return null
    }

    // Only re-read the selected path. An out-of-band break invalidates this topology.
    private fun connected(network: Network, slot: Slot): Drawer? {
        var block = slot.block
        var target: Drawer? = null
        while (block != network.controller) {
            if (!loaded(block) || network.museum != MuseumNetwork.owns(block)) return stale(network)
            if (block in network.racks) {
                val rack = store.disks.rack(block) ?: return stale(network)
                if (block == slot.block) {
                    val bay = slot.bay ?: return stale(network)
                    val mounted = network.racks.getValue(block)[bay] ?: return stale(network)
                    if (rack.inventory.getItem(bay) != mounted.item) return stale(network)
                    target = mounted.drawer
                }
            } else {
                val drawer = drawerAt(block) ?: return stale(network)
                if (block == slot.block) target = drawer
            }
            block = network.parents.getValue(block)
        }
        return target
    }

    private fun stale(network: Network): Drawer? {
        network.dirty = true
        return null
    }

    private fun discover(controller: Block): Network {
        remove(controller)
        val network = Network(controller, ++revision)
        val seen = HashSet<Block>().apply { add(controller) }
        val queue = ArrayDeque<Pair<Block, Int>>().apply { add(controller to 0) }
        network.chunks += chunkOf(controller)
        var slots = 0
        var occupied = 0
        while (queue.isNotEmpty()) {
            val (block, depth) = queue.removeFirst()
            for (face in NEIGHBORS) {
                val next = block.getRelative(face)
                if (!seen.add(next)) continue
                // Watch the frontier too, including currently unloaded chunks.
                network.chunks += chunkOf(next)
                // A public terminal must never see a neighbouring private container, or vice versa.
                if (!loaded(next) || network.museum != MuseumNetwork.owns(next)) continue
                fun index(drawer: Drawer, bay: Int?) {
                    slots += drawer.slots.size
                    occupied += drawer.slots.count { it.count > 0 }
                    drawer.slots.indices.forEach { i -> addEntry(network, Slot(next, i, bay), entry(drawer, i)) }
                }
                val drawer = drawerAt(next)
                if (drawer != null) index(drawer, null) else {
                    val rack = store.disks.rack(next) ?: continue
                    val disks = store.disks.mounted(rack)
                    network.racks[next] = disks
                    disks.forEach { (bay, disk) -> index(disk.drawer, bay) }
                }
                network.parents[next] = block
                if (depth + 1 < RANGE) queue.addLast(next to depth + 1)
            }
        }
        network.overview = ControllerOverview(network.parents.keys, slots, occupied,
            network.racks.size, network.racks.values.sumOf { it.size })
        networks[controller] = network
        network.chunks.forEach { watchingChunks.getOrPut(it, ::HashSet).add(network) }
        network.parents.keys.forEach { watchingDrawers.getOrPut(it, ::HashSet).add(network) }
        return network
    }

    private fun loaded(block: Block) = block.y in block.world.minHeight until block.world.maxHeight &&
        block.world.isChunkLoaded(block.x shr 4, block.z shr 4)

    private fun drawerAt(block: Block): Drawer? = if (block.type == Material.BARREL) store.find(block)?.drawer else null

    private fun entry(drawer: Drawer, index: Int): Entry? {
        val slot = drawer.slots[index]
        val key = slot.sample?.item
        if (key == null && drawer.locked) return null
        return Entry(key, slot.count, key == null || slot.count < drawer.limit(key), drawer.voidOverflow)
    }

    private fun addEntry(network: Network, slot: Slot, entry: Entry?) {
        if (entry == null) return
        if (entry.writable) network.writable.getOrPut(entry.key, ::LinkedHashSet).add(slot)
        val key = entry.key ?: return
        if (entry.voiding) network.voiding.getOrPut(key, ::LinkedHashSet).add(slot)
        if (entry.count > 0) network.stored.getOrPut(key, ::LinkedHashMap)[slot] = entry.count
    }

    private fun removeEntry(network: Network, slot: Slot, entry: Entry?) {
        if (entry == null) return
        unwatch(network.writable, entry.key, slot)
        val key = entry.key ?: return
        unwatch(network.voiding, key, slot)
        network.stored[key]?.let { if (it.remove(slot) != null && it.isEmpty()) network.stored.remove(key) }
    }

    private fun chunkOf(block: Block) = ChunkPosition(block.world.uid, block.x shr 4, block.z shr 4)

    private fun <K, V> unwatch(map: MutableMap<K, out MutableSet<V>>, key: K, value: V) {
        val set = map[key] ?: return
        set.remove(value)
        if (set.isEmpty()) map.remove(key)
    }

    private companion object {
        const val RANGE = 12
        val NEIGHBORS = listOf(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST, BlockFace.UP, BlockFace.DOWN)
    }
}

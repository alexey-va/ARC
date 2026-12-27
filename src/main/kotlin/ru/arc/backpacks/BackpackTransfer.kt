package ru.arc.backpacks

import org.bukkit.Material
import org.bukkit.inventory.ItemStack

/** Plans transfers on cargo and chest snapshots. The caller validates and applies the snapshots. */
internal object BackpackTransfer {
    private const val INGREDIENTS_PER_BLOCK = 9
    private val recipes = mapOf(
        Material.IRON_INGOT to Material.IRON_BLOCK,
        Material.GOLD_INGOT to Material.GOLD_BLOCK,
        Material.COPPER_INGOT to Material.COPPER_BLOCK,
        Material.DIAMOND to Material.DIAMOND_BLOCK,
        Material.EMERALD to Material.EMERALD_BLOCK,
    )
    private val excludedBuildingBlocks = setOf(
        Material.CHEST, Material.BARREL, Material.SHULKER_BOX, Material.CHISELED_BOOKSHELF,
        Material.HOPPER, Material.DROPPER, Material.DISPENSER, Material.CRAFTER, Material.DECORATED_POT,
        Material.FURNACE, Material.BLAST_FURNACE, Material.SMOKER, Material.BREWING_STAND,
        Material.LECTERN, Material.JUKEBOX, Material.CAMPFIRE, Material.SOUL_CAMPFIRE,
        Material.BEE_NEST, Material.BEEHIVE, Material.SPAWNER, Material.TRIAL_SPAWNER, Material.VAULT,
        Material.BARRIER, Material.LIGHT, Material.COMMAND_BLOCK, Material.CHAIN_COMMAND_BLOCK,
        Material.REPEATING_COMMAND_BLOCK, Material.STRUCTURE_BLOCK, Material.STRUCTURE_VOID,
        Material.JIGSAW, Material.TEST_BLOCK, Material.TEST_INSTANCE_BLOCK,
    )

    fun collect(cargo: Array<ItemStack?>, incoming: ItemStack, compact: Boolean): Int {
        if (incoming.isEmpty) return 0
        if (!compact) return insert(cargo, incoming, incoming.amount)

        val result = cargo.copyOf()
        val ingredient = incoming.type
        val block = recipes[ingredient]?.takeIf { incoming.isSimilar(ItemStack(ingredient)) }
        var remaining = incoming.amount
        do {
            val before = remaining
            remaining -= insert(result, incoming, remaining)
            // A complete recipe can fit even when its incoming ingredients cannot fit as loose items.
            val packed = if (block != null && remaining > 0) pack(result, ingredient, block, remaining) else null
            remaining -= packed ?: 0
            val changed = compact(result)
        } while (remaining > 0 && (remaining < before || packed != null || changed))

        val collected = incoming.amount - remaining
        if (collected > 0) result.copyInto(cargo)
        return collected
    }

    fun compact(cargo: Array<ItemStack?>): Boolean {
        var changed = false
        do {
            var packed = false
            for ((ingredient, block) in recipes) {
                if (cargo.any { it?.type == ingredient } && pack(cargo, ingredient, block) != null) packed = true
            }
            if (packed) changed = true
        } while (packed)
        return changed
    }

    fun isBuildingBlock(item: ItemStack): Boolean {
        if (item.isEmpty) return false
        val type = item.type
        return type.isBlock && type.isItem && type !in excludedBuildingBlocks &&
            !type.name.endsWith("_CHEST") && !type.name.endsWith("_SHULKER_BOX") &&
            !type.name.endsWith("_SHELF") && item.isSimilar(ItemStack(type))
    }

    /** Supply the saved block type and a count of zero if placement emptied the hand. */
    fun refill(cargo: Array<ItemStack?>, hand: ItemStack, handAmount: Int = hand.amount): Int {
        if (!isBuildingBlock(hand) || handAmount !in 0 until hand.maxStackSize) return 0
        val needed = hand.maxStackSize - handAmount
        var remaining = needed
        for (slot in cargo.indices) {
            if (remaining == 0) break
            val source = cargo[slot] ?: continue
            if (source.isEmpty || source.type != hand.type || !source.isSimilar(hand)) continue
            val taken = minOf(source.amount, remaining)
            cargo[slot] = remainder(source, taken)
            remaining -= taken
        }
        return needed - remaining
    }

    fun unload(cargo: Array<ItemStack?>, chest: Array<ItemStack?>, maxStackSize: Int): Int {
        if (maxStackSize <= 0) return 0
        val original = chest.filterNotNull().filterNot(ItemStack::isEmpty)
        var moved = 0
        for (slot in cargo.indices) {
            val source = cargo[slot] ?: continue
            if (source.isEmpty || original.none { it.type == source.type && it.isSimilar(source) }) continue
            val inserted = insert(chest, source, source.amount, maxStackSize)
            if (inserted > 0) cargo[slot] = remainder(source, inserted)
            moved += inserted
        }
        return moved
    }

    /**
     * Plans the most intake, then the most complete recipes possible with the same storage.
     * A non-null result is the number of incoming ingredients accepted, possibly zero.
     */
    private fun pack(
        cargo: Array<ItemStack?>,
        ingredient: Material,
        block: Material,
        incoming: Int = 0,
    ): Int? {
        val loose = ItemStack(ingredient)
        val packed = ItemStack(block)
        val looseLimit = loose.maxStackSize
        val blockLimit = packed.maxStackSize
        val sourceSlots = mutableListOf<Int>()
        var emptySlots = 0
        var looseAmount = 0L
        var blockRoom = 0
        for (slot in cargo.indices) {
            val existing = cargo[slot]
            when {
                existing == null || existing.isEmpty -> emptySlots++
                existing.type == ingredient && existing.isSimilar(loose) -> {
                    sourceSlots += slot
                    looseAmount += existing.amount
                }
                existing.type == block && existing.isSimilar(packed) -> {
                    blockRoom += (blockLimit - existing.amount).coerceAtLeast(0)
                }
            }
        }

        val total = looseAmount + incoming
        if (total < INGREDIENTS_PER_BLOCK) return null
        val slots = emptySlots + sourceSlots.size
        var bestStored = looseAmount
        var bestBlocks = 0
        for (blockSlots in 0..slots) {
            val blockCapacity = blockRoom + blockSlots * blockLimit
            val looseCapacity = (slots - blockSlots) * looseLimit
            val capacity = blockCapacity.toLong() * INGREDIENTS_PER_BLOCK + looseCapacity
            var stored = minOf(total, capacity)
            // Each loose stack can hold the full remainder of a 9-to-1 recipe when one slot is available.
            if (looseCapacity == 0) stored -= stored % INGREDIENTS_PER_BLOCK
            val blocks = minOf(stored / INGREDIENTS_PER_BLOCK, blockCapacity.toLong()).toInt()
            if (blocks > 0 && (stored > bestStored || stored == bestStored && blocks > bestBlocks)) {
                bestStored = stored
                bestBlocks = blocks
            }
        }
        if (bestBlocks == 0) return null

        var remainder = (bestStored - bestBlocks.toLong() * INGREDIENTS_PER_BLOCK).toInt()
        for (slot in sourceSlots) {
            val keep = minOf(remainder, looseLimit)
            cargo[slot] = if (keep == 0) null else loose.asQuantity(keep)
            remainder -= keep
        }
        check(insert(cargo, loose, remainder) == remainder)
        check(insert(cargo, packed, bestBlocks) == bestBlocks)
        return (bestStored - looseAmount).toInt()
    }

    private fun insert(
        slots: Array<ItemStack?>,
        source: ItemStack,
        amount: Int,
        maxStackSize: Int = source.maxStackSize,
    ): Int {
        val limit = minOf(source.maxStackSize, maxStackSize)
        if (amount <= 0 || limit <= 0) return 0
        var remaining = amount
        for (slot in slots.indices) {
            val existing = slots[slot] ?: continue
            if (existing.isEmpty || existing.type != source.type || !existing.isSimilar(source)) continue
            val capacity = minOf(limit, existing.maxStackSize) - existing.amount
            if (capacity <= 0) continue
            val added = minOf(remaining, capacity)
            slots[slot] = existing.asQuantity(existing.amount + added)
            remaining -= added
            if (remaining == 0) return amount
        }
        for (slot in slots.indices) {
            if (slots[slot]?.isEmpty == false) continue
            val added = minOf(remaining, limit)
            slots[slot] = source.asQuantity(added)
            remaining -= added
            if (remaining == 0) return amount
        }
        return amount - remaining
    }

    private fun remainder(stack: ItemStack, moved: Int): ItemStack? =
        if (moved == stack.amount) null else stack.asQuantity(stack.amount - moved)
}

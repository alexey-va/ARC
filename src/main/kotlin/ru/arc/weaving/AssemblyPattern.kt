package ru.arc.weaving

import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe

/** An order exists only in memory. An inventory write is allowed only after the final physical step. */
internal sealed interface WorkshopPattern {
    val id: String
    val unit: FurnitureRecipe
    val recipe: FurnitureRecipe
    val color: DyeColor?
    val materials: List<WorkshopMaterial>

    fun quantity(skill: FurnitureSkill) = when (this) {
        is LoomPattern -> skill.output(id, recipe.amount)
        is AssemblyPattern -> 1
    }

    fun exchange(
        storage: Array<ItemStack?>, output: ItemStack, creative: Boolean = false, skill: FurnitureSkill = FurnitureSkill(),
        heldSlot: Int? = null,
    ): LoomPattern.Exchange = exchangeWorkshop(storage, output, materials, quantity(skill), creative,
        if (this is AssemblyPattern) heldSlot else null)
}

/** Plan withdrawal and delivery against one snapshot. The caller publishes only a complete exchange. */
internal fun exchangeWorkshop(
    storage: Array<ItemStack?>, output: ItemStack, materials: List<WorkshopMaterial>, quantity: Int, creative: Boolean,
    heldSlot: Int? = null,
): LoomPattern.Exchange {
    val next = storage.copyOf()
    if (!creative) {
        for (material in materials) {
            var needed = material.need
            // Empty small stacks first. The space they release can hold the finished item.
            val slots = next.indices.filter { material.matches(next[it]) }.sortedBy { next[it]?.amount }
            for (slot in slots) {
                val item = checkNotNull(next[slot])
                val take = minOf(needed, item.amount)
                next[slot] = if (item.amount == take) null else item.clone().apply { amount -= take }
                needed -= take
                if (needed == 0) break
            }
            if (needed > 0) return LoomPattern.Exchange.Missing
        }
    }
    var remaining = quantity
    for (stacking in listOf(true, false)) {
        for ((slot, item) in next.withIndex()) {
            val occupied = item != null && !item.isEmpty
            if (occupied != stacking || occupied && !output.isSimilar(item)) continue
            val count = if (occupied) checkNotNull(item).amount else 0
            val add = minOf(remaining, output.maxStackSize - count)
            if (add <= 0) continue
            next[slot] = output.clone().apply { amount = count + add }
            remaining -= add
            if (remaining == 0) {
                // Commit the hand and the previous stack in the same inventory snapshot.
                if (heldSlot != null && heldSlot in next.indices && heldSlot != slot) {
                    val previous = next[heldSlot]
                    next[heldSlot] = next[slot]
                    next[slot] = previous
                }
                return LoomPattern.Exchange.Ready(next)
            }
        }
    }
    return LoomPattern.Exchange.Full
}

/** Full stack identity matters. Paper, another fabric, and renamed vanilla items are not substitutes. */
internal class WorkshopMaterial(val key: String, val sample: ItemStack, val need: Int) {
    fun matches(item: ItemStack?) = item != null && !item.isEmpty && sample.isSimilar(item)
    fun count(storage: Array<ItemStack?>) = storage.sumOf { if (matches(it)) checkNotNull(it).amount else 0 }
}

internal class AssemblyPattern private constructor(
    override val id: String,
    override val unit: FurnitureRecipe,
    override val materials: List<WorkshopMaterial>,
) : WorkshopPattern {
    override val recipe get() = unit
    override val color = materials.firstNotNullOfOrNull { part ->
        WorkshopProduct.entries.find { it.id == part.key }?.color
    }

    companion object {
        /** The scanner owns the shape. Repeated cells are units of one material, never separate inventory tests. */
        fun create(id: String, unit: FurnitureRecipe, resolve: (String) -> ItemStack?): AssemblyPattern? {
            if (unit.machine != ASSEMBLY_ID || unit.slots.size != 9 || unit.costs.isNotEmpty() ||
                unit.amount !in 1..64 || ':' !in id || id == ASSEMBLY_ID
            ) return null
            val costs = unit.slots.filterNotNull().groupingBy { it }.eachCount()
            if (costs.isEmpty() || id in costs) return null
            val materials = costs.map { (key, need) ->
                val sample = if (':' in key) resolve(key)?.takeUnless { it.isEmpty }?.clone()
                    else Material.matchMaterial(key)?.takeIf { it.isItem && !it.isAir }?.let(::ItemStack)
                WorkshopMaterial(key, sample ?: return null, need)
            }
            return AssemblyPattern(id, unit, materials)
        }
    }
}

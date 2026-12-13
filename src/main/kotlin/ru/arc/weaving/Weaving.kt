package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe

internal class LoomPattern private constructor(
    val product: WorkshopProduct,
    val unit: FurnitureRecipe,
    val recipe: FurnitureRecipe,
) {
    val id get() = product.id
    val color get() = product.color

    companion object {
        fun available(recipes: Map<String, FurnitureRecipe>, type: LoomType): List<LoomPattern> =
            WorkshopProduct.entries.mapNotNull { product ->
                if (product.machine != type.recipeMachine) return@mapNotNull null
                val unit = recipes[product.id]?.takeIf { it.slots == product.slots } ?: return@mapNotNull null
                LoomPattern(product, unit, type.forBatch(unit) ?: return@mapNotNull null)
            }

        private fun ItemStack.plain(material: Material) =
            type == material && amount > 0 && isSimilar(ItemStack(material))
    }

    data class Requirement(val supply: WorkshopSupply, val need: Int, val have: Int) {
        val missing get() = (need - have).coerceAtLeast(0)
    }

    fun requirements(storage: Array<ItemStack?>) = product.inputs.mapIndexed { index, supply ->
        Requirement(supply, recipe.costs[index], storage.sumOf { if (it?.plain(supply.material) == true) it.amount else 0 })
    }

    /** Plan against a snapshot. Even a failed capacity check leaves every original stack untouched. */
    fun exchange(storage: Array<ItemStack?>, output: ItemStack, creative: Boolean = false): Exchange {
        val next = storage.copyOf()
        if (!creative && !takeMaterials(next)) return Exchange.Missing
        return addOutput(next, output)
    }

    private fun takeMaterials(next: Array<ItemStack?>): Boolean {
        for ((i, input) in product.inputs.withIndex()) {
            val material = input.material
            var needed = recipe.costs[i]
            val slots = next.indices.filter { next[it]?.plain(material) == true }.sortedBy { next[it]?.amount }
            for (slot in slots) {
                val item = checkNotNull(next[slot])
                val take = minOf(needed, item.amount)
                next[slot] = if (item.amount == take) null else item.clone().apply { amount -= take }
                needed -= take
                if (needed == 0) break
            }
            if (needed > 0) return false
        }
        return true
    }

    private fun addOutput(next: Array<ItemStack?>, output: ItemStack): Exchange {
        var remaining = recipe.amount
        for (stacking in listOf(true, false)) {
            for ((slot, item) in next.withIndex()) {
                val occupied = item != null && !item.isEmpty
                if (occupied != stacking || occupied && !output.isSimilar(item)) continue
                val count = if (occupied) checkNotNull(item).amount else 0
                val add = minOf(remaining, output.maxStackSize - count)
                if (add <= 0) continue
                next[slot] = output.clone().apply { amount = count + add }
                remaining -= add
                if (remaining == 0) return Exchange.Ready(next)
            }
        }
        return Exchange.Full
    }

    sealed interface Exchange {
        class Ready(val storage: Array<ItemStack?>) : Exchange
        data object Missing : Exchange
        data object Full : Exchange
    }
}

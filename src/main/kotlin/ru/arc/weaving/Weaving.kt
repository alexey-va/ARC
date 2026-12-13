package ru.arc.weaving

import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe

internal class LoomPattern private constructor(
    val product: WorkshopProduct,
    override val unit: FurnitureRecipe,
    override val recipe: FurnitureRecipe,
) : WorkshopPattern {
    override val id get() = product.id
    override val color get() = product.color
    override val materials by lazy(LazyThreadSafetyMode.NONE) {
        product.inputs.mapIndexed { index, supply ->
            WorkshopMaterial(supply.material.name, ItemStack(supply.material), recipe.costs[index])
        }
    }

    companion object {
        fun available(recipes: Map<String, FurnitureRecipe>, type: LoomType): List<LoomPattern> =
            WorkshopProduct.entries.mapNotNull { product ->
                if (product.machine != type.recipeMachine) return@mapNotNull null
                val unit = recipes[product.id]?.takeIf { it.slots == product.slots } ?: return@mapNotNull null
                LoomPattern(product, unit, type.forBatch(unit) ?: return@mapNotNull null)
            }
    }

    data class Requirement(val supply: WorkshopSupply, val need: Int, val have: Int) {
        val missing get() = (need - have).coerceAtLeast(0)
    }

    fun requirements(storage: Array<ItemStack?>) = materials.mapIndexed { index, material ->
        Requirement(product.inputs[index], material.need, material.count(storage))
    }

    sealed interface Exchange {
        class Ready(val storage: Array<ItemStack?>) : Exchange
        data object Missing : Exchange
        data object Full : Exchange
    }
}

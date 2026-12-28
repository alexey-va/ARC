package ru.arc.treasure.core

import org.bukkit.inventory.ItemStack

object TreasureItems {
    fun fromStack(
        stack: ItemStack,
        amount: Int = stack.amount,
        weight: Int = 1,
    ): Treasure.Item {
        val safeAmount = amount.coerceAtLeast(1)
        return Treasure.Item(
            stack = stack.clone().apply { this.amount = 1 },
            min = safeAmount,
            max = safeAmount,
            weight = weight,
        )
    }
}

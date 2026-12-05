package ru.arc.backpacks

import org.bukkit.Material
import org.bukkit.inventory.ItemStack

internal object BackpackUpgrade {
    /** Plans the whole material withdrawal before changing either the inventory or backpack. */
    fun consume(contents: Array<ItemStack?>, next: BackpackTier): Array<ItemStack?>? {
        val replacement = contents.copyOf()
        if (!withdraw(replacement, Material.LEATHER, next.leather)) return null
        if (!withdraw(replacement, Material.IRON_INGOT, next.iron)) return null
        return replacement
    }

    private fun withdraw(contents: Array<ItemStack?>, material: Material, amount: Int): Boolean {
        val vanilla = ItemStack(material)
        var remaining = amount
        for ((slot, item) in contents.withIndex()) {
            if (remaining == 0) break
            if (item == null || !item.isSimilar(vanilla)) continue
            val used = remaining.coerceAtMost(item.amount)
            contents[slot] = if (item.amount == used) null else item.clone().apply { setAmount(item.amount - used) }
            remaining -= used
        }
        return remaining == 0
    }
}

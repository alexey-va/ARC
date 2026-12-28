package ru.arc.hooks.zauction

import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.dungeons.dungeonService

internal object EliteAuctionItems {
    private val marker = NamespacedKey("elitemobs", "elitemobsitem")
    private val customId = NamespacedKey("elitemobs", "custom_item_id")
    private val offers = SpecialOffer.entries.filter { it.key.startsWith("elitemobs:") }
        .associateBy { it.key.substringAfter(':') + ".yml" }

    fun create(key: String): ItemStack? {
        if (!Bukkit.isPrimaryThread() || !key.startsWith("elitemobs:")) return null
        val filename = key.substringAfter(':') + ".yml"
        if (filename !in offers) return null
        val item = dungeonService()?.createTradeItem(filename) ?: return null
        return item.takeIf { identify(it) == key }
    }

    /** Market snapshots must also recognise a saved native stack while the optional provider is offline. */
    fun identify(stack: ItemStack): String? {
        if (!Bukkit.isPrimaryThread() || !stack.hasItemMeta()) return null
        val tags = stack.persistentDataContainer
        if (!tags.has(customId, PersistentDataType.STRING) || !tags.has(marker, PersistentDataType.BYTE) ||
            tags.get(marker, PersistentDataType.BYTE) != 1.toByte()
        ) return null
        val offer = offers[tags.get(customId, PersistentDataType.STRING)] ?: return null
        if (stack.type != offer.material || stack.amount != offer.count || !AuctionStockItems.isTransferable(stack)) return null
        return offer.key
    }
}

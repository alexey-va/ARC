package ru.arc.hooks.zauction

import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.dungeons.api.ArcBookIdentity
import ru.arc.enchanting.advancedBookProviderReady
import ru.arc.enchanting.createFreshAdvancedBook
import ru.arc.treasure.core.AeArg
import ru.arc.treasure.core.AeKind
import ru.arc.treasure.core.AeNativeItems
import ru.arc.treasure.core.NativeAeKind
import ru.arc.treasure.core.Treasure
import ru.arc.util.customModelDataOrNull

/** Issue fresh, unowned AE items. The same native stack carries the displayed odds and the application data. */
internal object AdvancedAuctionItems {
    private const val BOOK_PREFIX = "ae:book_"
    private val books by lazy {
        SpecialOffer.entries.map { it.key }.filter { it.startsWith(BOOK_PREFIX) }.toSet()
    }
    private val enchantment = NamespacedKey("advancedenchantments", "ae_book")
    private val level = NamespacedKey("advancedenchantments", "ae_book_level")
    private val success = NamespacedKey("advancedenchantments", "ae_book_success")
    private val failure = NamespacedKey("advancedenchantments", "ae_book_failure")
    private val bookKeys = setOf(enchantment, level, success, failure)
    private val white = Treasure.Ae(AeKind.ITEM, "whitescroll")
    private val black = Treasure.Ae(AeKind.ITEM, "blackscroll", args = listOf(AeArg.IntRange(60, 60)))

    fun create(key: String): ItemStack? {
        if (!Bukkit.isPrimaryThread()) return null
        val stack = when (key) {
            "ae:white_scroll" -> AeNativeItems.create(white)?.singleOrNull()
            "ae:black_scroll_60" -> AeNativeItems.create(black)?.singleOrNull()
            "ae:dust_elite_5" -> AeNativeItems.createMagicDust("ELITE", 5)
            "ae:dust_ultimate_5" -> AeNativeItems.createMagicDust("ULTIMATE", 5)
            in books -> {
                if (!advancedBookProviderReady()) return null
                val id = key.removePrefix(BOOK_PREFIX).substringBeforeLast('_')
                val grade = key.substringAfterLast('_').toIntOrNull() ?: return null
                createFreshAdvancedBook(id, grade, viewer = null)
            }
            else -> null
        }
        return stack?.takeIf { AuctionStockItems.isTransferable(it) && it.itemMeta.hasLore() && identify(it) == key }
    }

    /** Read stored identities without rolling a second book or requiring AE to be online. */
    fun identify(stack: ItemStack): String? {
        if (!Bukkit.isPrimaryThread() || stack.amount != 1 || !stack.hasItemMeta()) return null
        return when (stack.type) {
            Material.ENCHANTED_BOOK -> identifyBook(stack)
            Material.IRON_INGOT -> identifySupply(stack)
            else -> null
        }
    }

    private fun identifyBook(stack: ItemStack): String? {
        val data = stack.persistentDataContainer
        if (data.keys.any { it.namespace == "advancedenchantments" && it !in bookKeys }) return null
        if (!data.has(enchantment, PersistentDataType.STRING) || !data.has(level, PersistentDataType.INTEGER) ||
            !data.has(success, PersistentDataType.INTEGER) || !data.has(failure, PersistentDataType.INTEGER)
        ) return null
        val odds = data.get(success, PersistentDataType.INTEGER) ?: return null
        if (odds !in 40..80 || data.get(failure, PersistentDataType.INTEGER) != 1) return null
        val id = data.get(enchantment, PersistentDataType.STRING)
        val grade = data.get(level, PersistentDataType.INTEGER)
        return "${BOOK_PREFIX}${id}_$grade".takeIf { it in books }
    }

    private fun identifySupply(stack: ItemStack): String? {
        if (ArcBookIdentity.hasAdvancedEnchantmentsMarker(stack.persistentDataContainer.keys)) return null
        return when (stack.customModelDataOrNull) {
            10036 -> "ae:white_scroll".takeIf { NativeAeKind.WHITE_SCROLL.matches(stack, null, null) }
            12011 -> "ae:black_scroll_60".takeIf { NativeAeKind.BLACK_SCROLL.matches(stack, null, 60) }
            73013 -> when {
                NativeAeKind.MAGIC_DUST.matches(stack, "ELITE", 5) -> "ae:dust_elite_5"
                NativeAeKind.MAGIC_DUST.matches(stack, "ULTIMATE", 5) -> "ae:dust_ultimate_5"
                else -> null
            }
            else -> null
        }
    }
}

package ru.arc.dungeons

import com.magmaguy.elitemobs.items.ItemTagger
import com.magmaguy.elitemobs.items.customitems.CustomItem
import com.magmaguy.elitemobs.items.upgradesystem.EliteEnchantmentItems
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import ru.arc.eliteloot.isEliteEnchantmentBook
import ru.arc.eliteloot.prepareEliteDrop
import ru.arc.enchanting.readEliteBookChances

/** Only explicitly tradeable, authored drops. A playerless factory must never skip an ownership or permission gate. */
internal object EliteTradeItems {
    private val soulbind = NamespacedKey("elitemobs", "soulbind")
    private val books = mapOf(
        "enchanted_book_protection_environmental.yml" to "minecraft:protection",
        "enchanted_book_damage_all.yml" to "minecraft:sharpness",
        "enchanted_book_arrow_damage.yml" to "minecraft:power",
        "enchanted_book_durability.yml" to "minecraft:unbreaking",
        "enchanted_book_protection_fall.yml" to "minecraft:feather_falling",
        "enchanted_book_arrow_fire.yml" to "minecraft:flame",
        "enchanted_book_piercing.yml" to "minecraft:piercing",
        "enchanted_book_loyalty.yml" to "minecraft:loyalty",
        "enchanted_book_quick_charge.yml" to "minecraft:quick_charge",
        "enchanted_book_thorns.yml" to "minecraft:thorns",
        "enchanted_book_hunter.yml" to "elitemobs:hunter",
        "enchanted_book_ice_breaker.yml" to "elitemobs:ice_breaker",
        "enchanted_book_earthquake.yml" to "elitemobs:earthquake",
        "enchanted_book_critical_strikes.yml" to "elitemobs:critical_strikes",
    )
    private val weapons = mapOf(
        "primis_invaders_drop_spear.yml" to (Material.IRON_SPEAR to 6),
        "primis_pontis_mines_goblin_drop_mace.yml" to (Material.MACE to 7),
        "primis_ice_village_mobs_drop_spear.yml" to (Material.IRON_SPEAR to 9),
        "primis_ice_village_mobs_drop_mace.yml" to (Material.MACE to 9),
        "primis_gladius_arena_drop_spear.yml" to (Material.DIAMOND_SPEAR to 10),
        "primis_catacomb_mobs_drop_scythe.yml" to (Material.IRON_HOE to 11),
        "primis_catacomb_necromancer_drop_mace.yml" to (Material.MACE to 11),
    )

    fun create(filename: String): ItemStack? {
        val effect = books[filename]
        val weapon = weapons[filename]
        if (effect == null && weapon == null) return null
        val definition = CustomItem.getCustomItem(filename) ?: return null
        val fields = definition.customItemsConfigFields
        val material = weapon?.first ?: Material.ENCHANTED_BOOK
        if (fields.filename != filename || !fields.isEnabled || fields.isSoulbound || fields.material != material ||
            definition.itemType != CustomItem.ItemType.UNIQUE || !definition.permission.isNullOrEmpty() ||
            !fields.permission.isNullOrEmpty() || !fields.scriptedItem.isNullOrEmpty() || fields.isProceduralEnchantments
        ) return null
        if (weapon != null) {
            if (definition.scalability != CustomItem.Scalability.LIMITED || fields.level != weapon.second) return null
        } else if (definition.scalability != CustomItem.Scalability.FIXED) return null

        val native = definition.generateDefaultsItemStack(null, false, null) ?: return null
        if (native.type != material || native.amount != 1 || native.persistentDataContainer.has(soulbind) ||
            !ItemTagger.isEliteItem(native) || ItemTagger.getCustomItemId(native) != filename
        ) return null
        if (weapon != null) {
            if (ItemTagger.getStoredItemLevel(native) != weapon.second || EliteEnchantmentItems.nativeLevels(native).isEmpty()) return null
        } else if (!isEliteEnchantmentBook(native) || EliteEnchantmentItems.readBook(native) != mapOf(effect to 1)) return null

        // Use the ordinary skill/odds presentation without another loot roll or a player-specific reward.
        val prepared = prepareEliteDrop(native, processor = null)
        if (prepared.persistentDataContainer.has(soulbind) || effect != null && readEliteBookChances(prepared) == null) return null
        return prepared
    }
}

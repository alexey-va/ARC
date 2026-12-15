package ru.arc.eliteloot

import com.magmaguy.elitemobs.api.utils.EliteItemManager
import com.magmaguy.elitemobs.items.ItemTagger
import com.magmaguy.elitemobs.items.customenchantments.SoulbindEnchantment
import com.magmaguy.elitemobs.skills.SkillType
import com.magmaguy.elitemobs.skills.WeaponIdentityResolver
import com.magmaguy.elitemobs.utils.PersistentVanillaData
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

internal val testBladeKey = NamespacedKey("arc", "test_blade")

/** Prepare before changing any slot. No random enchantments, mob source, loot roll or skill grant. */
internal fun prepareTestBlades(ids: List<String>, level: Int, player: Player): List<ItemStack> {
    if (ids.size !in 1..BladeStyle.entries.size || ids.distinct().size != ids.size) return emptyList()
    val styles = ids.map { id -> BladeStyle.entries.firstOrNull { it.id == id } ?: return emptyList() }
    return styles.map { style ->
        val sword = ItemStack(Material.DIAMOND_SWORD)
        EliteItemManager.initializeEliteLevel(sword, level)
        val bound = SoulbindEnchantment.addEnchantment(sword, player) ?: return emptyList()
        markBladeStyle(bound, style)
        bound.editMeta {
            it.persistentDataContainer.set(testBladeKey, PersistentDataType.BYTE, 1)
            it.displayName(Component.text("Пробный клинок · ${style.title}", TextColor.color(style.color))
                .decoration(TextDecoration.ITALIC, false))
        }
        val item = presentEliteItem(bound, player)
        val owner = item.persistentDataContainer.get(lostLootSoulbindKey, PersistentDataType.STRING)
        check(owner == player.uniqueId.toString()) { "Test blade owner mismatch" }
        check(EliteItemManager.isEliteMobsItem(item)) { "Missing elite item marker" }
        check(EliteItemManager.getRoundedItemLevel(item) == level) { "Test blade level mismatch" }
        check(WeaponIdentityResolver.progressionSkill(item) == SkillType.SWORDS) { "Not a sword" }
        check(bladeStyle(item) == style && bladeSerial(item) != null) { "Missing blade identity" }
        check(ItemTagger.getItemValue(item) == 0.0) { "Test blade has resale value" }
        item
    }
}

/** EliteMobs computes the ordinary price again when refreshing its lore. */
internal fun clearTestBladeValue(item: ItemStack) {
    PersistentVanillaData.write(item, ItemTagger.itemValue, 0.0)
}

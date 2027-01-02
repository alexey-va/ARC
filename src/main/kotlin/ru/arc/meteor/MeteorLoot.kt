package ru.arc.meteor

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import ru.arc.enchanting.readEnchantmentLootboxTreasureKey
import ru.arc.ops.ItemPresets
import kotlin.random.Random

/** One roll per site. The display, inventory and receipt all use this exact draw. */
internal class MeteorLoot private constructor(val items: List<ItemStack>) {
    fun giveTo(inventory: PlayerInventory): Boolean {
        // Use Bukkit's own stacking rules on copies. Never partially pay or touch armour/the offhand.
        val before = inventory.storageContents.map { it?.clone() }.toTypedArray()
        val bag = Bukkit.createInventory(null, before.size)
        bag.contents = before.map { it?.clone() }.toTypedArray()
        if (items.any { bag.addItem(it.clone()).isNotEmpty() }) return false
        val after = bag.contents
        try {
            inventory.storageContents = after
            val actual = inventory.storageContents
            check(actual.size == after.size && after.indices.all { i ->
                actual[i]?.takeUnless(ItemStack::isEmpty) == after[i]?.takeUnless(ItemStack::isEmpty)
            }) { "Meteor inventory readback failed" }
        } catch (failure: RuntimeException) {
            inventory.storageContents = before
            throw failure
        }
        return true
    }

    fun receipt(): Component {
        val result = Component.text().append(Component.text("Ваша добыча", TextColor.color(0xffda85)))
        items.forEachIndexed { index, item ->
            val name = item.itemMeta?.displayName() ?: Component.translatable(item.translationKey())
            result.append(Component.newline())
                .append(Component.text(if (index == 5) "  Бонус · " else "  ", TextColor.color(0xffcf53)))
                .append(name.hoverEvent(item.asHoverEvent()))
            if (item.amount > 1) result.append(Component.text(" ×${item.amount}", TextColor.color(0xd8d1c8)))
        }
        return result.build()
    }

    companion object {
        fun roll(
            type: MeteorType,
            random: Random = Random.Default,
            box: (String) -> ItemStack? = { id -> ItemPresets.resolveStacks(id, 1).getOrThrow().singleOrNull() },
            readKey: (ItemStack) -> String? = ::readEnchantmentLootboxTreasureKey,
        ): MeteorLoot {
            val tier = if (type == MeteorType.EMBER) "enchanted" else "master"
            val chest = checkNotNull(box("ae_lootbox_$tier")?.takeIf {
                it.amount == 1 && !it.type.isAir && readKey(it) == "ae_$tier"
            }) { "Meteor requires one valid ae_lootbox_$tier" }
            fun stack(material: Material, min: Int, max: Int) = ItemStack.of(material, random.nextInt(min, max + 1))
            fun gear(material: Material, name: String, vararg enchants: Pair<Enchantment, Int>): ItemStack =
                ItemStack.of(material).apply {
                    editMeta { meta ->
                        meta.displayName(Component.text(name, TextColor.color(type.color)).decoration(TextDecoration.ITALIC, false))
                    }
                    addEnchantments(enchants.toMap())
                }
            val first = random.nextBoolean()
            val rewards = when (type) {
                MeteorType.EMBER -> listOf(
                    if (first) gear(Material.DIAMOND_PICKAXE, "Кирка магматической жилы",
                        Enchantment.EFFICIENCY to 4, Enchantment.FORTUNE to 3)
                    else gear(Material.BOW, "Лук солнечной вспышки", Enchantment.POWER to 5, Enchantment.FLAME to 1),
                    stack(Material.NETHERITE_SCRAP, 1, 2), chest.clone(),
                    stack(Material.BLAZE_ROD, 6, 10), stack(Material.GOLDEN_APPLE, 3, 5),
                )
                MeteorType.FROST -> listOf(
                    if (first) gear(Material.DIAMOND_BOOTS, "Шаг по льду", Enchantment.FROST_WALKER to 2,
                        Enchantment.FEATHER_FALLING to 4, Enchantment.PROTECTION to 4)
                    else gear(Material.TRIDENT, "Зубец айсберга", Enchantment.LOYALTY to 3, Enchantment.IMPALING to 5),
                    stack(Material.DIAMOND, 6, 10), chest.clone(),
                    stack(Material.BLUE_ICE, 16, 24), stack(Material.WIND_CHARGE, 12, 20),
                )
                MeteorType.VOID -> listOf(
                    if (first) gear(Material.DIAMOND_SWORD, "Клинок Бездны", Enchantment.SHARPNESS to 5, Enchantment.LOOTING to 3)
                    else gear(Material.CROSSBOW, "Раскол Бездны", Enchantment.QUICK_CHARGE to 3,
                        Enchantment.MULTISHOT to 1, Enchantment.UNBREAKING to 3),
                    stack(Material.SHULKER_SHELL, 2, 4), chest.clone(),
                    stack(Material.ENDER_PEARL, 8, 16), ItemStack.of(Material.TOTEM_OF_UNDYING),
                )
            }
            return MeteorLoot(if (random.nextInt(100) < type.bonusChance) rewards + ItemStack.of(type.bonus) else rewards)
        }
    }
}

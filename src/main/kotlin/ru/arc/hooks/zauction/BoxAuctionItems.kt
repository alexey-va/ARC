package ru.arc.hooks.zauction

import de.tr7zw.changeme.nbtapi.NBT
import de.tr7zw.changeme.nbtapi.iface.ReadableItemNBT
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.ops.ItemPresets
import ru.arc.treasure.core.AeNativeItems
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.Treasures
import ru.arc.treasure.pouch.PouchRewardSource
import ru.arc.treasure.pouch.PouchRolls
import ru.arc.treasure.pouch.Pouches
import ru.arc.util.customModelDataOrNull

/** Issue only unopened containers. BlockListener rolls the buyer's rewards on use. */
internal object BoxAuctionItems {
    private class Pouch(val model: Int, vararg pools: String) {
        val rewards = pools.map { PouchRewardSource(it, PouchRolls(1, 1)) }
    }

    private class Preset(val model: Int, val pool: String, val rolls: IntRange)

    private val pouches = mapOf(
        "pouch:lootbox_armory" to Pouch(73020, "lootbox_weapons", "lootbox_supplies"),
        "pouch:lootbox_guardian" to Pouch(73024, "lootbox_armor", "lootbox_supplies"),
        "pouch:lootbox_explorer" to Pouch(73025, "lootbox_tools", "lootbox_supplies"),
        "pouch:lootbox_master" to Pouch(73029, "lootbox_weapons", "lootbox_armor", "lootbox_tools"),
    )
    private val presets = mapOf(
        "preset:enchant_supply" to Preset(73023, "enchant_supply", 1..1),
        "preset:ae_lootbox" to Preset(73023, "ae", 1..2),
        "preset:ae_lootbox_enchanted" to Preset(73024, "ae_enchanted", 2..3),
        "preset:ae_lootbox_master" to Preset(73025, "ae_master", 3..4),
    )

    fun create(key: String): ItemStack? {
        if (!Bukkit.isPrimaryThread()) return null
        val pouch = pouches[key]
        val preset = presets[key]
        if (pouch == null && preset == null) return null
        if (Treasures.loadedPools() == null) return null
        val id = key.substringAfter(':')
        val stack = when {
            pouch != null -> {
                val definition = Pouches.get(id) ?: return null
                if (definition.rewards != pouch.rewards || definition.requiredFreeSlots != pouch.rewards.size) return null
                for (source in pouch.rewards) {
                    if (!ready(source.poolId) { it is Treasure.Item && AuctionStockItems.isTransferable(it.stack) }) return null
                }
                Pouches.createStack(id).getOrNull()
            }
            preset != null -> {
                if (!Bukkit.getPluginManager().isPluginEnabled("AdvancedEnchantments")) return null
                if (!ready(preset.pool) { it is Treasure.Ae && (!AeNativeItems.supports(it) || AeNativeItems.available()) }) return null
                ItemPresets.resolveStacks(id, 1).getOrNull()?.singleOrNull()
            }
            else -> null
        }
        return stack?.takeIf { it.amount == 1 && AuctionStockItems.isTransferable(it) && identify(it) == key }
    }

    private inline fun ready(id: String, accepts: (Treasure) -> Boolean): Boolean {
        val pool = Treasures.getPool(id) ?: return false
        return pool.totalWeight > 0 && pool.treasures.all { it.weight <= 0 || accepts(it) }
    }

    fun identify(stack: ItemStack): String? {
        if (!Bukkit.isPrimaryThread() || stack.type != Material.IRON_INGOT) return null
        val model = stack.customModelDataOrNull ?: return null
        return try {
            NBT.get<String?>(stack) { keyFromRoot(model, it) }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    // ItemsAdder decorations, pouches and presets share models. Only the root tags redeem.
    internal fun keyFromRoot(model: Int, data: ReadableItemNBT): String? {
        if (data.hasTag("arc:pouch_id")) {
            if (data.hasTag("arc:treasure_key")) return null
            val key = "pouch:" + data.getString("arc:pouch_id")
            return key.takeIf { pouches[it]?.model == model }
        }
        val pool = data.getString("arc:treasure_key")
        val min = data.getInteger("arc:treasure_rolls_min")
        val max = data.getInteger("arc:treasure_rolls_max")
        return presets.entries.firstOrNull { (_, preset) ->
            preset.model == model && preset.pool == pool && preset.rolls.first == min && preset.rolls.last == max
        }?.key
    }
}

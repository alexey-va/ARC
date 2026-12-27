package ru.arc.listeners

import org.bukkit.Bukkit
import org.bukkit.entity.Item
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.inventory.PrepareInventoryResultEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.world.LootGenerateEvent
import org.bukkit.inventory.ItemStack
import ru.arc.ARC
import ru.arc.enchanting.EquipmentEnchantmentPresentation

/** Present a generated result at its source. A slot change is not evidence that an item is new. */
class ItemPresentationListener : Listener {
    private var presented = 0L

    internal fun diagnostics() = "inventoryRefresh=off lore=results-only presented=$presented"

    private fun present(item: ItemStack): ItemStack {
        val result = EquipmentEnchantmentPresentation.ordinary(item)
        if (result !== item) presented++
        return result
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareResult(event: PrepareInventoryResultEvent) {
        val result = event.result ?: return
        val updated = present(result)
        if (updated !== result) event.result = updated
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onLootGenerated(event: LootGenerateEvent) {
        if (!Bukkit.isPrimaryThread()) return
        event.loot.replaceAll(::present)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCatch(event: PlayerFishEvent) {
        if (event.state != PlayerFishEvent.State.CAUGHT_FISH) return
        val caught = event.caught as? Item ?: return
        val item = caught.itemStack
        val result = present(item)
        if (result !== item) caught.itemStack = result
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEnchant(event: EnchantItemEvent) {
        val player = event.enchanter
        val inventory = event.inventory
        val input = event.item
        if (input.type.maxDurability <= 0 || event.enchantsToAdd.isEmpty()) return
        // Paper applies the rolled enchantments after the event. Never decorate a replacement stack.
        val expected = input.clone().apply { addUnsafeEnchantments(event.enchantsToAdd) }
        Bukkit.getScheduler().runTask(ARC.instance, Runnable {
            if (event.isCancelled || !player.isOnline || player.openInventory.topInventory !== inventory) return@Runnable
            val current = inventory.getItem(0) ?: return@Runnable
            if (current != expected) return@Runnable
            val result = present(current)
            if (result !== current) inventory.setItem(0, result)
        })
    }
}

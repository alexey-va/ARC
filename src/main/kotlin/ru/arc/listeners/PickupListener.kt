package ru.arc.listeners

import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import ru.arc.ARC
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.PrepareInventoryResultEvent
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerJoinEvent
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent
import ru.arc.enchanting.EquipmentEnchantmentPresentation
import java.util.BitSet
import java.util.UUID

class PickupListener : Listener {

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareResult(event: PrepareInventoryResultEvent) {
        val result = event.result ?: return
        val presented = EquipmentEnchantmentPresentation.ordinary(result)
        if (presented != result) event.result = presented
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEnchant(event: EnchantItemEvent) {
        Bukkit.getScheduler().runTask(ARC.instance, Runnable {
            if (!event.enchanter.isOnline || event.enchanter.openInventory.topInventory !== event.inventory) return@Runnable
            val current = event.inventory.getItem(0) ?: return@Runnable
            val presented = EquipmentEnchantmentPresentation.ordinary(current)
            if (!presented.isSimilar(current)) event.inventory.setItem(0, presented)
        })
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onInventoryOpen(event: InventoryOpenEvent) {
        (event.player as? Player)?.let(::refreshLater)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onInventoryClose(event: InventoryCloseEvent) {
        (event.player as? Player)?.let(::refreshLater)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) = refreshLater(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onSlotChange(event: PlayerInventorySlotChangeEvent) = refreshLater(event.player, event.slot)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHeldItemChange(event: PlayerItemHeldEvent) = refreshLater(event.player)

    // An empty selection means a full lifecycle refresh. It wins over individual slot events.
    private val pending = mutableMapOf<UUID, BitSet>()
    private var fullPasses = 0L
    private var partialPasses = 0L
    private var slotsChecked = 0L

    internal fun diagnostics() =
        "inventoryRefresh pending=${pending.size} full=$fullPasses partial=$partialPasses slotsChecked=$slotsChecked"

    private fun refreshLater(player: Player, slot: Int? = null) {
        val id = player.uniqueId
        val existing = pending[id]
        val valid = slot != null && slot in 0 until player.inventory.size
        if (existing != null) {
            if (!valid) existing.clear()
            else if (!existing.isEmpty) existing.set(slot)
            return
        }
        pending[id] = BitSet().apply { if (valid) set(slot) }
        Bukkit.getScheduler().runTask(ARC.instance, Runnable {
            val changed = pending.remove(id) ?: return@Runnable
            // A quit and reconnect can share one tick. Resolve the current session, not a stale player.
            val online = Bukkit.getPlayer(id)?.takeIf { it.isOnline } ?: return@Runnable
            refresh(online, changed)
        })
    }

    private fun refresh(player: Player, changed: BitSet) {
        val inventory = player.inventory
        val full = changed.isEmpty || changed.length() > inventory.size
        if (full) fullPasses++ else partialPasses++
        val hasAdvancedEnchantments = Bukkit.getPluginManager().isPluginEnabled("AdvancedEnchantments")
        val hasItemsAdder = Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")
        // Paper already converts the raw menu slot. Read the final item on the next tick.
        for (slot in 0 until inventory.size) {
            if (!full && !changed[slot]) continue
            slotsChecked++
            val original = inventory.getItem(slot) ?: continue
            LegacyTreasureItems.replacement(original)?.let { replacement ->
                inventory.setItem(slot, replacement)
            }
            if (hasItemsAdder) {
                LegacyItemsAdderAttributes.replacement(original)?.let { replacement ->
                    inventory.setItem(slot, replacement)
                }
            }
            if (hasAdvancedEnchantments && ru.arc.dungeons.api.ArcBookIdentity.isAdvancedEnchantmentsBook(original)) {
                val updated = ru.arc.enchanting.presentAdvancedBook(original, player)
                if (!updated.isSimilar(original)) inventory.setItem(slot, updated)
                continue
            }
            val current = inventory.getItem(slot) ?: continue
            val updated = if (hasAdvancedEnchantments) ru.arc.enchanting.presentAdvancedConsumable(current) else null
            val presented = updated ?: EquipmentEnchantmentPresentation.ordinary(current)
            if (presented !== current && !presented.isSimilar(current)) inventory.setItem(slot, presented)
        }
    }
}

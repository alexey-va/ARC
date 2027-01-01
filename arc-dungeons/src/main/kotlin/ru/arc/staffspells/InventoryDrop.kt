package ru.arc.staffspells

import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryType

/** Paper sends a click before an inventory drop, including in the player's default crafting view. */
internal fun InventoryClickEvent.isInventoryDrop(): Boolean = when (action) {
    InventoryAction.DROP_ONE_SLOT, InventoryAction.DROP_ALL_SLOT,
    InventoryAction.DROP_ONE_CURSOR, InventoryAction.DROP_ALL_CURSOR -> true
    // The creative slot packet reports PLACE_ALL even when throwing the item outside the window.
    else -> this is InventoryCreativeEvent && slotType == InventoryType.SlotType.OUTSIDE
}

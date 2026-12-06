package ru.arc.drawers

import io.papermc.paper.event.player.PlayerPickBlockEvent
import org.bukkit.GameMode
import org.bukkit.inventory.ItemStack

/** Use Paper's native inventory swap/selection when the player already has the requested item. */
internal fun pickDrawerItem(
    event: PlayerPickBlockEvent,
    item: ItemStack,
    matches: (ItemStack) -> Boolean = item::isSimilar,
) {
    val player = event.player
    val inventory = player.inventory
    val contents = inventory.storageContents
    val selected = inventory.heldItemSlot
    val hotbar = 0..8
    val source = if (contents[selected]?.let(matches) == true) selected
        else contents.indexOfFirst { it?.let(matches) == true }
    val target = when {
        source in hotbar -> source
        event.sourceSlot !in hotbar -> event.targetSlot
        else -> hotbar.firstOrNull { contents[it].isEmptyOrNull() } ?: selected
    }
    if (source >= 0) {
        event.sourceSlot = source
        event.targetSlot = target
        return
    }

    // Letting the event through with source -1 would create a vanilla barrel in Creative.
    event.isCancelled = true
    if (player.gameMode != GameMode.CREATIVE) return
    val displaced = contents[target]
    val freeSlot = inventory.firstEmpty()
    if (!displaced.isEmptyOrNull() && freeSlot >= 0) inventory.setItem(freeSlot, displaced)
    inventory.setItem(target, item.asOne())
    inventory.heldItemSlot = target
}

private fun ItemStack?.isEmptyOrNull(): Boolean = this == null || isEmpty

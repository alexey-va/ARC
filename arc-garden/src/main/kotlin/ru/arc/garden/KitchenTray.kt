package ru.arc.garden

import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

private val trayKey = NamespacedKey("arcgarden", "kitchen_tray")

/** A tray is the chef's one paid, completed step in transit. It is never a droppable item. */
internal fun kitchenTray(player: Player): KitchenBatch? {
    if (player.gameMode != GameMode.SURVIVAL) return null
    val tags = player.persistentDataContainer
    if (!tags.has(trayKey, PersistentDataType.STRING)) return null
    return tags.get(trayKey, PersistentDataType.STRING)?.let(KitchenBatch::read)
        ?.takeIf { it.owner == player.uniqueId && it.next != null }
}

internal class KitchenTrays {
    private val trials = mutableMapOf<UUID, KitchenBatch>()

    fun has(player: Player) = if (player.gameMode == GameMode.CREATIVE) player.uniqueId in trials
        else player.persistentDataContainer.has(trayKey)

    operator fun get(player: Player) = if (player.gameMode == GameMode.CREATIVE) trials[player.uniqueId]
        else kitchenTray(player)

    // Both halves of a transfer change the same player record synchronously, after a successful root write.
    fun lift(player: Player, root: UUID, batch: KitchenBatch) {
        check(batch.owner == player.uniqueId && batch.next != null && !has(player))
        if (player.gameMode == GameMode.CREATIVE) trials[player.uniqueId] = batch
        else {
            player.persistentDataContainer.set(trayKey, PersistentDataType.STRING, batch.encode())
            KitchenReceipt.remove(player, root)
        }
    }

    fun place(player: Player, root: UUID, batch: KitchenBatch, outgoing: KitchenBatch? = null) {
        check(batch.owner == player.uniqueId && batch.stage > 0)
        check(outgoing == null || outgoing.owner == player.uniqueId && outgoing.next != null)
        if (player.gameMode == GameMode.CREATIVE) {
            if (outgoing == null) forget(player) else trials[player.uniqueId] = outgoing
        } else {
            KitchenReceipt.save(player, root, batch)
            if (outgoing == null) player.persistentDataContainer.remove(trayKey)
            else player.persistentDataContainer.set(trayKey, PersistentDataType.STRING, outgoing.encode())
        }
    }

    fun forget(player: Player) { trials.remove(player.uniqueId) }
    fun clear() = trials.clear()
}

package ru.arc.listeners

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.inventory.ItemStack
import ru.arc.core.ScheduledTask
import ru.arc.core.Tasks
import java.util.UUID

/**
 * Creative has a client-only cursor. Paper writes each event cursor to one slot and clears the
 * client's cursor on DENY. Keep protected items in their server slots until both clicks agree.
 */
internal class CreativeRewardMoves {
    private val pending = mutableMapOf<UUID, Move>()

    fun clear(player: Player, sync: Boolean = true) {
        val move = pending.remove(player.uniqueId) ?: return
        move.timeout.cancel()
        if (move.settling) move.source.restorePlainPickup(player)
        if (sync && (move.source.held || move.settling) && player.isOnline) player.updateInventory()
    }

    fun close(player: Player) {
        val move = pending[player.uniqueId] ?: return
        // Closing in the click's tick is normal. Finish an agreed pair, discard a partial one.
        if (move.settling) move.closed = true else clear(player)
    }

    fun accept(player: Player, event: InventoryCreativeEvent, protected: Boolean): Boolean {
        val move = pending[player.uniqueId]
        // The player's inventory menu uses 9..35 for storage, 36..44 for hotbar and 45 for offhand.
        val personal = event.rawSlot in 9..45 && !event.isCancelled && player.itemOnCursor.isEmpty
        if (move?.settling == true) {
            // Several destinations of a drag or the displaced stack of a swap can arrive together.
            if (!personal || move.closed || !move.place(Change(event))) event.isCancelled = true
            return true
        }
        if (!personal) {
            if (protected && event.isCancelled) move?.source?.restorePlainPickup(player)
            return false
        }
        if (!protected && move == null && !event.cursor.isEmpty) return true
        val change = Change(event)
        if (!change.validAmount()) return false
        if (move != null) {
            val first = move.source
            if ((protected || first.displaced) && first.unchanged(player) && move.place(change)) {
                settle(player, move)
                return true
            }
            // Paper omits the packet when the cursor is returned to its original, unchanged slot.
            // A fresh pickup therefore supersedes a pending one even in that same slot.
            if (first.held && protected && !change.isPickup()) return false
            clear(player, sync = first.held && !change.isPickup())
        }
        if (!protected) {
            // An ordinary pickup can precede placing a stack on a reward. Observe vanilla's
            // removal without changing how unrelated inventory clicks work.
            if (change.isFullPickup()) remember(player, change, 1200L)
            return true
        }
        // A number-key swap can arrive destination-first. Give it a few ticks for the matching debit.
        val pickup = change.isPickup()
        if (!pickup && !change.hasCounterpart(player)) return false
        change.hold()
        remember(player, change, if (pickup) 1200L else 4L)
        return true
    }

    private fun remember(player: Player, change: Change, ticks: Long) {
        val id = player.uniqueId
        val move = Move(change)
        move.timeout = Tasks.scheduler.runLater(ticks) {
            if (pending.remove(id, move) && (change.held || change.displaced) && player.isOnline) {
                player.updateInventory()
                if (!change.isPickup() && change.unchanged(player)) CreativeRewardItemGuard.deny(player)
            }
        }
        pending[id] = move
    }

    private fun settle(player: Player, move: Move) {
        move.timeout.cancel()
        // Later handlers can still cancel a click. Revalidate every server slot before writing.
        move.timeout = Tasks.scheduler.runLater(1) {
            if (!pending.remove(player.uniqueId, move) || !player.isOnline) return@runLater
            val completed = player.gameMode == GameMode.CREATIVE && player.itemOnCursor.isEmpty &&
                move.source.unchanged(player) && move.targets.all { it.first.unchanged(player) }
            if (completed) {
                player.inventory.setItem(move.source.slot, move.left)
                for ((target, stack) in move.targets) player.inventory.setItem(target.slot, stack)
                // Keep any remainder in its server slot until the next placement agrees with it.
                // Don't reset the visible cursor halfway through distributing a stack.
                val remainder = move.cursor
                if (!move.closed && remainder != null) {
                    remember(player, remainder, 1200L)
                    return@runLater
                }
            } else {
                move.source.restorePlainPickup(player)
            }
            player.updateInventory()
        }
    }

    private class Move(val source: Change) {
        lateinit var timeout: ScheduledTask
        var closed = false
        val targets = mutableListOf<Pair<Change, ItemStack?>>()
        val settling get() = targets.isNotEmpty()
        var left: ItemStack? = null
        var cursor: Change? = source

        fun place(change: Change): Boolean {
            val from = cursor ?: return false
            if (!change.validAmount() || change.slot == source.slot || targets.any { it.first.slot == change.slot }) {
                return false
            }
            val (remaining, placed) = from.reconcile(change) ?: return false
            change.hold()
            targets.add(change to placed)
            left = remaining
            cursor = from.continuation(remaining)
            return true
        }
    }

    private class Change(
        val slot: Int,
        private val before: ItemStack?,
        private val after: ItemStack? = null,
        private val event: InventoryCreativeEvent? = null,
    ) {
        constructor(event: InventoryCreativeEvent) : this(
            event.slot, event.currentItem?.takeUnless(ItemStack::isEmpty)?.clone(),
            event.cursor.takeUnless(ItemStack::isEmpty)?.clone(), event,
        )

        val displaced get() = event == null
        var held = false
            private set

        fun hold() {
            checkNotNull(event).cursor = before?.clone() ?: ItemStack(Material.AIR)
            held = true
        }

        fun unchanged(player: Player): Boolean {
            val expected = if (held || event == null) before else after
            return (event == null || !event.isCancelled && event.cursor.takeUnless(ItemStack::isEmpty) == expected) &&
                player.inventory.getItem(slot)?.takeUnless(ItemStack::isEmpty) == expected
        }

        fun validAmount(): Boolean = after == null || after.amount in 1..after.maxStackSize

        fun isFullPickup(): Boolean = before != null && after == null

        fun isPickup(): Boolean = before != null &&
            (after == null || before.isSimilar(after) && after.amount < before.amount)

        // A regular stack picked up before a protected swap was already removed by Paper.
        // On cancellation return that exact original only if its slot still matches the removal.
        fun restorePlainPickup(player: Player) {
            if (!held && event != null && isFullPickup() && unchanged(player)) {
                player.inventory.setItem(slot, before)
            }
        }

        fun continuation(remaining: ItemStack?): Change? =
            if (isPickup() && remaining != null && remaining != after) Change(slot, remaining, after) else null

        fun hasCounterpart(player: Player): Boolean {
            val incoming = after ?: return false
            val needed = incoming.amount - (before?.takeIf(incoming::isSimilar)?.amount ?: 0)
            fun matches(index: Int): Boolean {
                if (index == slot) return false
                val item = player.inventory.getItem(index) ?: return false
                return item.amount >= needed && item.isSimilar(incoming)
            }
            return (0..35).any(::matches) || matches(40)
        }

        /** Only return items derived from the two server stacks. No client metadata is written. */
        fun reconcile(other: Change): Pair<ItemStack?, ItemStack?>? {
            // Exact swap, or ordinary pickup followed by placement onto an occupied slot.
            if (before == other.after && (after == other.before || after == null && before != null)) {
                return other.before to before
            }
            // A partial placement keeps the unplaced remainder in the original slot.
            val model = before ?: other.before ?: return null
            val stacks = listOfNotNull(before, after, other.before, other.after)
            if (stacks.any { !model.isSimilar(it) }) return null
            val removed = (before?.amount ?: 0) - (after?.amount ?: 0)
            val added = (other.after?.amount ?: 0) - (other.before?.amount ?: 0)
            if (removed == 0 || added != removed && !(removed > 0 && added in 1 until removed)) return null
            fun resized(size: Int) = if (size == 0) null else model.clone().apply { amount = size }
            return resized((before?.amount ?: 0) - added) to resized(other.after?.amount ?: 0)
        }
    }
}

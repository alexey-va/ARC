package ru.arc.drawers

import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory

// ChestMenu.quickMoveStack scans the player's visible slots backwards, for both merges and gaps.
// Bukkit numbers the bottom row 0..8, followed by the three main rows 9..35.
private val chestWithdrawalOrder = (8 downTo 0) + (35 downTo 9)

/** Plan storage slots on the Paper thread. Credit only committed stock, without equipping or dropping. */
internal class DrawerWithdrawal(private val inventory: PlayerInventory, private val item: ItemStack) {
    val limit = minOf(item.maxStackSize, inventory.maxStackSize)
    private val contents = inventory.storageContents
    private val partial = chestWithdrawalOrder.filter { index ->
        val stack = contents[index]
        stack != null && !stack.isEmpty && stack.amount < limit && stack.isSimilar(item)
    }
    private val targets = partial + chestWithdrawalOrder.filter { contents[it].let { stack -> stack == null || stack.isEmpty } }
    val room = targets.sumOf { limit - (contents[it]?.amount ?: 0) }
    private var target = 0

    fun credit(moved: Int) {
        var remaining = moved
        while (remaining > 0) {
            val index = targets[target]
            val count = contents[index]?.amount ?: 0
            val added = minOf(remaining, limit - count)
            val next = item.asQuantity(count + added)
            inventory.setItem(index, next)
            contents[index] = next
            remaining -= added
            if (next.amount == limit) target++
        }
    }
}

/** Server-thread only. The menu holds examples, never items that can be transferred. */
internal class ControllerStorage(
    private val controllers: DrawerControllers,
    private val museum: MuseumDrawer? = null,
    private val allows: (Player, Block) -> Boolean,
) {
    fun revision(player: Player, block: Block): Long? =
        if (canUse(player, block)) controllers.revision(block) else null

    fun stock(player: Player, block: Block): List<ControllerStock>? =
        if (canUse(player, block)) controllers.stock(block, access(player)) else null

    fun pickUp(player: Player, block: Block, entry: ControllerStock, half: Boolean) {
        if (!canUse(player, block) || !player.itemOnCursor.isEmpty) return
        val shown = minOf(entry.count, entry.item.maxStackSize)
        val amount = if (half) (shown + 1) / 2 else shown
        var credited = 0
        // A single visible stack may come from several containers. Credit each committed part.
        controllers.take(block, entry.item, amount, access(player)) { moved ->
            credited += moved
            player.setItemOnCursor(entry.item.asQuantity(credited))
        }
        if (credited == 0) player.tell("controller_changed")
    }

    fun take(player: Player, block: Block, item: ItemStack, single: Boolean) {
        if (!canUse(player, block)) return
        val transfer = DrawerWithdrawal(player.inventory, item)
        if (transfer.room == 0) return player.tell("controller_inventory_full")
        val wanted = minOf(transfer.room, if (single) 1 else transfer.limit)
        val taken = controllers.take(block, item, wanted, access(player), transfer::credit)
        if (taken == 0) player.tell("controller_changed")
    }

    fun deposit(player: Player, block: Block, index: Int, single: Boolean) {
        if (!canUse(player, block) || index !in 0..35) return
        val moved = depositSlot(player, block, index, single, assign = true, access(player))
        if (moved.consumed == 0) player.tell(moved.failureMessage(block))
        else player.tell("controller_moved", "count" to Component.text(moved.consumed))
    }

    fun depositCursor(player: Player, block: Block, amount: Int) {
        if (!canUse(player, block)) return
        val stack = player.itemOnCursor.clone()
        if (stack.isEmpty || amount !in 1..stack.amount) return
        val moved = insert(block, stack, amount, assign = true, access(player), player::setItemOnCursor)
        if (moved.consumed == 0) player.tell(moved.failureMessage(block))
    }

    private fun ControllerDeposit.failureMessage(block: Block) = if (MuseumNetwork.owns(block)) {
        if (diskRejected) "museum_incompatible" else "museum_storage_full"
    } else if (diskRejected) "disk_incompatible" else "controller_full"

    fun depositMatching(player: Player, block: Block) {
        if (!canUse(player, block)) return
        val access = access(player)
        val moved = (9..35).sumOf { depositSlot(player, block, it, single = false, assign = false, access).consumed }
        if (moved == 0) player.tell("controller_no_match")
        else player.tell("controller_moved", "count" to Component.text(moved))
    }

    private fun depositSlot(
        player: Player, block: Block, index: Int, single: Boolean, assign: Boolean, access: (Block) -> Boolean,
    ): ControllerDeposit {
        val inventory = player.inventory
        val stack = inventory.getItem(index)?.takeUnless { it.isEmpty }?.clone() ?: return ControllerDeposit(0, 0)
        return insert(block, stack, if (single) 1 else stack.amount, assign, access) { inventory.setItem(index, it) }
    }

    private fun insert(
        block: Block, stack: ItemStack, amount: Int, assign: Boolean, access: (Block) -> Boolean,
        setRemainder: (ItemStack?) -> Unit,
    ): ControllerDeposit {
        var consumed = 0
        return controllers.insert(block, stack, amount, access, assign) { moved ->
            consumed += moved
            setRemainder(stack.remainder(consumed))
        }
    }

    private fun canUse(player: Player, block: Block): Boolean =
        player.isOnline && !player.isDead && player.gameMode != GameMode.SPECTATOR &&
            player.world == block.world && player.location.distanceSquared(block.location.toCenterLocation()) <= 64.0 &&
            block.world.isChunkLoaded(block.x shr 4, block.z shr 4) && block.type == Material.BLAST_FURNACE &&
            permitted(player, block)

    private fun permitted(player: Player, block: Block): Boolean =
        if (MuseumNetwork.owns(block)) museum?.ready(player) == true else allows(player, block)

    // Permissions are local to one snapshot or click, including a multi-stack deposit.
    private fun access(player: Player): (Block) -> Boolean {
        val decisions = HashMap<Block, Boolean>()
        return { block ->
            decisions.getOrPut(block) {
                block.world.isChunkLoaded(block.x shr 4, block.z shr 4) && permitted(player, block)
            }
        }
    }
}

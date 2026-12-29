package ru.arc.drawers

import io.papermc.paper.event.block.BlockPreDispenseEvent
import io.papermc.paper.event.player.PlayerPickBlockEvent
import org.bukkit.GameMode
import org.bukkit.GameRules
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.Dropper
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack

/** Let Paper move real disks between the player and the 3×3 rack. Never copy a menu snapshot back. */
internal class DiskRackGameplay(
    private val disks: DiskStorage,
    private val items: DrawerItems,
    private val controllers: DrawerControllers,
    private val placement: DrawerPlacement,
    private val allows: (Player, Block) -> Boolean,
) : Listener {
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun place(event: BlockPlaceEvent) {
        if (!event.canBuild() || event.block.type != Material.DROPPER || items.identify(event.itemInHand) != DrawerItem.RACK) return
        val rack = event.block.state as? Dropper
        if (rack == null || !disks.mark(rack)) {
            event.isCancelled = true
            return
        }
        controllers.rackChanged(event.block)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun interact(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.useInteractedBlock() == Event.Result.DENY) return
        val block = event.clickedBlock ?: return
        if (MuseumNetwork.owns(block)) return
        if (disks.rack(block) != null) placement.handle(event, block, isFront = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun pick(event: PlayerPickBlockEvent) {
        if (MuseumNetwork.owns(event.block)) {
            event.isCancelled = true
            return
        }
        if (event.player.gameMode == GameMode.SPECTATOR || disks.rack(event.block) == null) return
        pickDrawerItem(event, items.create(DrawerItem.RACK)) { items.identify(it) == DrawerItem.RACK }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun open(event: InventoryOpenEvent) {
        val rack = rackBlock(event.inventory) ?: return
        if (!canUse(event.player as? Player, rack)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun click(event: InventoryClickEvent) {
        val top = event.view.topInventory
        val rack = rackBlock(top) ?: return
        val player = event.whoClicked as? Player
        if (!canUse(player, rack)) {
            event.isCancelled = true
            return
        }
        val upper = event.rawSlot in 0 until top.size
        val incoming = when (event.action) {
            InventoryAction.MOVE_TO_OTHER_INVENTORY -> if (upper) null else event.currentItem
            InventoryAction.COLLECT_TO_CURSOR, InventoryAction.UNKNOWN -> {
                event.isCancelled = true
                return
            }
            else -> if (!upper) return else when (event.action) {
                InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF, InventoryAction.PICKUP_ONE,
                InventoryAction.PICKUP_SOME, InventoryAction.DROP_ONE_SLOT, InventoryAction.DROP_ALL_SLOT -> null
                InventoryAction.PLACE_ALL, InventoryAction.PLACE_ONE, InventoryAction.PLACE_SOME,
                InventoryAction.SWAP_WITH_CURSOR -> event.cursor
                else -> {
                    event.isCancelled = true
                    return
                }
            }
        }
        if (incoming != null && !validDisk(incoming, player)) {
            event.isCancelled = true
            return
        }
        controllers.rackChanged(rack)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun drag(event: InventoryDragEvent) {
        val top = event.view.topInventory
        val rack = rackBlock(top) ?: return
        if (event.rawSlots.none { it in 0 until top.size }) return
        val player = event.whoClicked as? Player
        if (!canUse(player, rack) || !validDisk(event.oldCursor, player)) event.isCancelled = true
        else controllers.rackChanged(rack)
    }

    private fun validDisk(item: ItemStack, player: Player?): Boolean {
        if (!disks.isDisk(item)) {
            player?.tell("rack_only_disks")
            return false
        }
        return try {
            disks.read(item)
            true
        } catch (_: Exception) {
            player?.tell("rack_damaged")
            false
        }
    }

    private fun canUse(player: Player?, block: Block) = !MuseumNetwork.owns(block) &&
        player != null && player.isOnline && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && player.world == block.world &&
        player.location.distanceSquared(block.location.toCenterLocation()) <= 64.0 && allows(player, block)

    private fun rackBlock(inventory: Inventory): Block? {
        if (inventory.type != InventoryType.DROPPER) return null
        val block = inventory.location?.block ?: return null
        return block.takeIf { it.world.isChunkLoaded(it.x shr 4, it.z shr 4) && protectedRack(it) }
    }

    // Keep service disks sealed even when the ordinary rack marker needs repair.
    private fun protectedRack(block: Block) = MuseumNetwork.owns(block) || disks.rack(block) != null

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun automate(event: InventoryMoveItemEvent) {
        if (rackBlock(event.source) != null || rackBlock(event.destination) != null) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun dispense(event: BlockPreDispenseEvent) {
        if (protectedRack(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun dispense(event: BlockDispenseEvent) {
        if (protectedRack(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun checkBreak(event: BlockBreakEvent) {
        val rack = disks.rack(event.block) ?: return
        if (!rack.inventory.isEmpty) {
            event.isCancelled = true
            event.player.tell("rack_empty_first")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun broken(event: BlockBreakEvent) {
        val block = event.block
        if (disks.rack(block) == null) return
        controllers.rackChanged(block)
        if (event.isDropItems && event.player.gameMode != GameMode.CREATIVE &&
            block.world.getGameRuleValue(GameRules.BLOCK_DROPS) == true) {
            val drop = block.world.dropItemNaturally(block.location.toCenterLocation(), items.create(DrawerItem.RACK))
            if (!drop.isValid) {
                event.isCancelled = true
                return
            }
        }
        event.isDropItems = false
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explode(event: EntityExplodeEvent) { event.blockList().removeIf { disks.rack(it) != null } }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explode(event: BlockExplodeEvent) { event.blockList().removeIf { disks.rack(it) != null } }
}

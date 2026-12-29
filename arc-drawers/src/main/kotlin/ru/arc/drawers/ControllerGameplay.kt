package ru.arc.drawers

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot

/** The native furnace supplies the shape and hitbox. Only marked blocks act as controllers. */
internal class ControllerGameplay(
    private val store: DrawerStore,
    private val items: DrawerItems,
    private val controllers: DrawerControllers,
    private val placement: DrawerPlacement,
    private val storage: ControllerStorage,
    private val menu: ControllerMenu,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun place(event: BlockPlaceEvent) {
        val block = event.blockPlaced
        if (!event.canBuild() || block.type != Material.BLAST_FURNACE) return
        if (items.identify(event.itemInHand) == DrawerItem.CONTROLLER) {
            menu.disconnect(block)
            controllers.remove(block)
            store.setController(block, true)
        } else {
            // A replacement made outside Bukkit can leave an old, data-free marker at this position.
            forget(block)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun interact(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        if (MuseumNetwork.owns(block)) {
            event.isCancelled = true
            val player = event.player
            if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND ||
                event.blockFace != BlockFace.SOUTH || MuseumDrawer.hit(player, block) == null) return
            val controller = MuseumNetwork.controller(block)
            if (!MuseumNetwork.owns(controller) || storage.revision(player, controller) == null) {
                return player.tell("museum_unavailable")
            }
            menu.open(player, controller)
            return
        }
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.useInteractedBlock() == Event.Result.DENY) return
        if (block.type != Material.BLAST_FURNACE || !store.isController(block)) return
        val isFront = (block.blockData as Directional).facing == event.blockFace
        if (placement.handle(event, block, isFront)) return
        event.setUseInteractedBlock(Event.Result.DENY)
        if (!isFront) return
        event.setUseItemInHand(Event.Result.DENY)
        if (event.hand != EquipmentSlot.HAND) return

        val player = event.player
        if (player.isSneaking && !player.inventory.itemInMainHand.isEmpty) {
            storage.deposit(player, block, player.inventory.heldItemSlot, single = false)
        } else {
            menu.open(player, block)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun checkBreak(event: BlockBreakEvent) {
        if (MuseumNetwork.owns(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun open(event: InventoryOpenEvent) {
        val block = event.inventory.location?.block ?: return
        if (block.type == Material.BLAST_FURNACE && store.isController(block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun broken(event: BlockBreakEvent) {
        val block = event.block
        if (!forget(block)) return
        val drops = event.isDropItems && event.player.gameMode != GameMode.CREATIVE
        event.isDropItems = false
        if (drops) block.world.dropItemNaturally(block.location.add(0.5, 0.5, 0.5), items.create(DrawerItem.CONTROLLER))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun exploded(event: EntityExplodeEvent) { event.blockList().forEach(::forget) }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun exploded(event: BlockExplodeEvent) { event.blockList().forEach(::forget) }

    private fun forget(block: Block): Boolean {
        if (block.type != Material.BLAST_FURNACE || !store.isController(block)) return false
        store.setController(block, false)
        controllers.remove(block)
        menu.disconnect(block)
        return true
    }
}

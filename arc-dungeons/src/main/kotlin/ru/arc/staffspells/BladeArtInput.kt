package ru.arc.staffspells

import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import ru.arc.core.LifecycleTaskScope
import ru.arc.eliteloot.bladeSerial
import ru.arc.eliteloot.bladeStyle
import java.util.UUID

/** Paper owns inventory changes, including restoration after a cancelled Q. */
internal class BladeArtInput(
    private val tasks: LifecycleTaskScope,
    private val cast: (Player, BladeGrip) -> Unit,
    private val parry: (Player, BladeGrip) -> Unit,
) : Listener {
    private val pending = mutableMapOf<UUID, PlayerDropItemEvent>()
    private val lastInput = mutableMapOf<UUID, Int>()
    private val inventoryDrop = mutableMapOf<UUID, Int>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDrop(event: PlayerDropItemEvent) {
        val player = event.player
        val id = player.uniqueId
        val tick = Bukkit.getCurrentTick()
        if (inventoryDrop.remove(id) == tick) return
        val entity = event.itemDrop
        val dropped = entity.itemStack
        val style = bladeStyle(dropped) ?: return
        val serial = bladeSerial(dropped) ?: return
        // ServerPlayer.drop removes the selected sword and sets the thrower before adding the
        // entity to the world. A plugin re-emitting a spawned item is not a hotkey.
        if (entity.thrower != id || entity.isValid || !playing(player) ||
            !player.inventory.itemInMainHand.type.isAir) return

        event.isCancelled = true
        if (dropped.amount != 1 || id in pending || lastInput[id] == tick) return
        val grip = BladeGrip(style, serial, player.inventory.heldItemSlot)
        val world = player.world.uid
        val snapshot = dropped.clone()
        pending[id] = event
        lastInput[id] = tick
        if (tasks.runLater(1) {
                if (!pending.remove(id, event) || !event.isCancelled) return@runLater
                if (Bukkit.getPlayer(id) !== player || !playing(player) || player.world.uid != world) return@runLater
                if (bladeGrip(player) != grip || player.inventory.itemInMainHand != snapshot) return@runLater
                lastInput[id] = Bukkit.getCurrentTick()
                cast(player, grip)
            } == null) {
            pending.remove(id)
            lastInput.remove(id)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onSwap(event: PlayerSwapHandItemsEvent) {
        val player = event.player
        val id = player.uniqueId
        val grip = bladeGrip(player)
        if (player.isSneaking || grip == null || !playing(player)) {
            pending.remove(id)
            return
        }
        // The event describes the proposed hands, so the current blade must be headed offhand.
        val inventory = player.inventory
        val proposed = event.mainHandItem
        val offhand = inventory.itemInOffHand
        // Empty stacks may report different amounts after CraftBukkit wraps a hand swap.
        val unchanged = proposed == offhand || offhand.type.isAir && proposed.type.isAir
        if (event.offHandItem != inventory.itemInMainHand || !unchanged) {
            pending.remove(id)
            return
        }
        event.isCancelled = true
        val tick = Bukkit.getCurrentTick()
        if (inventory.itemInMainHand.amount != 1 || id in pending || lastInput[id] == tick) return
        lastInput[id] = tick
        parry(player, grip)
    }

    private fun playing(player: Player): Boolean {
        if (!player.isOnline || !player.isValid || player.isDead || player.gameMode == GameMode.SPECTATOR ||
            player.hasMetadata("NPC")) return false
        // Creative uses CREATIVE even when there is no inventory screen.
        return when (player.openInventory.type) {
            InventoryType.CRAFTING, InventoryType.CREATIVE -> true
            else -> false
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        val id = event.whoClicked.uniqueId
        pending.remove(id)
        // The inventory click is dispatched before its corresponding PlayerDropItemEvent.
        if (event is InventoryCreativeEvent && event.slotType == InventoryType.SlotType.OUTSIDE ||
            event.action == InventoryAction.DROP_ALL_SLOT || event.action == InventoryAction.DROP_ONE_SLOT ||
            event.action == InventoryAction.DROP_ALL_CURSOR || event.action == InventoryAction.DROP_ONE_CURSOR
        ) inventoryDrop[id] = Bukkit.getCurrentTick()
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDrag(event: InventoryDragEvent) { pending.remove(event.whoClicked.uniqueId) }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onOpen(event: InventoryOpenEvent) { pending.remove(event.player.uniqueId) }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onClose(event: InventoryCloseEvent) { pending.remove(event.player.uniqueId) }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHeld(event: PlayerItemHeldEvent) { pending.remove(event.player.uniqueId) }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onDeath(event: PlayerDeathEvent) = clear(event.player.uniqueId)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onWorldChange(event: PlayerChangedWorldEvent) = clear(event.player.uniqueId)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) = clear(event.player.uniqueId)

    private fun clear(id: UUID) {
        pending.remove(id)
        lastInput.remove(id)
        inventoryDrop.remove(id)
    }
}

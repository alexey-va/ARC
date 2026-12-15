package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import java.util.logging.Level

/** Owns per-player native chest views and their synchronous item-store commits on the Paper thread. */
internal class BackpackStorage(private val plugin: Plugin) : Listener, AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val sessions = mutableMapOf<UUID, Session>()
    // Closed inventories remain identifiable for as long as a caller holds a reference to them.
    private val chests = Collections.newSetFromMap(WeakHashMap<Inventory, Boolean>())
    private var closed = false

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    /** [valid] gates access. [save] commits to the backing item even during close, quit or death. */
    fun open(
        player: Player,
        title: Component,
        size: Int,
        contents: Array<ItemStack?>,
        valid: () -> Boolean,
        canDeposit: (ItemStack) -> Boolean,
        heldSlot: Int? = null,
        onView: ((Boolean) -> Unit)? = null,
        save: (Array<ItemStack?>) -> Unit,
    ): Boolean {
        if (closed || !player.canAccessBackpack() || !valid()) return false
        require(contents.size == size)
        close(player)
        if (sessions.containsKey(player.uniqueId)) return false
        val chest = plugin.server.createInventory(null, size, title)
        chest.contents = Array(size) { contents[it]?.clone() }
        val session = Session(player, chest, valid, canDeposit, heldSlot, onView, save)
        chests += chest
        sessions[player.uniqueId] = session
        try {
            val view = player.openInventory(chest) ?: return false
            if (view.topInventory !== chest || player.openInventory !== view) return false
            if (sessions[player.uniqueId] !== session || !session.accepts(view)) {
                view.close()
                return false
            }
            session.view = view
            session.notifyView(true)
            return true
        } finally {
            if (session.view == null) sessions.remove(player.uniqueId, session)
        }
    }

    fun flush(player: Player) {
        sessions[player.uniqueId]?.takeIf { it.player === player }?.flush()
    }

    fun close(player: Player) {
        val session = sessions[player.uniqueId]?.takeIf { it.player === player } ?: return
        finish(session)
        session.view?.takeIf { player.openInventory === it }?.close()
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onOpen(event: InventoryOpenEvent) {
        if (event.view.topInventory !in chests) return
        val session = sessions[event.player.uniqueId]
        if (session?.view != null || session?.accepts(event.view) != true) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        val view = event.view
        if (view.topInventory !in chests) return
        val session = activeSession(view)
        if (session == null || event is InventoryCreativeEvent || event.click == ClickType.CREATIVE ||
            event.click == ClickType.UNKNOWN || event.action == InventoryAction.UNKNOWN ||
            event.action == InventoryAction.CLONE_STACK
        ) {
            event.isCancelled = true
            return
        }
        if (session.heldSlot != null && (session.isHeldSlot(view, event.rawSlot) || event.hotbarButton == session.heldSlot ||
                event.action == InventoryAction.COLLECT_TO_CURSOR &&
                    session.player.inventory.getItem(session.heldSlot)?.isSimilar(event.cursor) == true)) {
            event.isCancelled = true
            return
        }

        val top = event.rawSlot in 0 until session.chest.size
        if (!session.permitsClick(event, top)) {
            event.isCancelled = true
            session.player.sendActionBar(DEPOSIT_DENIED)
            return
        }
        val touchesChest = top || event.action == InventoryAction.MOVE_TO_OTHER_INVENTORY ||
            event.action == InventoryAction.COLLECT_TO_CURSOR
        if (touchesChest && event.action != InventoryAction.NOTHING) queueSave(session)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDrag(event: InventoryDragEvent) {
        val view = event.view
        if (view.topInventory !in chests) return
        val session = activeSession(view)
        if (session == null) {
            event.isCancelled = true
            return
        }
        val deposits = event.newItems.filterKeys { it in 0 until session.chest.size }.values
        if (session.heldSlot != null && event.rawSlots.any { session.isHeldSlot(view, it) }) {
            event.isCancelled = true
        } else if (deposits.any { !session.permits(it) }) {
            event.isCancelled = true
            session.player.sendActionBar(DEPOSIT_DENIED)
        } else if (deposits.isNotEmpty()) {
            queueSave(session)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) {
        if (sessions[event.player.uniqueId]?.heldSlot == event.player.inventory.heldItemSlot) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDrop(event: PlayerDropItemEvent) {
        val player = event.player
        val slot = sessions[player.uniqueId]?.heldSlot ?: return
        // The direct drop action has already emptied the selected slot. Paper restores it on cancellation.
        if (!player.isDead && player.inventory.heldItemSlot == slot && player.inventory.getItem(slot)?.isEmpty != false) {
            event.isCancelled = true
        }
    }

    // Paper closes the container before firing PlayerQuitEvent and saving the player.
    @EventHandler(priority = EventPriority.LOWEST)
    fun onClose(event: InventoryCloseEvent) {
        val session = sessions[event.player.uniqueId] ?: return
        if (session.player === event.player && session.view === event.view) finish(session)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onQuit(event: PlayerQuitEvent) = close(event.player)

    // The native death close follows PlayerDeathEvent. Grave handlers can capture drops in the event.
    @EventHandler(priority = EventPriority.LOWEST)
    fun onDeath(event: PlayerDeathEvent) = flush(event.entity)

    override fun close() {
        if (closed) return
        closed = true
        try {
            sessions.values.toList().forEach { session ->
                try {
                    close(session.player)
                } catch (failure: Exception) {
                    plugin.logger.log(Level.SEVERE, "Could not save an open backpack during shutdown", failure)
                    session.view?.takeIf { session.player.openInventory === it }?.close()
                }
            }
        } finally {
            HandlerList.unregisterAll(this)
            tasks.close()
            sessions.clear()
        }
    }

    private fun activeSession(view: InventoryView): Session? = sessions[view.player.uniqueId]?.takeIf {
        it.view === view && it.player.openInventory === view && it.accepts(view)
    }

    private fun Session.accepts(view: InventoryView): Boolean =
        !closed && player === view.player && chest === view.topInventory && player.canAccessBackpack() && valid()

    private fun queueSave(session: Session) {
        if (session.pendingSave != null) return
        // Paper invokes click and drag events before it applies the native transaction.
        session.pendingSave = tasks.runLater(1L) {
            session.pendingSave = null
            if (sessions[session.player.uniqueId] === session) session.flush()
        }
    }

    private fun finish(session: Session) {
        session.flush()
        sessions.remove(session.player.uniqueId, session)
        session.pendingSave?.cancel()
        session.pendingSave = null
        session.notifyView(false)
    }

    private fun Session.notifyView(open: Boolean) {
        try {
            onView?.invoke(open)
        } catch (failure: Exception) {
            plugin.logger.log(Level.WARNING, "Could not update backpack appearance", failure)
        }
    }

    private class Session(
        val player: Player,
        val chest: Inventory,
        val valid: () -> Boolean,
        val canDeposit: (ItemStack) -> Boolean,
        val heldSlot: Int?,
        val onView: ((Boolean) -> Unit)?,
        val save: (Array<ItemStack?>) -> Unit,
    ) {
        var view: InventoryView? = null
        var pendingSave: ScheduledTask? = null
        private var saved = snapshot()

        fun isHeldSlot(view: InventoryView, rawSlot: Int): Boolean =
            rawSlot >= 0 && view.getInventory(rawSlot) === player.inventory && view.convertSlot(rawSlot) == heldSlot

        @Suppress("DEPRECATION")
        fun permitsClick(event: InventoryClickEvent, top: Boolean): Boolean = when (event.action) {
            InventoryAction.MOVE_TO_OTHER_INVENTORY -> top || permits(event.currentItem)
            InventoryAction.PLACE_ALL, InventoryAction.PLACE_SOME, InventoryAction.PLACE_ONE,
            InventoryAction.SWAP_WITH_CURSOR -> !top || permits(event.cursor)
            InventoryAction.HOTBAR_SWAP, InventoryAction.HOTBAR_MOVE_AND_READD -> !top || when (event.click) {
                ClickType.SWAP_OFFHAND -> permits(player.inventory.itemInOffHand)
                ClickType.NUMBER_KEY -> event.hotbarButton in 0..8 && permits(player.inventory.getItem(event.hotbarButton))
                else -> false
            }
            // On the cursor a bundle unloads its first stack into the empty slot on right-click.
            InventoryAction.PLACE_FROM_BUNDLE -> !top || (event.cursor.itemMeta as? BundleMeta)?.items
                ?.firstOrNull()?.let(::permits) == true
            InventoryAction.PLACE_ALL_INTO_BUNDLE, InventoryAction.PLACE_SOME_INTO_BUNDLE -> !top || permitsBundleInsert(event)
            // All remaining known actions are withdrawals, cursor drops or no-ops.
            InventoryAction.NOTHING, InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_SOME,
            InventoryAction.PICKUP_HALF, InventoryAction.PICKUP_ONE, InventoryAction.DROP_ALL_CURSOR,
            InventoryAction.DROP_ONE_CURSOR, InventoryAction.DROP_ALL_SLOT, InventoryAction.DROP_ONE_SLOT,
            InventoryAction.COLLECT_TO_CURSOR, InventoryAction.PICKUP_FROM_BUNDLE,
            InventoryAction.PICKUP_ALL_INTO_BUNDLE, InventoryAction.PICKUP_SOME_INTO_BUNDLE -> true
            InventoryAction.CLONE_STACK, InventoryAction.UNKNOWN -> false
        }

        private fun permitsBundleInsert(event: InventoryClickEvent): Boolean {
            val bundle = event.currentItem?.clone() ?: return false
            val incoming = event.cursor
            return !incoming.isEmpty && permits(incoming) &&
                bundle.editMeta(BundleMeta::class.java) { it.addItem(incoming.clone()) } &&
                permits(bundle)
        }

        fun permits(item: ItemStack?): Boolean = item == null || item.isEmpty || canDeposit(item)

        fun flush() {
            val contents = chest.contents
            if (saved.indices.all { saved[it] == contents[it]?.takeUnless(ItemStack::isEmpty) }) return
            val changed = snapshot(contents)
            save(changed)
            saved = changed
        }

        private fun snapshot(contents: Array<ItemStack?> = chest.contents): Array<ItemStack?> =
            Array(contents.size) { contents[it]?.takeUnless(ItemStack::isEmpty)?.clone() }
    }

    private fun Player.canAccessBackpack(): Boolean =
        isOnline && !isDead

    private companion object {
        val DEPOSIT_DENIED = Component.text("Этот предмет нельзя положить в рюкзак.", NamedTextColor.RED)
    }
}

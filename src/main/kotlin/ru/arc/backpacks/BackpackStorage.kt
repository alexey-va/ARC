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
import ru.arc.menu.MenuPageState
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import java.util.logging.Level

/** Only the visible compartment changes in a native inventory transaction. */
internal class BackpackEdit(val slots: Array<ItemStack?>, val charms: Boolean) {
    fun write(items: BackpackItems, item: ItemStack) {
        if (charms) items.saveCharms(item, slots) else items.saveContents(item, slots)
    }
}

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
        contents: BackpackLoadout,
        valid: () -> Boolean,
        canDeposit: (ItemStack) -> Boolean,
        heldSlot: Int? = null,
        onView: ((Boolean) -> Unit)? = null,
        worn: Boolean = false,
        save: (BackpackEdit) -> Unit,
    ): Boolean {
        if (closed || !player.canAccessBackpack() || !valid()) return false
        require(BackpackTier.entries.any { it.size == contents.cargo.size } && contents.charms.size == BackpackCharm.SLOTS)
        close(player)
        if (sessions.containsKey(player.uniqueId)) return false
        val chest = plugin.server.createInventory(null, minOf(contents.cargo.size, PAGE_SIZE) + 9, title)
        val session = Session(player, chest, valid, canDeposit, heldSlot, onView, contents, worn, save)
        session.render()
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
        if (top && !session.isInput(event.rawSlot)) {
            event.isCancelled = true
            if (event.click == ClickType.LEFT || event.click == ClickType.RIGHT) session.navigate(event.rawSlot)
            return
        }
        if (BackpackPanel.isControl(event.cursor) || !session.permitsClick(event, top)) {
            event.isCancelled = true
            session.explainDenial()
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
        val deposits = event.newItems.filterKeys { it in 0 until session.chest.size }
        if (session.heldSlot != null && event.rawSlots.any { session.isHeldSlot(view, it) }) {
            event.isCancelled = true
        } else if (deposits.isNotEmpty() && !session.permitsDrag(deposits)) {
            event.isCancelled = true
            session.explainDenial()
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
        initial: BackpackLoadout,
        private val worn: Boolean,
        val save: (BackpackEdit) -> Unit,
    ) {
        var view: InventoryView? = null
        var pendingSave: ScheduledTask? = null
        private val cells = chest.size - 9
        private val sockets = BackpackPanel.charmSlots(chest)
        private var page = MenuPageState.of(initial.cargo.size, PAGE_SIZE)
        private var charms = false
        private var cargo = initial.cargo
        private var equipped = initial.charms
        private var hiddenBytes = 0
        private var sizeDenied = false

        fun isHeldSlot(view: InventoryView, rawSlot: Int): Boolean =
            rawSlot >= 0 && view.getInventory(rawSlot) === player.inventory && view.convertSlot(rawSlot) == heldSlot

        fun isInput(slot: Int): Boolean = if (charms) slot in sockets else slot in 0 until cells

        private fun drawControls() = BackpackPanel.draw(chest, page, charms, worn, equipped.count { it != null })

        fun render() {
            if (charms) {
                sockets.forEachIndexed { index, slot -> chest.setItem(slot, equipped[index]?.clone()) }
            } else {
                val start = page.pageIndex * PAGE_SIZE
                repeat(cells) { slot -> chest.setItem(slot, cargo[start + slot]?.clone()) }
                // Only a bag with many heavy stacks on hidden pages can exhaust the native byte budget.
                val hidden = cargo.filterIndexed { i, stack -> stack != null && i !in start until start + cells }
                hiddenBytes = if ((hidden.size + cells) * BackpackItems.MAX_ITEM_BYTES < CARGO_BUDGET) 0
                    else ItemStack.serializeItemsAsBytes(hidden.toTypedArray()).size
            }
            drawControls()
        }

        fun navigate(slot: Int) {
            val nextPage = when (slot - cells) {
                BackpackPanel.PREVIOUS -> if (!charms) page.previous() else return
                BackpackPanel.NEXT -> if (!charms) page.next() else return
                BackpackPanel.CHARMS, BackpackPanel.CARGO -> page
                else -> return
            }
            val nextCharms = slot - cells == BackpackPanel.CHARMS
            if (nextPage == page && nextCharms == charms) return
            // The previous native click may already be committed while its next-tick save is pending.
            flush()
            page = nextPage
            charms = nextCharms
            render()
        }

        @Suppress("DEPRECATION")
        fun permitsClick(event: InventoryClickEvent, top: Boolean): Boolean {
            val slot = event.rawSlot
            return when (event.action) {
                InventoryAction.MOVE_TO_OTHER_INVENTORY -> top || permits(event.currentItem, -1)
                InventoryAction.PLACE_ALL, InventoryAction.PLACE_SOME, InventoryAction.PLACE_ONE,
                InventoryAction.SWAP_WITH_CURSOR -> !top || permits(event.cursor, slot)
                InventoryAction.HOTBAR_SWAP, InventoryAction.HOTBAR_MOVE_AND_READD -> !top || when (event.click) {
                    ClickType.SWAP_OFFHAND -> permits(player.inventory.itemInOffHand, slot)
                    ClickType.NUMBER_KEY -> event.hotbarButton in 0..8 && permits(player.inventory.getItem(event.hotbarButton), slot)
                    else -> false
                }
                // BundleMeta does not expose the selected index. Every possible withdrawal must fit.
                InventoryAction.PLACE_FROM_BUNDLE -> !top || !charms && (event.cursor.itemMeta as? BundleMeta)?.items
                    ?.let { choices -> choices.isNotEmpty() && choices.all { permits(it, slot) } } == true
                InventoryAction.PLACE_ALL_INTO_BUNDLE, InventoryAction.PLACE_SOME_INTO_BUNDLE ->
                    !top || !charms && permitsBundleInsert(event)
                InventoryAction.NOTHING, InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_SOME,
                InventoryAction.PICKUP_HALF, InventoryAction.PICKUP_ONE, InventoryAction.DROP_ALL_CURSOR,
                InventoryAction.DROP_ONE_CURSOR, InventoryAction.DROP_ALL_SLOT, InventoryAction.DROP_ONE_SLOT,
                InventoryAction.COLLECT_TO_CURSOR, InventoryAction.PICKUP_FROM_BUNDLE,
                InventoryAction.PICKUP_ALL_INTO_BUNDLE, InventoryAction.PICKUP_SOME_INTO_BUNDLE -> true
                InventoryAction.CLONE_STACK, InventoryAction.UNKNOWN -> false
            }
        }

        private fun permitsBundleInsert(event: InventoryClickEvent): Boolean {
            val bundle = event.currentItem?.clone() ?: return false
            val incoming = event.cursor
            return !incoming.isEmpty && canDeposit(incoming) &&
                bundle.editMeta(BundleMeta::class.java) { it.addItem(incoming.clone()) } &&
                permits(bundle, event.rawSlot)
        }

        fun permitsDrag(deposits: Map<Int, ItemStack>): Boolean {
            if (deposits.keys.any { !isInput(it) }) return false
            if (charms) return deposits.size == 1 && permits(deposits.values.first(), deposits.keys.first())
            return deposits.values.all { !BackpackPanel.isControl(it) && canDeposit(it) } && fits(deposits.values)
        }

        private fun permits(item: ItemStack?, slot: Int): Boolean {
            if (item == null || item.isEmpty) return true
            if (BackpackPanel.isControl(item) || !canDeposit(item)) return false
            if (!charms) return fits(listOf(item))
            val charm = BackpackCharm.of(item) ?: return false
            return sockets.none { it != slot && BackpackCharm.of(chest.getItem(it)) == charm } &&
                (slot != -1 || sockets.any { chest.getItem(it)?.isEmpty != false })
        }

        private fun fits(incoming: Collection<ItemStack>): Boolean {
            if (hiddenBytes + cells * BackpackItems.MAX_ITEM_BYTES < CARGO_BUDGET) return true
            // Preflight before Paper takes anything. Charging the full incoming stack also covers
            // shift-click placement and is deliberately conservative for merges near the limit.
            val occupied = Array(cells) { chest.getItem(it) }
            val size = hiddenBytes + ItemStack.serializeItemsAsBytes(occupied).size +
                ItemStack.serializeItemsAsBytes(incoming.toTypedArray()).size
            sizeDenied = size > CARGO_BUDGET
            return !sizeDenied
        }

        fun explainDenial() {
            player.sendActionBar(when {
                sizeDenied -> TOO_HEAVY
                charms -> CHARM_DENIED
                else -> DEPOSIT_DENIED
            })
            sizeDenied = false
        }

        fun flush() {
            val previous = if (charms) equipped else cargo
            val offset = if (charms) 0 else page.pageIndex * PAGE_SIZE
            var changed: Array<ItemStack?>? = null
            repeat(if (charms) sockets.size else cells) { index ->
                val item = chest.getItem(if (charms) sockets[index] else index)?.takeUnless(ItemStack::isEmpty)
                if (previous[offset + index] != item) {
                    val updated = changed ?: previous.copyOf().also { changed = it }
                    updated[offset + index] = item?.clone()
                }
            }
            val edited = changed ?: return
            save(BackpackEdit(edited, charms))
            if (charms) {
                equipped = edited
                drawControls()
            } else cargo = edited
        }
    }

    private fun Player.canAccessBackpack(): Boolean =
        isOnline && !isDead

    private companion object {
        const val PAGE_SIZE = 27
        // Reserve room for all 108 native length prefixes and small count changes during merges.
        const val CARGO_BUDGET = BackpackItems.MAX_CONTENT_BYTES - 4096
        val CHARM_DENIED = Component.text("Положите в свободную ячейку один чарм другого вида.", NamedTextColor.RED)
        val TOO_HEAVY = Component.text("Слишком много данных в рюкзаке. Выньте несколько сложных предметов.", NamedTextColor.RED)
        val DEPOSIT_DENIED = Component.text("Этот предмет нельзя положить в рюкзак.", NamedTextColor.RED)
    }
}

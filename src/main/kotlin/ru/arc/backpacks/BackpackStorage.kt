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
import org.bukkit.event.inventory.InventoryType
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
import ru.arc.helpcenter.CraftGuide
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import java.util.logging.Level

internal enum class BackpackView { CARGO, CHARMS, MODULES, FILTER }

/** Commit only the changed compartment. A filter edit carries samples, never menu icons. */
internal class BackpackEdit(
    val slots: Array<ItemStack?>,
    private val kind: BackpackView,
    private val mode: BackpackFilterMode,
) {
    val charms get() = kind == BackpackView.CHARMS

    fun write(items: BackpackItems, item: ItemStack) {
        when (kind) {
            BackpackView.CARGO -> items.saveContents(item, slots)
            BackpackView.CHARMS -> items.saveCharms(item, slots)
            BackpackView.MODULES -> items.saveModules(item, slots)
            BackpackView.FILTER -> items.saveFilter(item, mode, slots)
        }
    }
}

/** Owns per-player native chest views and their synchronous item-store commits on the Paper thread. */
internal class BackpackStorage(
    private val plugin: Plugin,
    private val openGuide: (Player, String, () -> Unit) -> Unit = CraftGuide.Companion::openFromInventory,
) : Listener, AutoCloseable {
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
        viewKind: BackpackView = BackpackView.CARGO,
        returnFromGuide: (() -> Unit)? = null,
        save: (BackpackEdit) -> Unit,
    ): Boolean {
        if (closed || !player.canAccessBackpack() || !valid()) return false
        require(BackpackTier.entries.any { it.size == contents.cargo.size } && contents.charms.size == BackpackCharm.SLOTS)
        require(contents.modules.size == BackpackModuleType.SLOTS && contents.samples.size == BackpackFilterMode.SAMPLES)
        close(player)
        if (sessions.containsKey(player.uniqueId)) return false
        val size = if (viewKind == BackpackView.CARGO) minOf(contents.cargo.size, BackpackPanel.MAX_CHEST)
            else BackpackPanel.SETTINGS_SIZE
        val chest = plugin.server.createInventory(null, size, title)
        val session = Session(player, chest, valid, canDeposit, heldSlot, onView, contents, worn, viewKind, returnFromGuide, save)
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

    fun isOpen(player: Player): Boolean = sessions[player.uniqueId]?.player === player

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
        if (session.filterOpen) {
            // Even bottom-inventory actions (shift, collect, hotbar, bundle) must never touch a preview.
            event.isCancelled = true
            if (event.click == ClickType.LEFT && !BackpackPanel.isControl(event.cursor)) {
                if (top) session.filterControl(event.rawSlot)
                else if (event.cursor.isEmpty && event.clickedInventory === session.player.inventory) {
                    session.addSample(event.currentItem)
                }
            }
            return
        }
        if (top && !session.isInput(event.rawSlot)) {
            event.isCancelled = true
            val section = BackpackPanel.guideSection(session.kind, event.rawSlot)
            if (section != null) {
                if (event.click == ClickType.LEFT) {
                    if (event.cursor.isEmpty) queueGuide(session, view, section)
                    else session.player.sendActionBar(EMPTY_CURSOR)
                }
            } else if (event.click == ClickType.LEFT || event.click == ClickType.RIGHT) session.navigate(event.rawSlot)
            return
        }
        if (BackpackPanel.isControl(event.currentItem) || BackpackPanel.isControl(event.cursor) ||
            !session.permitsClick(event, top)) {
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
        if (session == null || session.filterOpen || BackpackPanel.isControl(event.oldCursor)) {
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

    private fun queueGuide(session: Session, view: InventoryView, section: String) {
        val reopen = session.returnFromGuide ?: return
        if (session.pendingGuide != null) return
        val player = session.player
        // Paper is still applying the inventory click. Leave through the normal, synchronous save path next tick.
        session.pendingGuide = tasks.runLater(1L) {
            session.pendingGuide = null
            if (activeSession(view) !== session || session.filterOpen || !player.itemOnCursor.isEmpty) return@runLater
            close(player)
            val idle = player.openInventory
            if (closed || !player.canAccessBackpack() || !session.valid() || !player.itemOnCursor.isEmpty ||
                idle.type != InventoryType.CRAFTING && idle.type != InventoryType.CREATIVE) return@runLater
            openGuide(player, section) {
                if (!closed && player.canAccessBackpack() && player.openInventory === idle && player.itemOnCursor.isEmpty) reopen()
            }
        }
    }

    private fun finish(session: Session) {
        session.flush()
        sessions.remove(session.player.uniqueId, session)
        session.pendingSave?.cancel()
        session.pendingSave = null
        session.pendingGuide?.cancel()
        session.pendingGuide = null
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
        var kind: BackpackView,
        val returnFromGuide: (() -> Unit)?,
        val save: (BackpackEdit) -> Unit,
    ) {
        var view: InventoryView? = null
        var pendingSave: ScheduledTask? = null
        var pendingGuide: ScheduledTask? = null
        private var page = BackpackPanel.firstPage(initial.cargo.size)
        private var inputs = emptyList<Int>()
        private val offset get() = page.pageIndex * page.pageSize
        private var stored = when (kind) {
            BackpackView.CARGO -> initial.cargo
            BackpackView.CHARMS -> initial.charms
            BackpackView.MODULES, BackpackView.FILTER -> initial.modules
        }
        private var samples = initial.samples
        private var mode = initial.mode
        private val fixedBytes = initial.envelopeBytes + when (kind) {
            BackpackView.CARGO -> BackpackItems.compartmentSize(initial.charms) + BackpackItems.compartmentSize(initial.modules)
            BackpackView.CHARMS -> BackpackItems.compartmentSize(initial.cargo) + BackpackItems.compartmentSize(initial.modules)
            BackpackView.MODULES, BackpackView.FILTER ->
                BackpackItems.compartmentSize(initial.cargo) + BackpackItems.compartmentSize(initial.charms)
        }
        private var sampleBytes = BackpackItems.compartmentSize(samples)
        private var hiddenBytes = 0
        private var maxVisibleStackBytes = BackpackItems.MAX_ITEM_BYTES
        private var sizeDenied = false

        val filterOpen get() = kind == BackpackView.FILTER

        fun isHeldSlot(view: InventoryView, rawSlot: Int): Boolean =
            rawSlot >= 0 && view.getInventory(rawSlot) === player.inventory && view.convertSlot(rawSlot) == heldSlot

        fun isInput(slot: Int): Boolean = slot in inputs

        fun render() {
            inputs = BackpackPanel.inputs(kind, page)
            when (kind) {
                BackpackView.CARGO -> {
                    BackpackPanel.drawCargo(chest, page, inputs.size)
                    val hidden = stored.copyOf()
                    hidden.fill(null, offset, offset + inputs.size)
                    hiddenBytes = BackpackItems.compartmentSize(hidden)
                }
                BackpackView.CHARMS -> BackpackPanel.drawCharms(chest, worn, stored.count { it != null })
                BackpackView.MODULES -> BackpackPanel.drawModules(chest, stored.count { it != null }, mode, samples.count { it != null }, worn)
                BackpackView.FILTER -> BackpackPanel.drawFilter(chest, mode, samples)
            }
            // Legacy slots may contain a stack larger than the current deposit cap.
            maxVisibleStackBytes = BackpackItems.MAX_ITEM_BYTES
            for (index in inputs.indices) {
                val item = stored[offset + index]?.takeUnless(ItemStack::isEmpty) ?: continue
                maxVisibleStackBytes = maxOf(maxVisibleStackBytes, item.serializeAsBytes().size)
            }
            inputs.forEachIndexed { index, slot -> chest.setItem(slot, stored[offset + index]?.clone()) }
        }

        fun navigate(slot: Int) {
            // The previous native click may already be committed while its next-tick save is pending.
            if (kind == BackpackView.MODULES && slot == BackpackPanel.FILTER) {
                pendingGuide?.cancel()
                pendingGuide = null
                flush()
                kind = BackpackView.FILTER
            } else {
                if (kind != BackpackView.CARGO) return
                val nextPage = when (slot) {
                    BackpackPanel.PREVIOUS -> page.previous()
                    BackpackPanel.NEXT -> page.next()
                    else -> return
                }
                if (page == nextPage) return
                flush()
                page = nextPage
            }
            render()
        }

        fun filterControl(slot: Int) {
            when {
                slot == BackpackPanel.BACK -> {
                    kind = BackpackView.MODULES
                    render()
                }
                slot in samples.indices && samples[slot] != null ->
                    saveFilter(samples.copyOf().apply { this[slot] = null }, mode)
                else -> {
                    val selected = BackpackPanel.modes[slot] ?: return
                    if (mode != selected) saveFilter(samples, selected)
                }
            }
        }

        fun addSample(item: ItemStack?) {
            if (item == null || item.isEmpty) return
            if (BackpackPanel.isControl(item) || BackpackItems.hasBackpackTag(item) || !canDeposit(item)) {
                player.sendActionBar(SAMPLE_DENIED)
                return
            }
            if (samples.any { it?.isSimilar(item) == true }) {
                player.sendActionBar(SAMPLE_EXISTS)
                return
            }
            val slot = samples.indexOfFirst { it == null }
            if (slot < 0) {
                player.sendActionBar(FILTER_FULL)
                return
            }
            val sample = item.clone().apply { amount = 1 }
            val updated = samples.copyOf().apply { this[slot] = sample }
            val updatedBytes = BackpackItems.compartmentSize(updated)
            if (!BackpackItems.permitsPayloadBytes(fixedBytes + BackpackItems.compartmentSize(stored) + updatedBytes)) {
                player.sendActionBar(TOO_HEAVY)
                return
            }
            saveFilter(updated, mode, updatedBytes)
        }

        private fun saveFilter(
            updated: Array<ItemStack?>, selected: BackpackFilterMode,
            updatedBytes: Int = BackpackItems.compartmentSize(updated),
        ) {
            save(BackpackEdit(updated, BackpackView.FILTER, selected))
            samples = updated
            sampleBytes = updatedBytes
            mode = selected
            BackpackPanel.drawFilter(chest, mode, samples)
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
                InventoryAction.PLACE_FROM_BUNDLE -> !top || kind == BackpackView.CARGO && (event.cursor.itemMeta as? BundleMeta)?.items
                    ?.let { choices -> choices.isNotEmpty() && choices.all { permits(it, slot) } } == true
                InventoryAction.PLACE_ALL_INTO_BUNDLE, InventoryAction.PLACE_SOME_INTO_BUNDLE ->
                    !top || kind == BackpackView.CARGO && permitsBundleInsert(event)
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
            if (kind != BackpackView.CARGO) return deposits.size == 1 && permits(deposits.values.first(), deposits.keys.first())
            return deposits.values.all { !BackpackPanel.isControl(it) && canDeposit(it) } && fits(deposits.values)
        }

        private fun permits(item: ItemStack?, slot: Int): Boolean {
            if (item == null || item.isEmpty) return true
            if (BackpackPanel.isControl(item) || !canDeposit(item)) return false
            if (kind == BackpackView.CARGO) return fits(listOf(item))
            val type = socketType(item) ?: return false
            return inputs.none { it != slot && socketType(chest.getItem(it)) == type } &&
                (slot != -1 || inputs.any { chest.getItem(it)?.isEmpty != false }) && fits(listOf(item))
        }

        private fun socketType(item: ItemStack?): Enum<*>? = when (kind) {
            BackpackView.CHARMS -> BackpackCharm.of(item)
            BackpackView.MODULES -> BackpackModuleType.of(item)
            else -> null
        }

        private fun fits(incoming: Collection<ItemStack>): Boolean {
            val outside = fixedBytes + sampleBytes + hiddenBytes
            val framing = 10L + (inputs.size + incoming.size) * Int.SIZE_BYTES
            val stackBound = maxVisibleStackBytes.toLong()
            val maxIncoming = incoming.size.toLong() * BackpackItems.MAX_ITEM_BYTES
            if (BackpackItems.permitsPayloadBytes(outside + framing + inputs.size * stackBound + maxIncoming)) return true
            // Preflight before Paper takes anything. Charging the full incoming stack also covers
            // shift-click placement and is deliberately conservative for merges near the limit.
            val occupied = Array(inputs.size) { chest.getItem(it) }
            val count = occupied.count { it != null && !it.isEmpty }
            if (BackpackItems.permitsPayloadBytes(outside + framing + count * stackBound + maxIncoming)) return true
            val size = outside + BackpackItems.compartmentSize(occupied) +
                BackpackItems.compartmentSize(incoming.toTypedArray())
            sizeDenied = !BackpackItems.permitsPayloadBytes(size)
            return !sizeDenied
        }

        fun explainDenial() {
            player.sendActionBar(when {
                sizeDenied -> TOO_HEAVY
                kind == BackpackView.CHARMS -> CHARM_DENIED
                kind == BackpackView.MODULES -> MODULE_DENIED
                else -> DEPOSIT_DENIED
            })
            sizeDenied = false
        }

        fun flush() {
            // Filter samples are saved directly from the player's selection, never read from the chest.
            var changed: Array<ItemStack?>? = null
            inputs.forEachIndexed { index, slot ->
                val item = chest.getItem(slot)?.takeUnless(ItemStack::isEmpty)
                if (stored[offset + index] != item) {
                    val updated = changed ?: stored.copyOf().also { changed = it }
                    updated[offset + index] = item?.clone()
                }
            }
            val edited = changed ?: return
            save(BackpackEdit(edited, kind, mode))
            stored = edited
            if (kind != BackpackView.CARGO) render()
        }
    }

    private fun Player.canAccessBackpack(): Boolean =
        isOnline && !isDead

    private companion object {
        val EMPTY_CURSOR = Component.text("Сначала уберите предмет с курсора.", NamedTextColor.YELLOW)
        val CHARM_DENIED = Component.text("Положите в свободную ячейку один чарм другого вида.", NamedTextColor.RED)
        val MODULE_DENIED = Component.text("Положите в свободную ячейку один модуль другого вида.", NamedTextColor.RED)
        val SAMPLE_DENIED = Component.text("Этот предмет нельзя добавить в фильтр.", NamedTextColor.RED)
        val SAMPLE_EXISTS = Component.text("Такой образец уже есть в фильтре.", NamedTextColor.YELLOW)
        val FILTER_FULL = Component.text("В фильтре нет места. Уберите один из образцов.", NamedTextColor.RED)
        val TOO_HEAVY = Component.text("Слишком много данных в рюкзаке. Выньте несколько сложных предметов.", NamedTextColor.RED)
        val DEPOSIT_DENIED = Component.text("Этот предмет нельзя положить в рюкзак.", NamedTextColor.RED)
    }
}

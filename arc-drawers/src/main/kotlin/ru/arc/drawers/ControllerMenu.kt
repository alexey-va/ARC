package ru.arc.drawers

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import java.lang.ref.WeakReference
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import java.util.logging.Level

/** Paper owns the player inventory. The virtual chest only ever displays marked samples. */
internal class ControllerMenu(
    private val plugin: Plugin,
    private val storage: ControllerStorage,
    private val search: StockSearch = StockSearch(plugin),
) : Listener, AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val sessions = mutableMapOf<UUID, Session>()
    private val preview = NamespacedKey(plugin, "controller_preview")
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private var closed = false
    val viewers get() = sessions.size

    private val left = key("lmb", "ЛКМ", '\uE53B')
    private val right = key("rmb", "ПКМ", '\uE53C')
    private val quick = key("shift", "Shift", '\uE53D').append(Component.text(" + ")).append(left)
    private val panel = plugin.config.getString("menu.panel-font").orEmpty().takeIf { it.isNotBlank() }?.let {
        require(Key.parseable(it)) { "ArcDrawers config.yml: invalid menu.panel-font '$it'" }
        Key.key(it)
    }
    private val title = title(museum = false)
    private val museumTitle = title(museum = true)
    private val filler = if (panel != null) null else icon(ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)) {
        model("background")?.let(::setCustomModelData)
        isHideTooltip = true
    }
    private val previous = arrow("previous", "Предыдущая страница", "Это первая страница")
    private val next = arrow("next", "Следующая страница", "Это последняя страница")
    private val pageModel = model("page")
    private val help = helpButton(guide = false)
    private val helpWithGuide = helpButton(guide = true)
    private val matching = button(Material.HOPPER, model("matching"), "Сложить похожее",
        line("По образцам в бочках и на дисках."), line("Быстрая панель не изменится."), GAP,
        action(left, "сложить из 27 ячеек"),
    )
    private val searchModel = model("search")
    private val searchMaterial = if (searchModel == null) Material.SPYGLASS else Material.PAPER
    private val find = button(searchMaterial, searchModel, "Поиск по складу",
        line("По названию на всех страницах."), GAP, action(left, "ввести запрос"),
    )
    private val empty = button(Material.PAPER, pageModel, "Склад пуст",
        line("Для хранения нужна бочка или"), line("дисковая стойка с диском."), GAP,
        line("Перенесите вещи в верхние ячейки."),
    )
    private val museumEmpty = button(Material.PAPER, pageModel, "Склад пуст",
        line("Перенесите вещи в верхние ячейки."), line("Их сможет забрать любой игрок."),
    )

    fun open(player: Player, block: Block) {
        if (closed) return
        val current = sessions[player.uniqueId]
        if (current?.block == block && !current.invalid && current.active() && MuseumNetwork.owns(block)) return
        val session = Session(player, block)
        session.transfer { session.invalid = !session.refresh(force = true) }
        if (session.invalid) return
        player.openInventory(session.inventory) ?: return
        if (player.openInventory.topInventory.holder === session) sessions[player.uniqueId] = session
    }

    fun disconnect(block: Block) {
        sessions.values.filter { it.block == block }.forEach { it.close() }
    }

    /** Called every five ticks. Recheck drawer access each second even if only permissions changed. */
    fun tick() {
        for (session in sessions.values.toList()) {
            if (!session.invalid && session.active()) session.transfer { session.invalid = !session.refresh() }
            if (session.invalid || !session.active()) session.close()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun opening(event: InventoryOpenEvent) {
        val session = event.inventory.holder as? Session ?: return
        if (closed || session.player !== event.player || session.invalid) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun click(event: InventoryClickEvent) {
        // A creative set-slot/drop can arrive after the chest has already closed.
        if (event is InventoryCreativeEvent && event.cursor.isPreview()) {
            event.isCancelled = true
            return
        }
        val session = event.view.topInventory.holder as? Session ?: return
        val bottom = event.rawSlot in SIZE until SIZE + 36
        if (!session.accepts(event.view) || event is InventoryCreativeEvent || event.cursor.isPreview() ||
            bottom && event.currentItem?.isPreview() == true || event.click == ClickType.CREATIVE ||
            event.click == ClickType.UNKNOWN || event.action == InventoryAction.UNKNOWN ||
            event.action == InventoryAction.CLONE_STACK
        ) {
            event.isCancelled = true
            return
        }
        if (event.action == InventoryAction.COLLECT_TO_CURSOR) {
            // Paper searches both halves. Permit the ordinary lower-inventory gesture only if
            // nothing in the virtual chest can join the carried stack.
            if (!bottom || event.cursor.isEmpty || event.view.topInventory.contents.any { it?.isSimilar(event.cursor) == true }) {
                event.isCancelled = true
            }
            return
        }
        // Never allow a native quick move to put a real item into the sample inventory.
        if (bottom && event.action != InventoryAction.MOVE_TO_OTHER_INVENTORY && !event.isShiftClick) return
        if (event.rawSlot < 0 && (event.action == InventoryAction.DROP_ALL_CURSOR ||
                event.action == InventoryAction.DROP_ONE_CURSOR)) return
        event.isCancelled = true
        session.transfer { session.click(event) }
    }

    private fun ItemStack.isPreview() = !isEmpty && persistentDataContainer.has(preview)

    private inline fun Session.transfer(action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            // Never retry an uncertain transfer. Paper owns the click; close on the next tick.
            invalid = true
            plugin.logger.log(Level.SEVERE, "Controller transfer failed, closing inventory", failure)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun drag(event: InventoryDragEvent) {
        val view = event.view
        val session = view.topInventory.holder as? Session ?: return
        val stack = event.oldCursor
        if (!session.accepts(view) || stack.isEmpty || stack.isPreview()) {
            event.isCancelled = true
            return
        }
        if (event.rawSlots.all { it in SIZE until SIZE + 36 }) return
        event.isCancelled = true
        // Native drag amounts are final slot contents. Only empty storage cells have no prior balance.
        if (event.newItems.any { (slot, item) ->
                slot !in 0 until PAGE || view.topInventory.getItem(slot)?.isEmpty == false ||
                    item.isEmpty || !item.isSimilar(stack)
            }) return
        val amount = event.newItems.values.sumOf { it.amount }
        if (amount !in 1..stack.amount || amount + (event.cursor?.amount ?: 0) != stack.amount) return
        // On DENY Paper restores oldCursor *after* this callback. Debit it only once that has happened.
        tasks.runLater(1L) {
            if (!session.accepts(view) || view.cursor != stack) return@runLater
            session.transfer {
                storage.depositCursor(session.player, session.block, amount)
                session.invalid = !session.refresh(force = true)
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun closed(event: InventoryCloseEvent) {
        val session = event.view.topInventory.holder as? Session ?: return
        if (sessions.remove(event.player.uniqueId, session)) session.invalid = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun quit(event: PlayerQuitEvent) {
        sessions.remove(event.player.uniqueId)?.invalid = true
    }

    override fun close() {
        closed = true
        tasks.close()
        sessions.values.toList().forEach { it.close() }
        HandlerList.unregisterAll(this)
    }

    private inner class Session(val player: Player, val block: Block) : InventoryHolder {
        private val museum = MuseumNetwork.owns(block)
        private val top = plugin.server.createInventory(this, SIZE, if (museum) museumTitle else title)
        // A vacant cell remembers its last type until another type needs that space.
        private val cells = mutableListOf<ItemStack>()
        private val results = mutableListOf<ItemStack>()
        private val matches = HashMap<ItemStack, Boolean>()
        private var query = ""
        private var unfilteredPage = 0
        private var request = 0L
        private var hasGuide = false
        private var stock: List<ControllerStock>? = null
        private val shown = arrayOfNulls<ControllerStock>(PAGE)
        private var page = 0
        private var lastPage = 0
        private val retired = arrayOfNulls<ItemStack>(PAGE)
        private val guardedUntil = IntArray(PAGE)
        private var revision: Long? = null
        private var checks = 0
        var invalid = false

        init {
            if (filler != null) for (slot in PAGE until SIZE) top.setItem(slot, filler)
            top.setItem(HELP, help)
            top.setItem(MATCHING, matching)
        }

        override fun getInventory(): Inventory = top

        fun active() = sessions[player.uniqueId] === this && player.openInventory.topInventory.holder === this

        fun accepts(view: InventoryView) = !closed && !invalid && active() && player.openInventory === view &&
            museum == MuseumNetwork.owns(block)

        fun close() {
            invalid = true
            sessions.remove(player.uniqueId, this)
            if (player.openInventory.topInventory.holder === this) player.closeInventory()
        }

        fun click(event: InventoryClickEvent) {
            val slot = event.rawSlot
            val rightClick = event.click == ClickType.RIGHT
            when {
                event.click == ClickType.SHIFT_LEFT || event.click == ClickType.SHIFT_RIGHT -> {
                    if (event.action != InventoryAction.MOVE_TO_OTHER_INVENTORY) return
                    when (slot) {
                        in 0 until PAGE -> storage.take(player, block, available(slot)?.item ?: return, single = false)
                        in SIZE until SIZE + 36 -> storage.deposit(player, block, event.slot, single = false)
                        else -> return
                    }
                }
                !rightClick && event.click != ClickType.LEFT -> return
                slot in 0 until PAGE && !event.cursor.isEmpty -> {
                    when (event.action) {
                        InventoryAction.PLACE_ALL, InventoryAction.PLACE_ONE, InventoryAction.PLACE_SOME,
                        InventoryAction.SWAP_WITH_CURSOR, InventoryAction.PLACE_FROM_BUNDLE,
                        InventoryAction.PLACE_ALL_INTO_BUNDLE, InventoryAction.PLACE_SOME_INTO_BUNDLE,
                        InventoryAction.PICKUP_ALL_INTO_BUNDLE, InventoryAction.PICKUP_SOME_INTO_BUNDLE -> Unit
                        else -> return
                    }
                    storage.depositCursor(player, block, if (rightClick) 1 else event.cursor.amount)
                }
                slot in 0 until PAGE -> {
                    val entry = available(slot) ?: return
                    when (event.action) {
                        InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF, InventoryAction.PICKUP_ONE -> Unit
                        InventoryAction.PICKUP_FROM_BUNDLE, InventoryAction.NOTHING ->
                            if (!rightClick || entry.item.itemMeta !is BundleMeta) return
                        else -> return
                    }
                    storage.pickUp(player, block, entry, half = rightClick)
                }
                slot == SEARCH && event.cursor.isEmpty -> {
                    if (rightClick && (event.action == InventoryAction.PICKUP_HALF ||
                            event.action == InventoryAction.PICKUP_ONE || event.action == InventoryAction.PICKUP_ALL)) {
                        applyQuery("")
                    } else if (!rightClick && event.action == InventoryAction.PICKUP_ALL) {
                        requestDialog(::promptSearch)
                    }
                    return
                }
                rightClick || !event.cursor.isEmpty || event.action != InventoryAction.PICKUP_ALL -> return
                slot == HELP && hasGuide -> return requestDialog {
                    if (!player.openDrawerGuide()) updateHelp()
                }
                slot == MATCHING -> storage.depositMatching(player, block)
                slot == PREVIOUS && page > 0 -> return showPage(page - 1)
                slot == NEXT && page < lastPage -> return showPage(page + 1)
                else -> return
            }
            invalid = !refresh(force = true)
        }

        private fun available(slot: Int): ControllerStock? = shown[slot]?.takeIf {
            (plugin.server.currentTick >= guardedUntil[slot] || it.item == retired[slot]) && !it.item.isPreview()
        }

        private fun updateHelp() {
            val available = player.canOpenDrawerGuide()
            if (available == hasGuide) return
            hasGuide = available
            top.setItem(HELP, if (available) helpWithGuide else help)
        }

        // Both dialogs sit over this inventory. Keep the same view, page and search on dismissal.
        private fun requestDialog(show: (Long) -> Unit) {
            val id = ++request
            tasks.runLater(1L) {
                if (canUseDialog(id)) transfer { show(id) }
            }
        }

        private fun promptSearch(id: Long) {
            // Paper may keep the response callback after the player dismisses the dialog.
            val owner = WeakReference(this)
            search.prompt(player, query) { text -> owner.get()?.submit(id, text) }
        }

        private fun canUseDialog(id: Long): Boolean {
            if (id != request || invalid || !active() || !player.itemOnCursor.isEmpty) return false
            if (storage.revision(player, block) == null) invalid = true
            return !invalid
        }

        private fun submit(id: Long, text: String) {
            if (canUseDialog(id)) transfer { applyQuery(text) }
        }

        private fun applyQuery(text: String) {
            request++
            if (text == query) return
            if (query.isEmpty()) unfilteredPage = page
            query = text
            matches.clear()
            results.clear()
            // Until the client receives the new results it can still click the previous stock.
            page = if (query.isEmpty()) unfilteredPage else 0
            invalid = !refresh(force = true, queryChanged = true)
        }

        private fun showPage(target: Int) {
            guardedUntil.fill(0)
            retired.fill(null)
            page = target
            invalid = !refresh(force = true, pageChanged = true)
        }

        fun refresh(force: Boolean = false, pageChanged: Boolean = false, queryChanged: Boolean = false): Boolean {
            if (museum != MuseumNetwork.owns(block)) return false
            val current = storage.revision(player, block) ?: return false
            if (!force && current == revision && ++checks < 4) return true
            checks = 0
            revision = current
            updateHelp()
            val fresh = storage.stock(player, block) ?: return false
            if (!pageChanged && !queryChanged && fresh == stock) return true
            val byItem = fresh.associateBy { it.item }
            if (stock == null) fresh.sortedByDescending { it.count }.mapTo(cells) { it.item }
            else if (fresh != stock) updateCells(cells, byItem.keys)
            stock = fresh
            val searching = query.isNotEmpty()
            val visible = if (searching) filter(byItem) else byItem
            val layout = if (searching) results else cells
            lastPage = maxOf(page, layout.indexOfLast { it in visible } / PAGE)
            for (slot in shown.indices) {
                val entry = layout.getOrNull(page * PAGE + slot)?.let(visible::get)
                val old = shown[slot]
                if (entry == old) continue
                // Allow a quick repeat on the same type. A replacement must wait one round trip.
                if (!pageChanged && old != null && old.item != entry?.item) {
                    retired[slot] = old.item
                    guardedUntil[slot] = plugin.server.currentTick + maxOf(3, (player.ping + 49) / 50 + 1)
                }
                shown[slot] = entry
                top.setItem(slot, entry?.let(::sample))
            }
            top.setItem(PREVIOUS, if (page > 0) previous.first else previous.second)
            top.setItem(NEXT, if (page < lastPage) next.first else next.second)
            top.setItem(SEARCH, if (searching) searchButton(query, visible.size) else find)
            val counter = if (!searching && fresh.isEmpty() && page == 0) {
                if (museum) museumEmpty else empty
            } else button(Material.PAPER, pageModel,
                "Страница ${page + 1} из ${lastPage + 1}",
                value(if (searching) "Найдено видов" else "Видов на складе", visible.size.toLong()),
                value("Всего предметов", visible.values.sumOf { it.count.toLong() }))
            if (page + 1 <= counter.maxStackSize) counter.amount = page + 1
            top.setItem(51, counter)
            return true
        }

        private fun filter(byItem: Map<ItemStack, ControllerStock>): Map<ItemStack, ControllerStock> {
            // Counts change often. Only resolve names for new types or a new query.
            matches.keys.retainAll(byItem.keys)
            val found = LinkedHashMap<ItemStack, ControllerStock>()
            for (item in cells) {
                val entry = byItem[item] ?: continue
                if (matches.getOrPut(item) { search.matches(item, query) }) found[item] = entry
            }
            updateCells(results, found.keys)
            return found
        }

        private fun updateCells(cells: MutableList<ItemStack>, present: Set<ItemStack>) {
            // Reserve returning types first. Reuse holes before growing beyond the previous peak.
            val added = LinkedHashSet(present)
            for (item in cells) added.remove(item)
            var hole = 0
            for (item in added) {
                while (hole < cells.size && cells[hole] in present) hole++
                if (hole < cells.size) cells[hole] = item else cells.add(item)
                hole++
            }
        }
    }

    private fun helpButton(guide: Boolean) = button(Material.BOOK, model("help"), "Как пользоваться складом",
        line("Склад объединяет бочки и диски."),
        line("В бочке ").append(line("1, 2 или 4", ACCENT)).append(line(" отделения.")), GAP,
        line("На значке — размер стопки.", MUTED), line("В подсказке — весь запас.", MUTED),
        action(left, "взять или положить стопку"),
        action(right, "взять половину или положить 1"),
        action(quick, "перенести стопку сразу"), GAP,
        if (guide) action(left, "открыть справку и рецепты") else line("Рецепты есть в книге верстака.", MUTED),
    )

    private fun searchButton(query: String, count: Int) = icon(ItemStack.of(searchMaterial)) {
        searchModel?.let(::setCustomModelData)
        itemName(line(if (count == 0) "Ничего не найдено" else "Поиск по складу", ACCENT))
        setEnchantmentGlintOverride(true)
        lore(buildList {
            add(GAP)
            if (query.codePointCount(0, query.length) <= 28) add(line("«$query»")) else {
                val cut = query.offsetByCodePoints(0, 24)
                add(line("«${query.take(cut)}"))
                add(line("${query.drop(cut)}»"))
            }
            add(value("Найдено видов", count.toLong()))
            add(GAP)
            add(action(left, "изменить запрос"))
            add(action(right, "сбросить поиск"))
        })
    }

    private fun sample(entry: ControllerStock) = icon(entry.item.asQuantity(minOf(entry.count, entry.item.maxStackSize))) {
        isHideTooltip = false
        customName()?.let { customName(it.decoration(TextDecoration.ITALIC, false)) }
        if (hasItemName()) itemName(itemName().decoration(TextDecoration.ITALIC, false))
        val original = lore().orEmpty()
        val take = minOf(entry.item.maxStackSize, entry.count)
        lore(buildList {
            add(GAP)
            add(value("На складе", entry.count.toLong()))
            if (original.isNotEmpty()) {
                add(GAP)
                // Paper accepts 256 lines, including the stock, separators and up to three actions.
                original.take(if (take > 1) 249 else 250).forEach {
                    add(it.colorIfAbsent(BODY).decoration(TextDecoration.ITALIC, false))
                }
            }
            add(GAP)
            add(action(left, "взять $take"))
            if (take > 1) add(action(right, "взять ${(take + 1) / 2}"))
            add(action(quick, "в инвентарь"))
        })
    }

    private fun icon(item: ItemStack, edit: ItemMeta.() -> Unit) = item.apply {
        editMeta {
            it.persistentDataContainer.set(preview, PersistentDataType.BYTE, 1)
            it.edit()
        }
    }

    private fun title(museum: Boolean): Component {
        fun heading(color: TextColor, hint: TextColor) = if (museum) line("Общий склад", color)
            else line("Склад  ", color).append(quick.color(hint)).append(line(" перенос", hint))
        val plain = heading(INK, INK)
        val font = panel ?: return plain
        // The font moves from the chest's x=8 to x=0, draws the panel and returns to x=8.
        val cover = Component.text("\uE120\uE121\uE122", NamedTextColor.WHITE)
            .font(font).shadowColor(ShadowColor.none())
        val themed = Component.empty().append(cover).append(heading(TextColor.color(0xFFDC90), BODY))
        // A client with the panel pack selects the second argument. Other clients use the first.
        return Component.translatable("arc.ui.drawers.panel", "%s", plain, themed)
    }

    private fun model(key: String): Int? {
        val value = plugin.config.get("menu.$key", 0)
        require(value is Int && value in 0..16_777_216) { "ArcDrawers config.yml: menu.$key must be a non-negative model ID" }
        return value.takeIf { it > 0 }
    }

    private fun arrow(key: String, name: String, boundary: String): Pair<ItemStack, ItemStack> {
        val normal = model(key)
        val disabled = model("$key-disabled") ?: normal
        fun render(active: Boolean) = icon(ItemStack.of(Material.ARROW)) {
            (if (active) normal else disabled)?.let(::setCustomModelData)
            itemName(line(name, if (active) ACCENT else MUTED))
            lore(listOf(GAP, if (active) action(left, "перейти") else line(boundary)))
        }
        return render(true) to render(false)
    }

    private fun button(material: Material, model: Int?, label: String, vararg description: Component) = icon(ItemStack.of(material)) {
        model?.let(::setCustomModelData)
        itemName(line(label, ACCENT))
        lore(listOf(GAP, *description))
    }

    private fun value(label: String, count: Long) =
        line("$label  ", MUTED).append(line(numbers.format(count).replace(',', ' '), ACCENT))

    private fun key(id: String, fallback: String, glyph: Char) =
        Component.translatable("arc.ui.control.$id", fallback, Component.text(glyph, NamedTextColor.WHITE))
            .decoration(TextDecoration.ITALIC, false)

    private fun action(key: Component, action: String) = key.color(ACCENT).append(line(" — $action"))

    private companion object {
        const val PAGE = 45
        const val SIZE = 54
        const val PREVIOUS = 45
        const val HELP = 47
        const val MATCHING = 49
        const val SEARCH = 50
        const val NEXT = 53
        val INK = TextColor.color(0x20252B)
        val ACCENT = TextColor.color(0x92BED8)
        val BODY = TextColor.color(0xE6FFF3)
        val MUTED = TextColor.color(0xB8B8B8)
        val GAP = line("")
        fun line(text: String, color: TextColor = BODY) = Component.text(text, color).decoration(TextDecoration.ITALIC, false)
    }
}

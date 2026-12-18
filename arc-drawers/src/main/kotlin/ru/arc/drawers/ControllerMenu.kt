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
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import java.util.logging.Level

/**
 * Main-thread terminal. Both inventories are buttons: the domain moves real items
 * directly between the drawers and player slots, never through the cursor.
 */
internal class ControllerMenu(private val plugin: Plugin, private val storage: ControllerStorage) : Listener, AutoCloseable {
    private val sessions = mutableMapOf<UUID, Session>()
    private val preview = NamespacedKey(plugin, "controller_preview")
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private var closed = false
    val viewers get() = sessions.size

    private val left = key("lmb", "ЛКМ", '\uE53B')
    private val right = key("rmb", "ПКМ", '\uE53C')
    private val shift = key("shift", "Shift", '\uE53D')
    private val panel = plugin.config.getString("menu.panel-font").orEmpty().takeIf { it.isNotBlank() }?.let {
        require(Key.parseable(it)) { "ArcDrawers config.yml: invalid menu.panel-font '$it'" }
        Key.key(it)
    }
    private val title = title()
    private val filler = if (panel != null) null else icon(ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)) {
        model("background")?.let(::setCustomModelData)
        isHideTooltip = true
    }
    private val previous = arrow("previous", "Предыдущая страница", "Это первая страница")
    private val next = arrow("next", "Следующая страница", "Это последняя страница")
    private val pageModel = model("page")
    private val help = button(Material.BOOK, model("help"), "Как пользоваться складом",
        line("Сверху — взять со склада."), line("Снизу — положить на склад."), GAP,
        line("Число на значке — размер стопки."), line("Наведите курсор, чтобы узнать запас."), GAP,
        action(left, "перенести стопку"), action(right, "перенести 1 предмет"),
        action(shift.append(Component.text(" + ")).append(left), "положить стопку"),
    )
    private val matching = button(Material.HOPPER, model("matching"), "Сложить похожее",
        line("Только по образцам в бочках."), line("Быстрая панель не изменится."), GAP,
        action(left, "сложить из 27 ячеек"),
    )
    private val empty = button(Material.BARREL, null, "Склад пуст",
        line("Нужна бочка у контроллера."), line("Нажмите на предмет внизу."),
    )

    fun open(player: Player, block: Block) {
        if (closed) return
        val session = Session(player, block)
        if (!session.refresh(force = true)) return
        player.openInventory(session.inventory) ?: return
        if (player.openInventory.topInventory.holder === session) sessions[player.uniqueId] = session
    }

    fun disconnect(block: Block) {
        sessions.values.filter { it.block == block }.forEach { it.close() }
    }

    /** Called every five ticks. Recheck drawer access each second even if only permissions changed. */
    fun tick() {
        for (session in sessions.values.toList()) {
            if (!session.active() || session.invalid || !session.refresh()) session.close()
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
        if (event is InventoryCreativeEvent && event.cursor.persistentDataContainer.has(preview)) {
            event.isCancelled = true
            return
        }
        val session = event.view.topInventory.holder as? Session ?: return
        event.isCancelled = true
        if (session.player !== event.whoClicked || session.invalid || !session.active() || !event.cursor.isEmpty) return
        when (event.action) {
            InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF, InventoryAction.PICKUP_ONE ->
                if (event.click != ClickType.LEFT && event.click != ClickType.RIGHT) return
            InventoryAction.MOVE_TO_OTHER_INVENTORY ->
                if (event.rawSlot < SIZE || event.click != ClickType.SHIFT_LEFT) return
            InventoryAction.PICKUP_FROM_BUNDLE, InventoryAction.NOTHING -> {
                if (event.click != ClickType.RIGHT) return
                val stack = when (event.rawSlot) {
                    in 0 until PAGE -> event.currentItem
                    in SIZE until SIZE + 36 -> session.player.inventory.getItem(event.slot)
                    else -> return
                }
                if (stack == null || stack.isEmpty || stack.itemMeta !is BundleMeta) return
            }
            else -> return
        }
        try {
            session.click(event)
        } catch (failure: Exception) {
            // Never retry an uncertain transfer. Paper owns the click; close on the next tick.
            session.invalid = true
            plugin.logger.log(Level.SEVERE, "Controller transfer failed, closing inventory", failure)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun drag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder is Session) event.isCancelled = true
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
        sessions.values.toList().forEach { it.close() }
        HandlerList.unregisterAll(this)
    }

    private inner class Session(val player: Player, val block: Block) : InventoryHolder {
        private val top = plugin.server.createInventory(this, SIZE, title)
        private val cells = mutableListOf<ControllerStock?>()
        private var stock: List<ControllerStock>? = null
        private val shown = arrayOfNulls<ControllerStock>(PAGE)
        private var page = 0
        private var lastPage = 0
        private var lastTaken = -1
        private var revision: Long? = null
        private var checks = 0
        var invalid = false

        init {
            if (filler != null) repeat(SIZE) { top.setItem(it, filler) }
            top.setItem(47, help)
            top.setItem(MATCHING, matching)
        }

        override fun getInventory(): Inventory = top

        fun active() = sessions[player.uniqueId] === this && player.openInventory.topInventory.holder === this

        fun close() {
            invalid = true
            sessions.remove(player.uniqueId, this)
            if (player.openInventory.topInventory.holder === this) player.closeInventory()
        }

        fun click(event: InventoryClickEvent) {
            val slot = event.rawSlot
            val single = event.click == ClickType.RIGHT
            when {
                slot in 0 until PAGE -> {
                    val entry = shown[slot] ?: return
                    lastTaken = page * PAGE + slot
                    storage.take(player, block, entry.item, single)
                }
                slot in SIZE until SIZE + 36 && event.slot in 0..35 -> {
                    if (player.inventory.getItem(event.slot)?.isEmpty != false) return
                    lastTaken = -1
                    storage.deposit(player, block, event.slot, single)
                }
                single -> return
                slot == MATCHING -> storage.depositMatching(player, block)
                slot == PREVIOUS && page > 0 -> return turn(-1)
                slot == NEXT && page < lastPage -> return turn(1)
                else -> return
            }
            invalid = !refresh(force = true)
        }

        private fun turn(step: Int) {
            lastTaken = -1
            page += step
            invalid = !refresh(force = true, pageChanged = true)
        }

        fun refresh(force: Boolean = false, pageChanged: Boolean = false): Boolean {
            val current = storage.revision(player, block) ?: return false
            if (!force && current == revision && ++checks < 4) return true
            checks = 0
            revision = current
            val fresh = storage.stock(player, block) ?: return false
            if (fresh != stock) {
                if (stock == null) cells.addAll(fresh.sortedByDescending { it.count }) else updateCells(fresh)
                stock = fresh
            } else if (!pageChanged) return true
            if (fresh.isEmpty()) page = 0
            lastPage = maxOf(page, cells.indexOfLast { it != null } / PAGE)
            val pageEmpty = shown.indices.none { cells.getOrNull(page * PAGE + it) != null }
            for (slot in shown.indices) {
                val entry = cells.getOrNull(page * PAGE + slot)
                if (entry == shown[slot] && slot != 22) continue
                shown[slot] = entry
                top.setItem(slot, when {
                    entry != null -> sample(entry)
                    slot == 22 && fresh.isEmpty() -> empty
                    slot == 22 && pageEmpty -> button(Material.PAPER, pageModel, "На странице пусто",
                        line(if (page > 0) "Вернитесь стрелкой слева." else "Нажмите стрелку справа."))
                    else -> filler
                })
            }
            top.setItem(PREVIOUS, if (page > 0) previous.first else previous.second)
            top.setItem(NEXT, if (page < lastPage) next.first else next.second)
            val counter = button(Material.PAPER, pageModel, "Страница ${page + 1} из ${lastPage + 1}",
                value("Видов на складе", fresh.size.toLong()), value("Всего предметов", fresh.sumOf { it.count.toLong() }))
            if (page + 1 <= counter.maxStackSize) counter.amount = page + 1
            top.setItem(51, counter)
            return true
        }

        /** Pin existing samples. Even a concurrent deposit cannot replace the last clicked item under the cursor. */
        private fun updateCells(fresh: List<ControllerStock>) {
            val added = fresh.associateByTo(LinkedHashMap()) { it.item }
            for (i in cells.indices) cells[i] = cells[i]?.let { added.remove(it.item) }
            var hole = 0
            for (entry in added.values) {
                // A just-vacated visible slot must first reach the client as empty.
                while (hole < cells.size && (hole == lastTaken || cells[hole] != null || shown.getOrNull(hole - page * PAGE) != null)) hole++
                if (hole < cells.size) cells[hole] = entry else cells.add(entry)
            }
        }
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
                original.take(250).forEach { add(it.colorIfAbsent(BODY).decoration(TextDecoration.ITALIC, false)) }
            }
            add(GAP)
            add(action(left, "взять $take"))
            add(action(right, "взять 1"))
        })
    }

    private fun icon(item: ItemStack, edit: ItemMeta.() -> Unit) = item.apply {
        editMeta {
            it.persistentDataContainer.set(preview, PersistentDataType.BYTE, 1)
            it.edit()
        }
    }

    private fun title(): Component {
        fun heading(color: TextColor, hint: TextColor) = line("Склад  ", color)
            .append(left).append(line(" стопка  ", hint)).append(right).append(line(" по 1", hint))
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
        const val MATCHING = 49
        const val NEXT = 53
        val INK = TextColor.color(0x20252B)
        val ACCENT = TextColor.color(0x92BED8)
        val BODY = TextColor.color(0xE6FFF3)
        val MUTED = TextColor.color(0xB8B8B8)
        val GAP = line("")
        fun line(text: String, color: TextColor = BODY) = Component.text(text, color).decoration(TextDecoration.ITALIC, false)
    }
}

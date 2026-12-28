package ru.arc.ui

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketSendEvent
import com.github.retrooper.packetevents.protocol.component.ComponentTypes
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore
import com.github.retrooper.packetevents.protocol.dialog.CommonDialogData
import com.github.retrooper.packetevents.protocol.dialog.Dialog
import com.github.retrooper.packetevents.protocol.dialog.MultiActionDialog
import com.github.retrooper.packetevents.protocol.dialog.NoticeDialog
import com.github.retrooper.packetevents.protocol.dialog.action.DynamicCustomAction
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessage
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessageDialogBody
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton
import com.github.retrooper.packetevents.protocol.dialog.button.CommonButtonData
import com.github.retrooper.packetevents.protocol.item.ItemStack
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerShowDialog
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.hooks.zauction.pylonAuctionTitle
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Each add-on embeds its own copy of the Paper menu library. Decorate their final presentation here.
 * Only Bukkit events inspect inventories. The network side knows a virtual window's id, size and flags,
 * never a Player or a mutable Inventory. No chat, cursor, player inventory or incoming item is edited.
 */
internal class MenuControls(private val plugin: Plugin) : PacketListenerAbstract(PacketListenerPriority.HIGH), Listener, AutoCloseable {
    private val windows = ConcurrentHashMap<UUID, MenuWindow>()
    private val events = PacketEvents.getAPI().eventManager
    private val warned = AtomicBoolean()

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        events.registerListener(this)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun opened(event: InventoryOpenEvent) {
        val viewer = event.player.uniqueId
        val top = event.view.topInventory
        windows.remove(viewer)
        if (top.type !in virtualTypes || top.location != null || top.size !in 1..54) return
        val holder = menuHolder(top.getHolder(false)?.javaClass ?: return) ?: return
        val title = plain.serialize(event.view.title())
        if (privateInventory.containsMatchIn(title)) return
        // Survival's Rebar handles its own translation. Resolve plugin state on the Bukkit thread.
        val translatePylon = holder == ZMENU && ARC.serverName == "spawn" && !plugin.server.pluginManager.isPluginEnabled("Rebar")
        windows[viewer] = MenuWindow(top.size, translatePylon = translatePylon)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun closed(event: InventoryCloseEvent) { windows.remove(event.player.uniqueId) }

    @EventHandler(priority = EventPriority.MONITOR)
    fun quit(event: PlayerQuitEvent) { windows.remove(event.player.uniqueId) }

    override fun onPacketSend(event: PacketSendEvent) {
        if (event.isCancelled) return
        val type = event.packetType
        if (type !== PacketType.Play.Server.SHOW_DIALOG && type !== PacketType.Play.Server.OPEN_WINDOW &&
            type !== PacketType.Play.Server.SET_SLOT && type !== PacketType.Play.Server.WINDOW_ITEMS) return
        val previous = event.lastUsedWrapper
        var edited = false
        try {
            if (type === PacketType.Play.Server.SHOW_DIALOG) {
                val packet = WrapperPlayServerShowDialog(event)
                packet.dialog = external(packet.dialog) ?: return
                edited = true
                return
            }
            val viewer = event.user.uuid ?: return
            val window = windows[viewer] ?: return
            if (type !== PacketType.Play.Server.OPEN_WINDOW && window.id <= 0) return
            when (type) {
                PacketType.Play.Server.OPEN_WINDOW -> {
                    val id = WrapperPlayServerOpenWindow(event).containerId
                    windows.replace(viewer, window, MenuWindow(window.top, id, window.translatePylon))
                }
                PacketType.Play.Server.WINDOW_ITEMS -> {
                    val packet = WrapperPlayServerWindowItems(event)
                    val items = packet.items
                    if (!window.accepts(packet.windowId, 0) || items.size != window.top + 36) return
                    var copy: MutableList<ItemStack>? = null
                    for (slot in 0 until window.top) {
                        val item = iconItem(items[slot], window.translatePylon) ?: continue
                        if (copy == null) copy = items.toMutableList()
                        copy[slot] = item
                    }
                    packet.items = copy ?: return
                    edited = true
                }
                PacketType.Play.Server.SET_SLOT -> {
                    val packet = WrapperPlayServerSetSlot(event)
                    if (!window.accepts(packet.windowId, packet.slot)) return
                    packet.item = iconItem(packet.item, window.translatePylon) ?: return
                    edited = true
                }
            }
        } catch (ex: RuntimeException) {
            // Keep the original frame for an unsupported component type or client version.
            if (warned.compareAndSet(false, true)) plugin.logger.warning("Menu control icons skipped $type (${ex.javaClass.simpleName})")
        } finally {
            // Merely reading a wrapper installs it on the event in PacketEvents. Preserve prior listeners.
            if (edited) event.markForReEncode(true) else event.lastUsedWrapper = previous
        }
    }

    override fun close() {
        events.unregisterListener(this)
        HandlerList.unregisterAll(this)
        windows.clear()
    }

    internal class MenuWindow(val top: Int, val id: Int = 0, val translatePylon: Boolean = false) {
        fun accepts(window: Int, slot: Int) = id > 0 && id == window && slot in 0 until top
    }

    companion object {
        private val virtualTypes = setOf(InventoryType.CHEST, InventoryType.HOPPER, InventoryType.DROPPER, InventoryType.DISPENSER)
        private val plain = PlainTextComponentSerializer.plainText()
        private val privateInventory = Regex("(?iU)объявлени|снимок|сохранённые инвентари|инвентарь игрока|личное хранилище")

        // Holders are validated on Bukkit's thread. IF is shaded under different prefixes by each add-on.
        private const val ZMENU = "fr.maxlego08.menu.api.engine.InventoryEngine"
        private val holders = setOf(
            "ru.arc.mounts.MountMenuHolder", "ru.arc.mounts.MountPackingMenu",
            "ru.ruscrafting.ranks.gui.ArcRanksInventoryHolder",
            "ru.ruscrafting.farms.paper.mine.expedition.MineFurnishingEditor\$Menu",
            ZMENU,
        )

        private fun menuHolder(type: Class<*>): String? =
            if (type.name.endsWith(".inventoryframework.gui.type.ChestGui") || type.name in holders) type.name
            else type.interfaces.firstNotNullOfOrNull(::menuHolder) ?: type.superclass?.let(::menuHolder)

        // Project button/hint grammar. A bare key name, an unrelated quotation or a command is not a hint.
        private val cue = Regex(
            """(?iU)(?:\b(?:[лпс]км|[lrm]mb|shift|шифт|ctrl|esc)\b\s+\p{L})|(?:^|[\s▶»•·│\[\]()—:︱])(?:лкм|пкм|скм|[lrm]mb|shift|шифт|ctrl|esc(?:ape)?|пробел|space|[qfe])(?:\s*(?:[—–·:+→/\-−]|\d)|\s+(?:по|на|для|или|с|в|и|без|чтобы|мышью|пустой|предметом|талоном|лопатой|рукой|зажать|удерживать)\b)|""" +
                """(?:нажм|нажати|нажим|щелк|щёлк|удерж|зажм|зажат|отпуст|клик|клавиш|кнопк|press|hold|release|click)\p{L}*\s+|(?:лев|прав|средн)\p{L}*\s+(?:кнопк|клик|щелч)|(?:left|right|middle)[ -](?:mouse[ -])?(?:click|button)"""
        )

        internal fun hint(line: Component, text: String = plain.serialize(line)): Component {
            if (text.isEmpty() || text.length > 1024 || !cue.containsMatchIn(text)) return line
            return ControlIcons.render(line)
        }

        private fun pylonName(original: ItemStack): Component? {
            val name = original.getComponent(ComponentTypes.ITEM_NAME).orElse(null) as? TranslatableComponent ?: return null
            if (!name.key().startsWith("pylon.item.")) return null
            val id = original.getComponent(ComponentTypes.CUSTOM_DATA).orElse(null)
                ?.getCompoundTagOrNull("PublicBukkitValues")?.getStringTagValueOrNull("rebar:rebar_item_key")
            return pylonName(id, name, original.hasComponent(ComponentTypes.CUSTOM_NAME))
        }

        /** Only an unrendered registry name is eligible. Preserve player names and authored fallbacks. */
        internal fun pylonName(id: String?, name: Component?, renamed: Boolean): Component? {
            if (renamed || id == null || name != Component.translatable("pylon.item.${id.substringAfter(':')}.name")) return null
            return Component.text(pylonAuctionTitle(id) ?: return null)
        }

        /** Apply both changes to a single outgoing copy. Never replace the inventory item. */
        internal fun iconItem(original: ItemStack, translatePylon: Boolean): ItemStack? {
            if (original.isEmpty || !original.hasComponentPatches()) return null
            val lines = original.getComponent(ComponentTypes.LORE).orElse(null)?.lines.orEmpty()
            if (lines.size > 128) return null
            val name = if (translatePylon) pylonName(original) else null
            if (lines.isEmpty() && name == null) return null
            // A snapshot preview can deliberately contain the exact words of a control in the original lore.
            val next = lines.map {
                val text = plain.serialize(it)
                if (text.startsWith("Исходн")) return null
                hint(it, text)
            }
            val changeLore = next != lines
            if (!changeLore && name == null) return null
            return original.copy().also {
                if (changeLore) it.setComponent(ComponentTypes.LORE, ItemLore(next))
                if (name != null) it.setComponent(ComponentTypes.ITEM_NAME, name)
            }
        }

        /** ARC can select by the original screen id, before it is replaced by a per-visit action nonce. */
        fun decorate(screen: PaperDialogScreen): PaperDialogScreen {
            if (screen.id.startsWith("furniture.forum.") || screen.id.startsWith("messages.")) return screen
            // Lands' confirmation fields, greetings, settlement and role names are free text.
            // That module marks its own authored instructions before it substitutes those fields.
            if (screen.id.startsWith("lands.") && !screen.id.startsWith("lands.guide")) return screen
            fun key(button: PaperDialogButton) = button.copy(label = hint(button.label), tooltip = hint(button.tooltip))
            return screen.copy(
                body = screen.body.map { it.copy(text = ControlIcons.body(it.text)) },
                buttons = screen.buttons.map(::key),
                exitButton = screen.exitButton?.let(::key),
            )
        }

        /** Other ARC modules use the same dynamic custom-action contract. Leave vanilla and foreign dialogs alone. */
        internal fun external(screen: Dialog): Dialog? {
            val original: CommonDialogData
            val actions: List<ActionButton>
            val footer: ActionButton?
            when (screen) {
                is MultiActionDialog -> {
                    original = screen.common
                    actions = screen.actions
                    footer = screen.exitAction
                }
                is NoticeDialog -> {
                    original = screen.common
                    actions = emptyList()
                    footer = screen.action
                }
                else -> return null
            }
            val id = (actions + listOfNotNull(footer)).firstNotNullOfOrNull { (it.action as? DynamicCustomAction)?.id } ?: return null
            if (!id.namespace.startsWith("arc") || id.namespace == "arc" || !id.key.startsWith("dialog/")) return null
            var changed = false
            fun key(button: ActionButton): ActionButton {
                val data = button.button
                val label = hint(data.label)
                val tip = data.tooltip?.let(::hint)
                if (label == data.label && tip == data.tooltip) return button
                changed = true
                return ActionButton(CommonButtonData(label, tip, data.width), button.action)
            }
            // Team descriptions are written by players.
            val body = if (id.namespace == "arcjustteams") original.body else original.body.map {
                if (it !is PlainMessageDialogBody) return@map it
                val text = ControlIcons.body(it.message.contents)
                if (text == it.message.contents) return@map it
                changed = true
                PlainMessageDialogBody(PlainMessage(text, it.message.width))
            }
            val buttons = actions.map(::key)
            val exit = footer?.let(::key)
            if (!changed) return null
            val common = CommonDialogData(original.title, original.externalTitle, original.isCanCloseWithEscape,
                original.isPause, original.afterAction, body, original.inputs)
            return if (screen is MultiActionDialog) MultiActionDialog(common, buttons, exit, screen.columns)
            else NoticeDialog(common, requireNotNull(exit))
        }
    }
}

package ru.arc.itemcatalog

import dev.lone.itemsadder.api.CustomBlock
import dev.lone.itemsadder.api.CustomStack
import dev.lone.itemsadder.api.ItemsAdder
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.NPC
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.inventory.ItemStack
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.modules.EconomyModule
import ru.arc.gui.ArcMenus
import ru.arc.integrations.contracts.contractsService
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.payments.FileItemPaymentJournal
import ru.arc.payments.ItemPaymentOutcome
import ru.arc.payments.ItemPaymentRequest
import ru.arc.payments.ItemPayments
import ru.arc.weaving.LoomType
import ru.arc.worldcontent.FurnitureDialogs
import java.nio.file.Path
import java.util.UUID

private const val MAKAR = 465
private const val MATERIALS = "furniture_orders"
private const val DESK_CLICK = "arc-origin-contract-desk-click"

/** Citizens owns the encounter. Only a live confirmation can issue a single ItemsAdder anchor. */
internal class LoomVendor(
    private val npcId: Int,
    private val materialize: (String) -> ItemStack?,
    @Suppress("DEPRECATION") // The 3.x API marks the 4.x readiness check deprecated.
    private val registered: (String) -> Boolean = { ItemsAdder.areItemsLoaded() && CustomBlock.isInRegistry(it) },
    private val identify: (ItemStack) -> String? = { CustomStack.byItemStack(it)?.namespacedID },
    private val payments: ItemPayments = ItemPayments(journalFactory = {
        FileItemPaymentJournal(ARC.instance.dataPath, Path.of("data", "weaving", "purchases"))
    }),
    private val begin: (Player) -> Unit = ArcMenus::beginDialogFlow,
    private val show: (Player, PaperDialogScreen, (() -> Unit)?, () -> Unit) -> Unit =
        { player, screen, reopen, dismiss -> ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = dismiss) },
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
) : Listener, AutoCloseable {
    private var active = true
    private val pending = mutableMapOf<UUID, NPCRightClickEvent>()

    fun start() = payments.start()

    override fun close() {
        active = false
        HandlerList.unregisterAll(this)
        tasks.close()
        try {
            pending.values.forEach(::clearMarker)
        } finally {
            pending.clear()
            payments.close()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onClick(event: NPCRightClickEvent) {
        val npc = event.npc
        val player = event.clicker
        if (!active || event.isCancelled || npc.id != npcId || !near(player, npc)) return
        val id = player.uniqueId
        pending.remove(id)?.let(::clearMarker)
        if (canSubmit(player, npc)) {
            // ArcContracts grants at LOWEST and checks this exact uncancelled click at MONITOR.
            tasks.runLater(1) {
                if (!pending.remove(id, event)) return@runLater
                clearMarker(event)
                if (!event.isCancelled && active && near(player, npc) && currentMakar(npc)) {
                    begin(player)
                    Visit(player, npc, sharedDesk = true).catalog()
                }
            } ?: return
            pending[id] = event
            npc.data().set(DESK_CLICK, event)
            event.setDelayedCancellation(true)
            return
        }
        event.isCancelled = true
        begin(player)
        Visit(player, npc, sharedDesk = false).catalog()
    }

    private fun clearMarker(event: NPCRightClickEvent) {
        val data = event.npc.data()
        if (data.get<Any>(DESK_CLICK) === event) data.remove(DESK_CLICK)
    }

    private fun currentMakar(npc: NPC) = npc.id == MAKAR && CitizensAPI.getNPCRegistry().getById(MAKAR) === npc

    private fun canSubmit(player: Player, npc: NPC): Boolean {
        if (npc.id != MAKAR) return false
        val granted = try {
            val contracts = contractsService() ?: return false
            contracts.isAvailable && contracts.canSubmit(player, MATERIALS)
        } catch (_: LinkageError) {
            // Older service implementations may not expose the submission gate.
            false
        } catch (_: IllegalStateException) {
            false
        }
        return granted && currentMakar(npc)
    }

    private fun near(player: Player, npc: NPC): Boolean {
        if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return false
        if (player.world.name != FurnitureDialogs.ORIGIN_WORLD || !npc.isSpawned) return false
        val entity = npc.entity ?: return false
        return entity.world == player.world && entity.location.distanceSquared(player.location) <= 25.0
    }

    private fun anchor(type: LoomType): ItemStack? = runCatching {
        if (!registered(type.id)) return null
        materialize(type.id)?.takeIf { !it.type.isAir && it.amount == 1 && identify(it) == type.id }
    }.getOrNull()

    private inner class Visit(val player: Player, val npc: NPC, val sharedDesk: Boolean) {
        // Core restores the parent via reopen on Back. A retired button never becomes current again.
        private var current: UUID? = null

        private fun next(): UUID = UUID.randomUUID().also { current = it }
        private fun valid(id: UUID): Boolean = active && current == id && near(player, npc)
        private fun dismiss(id: UUID) { if (current == id) current = null }

        fun catalog() {
            if (!active || !near(player, npc)) return
            val id = next()
            val balance = runCatching { EconomyModule.getEconomy()?.getBalance(player) }.getOrNull()
                ?.takeIf { it.isFinite() && it >= 0.0 }?.toLong()
            val submit: ((Player) -> Unit)? = if (sharedDesk && canSubmit(player, npc)) {
                { clicker -> materials(clicker, id) }
            } else null
            val screen = LoomShopDialogs.catalog(balance, submit) { clicker, type ->
                if (clicker === player && valid(id)) detail(type)
            }
            show(player, screen, ::catalog) { dismiss(id) }
        }

        private fun materials(clicker: Player, id: UUID) {
            if (clicker !== player || !active || current != id) return
            val nearby = near(player, npc)
            if (nearby && !canSubmit(player, npc)) return catalog()
            // Core dismisses the visit on close. Validate and retire this button before handing off.
            dismiss(id)
            ArcMenus.closeDialog(player)
            if (nearby) player.performCommand("arc contracts open $MATERIALS")
        }

        private fun detail(type: LoomType) {
            val id = next()
            val screen = LoomShopDialogs.detail(type) { clicker ->
                if (clicker === player && valid(id)) purchase(type)
            }
            show(player, screen, null) { dismiss(id) }
        }

        private fun notice(type: LoomType, message: String, success: Boolean = false) {
            val id = next()
            val color = if (success) NamedTextColor.GREEN else NamedTextColor.YELLOW
            show(player, LoomShopDialogs.notice(type, message, color), null) { dismiss(id) }
        }

        private fun purchase(type: LoomType) {
            val slot = (0..35).firstOrNull { empty(it) }
                ?: return notice(type, "Освободи одну ячейку в инвентаре.")
            val item = anchor(type) ?: return notice(type, "Этот станок временно недоступен.")
            val bytes = runCatching { item.serializeAsBytes() }.getOrNull()
                ?: return notice(type, "Этот станок временно недоступен.")
            val id = next()
            show(player, LoomShopDialogs.notice(type, "Проверяем покупку…"), null) { dismiss(id) }
            payments.submit(
                ItemPaymentRequest(
                    operationId = id,
                    playerId = player.uniqueId,
                    slot = slot,
                    originalItemBytes = "arc:empty-inventory-slot:v1".toByteArray(),
                    replacementItemBytes = bytes,
                    priceMinor = type.price * 100L,
                ),
                validate = { valid(id) && empty(slot) && anchor(type)?.isSimilar(item) == true },
                apply = {
                    check(empty(slot))
                    player.inventory.setItem(slot, item.clone())
                    check(player.inventory.getItem(slot) == item)
                },
                completion = { outcome ->
                    if (active && current == id && player.isOnline && !player.isDead) complete(type, outcome)
                },
            )
        }

        private fun empty(slot: Int) = player.inventory.getItem(slot)?.type?.isAir != false

        private fun complete(type: LoomType, outcome: ItemPaymentOutcome) = when (outcome) {
            ItemPaymentOutcome.SUCCESS -> notice(type, "Станок в инвентаре. Поставь его по центру ближнего ряда.\nНажми ПКМ по основанию. Можно с пустой рукой.", true)
            ItemPaymentOutcome.INSUFFICIENT_FUNDS -> notice(type, "Не хватает монет на этот станок.")
            ItemPaymentOutcome.CANCELLED -> notice(type, "Покупка отменена. Монеты остались у тебя.")
            ItemPaymentOutcome.OUTCOME_UNKNOWN -> notice(type, "Обратись к администрации для проверки оплаты. Не повторяй покупку.")
            ItemPaymentOutcome.BUSY_OR_DUPLICATE -> notice(type, "Предыдущая покупка ещё обрабатывается.")
            ItemPaymentOutcome.UNAVAILABLE, ItemPaymentOutcome.FAILED_UNCHARGED ->
                notice(type, "Оплата недоступна. Монеты остались у тебя.")
        }
    }
}

package ru.arc.board.signing

import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import ru.arc.board.agreements.Agreement
import ru.arc.board.agreements.AgreementActions
import ru.arc.board.agreements.AgreementDialogs
import ru.arc.board.agreements.AgreementPhase
import ru.arc.board.agreements.sheet
import ru.arc.board.signing.ParchmentLayout.Companion.INVITATION_RANGE
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.gui.ArcMenus
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

/** Main-thread, read-only copies of funded offers. The book owns the offer even after its copy disappears. */
internal class ContractInvitations(
    private val plugin: Plugin,
    private val tasks: LifecycleTaskScope,
    private val table: SigningTable,
    private val packets: Lazy<PaperPacketDisplays>,
    private val eligible: (Player) -> Boolean,
) : AutoCloseable {
    private class Copy(val agreement: Agreement, val world: World, val placement: ParchmentPlacement) {
        var display: ParchmentDisplay? = null
        var age = 0
        var checking = false
        var checkedAt = 0
        var unavailable = false
    }

    private val copies = mutableMapOf<UUID, MutableList<Copy>>()
    private var timer: ScheduledTask? = null
    private var closed = false

    fun offer(agreement: Agreement, world: World, placement: ParchmentPlacement) {
        val id = agreement.contractor.id
        if (closed || agreement.phase != AgreementPhase.OFFER || !agreement.visibleTo(id, false)) return
        val player = plugin.server.getPlayer(id) ?: return
        if (player.world != world || !player.hasPermission("arc.board")) return
        if (timer == null) timer = tasks.runTimer(STEP, STEP, ::tick) ?: return
        val pages = copies.getOrPut(id) { mutableListOf() }
        if (pages.any { it.agreement.id == agreement.id }) return
        val page = Copy(agreement, world, placement)
        pages.add(page)
        refresh(player, pages)
    }

    private fun tick() {
        for ((id, pages) in copies.toMap()) {
            val player = plugin.server.getPlayer(id)
            if (player == null || !player.hasPermission("arc.board")) {
                remove(id)
                continue
            }
            for (page in pages.toList()) {
                page.age += STEP.toInt()
                if (page.age >= ContractParchment.LIFETIME_TICKS || page.world != player.world) remove(id, page.agreement.id)
            }
            if (pages.isNotEmpty()) refresh(player, pages)
        }
    }

    /** Render only the nearest visible copy and refresh only its record. */
    private fun refresh(player: Player, pages: List<Copy>) {
        val id = player.uniqueId
        var selected: Copy? = null
        try {
            if (!eligible(player)) return hide(id)
            val eye = player.eyeLocation
            val page = pages.asSequence()
                .filter { it.placement.distanceSquared(eye) <= INVITATION_RANGE * INVITATION_RANGE }
                .sortedBy { it.placement.distanceSquared(eye) }
                .firstOrNull {
                    selected = it
                    table.visible(player, it.placement)
                }
            pages.forEach { if (it !== page) hide(it) }
            if (page == null) return
            if (!table.supported(player, page.placement)) return remove(id, page.agreement.id)
            // The buyer can withdraw on another server. Never poll Redis from the game thread.
            if (!page.checking && page.age - page.checkedAt >= 200) {
                page.checking = true
                AgreementActions.detail(player, page.agreement.id) { actual ->
                    page.checking = false
                    page.checkedAt = page.age
                    // A busy book also returns null. Hide until the next regular read without deleting the copy.
                    page.unavailable = actual == null
                    if (actual == null) hide(page)
                    else if (actual != page.agreement && copies[id]?.contains(page) == true) remove(id, page.agreement.id)
                }
            }
            if (!page.checking && !page.unavailable && page.display == null && copies[id]?.contains(page) == true) {
                val display = ParchmentDisplay(packets.value, player, ContractParchment(page.agreement.sheet()),
                    page.placement, invitation = true)
                page.display = display
                display.showInvitation()
            }
        } catch (failure: Exception) {
            remove(id, selected?.agreement?.id)
            report(failure)
        }
    }

    /** Both hands are consumed on the paper. Only a fresh main-hand click opens a reloaded card. */
    fun use(event: PlayerInteractEvent) {
        val player = event.player
        val pages = copies[player.uniqueId] ?: return
        if (!event.action.isLeftClick && !event.action.isRightClick) return
        if (!eligible(player) || !player.hasPermission("arc.board")) return
        val reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE)?.value ?: return
        val eye = player.eyeLocation
        val page = pages.firstOrNull { it.world == player.world && it.display?.valid() == true } ?: return
        val hit = page.placement.invitationHit(eye, reach) ?: return
        if (!table.sees(player, hit) || !table.valid(player, page.placement)) return
        val denied = event.clickedBlock != null &&
            (event.useInteractedBlock() == Event.Result.DENY || event.useItemInHand() == Event.Result.DENY)
        event.setUseInteractedBlock(Event.Result.DENY)
        event.setUseItemInHand(Event.Result.DENY)
        if (denied || event.hand != EquipmentSlot.HAND || ArcMenus.hasCurrentDialog(player)) return
        AgreementDialogs.openDetail(player, page.agreement.id)
    }

    fun hide(id: UUID) {
        copies[id]?.forEach(::hide)
    }

    private fun hide(page: Copy) {
        val display = page.display ?: return
        page.display = null
        try {
            display.close()
        } catch (failure: Exception) {
            report(failure)
        }
    }

    fun remove(id: UUID, agreementId: UUID? = null) {
        val pages = copies[id] ?: return
        pages.removeIf { page ->
            if (agreementId != null && page.agreement.id != agreementId) false
            else {
                hide(page)
                true
            }
        }
        if (pages.isEmpty()) copies.remove(id)
        if (copies.isEmpty()) {
            timer?.cancel()
            timer = null
        }
    }

    override fun close() {
        closed = true
        copies.keys.toList().forEach { remove(it) }
    }

    private fun report(failure: Exception) =
        plugin.logger.warning("Board invitation unavailable: ${failure.javaClass.simpleName}")

    private companion object {
        const val STEP = 10L
    }
}

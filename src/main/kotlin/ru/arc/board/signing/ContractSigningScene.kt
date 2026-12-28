package ru.arc.board.signing

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Shelf
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.core.whenCompleteSync
import ru.arc.gui.ArcMenus
import ru.arc.paper.api.ArcAfkProvider
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.ui.ControlIcons
import java.util.UUID
import java.util.concurrent.CompletionStage

/**
 * Main-thread owner of private, transient signing views. Only [open]'s confirm callback may
 * change the agreement. Removing a page never retries or attempts to undo a submitted operation.
 */
internal class ContractSigningScene(
    private val plugin: Plugin,
    private val table: SigningTable = SigningTable(),
    private val packets: Lazy<PaperPacketDisplays> = lazy { PaperPacketDisplays(plugin, "board-signing") },
) : Listener, AutoCloseable {
    private class Session(
        val player: Player,
        val sheet: SigningSheet,
        val onUnavailable: () -> Unit,
        val onCancel: () -> Unit,
        val onFinish: (Boolean) -> Unit,
        val confirm: (ParchmentPlacement) -> CompletionStage<Boolean>,
    ) {
        val token = Any()
        val world = player.world
        var display: ParchmentDisplay? = null
        var lastRightClick = 0
        var lastDropTick: Int? = null
        var submitted = false
        var lastHint: String? = null
        var lastHintAt = 0
        var elapsed = 0
        var result: Boolean? = null
        var resultTicks = 0
    }

    private val tasks = LifecycleTaskScope()
    private val sessions = mutableMapOf<UUID, Session>()
    val invitations = ContractInvitations(plugin, tasks, table, packets) { player ->
        player.uniqueId !in sessions && eligible(player)
    }
    private var ticker: ScheduledTask? = null
    private var closed = false

    fun isActive(playerId: UUID) = playerId in sessions

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    /**
     * The caller has closed the dialog. False leaves no live input. Choosing a table never submits.
     * Returning to the menu invokes onCancel. External dismissal silently invalidates all callbacks.
     * The future may complete on any thread; onFinish runs on Main after the visible result.
     */
    fun open(
        player: Player,
        sheet: SigningSheet,
        onCancel: () -> Unit = {},
        onFinish: (Boolean) -> Unit = {},
        onUnavailable: () -> Unit = onCancel,
        confirm: (ParchmentPlacement) -> CompletionStage<Boolean>,
    ): Boolean {
        if (closed) return false
        cancel(player.uniqueId)
        return try {
            if (!eligible(player)) return false
            invitations.hide(player.uniqueId)
            val session = Session(player, sheet, onUnavailable, onCancel, onFinish, confirm)
            sessions[player.uniqueId] = session
            hint(session, ContractParchment.PLACE)
            if (ticker == null) ticker = checkNotNull(tasks.runTimer(1, 1, ::tick))
            true
        } catch (failure: Exception) {
            cancel(player.uniqueId)
            report("open", failure)
            false
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun use(event: PlayerInteractEvent) {
        if (event.eventName == "VolmLibProtectionProbe") return
        val session = sessions[event.player.uniqueId] ?: return invitations.use(event)
        if (!event.action.isRightClick && !event.action.isLeftClick) return
        // Vanilla can deny the block on air clicks. An explicit item veto still applies.
        val allowed = event.useItemInHand() != Event.Result.DENY &&
            (event.clickedBlock == null || event.useInteractedBlock() != Event.Result.DENY)
        // Consume both hands. The packet-only sheet has no hitbox to protect its support in Creative.
        event.setUseInteractedBlock(Event.Result.DENY)
        event.setUseItemInHand(Event.Result.DENY)
        if (event.hand != EquipmentSlot.HAND || session.submitted) return
        val display = session.display
        if (display != null) {
            // Q can produce an extra empty-hand swing when dropping the last item.
            if (event.action == Action.LEFT_CLICK_AIR &&
                session.lastDropTick?.let { event.player.ticksLived - it in 0..1 } == true) return
            // A held use key repeats every four ticks, including after placing the sheet.
            if (event.action.isRightClick) {
                val gap = session.elapsed - session.lastRightClick
                session.lastRightClick = session.elapsed
                if (gap < RIGHT_CLICK_GAP) return
            }
            if (!allowed) return
            try {
                signAtCursor(session, display)
            } catch (failure: Exception) {
                report("click", failure)
                leave(session, unavailable = true)
            }
            return
        }
        if (!event.action.isRightClick) return
        val block = event.clickedBlock
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.blockFace != BlockFace.UP || block == null) {
            hint(session, ContractParchment.PLACE)
            return
        }
        if (!allowed) {
            hint(session, "Выберите другое место  ·  F — в меню")
            return
        }
        val player = session.player
        try {
            if (!current(session)) return cancel(player.uniqueId)
            val placement = table.find(player, block)
            if (placement == null) {
                val advice = if (block.blockData is Shelf) "Нужна полка у сплошной стены" else "Нужна ровная поверхность рядом"
                hint(session, "$advice  ·  F — в меню")
                return
            }
            val display = ParchmentDisplay(packets.value, player, ContractParchment(session.sheet), placement)
            session.display = display
            session.elapsed = 0
            session.lastRightClick = 0
            display.render(SigningPhase.READ)
            hint(session, SigningPhase.READ.instruction)
            player.playSound(display.anchor, "item.book.page_turn", .4f, .9f)
        } catch (failure: Exception) {
            report("place", failure)
            leave(session, unavailable = true)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun drop(event: PlayerDropItemEvent) {
        sessions[event.player.uniqueId]?.lastDropTick = event.player.ticksLived
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun back(event: PlayerSwapHandItemsEvent) {
        val session = sessions[event.player.uniqueId] ?: return
        val input = event.player.currentInput
        if (event.player.isSneaking || input.isSneak || input.isJump || input.isSprint) return
        event.isCancelled = true
        if (!session.submitted && current(session)) leave(session)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun entity(event: PlayerInteractEntityEvent) {
        if (event.player.uniqueId in sessions) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun entityAt(event: PlayerInteractAtEntityEvent) = entity(event)

    private fun current(session: Session) = eligible(session.player) && session.world == session.player.world &&
        !ArcMenus.hasCurrentDialog(session.player)

    private fun hint(session: Session, message: String) {
        if (session.lastHint == message && session.elapsed - session.lastHintAt in 0..24) return
        session.lastHint = message
        session.lastHintAt = session.elapsed
        session.player.sendActionBar(ControlIcons.render(Component.text(message, NamedTextColor.YELLOW)))
    }

    private fun leave(session: Session, unavailable: Boolean = false) {
        if (sessions[session.player.uniqueId] !== session) return
        cancel(session.player.uniqueId)
        if (session.submitted) return
        if (unavailable) session.onUnavailable() else session.onCancel()
    }

    private fun chooseAgain(session: Session, reason: String) {
        session.display?.close()
        session.display = null
        session.elapsed = 0
        hint(session, "$reason  ·  ПКМ — положить снова")
    }

    private fun tick() {
        for (session in sessions.values.toList()) {
            val id = session.player.uniqueId
            if (sessions[id] !== session) continue
            try {
                update(session)
            } catch (failure: Exception) {
                report("update", failure)
                leave(session, unavailable = true)
            }
        }
    }

    private fun update(session: Session) {
        val player = session.player
        val id = player.uniqueId
        if (!current(session)) return cancel(id)
        val display = session.display
        val age = ++session.elapsed
        if (display == null) {
            if (age >= ContractParchment.LIFETIME_TICKS) return leave(session, unavailable = true)
            if (age - session.lastHintAt >= 35) hint(session, ContractParchment.PLACE)
            return
        }
        val timeout = if (session.submitted) PENDING_TICKS else ContractParchment.LIFETIME_TICKS
        if (session.result == null && age >= timeout) return leave(session, unavailable = true)
        val eye = player.eyeLocation
        val placement = display.placement
        val at = display.anchor
        val accepted = session.result
        if (accepted != null) {
            val phase = if (accepted) SigningPhase.SUCCESS else SigningPhase.FAILURE
            val resultAge = session.resultTicks++
            hint(session, phase.instruction(session.sheet.otherSigned))
            display.render(phase, if (accepted) resultAge.coerceAtMost(ContractParchment.STAMP_TICK + 2) else 0)
            if (accepted && resultAge == 0) player.playSound(at, "item.book.page_turn", .4f, 1.15f)
            if (accepted && session.sheet.otherSigned && resultAge == ContractParchment.STAMP_TICK) {
                player.playSound(at, "block.smithing_table.use", .35f, .8f)
            }
            if (resultAge >= RESULT_TICKS) {
                cancel(id)
                session.onFinish(accepted)
            }
            return
        }
        if (session.submitted) {
            hint(session, SigningPhase.PENDING.instruction)
            display.render(SigningPhase.PENDING)
            return
        }

        // Reading range is wider than signing range. Never retire an in-flight signature on movement.
        if (placement.distanceSquared(eye) > READ_RANGE * READ_RANGE) return chooseAgain(session, "Вы отошли от договора")
        if (age % 5 == 0 && !table.supported(player, placement)) return chooseAgain(session, "Место больше не подходит")
        if (!display.valid()) return chooseAgain(session, "Лист не виден")
        if (!placement.closeEnough(eye)) {
            display.render(SigningPhase.READ)
            hint(session, "Подойдите к договору  ·  F — в меню")
            return
        }
        val hit = signatureHit(session, placement, eye)
        val phase = if (hit != null && !hit.blockedByRoller) SigningPhase.AIM else SigningPhase.READ
        display.render(phase)
        hint(session, phase.aimHint(hit?.blockedByRoller == true))
    }

    private fun signatureHit(session: Session, placement: ParchmentPlacement, eye: Location): ParchmentPlacement.Hit? {
        if (session.elapsed < SETTLE_TICKS) return null
        return placement.aim(eye, session.sheet.signerIsCustomer)?.takeIf { table.sees(session.player, it.point) }
    }

    /** Recheck the live ray instead of trusting the highlight from the previous tick. */
    private fun signAtCursor(session: Session, display: ParchmentDisplay) {
        if (!current(session) || !display.valid()) return
        val placement = display.placement
        val eye = session.player.eyeLocation
        if (!placement.closeEnough(eye)) return
        val hit = signatureHit(session, placement, eye) ?: return
        if (hit.blockedByRoller) return
        if (!table.valid(session.player, placement)) return chooseAgain(session, "Место больше не подходит")
        session.submitted = true
        submit(session, placement)
    }

    private fun submit(session: Session, placement: ParchmentPlacement) {
        session.elapsed = 0
        val id = session.player.uniqueId
        val view = session.token
        val epoch = tasks.token()
        try {
            session.confirm(placement).whenCompleteSync(tasks, epoch) { accepted, failure ->
                val current = sessions[id]?.takeIf { it.token === view } ?: return@whenCompleteSync
                if (failure != null) report("completion", failure)
                current.result = failure == null && accepted == true
            }
        } catch (failure: Exception) {
            report("submit", failure)
            session.result = false
        }
    }

    fun cancel(playerId: UUID) {
        val session = sessions.remove(playerId) ?: return
        if (sessions.isEmpty()) {
            ticker?.cancel()
            ticker = null
        }
        try {
            session.display?.close()
            if (session.player.isOnline) session.player.sendActionBar(Component.empty())
        } catch (failure: Exception) {
            report("cleanup", failure)
        }
    }

    private fun depart(id: UUID) {
        cancel(id)
        invitations.remove(id)
    }

    @EventHandler fun quit(event: PlayerQuitEvent) = depart(event.player.uniqueId)
    @EventHandler fun world(event: PlayerChangedWorldEvent) = depart(event.player.uniqueId)
    @EventHandler fun death(event: PlayerDeathEvent) = depart(event.entity.uniqueId)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleport(event: PlayerTeleportEvent) = cancel(event.player.uniqueId)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun inventory(event: InventoryOpenEvent) = cancel(event.player.uniqueId)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun command(event: PlayerCommandPreprocessEvent) = cancel(event.player.uniqueId)

    override fun close() {
        if (closed) return
        closed = true
        HandlerList.unregisterAll(this)
        invitations.close()
        tasks.close()
        sessions.keys.toList().forEach(::cancel)
        if (packets.isInitialized()) packets.value.closeAsync().whenComplete { _, failure ->
            if (failure != null) report("drain", failure)
        }
    }

    private fun eligible(player: Player) = player.isOnline && !player.isDead && !player.isSleeping &&
        !player.isInsideVehicle && player.gameMode != GameMode.SPECTATOR &&
        // PaperPacketDisplays pauses new spawns and updates for this same AFK provider.
        plugin.server.servicesManager.load(ArcAfkProvider::class.java)?.isAfk(player.uniqueId) != true

    private fun report(action: String, failure: Throwable) {
        plugin.logger.warning("Board signing $action failed: ${failure.javaClass.simpleName}")
    }

    private companion object {
        const val READ_RANGE = 6.0
        const val SETTLE_TICKS = 8
        // Holding use after placement repeats right clicks every four ticks.
        const val RIGHT_CLICK_GAP = 6
        const val PENDING_TICKS = 1200
        const val RESULT_TICKS = 44
    }
}

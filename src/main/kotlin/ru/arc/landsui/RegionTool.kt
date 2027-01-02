package ru.arc.landsui

import java.util.UUID
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.LandArea
import me.angeschossen.lands.api.memberholder.CMDTarget
import me.angeschossen.lands.api.player.Selection
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import ru.arc.board.BoardManager
import ru.arc.ui.ControlIcons
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import ru.arc.ARC
import ru.arc.backpacks.BackpacksModule
import ru.arc.core.LifecycleTaskScope
import ru.arc.gui.ArcMenus
import ru.arc.lands.currentLands
import ru.arc.paper.actionpanel.ActionPanelAction
import ru.arc.paper.actionpanel.ActionPanelButton
import ru.arc.paper.actionpanel.ActionPanelController
import ru.arc.paper.actionpanel.ActionPanelDepth
import ru.arc.paper.actionpanel.ActionPanelFollowSettings
import ru.arc.paper.actionpanel.ActionPanelFrame
import ru.arc.paper.actionpanel.ActionPanelInputProfile
import ru.arc.paper.actionpanel.ActionPanelLayout
import ru.arc.paper.actionpanel.ActionPanelLayouts
import ru.arc.paper.actionpanel.ActionPanelOptions
import ru.arc.paper.actionpanel.ActionPanelPlacement
import ru.arc.paper.actionpanel.ActionPanelTextStyle
import ru.arc.paper.actionpanel.ActionPanelViewMotion
import ru.arc.paper.actionpanel.PaperActionPanels
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import ru.arc.util.Logging.error

/** Personal selection preview. Lands alone performs region creation and permission enforcement. */
internal class RegionTool(private val settings: LandsUiSettings, private val gateway: LandsUiGateway) : Listener, AutoCloseable {
    private val lands = LandsIntegration.of(ARC.instance)
    private val tasks = LifecycleTaskScope()
    private val mini = MiniMessage.miniMessage()
    private val sessions = mutableMapOf<UUID, Session>()
    private var tick = 0L
    private val failedViewers = mutableSetOf<UUID>()
    private val displays = PaperPacketDisplays(ARC.instance, "lands-region-tool")
    private class Session(val world: UUID, val landId: String, val preview: RegionToolPreview) {
        var selection = RegionSelection()
        var revision = 0
        var submitting = false
        var clickTick = -1L
        var existing = emptyList<RegionLine>()
        var checkedBox: RegionBox? = null
        var placement = RegionPlacement.READY
        var heading: Component = Component.empty()
        var suppressed = false
        fun box() = selection.box()
        fun reset() { selection = RegionSelection(); revision++ }
    }

    private enum class Control(val key: String) {
        CREATE("region-create-button"), LIST("region-list-button"), RESET("region-reset-button")
    }
    private data class Context(val session: Session, val revision: Int)
    private val controls = Control.entries.associateWith { ActionPanelAction(it, text(it.key)) }
    private val panels = PaperActionPanels(ARC.instance, displays, object : ActionPanelController<Context, Control>() {
        override fun frame(player: Player): ActionPanelFrame<Context, Control>? {
            val session = sessions[player.uniqueId] ?: return null
            if (!holding(player) || session.world != player.world.uid) return null
            val actions = buildList {
                if (!session.submitting) {
                    add(controls.getValue(if (session.box() != null && session.placement == RegionPlacement.READY) Control.CREATE else Control.LIST))
                    if (session.selection.anchor != null) add(controls.getValue(Control.RESET))
                }
            }
            val layout = ActionPanelLayouts.twoColumn(actions, session.heading)
            // Keep Builder's target size, with a fitted label for the longer Russian action.
            val buttons = layout.buttons.map { button ->
                if (button.action != Control.CREATE) button else
                    ActionPanelButton(button.action, button.rect, button.text, ActionPanelTextStyle.button(.65f, 1.5f, .23f))
            }
            return ActionPanelFrame(Context(session, session.revision),
                ActionPanelPlacement.FollowView(session.world,
                    ActionPanelFollowSettings(2.4, 0.0, .35, 1.25, .03), ActionPanelViewMotion.AIM_STABLE),
                ActionPanelLayout(buttons, layout.labels), !session.submitting,
                ActionPanelOptions(ActionPanelInputProfile.ENTITY_BOTH, 4.0, true, false, ActionPanelDepth.VIEW_OVERLAY), null)
        }

        override fun activate(player: Player, context: Context, action: Control) {
            val session = current(player, context) ?: return
            val land = selected(player)?.takeIf { it.ulid.toString() == session.landId } ?: return
            session.clickTick = tick
            when (action) {
                Control.RESET -> {
                    session.reset()
                    player.sendActionBar(text("region-reset"))
                    update(player)
                }
                Control.LIST -> {
                    ArcMenus.beginDialogFlow(player)
                    openRegions(player, session.landId)
                }
                Control.CREATE -> {
                    val box = session.box() ?: return
                    if (!confirmPlacement(land, player, box)) return
                    ArcMenus.beginDialogFlow(player)
                    openCreate(player, session, land, box)
                }
            }
        }

        override fun guideSuppressionChanged(playerId: UUID, context: Context, suppressed: Boolean) {
            context.session.suppressed = suppressed
        }
    })

    private fun holding(player: Player) = player.isOnline && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR &&
        RegionToolItem.matches(player.inventory.itemInMainHand)

    private fun current(player: Player, context: Context): Session? = sessions[player.uniqueId]?.takeIf {
        it === context.session && it.revision == context.revision && !it.submitting &&
            holding(player) && it.world == player.world.uid
    }

    fun start() {
        Bukkit.getPluginManager().registerEvents(this, ARC.instance)
        tasks.runTimer(1, 1) {
            tick++
            Bukkit.getOnlinePlayers().forEach { player ->
                try {
                    if (player.uniqueId in failedViewers) return@forEach
                    if (player.uniqueId in sessions || tick % 5 == 0L) update(player)
                } catch (failure: Exception) {
                    clear(player)
                    failedViewers += player.uniqueId
                    error("Region tool preview failed for {}; disabled until reconnect", player.name, failure)
                }
            }
        }
    }

    fun give(player: Player, landId: String) {
        val inventory = player.inventory
        val existing = (0..35).firstOrNull { RegionToolItem.matches(inventory.getItem(it)) }
        val slot = existing ?: inventory.firstEmpty().takeIf { it in 0..35 }
        if (slot == null) return player.sendMessage(text("region-inventory-full"))
        if (selected(player)?.ulid?.toString() != landId) {
            if (!player.hasPermission("lands.command.edit")) return player.sendMessage(text("region-no-permission"))
            if (!gateway.select(player, landId)) return player.sendMessage(text("land-gone"))
        }
        if (existing == null) inventory.setItem(slot, RegionToolItem.create(settings))
        // Equip without discarding the previous held item.
        val held = inventory.heldItemSlot
        if (slot != held) {
            val previous = inventory.getItem(held)
            inventory.setItem(held, inventory.getItem(slot))
            inventory.setItem(slot, previous)
        }
        clear(player)
        update(player)
        player.sendMessage(text("region-equipped"))
    }

    private fun selected(player: Player): Land? {
        val lp = lands.getLandPlayer(player.uniqueId) ?: return null
        val land = lp.getEditLand(false)?.takeIf { it.exists() } ?: return null
        return land.takeIf { it.isTrusted(player.uniqueId) && lp.currentLands().any { member -> member.ulid == land.ulid } }
    }

    private fun update(player: Player) {
        if (!holding(player)) { clear(player); return }
        val land = selected(player)
        if (land == null || lands.getWorld(player.world) == null) {
            clear(player)
            if (tick % 20 == 0L) player.sendActionBar(text("region-select-land"))
            return
        }
        val id = land.ulid.toString()
        val session = sessions[player.uniqueId]?.takeIf { it.world == player.world.uid && it.landId == id } ?: run {
            clear(player)
            Session(player.world.uid, id, RegionToolPreview(displays)).also { sessions[player.uniqueId] = it }
        }
        val target = if (session.submitting || panels.target(player) != null) null else regionToolTarget(player)
        val targetValid = target == null || owns(land, player, target.point)
        val preview = session.selection.preview(target)
            ?: (session.selection.anchor ?: target)?.point?.let { RegionBox.between(it, it) }
        if (preview != session.checkedBox || tick % 10 == 0L) {
            session.checkedBox = preview
            session.placement = preview?.let { placement(land, player, it) } ?: RegionPlacement.READY
        }
        if (tick % 10 == 0L) {
            val viewer = RegionPoint(player.location.blockX, player.location.blockZ)
            session.existing = occupiedBoxes(land, player)
                .flatMap { regionToolLines(it, viewer).asSequence() }.take(64).toList()
        }
        if (session.selection.anchor == null && tick % 20L == 0L) {
            val location = target?.let {
                Location(player.world, it.point.x.toDouble(), it.y.toDouble(), it.point.z.toDouble())
            } ?: player.location
            land.getArea(location)?.takeUnless { it.isDefault }?.let {
                player.sendActionBar(text("region-current", "area" to short(it.name)))
            }
        }
        val key = when {
            session.submitting -> "region-working"
            session.placement == RegionPlacement.OUTSIDE -> "region-outside-panel"
            session.placement == RegionPlacement.OVERLAP -> "region-overlap-panel"
            session.box() != null -> "region-ready"
            session.selection.first != null -> "region-second"
            else -> "region-first"
        }
        val heading = text(key, "width" to (preview?.width ?: 0).toString(), "depth" to (preview?.depth ?: 0).toString())
        session.heading = if (key == "region-first" || key == "region-second") ControlIcons.render(heading) else heading
        panels.refresh(player)
        val valid = session.placement == RegionPlacement.READY
        session.preview.show(player, session.selection, target, valid, targetValid && (session.box() != null || valid),
            session.suppressed, session.existing)
    }

    private fun owns(land: Land, player: Player, point: RegionPoint) =
        lands.getLandByUnloadedChunk(player.world, point.x shr 4, point.z shr 4)?.ulid == land.ulid

    // Only rendering has a 64-line budget. The whole proposed column must be free at every height.
    private fun occupiedBoxes(land: Land, player: Player): Sequence<RegionBox> =
        land.allAreas.asSequence().filterIsInstance<LandArea>()
            .filter { !it.isDefault && it.isSetup && it.world?.uid == player.world.uid }
            .mapNotNull { area -> area.boundingBox?.let { box -> RegionBox(box.min.x, box.min.z, box.max.x, box.max.z) } }

    private fun placement(land: Land, player: Player, box: RegionBox): RegionPlacement =
        box.placement(land.chunksAmount, occupiedBoxes(land, player)) { x, z ->
            lands.getLandByUnloadedChunk(player.world, x, z)?.ulid == land.ulid
        }

    private fun confirmPlacement(land: Land, player: Player, box: RegionBox): Boolean {
        when (placement(land, player, box)) {
            RegionPlacement.READY -> return true
            RegionPlacement.OUTSIDE -> player.sendMessage(text("region-outside", "land" to land.name))
            RegionPlacement.OVERLAP -> player.sendMessage(text("region-overlap"))
        }
        return false
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun protect(event: BlockBreakEvent) {
        if (RegionToolItem.matches(event.player.inventory.itemInMainHand)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun interact(event: PlayerInteractEvent) {
        if (BoardManager.isSigning(event.player.uniqueId)) return
        if (BackpacksModule.isStorageOpen(event.player)) return
        val player = event.player
        if (event.action == Action.PHYSICAL || !RegionToolItem.matches(player.inventory.itemInMainHand)) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND || !holding(player) || player.uniqueId in failedViewers) return
        if (panels.intercept(player)) return
        val land = selected(player) ?: return player.sendMessage(text("region-select-land"))
        if (sessions[player.uniqueId] == null) update(player)
        val session = sessions[player.uniqueId] ?: return
        if (session.clickTick == tick || session.submitting || session.world != player.world.uid ||
            session.landId != land.ulid.toString()) return
        val target = regionToolTarget(player) ?: return
        if (!owns(land, player, target.point)) {
            player.sendActionBar(text("region-outside", "land" to short(land.name)))
            return
        }
        if (!canCreate(player, land)) return player.sendMessage(text("region-no-permission"))
        val left = event.action == Action.LEFT_CLICK_AIR || event.action == Action.LEFT_CLICK_BLOCK
        session.clickTick = tick
        session.selection = session.selection.place(target, left)
        session.revision++
        session.checkedBox = null
        update(player)
        if (session.box() != null && session.placement == RegionPlacement.OVERLAP) {
            player.sendActionBar(text("region-overlap"))
        }
    }

    private fun canCreate(player: Player, land: Land): Boolean {
        val lp = lands.getLandPlayer(player.uniqueId) ?: return false
        return player.hasPermission("lands.command.area.assign") && player.hasPermission("lands.command.area.create") &&
            land.defaultArea.hasRoleFlag(lp, Flags.AREA_ASSIGN, null, false)
    }

    private fun openCreate(player: Player, session: Session, land: Land, box: RegionBox) {
        val revision = session.revision
        val input = PaperDialogInputId.of("region_name")
        show(player, PaperDialogScreen(
            id = "lands.region-create",
            title = text("region-create-title"),
            body = listOf(PaperDialogBody(text("region-create-body", "land" to land.name,
                "width" to box.width.toString(), "depth" to box.depth.toString()), width = 420)),
            inputs = listOf(PaperDialogTextInput(input, text("region-name-input"), maxLength = 24)),
            buttons = listOf(PaperDialogButton(
                id = PaperDialogActionId.of("create_region"), label = text("region-confirm"), width = 220,
                closeDialogBeforeAction = true,
                onClick = { context ->
                    if (current(player, Context(session, revision)) == null || session.box() != box) {
                        player.sendMessage(text("region-stale"))
                        return@PaperDialogButton
                    }
                    val name = runCatching { regionToolName(context.text(input).orEmpty()) }.getOrNull()
                    if (name == null) {
                        player.sendMessage(text("region-invalid-name"))
                        openCreate(player, session, land, box)
                    } else create(player, session, revision, name, box)
                },
            )),
            exitButton = action("cancel_region", "close-label") {}, columns = 1,
        ))
    }

    private fun create(player: Player, session: Session, revision: Int, name: String, box: RegionBox) {
        val land = selected(player)
        if (current(player, Context(session, revision)) == null || session.box() != box ||
            session.world != player.world.uid || land == null || land.ulid.toString() != session.landId ||
            gateway.commandContext(player, null)?.landId != session.landId) {
            player.sendMessage(text("region-stale")); return
        }
        if (!confirmPlacement(land, player, box)) return
        // Native assign can also move an existing area. Reject every spelling of its command token.
        if (land.getArea(name) != null || land.allAreas.filterIsInstance<LandArea>().any { area ->
                area.name.filterNot(Char::isWhitespace).equals(name, ignoreCase = true) ||
                    CMDTarget.parseCMDName(area.name).equals(name, ignoreCase = true)
            }) return player.sendMessage(text("region-name-used"))
        if (!canCreate(player, land)) return player.sendMessage(text("region-no-permission"))
        val lp = lands.getLandPlayer(player.uniqueId) ?: return
        // Lands keeps exactly one mutable selection. Never borrow or overwrite another tool's session.
        if (lp.selection != null) return player.sendMessage(text("region-selection-busy"))
        val selection = Selection.of(lp, false, false, false)
        val first = Location(player.world, box.minX.toDouble(), player.world.minHeight.toDouble(), box.minZ.toDouble())
        val second = Location(player.world, box.maxX.toDouble(), (player.world.maxHeight - 1).toDouble(), box.maxZ.toDouble())
        session.submitting = true
        try {
            selection.setPos1(first.clone())
            selection.setPos2(second.clone())
            if (lp.selection !== selection || !selection.isComplete ||
                !player.performCommand("lands area $name assign")) {
                session.submitting = false
                return player.sendMessage(text("region-native-failed"))
            }
            verifyCreated(player, session, land, name, box, 0)
        } catch (failure: Exception) {
            session.submitting = false
            throw failure
        } finally {
            // Lands 8.9.6 snapshots the bounding box during dispatch, before its asynchronous write.
            // Never keep a cleanup callback around while the player can edit another selection.
            if (lp.selection === selection && (!selection.isComplete ||
                    (selection.pos1?.toLocation() == first && selection.pos2?.toLocation() == second))) {
                selection.disable()
            }
        }
    }

    private fun verifyCreated(player: Player, session: Session, land: Land, name: String, box: RegionBox, attempt: Int) {
        tasks.runLater(5) {
            if (!session.submitting) return@runLater
            val area = land.getArea(name) as? LandArea
            val bounds = area?.takeIf { it.isSetup && it.world?.uid == session.world }?.boundingBox
            val created = bounds != null && bounds.min.x == box.minX && bounds.min.z == box.minZ &&
                bounds.max.x == box.maxX && bounds.max.z == box.maxZ
            if (created || attempt >= 39) {
                session.submitting = false
                if (created) {
                    session.reset()
                    if (player.isOnline) player.sendMessage(text("region-created", "area" to name, "land" to land.name))
                    if (player.isOnline && sessions[player.uniqueId] === session) update(player)
                } else {
                    // The native command has no completion API. Require a fresh selection after an unknown outcome.
                    session.reset()
                    if (player.isOnline) player.sendMessage(text("region-native-pending"))
                }
            } else verifyCreated(player, session, land, name, box, attempt + 1)
        }
    }

    private fun openRegions(player: Player, landId: String, page: Int = 0) {
        val land = selected(player)?.takeIf { it.ulid.toString() == landId } ?: return
        val areas = land.allAreas.filterIsInstance<LandArea>().filter { !it.isDefault }.sortedBy { it.name }
        val buttons = areas.drop(page * 8).take(8).mapIndexed { index, area ->
            PaperDialogButton(PaperDialogActionId.of("region_$index"), text("region-entry", "area" to area.name),
                width = 220, closeDialogBeforeAction = false,
                onClick = { LandsUiModule.openArea(player, landId, area.ulid.toString()) })
        }.toMutableList()
        if (page > 0) buttons += action("previous_regions", "region-previous", close = false) { openRegions(player, landId, page - 1) }
        if (areas.size > (page + 1) * 8) buttons += action("next_regions", "region-next", close = false) { openRegions(player, landId, page + 1) }
        show(player, PaperDialogScreen(id = "lands.regions", title = text("region-list-title", "land" to land.name),
            body = listOf(PaperDialogBody(text(if (areas.isEmpty()) "region-list-empty" else "region-list-body"))),
            buttons = buttons, exitButton = action("region_close", "close-label") {}, columns = 2))
    }

    private fun text(key: String, vararg values: Pair<String, String>): Component =
        mini.deserialize(settings.text(key), *values.map { Placeholder.component(it.first, Component.text(it.second)) }.toTypedArray())
            .decoration(TextDecoration.ITALIC, false)
    private fun short(name: String) = if (name.length > 24) name.take(23) + "…" else name
    private fun action(id: String, key: String, close: Boolean = true, run: () -> Unit) = PaperDialogButton(PaperDialogActionId.of(id), text(key), width = 220,
        closeDialogBeforeAction = close, onClick = { run() })
    private fun show(player: Player, screen: PaperDialogScreen) = ArcMenus.openDialog(player, screen,
        closeButton = action("close", "close-label") {})
    private fun clear(player: Player) {
        val session = sessions.remove(player.uniqueId) ?: return
        panels.clear(player.uniqueId)
        session.preview.close()
        session.submitting = false
    }
    @EventHandler fun quit(event: PlayerQuitEvent) { clear(event.player); failedViewers.remove(event.player.uniqueId) }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun held(event: PlayerItemHeldEvent) { clear(event.player) }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleported(event: PlayerTeleportEvent) {
        val player = event.player
        if (player.uniqueId !in sessions) return
        clear(player)
        tasks.runLater(1L) { if (player.isOnline) update(player) }
    }
    @EventHandler fun world(event: PlayerChangedWorldEvent) = clear(event.player)
    @EventHandler fun death(event: PlayerDeathEvent) = clear(event.entity)
    override fun close() {
        tasks.close()
        HandlerList.unregisterAll(this)
        panels.close()
        sessions.values.forEach { it.preview.close() }
        sessions.clear()
        displays.close()
        failedViewers.clear()
    }
}

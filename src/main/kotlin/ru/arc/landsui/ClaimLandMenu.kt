package ru.arc.landsui

import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import ru.arc.paper.actionpanel.ActionPanelAction
import ru.arc.paper.actionpanel.ActionPanelAnchor
import ru.arc.paper.actionpanel.ActionPanelButton
import ru.arc.paper.actionpanel.ActionPanelController
import ru.arc.paper.actionpanel.ActionPanelDepth
import ru.arc.paper.actionpanel.ActionPanelFollowSettings
import ru.arc.paper.actionpanel.ActionPanelFrame
import ru.arc.paper.actionpanel.ActionPanelGeometry
import ru.arc.paper.actionpanel.ActionPanelInputProfile
import ru.arc.paper.actionpanel.ActionPanelLabel
import ru.arc.paper.actionpanel.ActionPanelLayout
import ru.arc.paper.actionpanel.ActionPanelLayouts
import ru.arc.paper.actionpanel.ActionPanelOptions
import ru.arc.paper.actionpanel.ActionPanelPlacement
import ru.arc.paper.actionpanel.ActionPanelPlane
import ru.arc.paper.actionpanel.ActionPanelPoint
import ru.arc.paper.actionpanel.ActionPanelRect
import ru.arc.paper.actionpanel.ActionPanelTextStyle
import ru.arc.paper.actionpanel.PaperActionPanels
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialSpace
import java.util.UUID
import kotlin.math.abs

private const val COST_ROW_HEIGHT = 0.24
private const val COST_ROW_GAP = 0.04
private const val REACH = 4.0
private const val AIM_YAW = 40f
private const val MAX_YAW_STEP = 12f
private const val MOVE_TOLERANCE = 0.03

/** Lands owns eligibility and gestures; Core owns the six-action viewer-private world panel. */
internal class ClaimLandMenu(
    plugin: Plugin,
    private val title: (String) -> Component,
    private val labels: Map<LandsUiPanelAction, Component>,
    private val displays: PaperPacketDisplays = PaperPacketDisplays(plugin, "claim-land-menu"),
) : AutoCloseable {
    private class View(
        val landId: String,
        val layout: ActionPanelLayout<LandsUiPanelAction>,
        val body: ActionPanelPoint,
        val eyeHeight: Double,
        val yaw: Float,
        val turnSpeed: Float,
        val lift: Double,
        val placement: ActionPanelPlacement.FollowTarget,
        val bounds: BoundingBox,
    ) {
        // Test the plane translated by this step before rotating it. The previous world-space
        // target is already below the player's ray when walking up stairs. Only Core routes clicks.
        fun holdsAim(eye: Location, nextBody: ActionPanelPoint): Boolean {
            val origin = ActionPanelPoint(eye.x + (body.x - nextBody.x), eye.y + (body.y - nextBody.y),
                eye.z + (body.z - nextBody.z))
            val direction = eye.direction
            val anchor = ActionPanelAnchor(placement.target, yaw + 180f)
            val planes = layout.buttons.map { button ->
                ActionPanelPlane(button.action, ActionPanelGeometry.localToWorld(anchor, button.rect.center),
                    anchor.yaw, button.rect.width, button.rect.height, button.enabled)
            }
            return ActionPanelGeometry.nearestTarget(origin, ActionPanelPoint(direction.x, direction.y, direction.z),
                planes, REACH, null) != null
        }
    }

    private val space = PaperSpatialSpace()
    private val views = mutableMapOf<UUID, View>()
    private var closed = false

    init {
        require(labels.keys == LandsUiPanelAction.entries.toSet()) {
            "Claim land menu needs a localized label for each Lands action"
        }
    }

    private val panels = PaperActionPanels(plugin, displays, object : ActionPanelController<String, LandsUiPanelAction>() {
        override fun frame(player: Player): ActionPanelFrame<String, LandsUiPanelAction>? {
            val view = views[player.uniqueId]?.takeIf { it.placement.worldId == player.world.uid } ?: return null
            // The overlay can draw through terrain, but packet displays in unsent chunks are invisible.
            if (!space.known(player.world, view.bounds, player)) return null
            return ActionPanelFrame(
                view.landId, view.placement, view.layout, true,
                ActionPanelOptions(ActionPanelInputProfile.EXTERNAL_RAY, REACH, true, true, ActionPanelDepth.VIEW_OVERLAY), null,
            )
        }

        // ClaimBlockTool rechecks the native held item, current land and trust before opening an action.
        // It also owns main/off-hand and arm-swing deduplication. This profile creates no native targets.
        override fun activate(player: Player, context: String, action: LandsUiPanelAction) = Unit
    })

    fun show(player: Player, landId: String, landName: String, expansionCost: Component? = null) {
        check(!closed) { "Claim land menu is closed" }
        if (views[player.uniqueId]?.placement?.worldId?.let { it != player.world.uid } == true) hide(player.uniqueId)
        val previous = views[player.uniqueId]?.takeIf { contains(player.uniqueId) }
        val layout = claimLandMenuLayout(title(landName), labels, expansionCost)
        views[player.uniqueId] = follow(player, landId, layout, previous)
        panels.refresh(player)
    }

    // Sample motion once per tool tick. Core also asks for a frame when resolving a gesture.
    // FollowView only tracks yaw, and changing its height recaptures the yaw of an aimed button.
    // A moving FollowTarget keeps the same six hit planes and Core's two-tick interpolation.
    private fun follow(player: Player, landId: String, layout: ActionPanelLayout<LandsUiPanelAction>, old: View?): View {
        val eye = player.eyeLocation
        val body = player.location.let { ActionPanelPoint(it.x, it.y, it.z) }
        val at = old?.body?.takeIf { ActionPanelGeometry.distance(body, it) <= MOVE_TOLERANCE } ?: body
        val delta = Location.normalizeYaw(eye.yaw - (old?.yaw ?: eye.yaw))
        // The first step follows only the excess outside the aim cone. A slow pan of one
        // degree beyond the edge must not kick the panel twelve degrees across the screen.
        val previousSpeed = old?.turnSpeed ?: 0f
        val speed = maxOf(abs(delta) - AIM_YAW, if (previousSpeed > 0f) previousSpeed + 2f else 0f)
            .coerceAtMost(MAX_YAW_STEP)
        // The lowest row ends 12.1 degrees below the horizon. Leave aim room and keep the
        // whole grid above a standing player's flat-ground ray even at five blocks of reach.
        val desiredLift = (-(eye.pitch - eye.pitch.coerceIn(-14f, 14f)) * 0.02).coerceIn(-0.28, 0.60)
        val aimed = old != null && (speed > 0f || desiredLift != old.lift) && old.holdsAim(eye, at)
        val yaw = when {
            old == null -> eye.yaw
            speed > 0f && !aimed -> old.yaw + delta.coerceIn(-speed, speed)
            else -> old.yaw
        }
        val lift = when {
            old == null -> desiredLift
            aimed -> old.lift
            else -> desiredLift.coerceIn(old.lift - 0.10, old.lift + 0.10)
        }
        val turnSpeed = if (!aimed && abs(delta) > speed) speed else 0f
        if (old != null && yaw == old.yaw && lift == old.lift && at == old.body) {
            return View(landId, layout, old.body, old.eyeHeight, yaw, turnSpeed, lift, old.placement, old.bounds)
        }
        // Core captures the opening eye offset. Reserve standing height even if the player
        // opened crouched, so releasing Shift cannot put the bottom row over a ground click.
        val eyeHeight = old?.eyeHeight ?: (eye.y - body.y)
        val height = lift - (COST_ROW_HEIGHT + COST_ROW_GAP) / 2.0 + (player.getEyeHeight(true) - eyeHeight).coerceAtLeast(0.0)
        val settings = ActionPanelFollowSettings(2.4, 0.0, height, 0.0, MOVE_TOLERANCE)
        val rects = layout.buttons.map { it.rect } + layout.labels.map { it.rect }
        val anchor = ActionPanelGeometry.followingAnchor(ActionPanelPoint(body.x, body.y + eyeHeight, body.z), yaw + 180f,
            rects, settings.distance, settings.sideOffset, height)
        val bounds = ActionPanelGeometry.bounds(ActionPanelGeometry.volume(anchor, rects, 0.0))
        return View(landId, layout, body, eyeHeight, yaw, turnSpeed, lift,
            ActionPanelPlacement.FollowTarget(player.world.uid, anchor.point, settings),
            BoundingBox(bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ))
    }

    fun hide(playerId: UUID) {
        views.remove(playerId)
        panels.clear(playerId)
    }

    fun contains(playerId: UUID): Boolean = panels.contains(playerId)

    internal val activeCount get() = views.keys.count(panels::contains)

    fun isLookingAt(player: Player): Boolean =
        views[player.uniqueId]?.placement?.worldId == player.world.uid && panels.isLookingAt(player.uniqueId)

    /** Resolve the current camera ray without taking over the claim tool's native gesture routing. */
    fun target(player: Player): LandsUiPanelAction? = panels.target(player)?.action

    fun landId(playerId: UUID): String? = views[playerId]?.landId?.takeIf { contains(playerId) }

    override fun close() {
        if (closed) return
        closed = true
        views.clear()
        panels.close()
        displays.close()
    }
}

/** Retains the existing Lands card footprint, line widths and two-tick transform interpolation. */
internal fun claimLandMenuLayout(
    heading: Component,
    labels: Map<LandsUiPanelAction, Component>,
    expansionCost: Component? = null,
): ActionPanelLayout<LandsUiPanelAction> {
    val grid = ActionPanelLayouts.twoColumn(
        LandsUiPanelAction.entries.map { ActionPanelAction(it, labels.getValue(it)) }, heading,
    )
    fun style(source: ActionPanelTextStyle) = ActionPanelTextStyle(
        source.scale, source.lineWidth, source.displayWidth, source.displayHeight, 0.025, -1, 2,
    )
    val bottom = grid.buttons.minOf { button -> button.rect.center.y - button.rect.height / 2.0 }
    return ActionPanelLayout(
        grid.buttons.map { ActionPanelButton(it.action, it.rect, it.text, style(it.style), it.visible, it.enabled) },
        grid.labels.map { ActionPanelLabel(it.key, it.rect, it.text, style(it.style), true) } +
            ActionPanelLabel("expansion-cost",
                ActionPanelRect(ActionPanelPoint(0.0, bottom - COST_ROW_GAP - COST_ROW_HEIGHT / 2.0, 0.0), 3.0, COST_ROW_HEIGHT),
                expansionCost ?: Component.empty(), style(ActionPanelTextStyle.status()), true),
    )
}

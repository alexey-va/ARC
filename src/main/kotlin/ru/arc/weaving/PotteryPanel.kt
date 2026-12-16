package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import ru.arc.paper.actionpanel.ActionPanelButton
import ru.arc.paper.actionpanel.ActionPanelFrame
import ru.arc.paper.actionpanel.ActionPanelInputProfile
import ru.arc.paper.actionpanel.ActionPanelLabel
import ru.arc.paper.actionpanel.ActionPanelLayout
import ru.arc.paper.actionpanel.ActionPanelOptions
import ru.arc.paper.actionpanel.ActionPanelPlacement
import ru.arc.paper.actionpanel.ActionPanelPoint
import ru.arc.paper.actionpanel.ActionPanelRect
import ru.arc.paper.actionpanel.ActionPanelTextStyle
import ru.arc.weaving.PotteryButton.*
import ru.arc.weaving.PotterySession.Page

private const val PANEL_X = 1.52
private const val PANEL_Y = 2.08
private const val PANEL_Z = .55

/** Local +X is right when looking at the bench, +Z points from the wheel towards the player. */
internal fun Location.potteryPoint(face: BlockFace, x: Double, y: Double, z: Double) =
    clone().add(x * face.modZ + z * face.modX, y, z * face.modZ - x * face.modX).apply {
        direction = face.direction
    }

/** Builder's native hover and click geometry, in one fixed column clear of the clay. */
internal fun PotterySession.panel(
    at: Location, facing: BlockFace, cost: String, context: Any = Any(),
): ActionPanelFrame<Any, PotteryButton> = ActionPanelFrame(
    context, ActionPanelPlacement.Fixed(at.potteryPoint(facing, PANEL_X, PANEL_Y, PANEL_Z)),
    panelLayout(cost), true, ActionPanelOptions(ActionPanelInputProfile.ENTITY_BOTH, 4.0, false, true), null,
)

internal fun PotterySession.panelLayout(cost: String): ActionPanelLayout<PotteryButton> {
    val controls = page.controls
    val accent = TextColor.color(0xFFDC87)
    fun row(y: Double) = ActionPanelRect(ActionPanelPoint(0.0, y, 0.0), 1.5, .23)
    fun style(scale: Float) = ActionPanelTextStyle.button(scale, 1.50f, .23f)
    val buttons = controls.mapIndexed { index, button ->
        val y = if (page == Page.CLAY) -.52 else ((controls.size - 1) * .5 - index) * .26
        val field = button.field
        val label = when {
            field != null -> Component.text(button.label + " · ", TextColor.color(0xDBE9EE))
                .append(Component.text(design.value(field), TextColor.color(0x97F0CE)))
            button == START || button == KILN || button == FIRE -> Component.text(button.label, accent)
            else -> Component.text(button.label, TextColor.color(0xF5FAFF))
        }
        ActionPanelButton(button, row(y), label, style(if (field != null) .58f else .80f))
    }
    val labels = when (page) {
        Page.DESIGN, Page.READY, Page.CONFIRM -> listOf(ActionPanelLabel("cost",
            row((controls.size + 1) * .13), Component.text(cost, accent), style(.65f)))
        else -> emptyList()
    }
    return ActionPanelLayout(buttons, labels)
}

/** Guide a free step at the edge of its button, away from the words. Spending stays a deliberate choice. */
internal fun ActionPanelLayout<PotteryButton>.guidePoint(at: Location, facing: BlockFace): Location? {
    val first = buttons.firstOrNull { it.action == START || it.action == KILN } ?: return null
    return at.potteryPoint(facing, PANEL_X - .61, PANEL_Y + first.rect.center.y - .08, PANEL_Z + .032)
}

/** A single framed tablet keeps short and long hover labels on the same visible button faces. */
internal fun ExhibitFrame.potteryTablet(layout: ActionPanelLayout<PotteryButton>) {
    val bottom = layout.buttons.last().rect.center.y - .15
    val top = (layout.labels.firstOrNull()?.rect ?: layout.buttons.first().rect).center.y + .15
    box("tablet", Material.STRIPPED_DARK_OAK_WOOD, PANEL_X, PANEL_Y + (bottom + top) / 2, PANEL_Z - .09,
        1.59, top - bottom, .072)
    for (button in layout.buttons) {
        val primary = button.action == START || button.action == KILN || button.action == FIRE
        val key = "tablet-" + button.action.name
        if (primary) focus = key
        box(key, if (primary) Material.DARK_PRISMARINE else Material.POLISHED_BLACKSTONE,
            PANEL_X, PANEL_Y + button.rect.center.y, PANEL_Z - .035, button.rect.width, button.rect.height, .049)
    }
}

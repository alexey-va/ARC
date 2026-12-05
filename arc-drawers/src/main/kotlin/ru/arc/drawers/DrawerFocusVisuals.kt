package ru.arc.drawers

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Display
import org.bukkit.entity.TextDisplay
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.util.UUID

/** One private scene per player currently aiming at a compartment. All calls are on the Paper thread. */
internal class DrawerFocusVisuals(private val displays: PaperPacketDisplays) {
    private class View(val scene: PacketDisplayScene<String>, var shown: DrawerFocus? = null)
    private val views = mutableMapOf<UUID, View>()

    fun show(viewer: UUID, block: Block, front: BlockFace, layout: DrawerLayout, slot: Int, showGuide: Boolean) {
        val view = views.getOrPut(viewer) { View(PacketDisplayScene(displays)) }
        val focus = DrawerFocus(block, front, layout, slot, showGuide)
        if (view.shown == focus) return
        // A failed scene update resets its handles, so the next observation must be allowed to retry.
        view.shown = null
        view.scene.apply(focus.frame(viewer))
        view.shown = focus
    }

    fun clear(viewer: UUID) {
        views.remove(viewer)?.scene?.close()
    }
}

internal data class DrawerFocus(
    val block: Block, val front: BlockFace, val layout: DrawerLayout, val slot: Int, val showGuide: Boolean,
) {
    fun frame(viewer: UUID): SceneFrame<String> {
        val anchor = Location(block.world, block.x + 0.5, block.y.toDouble(), block.z + 0.5).apply {
            direction = front.direction
        }
        // The rim and the central rails leave openings of 28/32 or 13.5/32 blocks.
        val width = (if (layout == DrawerLayout.FOUR) 0.421875f else 0.875f) - 2 * INSET
        val height = (if (layout == DrawerLayout.ONE) 0.875f else 0.421875f) - 2 * INSET
        val left = layout.slotCenterX(slot) * 0.90625f - width / 2
        val bottom = 0.5f + (layout.slotCenterY(slot) - 0.5f) * 0.90625f - height / 2
        val lamp = Material.SEA_LANTERN.createBlockData()
        fun edge(key: String, x: Float, y: Float, w: Float, h: Float) = ScenePart.Block(
            key, ScenePose(anchor, Transformation(Vector3f(x, y, 0.5625f), Quaternionf(),
                Vector3f(w, h, 0.0078125f), Quaternionf())), EDGE_STYLE, lamp,
        )
        val parts = buildList<ScenePart<String>> {
            add(edge("bottom", left, bottom, width, STROKE))
            add(edge("top", left, bottom + height - STROKE, width, STROKE))
            add(edge("left", left, bottom + STROKE, STROKE, height - 2 * STROKE))
            add(edge("right", left + width - STROKE, bottom + STROKE, STROKE, height - 2 * STROKE))
            if (showGuide) {
                // In a wall of drawers the label sits in front of the upper rim. Its anchor stays in this chunk.
                val above = anchor.clone().add(0.0, 1.075, 0.0)
                val pose = ScenePose(above, Transformation(Vector3f(0f, 0f, 0.605f), Quaternionf(),
                    Vector3f(0.41f), Quaternionf()))
                add(ScenePart.Text("guide", pose, GUIDE_STYLE, GUIDE, LETTERING))
            }
        }
        return SceneFrame(parts, SceneAudience.Private(viewer))
    }

    private companion object {
        const val INSET = 0.0078125f
        const val STROKE = 0.01953125f
        val LIGHT = Display.Brightness(15, 15)
        val EDGE_STYLE = SceneDisplayStyle(brightness = LIGHT, viewRange = 0.25f, displayWidth = 1.5f,
            displayHeight = 1f)
        val GUIDE_STYLE = SceneDisplayStyle(brightness = LIGHT, viewRange = 0.25f, displayWidth = 3f, displayHeight = 0.6f)
        val LETTERING = SceneTextStyle(lineWidth = 230, background = Color.fromARGB(210, 15, 23, 30),
            shadowed = true, alignment = TextDisplay.TextAlignment.LEFT)
        val GUIDE = DrawerText.message("focus_guide")
    }
}

package ru.arc.drawers

import org.bukkit.Color
import org.bukkit.Location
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

/** One private guide per player currently learning the controls. All calls are on the Paper thread. */
internal class DrawerGuideVisuals(private val displays: PaperPacketDisplays) {
    private class View(val scene: PacketDisplayScene<String>, var block: Block? = null, var front: BlockFace? = null)
    private val views = mutableMapOf<UUID, View>()

    fun show(viewer: UUID, block: Block, front: BlockFace) {
        val view = views.getOrPut(viewer) { View(PacketDisplayScene(displays)) }
        if (view.block == block && view.front == front) return
        // A failed scene update resets its handle, so the next observation must be allowed to retry.
        view.block = null
        view.scene.apply(frame(viewer, block, front))
        view.block = block
        view.front = front
    }

    fun clear(viewer: UUID) {
        views.remove(viewer)?.scene?.close()
    }

    companion object {
        private val GUIDE_STYLE = SceneDisplayStyle(brightness = Display.Brightness(15, 15),
            viewRange = 0.25f, displayWidth = 3f, displayHeight = 0.6f)
        private val LETTERING = SceneTextStyle(lineWidth = 230, background = Color.fromARGB(210, 15, 23, 30),
            shadowed = true, alignment = TextDisplay.TextAlignment.LEFT)
        private val GUIDE = DrawerText.message("focus_guide")
        private val TRANSFORM = Transformation(Vector3f(0f, 0f, 0.605f), Quaternionf(), Vector3f(0.41f), Quaternionf())

        fun frame(viewer: UUID, block: Block, front: BlockFace): SceneFrame<String> {
            // In a wall of drawers the label sits in front of the upper rim. Its anchor stays in this chunk.
            val anchor = Location(block.world, block.x + 0.5, block.y + 1.075, block.z + 0.5).apply {
                direction = front.direction
            }
            val guide = ScenePart.Text("guide", ScenePose(anchor, TRANSFORM), GUIDE_STYLE, GUIDE, LETTERING)
            return SceneFrame(listOf(guide), SceneAudience.Private(viewer))
        }
    }
}

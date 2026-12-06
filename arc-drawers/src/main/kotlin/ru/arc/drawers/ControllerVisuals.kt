package ru.arc.drawers

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Barrel
import org.bukkit.entity.Display
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.util.UUID

/** Temporary packet displays for the player looking at a controller. */
internal class ControllerVisuals(
    private val displays: PaperPacketDisplays,
    private val work: BudgetedTaskQueue,
    private val onFailure: (Throwable) -> Unit,
) : AutoCloseable {
    private class View(val label: PacketDisplayScene<String>) {
        var overview: ControllerOverview? = null
        var side: BlockFace? = null
        val outlines = HashMap<Block, PacketBlockDisplay>()
    }

    private val views = HashMap<UUID, View>()
    private val glass = Material.GLASS.createBlockData()
    private var failureReported = false

    fun show(viewer: UUID, controller: Block, side: BlockFace, overview: ControllerOverview) {
        val view = views.getOrPut(viewer) { View(PacketDisplayScene(displays)) }
        val previous = view.overview
        if (previous === overview && view.side == side) return
        try {
            view.label.apply(labelFrame(viewer, controller, side, overview))
        } catch (failure: RuntimeException) {
            return failed(viewer, failure)
        }
        view.overview = overview
        view.side = side
        val members = overview.drawers
        if (previous?.drawers === members) return

        view.outlines.keys.filterNot { it in members }.forEach { view.outlines.remove(it)?.remove() }
        if (members.isEmpty()) return
        val remaining = members.iterator()
        fun current() = views[viewer] === view && view.overview?.drawers === members
        // A 12-step network can contain thousands of blocks. Create at most one handle per native queue step.
        work.submit(::current) {
            val block = remaining.next()
            if (block !in view.outlines && block.world.isChunkLoaded(block.x shr 4, block.z shr 4)) {
                val front = (block.blockData as? Barrel)?.facing
                if (front != null && front.modY == 0) {
                    val pose = outlinePose(block, front)
                    val handle = displays.spawnBlock(pose.location(), glass)
                    view.outlines[block] = handle
                    handle.isVisibleByDefault = false
                    handle.transformation = pose.transformation()
                    handle.brightness = FULL_BRIGHT
                    handle.viewRange = 0.4f
                    handle.showTo(viewer)
                }
            }
            !remaining.hasNext()
        }.whenComplete { _, failure ->
            if (failure != null && current()) failed(viewer, failure)
        }
    }

    private fun failed(viewer: UUID, failure: Throwable) {
        clear(viewer)
        if (!failureReported) {
            failureReported = true
            onFailure(failure)
        }
    }

    fun clear(viewer: UUID) {
        val view = views.remove(viewer) ?: return
        try {
            view.label.close()
        } finally {
            view.outlines.values.forEach(PacketBlockDisplay::remove)
        }
    }

    override fun close() {
        // PaperPacketDisplays owns the budgeted shutdown of every handle. Invalidate queued work immediately.
        views.clear()
    }

    companion object {
        private val FULL_BRIGHT = Display.Brightness(15, 15)
        private val LABEL = SceneDisplayStyle(brightness = FULL_BRIGHT, viewRange = 0.25f, displayWidth = 3f, displayHeight = 0.5f)
        private val LETTERING = SceneTextStyle(lineWidth = 320, background = Color.fromARGB(210, 15, 23, 30), shadowed = true)

        fun labelFrame(viewer: UUID, controller: Block, side: BlockFace, overview: ControllerOverview): SceneFrame<String> {
            val anchor = controller.location.add(0.5, 0.0, 0.5)
            val horizontal = side.modY == 0
            anchor.y += if (horizontal) 1.18 else if (side == BlockFace.UP) 1.13 else -0.22
            if (horizontal) anchor.direction = side.direction
            val pose = ScenePose(anchor, Transformation(Vector3f(0f, 0f, if (horizontal) 0.57f else 0f),
                Quaternionf(), Vector3f(0.4f), Quaternionf()))
            val style = if (horizontal) LABEL else LABEL.copy(billboard = Display.Billboard.CENTER)
            val text = if (overview.drawers.isEmpty()) DrawerText.message("controller_disconnected") else
                DrawerText.message("controller_overview", "barrels" to Component.text(overview.drawers.size),
                    "assigned" to Component.text(overview.assigned), "slots" to Component.text(overview.slots))
            return SceneFrame(listOf(ScenePart.Text("status", pose, style, text, LETTERING)), SceneAudience.Private(viewer))
        }

        fun outlinePose(block: Block, front: BlockFace): ScenePose {
            val anchor = block.location.add(0.5, 0.0, 0.5).apply { direction = front.direction }
            // Clear glass has a pale, one-texel opaque rim. Enclose the raised cabinet face too.
            return ScenePose(anchor, Transformation(Vector3f(-0.5025f, -0.0025f, -0.5025f),
                Quaternionf(), Vector3f(1.005f, 1.005f, 1.095f), Quaternionf()))
        }
    }
}

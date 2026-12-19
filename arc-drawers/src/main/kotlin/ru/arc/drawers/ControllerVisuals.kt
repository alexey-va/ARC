package ru.arc.drawers

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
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
        var front: BlockFace? = null
        val outlines = HashMap<Block, PacketBlockDisplay>()
    }

    private val views = HashMap<UUID, View>()
    private val glass = Material.GLASS.createBlockData()
    private var failureReported = false

    fun show(viewer: UUID, controller: Block, overview: ControllerOverview) {
        val view = views.getOrPut(viewer) { View(PacketDisplayScene(displays)) }
        val previous = view.overview
        val front = (controller.blockData as Directional).facing
        if (previous === overview && view.front == front) return
        try {
            view.label.apply(labelFrame(viewer, controller, front, overview))
        } catch (failure: RuntimeException) {
            return failed(viewer, failure)
        }
        view.overview = overview
        view.front = front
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
                val front = (block.blockData as? Directional)?.facing?.takeIf { it.modY == 0 } ?: view.front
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
        private val LABEL = SceneDisplayStyle(brightness = FULL_BRIGHT, viewRange = 0.25f, displayWidth = 1.1f, displayHeight = 0.4f)
        private val LETTERING = SceneTextStyle(lineWidth = 320, background = Color.fromRGB(15, 23, 30), shadowed = true)

        fun labelFrame(viewer: UUID, controller: Block, front: BlockFace, overview: ControllerOverview): SceneFrame<String> {
            val empty = overview.drawers.isEmpty()
            // Default-font raster widths include the backing. Each additional digit uses six pixels.
            val digits = overview.occupied.toString().length + overview.slots.toString().length
            val widthPixels = when {
                empty || overview.slots == 0 -> 96
                overview.racks > 0 -> maxOf(53 + 6 * digits,
                    94 + 6 * ((overview.drawers.size - overview.racks).toString().length + overview.disks.toString().length))
                else -> 53 + 6 * digits
            }
            val scale = 0.88f / (widthPixels * 0.025f)
            val halfHeight = (if (empty || overview.slots == 0) 5 else 10) * scale * 0.025
            val anchor = Location(controller.world, controller.x + 0.5, controller.y + 0.79 - halfHeight, controller.z + 0.5)
                .apply { direction = front.direction }
            val pose = ScenePose(anchor, Transformation(Vector3f(0f, 0f, 0.505f), Quaternionf(), Vector3f(scale), Quaternionf()))
            val text = when {
                empty -> DrawerText.message("controller_disconnected")
                overview.slots == 0 -> DrawerText.message("controller_no_disk")
                else -> DrawerText.message(if (overview.racks == 0) "controller_overview" else "controller_network",
                    "barrels" to Component.text(overview.drawers.size - overview.racks), "disks" to Component.text(overview.disks),
                    "occupied" to Component.text(overview.occupied), "slots" to Component.text(overview.slots))
            }
            return SceneFrame(listOf(ScenePart.Text("status", pose, LABEL, text, LETTERING)), SceneAudience.Private(viewer))
        }

        fun outlinePose(block: Block, front: BlockFace): ScenePose {
            val anchor = block.location.add(0.5, 0.0, 0.5).apply { direction = front.direction }
            // Clear glass has a pale, one-texel opaque rim. Enclose the raised cabinet face too.
            return ScenePose(anchor, Transformation(Vector3f(-0.5025f, -0.0025f, -0.5025f),
                Quaternionf(), Vector3f(1.005f, 1.005f, 1.095f), Quaternionf()))
        }
    }
}

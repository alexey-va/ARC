package ru.arc.weaving

import org.bukkit.Axis
import org.bukkit.DyeColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.Orientable
import org.bukkit.entity.Display
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

/** Main thread only. Core owns viewer range, sent chunks, reconnects and packet retirement. */
internal class LoomDisplay(
    private val displays: PaperPacketDisplays,
    private val logger: Logger,
) : AutoCloseable {
    constructor(plugin: Plugin, work: BudgetedTaskQueue) : this(PaperPacketDisplays(plugin, "home-looms", work), plugin.logger)

    private val machines = mutableMapOf<Block, Machine>()
    private val blocks = mutableMapOf<Material, BlockData>()
    private var closed = false

    private inner class Machine(val origin: Location, val facing: BlockFace) {
        val body = PacketDisplayScene<String>(displays)
        val cue = PacketDisplayScene<String>(displays)
        val frame = LoomDisplayModel.frame.map(::part)

        fun part(piece: LoomDisplayPart): ScenePart.Block<String> {
            val data = blocks.getOrPut(piece.material) {
                piece.material.createBlockData().also {
                    if (it is Orientable && piece.material == Material.STRIPPED_OAK_LOG) it.axis = Axis.X
                }
            }
            // The common packet origin is inside the real, opaque ItemsAdder block.
            val style = SceneDisplayStyle(
                viewRange = 20f / 64f, displayWidth = 3f, displayHeight = 2f,
                brightness = if (piece.lit) Display.Brightness(15, 15) else Display.Brightness(11, 11),
                interpolationDuration = piece.ticks,
            )
            // Snap the next target sideways, but interpolate its height and depth with the reed.
            val pose = if (piece.key == "target") {
                val at = origin.clone().add(piece.x * facing.modZ.toDouble(), 0.0, -piece.x * facing.modX.toDouble())
                ScenePose(at, piece.copy(x = 0f).transform(facing))
            } else ScenePose(origin, piece.transform(facing))
            return ScenePart.Block(piece.key, pose, style, data)
        }

        fun render(parts: List<LoomDisplayPart>, playerId: UUID?) {
            val (target, motion) = parts.partition { it.key == "target" }
            body.apply(SceneFrame(frame + motion.map(::part), SceneAudience.Public()))
            if (playerId != null && target.isNotEmpty()) {
                cue.apply(SceneFrame(target.map(::part), SceneAudience.Private(playerId)))
            } else cue.reset()
        }
    }

    fun show(base: Block, facing: BlockFace) {
        if (closed || machines[base]?.facing == facing) return
        remove(base)
        val machine = Machine(base.location.add(.5, 0.0, .5), facing)
        machine.render(LoomDisplayModel.moving(null, 0, 0.0, 0.0, 0.0), null)
        machines[base] = machine
    }

    fun update(base: Block, color: DyeColor?, progress: Int, shuttle: Double, target: Double, radius: Double, playerId: UUID? = null) {
        machines[base]?.render(LoomDisplayModel.moving(color, progress, shuttle, target, radius), playerId)
    }

    fun remove(base: Block) {
        val machine = machines.remove(base) ?: return
        machine.cue.close()
        machine.body.close()
    }

    override fun close() {
        if (closed) return
        closed = true
        machines.clear()
        displays.closeAsync().whenComplete { _, failure ->
            if (failure != null) logger.log(Level.WARNING, "Could not retire home loom displays", failure)
        }
    }
}

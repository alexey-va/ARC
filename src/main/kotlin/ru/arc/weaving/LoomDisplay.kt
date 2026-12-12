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
    private val models = LoomType.entries.associateWith(::LoomDisplayModel)
    private val blocks = mutableMapOf<Material, BlockData>()
    private var closed = false

    private inner class Machine(val origin: Location, val facing: BlockFace, val model: LoomDisplayModel) {
        val frame = PacketDisplayScene<String>(displays)
        val body = PacketDisplayScene<String>(displays)
        val cue = PacketDisplayScene<String>(displays)

        fun part(piece: LoomDisplayPart): ScenePart.Block<String> {
            val data = blocks.getOrPut(piece.material) {
                piece.material.createBlockData().also {
                    if (it is Orientable && piece.material == Material.STRIPPED_OAK_LOG) it.axis = Axis.X
                }
            }
            // The common packet origin is inside the real, opaque ItemsAdder block.
            val style = SceneDisplayStyle(
                viewRange = 20f / 64f, displayWidth = model.type.width.toFloat(), displayHeight = model.type.height.toFloat(),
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
            body.apply(SceneFrame(motion.map(::part), SceneAudience.Public()))
            if (playerId != null && target.isNotEmpty()) {
                cue.apply(SceneFrame(target.map(::part), SceneAudience.Private(playerId)))
            } else cue.reset()
        }
    }

    fun show(base: Block, facing: BlockFace, type: LoomType) {
        val current = machines[base]
        if (closed || (current?.facing == facing && current.model.type == type)) return
        remove(base)
        val machine = Machine(base.location.add(.5, 0.0, .5), facing, models.getValue(type))
        machines[base] = machine
        try {
            // Fixed joinery never participates in the game's two-tick motion updates.
            machine.frame.apply(SceneFrame(machine.model.frame.map(machine::part), SceneAudience.Public()))
            machine.render(machine.model.moving(null, 0, 0.0, 0.0, type.radius), null)
        } catch (failure: Exception) {
            remove(base)
            throw failure
        }
    }

    fun update(base: Block, color: DyeColor?, progress: Int, shuttle: Double, target: Double, radius: Double, playerId: UUID? = null) {
        val machine = machines[base] ?: return
        machine.render(machine.model.moving(color, progress, shuttle, target, radius), playerId)
    }

    fun remove(base: Block) {
        val machine = machines.remove(base) ?: return
        machine.cue.close()
        machine.body.close()
        machine.frame.close()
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

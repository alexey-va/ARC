package ru.arc.weaving

import org.bukkit.Color
import org.bukkit.Axis
import org.bukkit.DyeColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.Orientable
import org.bukkit.entity.Display
import org.bukkit.entity.Player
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
    private var controls: WorkshopControls? = null

    fun listen(plugin: Plugin, activate: (Player, Block, WorkshopTarget) -> Unit) {
        check(controls == null)
        controls = WorkshopControls(plugin, displays, activate)
    }

    fun facing(base: Block) = machines[base]?.facing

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
            return ScenePart.Block(piece.key, ScenePose(origin, piece.transform(facing)), style, data)
        }

        fun render(parts: List<LoomDisplayPart>) {
            body.apply(SceneFrame(parts.map(::part), SceneAudience.Public()))
        }

        /** A player-only brass sight leaves the working part visible through the center. */
        fun mark(owner: UUID, point: WorkshopTarget) {
            val size = point.size.toFloat().coerceIn(.24f, .58f)
            val color = Color.fromRGB(0xffcc53)
            val style = SceneDisplayStyle(viewRange = .35f, brightness = Display.Brightness(15, 15),
                glowing = true, glowColor = color, displayWidth = 1f, displayHeight = 1f)
            val marker = blocks.getOrPut(Material.GOLD_BLOCK) { Material.GOLD_BLOCK.createBlockData() }
            val at = origin.clone().add(point.x * facing.modZ + point.z * facing.modX, point.y,
                point.z * facing.modZ - point.x * facing.modX)
            // The lower pins are behind the interaction plane at the front of the opaque block.
            val depth = size * .3f - if (model.type == LoomType.TABLE && point.y == WorkshopParts.beam.y) .14f else 0f
            val dots = buildList {
                for (u in listOf(-1, 1)) for (v in listOf(-1, 1)) {
                    val dot = LoomDisplayPart("guide/$u/$v", Material.GOLD_BLOCK, u * size * .32f,
                        v * size * .32f, depth, size * .127f, size * .127f, .024f, roll = .7854f)
                    add(ScenePart.Block(dot.key, ScenePose(at, dot.transform(facing)), style, marker))
                }
            }
            cue.apply(SceneFrame(dots, SceneAudience.Private(owner)))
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
            machine.render(machine.model.moving(null, WorkshopPose()))
        } catch (failure: Exception) {
            remove(base)
            throw failure
        }
    }

    fun update(base: Block, color: DyeColor?, pose: WorkshopPose) {
        val machine = machines[base] ?: return
        machine.render(machine.model.moving(color, pose))
    }

    fun focus(base: Block, owner: UUID, target: WorkshopTarget?) {
        val machine = machines[base] ?: return
        if (target == null) {
            controls?.hide(base)
            machine.cue.reset()
        } else {
            controls?.show(base, owner, machine.facing, target)
            machine.mark(owner, target)
        }
    }

    fun remove(base: Block) {
        val machine = machines.remove(base) ?: return
        controls?.hide(base)
        machine.cue.close()
        machine.body.close()
        machine.frame.close()
    }

    override fun close() {
        if (closed) return
        closed = true
        controls?.close()
        controls = null
        machines.clear()
        displays.closeAsync().whenComplete { _, failure ->
            if (failure != null) logger.log(Level.WARNING, "Could not retire home loom displays", failure)
        }
    }
}

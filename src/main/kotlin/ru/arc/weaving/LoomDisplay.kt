package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Axis
import org.bukkit.Color
import org.bukkit.DyeColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.Orientable
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.chestpreview.ChestPreviewIconGeometry
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.math.atan2

internal val workshopGold = Color.fromRGB(0xFFDC79)

/** Main thread only. Core owns viewer range, sent chunks, reconnects and packet retirement. */
internal class LoomDisplay(
    private val displays: PaperPacketDisplays,
    private val logger: Logger,
) : AutoCloseable {
    constructor(plugin: Plugin, work: BudgetedTaskQueue) : this(PaperPacketDisplays(plugin, "home-looms", work), plugin.logger)

    private val machines = mutableMapOf<Block, Machine>()
    private val blocks = mutableMapOf<Material, BlockData>()
    private val pickupModels = mutableMapOf<Cabinet, List<Pair<LoomDisplayPart, Transformation>>>()
    private val cueStyle = SceneDisplayStyle(billboard = Display.Billboard.FIXED, viewRange = 10f / 64f,
        brightness = Display.Brightness(15, 15), glowing = true, glowColor = workshopGold)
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
    }

    fun show(base: Block, facing: BlockFace, type: LoomType) {
        val current = machines[base]
        if (closed || (current?.facing == facing && current.model.type == type)) return
        remove(base)
        val machine = Machine(base.location.add(.5, 0.0, .5), facing, workshopModels.getValue(type))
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

    fun focus(base: Block, owner: UUID, game: WorkshopMotion) {
        val machine = machines[base] ?: return
        val point = game.target ?: return clearFocus(base)
        controls?.show(base, owner, machine.facing, point)
        val center = point.center(base, machine.facing)
        val mark = point.marker()
        val data = blocks.getOrPut(mark.material) { mark.material.createBlockData() }
        val part = ScenePart.Block(mark.key, ScenePose(center, mark.transform(machine.facing)), cueStyle, data)
        machine.cue.apply(SceneFrame(listOf(part), SceneAudience.Private(owner)))
    }

    fun refreshPickup(base: Block, owner: UUID) {
        val facing = machines[base]?.facing ?: return
        controls?.show(base, owner, facing, AssemblyBench.pickup)
    }

    /** The result replaces the marker. Its pose and click box stay fixed to the bench, even on a retry. */
    fun pickup(base: Block, owner: UUID, point: WorkshopTarget, item: ItemStack, id: String? = null) {
        val machine = machines[base] ?: return
        val center = point.center(base, machine.facing)
        val facing = Quaternionf().rotationY(atan2(machine.facing.modX.toFloat(), machine.facing.modZ.toFloat()))
        val size = point.size.toFloat()
        val design = Cabinet.from(item)
        val parts = if (design == null) {
            // IA authors fit the furniture in GUI. Their FIXED pose is for mounting it on the floor.
            val pose = pickupIconPose(id, size, facing)
            listOf(ScenePart.Item("pickup", ScenePose(center, pose), cueStyle, item, ItemDisplay.ItemDisplayTransform.GUI))
        } else {
            // A cabinet's inventory item is a barrel. Show the real finished joinery instead.
            pickupModels.getOrPut(design) { furniturePreviewModel(design) }.map { (part, local) ->
                val pose = Transformation(facing.transform(Vector3f(local.translation)).mul(size),
                    Quaternionf(facing).mul(local.leftRotation), Vector3f(local.scale).mul(size), Quaternionf())
                val data = blocks.getOrPut(part.material) { part.material.createBlockData() }
                ScenePart.Block("pickup/${part.key}", ScenePose(center, pose), cueStyle, data)
            }
        }
        controls?.show(base, owner, machine.facing, point)
        machine.cue.apply(SceneFrame(parts, SceneAudience.Private(owner)))
    }

    /** Fit the pack's authored GUI poses inside the click cube, including their off-centre pivots. */
    private fun pickupIconPose(id: String?, size: Float, facing: Quaternionf): Transformation {
        val (scale, lift) = when {
            id == "royal:royal_carpet_2" -> .66f to 0f
            id == "furnituresplus:greenpaintb" -> .73f to 0f
            id == "furnituresplus:radio" -> 1.15f to .29f
            id?.endsWith("_hanginglamp") == true -> 1f to .18f
            id?.endsWith("_chair") == true -> .83f to 0f
            else -> .79f to 0f
        }
        return Transformation(Vector3f(0f, size * lift, 0f), facing, Vector3f(size * scale),
            ChestPreviewIconGeometry.guiFacingRotation(blockIcon = false))
    }

    fun clearFocus(base: Block) {
        controls?.hide(base)
        machines[base]?.cue?.reset()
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

/** The upholstery designer has distinct left and right actions. Keep its explicit right-click cue. */
internal fun workshopGuide(
    audience: SceneAudience.Private, center: Location, count: String, action: String, labelY: Float = .16f,
): SceneFrame<String> {
    val gold = TextColor.color(0xFFCE55)
    val style = SceneDisplayStyle(billboard = Display.Billboard.CENTER, viewRange = 10f / 64f,
        brightness = Display.Brightness(15, 15))
    fun pose(y: Float, scale: Float) = ScenePose(center,
        Transformation(Vector3f(0f, y, 0f), Quaternionf(), Vector3f(scale), Quaternionf()))
    val label = Component.text(count, gold)
        .append(Component.text("  ·  ", TextColor.color(0xACBFC5)))
        .append(Component.text("ПКМ", TextColor.color(0x97F0CE)))
        .append(Component.newline()).append(Component.text(" $action ", TextColor.color(0xFFFFFF)))
    return SceneFrame(listOf(
        // A 7 px glyph in a 10 px line, centered 5.5 px above the line anchor.
        ScenePart.Text("sight", pose(-.1375f, 1f), style, Component.text("◎", gold),
            SceneTextStyle(background = null, shadowed = true, seeThrough = true)),
        ScenePart.Text("action", pose(labelY, .43f), style, label,
            SceneTextStyle(lineWidth = 256, background = Color.fromARGB(202, 20, 28, 35),
                shadowed = true, seeThrough = true)),
    ), audience)
}

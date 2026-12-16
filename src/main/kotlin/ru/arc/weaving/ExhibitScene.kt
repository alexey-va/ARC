package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.LeatherArmorMeta
import org.bukkit.inventory.meta.SkullMeta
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
import kotlin.math.atan2

/** Packet displays are keyed per piece. A hand, light or single ball can move independently. */
internal class ExhibitScene(
    val context: ExhibitContext, displays: PaperPacketDisplays, blocks: MutableMap<Material, BlockData>,
) : AutoCloseable {
    private val renderer = ExhibitRenderer(displays, blocks, context.at(0, 0, 0), context.site.facing,
        2f + context.site.design.radius * 2f, context.site.design.height.toFloat())

    private val chair = (context.model as? DesignerChair)?.takeIf { context.product == null }
    private val cue = chair?.let { PacketDisplayScene<String>(displays) }
    // A placed chair has no active session. Only guide its owner while facing the workbench up close.
    private val worker = chair?.let {
        displays.createAudienceGroup { player ->
            val eye = player.eyeLocation
            val center = context.at(0, 2, 0)
            val offset = center.toVector().subtract(eye.toVector())
            !player.isDead && !player.isSneaking && player.gameMode != GameMode.SPECTATOR &&
                offset.lengthSquared() <= 12.25 && context.local(eye).z > .5 &&
                eye.direction.dot(offset) > .6 * offset.length() && player.hasLineOfSight(center)
        }
    }

    fun render() {
        val frame = ExhibitFrame().also(context.model::draw)
        renderer.render(frame, SceneAudience.Public())
        if (chair != null) {
            val guide = chair.guide(frame)
            if (guide == null) cue?.reset()
            else cue?.apply(workshopGuide(SceneAudience.Private(context.owner, worker),
                context.at(guide.part.x, guide.part.y, chair.faceZ), guide.stage, guide.action, labelY = guide.labelY))
        }
    }

    override fun close() {
        cue?.close()
        worker?.close()
        renderer.close()
        context.model.close()
    }
}

/** The same geometry is used for a placed piece and its in-world, viewer-only preview. */
internal class ExhibitRenderer(
    displays: PaperPacketDisplays, private val blocks: MutableMap<Material, BlockData>,
    private val origin: Location, private val facing: BlockFace, width: Float, height: Float,
) : AutoCloseable {
    private val scene = PacketDisplayScene<String>(displays)
    private val direction = atan2(facing.modX.toFloat(), facing.modZ.toFloat())
    private val style = SceneDisplayStyle(
        viewRange = 20f / 64f, displayWidth = width,
        displayHeight = height, brightness = Display.Brightness(11, 11),
    )
    private val bright = style.copy(brightness = Display.Brightness(15, 15))
    private data class Cached(val geometry: LoomDisplayPart, val part: ScenePart.Block<String>)
    private val cache = HashMap<String, Cached>()

    private fun style(p: LoomDisplayPart): SceneDisplayStyle {
        val fixed = if (p.lit) bright else style
        return if (p.ticks == 0) fixed else fixed.copy(interpolationDuration = p.ticks.coerceIn(0, 59))
    }

    private fun pose(p: LoomDisplayPart): ScenePose {
        val rotation = Quaternionf().rotationY(direction)
        val offset = rotation.transform(Vector3f(p.x, p.y, p.z))
        rotation.rotateY(p.yaw).rotateX(p.tilt).rotateZ(p.roll)
        return ScenePose(origin, Transformation(offset, rotation, Vector3f(p.width), Quaternionf()))
    }

    fun render(frame: ExhibitFrame, audience: SceneAudience) {
        val parts = ArrayList<ScenePart<String>>(frame.boxes.size + frame.items.size + frame.labels.size)
        val focus = frame.focus.takeIf { audience is SceneAudience.Private }
        for (box in frame.boxes) {
            val old = cache[box.key]
            val highlighted = box.key == focus
            if (old?.geometry == box && old.part.style.glowing == highlighted) {
                parts.add(old.part)
                continue
            }
            val block = blocks.getOrPut(box.material) { box.material.createBlockData() }
            val appearance = if (highlighted) style(box).copy(glowing = true, glowColor = workshopGold) else style(box)
            val part = ScenePart.Block(box.key, ScenePose(origin, box.transform(facing)), appearance, block)
            cache[box.key] = Cached(box, part)
            parts.add(part)
        }
        // Dynamic arrangements may change keys. Never retain all historic permutations.
        if (cache.size > frame.boxes.size + 16) cache.keys.retainAll(frame.boxes.mapTo(hashSetOf()) { it.key })
        for (prop in frame.items) {
            parts.add(ScenePart.Item(prop.key, pose(prop.pos), style(prop.pos), displayCopy(prop.stack),
                ItemDisplay.ItemDisplayTransform.FIXED))
        }
        for (label in frame.labels) {
            parts.add(ScenePart.Text(label.key, pose(label.pos), style(label.pos),
                Component.text(label.text, TextColor.color(label.color)),
                SceneTextStyle(lineWidth = 600, background = null, shadowed = true)))
        }
        scene.apply(SceneFrame(parts, audience))
    }

    override fun close() = scene.close()
}

/** A visitor can inspect all display packets. Never copy a book, a shulker's cargo or private plugin tags. */
internal fun displayCopy(stack: ItemStack): ItemStack {
    val result = ItemStack(stack.type)
    if (!stack.hasItemMeta()) return result
    val original = stack.itemMeta
    result.editMeta { copy ->
        if (original.hasItemModel()) copy.itemModel = original.itemModel
        if (stack.type == Material.COD) {
            val model = original.customModelDataComponent.floats.singleOrNull()
            if (model != null && model.toInt() in 50001..50046 step 3 && model == model.toInt().toFloat()) {
                val data = copy.customModelDataComponent
                data.floats = listOf(model)
                copy.setCustomModelDataComponent(data)
            }
        }
        if (original is LeatherArmorMeta && copy is LeatherArmorMeta) copy.setColor(original.color)
        if (original is SkullMeta && copy is SkullMeta) original.playerProfile?.let { copy.playerProfile = it }
    }
    return result
}

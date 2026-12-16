package ru.arc.landsui

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
import org.bukkit.entity.Player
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

/** The frame shows a horizontal slice of the full-height area. Only the cursor follows the eye. */
internal class RegionToolPreview(displays: PaperPacketDisplays) : AutoCloseable {
    private val scene = PacketDisplayScene<String>(displays)
    private data class View(
        val viewer: RegionPoint, val floor: Int, val selection: RegionSelection, val target: RegionCorner?,
        val valid: Boolean, val targetValid: Boolean, val suppressed: Boolean, val existing: List<RegionLine>,
    )
    private var previous: View? = null

    fun show(player: Player, selection: RegionSelection, target: RegionCorner?, valid: Boolean, targetValid: Boolean,
             suppressed: Boolean, existing: List<RegionLine>) {
        val at = player.location
        val viewer = RegionPoint(at.blockX, at.blockZ)
        val view = View(viewer, at.blockY, selection, target, valid, targetValid, suppressed, existing)
        if (view == previous && scene.isValid()) return
        val parts = mutableListOf<ScenePart<String>>()
        fun part(key: String, x: Double, y: Double, z: Double, size: Vector3f, material: Material, color: Color) {
            val pose = ScenePose(Location(player.world, x, y, z),
                Transformation(Vector3f(), Quaternionf(), size, Quaternionf()))
            val style = SceneDisplayStyle(brightness = Display.Brightness(15, 15), viewRange = 1.5f,
                glowing = !suppressed, glowColor = color)
            parts += ScenePart.Block(key, pose, style, material.createBlockData())
        }
        fun edge(key: String, e: RegionFrameEdge, centerY: Double, width: Float, material: Material, color: Color) {
            val half = width / 2.0
            val h = centerY + e.yOffset
            val length = e.length.toFloat()
            // X rails own the corners. Shorten the other rails so their glass faces never overlap.
            when (e.axis) {
                RegionFrameAxis.X -> part(key, e.x - half, h - half, e.z - half, Vector3f(length + width, width, width), material, color)
                RegionFrameAxis.Y -> part(key, e.x - half, h + half, e.z - half, Vector3f(width, length - width, width), material, color)
                RegionFrameAxis.Z -> part(key, e.x - half, h - half, e.z + half, Vector3f(width, width, length - width), material, color)
            }
        }
        existing.forEachIndexed { index, line ->
            edge("existing-$index", RegionFrameEdge(line.x, line.z, 0.0, line.length,
                if (line.alongX) RegionFrameAxis.X else RegionFrameAxis.Z), at.blockY + .12, .025f,
                Material.LIGHT_BLUE_STAINED_GLASS, Color.fromRGB(95, 155, 204))
        }
        selection.preview(target)?.let { box ->
            val base = checkNotNull(selection.anchor).y + 1.0
            regionToolFrame(box, viewer).forEachIndexed { index, line ->
                edge("frame-$index", line, base + 1.2, .055f,
                    if (valid) Material.CYAN_STAINED_GLASS else Material.RED_STAINED_GLASS,
                    if (valid) Color.AQUA else Color.RED)
            }
        }
        fun marker(key: String, corner: RegionCorner, material: Material, color: Color) {
            val point = corner.point
            if (kotlin.math.abs(point.x - viewer.x) > 48 || kotlin.math.abs(point.z - viewer.z) > 48) return
            part(key, point.x + .375, corner.y + .875, point.z + .375, Vector3f(.25f), material, color)
        }
        selection.first?.let { marker("first", it, Material.LIGHT_BLUE_STAINED_GLASS, Color.fromRGB(72, 170, 255)) }
        selection.second?.takeUnless { it == selection.first }?.let { marker("second", it, Material.LIME_STAINED_GLASS, Color.LIME) }
        if (target != null) {
            regionToolFrame(RegionBox.between(target.point, target.point), viewer, halfHeight = .5).forEachIndexed { index, line ->
                edge("cursor-$index", line, target.y + .5, .035f,
                    if (targetValid) Material.WHITE_STAINED_GLASS else Material.RED_STAINED_GLASS,
                    if (targetValid) Color.WHITE else Color.RED)
            }
        }
        scene.apply(SceneFrame(parts, SceneAudience.Private(player.uniqueId)))
        previous = view
    }

    override fun close() = scene.close()
}

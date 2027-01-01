package ru.arc.onboarding

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.util.UUID
import java.util.concurrent.CancellationException

private const val PULSE_TICKS = 20
private const val DETAIL_DISTANCE = 24.0
private val FULL_LIGHT = Display.Brightness(15, 15)
private val SPACE = Component.text(" ")

internal sealed interface GuideShape {
    data class Line(val edge: GuideEdge, val appearance: ClaimGuideGridAppearance, val focused: Boolean,
                    val perimeter: Boolean = false) : GuideShape
    data class Post(val point: GuideChunk, val appearance: ClaimGuideGridAppearance) : GuideShape
    data class Span(val edge: GuideEdge, val wall: GuideWall, val positive: Boolean, val detailed: Boolean,
                    val start: Boolean, val end: Boolean) : GuideShape
    data class Jewel(val point: GuideChunk, val wall: GuideWall, val yaw: Double, val detailed: Boolean) : GuideShape
}

/** Stable world keys: the wall replaces a grid line, and a jewel replaces a post at a real bend. */
internal fun claimGuideShapes(
    map: ClaimGuideMap, center: GuideChunk, x: Double, z: Double, view: ClaimGuideView,
    mode: ClaimGuideGridMode, walls: Boolean,
): Map<GuideKey, GuideShape> = buildMap {
    val grid = claimGuideGridChunks(center, view.gridRadius, mode)
    val focused = claimGuideEdges(setOf(center))
    val color = view.gridColor.appearance
    for (edge in claimGuideGridEdges(grid)) {
        if (edge !in map.walls) put(edge, GuideShape.Line(edge, color, edge in focused))
    }
    if (view.showPosts) for (point in claimGuideIntersections(grid)) put(point, GuideShape.Post(point, color))

    fun near(dx: Double, dz: Double) = dx * dx + dz * dz <= DETAIL_DISTANCE * DETAIL_DISTANCE
    for ((edge, wall) in map.walls) {
        if (!walls) {
            val stroke = if (wall.red) ClaimGuideGridAppearance(Material.RED_CONCRETE, Color.RED)
                else ClaimGuideGridAppearance(Material.LIME_CONCRETE, Color.LIME)
            put(edge, GuideShape.Line(edge, stroke, focused = true, perimeter = true))
            continue
        }
        val dx = x - edge.x
        val dz = z - edge.z
        val close = if (edge.alongX) near(dx - dx.coerceIn(0.0, 16.0), dz)
            else near(dx, dz - dz.coerceIn(0.0, 16.0))
        put(edge, GuideShape.Span(edge, wall, edge.positiveSide(center), close,
            edge.start() in map.corners, edge.end() in map.corners))
    }
    if (walls) for ((point, wall) in map.corners) {
        put(point, GuideShape.Jewel(point, wall, point.jewelYaw(center), near(x - point.x * 16, z - point.z * 16)))
    }
}

internal fun GuideShape.parts(world: World, y: Double, glow: Boolean, expanded: Boolean): List<ScenePart<Int>> {
    // PaperPacketDisplays additionally requires a sent chunk. Cover the full playable view including diagonals.
    val style = SceneDisplayStyle(brightness = FULL_LIGHT, viewRange = 16f)
    fun block(x: Int, z: Int, width: Float, height: Float, depth: Float, color: ClaimGuideGridAppearance,
              focused: Boolean, post: Boolean = false): List<ScenePart<Int>> {
        val offset = Vector3f(if (width == 16f) 0f else -width / 2, if (post) 0f else -height / 4,
            if (depth == 16f) 0f else -depth / 2)
        val transform = Transformation(offset, Quaternionf(), Vector3f(width, height, depth), Quaternionf())
        return listOf(ScenePart.Block(0, ScenePose(Location(world, x.toDouble(), y, z.toDouble()), transform),
            style.copy(glowing = glow && focused, glowColor = color.glow), color.material.createBlockData()))
    }
    fun panels(wall: GuideWall, art: List<WallPanel>): List<ScenePart<Int>> {
        // Anchor every layer just inside a received chunk. The transform restores the exact world plane.
        val minX = wall.anchor.x * 16.0
        val minZ = wall.anchor.z * 16.0
        return art.mapIndexed { index, p ->
            val px = p.x.coerceIn(minX + .01, minX + 15.99)
            val pz = p.z.coerceIn(minZ + .01, minZ + 15.99)
            val t = p.transform
            val offset = Vector3f(t.translation).add((p.x - px).toFloat(), 0f, (p.z - pz).toFloat())
            val pose = ScenePose(Location(world, px, y + p.y, pz), Transformation(offset, t.leftRotation, t.scale, t.rightRotation))
            val argb = Color.fromARGB((p.alpha shl 24) or p.rgb)
            ScenePart.Text(index, pose, if (p.pulse) style.copy(interpolationDuration = PULSE_TICKS) else style,
                SPACE, SceneTextStyle(background = argb, opacity = 0))
        }
    }
    return when (this) {
        is GuideShape.Line -> {
            val width = if (perimeter) .14f else if (focused) .11f else .07f
            val height = if (perimeter) .20f else if (focused) .09f else .065f
            block(edge.x, edge.z, if (edge.alongX) 16f else width, height,
                if (edge.alongX) width else 16f, appearance, focused)
        }
        is GuideShape.Post -> block(point.x * 16, point.z * 16, .05f, 8f, .05f, appearance, true, post = true)
        is GuideShape.Span -> panels(wall, claimWallSpan(edge, wall.red, positive, detailed, start, end))
        is GuideShape.Jewel -> panels(wall, claimWallJewel(point.x * 16, point.z * 16, wall.red, yaw, detailed, expanded))
    }
}

/** World-fixed groups. Changes in height only move existing packet handles, never rebuild the artwork. */
internal class ClaimGuideScene(
    private val displays: PaperPacketDisplays,
    private val viewerId: UUID,
    private val work: BudgetedTaskQueue,
) : AutoCloseable {
    private class Group(val shape: GuideShape) {
        val handles = mutableListOf<PacketDisplay>()
        val pulses = mutableListOf<Pulse>()
        fun remove() = handles.forEach(PacketDisplay::remove)
    }
    private class Pulse(val handle: PacketDisplay, val rest: Transformation, val peak: Transformation)
    private val groups = mutableMapOf<GuideKey, Group>()
    private val pending = linkedMapOf<GuideKey, GuideShape>()
    private var generation = 0L
    private var building = false
    private var buildFailure: Throwable? = null
    private var height = Double.NaN
    private var glow = true
    private var expanded = false
    private var sparks = emptyList<GuideShape.Jewel>()

    fun refresh(player: Player, shapes: Map<GuideKey, GuideShape>, y: Double, snap: Boolean, glowing: Boolean, tick: Long) {
        groups.entries.removeIf { (key, group) ->
            if (group.shape == shapes[key]) false else { group.remove(); true }
        }
        pending.keys.retainAll(shapes.keys)
        move(y, snap, glowing, tick)
        val world = player.world
        for ((key, shape) in shapes) {
            if (key in groups) continue
            if (shape is GuideShape.Span || shape is GuideShape.Jewel) pending[key] = shape
            else {
                pending.remove(key)
                draw(world, key, shape)
            }
        }
        sparks = shapes.values.filterIsInstance<GuideShape.Jewel>().filter { it.detailed && !it.wall.red }
        if (building || pending.isEmpty()) return
        val current = generation
        building = true
        // New chunks can contain many separate claims. Build one complete span per shared native step.
        work.submit({ current == generation }) {
            val entry = pending.entries.firstOrNull()
            if (entry != null) {
                pending.remove(entry.key)
                draw(world, entry.key, entry.value)
            }
            pending.isEmpty()
        }.whenComplete { _, failure ->
            if (current == generation) {
                building = false
                if (failure != null && failure !is CancellationException) {
                    close()
                    buildFailure = failure
                }
            }
        }
    }

    private fun draw(world: World, key: GuideKey, shape: GuideShape) {
        val group = Group(shape)
        groups[key] = group
        val parts = shape.parts(world, height, glow, expanded = false)
        val peak = if (shape is GuideShape.Jewel && shape.detailed) shape.parts(world, height, glow, expanded = true) else emptyList()
        for (part in parts) {
            val at = part.pose.location()
            val handle = when (part) {
                is ScenePart.Text -> displays.spawnText(at, part.text)
                is ScenePart.Block -> displays.spawnBlock(at, part.block())
                else -> throw IllegalStateException("Unsupported claim guide part")
            }
            group.handles += handle
            handle.isVisibleByDefault = false
            handle.showTo(viewerId)
            handle.viewRange = part.style.viewRange
            handle.brightness = part.style.brightness
            handle.isGlowing = part.style.glowing
            handle.glowColorOverride = part.style.glowColor
            if (handle is PacketTextDisplay && part is ScenePart.Text) {
                handle.backgroundColor = part.textStyle.background
                handle.textOpacity = part.textStyle.opacity
            }
            val rest = part.pose.transformation()
            val pulse = part.style.interpolationDuration != 0
            if (pulse) {
                val mark = Pulse(handle, rest, peak[part.key].pose.transformation())
                group.pulses += mark
                handle.transformation = if (expanded) mark.peak else rest
            } else handle.transformation = rest
        }
    }

    fun move(y: Double, snap: Boolean, glowing: Boolean, tick: Long) {
        // Forward queued failures to the same per-viewer guard as synchronous guide failures.
        buildFailure?.let { throw IllegalStateException("Claim wall rendering failed", it) }
        val pulse = tick / PULSE_TICKS % 2L != 0L
        if (height == y && glowing == glow && pulse == expanded) return
        val dy = y - height
        val duration = if (snap || kotlin.math.abs(dy) > 8.0) 0 else 2
        for (group in groups.values) {
            if (height != y) for (handle in group.handles) {
                handle.teleportDuration = duration
                handle.teleport(handle.location.add(0.0, dy, 0.0))
            }
            if (glowing != glow) {
                val shape = group.shape
                if (shape is GuideShape.Post || (shape is GuideShape.Line && shape.focused)) {
                    group.handles.single().isGlowing = glowing
                }
            }
            if (pulse != expanded) for (mark in group.pulses) {
                mark.handle.interpolationDuration = PULSE_TICKS
                mark.handle.transformation = if (pulse) mark.peak else mark.rest
            }
        }
        height = y
        glow = glowing
        expanded = pulse
    }

    fun sparkle(player: Player, tick: Long) {
        if (!glow || sparks.isEmpty() || tick % 12L != 0L) return
        val index = tick / 12L
        val point = sparks[(index % sparks.size).toInt()].point
        if (point !in groups) return
        val side = if (index % 2L == 0L) .32 else -.32
        player.spawnParticle(Particle.END_ROD, point.x * 16.0 + side, height + 1.16,
            point.z * 16.0 - side, 0, 0.0, 1.0, 0.0, .026)
    }

    override fun close() {
        generation++
        building = false
        pending.clear()
        groups.values.forEach(Group::remove)
        groups.clear()
        sparks = emptyList()
    }
}

package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.EventPriority.MONITOR
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerBedEnterEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import org.bukkit.util.Transformation
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.chestpreview.ChestPreviewIconGeometry
import ru.arc.core.BukkitEventBus
import ru.arc.core.EventScope
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.gui.ArcMenus
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.PaperSpatialSpace
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import java.util.UUID
import java.util.logging.Level

/** One static, private model per viewer. Looking around never moves the model or the camera. */
internal class FurniturePreview(private val plugin: Plugin, private val displays: Lazy<PaperPacketDisplays>) : AutoCloseable {
    constructor(plugin: Plugin) : this(plugin, lazy(LazyThreadSafetyMode.NONE) { PaperPacketDisplays(plugin, "furniture-preview") })

    private class Visit(val player: Player, val scene: PacketDisplayScene<String>, val back: () -> Unit) {
        val from = player.location
        var timer: ScheduledTask? = null
    }

    private val visits = mutableMapOf<UUID, Visit>()
    private val tasks = LifecycleTaskScope()
    private val events = EventScope(BukkitEventBus(plugin))
    private val space = PaperSpatialSpace()
    private val models = mutableMapOf<Cabinet, List<Pair<LoomDisplayPart, Transformation>>>()
    private val materials = mutableMapOf<Material, BlockData>()
    private val style = SceneDisplayStyle(viewRange = .25f, brightness = Display.Brightness(12, 12))
    private val bright = style.copy(brightness = Display.Brightness(15, 15))
    private val hint = Component.text("Shift", NamedTextColor.GOLD).append(Component.text(" · Назад", NamedTextColor.WHITE))
    private var closed = false

    init {
        events.on<PlayerQuitEvent>(MONITOR) { cancel(it.player) }
        events.on<PlayerDeathEvent>(MONITOR, ignoreCancelled = true) { cancel(it.entity) }
        events.on<PlayerBedEnterEvent>(MONITOR, ignoreCancelled = true) { cancel(it.player) }
        events.on<PlayerTeleportEvent>(MONITOR, ignoreCancelled = true) { cancel(it.player) }
        events.on<PlayerChangedWorldEvent>(MONITOR) { cancel(it.player) }
        events.on<InventoryOpenEvent>(MONITOR, ignoreCancelled = true) { (it.player as? Player)?.let(::cancel) }
        events.on<PlayerToggleSneakEvent>(MONITOR, ignoreCancelled = true) { event ->
            if (!event.isSneaking) return@on
            val player = event.player
            val visit = visits[player.uniqueId] ?: return@on
            // Let inventory/cursor changes settle. A replacement or another menu wins over this return.
            tasks.runLater(1) {
                if (visits[player.uniqueId] !== visit) return@runLater
                cancel(player)
                if (visit.valid()) visit.back()
            }
        }
    }

    private fun Visit.valid() = player.isOnline && !player.isDead && !player.isSleeping &&
        player.world == from.world && player.location.distanceSquared(from) <= 12.25 &&
        player.itemOnCursor.isEmpty && !ArcMenus.hasCurrentDialog(player) &&
        when (player.openInventory.type) {
            InventoryType.CRAFTING, InventoryType.CREATIVE -> true
            else -> false
        }

    fun show(player: Player, id: String, sample: ItemStack, back: () -> Unit) {
        if (closed) return
        cancel(player)
        if (!player.isOnline || player.isDead || player.isSleeping) return
        try {
            val eye = player.eyeLocation
            // Pull the whole model in front of a nearby bench or wall, preserving its angular size.
            val center = DISTANCES.firstNotNullOfOrNull { distance ->
                val point = eye.toVector().add(eye.direction.multiply(distance))
                val r = .66 * distance
                point.takeIf { space.clearBounds(player.world, BoundingBox.of(it, r, r, r), player) &&
                    space.rayClear(player, eye.toVector(), it) }
            } ?: return player.sendActionBar(Component.text("Отойди от стены и попробуй снова", NamedTextColor.GOLD))
            val at = center.toLocation(player.world)
            val visit = Visit(player, PacketDisplayScene(displays.value), back)
            if (!visit.valid()) return
            visits[player.uniqueId] = visit
            val parts = parts(at, eye, Cabinet.byId(id), sample)
            visit.scene.apply(SceneFrame(parts, SceneAudience.Private(player.uniqueId)))
            player.sendActionBar(hint)
            var age = 0
            visit.timer = tasks.runTimer(5, 5) {
                age += 5
                if (age >= 400 || !visit.valid()) cancel(player)
                else if (age % 30 == 0) player.sendActionBar(hint)
            }
        } catch (failure: Exception) {
            cancel(player)
            plugin.logger.log(Level.WARNING, "Could not preview furniture $id", failure)
            player.sendActionBar(Component.text("Не удалось показать мебель", NamedTextColor.GOLD))
        }
    }

    private fun parts(at: Location, eye: Location, design: Cabinet?, sample: ItemStack): List<ScenePart<String>> {
        val distance = eye.distance(at).toFloat()
        val camera = furniturePreviewRotation(eye)
        if (design == null) {
            // The IA models' FIXED pose is for a floor-mounted item frame. GUI has their fitted 3D pose.
            val pose = Transformation(Vector3f(), camera, Vector3f(.76f * distance),
                ChestPreviewIconGeometry.guiFacingRotation(blockIcon = false))
            return listOf(ScenePart.Item("model", ScenePose(at, pose), style, sample, ItemDisplay.ItemDisplayTransform.GUI))
        }
        return models.getOrPut(design) { furniturePreviewModel(design) }.map { (part, local) ->
            val pose = Transformation(camera.transform(Vector3f(local.translation)).mul(distance),
                Quaternionf(camera).mul(local.leftRotation), Vector3f(local.scale).mul(distance), Quaternionf())
            val data = materials.getOrPut(part.material) { part.material.createBlockData() }
            ScenePart.Block(part.key, ScenePose(at, pose), if (part.lit) bright else style, data)
        }
    }

    fun cancel(player: Player) {
        val visit = visits.remove(player.uniqueId) ?: return
        visit.timer?.cancel()
        try {
            visit.scene.close()
            if (player.isOnline) player.sendActionBar(Component.empty())
        } catch (failure: Exception) {
            plugin.logger.log(Level.WARNING, "Could not retire a furniture preview", failure)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        events.unregisterAll()
        tasks.close()
        visits.values.toList().forEach { cancel(it.player) }
        if (displays.isInitialized()) displays.value.closeAsync().whenComplete { _, failure ->
            if (failure != null) plugin.logger.log(Level.WARNING, "Could not retire furniture previews", failure)
        }
    }

    private companion object {
        val DISTANCES = listOf(1.7, 1.15, .75, .45, .28, .17)
    }
}

/** Local +Z points back to the eye, even looking straight down at the assembly bench. */
internal fun furniturePreviewRotation(eye: Location): Quaternionf =
    Quaternionf().rotationY(Math.toRadians(180.0 - eye.yaw).toFloat()).rotateX(Math.toRadians(-eye.pitch.toDouble()).toFloat())

/** Fit the rotated corners once per design, before the distance and camera transform. */
internal fun furniturePreviewModel(design: Cabinet): List<Pair<LoomDisplayPart, Transformation>> {
    // The bench already includes a miniature skull that can tilt with the throne, without an NPC hitbox.
    val pieces = if (design == Cabinet.THRONE) AssemblyPlan(design.id).steps.flatMap { it.pieces }
        else CabinetModel.parts(design, open = false)
    val angle = Quaternionf().rotationX(if (design.height <= 2) .45f else .23f).rotateY(-.32f)
    val low = Vector3f(Float.POSITIVE_INFINITY)
    val high = Vector3f(Float.NEGATIVE_INFINITY)
    val min = Vector3f()
    val max = Vector3f()
    val matrix = Matrix4f()
    val parts = pieces.map { piece ->
        val pose = piece.transform(BlockFace.SOUTH)
        angle.transform(pose.translation)
        pose.leftRotation.premul(angle)
        matrix.translationRotateScale(pose.translation, pose.leftRotation, pose.scale)
            .transformAab(0f, 0f, 0f, 1f, 1f, 1f, min, max)
        low.min(min)
        high.max(max)
        piece to pose
    }
    val center = Vector3f(low).add(high).mul(.5f)
    val size = high.sub(low)
    val scale = minOf(.94f / size.x, .65f / size.y, .56f / size.z)
    for ((_, pose) in parts) {
        pose.translation.sub(center).mul(scale)
        pose.scale.mul(scale)
    }
    return parts
}

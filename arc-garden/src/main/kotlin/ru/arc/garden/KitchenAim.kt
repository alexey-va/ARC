package ru.arc.garden

import dev.lone.itemsadder.api.CustomFurniture
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import kotlin.math.PI

/** Click-only supplement for the visible parts extending beyond the furniture's native barrier.
 * Both IA events and this path go through the service's single gesture and ownership check.
 */
internal class KitchenAim(private val use: (Player, Entity, KitchenStation, Boolean) -> Boolean) : Listener {
    private val marker = NamespacedKey("itemsadder", "placeable_behaviour_type")

    @EventHandler(priority = EventPriority.HIGH)
    fun interact(event: PlayerInteractEvent) {
        if (!Bukkit.isPrimaryThread() || event.hand != EquipmentSlot.HAND) return
        val left = event.action.isLeftClick
        if (!left && !event.action.isRightClick) return
        // Paper predicts DENY for the missing block on air clicks, even on an untouched event.
        if (event.useItemInHand() == Event.Result.DENY) return
        val block = event.clickedBlock
        if (block != null && (event.useInteractedBlock() == Event.Result.DENY || block.type == Material.BARRIER)) return
        val player = event.player
        val world = player.world
        if (!gardenWorld(world)) return
        val reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE)?.value ?: return
        if (!reach.isFinite() || reach <= 0.0) return
        val eye = player.eyeLocation
        val origin = eye.toVector()
        val direction = eye.direction
        val end = origin.clone().add(direction.clone().multiply(reach))
        // Broad phase only. The furthest handle is 1.63 blocks off-axis and the spit reaches 2.16.
        val search = BoundingBox.of(origin, end).expand(1.7, 2.2, 1.7)
        var nearest: Entity? = null
        var station: KitchenStation? = null
        var distance = reach
        for (root in world.getNearbyEntities(search) { it is ItemDisplay }) {
            if (!root.isValid || root.world !== world ||
                root.persistentDataContainer.get(marker, PersistentDataType.STRING) != "furniture") continue
            val at = root.location
            if (at.pitch != 0f || !world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) continue
            val furniture = CustomFurniture.byAlreadySpawned(root) ?: continue
            val kind = KitchenStation.entries.find { it.furnitureId == furniture.namespacedID } ?: continue
            if (furniture.entity?.uniqueId != root.uniqueId) continue
            val hit = kitchenModelDistance(kind, at, origin, direction, distance) ?: continue
            nearest = root
            station = kind
            distance = hit
        }
        if (nearest == null || station == null) return

        // Paper's block ray may load chunks. Check only the corridor up to the nearest visible piece.
        val contact = origin.clone().add(direction.clone().multiply(distance))
        for (x in (minOf(eye.blockX, contact.blockX) shr 4)..(maxOf(eye.blockX, contact.blockX) shr 4)) {
            for (z in (minOf(eye.blockZ, contact.blockZ) shr 4)..(maxOf(eye.blockZ, contact.blockZ) shr 4)) {
                if (!world.isChunkLoaded(x, z)) return
            }
        }
        if (world.rayTraceBlocks(eye, direction, distance, FluidCollisionMode.NEVER, true) != null) return
        if (use(player, nearest, station, left)) event.isCancelled = true
    }
}

/** Inverse of the live display yaw and the model's HEAD transform. Distances are returned in blocks. */
internal fun kitchenModelDistance(
    station: KitchenStation, root: Location, origin: Vector, direction: Vector, reach: Double,
): Double? {
    val shape = shapes.getValue(station)
    val angle = Math.toRadians(root.yaw.toDouble()) + if (shape.inverted) PI else .0
    val eye = origin.clone().subtract(root.toVector()).rotateAroundY(angle).subtract(shape.offset)
        .multiply(1.0 / shape.unit)
    eye.z += 8.0
    val ray = direction.clone().rotateAroundY(angle)
    var nearest: Double? = null
    for (group in shape.groups) {
        val pivot = group.pivot
        val start = if (pivot == null) eye else group.unrotate(eye.clone().subtract(pivot)).add(pivot)
        val facing = if (pivot == null) ray else group.unrotate(ray.clone())
        for (box in group.boxes) {
            if (box.contains(start)) return .0
            val hit = box.rayTrace(start, facing, nearest ?: (reach / shape.unit)) ?: continue
            nearest = hit.hitPosition.distance(start)
        }
    }
    return nearest?.times(shape.unit)
}

private class StationShape(
    val unit: Double, val offset: Vector, val inverted: Boolean, vararg val groups: Pieces,
)

private class Pieces(val pivot: Vector?, xTurn: Double, zTurn: Double, vararg val boxes: BoundingBox) {
    private val x = Math.toRadians(-xTurn)
    private val z = Math.toRadians(-zTurn)
    fun unrotate(vector: Vector) = if (x != .0) vector.rotateAroundX(x) else vector.rotateAroundZ(z)
}

private fun box(x: Number, y: Number, z: Number, x2: Number, y2: Number, z2: Number) =
    BoundingBox(x.toDouble(), y.toDouble(), z.toDouble(), x2.toDouble(), y2.toDouble(), z2.toDouble())

// Element bounds in model pixels from elitecreatures/{forest,restaurant}_decoration_v1.
// Grouping by element rotation keeps the spaces between the legs, supports and handles clickable through.
private val shapes = mapOf(
    KitchenStation.POT to StationShape(.08125, Vector(.01015625, -.03671875, .0), true,
        Pieces(null, .0, .0,
            box(3, 0, 11, 6, 1, 14), box(-7, 0, 2, -4, 2, 5),
            box(4, 0, 2, 7, 2, 5), box(-8, 0, 11, -5, 2, 14),
            box(5, 0, 8, 8, 2, 11), box(2, 0, 1, 4, 1, 3),
            box(-6, 0, 5, -4, 1, 7), box(-5, 0, 12, -3, 1, 14),
            box(-3, 0, 13, -1, 2, 15), box(-4, 0, 1, -2, 2, 3),
            box(-2, 0, 2, 2, 1, 4), box(-1, 0, 13, 3, 1, 15),
            box(4, 0, 5, 6, 1, 9), box(-8, 0, 7, -6, 1, 11),
            box(-6, 0, 2, 6, 0, 14), box(10, 0, 7, 12, 20, 9),
            box(-14, 22, 7, 14, 24, 9), box(14, 23, 7, 16, 25, 9),
            box(10, 22, 9, 12, 25, 11), box(10, 20, 6, 12, 22, 10),
            box(-12, 22, 9, -10, 25, 11), box(-12, 22, 5, -10, 25, 7),
            box(10, 22, 5, 12, 25, 7), box(-12, 20, 6, -10, 22, 10),
            box(-12, 0, 7, -10, 20, 9), box(-16, 23, 7, -14, 25, 9),
            box(-5, 16, 3, 5, 18, 5), box(-5, 16, 11, 5, 18, 13),
            box(3, 16, 5, 5, 18, 11), box(-5, 16, 5, -3, 18, 11),
            box(-4, 14, 4, 4, 16, 12), box(-5, 12, 3, 5, 14, 13),
            box(-5, 5, 3, 5, 7, 13), box(-6, 7, 2, 6, 12, 14),
            box(-0.5, 18, 4, 0.5, 24, 5), box(-0.5, 18, 11, 0.5, 24, 12),
            box(-0.5, 24, 4, 0.5, 25, 12),
        ),
    ),
    KitchenStation.TABLE to StationShape(.0609375, Vector(.0, -.01640625, .0), false,
        Pieces(null, .0, .0,
            box(-15, 7, 1, 15, 16, 15), box(-16, 10, -2, 16, 16, 1),
            box(-16, 7, -1, 16, 10, 2), box(-16, 5, 1, 16, 7, 4),
            box(-16, 5, 12, 16, 7, 15), box(-16, 7, 14, 16, 10, 17),
            box(-16, 10, 15, 16, 16, 18), box(-16, 4, 4, 16, 7, 12),
            box(-12, 1.5, 6, -8, 4, 10), box(-9, 2, 7, 9, 4, 9),
            box(-11, 2, 2, -9, 4, 14), box(8, 1.5, 6, 12, 4, 10),
            box(9, 2, 2, 11, 4, 14),
        ),
        Pieces(Vector(-9, 0, 2), 22.5, .0,
            box(-12, -1, -1, -8, 5, 2), box(-13, 3, -2, -7, 6, 3),
            box(8, -1, -1, 12, 5, 2), box(7, 3, -2, 13, 6, 3),
        ),
        Pieces(Vector(-9, 0, 14), -22.5, .0,
            box(8, -1, 14, 12, 5, 17), box(7, 3, 13, 13, 6, 18),
            box(-13, 3, 13, -7, 6, 18), box(-12, -1, 14, -8, 5, 17),
        ),
        Pieces(Vector(0, 9, -1), 22.5, .0,
            box(0, 9, -4, 2, 11, -1), box(1, 8, -7, 1, 12, -4),
        ),
        Pieces(Vector(0, 9, 17), -45.0, .0,
            box(5, 7, 19, 5, 11, 22), box(4, 8, 16, 6, 10, 19),
        ),
    ),
    KitchenStation.GRILL to StationShape(.065, Vector(-.00203125, .98703125, -.01015625), false,
        Pieces(null, .0, .0,
            box(-13, -8, 0, 13, -3, 16), box(-13, -3, -1, 13, 0, 2),
            box(-13, -3, 14, 13, 0, 17), box(12, -6, 5, 16, 1, 11),
            box(-16, -6, 5, -12, 1, 11), box(13, -3, -1, 15, 0, 17),
            box(-15, -3, -1, -13, 0, 17), box(7, -16, -1, 13, -13, 5),
            box(8, -13, 0, 12, -10, 5), box(8, -13, 11, 12, -10, 16),
            box(7, -16, 11, 13, -13, 17), box(8, -10, 1, 12, -8, 15),
            box(8, -11, 5, 12, -10, 11), box(-13, -16, -1, -7, -13, 5),
            box(-13, -16, 11, -7, -13, 17), box(-12, -13, 11, -8, -10, 16),
            box(-12, -13, 0, -8, -10, 5), box(-12, -10, 1, -8, -8, 15),
            box(-12, -11, 5, -8, -10, 11), box(8, -2, 2, 10, 0, 14),
            box(2, -2, 2, 4, 0, 14), box(-4, -2, 2, -2, 0, 14),
            box(-10, -2, 2, -8, 0, 14), box(13, 1, 7, 15, 8, 9),
            box(13, 7, 6, 15, 10, 7), box(13, 7, 9, 15, 10, 10),
            box(-15, 7, 9, -13, 10, 10), box(-15, 7, 6, -13, 10, 7),
            box(-15, 1, 7, -13, 8, 9), box(-16, 8, 7, 16, 10, 9),
            box(16, 8, 7, 18, 14, 9), box(18, 12, 7, 20, 14, 9),
            box(20, 11.5, 6.5, 25, 14.5, 9.5), box(-6, 3, 2, 6, 18, 14),
            box(-11, 4, 3, -6, 15, 13), box(6, 4, 3, 11, 14, 13),
        ),
        Pieces(Vector(8, -11, -2), .0, -22.5,
            box(-1, -11, 4, 8, -9, 12),
        ),
        Pieces(Vector(-8, -11, -2), .0, 22.5,
            box(-8, -11, 4, 1, -9, 12),
        ),
    ),
)

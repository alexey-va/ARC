package ru.arc.weaving

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.event.EventPriority
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import ru.arc.core.BukkitEventBus
import ru.arc.core.EventScope
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.scene.PaperSpatialSpace

/** Main-thread ownership of the temporary native passenger links for placed thrones. */
internal class ThroneSeats(
    private val plugin: Plugin,
    private val changed: (Block) -> Unit = {},
) : AutoCloseable {
    private class Ride(val base: Block, val rider: Player, val carrier: ArmorStand)

    private val rides = mutableSetOf<Ride>()
    private val leaving = mutableMapOf<Block, Player>()
    private val events = EventScope(BukkitEventBus(plugin))
    private val tasks = LifecycleTaskScope(initiallyActive = false)
    private val space = PaperSpatialSpace()
    private var running = false

    fun start() {
        if (running) return
        tasks.activate()
        events.on<EntityMountEvent>(EventPriority.HIGHEST, ignoreCancelled = true) { event ->
            if (rides.any { ride ->
                    event.mount == ride.rider || event.entity == ride.carrier ||
                        (event.mount == ride.carrier && event.entity != ride.rider)
                }) event.isCancelled = true
        }
        events.on<EntityDismountEvent>(EventPriority.MONITOR, ignoreCancelled = true) { event ->
            val rider = event.entity as? Player ?: return@on
            val ride = rideOf(rider) ?: return@on
            if (event.dismounted != ride.carrier) return@on
            // Paper finishes the native unlink and positions the rider after this event returns.
            tasks.runLater(1) { if (rider.vehicle != ride.carrier) remove(ride, waitForExit = true) }
        }
        events.on<EntityRemoveEvent>(EventPriority.MONITOR) { event ->
            if (event.entity is ArmorStand) {
                val ride = rides.firstOrNull { it.carrier == event.entity } ?: return@on
                rides.remove(ride)
                changed(ride.base)
            }
        }
        events.on<PlayerQuitEvent>(EventPriority.MONITOR) { detach(it.player) }
        events.on<PlayerDeathEvent>(EventPriority.MONITOR, ignoreCancelled = true) { detach(it.entity) }
        events.on<PlayerChangedWorldEvent>(EventPriority.MONITOR) { detach(it.player) }
        running = true
    }

    fun sit(player: Player, base: Block, facing: BlockFace): Boolean {
        if (!running || occupied(base) || rideOf(player) != null || !canMount(player, base)) return false
        if (!facing.isCartesian || facing.modY != 0) return false
        val yaw = facing.throneYaw
        val world = base.world
        // The marker's passenger attachment is its origin. At default scale Paper puts the
        // rider's feet 0.6 blocks below it and places the feet at the marker on native dismount.
        val seat = Location(world, base.x + 0.5 + facing.modX * .06, base.y + 1.07, base.z + 0.5 + facing.modZ * .06, yaw, 0f)
        return sitAt(player, base, seat)
    }

    /** Separate physical piano stools can be occupied at the same time. */
    fun sitAt(player: Player, base: Block, seat: Location): Boolean {
        if (!running || rideOf(player) != null || !canMount(player, base) || seat.world != base.world ||
            !base.world.isChunkLoaded(seat.blockX shr 4, seat.blockZ shr 4) ||
            rides.any { it.base == base && it.carrier.location.distanceSquared(seat) < .64 } ||
            !clearFor(player, base, seat)
        ) return false
        val yaw = seat.yaw
        val carrier = base.world.createEntity(seat, ArmorStand::class.java).apply {
            isMarker = true
            isVisible = false
            isPersistent = false
            isInvulnerable = true
            isCollidable = false
            setGravity(false)
            setCanMove(false)
        }
        val ride = Ride(base, player, carrier)
        rides.add(ride)
        var mounted = false
        try {
            if (!carrier.spawnAt(seat) || !carrier.isValid || !carrier.isEmpty) return false
            if (ride !in rides || !canMount(player, base)) return false
            if (!carrier.addPassenger(player) || player.vehicle != carrier || !carrier.isValid || ride !in rides) return false
            player.setRotation(yaw, player.pitch)
            mounted = true
            leaving.remove(base)
            changed(base)
            return true
        } finally {
            if (!mounted) {
                rides.remove(ride)
                discard(ride)
            }
        }
    }

    private fun canMount(player: Player, base: Block): Boolean =
        base.type == Material.BARREL && player.world == base.world && player.isOnline && !player.isDead &&
            player.gameMode != GameMode.SPECTATOR && !player.isSneaking && !player.isInsideVehicle && player.passengers.isEmpty()

    private fun clearFor(player: Player, base: Block, seat: Location): Boolean {
        val scale = player.getAttribute(Attribute.SCALE)?.value ?: 1.0
        val radius = 0.3 * scale
        // Keep the part of the rider below the cushion within the barrel's own footprint.
        if (radius > 0.5) return false
        val floor = if (seat.blockX == base.x && seat.blockZ == base.z) base.y + 1.0
            else maxOf(base.y.toDouble(), seat.y - .6)
        val standing = BoundingBox(seat.x - radius, floor, seat.z - radius,
            seat.x + radius, seat.y + 1.8 * scale, seat.z + radius)
        val upper = base.getRelative(BlockFace.UP)
        return upper.isEmpty && upper.getRelative(BlockFace.UP).isEmpty &&
            space.clearBounds(base.world, standing, player) &&
            space.rayClear(player, player.eyeLocation.toVector(), seat.toVector())
    }

    fun occupied(base: Block): Boolean = rides.any { it.base == base }

    fun hideFigure(base: Block) = occupied(base) || base in leaving

    fun remove(base: Block) {
        leaving.remove(base)
        rides.filter { it.base == base }.forEach { remove(it) }
    }

    private fun rideOf(player: Player): Ride? = rides.firstOrNull { it.rider == player }

    private fun detach(player: Player) {
        rideOf(player)?.let { remove(it) }
    }

    private fun remove(ride: Ride, waitForExit: Boolean = false) {
        if (!rides.remove(ride)) return
        discard(ride)
        if (!running) return
        // Native dismount leaves the player standing on the cushion. Do not draw the statue over them.
        if (waitForExit) {
            leaving[ride.base] = ride.rider
            tasks.runLater(5) { restore(ride.base, ride.rider) }
        } else changed(ride.base)
    }

    private fun restore(base: Block, rider: Player) {
        if (leaving[base] !== rider) return
        val at = rider.location
        if (rider.isOnline && !rider.isDead && at.world == base.world && at.blockX == base.x &&
            at.blockZ == base.z && at.y in base.y.toDouble()..(base.y + 2.8)
        ) {
            tasks.runLater(10) { restore(base, rider) }
            return
        }
        leaving.remove(base)
        changed(base)
    }

    private fun discard(ride: Ride) {
        if (ride.carrier.isValid) ride.carrier.remove()
        if (ride.rider.vehicle == ride.carrier) ride.rider.leaveVehicle()
    }

    override fun close() {
        running = false
        events.unregisterAll()
        tasks.cancelAll()
        leaving.clear()
        rides.toList().forEach { remove(it) }
    }
}

package ru.arc.hooks

import com.Zrips.CMI.Modules.Animations.AnimationManager
import com.Zrips.CMI.events.CMIPlayerSitEvent
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Bisected
import org.bukkit.block.data.type.Stairs
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause
import org.bukkit.util.BoundingBox
import ru.arc.paper.scene.PaperSpatialSpace
import java.util.UUID
import kotlin.math.abs

/** CMI's stair stand is buried in the floor. Use one collision-free native exit, with no delayed teleport. */
internal class CmiStairExitListener(
    private val animations: () -> AnimationManager,
    private val space: PaperSpatialSpace = PaperSpatialSpace(),
) : Listener {
    private data class Seat(val chair: AnimationManager.Chair, val entry: Location)
    private data class Exit(val tick: Int, val native: Location, val safe: Location)

    private val seats = mutableMapOf<UUID, Seat>()
    private val exits = mutableMapOf<UUID, Exit>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onSit(event: CMIPlayerSitEvent) {
        val player = event.player
        val chair = event.chair ?: return
        val at = chair.chairLoc ?: return
        // Block seats have a block origin. CMI also uses Chair for /sit at an arbitrary location.
        if (at.world != player.world || at != at.toBlockLocation() || player.hasMetadata("NPC")) return
        val stairs = at.block.blockData as? Stairs ?: return
        if (stairs.half != Bisected.Half.BOTTOM) return
        val entry = player.location
        if (destination(player, at.block, stairs.facing, entry) == null) {
            event.isCancelled = true
            return
        }
        // CMI assigns the entity on this same Chair after the sit event.
        seats[player.uniqueId] = Seat(chair, entry)
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    fun onDismount(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        val seat = seats[player.uniqueId] ?: return
        val carrier = event.dismounted
        if (seat.chair.ent != carrier) return
        seats.remove(player.uniqueId)
        if (!player.isOnline || player.isDead || player.world != carrier.world) return
        val manager = animations()
        if (manager.getChair(player) != carrier) return
        val at = seat.chair.chairLoc
        if (at.world != player.world || !at.isChunkLoaded) return
        val stair = at.block
        val data = stair.blockData as? Stairs ?: return
        val safe = destination(player, stair, data.facing, seat.entry) ?: return
        val native = carrier.location.apply { y = carrier.boundingBox.maxY }

        // Must precede CMI's NORMAL listener. The final false releases its chair and stand
        // without scheduling a second PLUGIN teleport into the step one tick later.
        manager.removePlayerFromChair(player, false, false, false)
        exits[player.uniqueId] = Exit(Bukkit.getCurrentTick(), native, safe)
    }

    @EventHandler(priority = EventPriority.LOW)
    fun onTeleport(event: PlayerTeleportEvent) {
        val exit = exits.remove(event.player.uniqueId) ?: return
        if (event.isCancelled || event.cause != TeleportCause.DISMOUNT || exit.tick != Bukkit.getCurrentTick()) return
        val to = event.to
        if (to.world != exit.native.world || to.distanceSquared(exit.native) > 1e-6) return
        event.to = exit.safe.apply { yaw = to.yaw; pitch = to.pitch }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        val player = event.entity as? Player ?: return
        exits.remove(player.uniqueId)
        if (seats[player.uniqueId]?.chair?.ent != event.mount) seats.remove(player.uniqueId)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        seats.remove(event.player.uniqueId)
        exits.remove(event.player.uniqueId)
    }

    private fun destination(player: Player, stair: Block, facing: BlockFace, entry: Location): Location? {
        val world = stair.world
        val scale = player.getAttribute(Attribute.SCALE)?.value ?: 1.0
        val radius = 0.3 * scale
        val height = 1.8 * scale

        fun standing(at: Location): Boolean {
            val body = BoundingBox(at.x - radius, at.y, at.z - radius, at.x + radius, at.y + height, at.z + radius)
            if (!world.worldBorder.isInside(at) || !space.clearBounds(world, body, player)) return false
            return (body.min.blockY..body.max.blockY).all { y ->
                val block = world.getBlockAt(at.blockX, y, at.blockZ)
                !block.isLiquid && block.type !in HAZARDS
            }
        }

        // Prefer a supported place in front, then either side, without stepping down into a hole.
        val center = stair.location.add(0.5, 0.0, 0.5)
        val front = facing.oppositeFace
        for ((dx, dz) in listOf(front.modX to front.modZ, front.modZ to -front.modX, -front.modZ to front.modX)) {
            val at = center.clone().add(dx.toDouble(), 0.0, dz.toDouble())
            if (!space.known(world, BoundingBox.of(at, radius, 1.0, radius), player)) continue
            for (y in stair.y downTo stair.y - 1) {
                val floor = world.getBlockAt(at.blockX, y, at.blockZ)
                if (floor.isLiquid || floor.type in HAZARDS) continue
                val top = floor.collisionShape.boundingBoxes
                    .filter { it.minX <= 0.5 && it.maxX >= 0.5 && it.minZ <= 0.5 && it.maxZ >= 0.5 }
                    .maxOfOrNull { it.maxY + y } ?: continue
                if (top !in center.y..center.y + 0.5) break
                at.y = top
                if (standing(at)) return at
            }
        }
        val above = center.clone().add(0.0, 1.0, 0.0)
        if (standing(above)) return above
        // Revalidate the approach point if the player clicked a recessed chair.
        if (entry.world != world || entry.distanceSquared(center) > 16.0 || entry.y < center.y || !standing(entry)) return null
        val support = entry.clone().subtract(0.0, 0.01, 0.0).block
        if (support.type in HAZARDS || support.isLiquid) return null
        return entry.takeIf { support.collisionShape.boundingBoxes.any { box ->
            abs(support.y + box.maxY - entry.y) < 1e-5 &&
                entry.x - support.x in box.minX..box.maxX && entry.z - support.z in box.minZ..box.maxZ
        } }
    }

    private companion object {
        val HAZARDS = setOf(Material.LAVA, Material.MAGMA_BLOCK, Material.FIRE, Material.SOUL_FIRE, Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE, Material.CACTUS, Material.SWEET_BERRY_BUSH, Material.POWDER_SNOW, Material.WITHER_ROSE,
            Material.NETHER_PORTAL, Material.END_PORTAL, Material.END_GATEWAY)
    }
}

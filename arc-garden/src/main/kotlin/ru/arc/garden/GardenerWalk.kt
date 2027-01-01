package ru.arc.garden

import io.papermc.paper.event.entity.EntityKnockbackEvent
import io.papermc.paper.event.entity.EntityPortalReadyEvent
import io.papermc.paper.event.player.PlayerTradeEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockSupport
import org.bukkit.block.data.Waterlogged
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.entity.Vehicle
import org.bukkit.entity.Villager
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityBreedEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityCombustEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityDropItemEvent
import org.bukkit.event.entity.EntityInteractEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.EntityPortalEvent
import org.bukkit.event.entity.EntityPotionEffectEvent
import org.bukkit.event.entity.EntityTargetEvent
import org.bukkit.event.entity.EntityTeleportEvent
import org.bukkit.event.entity.EntityTransformEvent
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.entity.VillagerAcquireTradeEvent
import org.bukkit.event.entity.VillagerCareerChangeEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.vehicle.VehicleEnterEvent
import org.bukkit.inventory.MerchantInventory
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.BoundingBox
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** One four-tick visual update. No chunk tickets, independent tasks or access to harvest state. */
internal class GardenerWalk(private val owner: Player, private val home: Location) : AutoCloseable {
    private var actor: Villager? = null
    private var closed = false
    private var heading = (home.yaw / 90f).roundToInt().mod(4)
    private var quarters = 0
    private var returning = false
    private var pause = 0

    private val present get() = actor?.takeIf { it.isValid && !it.isDead }
    val entityId: UUID? get() = present?.uniqueId
    val location: Location? get() = present?.location

    fun update() {
        if (closed) return
        if (!owner.isOnline || !home.isWorldLoaded || home.world !== owner.world ||
            !owner.world.isChunkLoaded(home.blockX shr 4, home.blockZ shr 4)) {
            dismiss()
            return
        }
        val farmer = present
        if (farmer == null) {
            if (canStand(owner, home)) spawn()
            return
        }
        val at = farmer.location
        if (at.world !== home.world || at.distanceSquared(position(quarters)) > 1e-8 || !canStand(owner, at)) {
            dismiss()
            return
        }
        if (pause > 0) {
            if (--pause == 0) face(farmer, at.yaw, 0f)
            return
        }
        val yaw = Location.normalizeYaw(heading * 90f + if (returning) 180f else 0f)
        val turn = Location.normalizeYaw(yaw - at.yaw)
        if (abs(turn) > 45f) {
            face(farmer, at.yaw + turn.coerceIn(-45f, 45f), 0f)
            return
        }
        val step = if (returning) -1 else 1
        val next = quarters + step
        val to = position(next).apply { this.yaw = yaw }
        // A 0.6-wide villager overlaps both cells at every intermediate quarter step.
        // On leaving a centre, check the new column once before the toes enter it.
        if ((quarters % 4 == 0 && !canStand(owner, position(quarters + 4 * step))) ||
            !GardenerGuard.step(farmer, to)) {
            turnAround(farmer, at)
            return
        }
        quarters = next
        farmer.bodyYaw = yaw
        if (quarters == 0 || quarters == 12) turnAround(farmer, to)
    }

    fun wave(target: Location) {
        val farmer = present ?: return
        if (!owner.isOnline || !target.isWorldLoaded || target.world !== farmer.world) return
        val eye = farmer.eyeLocation
        val delta = target.toVector().subtract(eye.toVector())
        if (delta.lengthSquared() > 1e-6) eye.direction = delta
        // The villager model folds its arms. Keep a short nod visible even at eye level.
        face(farmer, eye.yaw, if (abs(eye.pitch) < 8f) 12f else eye.pitch.coerceIn(-22f, 30f))
        farmer.swingMainHand()
        pause = 4
    }

    private fun spawn() {
        quarters = 0
        returning = false
        pause = 3
        val at = position(0).apply { yaw = Location.normalizeYaw(heading * 90f) }
        actor = owner.world.spawn(at, Villager::class.java, false) { villager ->
            villager.persistentDataContainer.set(marker, PersistentDataType.BYTE, 1.toByte())
            villager.isPersistent = false
            villager.isInvulnerable = true
            villager.isSilent = true
            villager.isCollidable = false
            villager.setGravity(false)
            villager.setNoPhysics(true)
            villager.setAI(false)
            villager.isAware = false
            villager.setAdult()
            villager.setBreed(false)
            villager.ageLock = true
            villager.villagerType = Villager.Type.PLAINS
            villager.profession = Villager.Profession.FARMER
            villager.canPickupItems = false
            villager.inventory.clear()
            villager.recipes = emptyList()
            villager.isCustomNameVisible = false
            villager.portalCooldown = Int.MAX_VALUE
            villager.bodyYaw = at.yaw
        }.takeIf { it.isValid }
    }

    private fun position(q: Int): Location {
        val face = directions[heading]
        return home.clone().apply { pitch = 0f }.add(face.modX * q / 4.0, 0.0, face.modZ * q / 4.0)
    }

    private fun turnAround(farmer: Villager, at: Location) {
        if (quarters == 0) {
            heading = (heading + 1) % directions.size
            returning = false
        } else {
            returning = quarters == 12 || !returning
        }
        face(farmer, at.yaw + 30f, 12f)
        if (heading % 2 == 0) farmer.swingMainHand()
        pause = 4
    }

    private fun face(farmer: Villager, yaw: Float, pitch: Float) {
        farmer.setRotation(Location.normalizeYaw(yaw), pitch)
        farmer.bodyYaw = Location.normalizeYaw(yaw)
    }

    private fun dismiss() {
        actor?.remove()
        actor = null
    }

    override fun close() {
        closed = true
        dismiss()
    }

    companion object {
        private val marker = NamespacedKey("arcgarden", "visual_gardener")
        private val directions = arrayOf(BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH, BlockFace.EAST)

        fun isWorker(entity: Entity): Boolean = entity is Villager &&
            entity.persistentDataContainer.get(marker, PersistentDataType.BYTE) == 1.toByte()

        fun canStand(player: Player, feet: Location): Boolean {
            if (!player.isOnline || !feet.isWorldLoaded || feet.world !== player.world ||
                !feet.x.isFinite() || !feet.z.isFinite() || feet.y != feet.blockY.toDouble()) return false
            val world = player.world
            val y = feet.blockY
            if (y <= world.minHeight || y >= world.maxHeight - 1) return false
            val border = world.worldBorder
            if (!border.isInside(feet.clone().add(-.3, 0.0, -.3)) ||
                !border.isInside(feet.clone().add(.3, 0.0, .3))) return false
            val xs = floor(feet.x - .3).toInt()..floor(feet.x + .3).toInt()
            val zs = floor(feet.z - .3).toInt()..floor(feet.z + .3).toInt()
            for (x in xs) for (z in zs) {
                if (!world.isChunkLoaded(x shr 4, z shr 4)) return false
                val base = world.getBlockAt(x, y - 1, z)
                if (!base.type.isSolid || base.type == Material.FARMLAND || base.type == Material.DIRT_PATH ||
                    base.type == Material.MAGMA_BLOCK || base.type == Material.CACTUS || base.type == Material.SOUL_SAND ||
                    (base.type == Material.NOTE_BLOCK && GardenModels.pot(base.location) != null)) return false
                val data = base.blockData
                if ((data is Waterlogged && data.isWaterlogged) ||
                    !data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)) return false
                for (dy in -1..1) {
                    val block = if (dy == -1) base else world.getBlockAt(x, y + dy, z)
                    if ((dy >= 0 && !block.type.isAir) || !GardenAccess.allowed(player, block.location)) return false
                }
            }
            // ItemsAdder can anchor a zero-sized display exactly at the lower face of the cell.
            val body = BoundingBox(xs.first.toDouble(), feet.y - .01, zs.first.toDouble(),
                xs.last + 1.0, feet.y + 1.95, zs.last + 1.0)
            return world.getNearbyEntities(body) {
                it is ItemDisplay || it is BlockDisplay || it is Interaction || it is ArmorStand || it is Vehicle
            }.isEmpty()
        }
    }
}

/** Only this walk's checked, synchronous step may relocate a worker. */
internal object GardenerGuard : Listener {
    private var moving: Pair<Villager, Location>? = null

    fun step(farmer: Villager, to: Location): Boolean {
        val previous = moving
        moving = farmer to to.clone()
        return try { farmer.teleport(to) } finally { moving = previous }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun teleport(event: EntityTeleportEvent) {
        if (!GardenerWalk.isWorker(event.entity)) return
        val expected = moving
        val to = event.to
        if (expected == null || expected.first !== event.entity || to == null ||
            to.world !== expected.second.world || to.distanceSquared(expected.second) > 1e-8) event.isCancelled = true
    }

    private fun stop(event: Cancellable, entity: Entity?) {
        if (entity != null && GardenerWalk.isWorker(entity)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun click(event: PlayerInteractEntityEvent) = stop(event, event.rightClicked)
    @EventHandler(priority = EventPriority.HIGHEST)
    fun clickAt(event: PlayerInteractAtEntityEvent) = stop(event, event.rightClicked)
    @EventHandler(priority = EventPriority.HIGHEST)
    fun attack(event: PrePlayerAttackEntityEvent) = stop(event, event.attacked)
    @EventHandler fun damage(event: EntityDamageEvent) = stop(event, event.entity)
    @EventHandler fun knockback(event: EntityKnockbackEvent) = stop(event, event.entity)
    @EventHandler fun burn(event: EntityCombustEvent) = stop(event, event.entity)
    @EventHandler fun effect(event: EntityPotionEffectEvent) = stop(event, event.entity)
    @EventHandler fun transform(event: EntityTransformEvent) = stop(event, event.entity)
    @EventHandler fun change(event: EntityChangeBlockEvent) = stop(event, event.entity)
    @EventHandler fun interact(event: EntityInteractEvent) = stop(event, event.entity)
    @EventHandler fun pickup(event: EntityPickupItemEvent) = stop(event, event.entity)
    @EventHandler fun drop(event: EntityDropItemEvent) = stop(event, event.entity)
    @EventHandler fun leash(event: PlayerLeashEntityEvent) = stop(event, event.entity)
    @EventHandler fun board(event: VehicleEnterEvent) = stop(event, event.entered)
    @EventHandler fun portal(event: EntityPortalEvent) = stop(event, event.entity)
    @EventHandler fun portalReady(event: EntityPortalReadyEvent) = stop(event, event.entity)
    @EventHandler fun profession(event: VillagerCareerChangeEvent) = stop(event, event.entity)
    @EventHandler fun offer(event: VillagerAcquireTradeEvent) = stop(event, event.entity)
    @EventHandler fun purchase(event: PlayerTradeEvent) = stop(event, event.merchant)
    @EventHandler fun trade(event: InventoryOpenEvent) = stop(event, (event.inventory as? MerchantInventory)?.merchant as? Entity)

    @EventHandler
    fun target(event: EntityTargetEvent) {
        stop(event, event.entity)
        stop(event, event.target)
    }

    @EventHandler
    fun breed(event: EntityBreedEvent) {
        stop(event, event.mother)
        stop(event, event.father)
    }

    @EventHandler
    fun mount(event: EntityMountEvent) {
        stop(event, event.entity)
        stop(event, event.mount)
    }

    @EventHandler
    fun death(event: EntityDeathEvent) {
        if (!GardenerWalk.isWorker(event.entity)) return
        event.drops.clear()
        event.droppedExp = 0
    }
}

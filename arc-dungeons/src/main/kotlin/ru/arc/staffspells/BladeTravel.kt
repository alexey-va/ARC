package ru.arc.staffspells

import com.magmaguy.elitemobs.instanced.InstancePlayerMovement
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.WorldBorder
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.data.Openable
import org.bukkit.block.data.Waterlogged
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow

/** Synchronous, ground-to-ground movement. Each step is checked against the live world. */
internal object BladeTravel {
    private const val DASH_RANGE = 5.0
    private const val LEAP_RANGE = 2.4
    private const val EPSILON = 1e-6
    private const val MIN_STEP = 0.1
    // Tick one starts on ordinary ground (.6 friction), followed by twelve steps with air drag.
    private val horizontalTravel = 1.0 + .6 * .91 * (1.0 - .91.pow(12)) / (1.0 - .91)

    private enum class Move { PLAN, DASH, LEAP }

    fun safeEnd(player: Player, from: Location, toward: Location): Location? {
        if (!grounded(player)) return null
        return path(player, from, toward, Move.PLAN)
    }

    fun dash(player: Player, to: Location): Boolean {
        if (!grounded(player)) return false
        val end = path(player, player.location, to, Move.DASH) ?: return false
        // The native scope authorizes only this destination and retains other plugins' vetoes.
        if (!InstancePlayerMovement.teleportWithinWorld(player, end.clone(), PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            return false
        }
        val arrived = player.location
        return arrived.world === end.world && arrived.distanceSquared(end) <= EPSILON * EPSILON
    }

    fun leap(player: Player, to: Location): Boolean {
        if (!grounded(player) || player.hasPotionEffect(PotionEffectType.LEVITATION) ||
            player.hasPotionEffect(PotionEffectType.SLOW_FALLING)) return false
        val gravity = player.getAttribute(Attribute.GRAVITY)?.value ?: return false
        if (!gravity.isFinite() || abs(gravity - 0.08) > EPSILON) return false
        val from = player.location
        val end = path(player, from, to, Move.LEAP) ?: return false
        // Vanilla vY=(vY-.08)*.98 peaks at +1.452 on tick 6 and lands on tick 13.
        player.velocity = Vector((end.x - from.x) / horizontalTravel, 0.455, (end.z - from.z) / horizontalTravel)
        return true
    }

    @Suppress("DEPRECATION") // The client ground flag is only a veto. We also verify actual collision support.
    private fun grounded(player: Player): Boolean =
        Bukkit.isPrimaryThread() && player.isOnline && player.isValid && !player.isDead &&
            player.gameMode != GameMode.SPECTATOR && player.isOnGround && player.hasGravity() &&
            !player.isFlying && !player.isGliding && !player.isRiptiding && !player.isSwimming &&
            !player.isSleeping && !player.isClimbing && !player.isInWater && !player.isInLava &&
            !player.isInsideVehicle && player.passengers.isEmpty()

    private fun path(player: Player, from: Location, toward: Location, move: Move): Location? {
        val world = player.world
        if (!from.isWorldLoaded || !toward.isWorldLoaded || from.world !== world || toward.world !== world ||
            maxOf(abs(from.x), abs(from.z), abs(toward.x), abs(toward.z)) > 30_000_000.0 ||
            !from.y.isFinite() || !toward.y.isFinite() || abs(toward.y - from.y) > EPSILON ||
            !from.yaw.isFinite() || !from.pitch.isFinite()) return null
        val distance = hypot(toward.x - from.x, toward.z - from.z)
        val leap = move == Move.LEAP
        val range = if (leap) LEAP_RANGE else DASH_RANGE
        if (!distance.isFinite() || distance < MIN_STEP || move != Move.PLAN && distance > range + EPSILON) return null
        val length = minOf(distance, range)
        val dx = (toward.x - from.x) * (length / distance)
        val dz = (toward.z - from.z) * (length / distance)
        val radius = maxOf(0.3, player.width / 2)
        val height = maxOf(1.8, player.height) + if (leap) 1.5 else 0.0
        if (radius !in 0.3..2.0 || !height.isFinite() ||
            from.y <= world.minHeight || from.y + height > world.maxHeight) return null
        val end = from.clone().add(dx, 0.0, dz)
        if (!world.worldBorder.contains(from, end, radius) ||
            player.worldBorder?.contains(from, end, radius) == false) return null

        // Intersect the segment with each block column expanded by the player's half-width.
        // This catches even a short diagonal corner crossing and reads each touched column once.
        val floorY = floor(from.y - EPSILON).toInt()
        val headY = ceil(from.y + height).toInt() - 1
        var clear = length
        val xs = floor(minOf(from.x, end.x) - radius).toInt() until ceil(maxOf(from.x, end.x) + radius).toInt()
        val zs = floor(minOf(from.z, end.z) - radius).toInt() until ceil(maxOf(from.z, end.z) + radius).toInt()
        for (x in xs) {
            val tx = crossing(from.x, dx, x, radius)
            for (z in zs) {
                val tz = crossing(from.z, dz, z, radius)
                val entry = maxOf(0.0, tx.start, tz.start)
                if (entry >= minOf(1.0, tx.endInclusive, tz.endInclusive)) continue
                if (!world.isChunkLoaded(x shr 4, z shr 4)) return null
                val support = world.getBlockAt(x, floorY, z)
                if (!support.supports(from.y - floorY, leap)) return null
                for (y in floorY + 1..headY) {
                    val block = world.getBlockAt(x, y, z)
                    if (block.type.isAir) continue
                    if (block.unsafe()) return null
                    if (!block.isPassable) {
                        if (move != Move.PLAN) return null
                        clear = minOf(clear, entry * length - 0.02)
                        break
                    }
                }
            }
        }
        if (clear < MIN_STEP) return null
        return if (clear == length) end else from.clone().add(dx * clear / length, 0.0, dz * clear / length)
    }

    private fun crossing(start: Double, delta: Double, block: Int, radius: Double): ClosedFloatingPointRange<Double> {
        if (delta == 0.0) return 0.0..1.0 // Only overlapping columns are enumerated.
        val a = (block - radius - start) / delta
        val b = (block + 1 + radius - start) / delta
        return minOf(a, b)..maxOf(a, b)
    }

    private fun WorldBorder.contains(from: Location, end: Location, radius: Double): Boolean {
        val origin = center
        val limit = size / 2 - radius
        return maxOf(abs(from.x - origin.x), abs(end.x - origin.x),
            abs(from.z - origin.z), abs(end.z - origin.z)) <= limit
    }

    private fun Block.supports(top: Double, leap: Boolean): Boolean {
        if (!isSolid || unsafe() || leap && type in irregularLaunch) return false
        // A flat top (including a slab) must span the whole column. No posts, steps or gaps.
        val boxes = collisionShape.boundingBoxes
        return boxes.none { it.maxY > top + EPSILON } && boxes.any {
            it.minX <= 0.0 && it.minZ <= 0.0 && it.maxX >= 1.0 && it.maxZ >= 1.0 && abs(it.maxY - top) <= EPSILON
        }
    }

    private fun Block.unsafe(): Boolean {
        if (isLiquid || type in hazards) return true
        val data = blockData
        return data is Openable || data is Waterlogged && data.isWaterlogged
    }

    private val irregularLaunch = setOf(
        Material.ICE, Material.PACKED_ICE, Material.BLUE_ICE, Material.FROSTED_ICE,
        Material.SLIME_BLOCK, Material.HONEY_BLOCK, Material.SOUL_SAND,
    )
    private val hazards = setOf(
        Material.LAVA, Material.WATER, Material.BUBBLE_COLUMN, Material.MAGMA_BLOCK, Material.CACTUS,
        Material.FIRE, Material.SOUL_FIRE, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.POWDER_SNOW,
        Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE, Material.POINTED_DRIPSTONE, Material.COBWEB,
        Material.NETHER_PORTAL, Material.END_PORTAL, Material.END_GATEWAY, Material.MOVING_PISTON,
    )
}

package ru.arc.garden

import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.block.data.Waterlogged
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.text.LocalizedMiniMessage
import kotlin.math.abs

/**
 * Paper main thread. The listener authorizes the clicked object and persists its tank.
 * [waterBed] resolves, authorizes and saves each loaded bed separately, including automatic passes.
 */
internal class GardenWater(
    tasks: LifecycleTaskScope,
    displays: PaperPacketDisplays?,
    private val messages: LocalizedMiniMessage,
    private val waterBed: (Player?, Location, Int) -> Boolean,
) {
    private val effects = GardenWaterEffects(tasks, displays)

    fun refill(player: Player, itemId: String?, hand: EquipmentSlot): Boolean {
        val can = GardenWaterCan.find(itemId) ?: return false
        val eye = player.eyeLocation
        val hit = player.world.rayTraceBlocks(eye, eye.direction, 5.0, FluidCollisionMode.ALWAYS) ?: return false
        val source = hit.hitBlock ?: return false
        if (source.type != Material.WATER && (source.blockData as? Waterlogged)?.isWaterlogged != true) return false
        val item = player.inventory.getItem(hand)
        val water = can.read(item) ?: return notice(player, "water-unreadable")
        if (water >= can.capacity) return notice(player, "water-can-full")
        val at = hit.hitPosition.toLocation(player.world).add(0.0, .3, 0.0)
        player.inventory.setItem(hand, can.update(item, water + 1, messages))
        player.sendActionBar(GardenWaterCan.bar(water + 1, can.capacity))
        effects.splash(at)
        sound(player, at, Sound.ITEM_BUCKET_EMPTY)
        return true
    }

    fun bed(player: Player, location: Location, bed: GardenBed, itemId: String?, hand: EquipmentSlot): Boolean {
        val id = itemId?.removePrefix("customcrops:")
        if (id == "soil_surveyor") {
            effects.inspect(player, location, bed)
            return true
        }
        val item = player.inventory.getItem(hand)
        if (item.type == Material.WATER_BUCKET) {
            if (bed.water >= GardenRules.MAX_WATER) return notice(player, "water-bed-full")
            if (!waterBed(player, location, BUCKET_WATER)) return true
            emptyBucket(player, hand, item)
            player.swingHand(hand)
            sound(player, location, Sound.ITEM_BUCKET_FILL)
            effects.wetBed(location)
            return true
        }
        val can = GardenWaterCan.find(id) ?: return false
        pour(player, hand, item, can) {
            if (bed.water >= GardenRules.MAX_WATER) {
                notice(player, "water-bed-full")
                return@pour false
            }
            if (!waterBed(player, location, 1)) return@pour false
            effects.wetBed(location)
            can.neighbours(player.location.yaw) { dx, dz ->
                val target = location.clone().add(dx.toDouble(), 0.0, dz.toDouble())
                if (waterBed(player, target, 1)) effects.wetBed(target)
            }
            true
        }
        return true
    }

    fun sprinkler(
        player: Player, location: Location, sprinkler: GardenSprinkler, itemId: String?, hand: EquipmentSlot,
    ): Boolean {
        val item = player.inventory.getItem(hand)
        val can = GardenWaterCan.find(itemId)
        if (can != null) {
            val filled = pour(player, hand, item, can) {
                if (sprinkler.water >= TANK) {
                    notice(player, "water-sprinkler-full")
                    return@pour false
                }
                sprinkler.water++
                true
            }
            if (!filled) return true
            fillTank(player, location)
        } else if (item.type == Material.WATER_BUCKET) {
            if (sprinkler.water >= TANK) {
                notice(player, "water-sprinkler-full")
            } else {
                sprinkler.water = (sprinkler.water + BUCKET_WATER).coerceAtMost(TANK)
                emptyBucket(player, hand, item)
                fillTank(player, location)
            }
        }
        if (player.isSneaking) sprinkle(location, sprinkler, player)
        effects.tank(player, location, sprinkler.water, TANK)
        return true
    }

    fun tick(location: Location, sprinkler: GardenSprinkler) = sprinkle(location, sprinkler, null)

    // Both layers include the centre. A bed can sit directly below the furniture.
    // Each run consumes one unit, including an empty field or a field of already wet beds.
    private fun sprinkle(location: Location, sprinkler: GardenSprinkler, actor: Player?) {
        if (sprinkler.water <= 0) return
        val radius = when (sprinkler.id) {
            "sprinkler_1", "sprinkler_2" -> 1
            "sprinkler_3" -> 2
            else -> return
        }
        sprinkler.water--
        for (dy in 0 downTo -1) for (dx in -radius..radius) for (dz in -radius..radius) {
            if (sprinkler.id == "sprinkler_1" && abs(dx) + abs(dz) > radius) continue
            waterBed(actor, location.clone().add(dx.toDouble(), dy.toDouble(), dz.toDouble()), 1)
        }
        effects.work(location)
    }

    private fun fillTank(player: Player, location: Location) {
        effects.splash(location.clone().add(.5, .7, .5))
        sound(player, location, Sound.ITEM_BUCKET_EMPTY)
    }

    /** Prepare the updated item before mutating any bed. One charge covers the whole footprint in either mode. */
    private inline fun pour(
        player: Player, hand: EquipmentSlot, item: ItemStack, can: GardenWaterCan, apply: () -> Boolean,
    ): Boolean {
        val water = can.read(item)
        if (water == null) {
            notice(player, "water-unreadable")
            return false
        }
        if (water == 0) {
            sound(player, player.location, Sound.ITEM_BUNDLE_INSERT)
            player.sendActionBar(messages.render("water-empty", values = mapOf("rmb" to GardenWaterCan.RMB)))
            return false
        }
        val spent = can.update(item, water - 1, messages)
        if (!apply()) return false
        player.inventory.setItem(hand, spent)
        player.sendActionBar(GardenWaterCan.bar(water - 1, can.capacity))
        sound(player, player.location, Sound.BLOCK_WATER_AMBIENT)
        return true
    }

    private fun emptyBucket(player: Player, hand: EquipmentSlot, item: ItemStack) {
        if (player.gameMode == GameMode.CREATIVE) return
        val empty = ItemStack(Material.BUCKET)
        if (item.amount == 1) {
            player.inventory.setItem(hand, empty)
        } else {
            player.inventory.setItem(hand, item.asQuantity(item.amount - 1))
            player.inventory.addItem(empty).values.forEach { player.world.dropItemNaturally(player.location, it) }
        }
    }

    private fun notice(player: Player, key: String): Boolean {
        player.sendActionBar(messages.render(key))
        return true
    }

    private fun sound(player: Player, at: Location, sound: Sound) =
        player.playSound(at, sound, SoundCategory.PLAYERS, 1f, 1f)

    private companion object {
        const val BUCKET_WATER = 3
        const val TANK = 4
    }
}

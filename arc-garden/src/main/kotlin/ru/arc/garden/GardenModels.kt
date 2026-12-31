package ru.arc.garden

import dev.lone.itemsadder.api.CustomBlock
import dev.lone.itemsadder.api.CustomFurniture
import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import kotlin.random.Random

internal const val DRY = "customcrops:dry_pot"
internal const val WET = "customcrops:wet_pot"
internal fun isPot(id: String?) = id == DRY || id == WET

/** Never remove or transform a neighbouring decoration. Both the exact cell and IA id must agree. */
internal object GardenModels {
    fun pot(at: Location): String? = if (at.block.type == Material.NOTE_BLOCK)
        CustomBlock.byAlreadyPlaced(at.block)?.namespacedID?.takeIf(::isPot) else null

    fun moisture(at: Location, water: Int): Boolean {
        val old = pot(at) ?: return false
        val id = if (water > 0) WET else DRY
        if (old == id) return true
        // The IA world index is authoritative even when two note blocks have equal vanilla data.
        CustomBlock.place(id, at) ?: return false
        return pot(at) == id
    }

    private fun centered(at: Location) = at.block.location.add(.5, 0.0, .5)
    fun find(at: Location, id: String): CustomFurniture? {
        val center = centered(at)
        val world = at.world ?: return null
        return world.getNearbyEntities(center, .49, .51, .49).asSequence()
            .filterIsInstance<ItemDisplay>()
            .filter { it.isValid && GardenPos(it.location) == GardenPos(at) }
            .mapNotNull { CustomFurniture.byAlreadySpawned(it) }
            .singleOrNull { it.namespacedID == id }
    }

    /** Repair an imported plant only if its exact cell contains no display. Do not duplicate a
     * mismatched, not-yet-loaded or ambiguous IA entity. The original plant remains authoritative. */
    fun restore(at: Location, id: String, placement: GardenPlacement): Boolean {
        if (!at.chunk.isEntitiesLoaded || !at.block.type.isAir) return false
        val center = centered(at)
        if (at.world.getNearbyEntities(center, .49, .51, .49).any {
                it is ItemDisplay && GardenPos(it.location) == GardenPos(at)
            }) return false
        if (placement.blocked(at, id) != null) return false
        return spawn(at, id, !id.startsWith("customcrops:hop_") && !id.startsWith("customcrops:sprinkler_"))
    }

    fun spawn(at: Location, id: String, randomRotation: Boolean): Boolean {
        val center = centered(at)
        if (randomRotation) center.yaw = Random.nextInt(8) * 45f
        val model = CustomFurniture.spawnPreciseNonSolid(id, center) ?: return false
        val root = model.entity
        if (root != null && root.isValid && GardenPos(root.location) == GardenPos(at) &&
            CustomFurniture.byAlreadySpawned(root)?.namespacedID == id) return true
        model.remove(false)
        return false
    }

    /** ItemsAdder can silently refuse to remove a model. Never award drops for a live root. */
    fun remove(model: CustomFurniture): Boolean {
        val root = model.entity ?: return false
        if (!root.isValid) return false
        model.remove(false)
        return !root.isValid
    }

    fun advance(at: Location, plant: GardenPlant, point: Int): Boolean {
        val rule = GardenRules.crops.getValue(plant.id)
        val current = rule.model(plant.point)
        val next = rule.model(point)
        if (next != current) {
            val model = find(at, current) ?: return false
            val root = model.entity ?: return false
            if (!CustomStack.isInRegistry(next)) return false
            try {
                model.replaceFurniture(next)
            } catch (_: NoSuchElementException) {
                return false
            }
            if (CustomFurniture.byAlreadySpawned(root)?.namespacedID != next) return false
        }
        plant.point = point
        return true
    }

    /** Resolve the entire harvest before changing the plant. A missing resource must yield nothing. */
    fun produce(bed: GardenBed, regrow: Boolean): List<ItemStack>? {
        val result = mutableListOf<ItemStack>()
        for (drop in GardenRules.drops(bed, regrow)) {
            val item = if (drop.itemId == "APPLE") ItemStack(Material.APPLE) else {
                val stack = CustomStack.getInstance(drop.itemId) ?: return null
                if (stack.namespacedID != drop.itemId) return null
                stack.itemStack.clone()
            }
            item.amount = drop.amount
            result.add(item)
        }
        return result
    }
}

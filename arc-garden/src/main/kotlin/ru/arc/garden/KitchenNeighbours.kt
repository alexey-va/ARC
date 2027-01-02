package ru.arc.garden

import dev.lone.itemsadder.api.CustomFurniture
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sign

private val furnitureTag = NamespacedKey("itemsadder", "placeable_behaviour_type")
private data class Neighbour(val at: Location, val title: String, val root: UUID? = null)

/** Only on an explicit inspection. Never bring in a missing chunk for a line of sight. */
internal fun kitchenClear(from: Location, to: Location): Boolean {
    val world = from.world ?: return false
    if (world !== to.world) return false
    for (x in (minOf(from.blockX, to.blockX) shr 4)..(maxOf(from.blockX, to.blockX) shr 4)) {
        for (z in (minOf(from.blockZ, to.blockZ) shr 4)..(maxOf(from.blockZ, to.blockZ) shr 4)) {
            if (!world.isChunkLoaded(x, z)) return false
        }
    }
    val delta = to.toVector().subtract(from.toVector())
    val distance = delta.length()
    return distance < .001 || world.rayTraceBlocks(from, delta, distance, FluidCollisionMode.NEVER, true) == null
}

/** Traverse the blocks under the seam, excluding the two endpoints. Do not cut through a closed corner. */
internal fun kitchenJoin(from: GardenPos, to: GardenPos, open: (GardenPos) -> Boolean): Boolean {
    val dx = to.x - from.x
    val dz = to.z - from.z
    if (to.y != from.y || dx * dx + dz * dz !in 1..16) return false
    var here = from
    // Distances to the next grid edges, in common units (no division for axis-aligned joins).
    var nextX = abs(dz)
    var nextZ = abs(dx)
    while (here != to) {
        val crossX = nextX <= nextZ
        val crossZ = nextZ <= nextX
        if (crossX && crossZ && !open(here.copy(x = here.x + dx.sign)) && !open(here.copy(z = here.z + dz.sign))) return false
        if (crossX) {
            here = here.copy(x = here.x + dx.sign)
            nextX += 2 * abs(dz)
        }
        if (crossZ) {
            here = here.copy(z = here.z + dz.sign)
            nextZ += 2 * abs(dx)
        }
        if (here != to && !open(here)) return false
    }
    return true
}

internal fun kitchenNeighbours(
    player: Player, at: Location, cooking: (UUID) -> KitchenBatch?, installed: (BrewCell) -> UUID? = { null },
): Boolean {
    val world = player.world
    if (!player.isOnline || player.isDead || at.world !== world || !gardenWorld(world) ||
        player.gameMode != GameMode.SURVIVAL && player.gameMode != GameMode.CREATIVE ||
        player.location.distanceSquared(at) > 36.0 || !GardenAccess.allowed(player, at)) return false
    val origin = at.toBlockLocation().add(.5, 1.08, .5)
    val eye = player.eyeLocation
    if (!GardenAccess.allowed(player, origin) || !kitchenClear(eye, origin)) return false
    val modules = mutableMapOf<GardenPos, Neighbour>()
    fun include(module: Neighbour) {
        val cell = GardenPos(module.at)
        if (cell.y != at.blockY || cell.x == at.blockX && cell.z == at.blockZ) return
        val top = module.at.toBlockLocation().add(.5, 1.08, .5)
        if (top.distanceSquared(origin) > 16.0 || !GardenAccess.allowed(player, module.at) ||
            !GardenAccess.allowed(player, top) || !kitchenClear(eye, top) || !kitchenClear(origin, top)) return
        modules[cell] = module
    }
    for (root in world.getNearbyEntities(at, 4.1, .5, 4.1) { it is ItemDisplay }) {
        if (!root.isValid || root.persistentDataContainer.get(furnitureTag, PersistentDataType.STRING) != "furniture") continue
        val location = root.location
        if (!world.isChunkLoaded(location.blockX shr 4, location.blockZ shr 4)) continue
        val furniture = CustomFurniture.byAlreadySpawned(root) ?: continue
        if (furniture.entity?.uniqueId != root.uniqueId) continue
        val station = KitchenStation.entries.find { it.furnitureId == furniture.namespacedID } ?: continue
        include(Neighbour(location, station.title, root.uniqueId))
    }
    for (dx in -4..4) for (dz in -4..4) {
        if (dx * dx + dz * dz !in 1..16) continue
        val x = at.blockX + dx
        val z = at.blockZ + dz
        if (!world.isChunkLoaded(x shr 4, z shr 4)) continue
        val block = world.getBlockAt(x, at.blockY, z)
        if (block.type != Material.BARREL) continue
        val station = BrewBlocks.station(block) ?: continue
        if (player.gameMode != GameMode.CREATIVE && BrewBlocks.demo(block)) continue
        val root = if (station.kitchen != null) installed(BrewCell(block.location)) ?: continue else null
        include(Neighbour(block.location, station.title, root))
    }

    val now = System.currentTimeMillis()
    val source = GardenPos(at)
    val links = mutableListOf<Pair<Neighbour, String?>>()
    for ((cell, module) in modules.entries.sortedBy { it.value.at.distanceSquared(at) }) {
        val joined = kitchenJoin(source, cell) { pos ->
            val base = pos.at(world)
            pos in modules || GardenAccess.allowed(player, base) && base.block.isPassable
        }
        if (!joined) continue
        val order = if (module.root == null) BrewReceipt.nearby(player, module.at) else {
            cooking(module.root)?.takeIf { it.owner == player.uniqueId }?.let {
                val remaining = it.left(now)
                it.recipe.title + when {
                    remaining > 0 -> " · $remaining с"
                    it.next != null -> " → ${it.next?.title}"
                    else -> " · Готово"
                }
            }
        }
        links += module to order
    }
    if (links.isEmpty()) return false
    val own = links.filter { it.second != null }
    val shown = own.ifEmpty { links.distinctBy { it.first.title } }
    var message = if (own.isEmpty()) "Рядом · " else ""
    for ((index, link) in shown.withIndex()) {
        val (module, order) = link
        val label = order ?: module.title
        if (index > 0 && message.length + label.length > 45) {
            message += " · ещё ${shown.size - index}"
            break
        }
        if (index > 0) message += "   •   "
        message += label
        val delta = module.at.toBlockLocation().add(.5, 1.08, .5).subtract(origin).toVector()
        val steps = maxOf(abs(delta.x), abs(delta.z)).toInt() * 4
        for (i in 1..<steps) {
            val point = origin.clone().add(delta.clone().multiply(i.toDouble() / steps))
            player.spawnParticle(Particle.WAX_ON, point, 1, .015, .015, .015, .0)
        }
    }
    player.sendActionBar(Component.text(message, TextColor.color(0xffdb87)))
    return true
}

package ru.arc.travelanchors

import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.persistence.PersistentDataType

private val GUESTS_KEY = NamespacedKey("arc", "travel_anchor_guests")

/** Index guests with the world's anchor positions so unloaded destinations are still discoverable. */
internal class TravelAnchorGuests {
    private data class Grant(val owner: String, val players: Set<String>)
    private val grants = mutableMapOf<TravelAnchorPosition, Grant>()

    fun clear() = grants.clear()

    fun players(position: TravelAnchorPosition, owner: String?): Set<String> =
        grants[position]?.takeIf { it.owner.equals(owner, ignoreCase = true) }?.players.orEmpty()

    fun replace(position: TravelAnchorPosition, owner: String, players: Set<String>) {
        if (players.isEmpty()) return remove(position)
        grants[position] = Grant(owner, players)
        persist(position)
    }

    fun remove(position: TravelAnchorPosition) {
        if (grants.remove(position) != null) persist(position)
    }

    private fun persist(position: TravelAnchorPosition) {
        val world = Bukkit.getWorld(position.worldId) ?: return
        val rows = grants.mapNotNull { (point, grant) ->
            if (point.worldId != world.uid) return@mapNotNull null
            "${point.x},${point.y},${point.z}|${grant.owner}|${grant.players.sorted().joinToString(",")}"
        }
        val data = world.persistentDataContainer
        if (rows.isEmpty()) data.remove(GUESTS_KEY)
        else data.set(GUESTS_KEY, PersistentDataType.LIST.strings(), rows)
    }

    fun load(world: World, owners: Map<TravelAnchorPosition, String>) {
        grants.keys.removeIf { it.worldId == world.uid }
        val rows = world.persistentDataContainer.get(GUESTS_KEY, PersistentDataType.LIST.strings()) ?: return
        for (row in rows) {
            val (coords, owner, names) = row.split('|').takeIf { it.size == 3 } ?: continue
            val (x, y, z) = coords.split(',').takeIf { it.size == 3 } ?: continue
            val position = TravelAnchorPosition(world.uid, x.toIntOrNull() ?: continue,
                y.toIntOrNull() ?: continue, z.toIntOrNull() ?: continue)
            if (!owner.equals(owners[position], ignoreCase = true)) continue
            val players = normalizeTravelAnchorAccessNames(names)?.mapTo(linkedSetOf(), String::lowercase) ?: continue
            if (players.isNotEmpty()) grants[position] = Grant(owner, players)
        }
    }
}

package ru.arc.travelanchors

import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.arc.ARC

internal val ANCHOR_ROUTES_KEY = NamespacedKey("arc", "travel_anchor_routes")

// Match the existing network catalog identity, not a mutable display name.
// A route is only a filter. The viewer must still have access at the time of travel.
private fun routeKey(server: String, world: String, x: Int, y: Int, z: Int) =
    "${server.lowercase()}|$world|$x,$y,$z"

internal val TravelAnchorNetworkEntry.routeKey: String
    get() = routeKey(server, world, x, y, z)

internal fun TravelAnchorPosition.routeKey(world: World) = routeKey(ARC.serverName.orEmpty(), world.name, x, y, z)

/** Source block data is needed only while standing on or interacting with its loaded chunk. */
internal data class TravelAnchorRoutes(val enabled: Boolean = false, val selected: Set<String> = emptySet()) {
    // null means unrestricted. An enabled empty list leaves the vertical lift alone.
    val active: Set<String>? get() = selected.takeIf { enabled }

    fun toggle(entry: TravelAnchorNetworkEntry): TravelAnchorRoutes {
        val key = entry.routeKey
        return TravelAnchorRoutes(true, if (!enabled) setOf(key) else if (key in selected) selected - key else selected + key)
    }

    fun save(data: PersistentDataContainer) {
        data.set(ANCHOR_ROUTES_KEY, PersistentDataType.LIST.strings(), listOf(if (enabled) "on" else "off") + selected)
    }

    companion object {
        fun read(data: PersistentDataContainer): TravelAnchorRoutes? {
            val values = data.get(ANCHOR_ROUTES_KEY, PersistentDataType.LIST.strings()) ?: return null
            return TravelAnchorRoutes(values.firstOrNull() != "off", values.drop(1).toSet())
        }
    }
}

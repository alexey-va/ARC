package ru.arc.travelanchors

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import java.util.UUID

/** Floor blocks owned by the museum. Keep them out of player PDC, clustering and network snapshots. */
internal class MuseumAnchorPair(private val worldId: UUID) {
    private val entrance = TravelAnchorPosition(worldId, -4, 70, -46)
    private val exhibit = TravelAnchorPosition(worldId, -4, 70, -55)
    private val pads = setOf(entrance, exhibit)

    fun peer(source: TravelAnchorPosition): TravelAnchorPosition? = when (source) {
        entrance -> exhibit
        exhibit -> entrance
        else -> null
    }

    fun matches(block: Block): Boolean =
        block.x == entrance.x && block.y == entrance.y && (block.z == entrance.z || block.z == exhibit.z) &&
            block.world.uid == worldId && block.type == Material.LODESTONE

    fun below(location: Location, isPad: (Block) -> Boolean): TravelAnchorPosition? {
        // Filter before allocating support columns on the per-player tick.
        if (location.blockY != entrance.y + 1 || location.blockX !in entrance.x - 1..entrance.x + 1 ||
            location.blockZ !in exhibit.z - 1..entrance.z + 1 || location.world.uid != worldId
        ) return null
        return travelAnchorBelow(location, pads, isPad)
    }
}

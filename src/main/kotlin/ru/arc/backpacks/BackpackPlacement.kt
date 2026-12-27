package ru.arc.backpacks

import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.network.BackendServerId
import java.util.UUID
import kotlin.math.roundToInt

/** Only the checked-out ground item owns a location. A world model is a disposable projection. */
internal data class BackpackPlacement(
    val server: String,
    val worldId: UUID,
    val worldName: String,
    val x: Int,
    val supportY: Int,
    val z: Int,
    // On a bottom slab the bag occupies the same block as its support.
    val y: Int,
    val facing: Float,
) {
    init {
        BackendServerId.of(server)
        require(worldName.length in 1..128 && worldName.none(Char::isISOControl))
        require(x in -30_000_000..30_000_000 && z in -30_000_000..30_000_000)
        require(supportY in -2048..2047 && y in supportY..supportY + 1 && facing.isFinite())
    }

    fun matches(node: String?, world: World): Boolean =
        server == node && world.uid == worldId && world.name == worldName

    // At a chunk edge the larger models also need clearance in the adjoining block.
    fun touchesChunk(chunkX: Int, chunkZ: Int): Boolean =
        chunkX in ((x - 1) shr 4)..((x + 1) shr 4) && chunkZ in ((z - 1) shr 4)..((z + 1) shr 4)

    fun loadedSupport(node: String, world: World): Block? {
        if (!matches(node, world) || supportY < world.minHeight || y >= world.maxHeight ||
            !world.isChunkLoaded(x shr 4, z shr 4)) return null
        return world.getBlockAt(x, supportY, z)
    }

    fun distance(node: String?, from: Location): Int? {
        val world = from.world ?: return null
        if (!matches(node, world)) return null
        return from.distance(Location(world, x + .5, y.toDouble(), z + .5)).roundToInt()
    }

    fun mark(item: ItemStack) {
        val value = listOf(server, worldId, worldName, x, supportY, z, y, facing).joinToString("\n")
        check(item.editPersistentDataContainer { it.set(KEY, PersistentDataType.STRING, value) })
    }

    companion object {
        private val KEY = NamespacedKey("arc", "wearable_backpack_placement_v1")

        fun capture(server: String, support: Block, surface: Location, facing: Float) = BackpackPlacement(
            server, support.world.uid, support.world.name, support.x, support.y, support.z, surface.blockY, facing,
        )

        /** A legacy or damaged optional mark must never prevent recovery of a readable backpack. */
        fun read(item: ItemStack?): BackpackPlacement? {
            val data = item?.persistentDataContainer ?: return null
            if (!data.has(KEY, PersistentDataType.STRING)) return null
            val value = data.get(KEY, PersistentDataType.STRING)?.takeIf { it.length <= 320 } ?: return null
            val fields = value.split('\n', limit = 9)
            if (fields.size != 8 || fields[1].length != 36) return null
            return try {
                BackpackPlacement(fields[0], UUID.fromString(fields[1]), fields[2],
                    fields[3].toInt(), fields[4].toInt(), fields[5].toInt(), fields[6].toInt(), fields[7].toFloat())
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        fun copyMark(from: ItemStack, to: ItemStack) {
            read(from)?.mark(to)
        }

        fun clearMark(item: ItemStack) {
            if (item.persistentDataContainer.has(KEY)) check(item.editPersistentDataContainer { it.remove(KEY) })
        }
    }
}

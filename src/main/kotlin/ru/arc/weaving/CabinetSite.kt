package ru.arc.weaving

import org.bukkit.Chunk
import org.bukkit.NamespacedKey
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.api.ArcBlockProtectionService
import java.util.UUID

/** Durable part lives on the actual container. Never serialize its contents or put its owner on the kit. */
internal data class CabinetSite(
    val design: Cabinet, val owner: UUID, val facing: BlockFace, val product: ExhibitProduct? = null,
) {
    val isVessel get() = design.isVessel(product)
    val height get() = if (isVessel) 1 else design.height

    fun area(base: Block): List<Block> = buildList {
        val radius = if (isVessel) 0 else design.radius
        for (dy in 0 until height) for (side in -radius..radius) {
            add(base.getRelative(side * facing.modZ, dy, -side * facing.modX))
        }
    }

    fun mark(barrel: Barrel) {
        product?.mark(barrel.persistentDataContainer)
        barrel.persistentDataContainer.set(key, PersistentDataType.STRING, "${design.id}|${owner}|${facing.name}")
    }

    companion object {
        private val key = NamespacedKey("arc", "cabinet_site")
        private val directions = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)

        fun marked(barrel: Barrel) = barrel.persistentDataContainer.has(key)

        fun read(barrel: Barrel): CabinetSite? {
            val data = barrel.persistentDataContainer
            if (!data.has(key, PersistentDataType.STRING)) return null
            val site = decode(data.get(key, PersistentDataType.STRING) ?: return null) ?: return null
            if (!ExhibitProduct.marked(data)) return site
            if (!site.design.makesProducts) return null
            return site.copy(product = ExhibitProduct.read(data) ?: return null)
        }

        internal fun decode(raw: String): CabinetSite? {
            val fields = raw.split('|', limit = 4)
            if (fields.size != 3 || fields[1].length != 36) return null
            val design = Cabinet.byId(fields[0]) ?: return null
            val owner = runCatching { UUID.fromString(fields[1]) }.getOrNull() ?: return null
            val facing = directions.find { it.name == fields[2] } ?: return null
            return CabinetSite(design, owner, facing)
        }
    }
}

/**
 * Exclude tagged furniture from automated construction, including direct container withdrawals.
 * Coordinates are registered before the first display frame. No world reads on the protection path.
 */
internal class CabinetAreas : ArcBlockProtectionService {
    private data class Cell(val world: UUID, val x: Int, val y: Int, val z: Int)
    private fun Block.cell() = Cell(world.uid, x, y, z)
    private val byBase = mutableMapOf<Block, List<Cell>>()
    private val occupants = mutableMapOf<Cell, Int>()
    private val wings = mutableMapOf<Block, List<Cell>>()
    private val edgeKey = NamespacedKey("arc", "cabinet_edges")

    private fun reserve(cells: List<Cell>) {
        for (cell in cells) occupants[cell] = (occupants[cell] ?: 0) + 1
    }

    private fun release(cells: List<Cell>?) {
        for (cell in cells ?: return) {
            val count = occupants[cell] ?: continue
            if (count == 1) occupants.remove(cell) else occupants[cell] = count - 1
        }
    }

    fun remember(base: Block, site: CabinetSite?) {
        forget(base)
        // Old vessels reserved the entire wheel. Release a loaded neighbour in either chunk load order.
        if (site?.isVessel == true) dropWing(base)
        // Keep even an unreadable barrel private until its metadata has been restored.
        val cells = site?.area(base)?.map { it.cell() } ?: listOf(base.cell())
        byBase[base] = cells
        reserve(cells)
    }

    fun forget(base: Block) = release(byBase.remove(base))

    // A cabinet spans at most one neighbour. Mirror just the outlying cells into that
    // chunk. A cold load of only the wing must not expose it to builders or pistons.
    fun publishWing(base: Block) {
        val outside = byBase[base]?.filter { it.x shr 4 != base.x shr 4 || it.z shr 4 != base.z shr 4 }.orEmpty()
        if (outside == wings[base].orEmpty()) return
        dropWing(base)
        val first = outside.firstOrNull() ?: return
        if (!base.world.isChunkLoaded(first.x shr 4, first.z shr 4)) return
        val chunk = base.world.getChunkAt(first.x shr 4, first.z shr 4)
        val data = chunk.persistentDataContainer
        val other = chunk.edgeRecords().filterNot { it.belongsTo(base) }.flatten()
        val records = outside.flatMap { listOf(base.x, base.y, base.z, it.x, it.y, it.z) }
        data.set(edgeKey, PersistentDataType.INTEGER_ARRAY, (other + records).toIntArray())
        wings[base] = outside
        reserve(outside)
    }

    private fun Chunk.edgeRecords(): List<List<Int>> {
        val values = persistentDataContainer.get(edgeKey, PersistentDataType.INTEGER_ARRAY) ?: return emptyList()
        return values.toList().chunked(6).filter { it.size == 6 }
    }

    private fun List<Int>.belongsTo(base: Block) = this[0] == base.x && this[1] == base.y && this[2] == base.z

    fun dropWing(base: Block) {
        val cells = wings.remove(base) ?: return
        release(cells)
        val first = cells.first()
        if (!base.world.isChunkLoaded(first.x shr 4, first.z shr 4)) return
        val chunk = base.world.getChunkAt(first.x shr 4, first.z shr 4)
        val rest = chunk.edgeRecords().filterNot { it.belongsTo(base) }.flatten()
        if (rest.isEmpty()) chunk.persistentDataContainer.remove(edgeKey)
        else chunk.persistentDataContainer.set(edgeKey, PersistentDataType.INTEGER_ARRAY, rest.toIntArray())
    }

    fun loadWings(chunk: Chunk) {
        val records = chunk.edgeRecords()
        if (records.isEmpty()) return
        val world = chunk.world
        for ((anchor, group) in records.groupBy { world.getBlockAt(it[0], it[1], it[2]) }) {
            release(wings.remove(anchor))
            val cells = group.map { Cell(world.uid, it[3], it[4], it[5]) }
            wings[anchor] = cells
            reserve(cells)
            // A forced edit may have removed the barrel while its neighbour was away.
            if (world.isChunkLoaded(anchor.x shr 4, anchor.z shr 4)) {
                val barrel = anchor.cabinetBarrel()
                if (barrel == null || CabinetSite.read(barrel)?.isVessel == true) dropWing(anchor)
            }
        }
    }

    fun unloadWings(chunk: Chunk) {
        for (row in chunk.edgeRecords()) {
            release(wings.remove(chunk.world.getBlockAt(row[0], row[1], row[2])))
        }
    }

    fun unload(world: org.bukkit.World) {
        byBase.keys.filter { it.world == world }.forEach(::forget)
        wings.keys.filter { it.world == world }.forEach { release(wings.remove(it)) }
    }

    fun overlaps(block: Block) = occupants.isNotEmpty() && block.cell() in occupants

    override fun isProtected(worldId: UUID, x: Int, y: Int, z: Int) =
        occupants.isNotEmpty() && Cell(worldId, x, y, z) in occupants
}

internal fun Block.cabinetBarrel(): Barrel? {
    if (type != org.bukkit.Material.BARREL) return null
    return (getState(false) as? Barrel)?.takeIf(CabinetSite::marked)
}

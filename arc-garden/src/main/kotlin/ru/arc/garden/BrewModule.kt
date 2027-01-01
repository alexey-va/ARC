package ru.arc.garden

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.TileState
import org.bukkit.block.data.Directional
import org.bukkit.entity.Interaction
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

/** Loaded station. The target exists only while a viewer can reach the copper assembly. */
internal class BrewModule(
    val block: Block, val type: BrewStation, private val targets: MutableMap<UUID, BrewModule>,
) : AutoCloseable {
    val cell = BrewCell(block.location)
    val front = (block.blockData as? Directional)?.facing?.takeIf { it in brewFaces } ?: BlockFace.SOUTH
    val base = block.location.clone().add(.5, 0.0, .5).apply {
        yaw = when (front) {
            BlockFace.WEST -> 90f
            BlockFace.NORTH -> 180f
            BlockFace.EAST -> -90f
            else -> 0f
        }
    }
    val demo = BrewBlocks.demo(block)
    private var target: Interaction? = null
    private var scene: BrewScene? = null
    var visible = false
        private set
    var batch: BrewBatch? = null
        private set
    var preview = false
        private set
    var corrupt = false
        private set
    var fittings: KitchenFittings
        private set
    private var tapUntil = 0L

    init {
        val data = (block.state as? TileState)?.persistentDataContainer
        fittings = data?.let { KitchenFittings.read(it, type) } ?: KitchenFittings()
        if (data != null && data.has(brewBatchKey)) {
            if (data.has(brewBatchKey, PersistentDataType.STRING)) {
                batch = data.get(brewBatchKey, PersistentDataType.STRING)?.let(BrewBatch::read)
                    ?.takeIf { it.cell == cell && it.station == type }
            }
            corrupt = batch == null
        }
    }

    fun valid() = block.world.isChunkLoaded(block.x shr 4, block.z shr 4) &&
        block.type == Material.BARREL && BrewBlocks.station(block) == type && BrewBlocks.demo(block) == demo

    fun set(next: BrewBatch?, creative: Boolean): Boolean {
        if (corrupt || !valid()) return false
        if (next != null && (next.cell != cell || next.station != type)) return false
        if (!creative) {
            val state = block.state as? TileState ?: return false
            val data = state.persistentDataContainer
            if (next == null) data.remove(brewBatchKey)
            else data.set(brewBatchKey, PersistentDataType.STRING, next.encode())
            if (!state.update(false, false)) return false
        }
        preview = creative && next != null
        batch = next
        return true
    }

    fun accent() = scene?.accent()

    fun fit(next: KitchenFittings): Boolean {
        if (corrupt || batch != null || !valid() || next.sink && type != BrewStation.COUNTER) return false
        val state = block.state as? TileState ?: return false
        val data = state.persistentDataContainer
        if (data.has(brewBatchKey) || KitchenFittings.read(data, type) != fittings) return false
        next.write(data)
        if (!state.update(false, false)) return false
        fittings = next
        tapUntil = 0L
        return true
    }

    fun toggleTap(now: Long): Boolean {
        tapUntil = if (fittings.sink && tapUntil <= now) now + 3_000L else 0L
        return tapUntil > now
    }

    fun visibility() {
        if (base.getNearbyPlayers(22.0).isEmpty()) {
            close()
            return
        }
        visible = true
        if (target?.isValid == true) return
        target?.let { targets.remove(it.uniqueId) }
        target = block.world.spawn(base.clone().add(0.0, 1.0, 0.0), Interaction::class.java) {
            it.isPersistent = false
            it.interactionWidth = .98f
            it.interactionHeight = .93f
            it.isResponsive = true
        }.takeIf { it.isValid }?.also { targets[it.uniqueId] = this }
    }

    fun draw(displays: PaperPacketDisplays, neighbors: Set<BlockFace>, now: Long, dish: BrewDishView?, turn: WallReturn?) {
        val current = batch
        val machine = scene ?: BrewScene(displays, base, type).also { scene = it }
        machine.update(neighbors, current?.recipe, current?.progress(now) ?: 0.0, current?.beat(now)?.cue == true,
            dish, fittings, tapUntil > now, turn)
    }

    override fun close() {
        target?.let { targets.remove(it.uniqueId); it.remove() }
        target = null
        visible = false
        scene?.close()
        scene = null
    }
}

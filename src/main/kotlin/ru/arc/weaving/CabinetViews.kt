package ru.arc.weaving

import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Display
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import java.util.concurrent.CancellationException
import java.util.logging.Level

/** A chunk index is only a rendering hint. The barrel is authoritative for both items and access. */
internal class CabinetViews(
    private val plugin: Plugin,
    private val work: BudgetedTaskQueue,
    private val areas: CabinetAreas,
    private val seats: ThroneSeats,
    access: ru.arc.protection.ContainerProtection,
    buildable: (org.bukkit.entity.Player, List<Block>) -> Boolean,
    sit: (org.bukkit.entity.Player, Block) -> Unit,
    private val detached: (Block) -> Unit,
) : AutoCloseable {
    private val masks = lazy(LazyThreadSafetyMode.NONE) { CabinetMasks(plugin) }
    private val regents = ThroneRegents(plugin, work, sit)
    private val index = NamespacedKey(plugin, "cabinet_positions")
    private val displays = lazy(LazyThreadSafetyMode.NONE) {
        PaperPacketDisplays(plugin, "cabinet-furniture", work)
    }
    private val blocks = mutableMapOf<Material, BlockData>()
    val exhibits = ExhibitRuntime(plugin, displays, blocks, seats, access, buildable)
    private data class Pose(val design: Cabinet, val open: Boolean, val occupied: Boolean, val product: Boolean)
    private val parts = mutableMapOf<Pose, List<LoomDisplayPart>>()
    private val views = LinkedHashMap<Block, View>()

    // Only the hands need frequent changes. Never cache a complete model for each minute.
    private val clocks = LinkedHashMap<Block, View>()

    private inner class View(val site: CabinetSite) {
        val scene = PacketDisplayScene<String>(displays.value)
        val hands = if (site.design == Cabinet.CLOCK) PacketDisplayScene<String>(displays.value) else null
        var minute = -1
        var showing: Pose? = null

        fun show(base: Block, pulled: Boolean) {
            val pose = Pose(site.design, pulled && !site.design.openFrame, site.design == Cabinet.THRONE && seats.hideFigure(base), site.product != null)
            if (showing == pose) return
            val pieces = parts.getOrPut(pose) {
                if (pose.product) return@getOrPut CabinetModel.productBase(site.design)
                val model = CabinetModel.parts(site.design, pulled, pose.occupied, includeExhibit = false)
                if (hands == null) model else model.filterNot { it.key.startsWith("clock-7-hand-") }
            }
            scene.apply(frame(base, pieces))
            if (hands != null) {
                clocks[base] = this
                updateClock(base)
            }
            if (site.design == Cabinet.THRONE) {
                if (pose.occupied) regents.hide(base) else regents.show(base, site.facing)
            }
            showing = pose
        }

        fun updateClock(base: Block) {
            val current = worldMinute(base.world.time)
            if (minute == current || hands == null) return
            hands.apply(frame(base, ClockModel.hands(current)))
            minute = current
        }

        private fun frame(base: Block, pieces: List<LoomDisplayPart>): SceneFrame<String> {
            val origin = base.location.add(.5, 0.0, .5)
            val frame = pieces.map { p ->
                val data = blocks.getOrPut(p.material) { p.material.createBlockData() }
                val style = SceneDisplayStyle(
                    viewRange = 20f / 64f, displayWidth = 2f + site.design.radius * 2f,
                    displayHeight = site.design.height.toFloat(),
                    brightness = if (p.lit) Display.Brightness(15, 15) else Display.Brightness(11, 11),
                    interpolationDuration = p.ticks,
                )
                ScenePart.Block(p.key, ScenePose(origin, p.transform(site.facing)), style, data)
            }
            return SceneFrame(frame, SceneAudience.Public())
        }
    }

    fun tickClocks() {
        repeat(minOf(clocks.size, 8)) {
            val (base, view) = clocks.entries.first()
            clocks.putLast(base, view)
            view.updateClock(base)
        }
    }

    private fun Chunk.positions() = persistentDataContainer.get(index, PersistentDataType.INTEGER_ARRAY)
    private fun Block.position() = (y shl 8) or ((z and 15) shl 4) or (x and 15)

    private fun address(chunk: Chunk, entry: Int): Block? {
        val y = entry shr 8
        if (y !in chunk.world.minHeight until chunk.world.maxHeight) return null
        return chunk.getBlock(entry and 15, y, (entry shr 4) and 15)
    }

    fun remember(base: Block, site: CabinetSite) {
        areas.remember(base, site)
        areas.publishWing(base)
        val chunk = base.chunk
        val entries = chunk.positions() ?: intArrayOf()
        if (base.position() !in entries) {
            chunk.persistentDataContainer.set(index, PersistentDataType.INTEGER_ARRAY, entries + base.position())
        }
    }

    fun discover(chunk: Chunk) {
        areas.loadWings(chunk)
        val entries = chunk.positions()?.takeIf { it.isNotEmpty() } ?: return
        // Only look up indexed tiles here. Rendering stays on the budgeted queue.
        for (entry in entries) {
            val base = address(chunk, entry) ?: continue
            val barrel = base.cabinetBarrel()
            if (barrel == null) {
                areas.dropWing(base)
                continue
            }
            areas.remember(base, CabinetSite.read(barrel))
        }
        val pending = entries.iterator()
        work.submit({ chunk.isLoaded }) {
            address(chunk, pending.nextInt())?.let(::refresh)
            !pending.hasNext()
        }.whenComplete { _, failure ->
            if (failure != null && failure !is CancellationException) {
                plugin.logger.log(Level.WARNING, "Could not restore a cabinet display", failure)
            }
        }
    }

    fun refresh(base: Block) {
        if (!base.world.isChunkLoaded(base.x shr 4, base.z shr 4)) return remove(base)
        val barrel = base.cabinetBarrel()
        val site = barrel?.let(CabinetSite::read)
        if (barrel == null || site == null) {
            remove(base)
            if (barrel != null) {
                areas.remember(base, null)
                return
            }
            areas.dropWing(base)
            val chunk = base.chunk
            val left = chunk.positions()?.filterNot { it == base.position() } ?: return
            if (left.isEmpty()) chunk.persistentDataContainer.remove(index)
            else chunk.persistentDataContainer.set(index, PersistentDataType.INTEGER_ARRAY, left.toIntArray())
            return
        }
        val prev = views[base]
        if (prev != null && prev.site != site) remove(base)
        val view = views.getOrPut(base) {
            remember(base, site)
            View(site)
        }
        if (prev?.site != site && site.design.openFrame) masks.value.show(base, site.owner)
        view.show(base, barrel.inventory.viewers.isNotEmpty())
        exhibits.attach(base, site)
    }

    /** Reconcile silent external edits in constant work, without sweeping every barrel in every chunk. */
    fun inspectOne() {
        val first = views.entries.firstOrNull() ?: return
        val base = first.key
        views.putLast(base, first.value)
        refresh(base)
    }

    fun seatChanged(base: Block) {
        if (base in views) refresh(base)
    }

    fun unload(chunk: Chunk) {
        areas.unloadWings(chunk)
        chunk.positions()?.forEach { address(chunk, it)?.let(::remove) }
    }

    fun unload(world: World) {
        views.keys.filter { it.world == world }.forEach(::remove)
        areas.unload(world)
    }

    private fun remove(base: Block) {
        if (masks.isInitialized()) masks.value.remove(base)
        exhibits.detach(base)
        regents.hide(base)
        areas.forget(base)
        clocks.remove(base)?.hands?.close()
        views.remove(base)?.scene?.close()
        detached(base)
    }

    override fun close() {
        if (masks.isInitialized()) masks.value.close()
        exhibits.close()
        regents.close()
        clocks.clear()
        views.clear()
        if (!displays.isInitialized()) return
        displays.value.closeAsync().whenComplete { _, failure ->
            if (failure != null) plugin.logger.log(Level.WARNING, "Could not retire cabinet displays", failure)
        }
    }
}

/** A Minecraft day starts at 06:00 and lasts 24,000 ticks. */
internal fun worldMinute(time: Long): Int = ((Math.floorMod(time, 24000L) + 6000L) % 24000L * 60L / 1000L).toInt()

internal fun dialTime(time: Long): String {
    val minute = worldMinute(time)
    return (minute / 60).toString().padStart(2, '0') + ":" + (minute % 60).toString().padStart(2, '0')
}

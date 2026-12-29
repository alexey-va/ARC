package ru.arc.weaving

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.type.Slab
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialControlController
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.scene.SpatialInputProfile
import ru.arc.paper.scene.SpatialReach
import ru.arc.paper.scene.SpatialSceneKey
import ru.arc.paper.scene.SpatialSceneScope
import java.util.UUID
import java.util.logging.Level

/** The two plants share only the input boxes. Their growth, tools, hints and effects are private. */
internal class MuseumGarden(private val plugin: Plugin, private val displays: Lazy<PaperPacketDisplays>) : AutoCloseable {
    private val key = SpatialSceneKey("museum:garden")
    private val visits = mutableMapOf<UUID, Visit>()
    private val art by lazy(LazyThreadSafetyMode.NONE) { MuseumGardenArt() }
    private val audience = lazy(LazyThreadSafetyMode.NONE) {
        displays.value.createAudienceGroup { it.uniqueId in visits }
    }
    private var frame: SpatialControlFrame<World, Int>? = null
    private var lastWarning: Int? = null
    private val controls = lazy(LazyThreadSafetyMode.NONE) {
        PaperSpatialControls(plugin, displays.value, object : SpatialControlController<World, Int>() {
            override fun current(player: Player, scene: SpatialSceneKey) = frame?.takeIf {
                scene == key && player.uniqueId in visits && eligible(player, it.context) && MuseumGardenBed.present(it.context)
            }

            override fun activate(player: Player, scene: SpatialSceneKey, context: World, action: Int) {
                if (scene != key || frame?.context !== context || !eligible(player, context)) return
                val visit = visits[player.uniqueId] ?: return
                if (visit.cycle.click(action, plugin.server.currentTick)) visit.draw(player, changed = true)
            }

            override fun inputFailed(player: Player, scene: SpatialSceneKey, context: World, failure: Exception) {
                leave(player.uniqueId)
            }
        })
    }

    private inner class Visit(id: UUID) {
        val scene = PacketDisplayScene<String>(displays.value)
        val cycle = MuseumGardenCycle()
        private val viewer = SceneAudience.Private(id)
        private val glint = WorkshopGlint()
        private var shown: GardenBeat? = null
        private var outline: Color? = null

        fun draw(player: Player, changed: Boolean) {
            val beat = cycle.beat
            val glow = beat.targetX?.let { x ->
                val at = MuseumGardenBed.foot(player.world, x).add(.0, if (x == -12) .66 else .38, -.2)
                if (player.eyeLocation.distanceSquared(at) > 25.0 || !player.hasLineOfSight(at)) return@let null
                glint.guide(player, at)
                if (controls.value.aimed(key, player) == x) Color.WHITE else workshopGold
            }
            if (shown == beat && outline == glow) return
            scene.apply(art.frame(player.world, viewer, beat, glow))
            shown = beat
            outline = glow
            if (changed) art.contact(player, beat)
        }
    }

    /** Use the furniture module's main-thread clock. No forced chunks or permanent entities. */
    fun tick(now: Int) {
        if (now % 10 == 0) {
            try {
                refresh()
            } catch (failure: Exception) {
                report(now, failure)
                clear()
                return
            }
        }
        val world = frame?.context ?: return
        if (!MuseumGardenBed.loaded(world)) return clear()
        val iterator = visits.iterator()
        while (iterator.hasNext()) {
            val (id, visit) = iterator.next()
            val changed = visit.cycle.tick(now)
            if (!changed && now % 5 != 0) continue
            val player = plugin.server.getPlayer(id)
            if (player != null && eligible(player, world)) {
                try {
                    visit.draw(player, changed)
                    continue
                } catch (failure: Exception) {
                    report(now, failure)
                }
            }
            iterator.remove()
            visit.scene.close()
        }
        if (visits.isEmpty()) clear()
    }

    private fun report(now: Int, failure: Exception) {
        if (lastWarning?.let { now - it < 600 } == true) return
        lastWarning = now
        plugin.logger.log(Level.WARNING, "Could not display the museum garden", failure)
    }

    private fun eligible(player: Player, world: World) = player.world === world && player.isOnline && !player.isDead &&
        player.gameMode != GameMode.SPECTATOR && !player.hasMetadata("NPC") && player.z < -44.0

    private fun refresh() {
        val world = plugin.server.getWorld(MuseumGardenBed.WORLD)
        if (world == null || !MuseumGardenBed.present(world)) return clear()
        if (frame != null && frame?.context !== world) clear()
        val nearby = world.getNearbyPlayers(MuseumGardenBed.foot(world, -13), 14.0, 3.0, 14.0)
            .filter { eligible(it, world) }.mapTo(hashSetOf()) { it.uniqueId }
        if (nearby.isEmpty()) return clear()
        visits.keys.filterNot(nearby::contains).forEach(::leave)
        for (id in nearby) visits.getOrPut(id) { Visit(id) }
        if (!controls.value.contains(key)) {
            val input = SpatialControlFrame(world, SceneAudience.Public(audience.value), SpatialSceneScope.World,
                MuseumGardenBed.boxes(world), SpatialInputProfile.ENTITY_RIGHT_EARLY, SpatialReach.NativeInteraction)
            frame = input
            controls.value.apply(key, input)
        }
    }

    fun left(event: PrePlayerAttackEntityEvent) {
        if (frame != null) controls.value.workshopHit(key, event)
    }

    fun use(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        if (!MuseumGardenBed.owns(block)) return
        // Also deny placing, tilling and using the other hand on the platform. A block packet
        // can only advance the same visible, reachable plant as an Interaction packet.
        event.isCancelled = true
        if (event.hand == EquipmentSlot.HAND && frame != null &&
            (event.action == Action.LEFT_CLICK_BLOCK || event.action == Action.RIGHT_CLICK_BLOCK)
        ) controls.value.intercept(key, event.player)
    }

    fun protect(event: BlockBreakEvent) {
        if (MuseumGardenBed.owns(event.block)) event.isCancelled = true
    }

    fun leave(id: UUID) {
        visits.remove(id)?.scene?.close()
    }

    private fun clear() {
        if (frame != null) controls.value.clear(key)
        frame = null
        visits.values.forEach { it.scene.close() }
        visits.clear()
    }

    override fun close() {
        clear()
        if (controls.isInitialized()) controls.value.close()
        if (audience.isInitialized()) audience.value.close()
    }
}

/** Only the surveyed green-carpet bay in origin_museum_garden. Both ends are in chunk (-1, -3). */
internal object MuseumGardenBed {
    const val WORLD = "rc_origin_spawn"
    fun foot(world: World, x: Int) = Location(world, x + .5, 72.0625, -44.5)
    fun loaded(world: World) = world.name == WORLD && world.isChunkLoaded(-1, -3)

    fun boxes(world: World) = listOf(
        exhibitBox(foot(world, -12), -12, .99f, .9f),
        exhibitBox(foot(world, -14), -14, .92f, .64f),
    )

    fun owns(block: Block) = block.x in -14..-12 && block.z == -45 && block.y in 71..72 && present(block.world)

    fun present(world: World): Boolean {
        if (!loaded(world)) return false
        for (x in -14..-12) {
            if (world.getBlockAt(x, 72, -45).type != Material.GREEN_CARPET ||
                world.getBlockAt(x, 72, -44).type != Material.STRIPPED_DARK_OAK_WOOD) return false
            val support = world.getBlockAt(x, 71, -45)
            if (x == -13) {
                if (support.type != Material.CHISELED_TUFF_BRICKS) return false
            } else if (support.type != Material.DARK_OAK_SLAB || (support.blockData as? Slab)?.type != Slab.Type.TOP) {
                return false
            }
        }
        return true
    }
}

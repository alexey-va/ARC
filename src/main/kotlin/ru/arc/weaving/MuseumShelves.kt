package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialControl
import ru.arc.paper.scene.SpatialControlController
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.scene.SpatialHitPlane
import ru.arc.paper.scene.SpatialInputProfile
import ru.arc.paper.scene.SpatialNativeTarget
import ru.arc.paper.scene.SpatialReach
import ru.arc.paper.scene.SpatialSceneKey
import ru.arc.paper.scene.SpatialSceneScope
import java.util.logging.Level
import kotlin.math.floor

/** Targets cover the CMI icons only. The lecterns, command labels and storage blocks keep their own input. */
internal class MuseumShelves(
    private val plugin: Plugin,
    displays: Lazy<PaperPacketDisplays>,
    private val open: (Player, HelpCenterPage) -> Boolean = HelpCenterModule::open,
) : AutoCloseable {
    private enum class Shelf(
        val page: HelpCenterPage, val bottom: Double, val surface: Material, val width: Float, val height: Float,
    ) {
        PACK(HelpCenterPage.BACKPACKS, 72.07, Material.CYAN_CARPET, .90f, .85f),
        BOOK(HelpCenterPage.BUILD_BOOKS, 73.02, Material.LIGHT, .80f, .78f),
        DISC(HelpCenterPage.DISKS, 73.10, Material.PURPLE_CARPET, .82f, .84f),
        METAL(HelpCenterPage.DRAWERS, 72.07, Material.ORANGE_CARPET, .66f, .55f),
    }

    private enum class Icon(val shelf: Shelf, val x: Double, val z: Double, val base: Material = Material.DARK_OAK_SLAB) {
        MIMIC(Shelf.PACK, -13.48, -59.48),
        HIKER(Shelf.PACK, -12.50, -59.48, Material.CHISELED_TUFF_BRICKS),
        AQUA(Shelf.PACK, -11.52, -59.48),
        PROJECT_0(Shelf.BOOK, -20.44, -52.50, Material.LECTERN),
        PROJECT_1(Shelf.BOOK, -20.44, -51.50, Material.LECTERN),
        DISC(Shelf.DISC, -16.50, -59.45),
        GOLD(Shelf.METAL, -9.57, -59.45),
        IRON(Shelf.METAL, -7.43, -59.45);

        fun present(world: World): Boolean {
            val bx = floor(x).toInt()
            val by = floor(shelf.bottom).toInt()
            val bz = floor(z).toInt()
            if (!world.isChunkLoaded(bx shr 4, bz shr 4) ||
                world.getBlockAt(bx, by, bz).type != shelf.surface ||
                world.getBlockAt(bx, by - 1, bz).type != base
            ) return false
            return if (shelf == Shelf.BOOK) world.getBlockAt(bx, by - 2, bz).type == Material.STRIPPED_JUNGLE_LOG
            else world.getBlockAt(bx, by, bz - 1).type == Material.STRIPPED_DARK_OAK_WOOD
        }

        fun control(world: World): SpatialControl<Icon> {
            val bottom = Location(world, x, shelf.bottom, z)
            val center = bottom.clone().add(0.0, shelf.height / 2.0, 0.0)
            if (shelf == Shelf.BOOK) center.yaw = -90f
            val plane = SpatialHitPlane(center, shelf.width.toDouble(), shelf.height.toDouble(), frontFaceOnly = true)
            return SpatialControl(name, this, listOf(plane), SpatialNativeTarget(bottom, shelf.width, shelf.height))
        }
    }

    private val key = SpatialSceneKey("museum:shelves")
    private var frame: SpatialControlFrame<World, Icon>? = null
    private var closed = false
    private var retryAt: Int? = null
    private val controls = lazy(LazyThreadSafetyMode.NONE) {
        PaperSpatialControls(plugin, displays.value, object : SpatialControlController<World, Icon>() {
            override fun current(player: Player, scene: SpatialSceneKey) = frame?.takeIf {
                !closed && scene == key && player.world === it.context && player.isOnline && !player.isDead &&
                    player.gameMode != GameMode.SPECTATOR && !player.hasMetadata("NPC")
            }

            override fun activate(player: Player, scene: SpatialSceneKey, context: World, action: Icon) {
                if (current(player, scene)?.context !== context || !action.present(context)) return
                if (!player.hasPermission("arc.help.ui.use") || !open(player, action.shelf.page)) {
                    player.sendActionBar(Component.text("Справка сейчас недоступна", NamedTextColor.YELLOW))
                }
            }
        })
    }

    fun tick(now: Int) {
        if (closed || now % 10 != 0 || retryAt?.let { now - it < 0 } == true) return
        try {
            refresh()
            retryAt = null
        } catch (failure: Exception) {
            retryAt = now + 600
            plugin.logger.log(Level.WARNING, "Museum shelf controls paused", failure)
            clear()
        }
    }

    private fun refresh() {
        val world = plugin.server.getWorld("rc_origin_spawn") ?: return clear()
        if (!world.isChunkLoaded(-1, -4) && !world.isChunkLoaded(-2, -4)) return clear()
        val center = Location(world, -14.0, 72.5, -55.5)
        if (world.getNearbyPlayers(center, 11.0, 4.0, 9.0).none { it.isOnline && !it.hasMetadata("NPC") }) return clear()
        val icons = Icon.entries.filter { it.present(world) }
        if (icons.isEmpty()) return clear()
        val old = frame
        if (old?.context === world && old.controls.map { it.action } == icons && controls.value.contains(key)) return
        val next = SpatialControlFrame(world, SceneAudience.Public(), SpatialSceneScope.World,
            icons.map { it.control(world) }, SpatialInputProfile.ENTITY_RIGHT, SpatialReach.NativeInteraction)
        controls.value.apply(key, next)
        frame = next
    }

    private fun clear() {
        if (frame == null) return
        frame = null
        controls.value.clear(key)
    }

    override fun close() {
        closed = true
        clear()
        if (controls.isInitialized()) controls.value.close()
    }
}

package ru.arc.weaving

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.helpcenter.HelpCenterCommands
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.PaperSpatialSpace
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
import ru.arc.ui.ControlIcons
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.logging.Level

/** CMI owns the three flat icons. Only the player's ray through the artwork chooses an action. */
internal class MuseumFishing(
    private val plugin: Plugin,
    displays: Lazy<PaperPacketDisplays>,
    private val requestRod: (Player) -> Unit,
) : AutoCloseable {
    private enum class Icon(val x: Double, val z: Double, val width: Float, val height: Float, val hint: String) {
        ROD(-6.57, -44.48, .94f, .98f, "ПКМ · взять удочку"),
        CARP(-7.68, -44.48, 1.06f, 1.13f, "ПКМ по карпу · открыть атлас"),
        BUCKET(-8.60, -44.51, .76f, .80f, "Shift + ПКМ по ведру · к пруду");

        fun center(world: World) = Location(world, x, 72.07 + height / 2, z, 180f, 0f)

        fun control(world: World) = SpatialControl(name, this,
            listOf(SpatialHitPlane(center(world), width.toDouble(), height.toDouble(), frontFaceOnly = true)),
            SpatialNativeTarget(Location(world, x, 72.07, z), width, height))
    }

    private val key = SpatialSceneKey("museum:fishing")
    private val space = PaperSpatialSpace()
    private val tasks = LifecycleTaskScope()
    private val pending = mutableMapOf<UUID, Any>()
    private var frame: SpatialControlFrame<World, Icon>? = null
    private var closed = false
    private var retryAt: Int? = null
    private val controls = lazy(LazyThreadSafetyMode.NONE) {
        PaperSpatialControls(plugin, displays.value, object : SpatialControlController<World, Icon>() {
            override fun current(player: Player, scene: SpatialSceneKey) = frame?.takeIf {
                scene == key && visiting(player, it.context)
            }

            override fun activate(player: Player, scene: SpatialSceneKey, context: World, action: Icon) {
                if (current(player, scene)?.context !== context) return
                if (!allowed(player)) return player.hint("Рыбалка сейчас недоступна")
                when (action) {
                    Icon.ROD -> requestRod(player)
                    Icon.CARP -> if (!player.performCommand(HelpCenterCommands.FISHING_ATLAS))
                        player.hint("Атлас рыбака сейчас недоступен")
                    Icon.BUCKET -> if (player.isSneaking) travel(player) else player.hint(action.hint)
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
            plugin.logger.log(Level.WARNING, "Museum fishing controls paused", failure)
            clear()
        }
    }

    private fun refresh() {
        val world = plugin.server.getWorld(WORLD)
        if (world == null || !present(world) || atlas() == null ||
            world.getNearbyPlayers(Icon.CARP.center(world), 9.0, 3.0, 9.0).none { it.isOnline && !it.hasMetadata("NPC") }
        ) return clear()
        if (frame?.context === world && controls.value.contains(key)) return
        clear()
        val next = SpatialControlFrame(world, SceneAudience.Public(), SpatialSceneScope.World,
            Icon.entries.map { it.control(world) }, SpatialInputProfile.ENTITY_RIGHT, SpatialReach.NativeInteraction)
        controls.value.apply(key, next)
        frame = next
    }

    private fun clear() {
        if (frame == null) return
        frame = null
        pending.clear()
        controls.value.clear(key)
    }

    private fun atlas() = plugin.server.getPluginCommand(HelpCenterCommands.FISHING_ATLAS)?.takeIf {
        it.plugin.name == "ArcFishing" && it.plugin.isEnabled
    }

    private fun allowed(player: Player) =
        player.hasPermission("arcfishing.use") && atlas()?.testPermissionSilent(player) == true

    private fun present(world: World): Boolean = world.name == WORLD && world.isChunkLoaded(-1, -3) &&
        world.getBlockAt(-8, 71, -45).type == Material.CHISELED_TUFF_BRICKS &&
        world.getBlockAt(-9, 71, -45).type == Material.DARK_OAK_SLAB &&
        world.getBlockAt(-7, 71, -45).type == Material.DARK_OAK_SLAB &&
        (-9..-7).all { x ->
            world.getBlockAt(x, 72, -45).type == Material.BLUE_CARPET &&
                world.getBlockAt(x, 72, -44).type == Material.STRIPPED_DARK_OAK_WOOD
        }

    private fun visiting(player: Player, world: World) = !closed && player.world === world && player.isOnline &&
        !player.isDead && player.gameMode != GameMode.SPECTATOR && !player.hasMetadata("NPC") && present(world)

    /** A delayed ledger or chunk result may arrive after the visitor has walked away or changed worlds. */
    private fun nearby(player: Player, icon: Icon): Boolean {
        val world = frame?.context ?: return false
        if (!visiting(player, world) || !allowed(player)) return false
        val eye = player.eyeLocation
        val target = icon.center(world)
        target.x = eye.x.coerceIn(target.x - icon.width / 2, target.x + icon.width / 2)
        target.y = eye.y.coerceIn(target.y - icon.height / 2, target.y + icon.height / 2)
        val reach = SpatialReach.NativeInteraction.distance(player)
        return eye.z < target.z && eye.distanceSquared(target) <= reach * reach &&
            space.rayClear(player, eye.toVector(), target.toVector())
    }

    fun canReceiveRod(player: Player) = nearby(player, Icon.ROD)

    fun left(event: PrePlayerAttackEntityEvent) {
        if (frame == null || !controls.value.ownsNative(key, event.attacked) || event.willAttack() && event.isCancelled) return
        event.isCancelled = true
        controls.value.target(key, event.player)?.let { event.player.hint(it.action.hint) }
    }

    private fun shelf(block: Block) = block.x in -9..-7 && block.y in 71..72 && block.z in -45..-44 &&
        present(block.world)

    fun use(event: PlayerInteractEvent) {
        if (!shelf(event.clickedBlock ?: return)) return
        val use = event.action == Action.RIGHT_CLICK_BLOCK && event.hand == EquipmentSlot.HAND &&
            event.useInteractedBlock() != Event.Result.DENY
        event.isCancelled = true
        if (use && frame?.context === event.player.world) controls.value.intercept(key, event.player)
    }

    fun protect(event: BlockBreakEvent) {
        if (shelf(event.block)) event.isCancelled = true
    }

    fun leave(id: UUID) {
        pending.remove(id)
    }

    private fun travel(player: Player) {
        val id = player.uniqueId
        if (id in pending) return
        val world = player.world
        if (world.isChunkLoaded(0, 3)) return arrive(player, world)
        val token = tasks.token()
        val load = world.getChunkAtAsync(0, 3, false)
        val request = Any()
        pending[id] = request
        load.copy().orTimeout(5, TimeUnit.SECONDS).whenCompleteSync(tasks, token) { chunk, failure ->
            if (!pending.remove(id, request) || !nearby(player, Icon.BUCKET)) return@whenCompleteSync
            if (failure != null || chunk == null) player.hint("К пруду сейчас не пройти")
            else arrive(player, world)
        }
    }

    /** Both the rock and the bobber's water are in the same surveyed chunk. Never generate terrain. */
    private fun arrive(player: Player, world: World) {
        if (player.isInsideVehicle || player.passengers.isNotEmpty()) return player.hint("Сначала спешься")
        val spot = Location(world, 12.5, 68.0, 54.5, -155f, 26f)
        if (!world.isChunkLoaded(0, 3) || !world.worldBorder.isInside(spot) ||
            world.getBlockAt(12, 67, 54).type != Material.STONE ||
            !world.getBlockAt(12, 68, 54).isEmpty || !world.getBlockAt(12, 69, 54).isEmpty ||
            world.getBlockAt(15, 63, 48).type != Material.WATER || !world.getBlockAt(15, 64, 48).isEmpty
        ) return player.hint("К пруду сейчас не пройти")
        if (!player.teleport(spot, TeleportCause.PLUGIN)) return player.hint("Переход к пруду отменён")
        val inventory = player.inventory
        player.hint(when {
            inventory.firstEmpty() < 0 -> "Освободи ячейку для улова"
            inventory.itemInMainHand.type != Material.FISHING_ROD -> "Удочку в основную руку · ПКМ для заброса"
            else -> "ПКМ · забросить. Когда клюнет, нажми ещё раз"
        })
    }

    private fun Player.hint(text: String) = sendActionBar(ControlIcons.render(Component.text(text, NamedTextColor.AQUA)))

    override fun close() {
        closed = true
        clear()
        tasks.close()
        if (controls.isInitialized()) controls.value.close()
    }

    private companion object {
        const val WORLD = "rc_origin_spawn"
    }
}

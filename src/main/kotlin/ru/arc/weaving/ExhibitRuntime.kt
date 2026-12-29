package ru.arc.weaving

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import ru.arc.ARC
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.protection.ContainerProtection
import java.util.UUID
import java.util.logging.Level

/** One bounded wheel per module. No timers, chunk tickets or native inventories per mechanism. */
internal class ExhibitRuntime(
    private val plugin: Plugin,
    private val displays: Lazy<PaperPacketDisplays>,
    private val blocks: MutableMap<Material, BlockData>,
    val seats: ThroneSeats,
    val access: ContainerProtection,
    val buildable: (Player, List<Block>) -> Boolean,
) : Listener, AutoCloseable {
    private val controls = lazy(LazyThreadSafetyMode.NONE) { ExhibitControls(plugin, displays.value, ::activate) }
    private val scenes = LinkedHashMap<Block, ExhibitScene>()
    private val audience = ExhibitAudience<ExhibitScene>()
    private var phase = 0
    private val clicks = mutableMapOf<UUID, Long>()
    private val doors = mutableMapOf<Block, Block>()
    private class Selection(
        val c: ExhibitContext, val collect: (Block, Block) -> Unit, val expires: Long, var first: Block? = null,
    )
    private val selections = mutableMapOf<UUID, Selection>()

    private var shelves: MuseumShelves? = null
    private var garden: MuseumGarden? = null
    private var fishing: MuseumFishing? = null
    private var foundry: MuseumFoundry? = null
    private var reloadListener: Listener? = null

    fun start(giveRod: (Player, () -> Boolean) -> Unit) {
        plugin.server.pluginManager.registerEvents(this, plugin)
        if (ARC.serverName != "spawn") return
        shelves = MuseumShelves(plugin, displays)
        garden = MuseumGarden(plugin, displays)
        fishing = MuseumFishing(plugin, displays) { player ->
            giveRod(player) { fishing?.canReceiveRod(player) == true }
        }
        if (plugin.server.pluginManager.isPluginEnabled("Pylon") &&
            plugin.server.pluginManager.isPluginEnabled("Rebar")) {
            try {
                reloadListener = FoundryReload().also { plugin.server.pluginManager.registerEvents(it, plugin) }
                foundry = MuseumFoundry(plugin, displays, blocks)
            } catch (failure: LinkageError) {
                plugin.logger.log(Level.WARNING, "Museum foundry needs compatible Pylon and Rebar APIs", failure)
            } catch (failure: Exception) {
                plugin.logger.log(Level.WARNING, "Museum foundry unavailable", failure)
            }
        }
    }

    fun attach(base: Block, site: CabinetSite) {
        if (site.design.exhibit == null || scenes[base]?.context?.site == site) return
        detach(base)
        val c = ExhibitContext(base, site, this)
        val scene = ExhibitScene(c, displays.value, blocks)
        scenes[base] = scene
        audience.attach(scene, base.world.uid, base.x, base.y, base.z)
        guarded(c) {
            c.model.load(c)
            scene.render()
            // A fired vessel fits the native anchor. Overlay columns would intercept sneak-mining.
            if (!site.isVessel) controls.value.show(c)
        }
    }

    private inline fun guarded(c: ExhibitContext, action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            detach(c.base)
            plugin.logger.log(Level.WARNING, "Furniture interaction suspended ${c.key.value}", failure)
        }
    }

    fun detach(base: Block) {
        val scene = scenes.remove(base) ?: return
        audience.detach(scene)
        val c = scene.context
        if (controls.isInitialized()) controls.value.hide(c)
        if (c.site.design == Cabinet.SECRET_PASSAGE) doors.entries.removeIf { it.value == base }
        selections.entries.removeIf { it.value.c === c }
        scene.close()
    }

    fun tick() {
        shelves?.tick(plugin.server.currentTick)
        garden?.tick(plugin.server.currentTick)
        fishing?.tick(plugin.server.currentTick)
        foundry?.tick(plugin.server.currentTick)
        if (scenes.isEmpty()) return
        if (phase == 0) {
            val now = Bukkit.getCurrentTick().toLong()
            if (selections.isNotEmpty()) selections.entries.removeIf { now >= it.value.expires }
            for (viewer in plugin.server.onlinePlayers) {
                val at = viewer.location
                audience.observe(viewer.world.uid, at.x, at.y, at.z)
            }
            audience.schedule().forEach { settle(it, null) }
        }
        phase = (phase + 1) % 4
        audience.visit { scene ->
            val c = scene.context
            if (c.live() == null) detach(c.base)
            else guarded(c) { if (c.model.tick(c)) scene.render() }
        }
    }

    // Public frames can be seen farther away than the simulation radius. Clear transient
    // faces on the last viewer leaving as well as on logout, without waking other mechanisms.
    private fun settle(scene: ExhibitScene, id: UUID?) {
        val c = scene.context
        guarded(c) {
            if (id == null) c.model.rest() else c.model.leave(id)
            if (c.model.redrawAfterLeave && c.loaded) scene.render()
        }
    }

    fun inventory(base: Block) {
        val scene = scenes[base] ?: return
        val c = scene.context
        if (c.live() == null || c.product != null) return
        guarded(c) {
            c.model.inventory(c)
            scene.render()
        }
    }

    fun use(base: Block, player: Player, left: Boolean) {
        val site = scenes[base]?.context ?: return
        activate(player, site, left, null)
    }

    private fun activate(player: Player, c: ExhibitContext, left: Boolean, column: Int?) {
        val scene = scenes[c.base]?.takeIf { it.context === c } ?: return
        if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR || player.world != c.base.world ||
            player.eyeLocation.distanceSquared(c.at(0, 1, 0)) > 81.0 || clicks[player.uniqueId] == c.now
        ) return
        val barrel = c.live() ?: return
        val mine = c.owner == player.uniqueId
        if (!mine && (!c.model.publicUse || player.isSneaking)) return c.tell(player, "Это личная мебель")
        if (mine && !c.allows(player, c.base)) return c.tell(player, "Здесь нет доступа к мебели")
        clicks[player.uniqueId] = c.now
        if (player.isSneaking) {
            if (left) return c.tell(player, if (c.site.design.openFrame)
                "Shift + ЛКМ внизу по центру · Удерживай, чтобы снять"
            else "Чтобы снять, сломай основание с зажатым Shift")
            if (c.product != null) return c.tell(player, c.site.product!!.title)
            if (player.eyeLocation.distanceSquared(c.at(0, .5, 0)) > 36.0) return c.tell(player, "Подойди к мебели ближе")
            player.openInventory(barrel.inventory)
            return
        }
        guarded(c) {
            audience.touched(scene)
            c.model.click(c, c.aim(player, left, column))
            if (scenes[c.base] === scene && c.live() != null) scene.render()
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    fun left(event: PrePlayerAttackEntityEvent) {
        garden?.left(event)
        fishing?.left(event)
        if (controls.isInitialized()) controls.value.left(event)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    fun museum(event: PlayerInteractEvent) {
        garden?.use(event)
        fishing?.use(event)
        foundry?.use(event)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun protectMuseum(event: BlockBreakEvent) {
        garden?.protect(event)
        fishing?.protect(event)
        if (foundry != null && FoundryStand.at(event.block) && FoundryStand.present(event.block.world)) event.isCancelled = true
    }

    fun select(c: ExhibitContext, player: Player, onSelect: (Block, Block) -> Unit) {
        if (c.site.design == Cabinet.DIORAMA && player.uniqueId == c.owner) {
            selections[c.owner] = Selection(c, onSelect, c.now + 1200)
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun corner(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.item?.type != Material.STICK) return
        val player = event.player
        val choice = selections[player.uniqueId] ?: return
        val block = event.clickedBlock ?: return
        val c = choice.c
        if (choice.expires <= c.now || c.live() == null || c.base.world != player.world ||
            player.gameMode == GameMode.SPECTATOR || player.isDead || !c.allows(player, c.base)
        ) {
            selections.remove(player.uniqueId)
            return
        }
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        if (c.at(0, .5, 0).distanceSquared(block.location.toCenterLocation()) > 256 || !c.canBuild(player, block)) {
            return c.tell(player, "Выбери свой участок в 16 блоках от макета")
        }
        val first = choice.first
        if (first == null) {
            choice.first = block
            return c.tell(player, "Первый угол отмечен · ПКМ палкой по противоположному углу")
        }
        selections.remove(player.uniqueId)
        guarded(c) { choice.collect(first, block) }
    }

    /** A closed door blocks walking into its cell. Never write temporary barriers into builds. */
    fun passage(c: ExhibitContext, open: Boolean): Boolean {
        if (c.site.design != Cabinet.SECRET_PASSAGE) return false
        val foot = c.at(-1, 0, 0).block
        val top = foot.getRelative(0, 1, 0)
        if (!foot.world.isChunkLoaded(foot.x shr 4, foot.z shr 4) || !foot.isEmpty || !top.isEmpty) return false
        if (open) {
            doors.remove(foot, c.base)
            doors.remove(top, c.base)
        } else {
            val zone = BoundingBox.of(foot, top)
            if (foot.world.getNearbyEntities(zone).any { it is Player && it.gameMode != GameMode.SPECTATOR }) return false
            doors[foot] = c.base
            doors[top] = c.base
        }
        return true
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun move(event: PlayerMoveEvent) {
        if (doors.isEmpty() || event is PlayerTeleportEvent || !event.hasChangedBlock() ||
            event.player.gameMode == GameMode.SPECTATOR
        ) return
        val base = doors[event.to.block] ?: return
        if (doors[event.from.block] == base || scenes[base]?.context?.live() == null) return
        event.isCancelled = true
    }

    private fun leave(player: Player) {
        val id = player.uniqueId
        garden?.leave(id)
        fishing?.leave(id)
        selections.remove(id)
        clicks.remove(id)
        scenes.values.toList().forEach { settle(it, id) }
    }

    @EventHandler(priority = EventPriority.MONITOR) fun quit(event: PlayerQuitEvent) = leave(event.player)
    @EventHandler(priority = EventPriority.MONITOR) fun changed(event: PlayerChangedWorldEvent) = leave(event.player)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun mode(event: PlayerGameModeChangeEvent) = leave(event.player)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun died(event: PlayerDeathEvent) = leave(event.entity)

    override fun close() {
        HandlerList.unregisterAll(this)
        shelves?.close()
        shelves = null
        garden?.close()
        garden = null
        fishing?.close()
        fishing = null
        foundry?.close()
        foundry = null
        reloadListener?.let { HandlerList.unregisterAll(it) }
        reloadListener = null
        if (controls.isInitialized()) controls.value.close()
        scenes.values.forEach(ExhibitScene::close)
        scenes.clear()
        audience.clear()
        selections.clear()
        clicks.clear()
        doors.clear()
    }
}

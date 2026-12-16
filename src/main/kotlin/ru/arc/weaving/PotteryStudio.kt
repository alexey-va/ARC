package ru.arc.weaving

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.world.WorldLoadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.actionpanel.ActionPanelController
import ru.arc.paper.actionpanel.ActionPanelFrame
import ru.arc.paper.actionpanel.PaperActionPanels
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialControl
import ru.arc.paper.scene.SpatialControlController
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.scene.SpatialHitPlane
import ru.arc.paper.scene.SpatialInputProfile
import ru.arc.paper.scene.SpatialReach
import ru.arc.paper.scene.SpatialSceneKey
import ru.arc.paper.scene.SpatialSceneScope
import ru.arc.weaving.PotterySession.Action
import ru.arc.weaving.PotterySession.Page
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.logging.Level

/** The bench is shared scenery. The design, moving clay and controls belong to one potter. */
internal class PotteryStudio private constructor(
    private val plugin: Plugin, work: BudgetedTaskQueue,
    private val anchor: Anchor,
) : Listener, AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val displays = PaperPacketDisplays(plugin, "pottery-studio", work)
    private val blocks = mutableMapOf<Material, BlockData>()
    private val key = SpatialSceneKey("origin:pottery")
    private val editors = mutableMapOf<UUID, Editor>()
    private val idle = displays.createAudienceGroup { it.uniqueId !in editors }
    private var frame: SpatialControlFrame<Location, Int>? = null
    private var stall: ExhibitRenderer? = null
    private var example: ExhibitRenderer? = null
    private val clay = WorkshopMaterial("CLAY_BALL", ItemStack(Material.CLAY_BALL), MakerPottery().supplies().getValue(Material.CLAY_BALL))

    private class Editor(val wheel: PotterySession, val view: ExhibitRenderer, id: UUID) {
        val audience = SceneAudience.Private(id)
        val markKey = SpatialSceneKey("pottery:mark:$id")
        val glint = WorkshopGlint()
        var cue: Location? = null
        var mark: SpatialControlFrame<Location, Int>? = null
        var panel: ActionPanelFrame<Any, PotteryButton>? = null
    }

    private fun available(player: Player, at: Location) =
        player.isOnline && !player.isDead && player.gameMode != GameMode.SPECTATOR &&
            player.world == at.world && at.isChunkLoaded && player.location.distanceSquared(at) <= 49

    private val controls = PaperSpatialControls(plugin, displays, object : SpatialControlController<Location, Int>() {
        override fun current(player: Player, scene: SpatialSceneKey): SpatialControlFrame<Location, Int>? {
            val current = frame?.takeIf { available(player, it.context) } ?: return null
            return if (scene == key) current else editors[player.uniqueId]?.takeIf { scene == it.markKey }?.mark
        }

        override fun activate(player: Player, scene: SpatialSceneKey, context: Location, action: Int) {
            if (scene == key && current(player, scene)?.context === context) edit(player, context, null)
        }
    })

    private val panels = PaperActionPanels(plugin, displays, object : ActionPanelController<Any, PotteryButton>() {
        override fun frame(player: Player): ActionPanelFrame<Any, PotteryButton>? {
            val at = frame?.context ?: return null
            return editors[player.uniqueId]?.panel?.takeIf { available(player, at) }
        }

        override fun activate(player: Player, context: Any, action: PotteryButton) {
            val at = frame?.context ?: return
            if (frame(player)?.context === context) edit(player, at, action)
        }
    })

    private fun start() {
        plugin.server.pluginManager.registerEvents(this, plugin)
        Bukkit.getWorld(WORLD)?.let(::attach)
        tasks.runTimer(4L, 4L) {
            val at = frame?.context ?: return@runTimer
            val now = tick()
            val iterator = editors.iterator()
            while (iterator.hasNext()) {
                val (id, editor) = iterator.next()
                val player = Bukkit.getPlayer(id)
                if (player == null || !available(player, at) || now - editor.wheel.lastTouch !in 0..3600) {
                    iterator.remove()
                    release(id, editor)
                    continue
                }
                try {
                    val previous = editor.wheel.page
                    if (editor.wheel.advance(now)) {
                        if (previous != editor.wheel.page) updatePanel(player, editor, at)
                        draw(editor, at, now)
                    }
                    panels.refresh(player)
                    editor.cue?.let { editor.glint.guide(player, it) }
                } catch (failure: Exception) {
                    iterator.remove()
                    release(id, editor)
                    plugin.logger.log(Level.WARNING, "Pottery preview closed for one viewer", failure)
                }
            }
        }
    }

    private fun renderer(at: Location) = ExhibitRenderer(displays, blocks, at, anchor.facing, 6f, 4f)

    private fun attach(world: World) {
        if (world.name != WORLD || frame != null) return
        val at = Location(world, anchor.x, anchor.y, anchor.z)
        stall = renderer(at)
        stall?.render(ExhibitFrame().apply { potteryStall() }, SceneAudience.Public())
        example = renderer(at)
        example?.render(ExhibitFrame().apply {
            studioWheel(STARTER, 0.0)
            text("invite", "Гончарный круг · ЛКМ или ПКМ", 0, 3.00, 0, .62, 0xFFE0A6)
        }, SceneAudience.Public(idle))
        val current = potteryWheelFrame(at)
        frame = current
        controls.apply(key, current)
        plugin.logger.info("POTTERY_STUDIO ready world=${world.name} $anchor")
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun hit(event: PrePlayerAttackEntityEvent) = controls.workshopHit(key, event)

    private fun edit(player: Player, at: Location, button: PotteryButton?) {
        try {
            touch(player, at, button)
        } catch (failure: Exception) {
            leave(player)
            plugin.logger.log(Level.WARNING, "Pottery editor closed for one viewer", failure)
            hint(player, "Круг остановился. Проверь инвентарь.")
        }
    }

    private fun touch(player: Player, at: Location, button: PotteryButton?) {
        val id = player.uniqueId
        val now = tick()
        val editor = editors[id]
        if (editor == null) {
            if (button != null) return
            val eye = player.eyeLocation
            if ((eye.x - at.x) * anchor.facing.modX + (eye.z - at.z) * anchor.facing.modZ < .85) {
                hint(player, "Подойди к кругу спереди")
                return
            }
            val fresh = Editor(PotterySession(STARTER, now), renderer(at), id)
            editors[id] = fresh
            updatePanel(player, fresh, at)
            draw(fresh, at, now)
            panels.refresh(player)
            hint(player, "Выбери форму и глазурь или сразу нажми «Лепить»")
            player.playSound(at, Sound.BLOCK_DECORATED_POT_INSERT, .65f, 1.15f)
            return
        }
        val wheel = editor.wheel
        val before = wheel.page
        val action = when {
            button != null -> wheel.click(button, player.gameMode == GameMode.CREATIVE, now)
            wheel.page == Page.CLAY -> wheel.press(controls.target(editor.markKey, player) != null, now)
            wheel.page == Page.CONFIRM -> wheel.click(PotteryButton.BACK, false, now)
            else -> {
                hint(player, if (wheel.page == Page.READY) "Для обжига нажми «Обжиг»" else "Выбери действие справа")
                return
            }
        }
        when (action) {
            Action.BUSY -> return
            Action.LEAVE -> {
                leave(player)
                hint(player, "Работа отменена · Глина осталась у тебя")
                return
            }
            Action.FIRE -> if (fire(player, wheel.design, at)) return
            Action.MISS -> {
                hint(player, "Чуть мимо · Нажми на золотую метку")
                return
            }
            Action.MOULD, Action.FINISHED -> {
                player.playSound(at, Sound.BLOCK_MUD_PLACE, .65f, .72f + wheel.strokes * .1f)
                if (action == Action.FINISHED) {
                    player.playSound(at, Sound.BLOCK_DECORATED_POT_INSERT, .55f, 1.45f)
                    hint(player, "Форма готова · Выбери узор или нажми «Обжиг»")
                }
            }
            Action.OPEN, Action.ADJUST -> {
                player.playSound(at, Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, .45f, 1.25f)
                if (wheel.page == Page.CONFIRM) hint(player, "Подтверди обжиг · ${cost(player)}")
                else if (action == Action.ADJUST) hint(player, "Нажми ещё раз, чтобы сменить вариант")
            }
        }
        if (before != wheel.page || action == Action.MOULD) editor.glint.clear()
        if (wheel.page == Page.CLAY) guide(player, wheel)
        if (before != wheel.page || action == Action.ADJUST) {
            updatePanel(player, editor, at, samePage = before == wheel.page)
            panels.refresh(player)
        }
        draw(editor, at, now)
    }

    private fun cost(player: Player) =
        if (player.gameMode == GameMode.CREATIVE) "Без глины" else "${clay.need} комков глины"

    private fun updatePanel(player: Player, editor: Editor, at: Location, samePage: Boolean = false) {
        // A label change preserves all carriers. A new page invalidates the previous callbacks.
        val context = if (samePage) editor.panel?.context else null
        editor.panel = editor.wheel.panel(at, anchor.facing, cost(player), context ?: Any())
    }

    private fun guide(player: Player, wheel: PotterySession) =
        hint(player, "${wheel.instruction} · ЛКМ/ПКМ по метке · ${wheel.strokes + 1}/${PotterySession.STROKES}")

    private fun draw(editor: Editor, at: Location, now: Long) {
        val wheel = editor.wheel
        val phase = wheel.angle(now)
        val view = ExhibitFrame()
        val point = view.studioWheel(wheel.design, phase, wheel.strokes.takeIf { wheel.page == Page.CLAY })
        if (point != null) {
            val target = potteryMark(at, anchor.facing, point, editor.audience)
            editor.mark = target
            controls.apply(editor.markKey, target)
        } else if (editor.mark != null) {
            editor.mark = null
            controls.clear(editor.markKey)
        }
        editor.cue = point?.let { at.potteryPoint(anchor.facing, it.x, it.y, it.z) }
            ?: editor.panel?.layout?.guidePoint(at, anchor.facing)
        editor.panel?.let { view.potteryTablet(it.layout) }
        editor.view.render(view, editor.audience)
    }

    private fun fire(player: Player, design: PotteryDesign, at: Location): Boolean {
        val product = checkNotNull(ExhibitProduct.create(design.encode(), design.title))
        val output = Cabinet.POTTERY.item(product)
        val inventory = player.inventory
        when (val exchange = exchangeWorkshop(inventory.storageContents, output, listOf(clay), 1, player.gameMode == GameMode.CREATIVE)) {
            LoomPattern.Exchange.Missing -> hint(player, "Положи ${clay.need} комков глины в основной инвентарь")
            LoomPattern.Exchange.Full -> hint(player, "Освободи место и повтори обжиг")
            is LoomPattern.Exchange.Ready -> {
                inventory.storageContents = exchange.storage
                leave(player)
                player.playSound(at, Sound.BLOCK_FIRE_EXTINGUISH, .45f, 1.55f)
                player.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .9f, 1.15f)
                player.spawnParticle(Particle.WAX_ON, at.clone().add(0.0, 1.9, 0.0), 4, .14, .20, .14, .01)
                player.sendMessage(Component.text("${design.title} в инвентаре", TextColor.color(0xB1E9DD)))
                hint(player, "Поставь на пол · Снять — Shift + ЛКМ")
                return true
            }
        }
        return false
    }

    private fun tick() = Bukkit.getCurrentTick().toLong()
    private fun hint(player: Player, message: String) = player.sendActionBar(Component.text(message, TextColor.color(0xFFDE9C)))
    private fun leave(player: Player) {
        val id = player.uniqueId
        editors.remove(id)?.let { release(id, it) }
    }

    private fun release(id: UUID, editor: Editor) {
        panels.clear(id)
        controls.clear(editor.markKey)
        editor.view.close()
    }

    @EventHandler fun load(e: WorldLoadEvent) {
        try {
            attach(e.world)
        } catch (failure: Exception) {
            detach()
            plugin.logger.log(Level.WARNING, "Could not restore the pottery studio", failure)
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unload(e: WorldUnloadEvent) { if (frame?.context?.world == e.world) detach() }
    @EventHandler fun quit(e: PlayerQuitEvent) = leave(e.player)
    @EventHandler fun death(e: PlayerDeathEvent) = leave(e.player)
    @EventHandler fun change(e: PlayerChangedWorldEvent) = leave(e.player)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleport(e: PlayerTeleportEvent) = leave(e.player)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun mode(e: PlayerGameModeChangeEvent) = leave(e.player)

    private fun detach() {
        frame = null
        controls.clear(key)
        editors.forEach(::release)
        editors.clear()
        stall?.close()
        stall = null
        example?.close()
        example = null
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        tasks.close()
        detach()
        panels.close()
        controls.close()
        idle.close()
        displays.close()
    }

    companion object {
        private const val WORLD = "rc_origin_spawn"

        // A round jug with the turquoise glaze and two gilded handles of the shelf amphora.
        internal val STARTER = PotteryDesign.jug
        private data class Anchor(val x: Double, val y: Double, val z: Double, val facing: BlockFace)

        // Reading an optional Spawn module may touch the disk. Only attach it to the same live generation.
        fun prepare(plugin: Plugin, work: BudgetedTaskQueue, tasks: LifecycleTaskScope, ready: (PotteryStudio) -> Unit) {
            val root = plugin.dataPath
            val logger = plugin.logger
            val token = tasks.token()
            tasks.runAsync(token) {
                val at = try {
                    anchor(root) ?: return@runAsync
                } catch (failure: Exception) {
                    logger.log(Level.WARNING, "Invalid pottery studio configuration", failure)
                    return@runAsync
                }
                tasks.runSync(token) {
                    val studio = PotteryStudio(plugin, work, at)
                    try {
                        studio.start()
                        ready(studio)
                    } catch (failure: Exception) {
                        studio.close()
                        logger.log(Level.WARNING, "Pottery studio disabled", failure)
                    }
                }
            }
        }

        private fun anchor(root: Path): Anchor? {
            fun read(name: String): Config? {
                val path = ConfigManager.moduleYamlRelative(root, name)
                if (!Files.isRegularFile(root.resolve(path))) return null
                return Config(root, path)
            }
            val spawn = read("origin-spawn.yml") ?: return null
            if (!spawn.bool("enabled", false) || spawn.string("world", "") != WORLD) return null
            val config = read("origin-attractions.yml") ?: return null
            if (!config.bool("pottery.enabled", false) || config.string("world", "") != WORLD) return null
            fun point(field: String) = requireNotNull(config.doubleOrNull("pottery.$field")?.takeIf(Double::isFinite)) {
                "Missing or invalid pottery.$field"
            }
            return Anchor(point("x"), point("y"), point("z"), potteryFacing(config.string("pottery.facing", "EAST")))
        }
    }
}

internal fun potteryFacing(raw: String): BlockFace {
    val facing = BlockFace.valueOf(raw.trim().uppercase())
    require(facing in setOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
        "pottery.facing must be a cardinal direction"
    }
    return facing
}

/** One public input carrier. It cannot change a design, confirm a purchase or consume clay. */
internal fun potteryWheelFrame(at: Location) = SpatialControlFrame(at, SceneAudience.Public(), SpatialSceneScope.World,
    listOf(exhibitBox(at.clone().add(0.0, .94, 0.0), 0, 1.22f, 2.12f)),
    SpatialInputProfile.ENTITY_RIGHT_EARLY, SpatialReach.NativeInteraction)

/** Reuse the public carrier's empty-hand gesture, but judge only this player's current mark. */
internal fun potteryMark(at: Location, face: BlockFace, point: ClayMark, audience: SceneAudience.Private) =
    SpatialControlFrame(at, audience, SpatialSceneScope.Viewer(audience.viewerId), listOf(
        SpatialControl("thumb", 0, listOf(SpatialHitPlane(
            at.potteryPoint(face, point.x, point.y, point.z), .32, .32, true)), null),
    // A native click already had to reach the front of the wheel. The clay can be deeper
    // inside that same carrier, so do not impose the survival range a second time.
    ), SpatialInputProfile.EXTERNAL_RAY, SpatialReach.Fixed(5.5))

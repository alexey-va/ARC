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
import org.bukkit.entity.Interaction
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
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialControlController
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.scene.SpatialInputProfile
import ru.arc.paper.scene.SpatialReach
import ru.arc.paper.scene.SpatialSceneKey
import ru.arc.paper.scene.SpatialSceneScope
import ru.arc.weaving.PotterySession.Action
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.logging.Level

/** The street stall is scenery. Only the fired item enters the normal protected cabinet lifecycle. */
internal class PotteryStudio private constructor(
    private val plugin: Plugin, work: BudgetedTaskQueue,
    private val x: Double, private val y: Double, private val z: Double,
) : Listener, AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val displays = PaperPacketDisplays(plugin, "pottery-studio", work)
    private val blocks = mutableMapOf<Material, BlockData>()
    private val key = SpatialSceneKey("origin:pottery")
    private val facing = BlockFace.EAST
    private val editors = mutableMapOf<UUID, Editor>()
    private val idle = displays.createAudienceGroup { it.uniqueId !in editors }
    private var frame: SpatialControlFrame<Location, Int>? = null
    private var stall: ExhibitRenderer? = null
    private var example: ExhibitRenderer? = null
    private val clay = WorkshopMaterial("CLAY_BALL", ItemStack(Material.CLAY_BALL), MakerPottery().supplies().getValue(Material.CLAY_BALL))
    private class Editor(val wheel: PotterySession, val view: ExhibitRenderer, val audience: SceneAudience.Private)

    private val controls = PaperSpatialControls(plugin, displays, object : SpatialControlController<Location, Int>() {
        override fun current(player: Player, scene: SpatialSceneKey) = frame?.takeIf {
            scene == key && player.world == it.context.world && player.gameMode != GameMode.SPECTATOR &&
                it.context.isChunkLoaded
        }

        override fun activate(player: Player, scene: SpatialSceneKey, context: Location, action: Int) {
            if (current(player, scene)?.context === context) edit(player, action, false)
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
                if (player == null || !player.isOnline || player.world != at.world || player.isDead ||
                    player.location.distanceSquared(at) > 49 || now - editor.wheel.lastTouch !in 0..3600
                ) {
                    iterator.remove()
                    editor.view.close()
                } else if (editor.wheel.advance(now)) {
                    try {
                        draw(editor, now)
                    } catch (failure: Exception) {
                        iterator.remove()
                        editor.view.close()
                        plugin.logger.log(Level.WARNING, "Pottery preview closed for one viewer", failure)
                    }
                }
            }
        }
    }

    private fun renderer(at: Location) = ExhibitRenderer(displays, blocks, at, facing, 6f, 4f)

    private fun attach(world: World) {
        if (world.name != WORLD || frame != null) return
        val at = Location(world, x, y, z)
        stall = renderer(at)
        stall?.render(ExhibitFrame().apply { potteryStall() }, SceneAudience.Public())
        example = renderer(at)
        example?.render(ExhibitFrame().apply {
            PotteryDesign.presets[3].draw(this, false, 0.0)
            text("title", "Гончарная мастерская", 0, 3.42, 0, .86, 0xFFD58D)
            text("invite", "ПКМ по кругу · Лепить", 0, 3.12, 0, .65, 0xA8EFDF)
        }, SceneAudience.Public(idle))
        val targets = potteryTargets(at)
        val current = SpatialControlFrame(at, SceneAudience.Public(), SpatialSceneScope.World, targets,
            SpatialInputProfile.ENTITY_RIGHT_EARLY, SpatialReach.NativeInteraction)
        frame = current
        controls.apply(key, current)
        plugin.logger.info("POTTERY_STUDIO ready world=${world.name} x=$x y=$y z=$z")
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    fun left(event: PrePlayerAttackEntityEvent) {
        if (event.attacked !is Interaction || !controls.ownsNative(key, event.attacked)) return
        if (event.willAttack() && event.isCancelled) return
        event.isCancelled = true
        val hit = controls.target(key, event.player) ?: return
        edit(event.player, hit.action, true)
    }

    private fun edit(player: Player, column: Int, left: Boolean) {
        try {
            touch(player, column, left)
        } catch (failure: Exception) {
            leave(player)
            plugin.logger.log(Level.WARNING, "Pottery editor closed for one viewer", failure)
            hint(player, "Круг остановился. Проверь инвентарь перед новой работой.")
        }
    }

    private fun touch(player: Player, column: Int, left: Boolean) {
        val at = frame?.context ?: return
        val id = player.uniqueId
        val now = tick()
        val free = player.gameMode == GameMode.CREATIVE
        val editor = editors[id]
        if (editor == null) {
            val starter = PotteryDesign.presets.random()
            val newEditor = Editor(PotterySession(starter, now), renderer(at), SceneAudience.Private(id))
            editors[id] = newEditor
            draw(newEditor, now)
            player.sendMessage(Component.text("ЛКМ и ПКМ по вазе меняют форму. Зажми Shift, чтобы выбрать другой параметр.", TextColor.color(0xB1E9DD)))
            player.sendMessage(Component.text("Краски меняют глазурь. Для обжига нажми на золотую кнопку. " +
                if (free) "В творческом режиме глина не нужна." else "Нужно ${clay.need} комков глины.", TextColor.color(0xF5D99A)))
            player.playSound(at, Sound.BLOCK_DECORATED_POT_INSERT, .65f, 1.15f)
            return
        }
        val wheel = editor.wheel
        val action = wheel.touch(column, left, player.isSneaking, free, now)
        when (action) {
            Action.BUSY -> return
            Action.TOUCH_CLAY -> hint(player, "Сначала измени изделие · ЛКМ или ПКМ по вазе")
            Action.CONFIRM -> {
                hint(player, if (!wheel.armed) "ПКМ по золоту · Подготовить обжиг"
                    else if (free) "ЛКМ по золоту · Обжечь без глины"
                    else "ЛКМ по золоту · Потратить ${clay.need} комков глины")
                player.playSound(at, Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, .6f, 1.1f)
            }
            Action.FIRE -> if (fire(player, wheel.design, at)) return
            Action.SHAPE, Action.SELECT -> {
                player.playSound(at, if (action == Action.SELECT) Sound.UI_BUTTON_CLICK else Sound.BLOCK_MUD_PLACE,
                    .5f, if (left) .9f else 1.2f)
                hint(player, "${wheel.field.label} · ${wheel.design.value(wheel.field)}")
            }
        }
        draw(editor, now)
    }

    private fun draw(editor: Editor, now: Long) {
        val wheel = editor.wheel
        val field = wheel.field
        val frame = ExhibitFrame()
        wheel.design.draw(frame, false, wheel.angle(now))
        with(frame) {
            text("field", "${field.ordinal + 1}/${PotteryField.entries.size}  ${field.label} · ${wheel.design.value(field)}",
                0, 3.42, .16, .79, 0xFFE2A5)
            text("help", "ЛКМ / ПКМ · Изменить    С Shift · Выбрать", 0, 3.12, .16, .53, 0xB2EBDF)
            text("glaze", "Глазурь", -1.05, 1.73, .22, .52, 0xA0EBF3)
            text("fire", if (wheel.armed) "ЛКМ · Обжечь" else "ПКМ · Обжиг", 1.15, 1.73, .22, .5, 0xFFCC84)
        }
        editor.view.render(frame, editor.audience)
    }

    private fun fire(player: Player, design: PotteryDesign, at: Location): Boolean {
        val product = checkNotNull(ExhibitProduct.create(design.encode(), design.title))
        val output = Cabinet.POTTERY.item(product)
        val inventory = player.inventory
        when (val exchange = exchangeWorkshop(inventory.storageContents, output, listOf(clay), 1, player.gameMode == GameMode.CREATIVE)) {
            LoomPattern.Exchange.Missing -> hint(player, "Положи ${clay.need} комков глины в основной инвентарь")
            LoomPattern.Exchange.Full -> hint(player, "Освободи место в инвентаре и повтори обжиг")
            is LoomPattern.Exchange.Ready -> {
                inventory.storageContents = exchange.storage
                leave(player)
                player.playSound(at, Sound.BLOCK_FIRE_EXTINGUISH, .45f, 1.55f)
                player.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .9f, 1.15f)
                player.spawnParticle(Particle.WAX_ON, at.clone().add(0.0, 1.9, 0.0), 24, .33, .45, .33, .02)
                player.sendMessage(Component.text("${design.title} в инвентаре. Поставь дома на ровный пол. Shift + ЛКМ по основанию снимет изделие.", TextColor.color(0xB1E9DD)))
                return true
            }
        }
        return false
    }

    private fun tick() = Bukkit.getCurrentTick().toLong()
    private fun hint(player: Player, message: String) = player.sendActionBar(Component.text(message, TextColor.color(0xFFDE9C)))
    private fun leave(player: Player) { editors.remove(player.uniqueId)?.view?.close() }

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
        editors.values.forEach { it.view.close() }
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
        controls.close()
        idle.close()
        displays.close()
    }

    companion object {
        private const val WORLD = "rc_origin_spawn"

        private data class Anchor(val x: Double, val y: Double, val z: Double)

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
                    val studio = PotteryStudio(plugin, work, at.x, at.y, at.z)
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
            return Anchor(point("x"), point("y"), point("z"))
        }
    }
}

/** East-facing studio. Local +X is north. Only the small gold stamp can consume clay. */
internal fun potteryTargets(at: Location) = listOf(
    exhibitBox(at.clone().add(.10, 1.03, 1.032), -1, .68f, .52f),
    exhibitBox(at.clone().add(0.0, .94, 0.0), 0, 1.22f, 2.04f),
    exhibitBox(at.clone().add(.34, 1.07, -1.246), 1, .48f, .35f),
)

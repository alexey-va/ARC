package ru.arc.drawers

import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.Lockable
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.config.EmptyConfig
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.PaperArcRuntime
import ru.arc.logging.ArcLogging
import ru.arc.logging.LoggingConfigSource
import ru.arc.logging.paper.PaperLoggingPlatform
import ru.arc.observability.RuntimeHealthContribution
import ru.arc.observability.RuntimeHealthState
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.runtime.PaperPluginHotload
import ru.arc.paper.runtime.PaperPluginRuntime
import ru.arc.protection.ContainerProtection
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.logging.Level

class ArcDrawersPlugin : JavaPlugin() {
    private val hotload = PaperPluginHotload(this, ::stopRuntime)
    private var runtime: PaperPluginRuntime? = null
    private var packets: PaperPacketDisplays? = null
    private var drained: CompletionStage<*> = CompletableFuture.completedFuture(Unit)

    override fun onEnable() {
        hotload.beginGeneration()
        hotload.register()
        PaperArcRuntime.installScheduling(this)
        ArcLogging.install(PaperLoggingPlatform(name, name), LoggingConfigSource { EmptyConfig })
        val lifecycle = PaperPluginRuntime(this, "arc-drawers").also { runtime = it }
        lifecycle.start("version" to pluginMeta.version)
        lifecycle.registerHealth("drawers") {
            RuntimeHealthContribution(state = if (packets == null) RuntimeHealthState.STARTING else RuntimeHealthState.UP)
        }
        val work = lifecycle.own(BudgetedTaskQueue(lifecycle.tasks, maximumSteps = 128, maximumNanos = 1_000_000))
        val displays = PaperPacketDisplays(this, "arc-drawers", work).also { packets = it }
        val visuals = DrawerVisuals(displays) { logger.log(Level.WARNING, "Drawer facade update failed", it) }
        val store = DrawerStore(this)
        lifecycle.own(AutoCloseable(store::clear))
        val controllers = lifecycle.own(DrawerControllers(store, visuals::refresh))
        store.onDrawerChanged = controllers::drawerChanged
        val items = lifecycle.own(DrawerItems(this))
        items.register()
        server.pluginManager.registerEvents(items, this)
        server.onlinePlayers.forEach(items::discoverFor)
        val accounts = server.pluginManager.getPlugin("HuskSync")?.takeIf { it.isEnabled }?.let(::SharedMuseumStock)
        val museum = lifecycle.own(MuseumDrawer(this, store, items, accounts) { block, drawer ->
            if (drawer == null) visuals.forget(block) else visuals.refresh(block, drawer)
        })
        val discovery = DrawerDiscovery(store, visuals, work, controllers, museum)
        val controllerVisuals = lifecycle.own(ControllerVisuals(displays, work) {
            logger.log(Level.WARNING, "Could not show controller network", it)
        })
        val guidance = DrawerGuidance(this, store, DrawerGuideVisuals(displays), controllers, controllerVisuals)
        val placement = DrawerPlacement(this, items)
        server.pluginManager.registerEvents(discovery, this)
        server.pluginManager.registerEvents(guidance, this)
        server.pluginManager.registerEvents(DrawerGameplay(store, items, visuals, guidance, placement, museum), this)
        val protection = ContainerProtection()
        val allows: (Player, Block) -> Boolean = { player, block ->
            protection.allows(player, block) && (block.getState(false) as? Lockable)?.isLocked == false
        }
        val storage = ControllerStorage(controllers, museum, allows)
        server.pluginManager.registerEvents(DiskRackGameplay(store.disks, items, controllers, placement, allows), this)
        val menu = lifecycle.own(ControllerMenu(this, storage))
        server.pluginManager.registerEvents(menu, this)
        server.pluginManager.registerEvents(ControllerGameplay(store, items, controllers, placement, storage, menu), this)
        lifecycle.tasks.runTimer(5L, 5L) { menu.tick() }
        lifecycle.tasks.runTimer(5L, 10L) { museum.refreshNearby() }
        server.pluginManager.registerEvents(DrawerHoppers(store, visuals, controllers), this)
        lifecycle.tasks.runSync { server.worlds.forEach { world -> world.loadedChunks.forEach(discovery::discover) } }
        lifecycle.tasks.runTimer(1L, 2L) { server.onlinePlayers.forEach(guidance::refresh) }
        val command = DrawerCommand(this, items, controllers, menu, discovery::pendingChunks) {
            runtime === lifecycle && packets === displays
        }
        requireNotNull(getCommand("arcdrawers")).apply {
            setExecutor(command)
            tabCompleter = command
        }
        lifecycle.reportHealthEvery(1200L)
        lifecycle.ready("storage" to "chunk-pdc+disks")
    }

    private fun stopRuntime(): Map<String, CompletionStage<*>> {
        val lifecycle = runtime
        if (lifecycle != null) {
            runtime = null
            drained = packets?.closeAsync() ?: CompletableFuture.completedFuture(Unit)
            packets = null
            lifecycle.close()
            hotload.retireGameplayRegistrations()
        }
        return mapOf("facades" to drained)
    }

    override fun onDisable() {
        hotload.prepare()
        hotload.close()
    }
}

/** Only loaded chunks have facades. The shared native queue slices discovery of storage walls. */
private class DrawerDiscovery(
    private val store: DrawerStore,
    private val visuals: DrawerVisuals,
    private val work: BudgetedTaskQueue,
    private val controllers: DrawerControllers,
    private val museum: MuseumDrawer,
) : Listener {
    private data class Address(val world: UUID, val chunk: Long)
    private val pending = HashMap<Address, Any>()
    val pendingChunks get() = pending.size

    @EventHandler
    fun loaded(event: ChunkLoadEvent) {
        controllers.chunkChanged(event.chunk)
        discover(event.chunk)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun worldUnloaded(event: WorldUnloadEvent) = controllers.worldUnloaded(event.world.uid)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unloaded(event: ChunkUnloadEvent) {
        val chunk = event.chunk
        museum.unload(chunk)
        controllers.chunkChanged(chunk, unloading = true)
        pending.remove(Address(chunk.world.uid, chunk.chunkKey))
        store.cachedBlocks(chunk).forEach(visuals::forget)
    }

    fun discover(chunk: Chunk) {
        museum.discover(chunk)
        val positions = store.positions(chunk).iterator()
        if (!positions.hasNext()) return
        val address = Address(chunk.world.uid, chunk.chunkKey)
        val token = Any()
        pending[address] = token
        work.submit({ pending[address] === token && chunk.isLoaded }) {
            val block = store.blockAt(chunk, positions.next())
            if (block.type == Material.BARREL) {
                store.find(block)?.drawer?.let { visuals.refresh(block, it) }
            }
            !positions.hasNext()
        }.whenComplete { _, _ -> pending.remove(address, token) }
    }
}

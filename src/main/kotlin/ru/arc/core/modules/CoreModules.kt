package ru.arc.core.modules

import com.github.retrooper.packetevents.PacketEvents
import kotlinx.coroutines.cancel
import net.milkbowl.vault.economy.Economy
import org.bukkit.Bukkit
import org.bukkit.plugin.RegisteredServiceProvider
import ru.arc.ARC
import ru.arc.TitleInput
import ru.arc.audit.AuditManager
import ru.arc.board.BoardManager
import ru.arc.common.locationpools.LocationPoolManager
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.config.LocationPoolConfig
import ru.arc.core.Tasks
import ru.arc.core.PluginModule
import ru.arc.core.ScheduledTask
import ru.arc.core.repeating
import ru.arc.core.ticks
import ru.arc.chat.ChatModeService
import ru.arc.hooks.HookRegistry
import ru.arc.leafdecay.LeafDecayManager
import ru.arc.misc.JoinMessagesManager
import ru.arc.misc.JoinMessageCatalogManager
import ru.arc.misc.PluginUpdateNotifications
import ru.arc.mobspawn.MobSpawnManager
import ru.arc.network.NetworkRegistry
import ru.arc.config.ArcRedisConfig
import ru.arc.redis.RedisConnection
import ru.arc.paper.redis.PaperRedisClient
import ru.arc.paper.api.ArcRedisSettings
import ru.arc.redis.RedisConfigBootstrap
import ru.arc.redis.RedisModuleConfig
import ru.arc.sync.CMISync
import ru.arc.sync.duels.DuelStatsBridge
import ru.arc.sync.duels.DuelsSync
import ru.arc.sync.SkillsSync
import ru.arc.sync.SlimefunSync
import ru.arc.sync.SyncManager
import ru.arc.treasure.core.Treasures
import ru.arc.treasure.pouch.Pouches
import ru.arc.treasurechests.HuntFurnitureJanitor
import ru.arc.treasurechests.HuntFurnitureRegistry
import ru.arc.treasurechests.TreasureHuntManager
import ru.arc.treasurechests.TreasureHuntGrapple
import ru.arc.treasurechests.TreasureHuntRegistry
import ru.arc.treasurechests.TreasureHuntAutoStart
import ru.arc.treasurechests.PaperHuntAutoStartWorld
import ru.arc.treasurechests.FileHuntAutoStartStore
import ru.arc.util.CooldownManager
import ru.arc.util.HeadTextureCache
import ru.arc.util.Logging.info
import ru.arc.util.ParticleManager
import ru.arc.xserver.XActionManager
import ru.arc.xserver.announcements.AnnounceManager
import ru.arc.bschests.PersonalLootModule as PersonalLoot

// ==================== Priority 10: Core Infrastructure ====================

/**
 * Redis connection module.
 */
object RedisModule : PluginModule {
    override val name = "Redis"
    override val priority = 10
    private var activeConnection: RedisConnection? = null
    private var activeOrigin: String? = null
    internal var bindingGeneration = 0L
        private set

    private data class Prepared(val connection: RedisConnection?, val origin: String, val client: PaperRedisClient?)
    @Volatile private var prepared: Prepared? = null
    private var retirement = java.util.concurrent.CompletableFuture.completedFuture<Void>(null)

    internal fun drained() = retirement.copy()

    /** Fresh detached read: a rejected transport edit must not alter the active config cache. */
    internal fun requireReloadCompatible(root: java.nio.file.Path) {
        val detached = RedisModuleConfig(Config(root, ConfigManager.moduleYamlRelative(root, "redis.yml")))
        val connection = if (detached.enabled) detached.connection() else null
        check(connection == activeConnection && detached.serverName == (activeOrigin ?: ARC.serverName)) {
            "Redis endpoint, credentials, enabled state or server-name changed; a server restart is required. The active runtime was retained."
        }
    }

    internal fun preparedClient(): PaperRedisClient? = prepared?.client ?: ARC.redisManager
    internal fun preparedOrigin(): String = prepared?.origin ?: checkNotNull(ARC.serverName)

    /** Disk, pool acquisition and discarded-candidate cleanup belong to ARC's worker. */
    internal fun prepareOnWorker(root: java.nio.file.Path, service: ru.arc.paper.api.ArcRedisService, owner: String) {
        discardPreparedOnWorker()
        RedisConfigBootstrap.ensure(root)
        val redis = RedisModuleConfig.load(root)
        val connection = if (redis.enabled) redis.connection() else null
        val origin = redis.serverName
        val replacement = if (connection != null && (activeConnection != connection || activeOrigin != origin || ARC.redisManager == null)) {
            PaperRedisClient.open(service, owner, connection, origin)
        } else null
        prepared = Prepared(connection, origin, replacement)
    }

    internal fun discardPreparedOnWorker() {
        prepared?.client?.close()
        prepared = null
    }

    override fun init() {
        val candidate = checkNotNull(prepared) { "Redis preparation is not ready" }
        prepared = null
        ARC.serverName = candidate.origin
        val connection = candidate.connection
        if (connection == null) {
            if (activeConnection != null) bindingGeneration++
            ARC.redisManager?.let { old -> ARC.instance.retireInBackground { old.close() } }
            ARC.redisManager = null
            activeConnection = null
            activeOrigin = null
            ARC.instance.redisService.clearPrimary()
            info("Redis disabled — skipping connection (redis.enabled=false)")
            return
        }

        // ConfigModule refreshes ARC.serverName later in the lifecycle; bind
        // this immutable lease to the current Redis configuration directly.
        val origin = candidate.origin
        ARC.instance.redisService.configurePrimary(
            ArcRedisSettings(connection.host, connection.port, connection.username, connection.password), origin,
        )
        if (ARC.redisManager != null && activeConnection == connection && activeOrigin == origin) return
        val replacement = checkNotNull(candidate.client) { "Redis replacement was not prepared" }
        ARC.redisManager?.let { old -> ARC.instance.retireInBackground { old.close() } }
        ARC.redisManager = replacement
        activeConnection = connection
        activeOrigin = origin
        bindingGeneration++
        info("Acquired shared Redis connection")
    }

    override fun reload() = init()

    override fun shutdown() {
        if (activeConnection != null) bindingGeneration++
        retirement = ARC.redisManager?.let { client ->
            val backpacks = ru.arc.backpacks.BackpacksModule.storageDrained()
            // closeAfter runs inline for a settled stage. Retire that client on ARC's cleanup worker.
            if (backpacks.isDone) {
                java.util.concurrent.CompletableFuture.allOf(backpacks, ARC.instance.retireInBackground(client::close))
            } else client.closeAfter(backpacks)
        } ?: java.util.concurrent.CompletableFuture.completedFuture(null)
        ARC.redisManager = null
        activeConnection = null
        activeOrigin = null
        ARC.instance.redisService.clearPrimary()
    }
}

/**
 * Network registry for cross-server communication.
 */
object NetworkModule : PluginModule {
    override val name = "Network"
    override val priority = 20

    override fun init() {
        val redis = ARC.redisManager ?: return
        val registry = NetworkRegistry(redis)
        registry.init()
        ARC.networkRegistry = registry
    }

    override fun shutdown() {
        ARC.networkRegistry?.shutdown()
        ARC.networkRegistry = null
    }
}

/**
 * Hook registry for external plugin integrations.
 */
object HooksModule : PluginModule {
    private var retirement = java.util.concurrent.CompletableFuture.completedFuture<Void>(null)
    fun drained(): java.util.concurrent.CompletableFuture<Void> = retirement.copy()

    override val name = "Hooks"
    override val priority = 15
    private var pluginUpdateNotifications: PluginUpdateNotifications? = null

    override fun init() {
        val registry = HookRegistry()
        try {
            registry.setupHooks()
            reloadPluginUpdateNotifications()
            ARC.hookRegistry = registry
            Tasks.scheduler.runLater(1L, Runnable { if (!registry.isClosed) registry.setupHooks() })
        } catch (failure: Throwable) {
            runCatching { pluginUpdateNotifications?.close() }.exceptionOrNull()?.let(failure::addSuppressed)
            pluginUpdateNotifications = null
            runCatching { retirement = registry.closeAsync() }
                .exceptionOrNull()
                ?.let(failure::addSuppressed)
            throw failure
        }
    }

    override fun reload() {
        reloadPluginUpdateNotifications()
        ARC.hookRegistry?.let { registry ->
            registry.setupHooks()
            registry.refreshFurnitureGalleryTargets()
        }
    }

    override fun shutdown() {
        val registry = ARC.hookRegistry
        ARC.hookRegistry = null
        val notifications = pluginUpdateNotifications
        pluginUpdateNotifications = null
        try {
            TitleInput.shutdown()
        } finally {
            try {
                notifications?.close()
            } finally {
                if (registry != null) retirement = registry.closeAsync()
            }
        }
    }

    private fun reloadPluginUpdateNotifications() {
        val config = checkNotNull(ConfigManager.get("${ARC.instance.dataPath}/modules/misc.yml")) {
            "modules/misc.yml must be prepared before HooksModule starts"
        }
        val players = config.stringListOrNull(PluginUpdateNotifications.CONFIG_KEY).orEmpty()
        if (players.isEmpty()) {
            pluginUpdateNotifications?.close()
            pluginUpdateNotifications = null
        } else {
            val notifications = pluginUpdateNotifications ?: PluginUpdateNotifications(PacketEvents.getAPI().eventManager)
                .also { pluginUpdateNotifications = it }
            notifications.reload(players)
        }
    }
}

/**
 * Vault economy integration.
 */
object EconomyModule : PluginModule {
    override val name = "Economy"
    override val priority = 25

    private var economy: Economy? = null

    @JvmStatic
    fun getEconomy(): Economy? = economy

    override fun init() {
        ARC.instance.server.pluginManager
            .getPlugin("Vault") ?: return
        val rsp: RegisteredServiceProvider<Economy>? =
            ARC.instance.server.servicesManager
                .getRegistration(Economy::class.java)
        economy = rsp?.provider
    }

    override fun shutdown() {
        economy = null
    }
}

// ==================== Priority 30-50: Configuration ====================

/**
 * Server name and base configuration.
 */
object ConfigModule : PluginModule {
    override val name = "Config"
    override val priority = 30

    override fun init() {
        ARC.serverName = ArcRedisConfig.get().serverName
    }

    override fun reload() {
        ARC.serverName = ArcRedisConfig.get().serverName
    }

    override fun shutdown() {}
}

/**
 * Location pools configuration.
 */
object LocationPoolModule : PluginModule {
    override val name = "LocationPools"
    override val priority = 35
    @Volatile private var prepared: LocationPoolConfig? = null
    private var ready = java.util.concurrent.CompletableFuture.completedFuture<Void>(null)
    internal fun readiness(): java.util.concurrent.CompletableFuture<Void> = ready.copy()

    internal fun prepareOnWorker(root: java.nio.file.Path) {
        if (ARC.plugin?.locationPoolConfig != null) return
        discardPreparedOnWorker()
        prepared = LocationPoolConfig.open(root)
    }

    internal fun discardPreparedOnWorker() {
        val unused = prepared
        prepared = null
        unused?.closeAsync()?.join() // ARC preparation/retirement worker only.
    }

    override fun init() {
        if (ARC.instance.locationPoolConfig != null) {
            ru.arc.common.locationpools.LocationPoolEditor.reloadConfig()
            return
        }
        val config = checkNotNull(prepared) { "Location pools have not been prepared" }
        prepared = null
        config.bindInitialPools()
        ARC.instance.locationPoolConfig = config
        LocationPoolManager.clear()
        config.initialPools.forEach(LocationPoolManager::addPool)
        config.startSaveTask(Tasks.scheduler)
        LocationPoolManager.init()
        ready = java.util.concurrent.CompletableFuture.completedFuture(null)
    }

    override fun reload() {
        val plugin = ARC.instance
        val config = plugin.locationPoolConfig ?: return init()
        try {
            val pools = config.prepareReload().join()
            config.bindReload(pools)
            LocationPoolManager.clear()
            pools.forEach(LocationPoolManager::addPool)
            ru.arc.common.locationpools.LocationPoolEditor.reloadConfig()
            ready = java.util.concurrent.CompletableFuture.completedFuture(null)
        } catch (failure: Throwable) {
            ready = java.util.concurrent.CompletableFuture.failedFuture(failure)
            throw failure
        }
    }

    override fun shutdown() {
        val config = ARC.instance.locationPoolConfig ?: return
        ready.completeExceptionally(java.util.concurrent.CancellationException("Location pools stopped"))
        ARC.instance.locationPoolConfig = null
        ru.arc.common.locationpools.LocationPoolEditor.stopTasks()
        ru.arc.common.locationpools.LocationPoolEditor.clear()
        config.cancelTasks()
        val closing = config.closeAsync()
        ARC.instance.retireInBackground { closing.join() }
    }
}

/**
 * Board (scoreboard) configuration.
 */
object BoardModule : PluginModule {
    override val name = "Board"
    override val priority = 40

    override fun init() {
        BoardManager.init()
    }

    override fun reload() = Unit

    override fun shutdown() {
        BoardManager.shutdown()
    }
}

// ==================== Priority 50-70: Core Features ====================

/**
 * Particle effect manager.
 */
object ParticleModule : PluginModule {
    override val name = "Particles"
    override val priority = 50

    override fun init() {
        ParticleManager.setupParticleManager()
    }

    override fun shutdown() {
        ParticleManager.stopTasks()
    }
}

/**
 * Cooldown tracking system.
 */
object CooldownModule : PluginModule {
    override val name = "Cooldowns"
    override val priority = 51

    override fun init() {
        CooldownManager.setupTask(5)
    }

    override fun shutdown() {
        CooldownManager.stop()
    }
}

/**
 * Head texture cache for player heads.
 */
object HeadCacheModule : PluginModule {
    override val name = "HeadCache"
    override val priority = 52

    override fun init() {
        check(ARC.headTextureCache != null) { "Head cache preparation is not ready" }
    }

    override fun reload() = Unit

    override fun shutdown() {
        val cache = ARC.headTextureCache
        ARC.headTextureCache = null
        if (cache != null) ARC.instance.retireInBackground { cache.save() }
    }
}

/**
 * Audit/logging manager.
 */
object AuditModule : PluginModule {
    override val name = "Audit"
    override val priority = 53

    override fun init() {
        AuditManager.init()
    }

    override fun reload() = AuditManager.reload()

    override fun shutdown() {
        AuditManager.shutdown()
    }
}

// ==================== Priority 70-90: Game Features ====================

/**
 * Announcement system.
 */
object AnnounceModule : PluginModule {
    override val name = "Announcements"
    override val priority = 71

    override fun init() {
        AnnounceManager.init()
    }

    override fun reload() {
        AnnounceManager.reload()
    }

    override fun shutdown() {
        AnnounceManager.cancel()
    }
}

/**
 * Cross-server action manager.
 */
object XActionModule : PluginModule {
    override val name = "XActions"
    override val priority = 72

    override fun init() {
        XActionManager.init()
    }

    override fun shutdown() {
        XActionManager.shutdown()
    }
}

/**
 * Store/shop system.
 */
object StoreModule : PluginModule {
    override val name = "Store"
    override val priority = 76

    override fun init() {
        ru.arc.store.StoreManager
            .init()
    }

    override fun reload() = Unit

    override fun shutdown() {
        ru.arc.store.StoreManager
            .shutdown()
    }
}

/**
 * Treasure pool system.
 */
object TreasureModule : PluginModule {
    override val name = "Treasures"
    override val priority = 77
    private var grapple: TreasureHuntGrapple? = null
    private var autoStart: TreasureHuntAutoStart? = null

    override fun init() {
        grapple?.close()
        grapple = null
        Treasures.init()
        Pouches.init()
        TreasureHuntRegistry.init()
        if (ARC.plugin != null) {
            TreasureHuntGrapple(ARC.instance, Tasks.scheduler).also { controller ->
                grapple = controller
                TreasureHuntRegistry.attachGrapple(controller)
            }
        }
        HuntFurnitureRegistry.init()
        HuntFurnitureJanitor.init(Tasks.scheduler)
        if (ARC.plugin != null) {
            val controller = autoStart ?: TreasureHuntAutoStart(
                Tasks.scheduler, PaperHuntAutoStartWorld(), FileHuntAutoStartStore(ARC.instance.dataPath),
            ).also { autoStart = it }
            controller.reload(TreasureHuntRegistry.getAutoStartSettings())
        }
    }

    override fun reload() {
        Treasures.reload()
        Pouches.reload()
        TreasureHuntManager.loadTreasureHuntTypes()
        autoStart?.reload(TreasureHuntRegistry.getAutoStartSettings())
    }

    override fun shutdown() {
        autoStart?.close()
        autoStart = null
        HuntFurnitureJanitor.shutdown()
        grapple?.close()
        grapple = null
        TreasureHuntRegistry.attachGrapple(null)
        TreasureHuntRegistry.shutdown()
        Treasures.shutdown()
    }
}

/**
 * Elite loot drops.
 */

/**
 * Leaf decay acceleration.
 */
object LeafDecayModule : PluginModule {
    override val name = "LeafDecay"
    override val priority = 79

    override fun init() {
        LeafDecayManager.init()
    }

    override fun reload() {
        LeafDecayManager.reload()
    }

    override fun shutdown() {
        LeafDecayManager.cancel()
    }
}

/**
 * Personal loot/chest system.
 */
object PersonalLootModule : PluginModule {
    override val name = "PersonalLoot"
    override val priority = 80

    override fun init() {
        PersonalLoot.init()
    }

    override fun reload() {
        PersonalLoot.reload()
    }

    override fun shutdown() {
        PersonalLoot.shutdown()
    }
}

/**
 * Mob spawn customization.
 */
object MobSpawnModule : PluginModule {
    override val name = "MobSpawn"
    override val priority = 81

    override fun init() {
        MobSpawnManager.init()
    }

    override fun shutdown() {
        MobSpawnManager.cancel()
    }
}

/**
 * Join message customization.
 */
object JoinMessagesModule : PluginModule {
    override val name = "JoinMessages"
    override val priority = 82

    override fun init() {
        JoinMessageCatalogManager.init()
        JoinMessagesManager.init()
    }

    override fun reload() = Unit

    override fun shutdown() {
        JoinMessagesManager.shutdown()
        JoinMessageCatalogManager.shutdown()
    }
}

object ChatModeModule : PluginModule {
    override val name = "ChatMode"
    override val priority = 66

    override fun init() {
        ChatModeService.init()
    }

    override fun shutdown() {
        ChatModeService.shutdown()
    }

    override fun reload() {}
}

// ==================== Priority 100: Sync Systems ====================

/**
 * Data synchronization with other plugins.
 */
object SyncModule : PluginModule {
    override val name = "Sync"
    override val priority = 100

    override fun init() {
        val config: Config = ConfigManager.of(ARC.instance.dataPath, "modules/misc.yml")
        val onlinePlayers = Bukkit.getOnlinePlayers().map { it.uniqueId }

        SyncManager.configureSync(
            SlimefunSync::class.java,
            HookRegistry.sfHook != null && config.bool("sync.slimefun", true),
            onlinePlayers,
        ) {
            info("Starting slimefun sync")
            SlimefunSync()
        }


        SyncManager.configureSync(
            CMISync::class.java,
            HookRegistry.cmiHook != null && config.bool("sync.cmi", false),
            onlinePlayers,
        ) {
            info("Starting CMI sync")
            CMISync()
        }

        SyncManager.configureSync(
            SkillsSync::class.java,
            HookRegistry.auraSkillsHook != null && config.bool("sync.aura-skills", true),
            onlinePlayers,
        ) {
            info("Starting AuraSkills sync")
            SkillsSync()
        }

        val duels = SyncManager.configureSync(DuelsSync::class.java, config.bool("sync.duels", true), onlinePlayers) {
            DuelsSync.createOrNull()?.also {
                info("Starting RusCrafting Duels stats sync")
            }
        } as? DuelsSync
        duels?.let(DuelStatsBridge::install) ?: DuelStatsBridge.uninstall()

        SyncManager.startSaveAllTasks()
    }

    override fun reload() = init()

    override fun shutdown() {
        DuelStatsBridge.uninstall()
        SyncManager.shutdown()
    }
}

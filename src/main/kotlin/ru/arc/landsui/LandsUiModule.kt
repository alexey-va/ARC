package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.ARC
import ru.arc.gui.ArcMenus
import ru.arc.core.PluginModule
import ru.arc.core.ScheduledTask
import ru.arc.core.Tasks
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import ru.arc.util.TextUtil

object LandsUiModule : PluginModule {
    override val name = "LandsUi"
    override val priority = 85

    @Volatile private var settings: LandsUiSettings? = null
    @Volatile private var controller: LandsUiController? = null
    @Volatile private var regionTool: RegionTool? = null
    private var commandShortcuts: ClaimMenuCommandListener? = null
    private var claimTool: ClaimBlockTool? = null
    private var directoryRefresh: ScheduledTask? = null
    private var mottoRefresh: ScheduledTask? = null
    private var claimQuote: LandsClaimExpansionQuote? = null
    private var regionAreaLimits: AutoCloseable? = null

    override fun init() = start(LandsUiConfig.load(ARC.instance.dataPath).snapshot())

    override fun reload() = start(LandsUiConfig.load(ARC.instance.dataPath).snapshot())

    override fun shutdown() {
        mottoRefresh?.cancel()
        mottoRefresh = null
        directoryRefresh?.cancel()
        directoryRefresh = null
        commandShortcuts?.close()
        commandShortcuts = null
        claimTool?.close()
        claimTool = null
        claimQuote = null
        regionTool?.close()
        regionTool = null
        regionAreaLimits?.close()
        regionAreaLimits = null
        controller?.close()
        controller = null
        settings = null
    }

    fun isAvailable(): Boolean = controller != null

    internal fun hasClaimMenu(player: Player): Boolean = claimTool?.hasMenu(player) == true

    internal fun isLookingAtClaimMenu(player: Player): Boolean = claimTool?.isLookingAtMenu(player) == true

    internal fun isClaimMenuTarget(player: Player): Boolean = claimTool?.isMenuTarget(player) == true

    internal fun claimExpansionCost(player: Player, target: Location, radius: Int): Double? =
        claimQuote?.quote(player, target, radius)

    fun createClaimBlockItem(player: Player): ItemStack? {
        if (claimTool == null || !Bukkit.getPluginManager().isPluginEnabled("Lands")) return null
        val activeSettings = settings ?: return null
        return runCatching {
            ClaimBlockItem.create(player.uniqueId, activeSettings)
        }.onFailure { failure ->
            warn("Could not create ARC claim block for {}: {}", player.name, failure.message)
        }.getOrNull()
    }

    fun open(player: Player) {
        ArcMenus.beginDialogFlow(player)
        val active = controller
        if (active == null) {
            player.sendMessage(TextUtil.mm("<#c42323>Меню поселений сейчас недоступно."))
            return
        }
        active.openRoot(player)
    }

    fun openCurrent(player: Player) {
        ArcMenus.beginDialogFlow(player)
        val active = controller ?: return open(player)
        active.openCurrent(player)
    }

    internal fun openCommand(player: Player, route: LandsUiCommandRoute) {
        ArcMenus.beginDialogFlow(player)
        val active = controller ?: return open(player)
        active.openCommand(player, route)
    }

    internal fun openArea(player: Player, landId: String, areaId: String) {
        val active = controller ?: return open(player)
        active.openArea(player, landId, areaId)
    }

    fun openAddMember(player: Player, landId: String) {
        ArcMenus.beginDialogFlow(player)
        val active = controller ?: return open(player)
        active.openAddMember(player, landId)
    }

    fun openDetails(player: Player, landId: String) {
        ArcMenus.beginDialogFlow(player)
        val active = controller ?: return open(player)
        active.openDetails(player, landId)
    }

    fun openPanelAction(player: Player, landId: String, action: LandsUiPanelAction) {
        ArcMenus.beginDialogFlow(player)
        val active = controller ?: return open(player)
        active.openPanelAction(player, landId, action)
    }

    internal fun openSpawnPortal(player: Player, enter: (Player) -> LandsUiChangeResult): LandsUiChangeResult {
        val active = controller ?: return LandsUiChangeResult.REJECTED
        val loaded = settings ?: return LandsUiChangeResult.REJECTED
        return openLandsSpawnPortal(
            player, loaded,
            isActive = { controller === active && Bukkit.getPluginManager().isPluginEnabled("Lands") },
            enter = enter,
        )
    }

    fun giveRegionTool(player: Player, landId: String) {
        regionTool?.give(player, landId) ?: open(player)
    }

    fun openInvite(player: Player, targetId: java.util.UUID, targetName: String) {
        ArcMenus.beginDialogFlow(player)
        val active = controller
        if (active == null) {
            open(player)
            return
        }
        active.openInvite(player, LandsUiPlayer(targetId, targetName))
    }

    private fun start(loaded: LandsUiSettings) {
        mottoRefresh?.cancel()
        mottoRefresh = null
        directoryRefresh?.cancel()
        directoryRefresh = null
        commandShortcuts?.close()
        commandShortcuts = null
        controller?.close()
        controller = null
        claimTool?.close()
        claimTool = null
        claimQuote = null
        regionTool?.close()
        regionTool = null
        regionAreaLimits?.close()
        regionAreaLimits = null
        settings = loaded
        commandShortcuts = ClaimMenuCommandListener(
            canOpenClaimMenu = ::isAvailable,
            openClaimMenu = ::openCurrent,
            openLandsMenu = ::openCommand,
            legacyShortcutsEnabled = { loaded.commandShortcutsEnabled },
        ).also { Bukkit.getPluginManager().registerEvents(it, ARC.instance) }
        if (!loaded.enabled) {
            info("Lands UI module disabled by configuration")
            return
        }
        val lands = Bukkit.getPluginManager().getPlugin("Lands")
        if (lands == null || !lands.isEnabled) {
            warn("Lands UI module disabled because Lands is unavailable")
            return
        }
        regionAreaLimits = RegionAreaLimits.install()
        claimQuote = LandsClaimExpansionQuote(LandsIntegration.of(ARC.instance), lands)
        val mottos = LandsMottos(ARC.redisManager)
        val gateway = BukkitLandsUiGateway(
            mottos = mottos,
            roleName = loaded::roleName,
            roleEditing = LandsRoleEditing.bind(lands),
            nativeMenus = LandsNativeMenus.bind(lands),
            nameDirectory = LandsPlayerNameDirectory.bind(lands),
            claimBlockSettings = loaded,
        )
        controller = LandsUiController(loaded, gateway)
        mottoRefresh = Tasks.scheduler.runTimer(1L, 20L * 20) { mottos.refresh() }
        directoryRefresh = Tasks.scheduler.runTimer(40L, 5L * 60 * 20, gateway::refreshDirectory)
        regionTool = RegionTool(loaded, gateway).also { it.start() }
        claimTool = ClaimBlockTool(loaded).also { it.start() }
        info("Lands UI module initialized")
    }
}

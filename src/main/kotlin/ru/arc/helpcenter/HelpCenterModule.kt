package ru.arc.helpcenter

import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.config.ArcRuntimeProfile
import ru.arc.config.ConfigManager
import ru.arc.core.PluginModule
import ru.arc.cosmetics.CosmeticsCoreGateway
import ru.arc.cosmetics.CreativeHats
import ru.arc.gui.ArcMenus
import ru.arc.landsui.LandsUiModule
import ru.arc.rtp.RtpReturnAvailability
import ru.arc.util.Logging.error
import ru.arc.util.Logging.info
import java.util.concurrent.CompletableFuture

object HelpCenterModule : PluginModule {
    override val name = "HelpCenter"
    override val priority = 86

    @Volatile private var controller: HelpCenterController? = null
    @Volatile var personalHotkeysEnabled: Boolean = true
        private set
    @Volatile internal var enchantmentAcquisitionNetwork: HelpCenterEnchantmentAcquisitionNetwork? = null
        private set

    private var hats: CreativeHats? = null
    private var hatDrain = CompletableFuture.completedFuture<Void>(null)

    fun drained(): CompletableFuture<Void> = hatDrain.copy()

    private fun closeHats() {
        val previous = hats ?: return
        hats = null
        val closing = previous.closeAsync()
        hatDrain = if (hatDrain.isDone && !hatDrain.isCompletedExceptionally) closing
            else CompletableFuture.allOf(hatDrain, closing)
    }

    override fun init() = start(HelpCenterConfig.load(ARC.instance.dataPath).snapshot())

    override fun reload() = init()

    override fun shutdown() {
        HelpCenterAeNativeSources.clear()
        ArcMenus.configureDialogDecoration("")
        closeHats()
        controller?.close()
        controller = null
        closeNetworks()
    }

    fun isAvailable(): Boolean = controller != null

    internal fun travelToPlace(player: Player, place: ServerWarp) {
        val current = controller
        if (current == null) {
            player.sendMessage("Переход временно недоступен. Попробуйте позже.")
            return
        }
        current.travelToPlace(player, place)
    }

    internal fun openCreateHome(player: Player): Boolean {
        val current = controller ?: return false
        return runCatching {
            ArcMenus.beginDialogFlow(player)
            current.openCreateHome(player)
        }.onFailure { failure -> error("Could not open home creation for {}", player.name, failure) }
            .isSuccess
    }

    /** Opens the existing point settings after the caller has freshly verified the player's own home. */
    fun openHomeSettings(player: Player, home: HelpCenterHome): Boolean {
        val current = controller ?: return false
        return runCatching {
            ArcMenus.beginDialogFlow(player)
            current.openHome(player, home)
        }
            .onFailure { failure -> error("Could not open home settings for {}", player.name, failure) }
            .isSuccess
    }

    fun open(player: Player, page: HelpCenterPage = HelpCenterPage.ROOT): Boolean {
        val current = controller ?: return false
        return runCatching { current.open(player, page) }
            .onFailure { failure -> error("Could not open help center for {}", player.name, failure) }
            .isSuccess
    }

    internal fun openEnchantment(player: Player, id: String?): Boolean {
        if (id == null) return open(player, HelpCenterPage.ENCHANTMENTS)
        val current = controller ?: return false
        return runCatching { current.openEnchantment(player, id) }
            .onFailure { failure -> error("Could not open enchantment for {}", player.name, failure) }
            .isSuccess
    }

    internal fun openEnchanter(player: Player): Boolean {
        val current = controller ?: return false
        return runCatching { current.openEnchanter(player) }
            .onFailure { failure -> error("Could not open enchanter for {}", player.name, failure) }
            .isSuccess
    }

    fun search(player: Player, query: String): Boolean {
        val current = controller ?: return false
        return runCatching { current.search(player, query) }
            .onFailure { failure -> error("Could not search help center for {}", player.name, failure) }
            .isSuccess
    }

    fun openDungeonsGuide(player: Player, returnTo: () -> Unit): Boolean {
        val current = controller ?: return false
        return runCatching { current.openDungeonsGuide(player, returnTo) }
            .onFailure { failure -> error("Could not open dungeon guide for {}", player.name, failure) }
            .isSuccess
    }

    internal fun openBackpackHotkeys(player: Player, returnTo: () -> Unit): Boolean {
        val current = controller ?: return false
        current.openBackpackHotkeys(player, returnTo)
        return true
    }

    private fun start(configured: HelpCenterSettings) {
        val settings = if (ARC.instance.runtimeProfile == ArcRuntimeProfile.FULL) configured
            else configured.copy(personalHotkeysEnabled = false)
        personalHotkeysEnabled = settings.personalHotkeysEnabled
        HelpCenterAeNativeSources.start(org.bukkit.Bukkit.getPluginManager().getPlugin("AdvancedEnchantments"))
        closeHats()
        controller?.close()
        controller = null
        closeNetworks()
        ArcMenus.configureDialogDecoration(if (settings.enabled) settings.decorationFont else "")
        if (!settings.enabled) {
            info("Help center module disabled by configuration")
            return
        }
        val redis = ARC.redisManager
        val server = ARC.serverName
        if (redis != null && server != null) {
            try {
                RtpReturnAvailability.start(redis, server)
            } catch (failure: RuntimeException) {
                error("Could not start return lookup; new trips remain available", failure)
            }
            try {
                enchantmentAcquisitionNetwork = HelpCenterEnchantmentAcquisitionNetwork(redis, server, { topic ->
                    HelpCenterEnchantmentExternalSources.describeLocal(topic, HelpCenterEnchantmentSources.snapshot())
                })
            } catch (failure: RuntimeException) {
                error("Could not start help center external acquisition network; local facts remain available", failure)
            }
        }
        val cosmetics = CosmeticsCoreGateway(ARC.instance)
        controller = HelpCenterController(
            settings = settings,
            gateway = BukkitHelpCenterGateway(),
            worldNames = ConfigManager.of(ARC.instance.dataPath, "modules/misc.yml").map("world-names"),
            openLands = LandsUiModule::open,
            inventoryReturn = HelpCenterInventoryReturnRuntime(ARC.instance),
            inviteToLand = { player, target -> LandsUiModule.openInvite(player, target.id, target.name) },
            enchantmentsGuide = HelpCenterEnchantmentsGuideConfig.load(ARC.instance.dataPath).snapshot(),
            cosmeticsGateway = cosmetics,
            skins = ru.arc.cosmetics.WardrobeSkinChannel(ARC.instance),
            particlesGateway = ru.arc.cosmetics.WardrobeParticlesGateway(ARC.instance),
        )
        if (ARC.instance.runtimeProfile == ArcRuntimeProfile.FULL &&
            ARC.instance.server.pluginManager.isPluginEnabled("CosmeticsCore")) {
            hats = CreativeHats(ARC.instance, cosmetics::wornHatModel)
        }
        info("Help center module initialized")
    }

    private fun closeNetworks() {
        RtpReturnAvailability.close()
        val previous = enchantmentAcquisitionNetwork
        enchantmentAcquisitionNetwork = null
        previous?.close()
    }
}

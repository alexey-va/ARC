package ru.arc.iteminfo

import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import ru.arc.ARC
import ru.arc.chestpreview.ChestPreviewIcons
import ru.arc.chestpreview.ChestPreviewProvider
import ru.arc.chestpreview.ChestPreviewPreferences
import ru.arc.chestpreview.ChestPreviewSettings
import ru.arc.chestpreview.ChestPreviewTarget
import ru.arc.core.LifecycleTaskScope
import ru.arc.furniturehitbox.FurnitureHitboxHint
import ru.arc.hooks.luckperms.LuckPermsHook
import ru.arc.hooks.economyshop.FurnitureGalleryInteractionRuntime
import ru.arc.onboarding.OnboardingModule
import ru.arc.paper.inspection.PaperArcInspectionService
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.util.Logging.error
import java.util.UUID

internal class ItemInfoRuntime(
    settings: ItemInfoSettings,
    private val inspection: PaperArcInspectionService,
    galleryPurchasePrice: (Player, String) -> String?,
    galleryRuntime: FurnitureGalleryInteractionRuntime?,
    chestPreviewResolver: (Player, Double) -> ChestPreviewTarget?,
) : Listener, AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val furnitureHitboxHint = FurnitureHitboxHint.create(ARC.instance, galleryRuntime)
    private val failedViewers = mutableSetOf<java.util.UUID>()
    private val preferencesReader = if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) LuckPermsHook() else null
    private val resolver = BukkitItemInfoTargetResolver(settings.targetDistance, galleryRuntime = galleryRuntime)
    private val preferences = InspectionPreferences(settings.chestPreview) { preferencesReader?.cachedMetaLookup(it) }
    private val suppressedViewer: (Player) -> Boolean = { player ->
        player.isDead || player.gameMode == GameMode.SPECTATOR || ru.arc.landsui.LandsUiModule.hasClaimMenu(player) ||
            OnboardingModule.claimGuide?.hasHologram(player) == true
    }
    private val itemInfoProvider = ItemInfoInspectionProvider(
        settings = settings,
        resolveTarget = resolver::resolve,
        preferences = preferences::item,
        galleryPurchasePrice = galleryPurchasePrice,
    )
    private val providerRegistration = inspection.register(ARC.instance, "item-info", 0, itemInfoProvider)
    private val chestPreview = ChestPreviewProvider(settings.chestPreview, chestPreviewResolver, preferences::chest)
    private val chestIcons = ChestPreviewIcons(PaperPacketDisplays(ARC.instance, "chest-preview"), settings.chestPreview)
    private val chestPreviewRegistration = inspection.register(
        ARC.instance,
        "chest-preview",
        50,
        chestPreview,
    )
    private val controller = ItemInfoController(
        preferences = preferences::item,
        inspection = inspection,
        suppressed = suppressedViewer,
        chestPreview = chestPreview,
        chestIcons = chestIcons,
        chestSettings = preferences::chest,
        clearPreparation = itemInfoProvider::clear,
    )
    private val updateViewer = controller::update
    private var tick = 0L

    fun start() {
        tasks.runTimer(1L, 1L) {
            tick++
            if (tick == 1L || tick % 20L == 0L) furnitureHitboxHint?.refreshAvailability()
            Bukkit.getOnlinePlayers().forEach { player ->
                furnitureHitboxHint?.update(player, refreshTarget = tick == 1L || tick % 2L == 0L)
                if (player.uniqueId in failedViewers) return@forEach
                try {
                    if (shouldUpdateItemInfo(tick, player)) preferences.during(player, updateViewer)
                    controller.follow(player)
                } catch (failure: Exception) {
                    controller.reset(player)
                    failedViewers += player.uniqueId
                    error("Item info failed for {} in {}; disabled until reconnect", player.name, player.world.name, failure)
                }
            }
        }
    }

    @EventHandler fun joined(event: PlayerJoinEvent) {
        furnitureHitboxHint?.reset(event.player)
        failedViewers.remove(event.player.uniqueId)
        refreshSoon(event.player)
    }

    @EventHandler fun quit(event: PlayerQuitEvent) {
        furnitureHitboxHint?.reset(event.player)
        controller.reset(event.player)
        failedViewers.remove(event.player.uniqueId)
    }

    @EventHandler fun changedWorld(event: PlayerChangedWorldEvent) = resetAndRefresh(event.player)

    @EventHandler fun teleported(event: PlayerTeleportEvent) = resetAndRefresh(event.player)

    @EventHandler fun died(event: PlayerDeathEvent) {
        furnitureHitboxHint?.reset(event.entity)
        controller.reset(event.entity)
    }

    private fun resetAndRefresh(player: Player) {
        furnitureHitboxHint?.reset(player)
        controller.reset(player)
        refreshSoon(player)
    }

    private fun refreshSoon(player: Player) {
        tasks.runLater(1L) {
            if (player.isOnline && player.uniqueId !in failedViewers) preferences.during(player, updateViewer)
        }
    }

    override fun close() {
        tasks.close()
        furnitureHitboxHint?.close()
        itemInfoProvider.close()
        chestPreviewRegistration.close()
        chestPreview.close()
        chestIcons.close()
        providerRegistration.close()
        failedViewers.clear()
    }
}

/** The controller and both providers share one synchronous arbitration. Never retain player data across it. */
internal class InspectionPreferences(
    private val defaults: ChestPreviewSettings,
    private val metadata: (UUID) -> ((String) -> String?)?,
) {
    private class Selection(val item: ItemInfoPreferences, val chest: ChestPreviewSettings)
    private val fallback = Selection(ItemInfoPreferences.DEFAULT, defaults)
    private var viewer: UUID? = null
    private var selected: Selection? = null

    fun during(player: Player, update: (Player) -> Unit) {
        val previousViewer = viewer
        val previousSelection = selected
        viewer = player.uniqueId
        selected = null
        try {
            update(player)
        } finally {
            selected = previousSelection
            viewer = previousViewer
        }
    }

    private fun read(player: Player): Selection {
        val id = player.uniqueId
        if (id == viewer) selected?.let { return it }
        val result = metadata(id)?.let {
            Selection(ItemInfoPreferences.fromStored(it), ChestPreviewPreferences.settingsFor(defaults, it))
        } ?: fallback
        if (id == viewer) selected = result
        return result
    }

    fun item(player: Player): ItemInfoPreferences = read(player).item
    fun chest(player: Player): ChestPreviewSettings = read(player).chest
}

internal fun shouldUpdateItemInfo(tick: Long, player: Player): Boolean {
    if (tick == 1L || tick % 5L == 0L) return true
    return try {
        player.hasPermission("arc.chest-preview")
    } catch (_: Exception) {
        false
    }
}

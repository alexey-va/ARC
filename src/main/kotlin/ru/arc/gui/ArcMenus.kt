package ru.arc.gui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.config.ConfigManager
import ru.arc.config.Config
import ru.arc.core.BukkitTaskScheduler
import ru.arc.menu.MenuElementId
import ru.arc.menu.MenuId
import ru.arc.menu.MenuRegionId
import ru.arc.menu.MenuTemplateId
import ru.arc.paper.menu.PaperMenuConfiguration
import ru.arc.paper.menu.PaperDialogRoot
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperMenuClickContext
import ru.arc.paper.menu.PaperMenuContent
import ru.arc.paper.menu.PaperMenuEntry
import ru.arc.paper.menu.PaperMenuItemFactory
import ru.arc.paper.menu.PaperMenuItemRenderContext
import ru.arc.paper.menu.PaperMenuRuntime
import ru.arc.paper.menu.PaperMenuSession
import ru.arc.paper.menu.PaperMenuTransferDecision
import ru.arc.paper.menu.PaperMenuTransferHandler
import ru.arc.paper.menu.PaperCloudStorage
import ru.arc.paper.menu.PaperCloudStorageContent
import ru.arc.paper.menu.PaperCloudStorageSession
import ru.arc.ui.MenuControls
import ru.arc.ui.ShulkerPreviews
import java.nio.file.Path
import java.util.WeakHashMap

/**
 * ARC's single configured-menu runtime.
 *
 * Feature code supplies domain values and typed actions. The validated YAML
 * generation owns topology and safe item presentation. Reload swaps the whole
 * generation and closes stale viewers before any new click can be dispatched.
 */
object ArcMenus {
    private val itemFactory = PaperMenuItemFactory()
    private lateinit var dataRoot: Path
    private var runtime: PaperMenuRuntime? = null
    private var dialogRuntime: PaperDialogRuntime? = null
    private val pendingDialogs = WeakHashMap<Player, Any>()
    private var shortcuts: MenuShortcutController? = null
    private var controls: MenuControls? = null
    private var shulkers: ShulkerPreviews? = null
    private var dialogPresentation = ArcDialogPresentation("")
    internal val dialogDecoration get() = dialogPresentation.decoration

    /** The installed resource-pack font is opt-in and follows the HelpCenter configuration lifecycle. */
    fun configureDialogDecoration(font: String) {
        dialogPresentation = ArcDialogPresentation(font)
    }

    fun initialize(plugin: Plugin, root: Path, prepared: Config) {
        check(runtime == null && dialogRuntime == null) { "ARC menu runtime is already initialized" }
        dataRoot = root
        runtime = PaperMenuRuntime(plugin, BukkitTaskScheduler(plugin), ArcMenuConfiguration.bind(prepared))
        dialogRuntime = PaperDialogRuntime(plugin)
        installPacketViews(plugin)
        shortcuts = MenuShortcutController(plugin)
    }

    /** Install only the native dialog runtime for profiles with no inventory menus or global shortcuts. */
    fun initializeDialogRuntime(plugin: Plugin) {
        check(runtime == null && dialogRuntime == null) { "ARC menu runtime is already initialized" }
        dialogRuntime = PaperDialogRuntime(plugin)
        installPacketViews(plugin)
    }

    private fun installPacketViews(plugin: Plugin) {
        if (!plugin.server.pluginManager.isPluginEnabled("packetevents")) return
        controls = MenuControls(plugin)
        shulkers = try {
            ShulkerPreviews(plugin)
        } catch (failure: ReflectiveOperationException) {
            plugin.logger.log(java.util.logging.Level.WARNING, "Unsupported server inventory layout, using vanilla shulkers", failure)
            null
        }
    }

    fun reload(prepared: Config) {
        val active = requireNotNull(runtime) { "ARC menu runtime is not initialized" }
        active.replace(ArcMenuConfiguration.bind(prepared))
    }

    fun current(): PaperMenuConfiguration =
        requireNotNull(runtime) { "ARC menu runtime is not initialized" }.current()

    fun openStorage(
        player: Player,
        menu: MenuId,
        region: MenuRegionId,
        storage: PaperCloudStorage,
        content: PaperCloudStorageContent,
    ): PaperCloudStorageSession = requireNotNull(runtime).openStorage(player, menu, region, storage, content)

    fun beginDialogFlow(player: Player) { dialogRuntime?.beginFlow(player) }

    internal fun reserveDialogRoot(player: Player): PaperDialogRoot? = dialogRuntime?.reserveRoot(player)

    internal fun hasCurrentDialog(player: Player) = dialogRuntime?.hasCurrentVisit(player) == true

    internal fun ownsCurrentDialog(player: Player) = dialogRuntime?.ownsCurrentVisit(player) == true

    /** A later ARC visit can replace this dialog without dismissing it until Back leaves the whole flow. */
    internal fun dialogGuard(player: Player): () -> Boolean {
        val visit = Any()
        pendingDialogs[player] = visit
        return { pendingDialogs[player] === visit && player.isOnline && ownsCurrentDialog(player) }
    }

    fun closeDialog(player: Player) {
        pendingDialogs.remove(player)
        dialogRuntime?.close(player)
    }

    internal fun openReservedDialog(player: Player, root: PaperDialogRoot, screen: PaperDialogScreen) =
        openDialog(player, screen, null, null, {}, false, root)

    /** Continue the current dialog or a flow started by [beginDialogFlow]. */
    fun openDialog(player: Player, screen: PaperDialogScreen, closeButton: ru.arc.paper.menu.PaperDialogButton? = null, reopen: (() -> Unit)? = null, onDismiss: () -> Unit = {}) =
        openDialog(player, screen, closeButton, reopen, onDismiss, preferBackFooter = false)

    /** An explicit Back footer uses native Back/history semantics, including Escape, for this visit. */
    fun openDialog(player: Player, screen: PaperDialogScreen, closeButton: ru.arc.paper.menu.PaperDialogButton?, reopen: (() -> Unit)?, onDismiss: () -> Unit, preferBackFooter: Boolean) =
        openDialog(player, screen, closeButton, reopen, onDismiss, preferBackFooter, root = null)

    private fun openDialog(
        player: Player,
        screen: PaperDialogScreen,
        closeButton: ru.arc.paper.menu.PaperDialogButton?,
        reopen: (() -> Unit)?,
        onDismiss: () -> Unit,
        preferBackFooter: Boolean,
        root: PaperDialogRoot?,
    ) {
        val close = closeButton ?: ru.arc.paper.menu.PaperDialogButton(
            ru.arc.paper.menu.PaperDialogActionId.of("close_menu"), Component.text("Закрыть", NamedTextColor.WHITE),
            tooltip = Component.text("Закрыть", NamedTextColor.WHITE),
            width = 200, closeDialogBeforeAction = true, onClick = {},
        )
        val runtime = requireNotNull(dialogRuntime) { "ARC dialog runtime is not initialized" }
        // Direct entries (a marker or /arc help homes) have no parent. Re-evaluate after asynchronous refreshes.
        val current = if (dialogPresentation.isHomeScreen(screen) && !runtime.willReturnAfterShow(player, screen, false)) {
            screen.copy(exitButton = close)
        } else screen
        val escapeGoesBack = MenuEscapeBehavior.footerGoesBack(current, preferBackFooter || MenuEscapeBehavior.goesBack(player))
        val prepared = MenuControls.decorate(prepareDialog(current, escapeGoesBack, close))
        if (root == null) {
            pendingDialogs.remove(player)
            runtime.openInFlow(player, prepared, reopen, onDismiss, !escapeGoesBack)
        } else if (runtime.openReservedRoot(player, root, prepared, reopen, onDismiss, !escapeGoesBack)) {
            pendingDialogs.remove(player)
        }
    }

    internal fun prepareDialog(screen: PaperDialogScreen, escapeGoesBack: Boolean, closeButton: ru.arc.paper.menu.PaperDialogButton): PaperDialogScreen =
        prepareDialog(screen, escapeGoesBack, closeButton, preferBackFooter = false)

    internal fun prepareDialog(screen: PaperDialogScreen, escapeGoesBack: Boolean, closeButton: ru.arc.paper.menu.PaperDialogButton, preferBackFooter: Boolean): PaperDialogScreen {
        // Illustrated atlases own their paired paging controls and footer width. Reordering the last
        // two buttons here separates the hit targets from their rows, like splitting a table.
        if (screen.id == "help.pylon" || screen.id.startsWith("help.pylon.") ||
            screen.id.startsWith("help.craft.") || screen.id.startsWith("adapt.")) return screen
        val back = MenuEscapeBehavior.footerGoesBack(screen, preferBackFooter || escapeGoesBack)
        return dialogPresentation.screen(
            MenuEscapeBehavior.apply(screen, back, closeButton),
            footerIsBack = back,
        )
    }

    fun item(
        menu: MenuId,
        element: String,
        context: PaperMenuItemRenderContext = PaperMenuItemRenderContext(),
    ): ItemStack = itemFactory.create(current().template(menu, MenuElementId.of(element)), context)

    fun item(
        template: String,
        context: PaperMenuItemRenderContext = PaperMenuItemRenderContext(),
    ): ItemStack = itemFactory.create(current().template(MenuTemplateId.of(template)), context)

    fun background(menu: MenuId): ItemStack? =
        current().catalog.require(menu).backgroundTemplate?.let { template ->
            itemFactory.create(current().template(template), Component.empty(), emptyList())
        }

    fun open(
        player: Player,
        menu: MenuId,
        title: Component,
        elements: Map<String, PaperMenuEntry> = emptyMap(),
        regions: Map<MenuRegionId, List<PaperMenuEntry>> = emptyMap(),
    ): PaperMenuSession =
        requireNotNull(runtime) { "ARC menu runtime is not initialized" }.open(player, menu) {
            PaperMenuContent(
                title = title,
                background = background(menu),
                elements = elements.mapKeys { MenuElementId.of(it.key) },
                regions = regions,
            )
        }

    fun entry(
        item: ItemStack,
        enabled: Boolean = true,
        acceptedClicks: Set<ClickType> = STANDARD_CLICKS,
        action: (Player) -> Unit = {},
    ): PaperMenuEntry = PaperMenuEntry(
        item = item,
        enabled = enabled,
        acceptedClicks = acceptedClicks,
        onClick = { context -> action(context.player) },
    )

    fun entryWithContext(
        item: ItemStack,
        enabled: Boolean = true,
        acceptedClicks: Set<ClickType> = STANDARD_CLICKS,
        action: (PaperMenuClickContext) -> Unit,
    ): PaperMenuEntry = PaperMenuEntry(
        item = item,
        enabled = enabled,
        acceptedClicks = acceptedClicks,
        onClick = action,
    )

    fun transferEntry(
        item: ItemStack,
        acceptedClicks: Set<ClickType> = setOf(ClickType.LEFT, ClickType.SHIFT_LEFT),
        transfer: (PaperMenuClickContext) -> PaperMenuTransferDecision,
    ): PaperMenuEntry = PaperMenuEntry(
        item = item,
        acceptedClicks = acceptedClicks,
        transfer = PaperMenuTransferHandler(transfer),
    )

    fun close() {
        pendingDialogs.clear()
        configureDialogDecoration("")
        shulkers?.close()
        shulkers = null
        controls?.close()
        controls = null
        shortcuts?.close()
        shortcuts = null
        dialogRuntime?.close()
        dialogRuntime = null
        runtime?.close()
        runtime = null
    }

    internal fun resetForTests() {
        pendingDialogs.clear()
        configureDialogDecoration("")
        shulkers?.close()
        shulkers = null
        controls?.close()
        controls = null
        shortcuts?.close()
        shortcuts = null
        dialogRuntime?.close()
        dialogRuntime = null
        runtime?.close()
        runtime = null
    }

    internal fun hasDialogRuntimeForTests(): Boolean = dialogRuntime != null

    val STANDARD_CLICKS: Set<ClickType> = setOf(
        ClickType.LEFT,
        ClickType.RIGHT,
        ClickType.SHIFT_LEFT,
        ClickType.SHIFT_RIGHT,
        ClickType.MIDDLE,
    )
}

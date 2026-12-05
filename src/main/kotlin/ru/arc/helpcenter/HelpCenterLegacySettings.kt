package ru.arc.helpcenter

import ru.arc.sidebar.SidebarQuestRewards
import ru.arc.sidebar.SidebarSection
import ru.arc.sidebar.sidebarEnabled
import ru.arc.sidebar.SIDEBAR_SKILLS_META_KEY
import ru.arc.sidebar.selectedSidebarSkills
import ru.arc.sidebar.sidebarSkillChoices
import ru.arc.sidebar.toggleSidebarSkill
import ru.arc.tablist.TABLIST_SKILLS_META_KEY
import ru.arc.tablist.TablistCapacity
import ru.arc.tablist.TablistSection
import ru.arc.tablist.tablistEnabled as hasAnyTablistMode

import com.Zrips.CMI.CMI
import com.Zrips.CMI.Modules.PlayerOptions.PlayerOption
import net.luckperms.api.LuckPermsProvider
import net.luckperms.api.node.types.PermissionNode
import net.william278.huskhomes.HuskHomes
import net.william278.huskhomes.api.HuskHomesAPI
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.PortalVisualStyle
import ru.arc.backpacks.BackpackPosition
import ru.arc.config.ConfigManager
import ru.arc.hooks.HookRegistry
import ru.arc.gui.MenuShortcutAction
import ru.arc.gui.MenuShortcutGesture
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.graves.GravePreferences
import ru.arc.chestpreview.ChestPreviewPreferences
import ru.arc.chestpreview.ChestPreviewSettings
import ru.arc.iteminfo.ItemInfoMode
import ru.arc.iteminfo.ItemInfoModule
import ru.arc.iteminfo.ItemInfoPreferences
import ru.arc.staffspells.api.StaffHudMode
import ru.arc.staffspells.api.StaffHudPlacement
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

data class HelpCenterLegacySettingEntry(
    val id: String,
    val labelKey: String,
    val state: String?,
    val tooltipKey: String,
)

data class HelpCenterFlightSnapshot(val charge: Double, val maximum: Int, val enabled: Boolean)

/** Typed bridge for the old personal settings. Menu presentation stays in the controller. */
class HelpCenterLegacySettings(
    private val backend: Backend = BukkitBackend(),
) {
    private val pendingTablistSections = ConcurrentHashMap<Pair<UUID, TablistSection>, Boolean>()
    // ponytail: short shared check/reserve lock; use per-player locks if contention is measured.
    private val tablistSectionUpdateLock = Any()

    interface Backend {
        fun hasPermission(player: Player, node: String): Boolean
        fun meta(player: Player, key: String): String?
        fun cmiOption(player: Player, option: CmiOption): Boolean?
        fun flightSnapshot(player: Player): HelpCenterFlightSnapshot? = null
        fun flightState(player: Player): String?
        fun tpaEnabled(player: Player): Boolean?
        fun tablistCapacity(player: Player, sectionIds: Set<String>): TablistCapacity? = null
        fun setPermission(player: Player, node: String, enabled: Boolean): CompletableFuture<Boolean>
        fun setExclusiveMode(player: Player, prefix: String, mode: Int?): CompletableFuture<Boolean>
        fun setMeta(player: Player, key: String, value: String): CompletableFuture<Boolean>
        fun command(player: Player, command: PlayerCommand): CompletableFuture<Boolean>
        fun consoleCommand(player: Player, command: ConsoleCommand): CompletableFuture<Boolean>
    }

    enum class CmiOption { SHIFT_SIGN_EDIT, TOTEM_BOSSBAR }

    enum class PlayerCommand(val value: String) {
        LANDS_SHOW("lands view here"), LANDS_HIDE("lands view disable"),
        FLIGHT_EXP("cmi autorecharge exp on -s"), FLIGHT_MONEY("cmi autorecharge money on -s"),
        FLIGHT_OFF_EXP("cmi autorecharge exp off -s"), FLIGHT_OFF_MONEY("cmi autorecharge money off -s"),
        FLIGHT_RECHARGE("cmi flightcharge recharge"), FLIGHT_TOGGLE("flyc"),
        FLIGHT_ENABLE("flyc true"), FLIGHT_DISABLE("flyc false"),
        SHIFT_ENABLE("cmi options shiftsignedit enable"), SHIFT_DISABLE("cmi options shiftsignedit disable"),
        TOTEM_ENABLE("cmi options totembossbar enable"), TOTEM_DISABLE("cmi options totembossbar disable"),
        TPA_TOGGLE("huskhomes:tpignore"),
    }

    enum class ConsoleCommand { OPEN_ADMIN_SETTINGS }

    fun entries(player: Player): List<HelpCenterLegacySettingEntry> = listOf(
        entry("shortcut", "legacy-settings-shortcut", shortcut(player, MenuShortcutGesture.SNEAK_SWAP).id, "legacy-settings-shortcut-tooltip"),
        entry("escape", "legacy-settings-escape", if (MenuEscapeBehavior.goesBack(backend.meta(player, MenuEscapeBehavior.META_KEY))) "back" else "close", "legacy-settings-escape-tooltip"),
        entry("scoreboard", "legacy-settings-scoreboard", if (scoreboardEnabled(player)) "on" else "off", "legacy-settings-scoreboard-tooltip"),
        entry("tablist", "legacy-settings-tablist", if (tablistEnabled(player)) "on" else "off", "legacy-settings-tablist-tooltip"),
        entry("item-info", "legacy-settings-item-info", ItemInfoMode.fromStored(backend.meta(player, ItemInfoMode.META_KEY)).id, "legacy-settings-item-info-tooltip"),
        entry("staff-hud", "legacy-settings-staff-hud", staffHudMode(player).id(), "legacy-settings-staff-hud-tooltip"),
        entry(
            "container-preview", "legacy-settings-container-preview",
            if (containerPreviewSettings(player).enabled) "on" else "off",
            "legacy-settings-container-preview-tooltip",
        ),
        entry("lands", "legacy-settings-lands", null, "legacy-settings-lands-tooltip"),
        entry("portal-by-other", "legacy-settings-portal-by-other", onOff(player, PORTAL_BY_OTHER), "legacy-settings-portal-by-other-tooltip"),
        entry("portal-for-other", "legacy-settings-portal-for-other", onOff(player, PORTAL_FOR_OTHER), "legacy-settings-portal-for-other-tooltip"),
        entry("notifications", "legacy-settings-notifications", onOff(player, CHAT_NOTIFY), "legacy-settings-notifications-tooltip"),
        entry("flight", "legacy-settings-flight", backend.flightState(player), "legacy-settings-flight-tooltip"),
        entry("shift-sign-edit", "legacy-settings-shift-edit", cmiOnOff(player, CmiOption.SHIFT_SIGN_EDIT), "legacy-settings-shift-tooltip"),
        entry("resource-pack", "legacy-settings-resource-pack", onOff(player, RESOURCE_PACK), "legacy-settings-resource-pack-tooltip"),
        entry("totem", "legacy-settings-totem", cmiOnOff(player, CmiOption.TOTEM_BOSSBAR), "legacy-settings-totem-tooltip"),
        entry("stairs-sit", "legacy-settings-stairs-sit", onOff(player, STAIRS_SIT), "legacy-settings-stairs-tooltip"),
        entry("tpa", "legacy-settings-tpa", backend.tpaEnabled(player)?.let { if (it) "on" else "off" }, "legacy-settings-tpa-tooltip"),
        entry("portal-style", "legacy-settings-portal-style", portalStyleState(player), "legacy-settings-portal-style-tooltip"),
        entry("admin", "legacy-settings-admin", if (backend.hasPermission(player, ADMIN)) "available" else "locked", "legacy-settings-admin-tooltip"),
    )

    fun flightSnapshot(player: Player): HelpCenterFlightSnapshot? = backend.flightSnapshot(player)

    fun shortcut(player: Player, gesture: MenuShortcutGesture) = gesture.action(backend.meta(player, gesture.metaKey))

    fun setShortcut(player: Player, gesture: MenuShortcutGesture, action: MenuShortcutAction) =
        backend.setMeta(player, gesture.metaKey, action.id)

    fun personalHotkeysEnabled(player: Player) = MenuShortcutGesture.enabled(backend.meta(player, MenuShortcutGesture.ENABLED_META_KEY))

    fun setPersonalHotkeysEnabled(player: Player, enabled: Boolean) =
        backend.setMeta(player, MenuShortcutGesture.ENABLED_META_KEY, enabled.toString())

    internal fun backpackPosition(player: Player): BackpackPosition =
        BackpackPosition.fromStored(backend.meta(player, BackpackPosition.META_KEY))

    internal fun setBackpackPosition(player: Player, position: BackpackPosition): CompletableFuture<Boolean> =
        backend.setMeta(player, BackpackPosition.META_KEY, position.id)

    fun itemInfoPreferences(player: Player): ItemInfoPreferences =
        ItemInfoPreferences.fromStored { key -> backend.meta(player, key) }

    fun staffHudMode(player: Player): StaffHudMode = StaffHudMode.fromStored(backend.meta(player, StaffHudMode.META_KEY))

    fun staffHudPlacement(player: Player): StaffHudPlacement =
        StaffHudPlacement.fromStored(backend.meta(player, StaffHudPlacement.META_KEY))

    internal fun containerPreviewPreferences(player: Player): ChestPreviewPreferences =
        ChestPreviewPreferences.fromStored { key -> backend.meta(player, key) }

    internal fun gravePreferences(player: Player): GravePreferences =
        GravePreferences.fromStored(backend.meta(player, GravePreferences.META_KEY))

    internal fun saveGravePreferences(player: Player, preferences: GravePreferences): CompletableFuture<Boolean> =
        backend.setMeta(player, GravePreferences.META_KEY, preferences.stored())

    internal fun containerPreviewSettings(player: Player): ChestPreviewSettings =
        containerPreviewPreferences(player).applyTo(ItemInfoModule.chestPreviewSettings)

    internal fun saveContainerPreviewPreferences(
        player: Player,
        preferences: ChestPreviewPreferences,
    ): CompletableFuture<Boolean> = backend.setMeta(player, ChestPreviewPreferences.META_KEY, preferences.stored())

    fun saveItemInfoHologram(player: Player, scale: Float, vertical: Double, horizontal: Double): CompletableFuture<Boolean> {
        val current = itemInfoPreferences(player)
        val selected = ItemInfoPreferences(
            mode = current.mode,
            showNamespacedId = current.showNamespacedId,
            hologramScale = scale.coerceIn(ItemInfoPreferences.MIN_SCALE, ItemInfoPreferences.MAX_SCALE),
            verticalOffset = vertical.coerceIn(ItemInfoPreferences.MIN_VERTICAL_OFFSET, ItemInfoPreferences.MAX_VERTICAL_OFFSET),
            horizontalOffset = horizontal.coerceIn(ItemInfoPreferences.MIN_HORIZONTAL_OFFSET, ItemInfoPreferences.MAX_HORIZONTAL_OFFSET),
        )
        return backend.setMeta(player, ItemInfoPreferences.LAYOUT_META_KEY, selected.storedLayout())
    }

    fun scoreboardRewardsEnabled(player: Player): Boolean =
        SidebarQuestRewards.enabled(backend.meta(player, SidebarQuestRewards.META_KEY))

    fun scoreboardEnabled(player: Player): Boolean = sidebarEnabled { backend.hasPermission(player, it) }

    fun tablistEnabled(player: Player): Boolean = hasAnyTablistMode { backend.hasPermission(player, it) }

    internal fun scoreboardSectionEnabled(player: Player, section: SidebarSection): Boolean =
        section.enabled(backend.meta(player, section.metaKey))

    internal fun scoreboardSkills(player: Player): List<String> = selectedSidebarSkills(backend.meta(player, SIDEBAR_SKILLS_META_KEY))

    internal fun tablistSectionEnabled(player: Player, section: TablistSection): Boolean =
        pendingTablistSections[player.uniqueId to section] ?: section.enabled(backend.meta(player, section.metaKey))

    internal fun tablistCapacity(player: Player, adding: TablistSection? = null): TablistCapacity? {
        val selected = TablistSection.entries.filterTo(linkedSetOf()) { tablistSectionEnabled(player, it) }
        adding?.let(selected::add)
        return backend.tablistCapacity(player, selected.mapTo(linkedSetOf(), TablistSection::id))
    }

    internal fun tablistSkills(player: Player): List<String> = selectedSidebarSkills(backend.meta(player, TABLIST_SKILLS_META_KEY))

    fun execute(player: Player, id: String): CompletableFuture<Boolean> = when (id) {
        "admin" -> if (backend.hasPermission(player, ADMIN)) backend.consoleCommand(player, ConsoleCommand.OPEN_ADMIN_SETTINGS) else falseFuture()
        "scoreboard-rewards" -> backend.setMeta(player, SidebarQuestRewards.META_KEY, (!scoreboardRewardsEnabled(player)).toString())
        "scoreboard-toggle" -> backend.setExclusiveMode(player, "tab.scoreboard", if (scoreboardEnabled(player)) null else 1)
        "scoreboard-off" -> backend.setExclusiveMode(player, "tab.scoreboard", null)
        "tablist-toggle" -> backend.setExclusiveMode(player, "tab.tablist", if (tablistEnabled(player)) null else 1)
        "tablist-off" -> backend.setExclusiveMode(player, "tab.tablist", null)
        "item-info-hologram" -> backend.setMeta(player, ItemInfoMode.META_KEY, ItemInfoMode.HOLOGRAM.id)
        "item-info-bossbar" -> backend.setMeta(player, ItemInfoMode.META_KEY, ItemInfoMode.BOSSBAR.id)
        "item-info-off" -> backend.setMeta(player, ItemInfoMode.META_KEY, ItemInfoMode.OFF.id)
        "staff-hud-mode-hologram" -> backend.setMeta(player, StaffHudMode.META_KEY, StaffHudMode.HOLOGRAM.id())
        "staff-hud-mode-bossbar" -> backend.setMeta(player, StaffHudMode.META_KEY, StaffHudMode.BOSSBAR.id())
        "staff-hud-mode-off" -> backend.setMeta(player, StaffHudMode.META_KEY, StaffHudMode.OFF.id())
        "staff-hud-placement-top" -> backend.setMeta(player, StaffHudPlacement.META_KEY, StaffHudPlacement.TOP.id())
        "staff-hud-placement-bottom" -> backend.setMeta(player, StaffHudPlacement.META_KEY, StaffHudPlacement.BOTTOM.id())
        "item-info-id-toggle" -> backend.setMeta(
            player,
            ItemInfoPreferences.SHOW_ID_META_KEY,
            (!itemInfoPreferences(player).showNamespacedId).toString(),
        )
        "item-info-layout-reset" -> backend.setMeta(
            player,
            ItemInfoPreferences.LAYOUT_META_KEY,
            ItemInfoPreferences.DEFAULT.storedLayout(),
        )
        "lands-show" -> backend.command(player, PlayerCommand.LANDS_SHOW)
        "lands-hide" -> backend.command(player, PlayerCommand.LANDS_HIDE)
        "portal-by-other" -> togglePermission(player, PORTAL_BY_OTHER)
        "portal-for-other" -> togglePermission(player, PORTAL_FOR_OTHER)
        "escape-close" -> backend.setMeta(player, MenuEscapeBehavior.META_KEY, "close")
        "escape-back" -> backend.setMeta(player, MenuEscapeBehavior.META_KEY, "back")
        "notifications" -> togglePermission(player, CHAT_NOTIFY)
        "flight-exp" -> commands(player, PlayerCommand.FLIGHT_EXP, PlayerCommand.FLIGHT_OFF_MONEY)
        "flight-money" -> commands(player, PlayerCommand.FLIGHT_MONEY, PlayerCommand.FLIGHT_OFF_EXP)
        "flight-off" -> commands(player, PlayerCommand.FLIGHT_OFF_EXP, PlayerCommand.FLIGHT_OFF_MONEY)
        "flight-recharge" -> backend.command(player, PlayerCommand.FLIGHT_RECHARGE)
        "flight-toggle" -> backend.command(player, PlayerCommand.FLIGHT_TOGGLE)
        "flight-enable" -> backend.command(player, PlayerCommand.FLIGHT_ENABLE)
        "flight-disable" -> backend.command(player, PlayerCommand.FLIGHT_DISABLE)
        "shift-sign-edit" -> toggleCmi(player, CmiOption.SHIFT_SIGN_EDIT, SHIFT_EDIT, PlayerCommand.SHIFT_ENABLE, PlayerCommand.SHIFT_DISABLE)
        "resource-pack" -> togglePermission(player, RESOURCE_PACK)
        "totem" -> toggleCmi(player, CmiOption.TOTEM_BOSSBAR, TOTEM, PlayerCommand.TOTEM_ENABLE, PlayerCommand.TOTEM_DISABLE)
        "stairs-sit" -> togglePermission(player, STAIRS_SIT)
        "tpa" -> backend.command(player, PlayerCommand.TPA_TOGGLE)
        "portal-style" -> nextPortalStyle(player)
        else -> modeAction(player, id)
    }

    private fun modeAction(player: Player, id: String): CompletableFuture<Boolean> {
        if (id == "scoreboard-skills-auto") return backend.setMeta(player, SIDEBAR_SKILLS_META_KEY, "")
        if (id == "tablist-skills-auto") return backend.setMeta(player, TABLIST_SKILLS_META_KEY, "")
        if (id.startsWith("scoreboard-skill:")) {
            val skill = id.removePrefix("scoreboard-skill:")
            if (sidebarSkillChoices().none { it.id == skill }) return falseFuture()
            return backend.setMeta(player, SIDEBAR_SKILLS_META_KEY, toggleSidebarSkill(scoreboardSkills(player), skill).joinToString(","))
        }
        if (id.startsWith("tablist-skill:")) {
            val skill = id.removePrefix("tablist-skill:")
            if (sidebarSkillChoices().none { it.id == skill }) return falseFuture()
            return backend.setMeta(player, TABLIST_SKILLS_META_KEY, toggleSidebarSkill(tablistSkills(player), skill).joinToString(","))
        }
        SidebarSection.entries.firstOrNull { "scoreboard-section-${it.id}" == id }?.let {
            return backend.setMeta(player, it.metaKey, (!scoreboardSectionEnabled(player, it)).toString())
        }
        TablistSection.entries.firstOrNull { "tablist-section-${it.id}" == id }?.let {
            return toggleTablistSection(player, it)
        }
        MenuShortcutAction.entries.firstOrNull { "shortcut-${it.id}" == id }?.let {
            return setShortcut(player, MenuShortcutGesture.SNEAK_SWAP, it)
        }
        id.removePrefix("portal-style-").takeIf { id.startsWith("portal-style-") && it in PORTAL_STYLES }?.let {
            return backend.setMeta(player, PORTAL_STYLE_META, it)
        }
        val match = Regex("^(scoreboard|tablist)-(\\d{1,2})$").matchEntire(id) ?: return falseFuture()
        val mode = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..20 } ?: return falseFuture()
        return backend.setExclusiveMode(player, match.groupValues[1].let { if (it == "scoreboard") "tab.scoreboard" else "tab.tablist" }, mode)
    }

    private fun toggleTablistSection(player: Player, section: TablistSection): CompletableFuture<Boolean> =
        synchronized(tablistSectionUpdateLock) {
            val reservation = player.uniqueId to section
            if (pendingTablistSections.containsKey(reservation)) return@synchronized falseFuture()

            val enabled = tablistSectionEnabled(player, section)
            val desired = !enabled
            if (desired && tablistCapacity(player, adding = section)?.fits == false) return@synchronized falseFuture()

            pendingTablistSections[reservation] = desired
            val save = try {
                backend.setMeta(player, section.metaKey, desired.toString())
            } catch (failure: Throwable) {
                pendingTablistSections.remove(reservation, desired)
                return@synchronized CompletableFuture.failedFuture(failure)
            }
            save.whenComplete { _, _ -> pendingTablistSections.remove(reservation, desired) }
        }

    private fun togglePermission(player: Player, node: String) = backend.setPermission(player, node, !backend.hasPermission(player, node))

    private fun toggleCmi(player: Player, option: CmiOption, node: String, on: PlayerCommand, off: PlayerCommand): CompletableFuture<Boolean> {
        val enabled = backend.cmiOption(player, option) ?: return falseFuture()
        return backend.command(player, if (enabled) off else on).thenCompose { ok -> if (ok) backend.setPermission(player, node, !enabled) else falseFuture() }
    }

    private fun commands(player: Player, vararg commands: PlayerCommand): CompletableFuture<Boolean> {
        var future = CompletableFuture.completedFuture(true)
        commands.forEach { command -> future = future.thenCompose { ok -> if (ok) backend.command(player, command) else falseFuture() } }
        return future
    }

    private fun nextPortalStyle(player: Player): CompletableFuture<Boolean> {
        val current = PortalVisualStyle.parse(backend.meta(player, PORTAL_STYLE_META))?.id
        val currentIndex = PORTAL_STYLES.indexOf(current).takeIf { it >= 0 } ?: PORTAL_STYLES.indexOf(PortalVisualStyle.ORIGIN.id)
        val next = PORTAL_STYLES[(currentIndex + 1) % PORTAL_STYLES.size]
        return backend.setMeta(player, PORTAL_STYLE_META, next)
    }

    private fun onOff(player: Player, node: String) = if (backend.hasPermission(player, node)) "on" else "off"
    private fun cmiOnOff(player: Player, option: CmiOption) = backend.cmiOption(player, option)?.let { if (it) "on" else "off" }
    private fun portalStyleState(player: Player): String {
        val preference = PortalVisualStyle.parse(backend.meta(player, PORTAL_STYLE_META))?.id
        return preference ?: runCatching {
            PortalVisualStyle.parse(
                ConfigManager.of(ARC.instance.dataPath, "modules/misc.yml")
                    .string("portal.origin-gate.default-style", PortalVisualStyle.ORIGIN.id),
            )?.id
        }.getOrNull() ?: "unknown"
    }
    private fun entry(id: String, label: String, state: String?, tooltip: String) = HelpCenterLegacySettingEntry(id, label, state, tooltip)

    private fun falseFuture() = CompletableFuture.completedFuture(false)

    private class BukkitBackend : Backend {
        override fun hasPermission(player: Player, node: String) = player.hasPermission(node)
        override fun meta(player: Player, key: String) = HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, key)
        override fun tablistCapacity(player: Player, sectionIds: Set<String>): TablistCapacity? = runCatching {
            ARC.instance.tablist?.capacity(TablistSection.entries.filterTo(linkedSetOf()) { it.id in sectionIds })
        }.getOrNull()
        override fun cmiOption(player: Player, option: CmiOption): Boolean? = runCatching {
            val user = CMI.getInstance().playerManager.getUser(player.uniqueId) ?: return null
            user.getOptionState(if (option == CmiOption.SHIFT_SIGN_EDIT) PlayerOption.shiftSignEdit else PlayerOption.totemBossBar)
        }.getOrNull()
        override fun flightSnapshot(player: Player): HelpCenterFlightSnapshot? = runCatching {
            val charge = CMI.getInstance().playerManager.getUser(player.uniqueId)?.flightCharge ?: return null
            HelpCenterFlightSnapshot(charge.charge, charge.max, charge.isEnabled)
        }.getOrNull()
        override fun flightState(player: Player): String? = runCatching {
            val charge = CMI.getInstance().playerManager.getUser(player.uniqueId)?.flightCharge ?: return null
            when {
                !charge.isAutoRecharge -> "off"
                charge.isExpAutoRecharge -> "exp"
                charge.isMoneyAutoRecharge -> "money"
                else -> "unknown"
            }
        }.getOrNull()
        override fun tpaEnabled(player: Player): Boolean? = runCatching {
            val plugin = org.bukkit.Bukkit.getPluginManager().getPlugin("HuskHomes") as? HuskHomes ?: return null
            val user = HuskHomesAPI.getInstance().adaptUser(player)
            val saved = plugin.getSavedUser(user).orElse(null) ?: return null
            !saved.isIgnoringTeleports
        }.getOrNull()
        override fun setPermission(player: Player, node: String, enabled: Boolean) = runCatching {
            LuckPermsProvider.get().userManager.modifyUser(player.uniqueId) { user ->
                user.nodes.filterIsInstance<PermissionNode>().filter { it.permission == node && it.contexts.isEmpty() && it.expiry == null }.forEach(user.data()::remove)
                user.data().add(PermissionNode.builder(node).value(enabled).build())
            }
        }.getOrElse { CompletableFuture.failedFuture(it) }.thenApply { true }
        override fun setExclusiveMode(player: Player, prefix: String, mode: Int?) = runCatching {
            LuckPermsProvider.get().userManager.modifyUser(player.uniqueId) { user ->
                (1..20).forEach { index ->
                    val node = modeNode(prefix, index)
                    user.nodes.filterIsInstance<PermissionNode>().filter { it.permission == node && it.contexts.isEmpty() && it.expiry == null }.forEach(user.data()::remove)
                    user.data().add(PermissionNode.builder(node).value(mode == index).build())
                }
            }
        }.getOrElse { CompletableFuture.failedFuture(it) }.thenApply { true }
        override fun setMeta(player: Player, key: String, value: String) = HookRegistry.luckPermsHook?.setMeta(player.uniqueId, key, value)?.thenApply { true }
            ?: CompletableFuture.completedFuture(false)
        override fun command(player: Player, command: PlayerCommand): CompletableFuture<Boolean> =
            if (command == PlayerCommand.TPA_TOGGLE) toggleTpa(player) else CompletableFuture.completedFuture(player.performCommand(command.value))

        private fun toggleTpa(player: Player): CompletableFuture<Boolean> {
            val result = CompletableFuture<Boolean>()
            fun start() {
                val before = tpaEnabled(player)
                if (before == null || !player.performCommand(PlayerCommand.TPA_TOGGLE.value)) {
                    result.complete(false)
                    return
                }
                var ticks = 0
                lateinit var task: org.bukkit.scheduler.BukkitTask
                task = Bukkit.getScheduler().runTaskTimer(ARC.instance, Runnable {
                    val after = tpaEnabled(player)
                    if (after != null && after != before) {
                        task.cancel()
                        result.complete(true)
                    } else if (++ticks >= 40) {
                        task.cancel()
                        result.complete(false)
                    }
                }, 1L, 1L)
            }
            if (Bukkit.isPrimaryThread()) start() else Bukkit.getScheduler().runTask(ARC.instance, ::start)
            return result
        }
        override fun consoleCommand(player: Player, command: ConsoleCommand) = CompletableFuture.completedFuture(
            org.bukkit.Bukkit.dispatchCommand(org.bukkit.Bukkit.getConsoleSender(), "zm open admin_settings_menu ${player.name}"),
        )
    }

    companion object {
        private const val PORTAL_BY_OTHER = "arc.portal.teleport.by.other"
        private const val PORTAL_FOR_OTHER = "arc.portal.teleport.other"
        private const val CHAT_NOTIFY = "arc.chat.notify"
        private const val SHIFT_EDIT = "arc.settings.shiftedit"
        private const val RESOURCE_PACK = "arc.apply-rp"
        private const val TOTEM = "arc.settings.totem"
        private const val STAIRS_SIT = "cmi.command.sit.stairs"
        private const val ADMIN = "tab.group.admin"
        private const val PORTAL_STYLE_META = "arc-portal-style"
        internal val PORTAL_STYLES = PortalVisualStyle.entries.map { it.id }
        private fun modeNode(prefix: String, mode: Int) = if (mode == 1) prefix else "$prefix$mode"
        fun modeLabelKey(prefix: String, mode: Int): String? = when (prefix) {
            "tab.scoreboard", "tab.tablist" -> "legacy-settings-${if (prefix == "tab.scoreboard") "scoreboard" else "tablist"}-mode-$mode"
            else -> null
        }
    }
}

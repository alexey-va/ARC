package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.entity.ItemDisplay
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.gui.MenuShortcutAction
import ru.arc.gui.MenuShortcutGesture
import ru.arc.helpcenter.HelpCenterPresentation.Companion.GRID_WIDTH
import ru.arc.helpcenter.HelpCenterPresentation.Companion.PANEL_WIDTH
import ru.arc.misc.JoinMessageGuiFactory
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNumberRangeInput
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.DialogTables
import ru.arc.chestpreview.ChestPreviewPreferences
import ru.arc.chestpreview.ChestPreviewSettings
import ru.arc.iteminfo.ItemInfoPreferences
import ru.arc.staffspells.api.StaffHudMode
import ru.arc.staffspells.api.StaffHudPlacement
import ru.arc.sidebar.SidebarSection
import ru.arc.sidebar.sidebarSkillChoices
import ru.arc.tablist.TablistCapacity
import ru.arc.tablist.TablistSection
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.CompletableFuture

/** Personal settings own their child routes and async refreshes, sharing the hub's visit generation. */
internal class HelpCenterSettingsController(
    private val settings: HelpCenterSettings,
    private val gateway: HelpCenterGateway,
    private val legacy: HelpCenterLegacySettings,
    private val navigation: HelpCenterNavigation,
    private val showDialog: (Player, PaperDialogScreen) -> Unit,
    private val executeCatalog: (Player, String, PaperDialogClickContext) -> Unit,
    private val executeInventory: (Player, String) -> Boolean,
    private val openRoot: (Player) -> Unit,
    private val ignores: HelpCenterIgnoreSettings? = null,
    private val particles: ru.arc.cosmetics.WardrobeParticlesGateway? = null,
) : AutoCloseable {
    private enum class Section(val key: String, val entries: List<String>) {
        CONTROLS("controls", listOf("shortcut", "escape", "shift-sign-edit", "stairs-sit")),
        INTERFACE("interface", listOf("scoreboard", "tablist", "quest-display", "item-info", "staff-hud", "container-preview", "particles", "totem")),
        SOCIAL("social", listOf("chat", "ignore", "notifications", "tpa", "join-messages")),
        WORLD("world", listOf("trails", "flight", "lands", "portal-style", "portal-by-other", "portal-for-other")),
    }
    private val presentation = HelpCenterPresentation(settings)
    private val miniMessage = MiniMessage.miniMessage()
    private val plain = PlainTextComponentSerializer.plainText()
    private val tasks = LifecycleTaskScope()
    private var active = true
    private val itemInfoScaleInput = PaperDialogInputId.of("item_info_scale")
    private val itemInfoVerticalInput = PaperDialogInputId.of("item_info_vertical")
    private val itemInfoHorizontalInput = PaperDialogInputId.of("item_info_horizontal")
    private val graves = HelpCenterGraveSettings(settings, legacy, navigation, showDialog, ::open)

    fun open(player: Player) {
        navigation.visit(player) { open(player) }
        val entries = legacy.entries(player).associateBy { it.id }
        val buttons = buildList {
            Section.entries.forEach { section ->
                add(button("settings_${section.key}", text("settings-${section.key}-label"), text("settings-${section.key}-tooltip")) {
                    openSection(player, section)
                })
            }
            add(button("settings_hotkeys", text("hotkeys-label"), text("hotkeys-tooltip")) { openHotkeys(player) })
            add(button("settings_grave", text("settings-grave-label"), text("settings-grave-tooltip")) { graves.open(player) })
            if (player.hasPermission("tab.group.admin")) add(button("legacy_admin",
                text("legacy-settings-admin", "state" to state(entries.getValue("admin"))), text("legacy-settings-admin-tooltip")) {
                legacy.execute(player, "admin")
            })
        }
        showDialog(player, presentation.compactScreen(
            id = "help.category.settings", title = text("category-settings-title"),
            body = listOf(presentation.compactFacts(listOf(
                text("settings-shortcut-label") to if (settings.personalHotkeysEnabled && legacy.personalHotkeysEnabled(player))
                    state(entries.getValue("shortcut")) else text("legacy-state-off"),
                text("settings-escape-label") to state(entries.getValue("escape")),
                text("table-chat-label") to text(if (gateway.settings(player).chatMode == HelpCenterChatMode.GLOBAL) "chat-global-state" else "chat-local-state"),
            ), PANEL_WIDTH, DialogTables.PanelSkin.NAVY)),
            buttons = buttons, exitButton = button("root", text("root-label")) { openRoot(player) },
        ))
    }

    private fun openSection(player: Player, section: Section) {
        navigation.visit(player) { openSection(player, section) }
        val entries = legacy.entries(player).associateBy { it.id }
        val snapshot = gateway.settings(player)
        val features = gateway.features()
        val buttons = section.entries.mapNotNull { id ->
            when (id) {
                "chat" -> button("setting_chat", text("setting-chat-current", "state" to text(if (snapshot.chatMode == HelpCenterChatMode.GLOBAL) "chat-global-state" else "chat-local-state")), text("settings-chat-tooltip")) {
                    openChat(player)
                }
                "ignore" -> ignores?.listButton(player) { openSection(player, section) }
                "join-messages" -> button("settings_join_messages", text("settings-join-messages-label"), text("settings-join-messages-tooltip")) {
                    JoinMessageGuiFactory.show(player, isJoin = true)
                }
                "quest-display" -> if (HelpCenterFeature.RANKS in features) {
                    button("settings_quest_display", text("settings-quest-display-label"), text("settings-quest-display-tooltip")) {
                        if (!gateway.execute(player, settings.action("quest-display"))) player.sendMessage(text("action-failed"))
                    }
                } else null
                "particles" -> {
                    val enabled = snapshot.particlesEnabled ?: return@mapNotNull null
                    if (HelpCenterFeature.WARDROBE_EFFECTS !in features || particles == null) return@mapNotNull null
                    button("setting_particles", text("setting-particles-current", "state" to booleanState(enabled)), text("setting-particles-tooltip")) {
                        val before = particles.snapshot(player)
                        update(player, {
                            particles.setVisible(player, !enabled, before).thenApply { it.applied }
                        }) { openSection(player, section) }
                    }
                }
                "trails" -> {
                    val enabled = snapshot.trailsEnabled
                    if (HelpCenterFeature.TRAILS !in features || enabled == null) return@mapNotNull null
                    val action = if (enabled == true) "trails-off" else "trails-on"
                    contextButton("setting_$action", text("setting-trails-current", "state" to booleanState(enabled)), text("setting-$action-tooltip")) {
                        executeCatalog(player, action, it)
                        openSection(player, section)
                    }
                }
                "lands" -> if (HelpCenterFeature.LANDS in features) legacyButton(player, entries.getValue(id), section) else null
                "tpa" -> if (HelpCenterFeature.HUSK_HOMES in features) legacyButton(player, entries.getValue(id), section) else null
                else -> legacyButton(player, entries.getValue(id), section)
            }
        }
        showDialog(player, presentation.compactScreen(
            id = "help.settings.section.${section.key}", title = text("settings-${section.key}-title"),
            body = listOf(panel(text("settings-${section.key}-body"))), buttons = buttons,
            exitButton = button("back", text("settings-back-label")) { open(player) },
        ))
    }

    private fun openChat(player: Player, notice: String? = null) {
        navigation.visit(player) { openChat(player) }
        val current = gateway.settings(player).chatMode
        showDialog(player, presentation.compactScreen(
            id = "help.settings.chat", title = text("settings-chat-title"),
            body = listOf(panel(text("settings-chat-body"), notice?.let { text(it) })),
            buttons = listOf(HelpCenterChatMode.LOCAL, HelpCenterChatMode.GLOBAL).map { mode ->
                val name = if (mode == HelpCenterChatMode.GLOBAL) "global" else "local"
                val label = text("settings-chat-$name-label")
                button("setting_chat_$name", if (current == mode) selectedOption(label) else label,
                    text("setting-chat-$name-tooltip")) {
                    if (current != mode) {
                        val token = navigation.visit(player) { openChat(player) }
                        gateway.selectChatMode(player, mode).whenCompleteSync(tasks) { _, failure ->
                            if (active && player.isOnline && navigation.isCurrent(player, token)) openChat(player, if (failure == null) null else "action-failed")
                        }
                    }
                }
            },
            exitButton = button("back", text("settings-back-label")) { openSection(player, Section.SOCIAL) },
        ))
    }

    private fun legacyButton(player: Player, entry: HelpCenterLegacySettingEntry, section: Section): PaperDialogButton {
        val value = state(entry)
        val stateInLabel = "<state>" in settings.text(entry.labelKey)
        val shortUnknown = entry.state == null && stateInLabel
        val label = text(entry.labelKey, "state" to if (shortUnknown) text("legacy-state-unknown-short") else value)
        val description = text(entry.tooltipKey)
        // Flight's stored preference describes automatic recharge, not whether the player is flying.
        val tooltip = if (shortUnknown || (!stateInLabel && entry.state != null && entry.id != "flight")) {
            text("settings-options-body", "state" to value).appendNewline().append(description)
        } else description
        return button("legacy_${entry.id}", label, tooltip) {
            when (entry.id) {
                "shortcut" -> openShortcut(player, MenuShortcutGesture.SNEAK_SWAP) { openSection(player, section) }
                "escape" -> openOptions(player, entry.id, listOf("escape-close", "escape-back"), section)
                "scoreboard" -> openScoreboard(player, section)
                "tablist" -> openTablist(player, section)
                "item-info" -> openItemInfo(player, section)
                "staff-hud" -> openStaffHud(player, section)
                "container-preview" -> openContainerPreview(player, section)
                "lands" -> openOptions(player, entry.id, listOf("lands-show", "lands-hide"), section)
                "portal-style" -> openOptions(player, entry.id, HelpCenterLegacySettings.PORTAL_STYLES.map { "portal-style-$it" }, section)
                "flight" -> openFlight(player)
                else -> apply(player, entry.id) { openSection(player, section) }
            }
        }
    }

    private fun openOptions(player: Player, group: String, actions: List<String>, section: Section) {
        navigation.visit(player) { openOptions(player, group, actions, section) }
        val entry = legacy.entries(player).first { it.id == group }
        val recharge = group == "flight"
        showDialog(player, presentation.compactScreen(
            id = if (recharge) "help.settings.flight.recharge" else "help.settings.$group",
            title = text("settings-options-$group-title"),
            body = listOf(when {
                recharge -> panel(text("settings-flight-auto-current", "state" to state(entry)),
                    text("flight-body-recharge"), text("settings-flight-auto-off-help"))
                group == "lands" -> panel(text("settings-options-lands-body"))
                else -> panel(text("settings-options-body", "state" to state(entry)), text("settings-options-$group-body"))
            }),
            buttons = actions.map { id ->
                val mode = id.substringAfterLast('-').toIntOrNull()
                val name = if (mode != null) text("legacy-settings-$group-mode-$mode")
                    else if (group == "portal-style") text("legacy-state-${id.removePrefix("portal-style-")}")
                    else text("legacy-action-$id")
                val label = if (id == "$group-${entry.state}") selectedOption(name) else name
                val tooltip = when {
                    group in setOf("escape", "flight") -> text("legacy-action-$id-tooltip")
                    group == "portal-style" -> text("settings-portal-style-option-tooltip", "state" to name)
                    else -> text("settings-options-$group-body")
                }
                button("legacy_$id", label, tooltip) {
                    apply(player, id) { openOptions(player, group, actions, section) }
                }
            },
            exitButton = button("back", text(if (recharge) "settings-flight-back-label" else "settings-${section.key}-back-label")) {
                if (recharge) openFlight(player) else openSection(player, section)
            },
        ))
    }

    fun openHotkeys(player: Player) {
        navigation.visit(player) { openHotkeys(player) }
        val enabled = legacy.personalHotkeysEnabled(player)
        showDialog(player, presentation.compactScreen(
            id = "help.settings.hotkeys", title = text("hotkeys-title"),
            body = listOf(panel(text("hotkeys-body"), when {
                !settings.personalHotkeysEnabled -> text("hotkeys-server-off")
                !enabled -> text("hotkeys-paused")
                else -> null
            })),
            buttons = MenuShortcutGesture.entries.map { gesture ->
                val action = legacy.shortcut(player, gesture)
                button("hotkey_${gesture.id}", hotkeyLabel(gesture, action), hotkeyTooltip(gesture, action)) {
                    openShortcut(player, gesture) { openHotkeys(player) }
                }
            } + button("hotkeys_toggle", text(if (enabled) "hotkeys-pause" else "hotkeys-resume"), text("hotkeys-toggle-tooltip")) {
                update(player, { legacy.setPersonalHotkeysEnabled(player, !enabled) }) { openHotkeys(player) }
            },
            exitButton = button("back", text("settings-back-label")) { open(player) },
        ))
    }

    fun openBackpackHotkeys(player: Player, returnTo: () -> Unit) {
        navigation.visit(player) { openBackpackHotkeys(player, returnTo) }
        showDialog(player, presentation.compactScreen(
            id = "backpacks.controls.hotkeys", title = text("hotkey-action-backpack"),
            body = listOfNotNull(when {
                !settings.personalHotkeysEnabled -> panel(text("hotkeys-server-off"))
                !legacy.personalHotkeysEnabled(player) -> panel(text("hotkeys-paused"))
                else -> null
            }),
            buttons = MenuShortcutGesture.entries.map { gesture ->
                val current = legacy.shortcut(player, gesture)
                val label = if (current == MenuShortcutAction.BACKPACK) selectedOption(gestureName(gesture))
                    else hotkeyLabel(gesture, current)
                val hint = when (current) {
                    MenuShortcutAction.BACKPACK -> text("backpack-hotkey-remove")
                    MenuShortcutAction.DISABLED -> text("backpack-hotkey-assign")
                    else -> text("backpack-hotkey-replace", "action" to text("hotkey-action-${current.id}"))
                }
                val next = if (current == MenuShortcutAction.BACKPACK) MenuShortcutAction.DISABLED else MenuShortcutAction.BACKPACK
                button("backpack_hotkey_${gesture.id}", label, hotkeyTooltip(gesture, current, hint)) {
                    if (legacy.shortcut(player, gesture) == current) {
                        update(player, { legacy.setShortcut(player, gesture, next) }) { openBackpackHotkeys(player, returnTo) }
                    } else {
                        openBackpackHotkeys(player, returnTo)
                    }
                }
            },
            exitButton = button("back", text("settings-back-label")) {
                navigation.visit(player)
                returnTo()
            },
        ))
    }

    private fun openShortcut(player: Player, gesture: MenuShortcutGesture, back: () -> Unit) {
        navigation.visit(player) { openShortcut(player, gesture, back) }
        val current = legacy.shortcut(player, gesture)
        val ownedByBackpack = current == MenuShortcutAction.BACKPACK
        showDialog(player, presentation.compactScreen(
            id = "help.settings.hotkeys.${gesture.id}", title = gestureName(gesture),
            body = listOf(panel(if (ownedByBackpack) text("backpack-hotkey-local") else gestureInstructions(gesture))),
            buttons = if (ownedByBackpack) emptyList() else MenuShortcutAction.entries.filter { it != MenuShortcutAction.BACKPACK }.map { action ->
                val name = text("hotkey-short-${action.id}")
                val label = if (action == current) selectedOption(name) else name
                button("assign_${action.id}", label, hotkeyTooltip(gesture, action)) {
                    if (action == current || legacy.shortcut(player, gesture) == MenuShortcutAction.BACKPACK) openShortcut(player, gesture, back)
                    else update(player, { legacy.setShortcut(player, gesture, action) }) {
                        openShortcut(player, gesture, back)
                    }
                }
            },
            exitButton = button("back", text("settings-back-label"), action = back),
        ))
    }

    private fun gestureName(gesture: MenuShortcutGesture): Component =
        gesture.slot?.let { text("hotkey-slot", "slot" to Component.text(it + 1)) } ?: text("hotkey-${gesture.id}")

    private fun hotkeyLabel(gesture: MenuShortcutGesture, action: MenuShortcutAction): Component =
        text(if (action == MenuShortcutAction.DISABLED) "hotkey-free" else "hotkey-bound",
            "gesture" to gestureName(gesture), "action" to text("hotkey-short-${action.id}"))

    private fun hotkeyTooltip(gesture: MenuShortcutGesture, action: MenuShortcutAction, hint: Component? = null): Component =
        gestureName(gesture).append(Component.text(" · ")).append(hint ?: text("hotkey-action-${action.id}"))
            .appendNewline().append(gestureInstructions(gesture))

    private fun gestureInstructions(gesture: MenuShortcutGesture): Component =
        gesture.slot?.let { slot ->
            text("hotkey-slot-help", "slot" to Component.text(slot + 1), "slotkey" to Component.keybind("key.hotbar.${slot + 1}"))
        } ?: text("hotkey-${gesture.id}-help")

    private fun openScoreboard(player: Player, section: Section) {
        navigation.visit(player) { openScoreboard(player, section) }
        fun toggleLabel(key: String, enabled: Boolean): Component = text(
            if (enabled) "settings-toggle-on" else "settings-toggle-off",
            "label" to text(key),
        )
        showDialog(player, presentation.compactScreen(
            id = "help.settings.scoreboard", title = text("settings-options-scoreboard-title"),
            body = listOf(panel(text("settings-options-scoreboard-body"))),
            buttons = listOf(button(
                "scoreboard_toggle", toggleLabel("settings-scoreboard-visible-label", legacy.scoreboardEnabled(player)),
                text("settings-scoreboard-visible-tooltip"),
            ) { apply(player, "scoreboard-toggle") { openScoreboard(player, section) } }) + SidebarSection.entries.map { part ->
                button(
                    "scoreboard_section_${part.id}",
                    toggleLabel("settings-scoreboard-${part.id}-label", legacy.scoreboardSectionEnabled(player, part)),
                    text("settings-scoreboard-${part.id}-tooltip"),
                ) { apply(player, "scoreboard-section-${part.id}") { openScoreboard(player, section) } }
            } + button("scoreboard_skills_choose", text("settings-scoreboard-skills-choose-label"), text("settings-scoreboard-skills-choose-tooltip")) {
                openScoreboardSkills(player, section)
            },
            exitButton = button("back", text("settings-${section.key}-back-label")) { openSection(player, section) },
        ))
    }

    private fun openScoreboardSkills(player: Player, section: Section) {
        navigation.visit(player) { openScoreboardSkills(player, section) }
        val selected = legacy.scoreboardSkills(player)
        val choices = sidebarSkillChoices()
        showDialog(player, presentation.compactScreen(
            id = "help.settings.scoreboard.skills", title = text("settings-scoreboard-skills-choose-label"),
            body = listOf(panel(text(if (choices.isEmpty()) "settings-scoreboard-skills-unavailable" else "settings-scoreboard-skills-choose-body"))),
            buttons = listOf(button("skills_auto", text("settings-scoreboard-skills-auto-label")) {
                apply(player, "scoreboard-skills-auto") { openScoreboardSkills(player, section) }
            }) + choices.mapIndexed { index, skill ->
                button("skill_$index", text(if (skill.id in selected) "settings-scoreboard-selected" else "settings-scoreboard-unselected", "label" to Component.text(skill.name))) {
                    apply(player, "scoreboard-skill:${skill.id}") { openScoreboardSkills(player, section) }
                }
            },
            exitButton = button("back", text("settings-scoreboard-skills-back-label")) { openScoreboard(player, section) },
        ))
    }

    private fun openTablist(player: Player, section: Section) {
        navigation.visit(player) { openTablist(player, section) }
        val capacity = legacy.tablistCapacity(player)
        val body = when {
            capacity == null -> text("settings-options-tablist-body")
            capacity.fits -> text(
                "settings-options-tablist-capacity-body",
                "sections" to Component.text(capacity.selectedCount),
                "used" to Component.text(capacity.usedRows),
                "maximum" to Component.text(capacity.maximumRows),
                "available" to Component.text(capacity.availableRows),
            )
            else -> text(
                "settings-options-tablist-overflow-body",
                "sections" to Component.text(capacity.selectedCount),
                "used" to Component.text(capacity.usedRows),
                "maximum" to Component.text(capacity.maximumRows),
            )
        }
        fun toggleLabel(key: String, enabled: Boolean): Component = text(
            if (enabled) "settings-toggle-on" else "settings-toggle-off",
            "label" to text(key),
        )
        showDialog(player, presentation.compactScreen(
            id = "help.settings.tablist", title = text("settings-options-tablist-title"),
            body = listOf(panel(body)),
            buttons = listOf(button(
                "tablist_toggle", toggleLabel("settings-tablist-visible-label", legacy.tablistEnabled(player)),
                text("settings-tablist-visible-tooltip"),
            ) { apply(player, "tablist-toggle") { openTablist(player, section) } }) + TablistSection.entries.map { part ->
                val enabled = legacy.tablistSectionEnabled(player, part)
                val projectedCapacity = legacy.tablistCapacity(player, adding = if (enabled) null else part)
                val capacityTooltip = projectedCapacity?.let { status ->
                    val key = when {
                        enabled && !status.fits -> "settings-tablist-capacity-overflow-tooltip"
                        !enabled && !status.fits -> "settings-tablist-capacity-denied-tooltip"
                        else -> "settings-tablist-capacity-available-tooltip"
                    }
                    text(
                        key,
                        "used" to Component.text(status.usedRows),
                        "maximum" to Component.text(status.maximumRows),
                        "available" to Component.text(status.availableRows),
                    )
                }
                button(
                    "tablist_section_${part.id}",
                    toggleLabel("settings-tablist-${part.id}-label", enabled),
                    capacityTooltip?.let { text("settings-tablist-${part.id}-tooltip").append(Component.newline()).append(it) }
                        ?: text("settings-tablist-${part.id}-tooltip"),
                ) { toggleTablistSection(player, part, section) }
            } + button("tablist_skills_choose", text("settings-tablist-skills-choose-label"), text("settings-tablist-skills-choose-tooltip")) {
                openTablistSkills(player, section)
            },
            exitButton = button("back", text("settings-${section.key}-back-label")) { openSection(player, section) },
        ))
    }

    private fun openTablistSkills(player: Player, section: Section) {
        navigation.visit(player) { openTablistSkills(player, section) }
        val selected = legacy.tablistSkills(player)
        val choices = sidebarSkillChoices()
        showDialog(player, presentation.compactScreen(
            id = "help.settings.tablist.skills", title = text("settings-tablist-skills-title"),
            body = listOf(panel(text(if (choices.isEmpty()) "settings-tablist-skills-unavailable" else "settings-tablist-skills-choose-body"))),
            buttons = listOf(button("tablist_skills_auto", text("settings-tablist-skills-auto-label")) {
                apply(player, "tablist-skills-auto") { openTablistSkills(player, section) }
            }) + choices.mapIndexed { index, skill ->
                button("tablist_skill_$index", text(
                    if (skill.id in selected) "settings-scoreboard-selected" else "settings-scoreboard-unselected",
                    "label" to Component.text(skill.name),
                )) {
                    apply(player, "tablist-skill:${skill.id}") { openTablistSkills(player, section) }
                }
            },
            exitButton = button("back", text("settings-tablist-skills-back-label")) { openTablist(player, section) },
        ))
    }

    private fun openItemInfo(player: Player, section: Section) {
        navigation.visit(player) { openItemInfo(player, section) }
        val entry = legacy.entries(player).first { it.id == "item-info" }
        val preferences = legacy.itemInfoPreferences(player)
        val modeActions = listOf("item-info-hologram", "item-info-bossbar", "item-info-off")
        val buttons = modeActions.map { id ->
            val name = text("legacy-action-$id")
            val label = if (id == "item-info-${entry.state}") selectedOption(name) else name
            button("legacy_$id", label, text("settings-options-item-info-body")) {
                apply(player, id) { openItemInfo(player, section) }
            }
        } + listOf(
            button(
                "item_info_id_toggle",
                text("settings-item-info-id-label", "state" to text(if (preferences.showNamespacedId) "legacy-state-on" else "legacy-state-off")),
                text("settings-item-info-id-tooltip"),
            ) { apply(player, "item-info-id-toggle") { openItemInfo(player, section) } },
            button("item_info_hologram_layout", text("settings-item-info-layout-label"), text("settings-item-info-layout-tooltip")) {
                openItemInfoHologram(player, section)
            },
        )
        showDialog(player, presentation.compactScreen(
            id = "help.settings.item-info",
            title = text("settings-options-item-info-title"),
            body = listOf(panel(text("settings-options-body", "state" to state(entry)), text("settings-options-item-info-body"))),
            buttons = buttons,
            exitButton = button("back", text("settings-${section.key}-back-label")) { openSection(player, section) },
        ))
    }

    private fun openStaffHud(player: Player, section: Section) {
        navigation.visit(player) { openStaffHud(player, section) }
        val mode = legacy.staffHudMode(player)
        val placement = legacy.staffHudPlacement(player)
        val modeButtons = StaffHudMode.values().map { choice ->
            val label = text(
                if (choice == mode) "settings-scoreboard-selected" else "settings-scoreboard-unselected",
                "label" to Component.text(plain.serialize(text("settings-staff-hud-mode-${choice.id()}"))),
            )
            button("staff_hud_mode_${choice.id()}", label,
                text("settings-staff-hud-mode-${choice.id()}-tooltip")) {
                apply(player, "staff-hud-mode-${choice.id()}") { openStaffHud(player, section) }
            }
        }
        val placementButtons = StaffHudPlacement.values().map { choice ->
            val label = text(
                if (choice == placement) "settings-scoreboard-selected" else "settings-scoreboard-unselected",
                "label" to Component.text(plain.serialize(text("settings-staff-hud-placement-${choice.id()}"))),
            )
            button("staff_hud_placement_${choice.id()}", label,
                text("settings-staff-hud-placement-${choice.id()}-tooltip")) {
                apply(player, "staff-hud-placement-${choice.id()}") { openStaffHud(player, section) }
            }
        }
        showDialog(player, presentation.compactScreen(
            id = "help.settings.staff-hud",
            title = text("settings-staff-hud-title"),
            body = listOf(panel(text("settings-staff-hud-body",
                "mode" to text("settings-staff-hud-mode-${mode.id()}"),
                "placement" to text("settings-staff-hud-placement-${placement.id()}")))),
            buttons = modeButtons + placementButtons,
            exitButton = button("back", text("settings-interface-back-label")) { openSection(player, section) },
        ))
    }

    private fun openItemInfoHologram(player: Player, section: Section) {
        navigation.visit(player) { openItemInfoHologram(player, section) }
        val preferences = legacy.itemInfoPreferences(player)
        showDialog(player, presentation.compactScreen(
            id = "help.settings.item-info.hologram",
            title = text("settings-item-info-layout-title"),
            body = listOf(panel(text("settings-item-info-layout-body"))),
            numberInputs = listOf(
                PaperDialogNumberRangeInput(itemInfoScaleInput, text("settings-item-info-scale-label"),
                    ItemInfoPreferences.MIN_SCALE, ItemInfoPreferences.MAX_SCALE, preferences.hologramScale, 0.05f, width = GRID_WIDTH),
                PaperDialogNumberRangeInput(itemInfoVerticalInput, text("settings-item-info-vertical-label"),
                    ItemInfoPreferences.MIN_VERTICAL_OFFSET.toFloat(), ItemInfoPreferences.MAX_VERTICAL_OFFSET.toFloat(),
                    preferences.verticalOffset.toFloat(), 0.05f, width = GRID_WIDTH),
                PaperDialogNumberRangeInput(itemInfoHorizontalInput, text("settings-item-info-horizontal-label"),
                    ItemInfoPreferences.MIN_HORIZONTAL_OFFSET.toFloat(), ItemInfoPreferences.MAX_HORIZONTAL_OFFSET.toFloat(),
                    preferences.horizontalOffset.toFloat(), 0.05f, width = GRID_WIDTH),
            ),
            buttons = listOf(
                contextButton("item_info_layout_apply", text("settings-item-info-layout-apply")) { context ->
                    saveItemInfoLayout(
                        player,
                        context.number(itemInfoScaleInput) ?: preferences.hologramScale,
                        (context.number(itemInfoVerticalInput) ?: preferences.verticalOffset.toFloat()).toDouble(),
                        (context.number(itemInfoHorizontalInput) ?: preferences.horizontalOffset.toFloat()).toDouble(),
                    ) { openItemInfoHologram(player, section) }
                },
                button("item_info_layout_reset", text("settings-item-info-layout-reset"), text("settings-item-info-layout-reset-tooltip")) {
                    apply(player, "item-info-layout-reset") { openItemInfoHologram(player, section) }
                },
            ),
            exitButton = button("back", text("settings-interface-back-label")) { openItemInfo(player, section) },
        ))
    }

    private fun openContainerPreview(player: Player, section: Section) {
        navigation.visit(player) { openContainerPreview(player, section) }
        val preferences = legacy.containerPreviewPreferences(player)
        val current = legacy.containerPreviewSettings(player)
        val permission = if (player.hasPermission("arc.chest-preview")) {
            text("settings-container-preview-permission-granted")
        } else {
            text("settings-container-preview-permission-missing")
        }
        showDialog(player, presentation.compactScreen(
            id = "help.settings.container-preview",
            title = text("settings-container-preview-title"),
            body = listOf(panel(text(
                "settings-container-preview-body",
                "state" to booleanState(current.enabled),
                "source" to text(if (preferences == ChestPreviewPreferences()) {
                    "settings-container-preview-source-server"
                } else {
                    "settings-container-preview-source-personal"
                }),
            ), permission)),
            buttons = listOf(
                button(
                    "container_preview_enabled",
                    text("settings-container-preview-enabled-label", "state" to booleanState(current.enabled)),
                    text("settings-container-preview-enabled-tooltip"),
                ) {
                    saveContainerPreview(player, preferences.copy(enabled = !current.enabled)) {
                        openContainerPreview(player, section)
                    }
                },
                button("container_preview_layout", text("settings-container-preview-layout-label"),
                    text("settings-container-preview-layout-tooltip")) {
                    openContainerPreviewLayout(player, section)
                },
                button("container_preview_appearance", text("settings-container-preview-appearance-label"),
                    text("settings-container-preview-appearance-tooltip")) {
                    openContainerPreviewAppearance(player, section)
                },
                button("container_preview_reset_all", text("settings-container-preview-reset-all"),
                    text("settings-container-preview-reset-all-tooltip")) {
                    saveContainerPreview(player, ChestPreviewPreferences()) {
                        openContainerPreview(player, section)
                    }
                },
            ),
            exitButton = button("back", text("settings-interface-back-label")) { openSection(player, section) },
        ))
    }

    private fun openContainerPreviewLayout(player: Player, section: Section) {
        navigation.visit(player) { openContainerPreviewLayout(player, section) }
        val preferences = legacy.containerPreviewPreferences(player)
        val current = legacy.containerPreviewSettings(player)
        showDialog(player, presentation.compactScreen(
            id = "help.settings.container-preview.layout",
            title = text("settings-container-preview-layout-title"),
            body = listOf(panel(text("settings-container-preview-layout-body"))),
            numberInputs = listOf(
                previewInput("scale", "settings-container-preview-scale-label", 0.5f, 2.0f, current.scale, 0.05f),
                previewInput("max_items", "settings-container-preview-max-items-label", 1f, ChestPreviewSettings.MAX_ITEMS.toFloat(), current.maxItems.toFloat(), 1f),
                previewInput("columns", "settings-container-preview-columns-label", 1f, ChestPreviewSettings.MAX_COLUMNS.toFloat(), current.columns.toFloat(), 1f),
                previewInput("cell_spacing", "settings-container-preview-cell-spacing-label", 0.3f, 1.0f, current.cellSpacing, 0.02f),
                previewInput("max_distance", "settings-container-preview-max-distance-label", 1.0f, 4.5f, current.maxDistance.toFloat(), 0.1f),
                previewInput("vertical_gap", "settings-container-preview-vertical-gap-label", 0.0f, 0.5f, current.verticalGap.toFloat(), 0.01f),
            ),
            buttons = listOf(
                contextButton("container_preview_layout_apply", text("settings-container-preview-apply")) { context ->
                    saveContainerPreview(player, preferences.copy(
                        scale = previewNumber(context, "scale", current.scale, 0.5f, 2.0f),
                        maxItems = previewNumber(context, "max_items", current.maxItems.toFloat(), 1f, ChestPreviewSettings.MAX_ITEMS.toFloat()).toInt(),
                        columns = previewNumber(context, "columns", current.columns.toFloat(), 1f, ChestPreviewSettings.MAX_COLUMNS.toFloat()).toInt(),
                        cellSpacing = previewNumber(context, "cell_spacing", current.cellSpacing, 0.3f, 1.0f),
                        maxDistance = previewNumber(context, "max_distance", current.maxDistance.toFloat(), 1.0f, 4.5f).toDouble(),
                        verticalGap = previewNumber(context, "vertical_gap", current.verticalGap.toFloat(), 0.0f, 0.5f).toDouble(),
                    )) { openContainerPreviewLayout(player, section) }
                },
                button("container_preview_layout_reset", text("settings-container-preview-reset-page"),
                    text("settings-container-preview-reset-page-tooltip")) {
                    saveContainerPreview(player, preferences.copy(
                        scale = null, maxItems = null, columns = null, cellSpacing = null,
                        maxDistance = null, verticalGap = null,
                    )) { openContainerPreviewLayout(player, section) }
                },
            ),
            exitButton = button("back", text("settings-interface-back-label")) { openContainerPreview(player, section) },
        ))
    }

    private fun openContainerPreviewAppearance(player: Player, section: Section) {
        navigation.visit(player) { openContainerPreviewAppearance(player, section) }
        val preferences = legacy.containerPreviewPreferences(player)
        val current = legacy.containerPreviewSettings(player)
        showDialog(player, presentation.compactScreen(
            id = "help.settings.container-preview.appearance",
            title = text("settings-container-preview-appearance-title"),
            body = listOf(panel(text("settings-container-preview-appearance-body"))),
            numberInputs = listOf(
                previewInput("icon_scale", "settings-container-preview-icon-scale-label", 0.2f, 0.7f, current.iconScale, 0.025f),
                previewInput("depth_scale", "settings-container-preview-depth-scale-label", 0.05f, 1.0f, current.depthScale, 0.05f),
                previewInput("block_pitch", "settings-container-preview-block-pitch-label", 0f, 45f, current.blockPitch, 1f),
                previewInput("block_yaw", "settings-container-preview-block-yaw-label", 0f, 60f, current.blockYaw, 1f),
                previewInput("count_scale", "settings-container-preview-count-scale-label", 0.06f, 0.25f, current.countScale, 0.01f),
                previewInput("count_offset_y", "settings-container-preview-count-offset-y-label", -0.4f, 0.1f, current.countOffsetY, 0.01f),
                previewInput("brightness", "settings-container-preview-brightness-label", 0f, 15f, current.brightness.toFloat(), 1f),
                previewInput("background_opacity", "settings-container-preview-background-opacity-label", 0f, 100f, current.backgroundOpacity.toFloat(), 5f),
            ),
            buttons = listOf(
                contextButton("container_preview_appearance_apply", text("settings-container-preview-apply")) { context ->
                    saveContainerPreview(player, containerAppearancePreferences(preferences, current, context)) {
                        openContainerPreviewAppearance(player, section)
                    }
                },
                contextButton(
                    "container_preview_show_counts",
                    text("settings-container-preview-show-counts-label", "state" to booleanState(current.showCounts)),
                    text("settings-container-preview-show-counts-tooltip"),
                ) { context ->
                    saveContainerPreview(
                        player,
                        containerAppearancePreferences(preferences, current, context).copy(showCounts = !current.showCounts),
                    ) {
                        openContainerPreviewAppearance(player, section)
                    }
                },
                contextButton(
                    "container_preview_item_transform",
                    text("settings-container-preview-item-transform-label", "state" to containerTransformState(current.itemTransform)),
                    text("settings-container-preview-item-transform-tooltip"),
                ) { context ->
                    val next = when (current.itemTransform) {
                        ItemDisplay.ItemDisplayTransform.GUI -> ItemDisplay.ItemDisplayTransform.FIXED
                        ItemDisplay.ItemDisplayTransform.FIXED -> ItemDisplay.ItemDisplayTransform.NONE
                        else -> ItemDisplay.ItemDisplayTransform.GUI
                    }
                    saveContainerPreview(player, containerAppearancePreferences(preferences, current, context).copy(itemTransform = next)) {
                        openContainerPreviewAppearance(player, section)
                    }
                },
                button("container_preview_appearance_reset", text("settings-container-preview-reset-page"),
                    text("settings-container-preview-reset-page-tooltip")) {
                    saveContainerPreview(player, preferences.copy(
                        iconScale = null, depthScale = null, blockPitch = null, blockYaw = null,
                        showCounts = null, countScale = null, countOffsetY = null,
                        brightness = null, backgroundOpacity = null, itemTransform = null,
                    )) { openContainerPreviewAppearance(player, section) }
                },
            ),
            exitButton = button("back", text("settings-interface-back-label")) { openContainerPreview(player, section) },
        ))
    }

    private fun containerAppearancePreferences(
        preferences: ChestPreviewPreferences,
        current: ChestPreviewSettings,
        context: PaperDialogClickContext,
    ) = preferences.copy(
        iconScale = previewNumber(context, "icon_scale", current.iconScale, 0.2f, 0.7f),
        depthScale = previewNumber(context, "depth_scale", current.depthScale, 0.05f, 1.0f),
        blockPitch = previewNumber(context, "block_pitch", current.blockPitch, 0f, 45f),
        blockYaw = previewNumber(context, "block_yaw", current.blockYaw, 0f, 60f),
        countScale = previewNumber(context, "count_scale", current.countScale, 0.06f, 0.25f),
        countOffsetY = previewNumber(context, "count_offset_y", current.countOffsetY, -0.4f, 0.1f),
        brightness = previewNumber(context, "brightness", current.brightness.toFloat(), 0f, 15f).toInt(),
        backgroundOpacity = previewNumber(context, "background_opacity", current.backgroundOpacity.toFloat(), 0f, 100f).toInt(),
    )

    private fun previewInput(
        id: String,
        labelKey: String,
        minimum: Float,
        maximum: Float,
        value: Float,
        step: Float,
    ) = PaperDialogNumberRangeInput(
        previewInputId(id), text(labelKey), minimum, maximum, value, step, width = GRID_WIDTH,
    )

    private fun previewInputId(id: String) = PaperDialogInputId.of("cp_$id")

    private fun previewNumber(
        context: PaperDialogClickContext,
        id: String,
        fallback: Float,
        minimum: Float,
        maximum: Float,
    ): Float = context.number(previewInputId(id))?.takeIf { it.isFinite() }?.coerceIn(minimum, maximum) ?: fallback

    private fun containerTransformState(transform: ItemDisplay.ItemDisplayTransform): Component =
        text(when (transform) {
            ItemDisplay.ItemDisplayTransform.GUI -> "settings-container-preview-transform-gui"
            ItemDisplay.ItemDisplayTransform.FIXED -> "settings-container-preview-transform-fixed"
            else -> "settings-container-preview-transform-none"
        })

    private fun saveContainerPreview(
        player: Player,
        preferences: ChestPreviewPreferences,
        refresh: () -> Unit,
    ) {
        val token = navigation.visit(player, refresh)
        legacy.saveContainerPreviewPreferences(player, preferences).whenCompleteSync(tasks) { accepted, failure ->
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            if (failure != null || accepted != true) player.sendMessage(text("action-failed"))
            refresh()
        }
    }

    private fun saveItemInfoLayout(
        player: Player,
        scale: Float,
        vertical: Double,
        horizontal: Double,
        refresh: () -> Unit,
    ) {
        val token = navigation.visit(player, refresh)
        legacy.saveItemInfoHologram(player, scale, vertical, horizontal).whenCompleteSync(tasks) { accepted, failure ->
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            if (failure != null || accepted != true) player.sendMessage(text("action-failed"))
            refresh()
        }
    }

    private fun openFlight(player: Player) {
        navigation.visit(player) { openFlight(player) }
        val snapshot = legacy.flightSnapshot(player)
        val entry = legacy.entries(player).first { it.id == "flight" }
        val valid = snapshot?.takeIf { it.charge.isFinite() && it.maximum > 0 && it.charge >= 0 }
        val data = if (valid == null) panel(text("settings-flight-unavailable")) else {
            val ratio = (valid.charge / valid.maximum).coerceIn(0.0, 1.0)
            val filled = (ratio * 16).toInt()
            val numbers = NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU"))
            presentation.compactFacts(
                facts = listOf(
                    text("table-flight-charge-label") to text("table-slots-value",
                        "used" to Component.text(numbers.format(valid.charge.toLong())),
                        "maximum" to Component.text(numbers.format(valid.maximum))),
                    text("table-flight-level-label") to text("table-flight-level-value",
                        "percent" to Component.text((ratio * 100).toInt()),
                        "filled" to Component.text("■".repeat(filled)), "empty" to Component.text("□".repeat(16 - filled))),
                    text("table-flight-state-label") to booleanState(valid.enabled),
                ),
                width = PANEL_WIDTH, skin = DialogTables.PanelSkin.NAVY,
            )
        }
        showDialog(player, presentation.compactScreen(
            id = "help.settings.flight", title = text("settings-flight-title"),
            body = listOf(PaperDialogBody(text("settings-flight-breadcrumb"), PANEL_WIDTH), data,
                panel(text("settings-flight-how"))),
            buttons = listOf(
                button("legacy_flight_toggle", text(when (valid?.enabled) {
                    true -> "settings-flight-disable-label"
                    false -> "settings-flight-enable-label"
                    null -> "settings-flight-unavailable-label"
                }), text("legacy-action-flight-toggle-tooltip")) {
                    if (valid != null) apply(player, if (valid.enabled) "flight-disable" else "flight-enable") { openFlight(player) }
                },
                button("legacy_flight_recharge", text("legacy-action-flight-recharge"), text("legacy-action-flight-recharge-tooltip")) {
                    executeInventory(player, HelpCenterLegacySettings.PlayerCommand.FLIGHT_RECHARGE.value)
                },
                button("flight_auto", text("settings-flight-auto-label", "state" to state(entry)), text("legacy-settings-flight-tooltip")) {
                    openOptions(player, "flight", listOf("flight-exp", "flight-money", "flight-off"), Section.WORLD)
                },
            ), exitButton = button("back", text("settings-world-back-label")) { openSection(player, Section.WORLD) },
        ))
    }

    private fun apply(player: Player, id: String, onRejected: (() -> Unit)? = null, refresh: () -> Unit) =
        update(player, { legacy.execute(player, id) }, onRejected, refresh)

    private fun update(player: Player, save: () -> CompletableFuture<Boolean>, onRejected: (() -> Unit)? = null, refresh: () -> Unit) {
        val token = navigation.visit(player, refresh)
        save().whenCompleteSync(tasks) { accepted, failure ->
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            if (failure != null || accepted != true) {
                if (onRejected == null) player.sendMessage(text("action-failed")) else onRejected()
            }
            refresh()
        }
    }

    private fun toggleTablistSection(player: Player, part: TablistSection, section: Section) {
        val enabled = legacy.tablistSectionEnabled(player, part)
        val capacity = legacy.tablistCapacity(player, adding = if (enabled) null else part)
        if (!enabled && capacity != null && !capacity.fits) {
            sendTablistCapacityRejection(player, capacity)
            openTablist(player, section)
            return
        }
        apply(
            player,
            "tablist-section-${part.id}",
            onRejected = {
                val stillEnabled = legacy.tablistSectionEnabled(player, part)
                val currentCapacity = legacy.tablistCapacity(player, adding = if (stillEnabled) null else part)
                if (!stillEnabled && currentCapacity != null && !currentCapacity.fits) {
                    sendTablistCapacityRejection(player, currentCapacity)
                } else {
                    player.sendMessage(text("action-failed"))
                }
            },
        ) { openTablist(player, section) }
    }

    private fun sendTablistCapacityRejection(player: Player, capacity: TablistCapacity) {
        player.sendMessage(text(
            "settings-tablist-capacity-rejected",
            "used" to Component.text(capacity.usedRows),
            "maximum" to Component.text(capacity.maximumRows),
        ))
    }

    private fun panel(vararg lines: Component?) = presentation.panel(
        Component.join(JoinConfiguration.newlines(), lines.filterNotNull()), PANEL_WIDTH,
    )

    // Let the selected-state template color the entire caption, including labels that normally own an accent.
    private fun selectedOption(name: Component) =
        text("settings-selected-option", "label" to Component.text(plain.serialize(name)))

    private fun state(entry: HelpCenterLegacySettingEntry): Component = when {
        entry.id in setOf("shortcut", "escape") -> text("${entry.id}-state-${entry.state}")
        entry.id == "staff-hud" -> text("settings-staff-hud-mode-${entry.state}")
        entry.state?.toIntOrNull() != null && entry.id in setOf("scoreboard", "tablist") -> text("legacy-settings-${entry.id}-mode-${entry.state}")
        else -> text("legacy-state-${entry.state ?: "unknown"}")
    }
    private fun booleanState(enabled: Boolean?): Component = text(when (enabled) {
        true -> "legacy-state-on"
        false -> "legacy-state-off"
        null -> "legacy-state-unknown"
    })
    private fun button(id: String, label: Component, tooltip: Component = Component.empty(), action: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id.replace('-', '_')), label, tooltip, onClick = { action() })
    private fun contextButton(id: String, label: Component, tooltip: Component = Component.empty(), action: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id.replace('-', '_')), label, tooltip, onClick = action)
    private fun text(key: String, vararg values: Pair<String, Component>): Component = miniMessage.deserialize(
        settings.text(key), *values.map { (key, value) -> Placeholder.component(key, value) }.toTypedArray(),
    ).decoration(TextDecoration.ITALIC, false)

    override fun close() { active = false; tasks.close(); graves.close() }
}

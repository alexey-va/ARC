package ru.arc.gui

import org.bukkit.entity.Player
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.hooks.HookRegistry

enum class MenuShortcutAction(val id: String, val page: HelpCenterPage? = null) {
    MAIN("main", HelpCenterPage.ROOT),
    MOUNT("mount"),
    BACKPACK("backpack"),
    TRAVEL("travel", HelpCenterPage.TRAVEL),
    PROFILE("profile", HelpCenterPage.MY),
    PLAYERS("players", HelpCenterPage.PLAYERS),
    REQUESTS("requests", HelpCenterPage.REQUESTS),
    ACTIVITIES("activities", HelpCenterPage.ACTIVITIES),
    SEARCH("search", HelpCenterPage.COMMANDS),
    GUIDE("guide", HelpCenterPage.FEATURES),
    SETTINGS("settings", HelpCenterPage.SETTINGS),
    DISABLED("disabled");

    companion object {
        const val META_KEY = "arc-shift-f-action"
        fun from(value: String?, fallback: MenuShortcutAction = MAIN) = entries.firstOrNull { it.id == value } ?: fallback
        fun selected(player: Player) = MenuShortcutGesture.SNEAK_SWAP.selected(player)
    }
}

/** Slots describe changes of selection, whether caused by a hotbar key or the scroll wheel. */
enum class MenuShortcutGesture(val id: String, val slot: Int? = null) {
    SNEAK_SWAP("sneak-swap"),
    JUMP_SWAP("jump-swap"),
    SPRINT_SWAP("sprint-swap"),
    SNEAK_SLOT_1("slot-1", 0), SNEAK_SLOT_2("slot-2", 1), SNEAK_SLOT_3("slot-3", 2),
    SNEAK_SLOT_4("slot-4", 3), SNEAK_SLOT_5("slot-5", 4), SNEAK_SLOT_6("slot-6", 5),
    SNEAK_SLOT_7("slot-7", 6), SNEAK_SLOT_8("slot-8", 7), SNEAK_SLOT_9("slot-9", 8);

    val metaKey: String
        get() = if (this == SNEAK_SWAP) MenuShortcutAction.META_KEY else "arc-hotkey-$id"

    fun action(value: String?): MenuShortcutAction =
        MenuShortcutAction.from(value, if (this == SNEAK_SWAP) MenuShortcutAction.MAIN else MenuShortcutAction.DISABLED)

    fun selected(player: Player) = action(HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, metaKey))

    companion object {
        const val ENABLED_META_KEY = "arc-hotkeys-enabled"
        fun enabled(value: String?): Boolean = !value.equals("false", ignoreCase = true)
        private val bySlot = entries.filter { it.slot != null }.associateBy { it.slot!! }
        fun forSlot(slot: Int): MenuShortcutGesture? = bySlot[slot]
    }
}

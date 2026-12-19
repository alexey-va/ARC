package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player
import ru.arc.hooks.cmi.IGNORE_ALL
import ru.arc.hooks.cmi.IgnoreOptions
import ru.arc.hooks.cmi.IgnoreSettings
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.UUID

/** Targets come from the network roster or the viewer's saved rules. Search text is only a filter. */
internal class HelpCenterIgnoreSettings(
    private val settings: HelpCenterSettings,
    private val gateway: HelpCenterGateway,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val provider: () -> IgnoreSettings?,
) {
    private val presentation = HelpCenterPresentation(settings)
    private val input = PaperDialogInputId.of("ignore_search")
    private val mini = MiniMessage.miniMessage()

    private fun access(viewer: Player) = provider()?.takeIf { viewer.isOnline && it.available(viewer) }
    fun available(viewer: Player): Boolean = access(viewer) != null

    fun listButton(viewer: Player, back: () -> Unit): PaperDialogButton? =
        access(viewer)?.let { button("settings_ignore", text("ignore-label"), text("ignore-tooltip")) { open(viewer, back) }.copy(width = 230) }

    fun playerButton(viewer: Player, target: HelpCenterPlayer, back: () -> Unit): PaperDialogButton? {
        if (target.id == viewer.uniqueId || target.id == IGNORE_ALL || access(viewer) == null) return null
        return button("player_ignore", text("ignore-label"), text("ignore-tooltip")) { open(viewer, back, target) }
    }

    private fun open(
        viewer: Player,
        back: () -> Unit,
        target: HelpCenterPlayer? = null,
        query: String = "",
        page: Int = 0,
        failed: Boolean = false,
    ) {
        if (target?.id == viewer.uniqueId || target?.id == IGNORE_ALL) return back()
        val service = access(viewer) ?: return back()
        val configured = service.configured(viewer)
        val all = IGNORE_ALL in configured
        fun refresh(error: Boolean = false) = open(viewer, back, target, query, page, error)
        navigation.visit(viewer) { refresh() }
        val exit = button("back", text("settings-back-label"), action = back)
        if (!all && target == null) {
            showList(viewer, configured, query, page, back, exit)
            return
        }

        fun update(id: UUID, change: (IgnoreOptions) -> IgnoreOptions) {
            val live = access(viewer) ?: return back()
            // A command or another server may have changed the rule while this screen was open.
            if (all != (IGNORE_ALL in live.configured(viewer))) return refresh()
            val current = live.options(viewer, id)
            val next = change(current)
            if (!all && current == next) return refresh()
            if (!live.update(viewer, id, next)) return refresh(true)
            // Removing the last rule also removes an offline player from the editable roster.
            if (!all && next == IgnoreOptions.NONE && gateway.onlinePlayers().none { it.id == id }) return back()
            refresh()
        }

        val buttons = if (all) {
            listOf(button("ignore_unblock_all", text("ignore-unblock-all")) {
                update(IGNORE_ALL) { IgnoreOptions.NONE }
            })
        } else {
            val id = requireNotNull(target).id
            val current = service.options(viewer, id)
            fun toggle(key: String, hidden: Boolean, change: (IgnoreOptions) -> IgnoreOptions): PaperDialogButton {
                val label = text(if (hidden) "ignore-on" else "ignore-off", "label" to settings.text("ignore-$key"))
                return button("ignore_$key", label) { update(id, change) }
            }
            buildList {
                add(toggle("chat", current.chat) { it.copy(chat = !current.chat) })
                add(toggle("tab", current.tab) { it.copy(tab = !current.tab) })
                add(toggle("world", current.world) { it.copy(world = !current.world) })
                if (current != IgnoreOptions.FULL) add(button("ignore_hide_all", text("ignore-hide-all")) {
                    update(id) { IgnoreOptions.FULL }
                })
                if (current != IgnoreOptions.NONE) add(button("ignore_reset", text("ignore-reset")) {
                    update(id) { IgnoreOptions.NONE }
                })
            }
        }
        show(viewer, PaperDialogScreen(
            id = if (target == null) "help.settings.ignore" else "help.settings.ignore.player",
            title = if (all) text("ignore-all-title") else text("ignore-player-title", "player" to requireNotNull(target).name),
            body = buildList {
                add(presentation.panel(text(if (all) "ignore-all-body" else "ignore-player-body"), 352))
                if (failed) add(PaperDialogBody(text("ignore-failed"), 352))
            },
            buttons = buttons, exitButton = exit, columns = 1,
        ))
    }

    private fun showList(
        viewer: Player,
        configured: Map<UUID, String>,
        query: String,
        page: Int,
        back: () -> Unit,
        exit: PaperDialogButton,
    ) {
        val online = gateway.onlinePlayers().associateBy { it.id }
        val players = online.values + configured.mapNotNull { (id, name) ->
            if (id in online) null else HelpCenterPlayer(id, name)
        }
        val result = HelpCenterPlanner.playerPage(viewer.uniqueId, players, query, page, pageSize = 8, preferred = configured.keys)
        fun refresh() = open(viewer, back, query = query, page = result.page)
        val body = when {
            result.total > 0 -> text("ignore-list-body", "configured" to configured.size.toString(),
                "page" to (result.page + 1).toString(), "pages" to result.pages.toString())
            query.isNotEmpty() -> text("ignore-search-empty")
            else -> text("ignore-list-empty")
        }
        show(viewer, PaperDialogScreen(
            id = "help.settings.ignore", title = text("ignore-list-title"),
            body = listOf(presentation.panel(body, 408)),
            inputs = listOf(PaperDialogTextInput(input, text("players-input"), initial = query, maxLength = 16, width = 400)),
            buttons = buildList {
                add(PaperDialogButton(PaperDialogActionId.of("ignore_find"), text("players-search-label"), width = 200, onClick = {
                    open(viewer, back, query = it.text(input).orEmpty().trim().take(16))
                }))
                if (query.isBlank()) add(button("refresh", text("refresh-label"), action = ::refresh))
                else add(button("clear_filter", text("players-clear-label")) { open(viewer, back) })
                result.items.forEachIndexed { index, player ->
                    val label = text(if (player.id in configured) "ignore-saved-player" else "ignore-new-player", "player" to player.name)
                    add(button("ignore_player_$index", label, text(if (player.id in online) "ignore-online" else "ignore-offline")) {
                        open(viewer, ::refresh, player)
                    })
                }
                if (result.page > 0) add(button("previous", text("page-previous-label")) {
                    open(viewer, back, query = query, page = result.page - 1)
                })
                if (result.page + 1 < result.pages) add(button("next", text("page-next-label")) {
                    open(viewer, back, query = query, page = result.page + 1)
                })
            }, exitButton = exit, columns = 2,
        ))
    }

    private fun button(id: String, label: Component, tooltip: Component = Component.empty(), action: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, tooltip, width = 200, onClick = { action() })

    private fun text(key: String, vararg values: Pair<String, String>): Component = mini.deserialize(
        settings.text(key), *values.map { (name, value) -> Placeholder.unparsed(name, value) }.toTypedArray(),
    ).decoration(TextDecoration.ITALIC, false)
}

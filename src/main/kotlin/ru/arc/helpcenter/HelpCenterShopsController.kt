package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.entity.Player
import ru.arc.board.guis.BoardIcon
import ru.arc.board.guis.finishBoardRow
import ru.arc.board.guis.withBoardHeading
import ru.arc.gui.DialogVillageFiller
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import ru.arc.util.Logging

/** Search is local to the visible shops. The existing warp card owns confirmation and travel. */
internal class HelpCenterShopsController(
    private val settings: HelpCenterSettings,
    private val gateway: HelpCenterGateway,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val destinationWorld: (String) -> String,
    private val warpButtonName: (String, Int) -> String,
    private val openWarp: (Player, HelpCenterWarp, (PaperDialogClickContext?) -> Unit) -> Unit,
) {
    private val presentation = HelpCenterPresentation(settings)
    private val theme = if (settings.decorationFont == "arc:dialog_ui") DialogDecoration.library() else null
    private val miniMessage = MiniMessage.miniMessage()

    fun open(player: Player, context: PaperDialogClickContext?, returnTo: (() -> Unit)?) =
        browse(player, returnTo, "", 0, context)

    private fun browse(
        player: Player,
        returnTo: (() -> Unit)?,
        query: String,
        requestedPage: Int,
        context: PaperDialogClickContext?,
    ) {
        val shops = try {
            gateway.loadShopWarps(player)
        } catch (failure: Exception) {
            Logging.error("Could not load the PlayerWarps shops category", failure)
            null
        }
        val matches = if (query.isEmpty()) shops.orEmpty() else shops.orEmpty().filter {
            it.name.contains(query, ignoreCase = true) || it.owner.contains(query, ignoreCase = true)
        }
        val pages = maxOf(1, (matches.size + PAGE_SIZE - 1) / PAGE_SIZE)
        // A failed read has no page count. Clamp only when a fresh snapshot is available.
        val page = if (shops == null) requestedPage else requestedPage.coerceIn(0, pages - 1)
        val message = when {
            shops == null -> "shops-error"
            shops.isEmpty() -> "shops-empty"
            matches.isEmpty() -> "shops-no-results"
            else -> "shops-hint"
        }
        fun input(click: PaperDialogClickContext) = click.text(SEARCH)?.trim()?.take(MAX_QUERY) ?: query
        // Core calls this visit's reopener on Back. Include text typed just before opening a card.
        var savedQuery = query
        fun reopen(click: PaperDialogClickContext?) =
            browse(player, returnTo, savedQuery, if (savedQuery == query) page else 0, click)
        navigation.visit(player) { reopen(null) }
        val buttons = buildList {
            if (shops.isNullOrEmpty()) {
                add(action("retry", text("warps-retry-label"), REFRESH, click = ::reopen))
                return@buildList
            }
            add(action("search_submit", text("search-label"), BoardIcon.FIND.point) {
                browse(player, returnTo, input(it), 0, it)
            })
            if (query.isNotEmpty()) {
                add(action("clear", text("players-clear-label"), REFRESH) { browse(player, returnTo, "", 0, it) })
            } else {
                add(action("retry", text("warps-retry-label"), REFRESH, click = ::reopen))
            }
            val nameWidth = if (theme == null) COLUMN else COLUMN - DialogDecoration.BUTTON_TEXT_X
            matches.drop(page * PAGE_SIZE).take(PAGE_SIZE).forEachIndexed { index, warp ->
                val name = warpButtonName(warp.name, nameWidth)
                val details = text("warp-tooltip", "owner" to warp.owner, "world" to destinationWorld(warp.world))
                val tooltip = if (name == warp.name) details
                    else text("warp-title", "warp" to warp.name).appendNewline().append(details)
                add(action("shop_$index", text("warp-label", "warp" to name), BoardIcon.MARKET.point, tooltip) {
                    savedQuery = input(it)
                    openWarp(player, warp, ::reopen)
                    it.reportOutcome("succeeded", null, "warp:${warp.id}")
                })
            }
            finishBoardRow(theme, "shops")
            if (pages > 1) {
                fun turn(direction: String, target: Int, icon: Int) =
                    if (target !in 0 until pages) DialogVillageFiller.compact(theme, "fill_$direction")
                    else action("shops_$direction", text("warps-page-$direction-label"), icon) {
                        val value = input(it)
                        browse(player, returnTo, value, if (value == query) target else 0, it)
                    }
                add(turn("previous", page - 1, 0xF9063))
                add(turn("next", page + 1, 0xF9064))
            }
        }
        val inputs = if (shops.isNullOrEmpty()) emptyList() else {
            val label = text("shops-input")
            val summary = if (pages == 1) label else label.append(Component.text(" · ")).append(
                text("warps-page", "page" to (page + 1).toString(), "pages" to pages.toString()),
            )
            listOf(PaperDialogTextInput(SEARCH, summary, initial = query, maxLength = MAX_QUERY, width = GRID))
        }
        show(player, PaperDialogScreen(
            id = "help.trade.shops",
            title = text("shops-title"),
            body = listOf(presentation.panel(text(message), GRID, DialogTables.PanelSkin.ORNATE)),
            inputs = inputs,
            buttons = buttons,
            columns = if (shops.isNullOrEmpty()) 1 else 2,
            exitButton = returnTo?.let { parent ->
                PaperDialogButton(PaperDialogActionId.of("back"), text("back-label"), width = 200) { parent() }
            },
        ).withBoardHeading(theme))
        if (shops == null) context?.reportOutcome("failed", "catalog_load_failed", "help.trade.shops")
        else context?.reportOutcome("succeeded", null, "help.trade.shops")
    }

    private fun action(
        id: String,
        label: Component,
        icon: Int,
        tooltip: Component = Component.empty(),
        click: (PaperDialogClickContext) -> Unit,
    ) = PaperDialogButton(
        PaperDialogActionId.of(id), theme?.iconButtonLabel(label, COLUMN, icon) ?: label,
        tooltip, width = COLUMN, onClick = click,
    )

    private fun text(key: String, vararg placeholders: Pair<String, String>): Component = miniMessage.deserialize(
        settings.text(key),
        TagResolver.resolver(placeholders.map { (name, value) -> Placeholder.unparsed(name, value) }),
    ).decoration(TextDecoration.ITALIC, false)

    private companion object {
        val SEARCH = PaperDialogInputId.of("shop_search")
        const val MAX_QUERY = 48
        const val COLUMN = DialogVillageFiller.COMPACT
        const val GRID = COLUMN * 2 + 2
        // Summary, field, two action rows and two result rows fit the 320×240 client.
        const val PAGE_SIZE = 4
        const val REFRESH = 0xF9072
    }
}

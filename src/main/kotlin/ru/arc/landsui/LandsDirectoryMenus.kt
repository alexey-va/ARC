package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Land
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.FieldIcon
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.UUID

/** Public facts only. No management context, balances, coordinates or member identities. */
data class LandsDirectoryEntry(
    val id: String,
    val name: String,
    val ownerId: UUID,
    val chunks: Int,
    val members: Int,
    val score: Double = directoryScore(chunks),
    val panorama: Int = 0,
    val motto: String? = null,
)

private const val LIST_PERMISSION = "lands.command.list"

internal fun landsDirectoryEntries(
    integration: LandsIntegration,
    player: Player,
    score: (Land) -> Double = { directoryScore(it.chunksAmount) },
    mottos: LandsMottos? = null,
): List<LandsDirectoryEntry> {
    if (!player.hasPermission(LIST_PERMISSION)) return emptyList()
    return publicDirectoryLands(integration)
        .map {
            val id = it.ulid.toString()
            LandsDirectoryEntry(id, it.name, it.ownerUID, it.chunksAmount, it.playersAmount, score(it),
                panoramaStage(it.level), mottos?.get(id))
        }
        .toList()
}

internal class LandsDirectoryMenus(
    private val settings: LandsUiSettings,
    private val gateway: LandsUiGateway,
    private val openRoot: (Player) -> Unit,
) {
    private data class View(val top: Boolean, val query: String = "", val page: Int = 0, val draft: String = query)

    fun available(player: Player) = player.hasPermission(LIST_PERMISSION)

    fun open(player: Player, top: Boolean) = browse(player, View(top))

    private fun browse(player: Player, request: View, notice: Component? = null) {
        if (!available(player)) return denied(player)
        val entries = gateway.publicLands(player)
        val results = if (request.top) entries.sortedWith(byChunks) else {
            val query = request.query
            val owner = if (query.isBlank()) null else gateway.directoryOwner(query, entries.mapTo(linkedSetOf()) { it.ownerId })
            val order = compareByDescending<LandsDirectoryEntry> { it.name.equals(query, ignoreCase = true) }
                .thenByDescending { it.ownerId == owner }
                .thenByDescending { it.score }
                .then(byChunks)
            entries.filter { it.ownerId == owner || it.name.contains(query, ignoreCase = true) }.sortedWith(order)
        }
        // The text input and search controls occupy two extra rows in the directory.
        val limit = if (request.top) 12 else 8
        val pages = ((results.size + limit - 1) / limit).coerceAtLeast(1)
        val page = request.page.coerceIn(0, pages - 1)
        val offset = page * limit
        var view = request.copy(page = page)

        // Core restores this visit with fresh data. Retain even unsubmitted edits separately
        // from the query whose results are being paged.
        fun action(id: String, label: Component, tip: Component = Component.empty(), click: (View) -> Unit) =
            PaperDialogButton(PaperDialogActionId.of(id), label, tip, WIDTH) { context ->
                if (!request.top) context.text(SEARCH)?.let { view = view.copy(draft = it.take(MAX_QUERY)) }
                click(view)
            }

        val summary = when {
            results.isEmpty() -> if (request.query.isBlank()) "directory-empty" else "directory-no-results"
            request.query.isNotBlank() -> "directory-found"
            else -> "directory-summary"
        }
        val heading = text(summary, "count" to results.size.toString(), "page" to (page + 1).toString(),
            "pages" to pages.toString(), "query" to request.query)
        val body = if (request.top || results.size < 2) heading else heading.appendNewline().append(text("directory-order"))
        val screen = PaperDialogScreen(
            id = if (request.top) "lands.directory-top" else "lands.directory",
            title = if (request.top) title(FieldIcon.RANK, text("directory-top-title"))
                else title(FieldIcon.LANDS, text("directory-title")),
            body = listOfNotNull(notice?.let { PaperDialogBody(it) }, PaperDialogBody(body, width = 440)),
            inputs = if (request.top) emptyList() else listOf(PaperDialogTextInput(
                SEARCH, text("directory-input"), initial = request.draft, maxLength = MAX_QUERY,
            )),
            buttons = buildList {
                if (!request.top) {
                    add(action("search", text("search-submit")) { browse(player, View(false, it.draft.trim())) })
                    if (request.query.isNotEmpty()) {
                        add(action("clear", text("directory-clear")) { open(player, top = false) })
                    } else {
                        add(action("top", text("directory-top-switch")) { open(player, top = true) })
                    }
                }
                results.subList(offset, minOf(offset + limit, results.size)).forEachIndexed { index, land ->
                    val rank = if (request.top) offset + index + 1 else null
                    val unit = settings.text(when {
                        land.chunks % 100 in 11..14 -> "home-chunks-many"
                        land.chunks % 10 == 1 -> "home-chunks-one"
                        land.chunks % 10 in 2..4 -> "home-chunks-few"
                        else -> "home-chunks-many"
                    })
                    val size = arrayOf("chunks" to land.chunks.toString(), "unit" to unit)
                    val tip = text("directory-tip", *size, "land" to land.name, "members" to land.members.toString())
                    val label = row(land, rank, text("directory-size", *size))
                    add(action("result_$index", label, tip) { details(player, land.id, it) })
                }
            },
            exitButton = back { openRoot(player) }, columns = 2,
        )
        val previous = if (page == 0) null else action("previous", text("previous-page")) {
            browse(player, it.copy(page = page - 1))
        }
        val next = if (page + 1 == pages) null else action("next", text("next-page")) {
            browse(player, it.copy(page = page + 1))
        }
        ArcMenus.openDialog(player, PaperDialogNavigation.bottom(screen, previous, next), reopen = { browse(player, view) })
    }

    private fun details(player: Player, id: String, view: View) {
        if (!available(player)) return denied(player)
        val entries = gateway.publicLands(player)
        val land = entries.firstOrNull { it.id == id } ?: return browse(player, view, text("land-gone"))
        val rank = 1 + entries.count { byChunks.compare(it, land) < 0 }
        val owner = gateway.playerName(land.ownerId) ?: settings.text("owner-unknown")
        val facts = listOf(
            text("table-owner-label") to value(owner),
            text("table-members-label") to value(land.members.toString()),
            text("directory-chunks") to value(land.chunks.toString()),
            text("directory-rank") to text("directory-rank-value",
                "rank" to rank.toString(), "count" to entries.size.toString()),
        )
        val panel = DialogTables.factsBody(facts, DialogTables.FactsLayout.ROWS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.EVERGREEN, 240, 1, true))
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = "lands.directory-details", title = title(FieldIcon.LANDS, text("directory-detail-title", "land" to land.name)),
            body = listOf(settlementCard(panel, land.panorama, land.motto, large = true,
                decorated = ArcMenus.dialogDecoration != null)),
            buttons = emptyList(), exitButton = back { browse(player, view) },
        ), reopen = { details(player, id, view) })
    }

    private fun row(land: LandsDirectoryEntry, rank: Int?, size: Component): Component {
        val place = rank?.let { text("directory-place", "rank" to it.toString()) }
        val name = value(land.name)
        val arrow = Component.text("›", NamedTextColor.WHITE)
        val prefix = place?.appendSpace() ?: Component.empty()
        fun plain() = prefix.append(name).append(Component.text(" · ")).append(size).appendSpace().append(arrow)
        val theme = ArcMenus.dialogDecoration ?: return plain()
        val placeWidth = place?.let { DialogTextLayout.naturalWidth(it) ?: return plain() } ?: 0
        val nameX = if (place == null) 10 else maxOf(34, 16 + placeWidth)
        val nameWidth = DialogTextLayout.naturalWidth(name) ?: return plain()
        val sizeWidth = DialogTextLayout.naturalWidth(size) ?: return plain()
        // Drop the unit before shortening a long name. The tooltip keeps both in full.
        val count = if (nameX + nameWidth + 6 + sizeWidth <= WIDTH - 28) size
            else Component.text(land.chunks.toString()).color(size.color())
        val countWidth = DialogTextLayout.naturalWidth(count) ?: return plain()
        val countX = WIDTH - 28 - countWidth
        var caption = name
        var length = nameWidth
        var end = land.name.length
        while (nameX + length + 6 > countX && end > 0) {
            end = land.name.offsetByCodePoints(end, -1)
            caption = Component.text(land.name.take(end) + "…", NamedTextColor.WHITE)
            length = DialogTextLayout.naturalWidth(caption) ?: return plain()
        }
        if (nameX + length + 6 > countX) return plain()
        return theme.buttonLabel(WIDTH) {
            if (place != null) at(9, place, placeWidth)
            at(nameX, caption, length)
            at(countX, count, countWidth)
            at(WIDTH - 17, arrow, 4)
        }
    }

    private fun denied(player: Player) {
        player.sendMessage(text("directory-denied"))
        openRoot(player)
    }

    private fun title(icon: FieldIcon, label: Component) =
        if (ArcMenus.dialogDecoration == null) label else DialogDecoration.fieldLabel(icon, label)

    private fun back(action: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of("back"), text("back-label"), width = 200) { action() }

    private fun value(value: String) = text("inspect-value", "value" to value)

    private fun text(key: String, vararg values: Pair<String, String>): Component = MiniMessage.miniMessage()
        .deserialize(settings.text(key), *values.map { (name, value) -> Placeholder.component(name, Component.text(value)) }.toTypedArray())
        .decoration(TextDecoration.ITALIC, false)

    companion object {
        private const val WIDTH = 224
        private const val MAX_QUERY = 32
        private val SEARCH = PaperDialogInputId.of("query")
        private val byName = compareBy<LandsDirectoryEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id }
        private val byChunks = compareByDescending<LandsDirectoryEntry> { it.chunks }.then(byName)
    }
}

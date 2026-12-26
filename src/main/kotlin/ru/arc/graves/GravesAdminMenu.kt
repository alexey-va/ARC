package ru.arc.graves

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

/** Both actions resolve the selected ID again in the service. This menu never offers a claim. */
internal class GravesAdminMenu(
    private val settings: GravesSettings,
    private val worldName: (String) -> Component,
    private val requestPage: (Player, Int, String?) -> Unit,
    private val openContents: (Player, UUID) -> Unit,
    private val teleport: (Player, UUID) -> Unit,
    private val showDialog: (Player, PaperDialogScreen, (() -> Unit)?, () -> Unit) -> Unit = { player, screen, reopen, onDismiss ->
        ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = onDismiss)
    },
    private val closeDialog: (Player) -> Unit = ArcMenus::closeDialog,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun loading(player: Player, onDismiss: () -> Unit = {}) {
        if (!allowed(player)) return
        showDialog(player, PaperDialogScreen(id = "graves.admin", title = settings.text("admin-title"),
            body = listOf(PaperDialogBody(settings.text("admin-loading"), width = 420)),
            buttons = emptyList(), exitButton = graveCloseButton()), null, onDismiss)
    }

    /** Null means unavailable; an empty authoritative result means no current graves. */
    fun open(player: Player, records: List<NativeGraveRecord>?, page: Int = 0, serverFilter: String? = null) {
        if (!allowed(player)) return
        val timestamp = now()
        val active = records?.filter { it.phase == NativeGravePhase.ACTIVE && !it.expired(timestamp) &&
            (serverFilter == null || it.server == serverFilter) }?.sortedByDescending { it.createdAt }
        val pages = maxOf(1, ((active?.size ?: 0) + PAGE_SIZE - 1) / PAGE_SIZE)
        val currentPage = page.coerceIn(0, pages - 1)
        val body = settings.text(when {
            active == null -> "list-unavailable"
            active.isEmpty() -> "admin-empty"
            else -> "admin-list-body"
        }, "count" to (active?.size ?: 0).toString(), "page" to (currentPage + 1).toString(), "pages" to pages.toString())
        val buttons = buildList {
            active.orEmpty().drop(currentPage * PAGE_SIZE).take(PAGE_SIZE).forEachIndexed { index, record ->
                add(PaperDialogButton(PaperDialogActionId.of("admin_grave_$index"), settings.text("admin-entry-label",
                    "owner" to record.ownerName, "world" to plain(worldName(record.world))),
                    tooltip = settings.text("admin-list-tooltip", "x" to record.x.toString(), "y" to record.y.toString(),
                        "z" to record.z.toString(), "expiry" to plain(graveExpiryText(settings, record.expiresAt, timestamp))),
                    width = 300, onClick = {
                        if (available(player, record, currentPage, serverFilter)) openDetail(player, record, currentPage, serverFilter)
                    }))
            }
            if (currentPage > 0) add(pageButton(player, "previous_page", "previous", currentPage - 1, serverFilter))
            if (currentPage < pages - 1) add(pageButton(player, "next_page", "next", currentPage + 1, serverFilter))
        }
        showDialog(player, PaperDialogScreen(id = "graves.admin", title = settings.text("admin-title"),
            body = listOf(PaperDialogBody(body, width = 420)), buttons = buttons, columns = 2,
            exitButton = graveCloseButton()), { if (allowed(player)) requestPage(player, currentPage, serverFilter) }, {})
    }

    private fun openDetail(player: Player, record: NativeGraveRecord, page: Int, server: String?) {
        val details = DialogTables.factsBody(
            listOf(
                settings.text("row-world") to worldName(record.world),
                settings.text("row-coordinates") to Component.text("${record.x}, ${record.y}, ${record.z}", NamedTextColor.WHITE),
                settings.text("row-expiry") to graveExpiryText(settings, record.expiresAt, now()),
            ), DialogTables.FactsLayout.ROWS, DialogTables.PanelSpec(DialogTables.PanelSkin.PLUM, 300, 1, true),
        )
        fun action(id: String, key: String, run: (Player, UUID) -> Unit) = PaperDialogButton(
            PaperDialogActionId.of(id), settings.text("$key-label"), settings.text("$key-tooltip"), width = 148,
            onClick = { if (available(player, record, page, server)) run(player, record.id) },
        )
        showDialog(player, PaperDialogScreen(
            id = "graves.admin.detail", title = settings.text("admin-detail-title", "owner" to record.ownerName),
            body = listOf(details), columns = 2,
            buttons = listOf(action("admin_contents", "admin-contents", openContents),
                action("admin_teleport", "admin-teleport", teleport)),
            exitButton = PaperDialogButton(PaperDialogActionId.of("back"), settings.text("admin-back-label"),
                settings.text("back-tooltip"), width = 200, onClick = {}),
        ), null, {})
    }

    private fun NativeGraveRecord.expired(timestamp: Long) = expiresAt >= 0 && expiresAt <= timestamp

    private fun available(player: Player, record: NativeGraveRecord, page: Int, server: String?): Boolean {
        if (!allowed(player)) return false
        if (!record.expired(now())) return true
        player.sendMessage(settings.text("list-stale"))
        requestPage(player, page, server)
        return false
    }

    private fun pageButton(player: Player, id: String, label: String, page: Int, server: String?) = PaperDialogButton(
        PaperDialogActionId.of(id), settings.text("$label-label"), settings.text("$label-tooltip"),
        onClick = { if (allowed(player)) requestPage(player, page, server) },
    )

    private fun allowed(player: Player): Boolean {
        if (!player.isOnline) return false
        if (player.hasPermission(GRAVES_ADMIN_PERMISSION)) return true
        closeDialog(player)
        player.sendMessage(settings.text("admin-denied"))
        return false
    }

    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
    private companion object { const val PAGE_SIZE = 6 }
}

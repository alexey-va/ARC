package ru.arc.board.guis

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import org.bukkit.entity.Player
import ru.arc.board.BoardActions
import ru.arc.board.BoardEntryData
import ru.arc.board.BoardEntryType
import ru.arc.board.BoardManager
import ru.arc.board.ContractBoardCard
import ru.arc.board.ContractBoardCards
import ru.arc.board.ContractBoardTelemetry
import ru.arc.board.agreements.AgreementDialogs
import ru.arc.gui.ArcMenus
import ru.arc.integrations.contracts.contractsService
import ru.arc.menu.MenuPageState
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

object BoardGuiFactory {
    fun open(player: Player) {
        ArcMenus.beginDialogFlow(player)
        BoardPage().show(player)
    }

    fun openMine(player: Player) {
        ArcMenus.beginDialogFlow(player)
        BoardPage(mine = true).show(player)
    }

    fun openReports(player: Player) {
        ArcMenus.beginDialogFlow(player)
        BoardPage(reports = true).show(player)
    }

    fun openCreate(player: Player) {
        ArcMenus.beginDialogFlow(player)
        BoardEditor(player, null).templates()
    }

    fun openEntry(player: Player, id: UUID) {
        ArcMenus.beginDialogFlow(player)
        BoardCard(player, id, null).show()
    }

    @JvmStatic fun openForPlayer(player: Player) = open(player)
}

internal fun BoardEntryData.needsReview(player: Player) =
    pendingReports > 0 && !isExpired() && canModerate(player)

internal data class BoardPage(
    val mine: Boolean = false,
    val type: BoardEntryType? = null,
    val index: Int = 0,
    val reports: Boolean = false,
) {
    fun show(player: Player, notice: Component? = null) {
        if (!boardAccess(player, requireAdmin = reports)) return
        if (reports) return reviewQueue(player, notice)
        val entries = BoardManager.entries()
            .filter { (!mine || it.playerUuid == player.uniqueId) && (type == null || it.type == type) }
            .sortedWith(compareByDescending<BoardEntryData> { it.timestamp }.thenBy { it.entryUuid })
        val page = MenuPageState.of(entries.size, 4, index)
        val rows = page.slice(entries)
        val here = copy(index = page.pageIndex)
        val quote = BoardActions.quote(player)
        val cards = ContractBoardCards.current()
        ContractBoardTelemetry.recordOpen(cards)
        val title = when {
            mine -> "Мои объявления"
            else -> "Объявления игроков"
        } + (type?.let { " · ${it.template.category}" } ?: "") + page.suffix()
        val messages = buildList {
            if (notice != null) add(notice)
            if (entries.isEmpty()) add(when {
                type != null -> label("В этой категории пока нет объявлений.")
                mine -> label("У вас нет активных объявлений.")
                else -> label("На доске пока нет объявлений игроков.")
            })
            if (!quote.allowed) add(quote.publicationGate())
        }
        val body = if (messages.isEmpty()) emptyList() else listOf(panel(Component.join(JoinConfiguration.newlines(), messages)))
        val buttons = buildList {
            if (quote.allowed) {
                val caption = label("Создать объявление  ", VIOLET).append(coins(quote.costMinor))
                    .append(label(" · ${duration(quote.lifetimeSeconds.toLong())} ›", VIOLET))
                add(action("create", caption, BoardIcon.ADD, tip = label("Сначала выберите шаблон. Списание только после подтверждения.")) {
                    BoardEditor(player, here).templates()
                })
            } else if (quote.costMinor > 0) {
                add(rankButton(player))
            }
            val byline = if (mine) 76 else rows.maxOfOrNull { DialogTextLayout.naturalWidth(label(it.playerName)) ?: 96 }?.coerceIn(56, 100) ?: 56
            rows.forEachIndexed { index, entry ->
                val color = entry.type.template.color
                val author = if (mine) duration(entry.tillExpire() / 1000) else entry.playerName
                val tooltip = label("\n${entry.title}\n", color).append(label("${entry.playerName} · ${duration(entry.tillExpire() / 1000)}\n"))
                add(PaperDialogButton(
                    PaperDialogActionId.of("entry_$index"), boardRow(entry.title, color, label(author), byline),
                    tooltip, WIDTH,
                ) { BoardCard(player, entry.entryUuid, here).show() })
            }
            add(action("mine", label(if (mine) "Все объявления ›" else "Мои объявления ›", VIOLET), BoardIcon.PLAYER, 186) {
                BoardPage(mine = !mine).show(player)
            })
            add(action("filter", label("Фильтр ›", WHITE), BoardIcon.FIND, 186) { here.filters(player) })
            add(action("agreements", label("Мои договоры ›", SECTION), BoardIcon.CONTRACT, 186) {
                if (boardAccess(player)) AgreementDialogs.open(player)
            })
            if (cards.isNotEmpty() || contractsService()?.isAvailable == true) {
                add(action("orders", label("Заказы NPC ›", SECTION), BoardIcon.MARKET, 186) { orders(player) })
            }
        }
        val screen = PaperDialogScreen(id = "board.list", title = heading(title), body = body, buttons = buttons)
            .paged(page) { copy(index = it).show(player) }
        ArcMenus.openDialog(player, screen, reopen = { here.show(player) })
    }

    private fun filters(player: Player) {
        if (!boardAccess(player)) return
        val choices = listOf(null) + BoardTemplate.entries
        val buttons = choices.mapTo(mutableListOf()) { option ->
            val selected = option?.type == type
            val caption = if (selected) "✔ " else "○ "
            action(
                option?.name?.lowercase() ?: "all",
                label(caption + (option?.category ?: "Все категории"), if (selected) GREEN else WHITE),
                option?.icon ?: BoardIcon.BOOK, 186,
            ) { copy(type = option?.type, index = 0).show(player) }
        }
        if (player.hasPermission("arc.board.admin")) {
            val count = BoardManager.entries().count { it.needsReview(player) }
            buttons += action("reports", label("Жалобы · $count ›", SECTION), BoardIcon.BID, 186,
                tip = label("Объявления с открытыми жалобами.")) {
                BoardPage(reports = true).show(player)
            }
        }
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = "board.filter", title = heading("Фильтр объявлений"), buttons = buttons,
        ), reopen = { filters(player) })
    }

    private fun reviewQueue(player: Player, notice: Component?) {
        val entries = BoardManager.entries().filter { it.needsReview(player) }
            .sortedWith(compareByDescending<BoardEntryData> { it.pendingReports }.thenBy { it.timestamp }.thenBy { it.entryUuid })
        val page = MenuPageState.of(entries.size, 5, index)
        val here = copy(index = page.pageIndex)
        val status = when {
            entries.isNotEmpty() -> notice
            notice == null -> label("Открытых жалоб нет.")
            else -> notice.appendNewline().append(label("Открытых жалоб нет."))
        }
        val buttons = buildList {
            page.slice(entries).forEachIndexed { row, entry ->
                val count = label("Жалобы · ${entry.pendingReports}", SECTION)
                val tip = label("\n${entry.title}\n", entry.type.template.color).append(label("${entry.playerName}\n"))
                add(PaperDialogButton(PaperDialogActionId.of("entry_$row"),
                    boardRow(entry.title, entry.type.template.color, count, 72), tip, WIDTH) {
                    BoardCard(player, entry.entryUuid, here).show()
                })
            }
            add(action("board", label("Все объявления ›", WHITE), BoardIcon.BOOK, 186) { BoardPage().show(player) })
        }
        val screen = PaperDialogScreen(
            id = "board.reports", title = heading("Жалобы на объявления" + page.suffix()),
            body = listOfNotNull(status?.let { panel(it) }), buttons = buttons,
        ).paged(page) { copy(index = it).show(player) }
        ArcMenus.openDialog(player, screen, reopen = { here.show(player) })
    }

    private fun orders(player: Player, index: Int = 0, notice: Component? = null) {
        if (!boardAccess(player)) return
        val api = contractsService()
        if (api == null || !api.isAvailable) return show(player, label("Заказы NPC временно недоступны.", RED))
        val cards = ContractBoardCards.current()
        val orders = cards.filterIsInstance<ContractBoardCard.Order>()
        if (cards.isEmpty()) return api.openList(player, "all")
        val page = MenuPageState.of(orders.size, 7, index)
        val body = buildList {
            if (notice != null) add(panel(notice))
            if (orders.isEmpty()) add(panel(label("Приём ресурсов пока не начался.")))
            else add(panel(label("Заказы с надбавкой · цена за штуку", GOLD)))
        }
        val buttons = buildList {
            page.slice(orders).forEachIndexed { i, card ->
                val view = card.view
                val tip = label("\n${view.displayName}\n", GOLD)
                    .append(label("${card.advertiser}\n", WHITE))
                    .append(label("Цена за штуку  ")).append(coins(view.payoutMinorPerUnit))
                    .append(label("  ${card.priceGrowth.replace('.', ',')}\n", GREEN))
                    .append(label("Базовая цена  ")).append(coins(view.basePayoutMinorPerUnit)).appendNewline()
                    .append(label("Осталось ${view.remainingQuantity} шт.\nСрок · ${card.endsAt}\n"))
                add(PaperDialogButton(PaperDialogActionId.of("order_$i"),
                    boardRow(view.displayName, WHITE, coins(view.payoutMinorPerUnit), 78), tip, WIDTH) {
                    val current = ContractBoardCards.current().filterIsInstance<ContractBoardCard.Order>()
                        .any { it.view.id == view.id && it.view.group == view.group && it.view.windowStartsAt == view.windowStartsAt }
                    val service = contractsService()
                    if (current && service?.isAvailable == true) {
                        ContractBoardTelemetry.recordInteraction(view.id, "open_gui")
                        service.openDetail(player, view.group, view.id)
                    } else {
                        ContractBoardTelemetry.recordInteraction(view.id, "unavailable")
                        orders(player, page.pageIndex, label("Заказ больше недоступен.", RED))
                    }
                })
            }
            if (orders.isNotEmpty()) add(action("all_orders", label("Все заказы NPC ›", SECTION), BoardIcon.MARKET, 186) {
                val service = contractsService()
                if (service?.isAvailable == true) service.openList(player, "all")
                else show(player, label("Заказы NPC временно недоступны.", RED))
            })
        }
        val screen = PaperDialogScreen(id = "board.orders", title = heading("Заказы NPC" + page.suffix()), body = body, buttons = buttons)
            .paged(page) { orders(player, it) }
        ArcMenus.openDialog(player, screen, reopen = { orders(player, page.pageIndex) })
    }
}

/** A single hit target, with room for an unabridged 16-character author or the coin amount. */
internal fun boardRow(title: String, color: Int, right: Component, rightWidth: Int): Component {
    val end = WIDTH - 24 - rightWidth
    val clipped = fitTitle(title, end - 20)
    val left = label(clipped, color)
    val arrow = label("›", WHITE)
    val decoration = ArcMenus.dialogDecoration
    val titleWidth = DialogTextLayout.naturalWidth(left)
    val actualRight = DialogTextLayout.naturalWidth(right)
    if (decoration == null || titleWidth == null || actualRight == null || actualRight > rightWidth) {
        return left.append(label(" · ")).append(right).append(label(" ›", WHITE))
    }
    return decoration.buttonLabel(WIDTH) {
        at(10, left, titleWidth)
        at(end, right, actualRight)
        at(WIDTH - 17, arrow, DialogTextLayout.naturalWidth(arrow) ?: 5)
    }
}

private fun fitTitle(title: String, maxWidth: Int): String {
    val oneLine = title.lineSequence().first().trim().ifBlank { "Объявление" }
    if ((DialogTextLayout.naturalWidth(label(oneLine)) ?: Int.MAX_VALUE) <= maxWidth) return oneLine
    var end = oneLine.offsetByCodePoints(0, minOf(oneLine.codePointCount(0, oneLine.length), 50))
    while (end > 0) {
        val shortened = oneLine.substring(0, end).trimEnd() + "…"
        if ((DialogTextLayout.naturalWidth(label(shortened)) ?: Int.MAX_VALUE) <= maxWidth) return shortened
        end = oneLine.offsetByCodePoints(end, -1)
    }
    return oneLine.substring(0, oneLine.offsetByCodePoints(0, minOf(12, oneLine.codePointCount(0, oneLine.length)))) + "…"
}

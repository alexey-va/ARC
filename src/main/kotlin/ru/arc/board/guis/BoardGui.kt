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
        val theme = ArcMenus.dialogDecoration
        val price = if (quote.allowed) coins(quote.costMinor) else null
        val compactPrice = price?.takeIf { (DialogTextLayout.naturalWidth(it) ?: Int.MAX_VALUE) <= 46 }
        val lifetime = duration(quote.lifetimeSeconds.toLong())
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
            if (price != null && compactPrice == null) add(label("Публикация  ").append(price).append(label(" на $lifetime")))
        }
        val body = if (messages.isEmpty()) emptyList() else listOf(panel(Component.join(JoinConfiguration.newlines(), messages)))
        val buttons = buildList {
            rows.forEachIndexed { index, entry ->
                val color = entry.type.template.color
                val remaining = duration(entry.tillExpire() / 1000)
                val tooltip = label("\n${entry.title}\n", color).append(label("${entry.playerName} · $remaining\n"))
                val caption = if (mine) boardRow(entry.title, color, label(remaining), GRID_WIDTH)
                    else listingCaption(entry.title, color, entry.playerName)
                add(PaperDialogButton(
                    PaperDialogActionId.of("entry_$index"), caption, tooltip, GRID_WIDTH,
                ) { BoardCard(player, entry.entryUuid, here).show() })
            }
            finishBoardRow(theme, "entries")
            if (quote.allowed) {
                add(gridLink(theme, "create", label("Создать", VIOLET), BoardIcon.ADD.point, compactPrice,
                    tip = label("Объявление на $lifetime\nСписание только после подтверждения.")) {
                    BoardEditor(player, here).templates()
                })
            } else if (quote.costMinor > 0) {
                add(rankButton(player))
            }
            val listIcon = if (mine) BoardIcon.BOOK else BoardIcon.NOTICE
            add(gridLink(theme, "mine", label(if (mine) "Все объявления" else "Мои объявления", VIOLET), listIcon.point) {
                BoardPage(mine = !mine).show(player)
            })
            add(gridLink(theme, "agreements", label("Мои договоры", SECTION), BoardIcon.CONTRACT.point) {
                if (boardAccess(player)) AgreementDialogs.open(player)
            })
            if (cards.isNotEmpty() || contractsService()?.isAvailable == true) {
                add(gridLink(theme, "orders", label("Заказы", SECTION), BoardIcon.MARKET.point) { orders(player) })
            }
            boardFooter(page, gridLink(theme, "filter", label("Фильтр", WHITE), BoardIcon.FIND.point) { here.filters(player) })
        }
        val screen = PaperDialogScreen(id = "board.list", title = heading(title), body = body, buttons = buttons, columns = 2)
            .withBoardHeading().paged(page) { copy(index = it).show(player) }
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
                option?.icon ?: BoardIcon.BOOK, GRID_WIDTH,
            ) { copy(type = option?.type, index = 0).show(player) }
        }
        if (player.hasPermission("arc.board.admin")) {
            val count = BoardManager.entries().count { it.needsReview(player) }
            buttons += gridLink(ArcMenus.dialogDecoration, "reports", label("Жалобы", SECTION), BoardIcon.BID.point, label("$count", WHITE),
                tip = label("Объявления с открытыми жалобами.")) {
                BoardPage(reports = true).show(player)
            }
        }
        buttons.finishBoardRow(ArcMenus.dialogDecoration, "filters")
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = "board.filter", title = heading("Фильтр объявлений"), buttons = buttons, columns = 2,
        ).withBoardHeading(), reopen = { filters(player) })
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
                    boardRow(entry.title, entry.type.template.color, count, WIDTH), tip, WIDTH) {
                    BoardCard(player, entry.entryUuid, here).show()
                })
            }
            add(action("board", label("Все объявления ›", WHITE), BoardIcon.BOOK, 186) { BoardPage().show(player) })
        }
        val screen = PaperDialogScreen(
            id = "board.reports", title = heading("Жалобы на объявления" + page.suffix()),
            body = listOfNotNull(status?.let { panel(it) }), buttons = buttons,
        ).withBoardHeading().paged(page) { copy(index = it).show(player) }
        ArcMenus.openDialog(player, screen, reopen = { here.show(player) })
    }

    private fun orders(player: Player, index: Int = 0, notice: Component? = null) {
        if (!boardAccess(player)) return
        val api = contractsService()
        if (api == null || !api.isAvailable) return show(player, label("Заказы временно недоступны.", RED))
        val cards = ContractBoardCards.current()
        val orders = cards.filterIsInstance<ContractBoardCard.Order>()
        if (cards.isEmpty()) return api.openList(player, "all")
        val page = MenuPageState.of(orders.size, 7, index)
        val body = buildList {
            if (notice != null) add(panel(notice))
            if (orders.isEmpty()) add(panel(label("Приём ресурсов пока не начался.")))
            else add(panel(label("Цена за штуку ").append(label("с надбавкой", GREEN))))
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
                    boardRow(view.displayName, WHITE, coins(view.payoutMinorPerUnit), GRID_WIDTH), tip, GRID_WIDTH) {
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
            if (orders.isNotEmpty()) boardFooter(page, gridLink(ArcMenus.dialogDecoration, "all_orders", label("Все заказы", SECTION), BoardIcon.MARKET.point) {
                val service = contractsService()
                if (service?.isAvailable == true) service.openList(player, "all")
                else show(player, label("Заказы временно недоступны.", RED))
            })
        }
        val screen = PaperDialogScreen(id = "board.orders", title = heading("Заказы" + page.suffix()),
            body = body, buttons = buttons, columns = 2)
            .withBoardHeading().paged(page) { orders(player, it) }
        ArcMenus.openDialog(player, screen, reopen = { orders(player, page.pageIndex) })
    }
}

/** A long name must not squeeze the actual offer down to a few letters. Both remain complete on hover. */
private fun listingCaption(title: String, color: Int, author: String): Component {
    val pair = label(title).append(label(author))
    if ((DialogTextLayout.naturalWidth(pair) ?: Int.MAX_VALUE) <= GRID_WIDTH - 28) {
        return boardRow(title, color, label(author), GRID_WIDTH)
    }
    return label(fitTitle(title, GRID_WIDTH - 12), color).append(label(" ›", WHITE))
}

/** Keep the remaining time or exact price next to the chevron. Only the title can be shortened. */
internal fun boardRow(title: String, color: Int, right: Component, width: Int): Component {
    val suffix = right.append(label(" ›", WHITE))
    val rightWidth = DialogTextLayout.naturalWidth(suffix)
    val end = width - 8 - (rightWidth ?: 104)
    val clipped = fitTitle(title, end - 12)
    val left = label(clipped, color)
    val decoration = ArcMenus.dialogDecoration
    val titleWidth = DialogTextLayout.naturalWidth(left)
    if (decoration == null || titleWidth == null || rightWidth == null || titleWidth > end - 12) {
        return left.append(label("  ")).append(suffix)
    }
    return decoration.buttonLabel(width) {
        at(5, left, titleWidth)
        at(end, suffix, rightWidth)
    }
}

private fun fitTitle(title: String, maxWidth: Int): String {
    val oneLine = title.lineSequence().first().trim().ifBlank { "Объявление" }
    // Keep unmeasured text readable using the same fallback as the public board headline.
    fun width(text: String) = DialogTextLayout.naturalWidth(label(text)) ?: text.codePointCount(0, text.length) * 9
    if (width(oneLine) <= maxWidth) return oneLine
    var end = oneLine.offsetByCodePoints(0, minOf(oneLine.codePointCount(0, oneLine.length), 50))
    while (end > 0) {
        val shortened = oneLine.substring(0, end).trimEnd() + "…"
        if (width(shortened) <= maxWidth) return shortened
        end = oneLine.offsetByCodePoints(end, -1)
    }
    return "…"
}

package ru.arc.board.guis

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.entity.Player
import ru.arc.board.BoardActions
import ru.arc.board.BoardEntryData
import ru.arc.board.BoardManager
import ru.arc.board.BoardResult
import ru.arc.board.agreements.AgreementDialogs
import ru.arc.gui.ArcMenus
import ru.arc.network.NetworkPlayerName
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

/** Direct links also offer a real route to the list. The history footer still reflects the actual visit. */
internal class BoardCard(private val player: Player, private val id: UUID, private val origin: BoardPage?) {
    private val reviewing get() = origin?.reports == true

    fun show(notice: Component? = null) {
        if (!boardAccess(player, requireAdmin = reviewing)) return
        val entry = live() ?: return list(notice ?: label("Объявление уже снято или срок истёк.", RED))
        val canReview = entry.needsReview(player)
        if (reviewing && !canReview) return list(notice ?: label("Это объявление больше не требует проверки."))
        val mine = entry.playerUuid == player.uniqueId
        val canContact = !mine && NetworkPlayerName.parseOrNull(entry.playerName) != null
        val feedback = buildList {
            if (notice != null) add(notice)
            if (entry.hasReported(player)) add(label("Жалоба отправлена.", GREEN))
        }
        var display = label(entry.title, entry.type.template.color)
            .let { if (entry.text.isBlank()) it else it.appendNewline().append(label(entry.text)) }
            .appendNewline().appendNewline().append(label(entry.playerName, WHITE))
            .append(label(" · осталось ${duration(entry.tillExpire() / 1000)}"))
        if (!reviewing) display = display
            .appendNewline().append(label("Полезно ${entry.positiveRatings.size}", GREEN))
            .append(label("   Не помогло ${entry.negativeRatings.size}"))
        if (canReview) display = display.appendNewline().append(label("Открытых жалоб · ${entry.pendingReports}", SECTION))
        val body = buildList {
            add(panel(display))
            if (feedback.isNotEmpty()) add(panel(Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), feedback)))
        }
        val buttons = buildList {
            if (canReview) {
                add(action("keep", label("Оставить на доске ›", GREEN), BoardIcon.APPROVE, 212) { confirmKeep(entry) })
                add(removeButton(entry))
            }
            if (reviewing) return@buildList
            if (canContact) {
                add(action("contact", label("Написать автору ›", WHITE), BoardIcon.MESSAGE, 212,
                    tip = label("В чате появится команда для личного сообщения.")) { contact(entry) })
                add(action("contract", label("Предложить договор ›", SECTION), BoardIcon.CONTRACT, 212,
                    tip = label("Вы станете заказчиком, автор — исполнителем.")) {
                    if (boardAccess(player)) {
                        if (!stillCurrent(entry)) show(BoardResult.STALE.feedback())
                        else AgreementDialogs.create(player, entry.playerName, entry.title, entry.playerUuid)
                    }
                })
            }
            if (entry.canRate(player)) {
                add(vote(entry, 1, "Полезно"))
                add(vote(entry, -1, "Не помогло"))
                if (!entry.hasReported(player)) add(action("report", label("Пожаловаться ›", RED), BoardIcon.BID, 212) {
                    confirm(entry, remove = false)
                })
            }
            if (origin == null) add(action("board", label("Все объявления ›", WHITE), BoardIcon.BOOK, 212) { list() })
            if (entry.canEdit(player)) {
                val quote = BoardActions.quote(player, entry)
                if (quote.allowed) add(action("edit", label("Изменить  ", VIOLET).append(coins(quote.costMinor))
                    .append(label(" ›", VIOLET)), BoardIcon.BOOK, 212) { BoardEditor(player, origin, entry).edit() })
                if (!canReview) add(removeButton(entry))
            }
        }
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = "board.card", title = heading(when {
                reviewing -> "Разбор жалоб"
                mine -> "Моё объявление"
                else -> "Объявление"
            }),
            body = body, buttons = buttons,
        ).withBoardHeading(), reopen = { show() })
    }

    private fun vote(entry: BoardEntryData, vote: Int, caption: String): PaperDialogButton {
        val selected = entry.hasRated(player) == vote
        val text = if (selected) "✔ $caption" else "○ $caption"
        return action(if (vote == 1) "up" else "down", label(text, if (selected) GREEN else WHITE), BoardIcon.STAR, 212) {
            if (selected) show() else rate(entry, vote)
        }
    }

    private fun live(): BoardEntryData? = BoardManager.getEntry(id)?.takeUnless { it.isExpired() }

    private fun stillCurrent(entry: BoardEntryData, requireReview: Boolean = false): Boolean {
        val current = live() ?: return false
        return (!requireReview || current.needsReview(player)) &&
            current.playerUuid == entry.playerUuid && current.playerName == entry.playerName &&
            current.revision == entry.revision && current.title == entry.title && current.text == entry.text
    }

    private fun reviewAllowed(entry: BoardEntryData): Boolean {
        if (!boardAccess(player, requireAdmin = true)) return false
        if (stillCurrent(entry, requireReview = true)) return true
        show(BoardResult.STALE.feedback())
        return false
    }

    private fun list(message: Component? = null) {
        if (origin == null) ArcMenus.beginDialogFlow(player)
        (origin ?: BoardPage()).show(player, message)
    }

    private fun contact(entry: BoardEntryData) {
        if (!boardAccess(player)) return
        if (!stillCurrent(entry)) return show(BoardResult.STALE.feedback())
        val command = "/msg ${entry.playerName}"
        ArcMenus.closeDialog(player)
        player.sendMessage(label("Написать автору · ").append(label(command, GOLD))
            .hoverEvent(HoverEvent.showText(label("Подставить команду в чат")))
            .clickEvent(ClickEvent.suggestCommand("$command ")))
    }

    private fun removeButton(entry: BoardEntryData) =
        action("remove", label("Снять объявление ›", RED), BoardIcon.DELETE, 212) { confirm(entry, remove = true) }

    private fun removalAllowed(entry: BoardEntryData): Boolean {
        if (reviewing || entry.needsReview(player)) return reviewAllowed(entry)
        if (!boardAccess(player)) return false
        if (entry.canEdit(player) && stillCurrent(entry)) return true
        show(BoardResult.STALE.feedback())
        return false
    }

    private fun confirmKeep(entry: BoardEntryData) {
        if (!reviewAllowed(entry)) return
        val subject = label(entry.title, entry.type.template.color).appendNewline().append(label(entry.playerName))
            .appendNewline().appendNewline().append(label("Жалоб к закрытию · ${entry.pendingReports}", SECTION))
            .appendNewline().append(label("Новые жалобы останутся в очереди."))
        val keep = action("keep_confirm", label("Оставить на доске", GREEN), BoardIcon.APPROVE, 212) {
            if (reviewAllowed(entry)) pending(player, "board.keep", "Закрываем жалобы…",
                // Submit only the reports the moderator saw, even if a new one arrived during confirmation.
                { _, done -> BoardActions.dismissReports(player, entry, done) }) { result ->
                when (result) {
                    BoardResult.SUCCESS -> {
                        val receipt = label("Объявление оставлено на доске.", GREEN)
                        if (reviewing) list(receipt) else show(receipt)
                    }
                    BoardResult.ALREADY_APPLIED -> show(label("Жалобы уже рассмотрены."))
                    else -> show(result.feedback())
                }
            }
        }
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = "board.keep", title = heading("Оставить на доске?"), body = listOf(panel(subject)), buttons = listOf(keep),
        ).withBoardHeading(), reopen = { confirmKeep(entry) })
    }

    private fun confirm(entry: BoardEntryData, remove: Boolean) {
        if (remove && !removalAllowed(entry)) return
        val heading = if (remove) "Снять объявление?" else "Отправить жалобу?"
        val consequence = if (remove) "Объявление исчезнет с доски и из очереди показа."
            else "Жалоба на это объявление будет записана. Отменить её нельзя."
        val subject = label(entry.title, entry.type.template.color).appendNewline()
            .append(label(entry.playerName)).appendNewline().appendNewline().append(label(consequence))
        val button = if (remove) action("remove_confirm", label("Снять объявление", RED), BoardIcon.DELETE, 212) {
            if (removalAllowed(entry)) pending(player, "board.remove", "Снимаем объявление…",
                { _, done -> BoardActions.remove(player, entry, done) }) { result ->
                if (result == BoardResult.SUCCESS) list(label("Объявление снято.", GREEN))
                else show(result.feedback())
            }
        } else action("report_confirm", label("Отправить жалобу", RED), BoardIcon.BID, 212) { rate(entry, 0) }
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = if (remove) "board.remove" else "board.report", title = heading(heading),
            body = listOf(panel(subject)), buttons = listOf(button),
        ).withBoardHeading(), reopen = { confirm(entry, remove) })
    }

    private fun rate(entry: BoardEntryData, value: Int) {
        if (!boardAccess(player)) return
        val reporting = value == 0
        pending(player, if (reporting) "board.report" else "board.card",
            if (reporting) "Отправляем жалобу…" else "Сохраняем оценку…",
            { _, done -> BoardActions.rate(player, entry, value, done) }) { result ->
            if (result == BoardResult.SUCCESS) show() else show(result.feedback())
        }
    }
}

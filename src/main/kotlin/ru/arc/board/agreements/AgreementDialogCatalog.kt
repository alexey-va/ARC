package ru.arc.board.agreements

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.arc.board.agreements.AgreementDialogLayout.Companion.ROW_WIDTH
import ru.arc.board.agreements.agreementText as text
import ru.arc.board.guis.finishBoardRow
import ru.arc.board.guis.gridLink
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

internal enum class AgreementFolder(val title: String, val empty: String, val icon: Int) {
    INCOMING("Входящие", "Новых предложений нет.", 0x10A006),
    ACTIVE("Активные", "Здесь появятся отправленные и подписанные договоры.", 0x10A018),
    CLAIMS("К получению", "Сейчас нет выплат и возвратов.", 0x10A013),
    ARCHIVE("Архив", "Завершённых договоров пока нет.", 0x10A01C),
    DISPUTES("Разбор споров", "Открытых споров нет.", 0x10A012),
}

internal fun Agreement.folderFor(viewer: UUID): AgreementFolder? = when {
    !visibleTo(viewer, staff = false) -> null
    phase == AgreementPhase.OFFER && viewer == contractor.id -> AgreementFolder.INCOMING
    claimable(viewer) > 0 -> AgreementFolder.CLAIMS
    closed && !transferPending -> AgreementFolder.ARCHIVE
    else -> AgreementFolder.ACTIVE
}

internal fun Agreement.shortState(viewer: UUID, now: Long): Component = when {
    transferPending && phase != AgreementPhase.REVIEW -> text("Идёт перевод", TIME)
    claimable(viewer) > 0 -> text(if (viewer == customer.id) "Возврат" else "Выплата", GOOD)
    closed && judgedPayment != null -> text("Спор решён", GOOD)
    else -> when (phase) {
        AgreementPhase.FUNDING -> text("Идёт резерв", TIME)
        AgreementPhase.OFFER -> text(if (viewer == contractor.id) "На подпись" else "Ждём подписи", GOLD)
        AgreementPhase.ACTIVE -> if (now > dueAt) text("Срок прошёл", WARN) else text("В работе", TIME)
        AgreementPhase.SUBMITTED -> text(if (viewer == customer.id) "К приёмке" else "На проверке", GOLD)
        AgreementPhase.DISPUTED -> text("Открыт спор", WARN)
        AgreementPhase.CANCELLED -> text("Отменён")
        AgreementPhase.SETTLED -> text(if (completed) "Завершён" else "Работа принята", GOOD)
        AgreementPhase.REVIEW -> text("Нужна сверка", WARN)
    }
}

internal fun AgreementDialogLayout.home(
    viewer: UUID,
    records: List<Agreement>,
    staff: Boolean,
    choose: (Player, AgreementFolder) -> Unit,
    create: (Player) -> Unit,
): PaperDialogScreen {
    val folders = records.mapNotNull { it.folderFor(viewer) }.groupingBy { it }.eachCount()
    val due = records.filter { it.involves(viewer) }.sumOf { it.claimable(viewer).toLong() }
    val summary = when {
        due > 0 -> panel(text("Можно забрать в кошелёк  ").append(agreementCoins(due)))
        folders.isEmpty() -> panel(text("У вас пока нет договоров.", WHITE),
            text("Выберите исполнителя и предложите условия."))
        else -> panel(text("Условия видны вам и второй стороне."),
            text("При споре их увидит судья."))
    }
    return screen("home", "Мои договоры", listOf(summary), buildList {
        for (folder in AgreementFolder.entries) {
            if (folder == AgreementFolder.DISPUTES) continue
            val count = folders[folder] ?: 0
            add(gridLink(theme, folder.name.lowercase(), text(folder.title, KINDS), folder.icon,
                text(count.toString(), if (count > 0) WHITE else LIGHT)) { choose(it.player, folder) })
        }
        add(gridLink(theme, "create", text("Создать договор", EDIT), 0xF9062) { create(it.player) })
        if (staff) {
            val disputes = AgreementFolder.DISPUTES
            add(gridLink(theme, "disputes", text(disputes.title, WHITE), disputes.icon) { choose(it.player, disputes) })
        }
        finishBoardRow(theme, "actions")
    }, columns = 2)
}

internal fun AgreementDialogLayout.catalog(
    viewer: UUID, records: List<Agreement>, folder: AgreementFolder, staff: Boolean, requestedPage: Int, now: Long,
    choose: (Player, UUID) -> Unit, turn: (Int) -> Unit,
): PaperDialogScreen {
    val recordsHere = records.filter {
        if (folder == AgreementFolder.DISPUTES) staff && !it.involves(viewer) && it.visibleTo(viewer, staff)
        else it.folderFor(viewer) == folder
    }
    val size = 6
    val last = (recordsHere.size - 1).coerceAtLeast(0) / size
    val page = requestedPage.coerceIn(0, last)
    val title = if (last == 0) folder.title else "${folder.title}  ·  ${page + 1}/${last + 1}"
    val rows = recordsHere.drop(page * size).take(size).mapIndexed { index, a ->
        val displayName = if (viewer == a.customer.id) a.contractor.name else a.customer.name
        val amount = if (folder == AgreementFolder.CLAIMS) a.claimable(viewer) else a.payment
        val hint = Component.newline().append(text("Заказчик  ")).append(text(a.customer.name, PERSON))
            .appendNewline().append(text("Исполнитель  ")).append(text(a.contractor.name, PERSON))
            .appendNewline().appendNewline().append(text(a.terms, WHITE)).appendNewline()
        entry("entry_$index", displayName, a.shortState(viewer, now), agreementCoins(amount), hint) {
            choose(it.player, a.id)
        }
    }
    val body = if (rows.isEmpty()) listOf(panel(text(folder.empty))) else emptyList()
    val key = if (folder == AgreementFolder.DISPUTES) "disputes" else "list"
    return paged(screen(key, title, body, rows), page, last, ROW_WIDTH) { _, target -> turn(target) }
}

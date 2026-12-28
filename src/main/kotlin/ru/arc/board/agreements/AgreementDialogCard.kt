package ru.arc.board.agreements

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.arc.board.agreements.AgreementAction.*
import ru.arc.board.agreements.AgreementDialogLayout.Companion.ACTION_WIDTH
import ru.arc.board.agreements.AgreementDialogLayout.Companion.HALF_WIDTH
import ru.arc.board.guis.finishBoardRow
import ru.arc.board.agreements.AgreementLimits.MAX_TERMS
import ru.arc.board.agreements.agreementText as text
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.UUID

private val reasonId = PaperDialogInputId.of("reason")

private fun Agreement.parties(viewer: UUID): Component {
    val buyer = text("Заказчик   ").append(text(customer.name, PERSON))
    val worker = text("Исполнитель   ").append(text(contractor.name, PERSON))
    return when (viewer) {
        customer.id -> worker
        contractor.id -> buyer
        else -> buyer.appendNewline().append(worker)
    }
}

private fun Agreement.signingNotes(viewer: UUID): List<Component> = buildList {
    if (customer.id == viewer) {
        add(text("При подписи из кошелька в резерв  ").append(agreementCoins(payment)))
        add(text("Срок с подписи ").append(text(contractor.name, PERSON))
            .append(text(" (на неё ${AgreementLimits.OFFER_HOURS} ч).")))
    } else {
        add(text("Заказчик ").append(text(customer.name, PERSON)).append(text(" внёс оплату.")))
        add(text("С вас ничего не спишут.", GOOD).append(text(" Срок с вашей подписи.")))
        add(text("Подписать до  ").append(agreementDate(expiresAt)))
    }
    if (penalty > 0) add(text("При опоздании из оплаты заказчику  ").append(agreementCoins(penalty)))
}

private fun Agreement.allocation(): Component {
    val pay = text("Исполнителю  ").append(agreementCoins(workerPay))
    return if (customerRefund == 0) pay else pay.appendNewline().append(text("Заказчику  ")).append(agreementCoins(customerRefund))
}

private fun Agreement.details(viewer: UUID, now: Long): List<Component> = buildList {
    when {
        phase == AgreementPhase.REVIEW -> add(text("Перевод на сверке. Не повторяйте операцию.", WARN))
        transferPending || phase == AgreementPhase.FUNDING -> add(text("Проверяем перевод. Обновите договор позже.", TIME))
        phase == AgreementPhase.OFFER && viewer == contractor.id -> addAll(signingNotes(viewer))
        phase == AgreementPhase.OFFER -> {
            add(text("Оплата в резерве. Ждём подпись исполнителя."))
            add(text("Подписать до  ").append(agreementDate(expiresAt)))
            add(text("Без второй подписи вы сможете забрать резерв."))
        }
        closed -> {
            if (judgedPayment != null) add(judgmentShares(workerPay))
            else if (phase == AgreementPhase.CANCELLED) add(text("Весь резерв возвращается заказчику."))
            else add(allocation())
            val due = claimable(viewer)
            val received = if (viewer == customer.id) refund else payout
            if (due > 0) add(text("Можно забрать в кошелёк  ", GOOD).append(agreementCoins(due)))
            else if (received?.confirmed == true) {
                val paid = if (viewer == customer.id) customerRefund else workerPay
                add(text("В кошелёк зачислено  ", GOOD).append(agreementCoins(paid)))
            }
        }
        else -> {
            add(text("Сдать до  ").append(agreementDate(dueAt)))
            if (submittedAt > 0) {
                if (late && submittedAt / 60_000L == dueAt / 60_000L) {
                    add(text("Сдано с опозданием меньше минуты.", WARN))
                } else {
                    add(text(if (late) "Сдано с опозданием  " else "Сдано вовремя  ", if (late) WARN else GOOD)
                        .append(agreementDate(submittedAt)))
                }
                if (phase == AgreementPhase.SUBMITTED) add(allocation())
            } else if (penalty > 0) {
                add(text(if (now > dueAt) "Срок прошёл. Из оплаты заказчику  " else "При опоздании из оплаты заказчику  ", WARN)
                    .append(agreementCoins(penalty)))
            }
            if (phase == AgreementPhase.DISPUTED && involves(viewer)) add(text("До решения судьи оплата в резерве.", WARN))
        }
    }
}

private fun AgreementDialogLayout.conditions(a: Agreement, viewer: UUID, notice: Component?): PaperDialogBody {
    val content = a.parties(viewer).appendNewline().appendNewline().append(text(a.terms, WHITE))
    return if (notice == null) panel(content) else panel(notice, content)
}

private fun AgreementDialogLayout.dispute(a: Agreement): PaperDialogBody {
    val author = if (a.raisedBy == a.customer.id) a.customer else a.contractor
    return panel(text("Причина спора  ·  ", WARN).append(text(author.name, PERSON)), text(a.dispute, WHITE))
}

private fun AgreementAction.caption(a: Agreement, actor: UUID): Component = when (this) {
    SIGN -> text("Подписать в меню", WHITE)
    WITHDRAW -> text("Отозвать предложение", RED)
    DECLINE -> text("Отклонить", RED)
    SUBMIT -> text("Сдать работу", GOOD)
    APPROVE -> text("Принять работу", GOOD)
    SURRENDER -> text("Отказаться от оплаты", RED)
    DISPUTE -> text("Открыть спор", WARN)
    CLAIM -> text("В кошелёк  ", GOOD).append(agreementCoins(a.claimable(actor)))
    AWARD -> text("Всё исполнителю", WHITE)
    RETURN -> text("Всё заказчику", WHITE)
    SPLIT -> text("Разделить сумму", WHITE)
}

private val AgreementAction.icon get() = when (this) {
    SIGN, SUBMIT, APPROVE -> 0xF9060
    AWARD, RETURN -> 0x10A000
    SPLIT -> 0x10A012
    WITHDRAW, DECLINE, SURRENDER -> 0xF9072
    DISPUTE -> 0x10A006
    CLAIM -> 0x10A013
}

internal fun AgreementDialogLayout.card(
    a: Agreement, viewer: UUID, staff: Boolean, now: Long, preview: Boolean, notice: Component?,
    parchment: (Player) -> Unit, choose: (Player, AgreementAction) -> Unit, refresh: (Player) -> Unit,
): PaperDialogScreen {
    require(a.visibleTo(viewer, staff))
    require(!preview || a.customer.id == viewer && a.phase == AgreementPhase.FUNDING && a.reserve == null)
    val actions = if (preview) listOf(SIGN) else a.actions(viewer, staff)
    val signing = SIGN in actions
    val details = if (preview) a.signingNotes(viewer) else a.details(viewer, now)
    val status = when {
        signing -> notice
        notice == null -> a.shortState(viewer, now)
        else -> notice.appendNewline().append(a.shortState(viewer, now))
    }
    val body = buildList {
        add(conditions(a, viewer, status))
        add(amounts(a))
        if (a.dispute.isNotEmpty()) add(dispute(a))
        if (a.verdict.isNotBlank()) add(panel(text("Решение судьи  ·  ", GOLD).append(text(a.judgeName.orEmpty(), PERSON)),
            text(a.verdict, WHITE)))
        if (details.isNotEmpty()) add(panel(*details.toTypedArray()))
    }
    val buttons = buildList {
        if (signing) {
            val hint = text("Стол или полка · ", WHITE).append(text("ПКМ", GOOD))
            add(button("parchment", text("Подписать пером ›", GOOD), 0x10A018, HALF_WIDTH, hint) {
                parchment(it.player)
            })
        }
        for (action in actions) {
            val label = action.caption(a, viewer).append(text(" ›", WHITE))
            add(button(action.name.lowercase(), label, action.icon, if (signing) HALF_WIDTH else ACTION_WIDTH) {
                choose(it.player, action)
            })
        }
        if (a.transferPending || (!preview && !a.closed && actions.isEmpty())) {
            add(button("reload", text("Обновить", WHITE), 0xF9072) { refresh(it.player) })
        }
        if (signing) finishBoardRow(theme, "signing")
    }
    val heading = when {
        signing -> "Проверка договора"
        !a.involves(viewer) -> "Разбор спора"
        else -> "Личный договор"
    }
    return screen(if (preview) "preview" else "detail", heading, body, buttons, if (signing) 2 else 1)
}

private fun Agreement.consequence(viewer: UUID, action: AgreementAction): List<Component> = when (action) {
    SIGN -> signingNotes(viewer)
    WITHDRAW, DECLINE, SURRENDER -> buildList {
        if (action == SURRENDER) add(text("Вы отказываетесь от всей оплаты.", RED))
        add(text("Договор будет отменён."))
        add(text("Заказчик сможет забрать  ").append(agreementCoins(payment)))
    }
    SUBMIT -> buildList {
        add(text("Заказчик сможет принять работу или открыть спор."))
        add(text("Срок сдачи  ").append(agreementDate(dueAt)))
        if (penalty > 0) add(text("При опоздании из оплаты заказчику  ").append(agreementCoins(penalty)))
    }
    AWARD, RETURN, SPLIT -> error("A judge must supply a reason and confirm both shares")
    APPROVE -> buildList {
        add(allocation())
        add(text("Решение окончательное. Каждый заберёт свою долю сам."))
    }
    DISPUTE -> listOf(
        text("Оплата останется в резерве до решения спора."),
        text("Причину увидят вторая сторона и судья."),
        text("Закрыть спор сможет только судья.", WARN),
    )
    CLAIM -> listOf(text("В ваш кошелёк поступит  ").append(agreementCoins(claimable(viewer))))
}

internal fun AgreementDialogLayout.confirmation(
    a: Agreement, viewer: UUID, action: AgreementAction, reason: String, notice: Component?,
    commit: (Player, String) -> Unit,
): PaperDialogScreen {
    val body = buildList {
        add(conditions(a, viewer, notice))
        if (action == SIGN) add(amounts(a))
        add(panel(*a.consequence(viewer, action).toTypedArray()))
    }
    val label = when {
        action != SIGN -> action.caption(a, viewer)
        viewer == a.customer.id -> text("Подписать и внести  ", GOOD).append(agreementCoins(a.payment))
        else -> text("Подписать договор", GOOD)
    }
    val screen = screen("confirm", if (action == DISPUTE) "Открыть спор" else "Подтверждение", body, listOf(
        button("apply_${action.name.lowercase()}", label, action.icon, 232) {
            commit(it.player, if (action == DISPUTE) it.text(reasonId).orEmpty() else "")
        },
    ))
    if (action != DISPUTE) return screen
    return screen.copy(inputs = listOf(
        PaperDialogTextInput(reasonId, text("Причина спора  ·  до $MAX_TERMS символов"), reason.take(MAX_TERMS), 284, MAX_TERMS),
    ))
}

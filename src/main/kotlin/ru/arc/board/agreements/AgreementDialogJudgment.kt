package ru.arc.board.agreements

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.arc.board.agreements.AgreementAction.AWARD
import ru.arc.board.agreements.AgreementAction.RETURN
import ru.arc.board.agreements.AgreementAction.SPLIT
import ru.arc.board.agreements.AgreementLimits.MAX_TERMS
import ru.arc.board.agreements.agreementText as text
import ru.arc.board.boardText
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

private val shareId = PaperDialogInputId.of("worker_share")
private val verdictId = PaperDialogInputId.of("verdict")

/** Two explicit whole-coin shares. A late fee is only a suggested split, never a constraint on the judge. */
internal data class JudgmentDraft(val action: AgreementAction, val share: String, val reason: String) {
    fun workerAmount(a: Agreement): Int? = when (action) {
        AWARD -> a.payment
        RETURN -> 0
        SPLIT -> share.trim().toIntOrNull()?.takeIf { it in 1 until a.payment }
        else -> null
    }

    fun problem(a: Agreement): Component? = when {
        workerAmount(a) == null -> text("Исполнителю можно назначить от ", RED).append(agreementCoins(1))
            .append(text(" до ", RED)).append(agreementCoins(a.payment - 1))
        boardText(reason, MAX_TERMS) == null -> text("Объясните решение одной строкой до $MAX_TERMS символов.", RED)
        else -> null
    }

    companion object {
        fun start(a: Agreement, action: AgreementAction) = JudgmentDraft(action,
            if (action == SPLIT && a.late && a.workerPay in 1 until a.payment) a.workerPay.toString() else "", "")
    }
}

internal fun Agreement.judgmentShares(amount: Int): Component =
    text("Исполнителю  ").append(text(contractor.name, PERSON)).append(text("  ")).append(agreementCoins(amount))
        .appendNewline().append(text("Заказчику  ")).append(text(customer.name, PERSON)).append(text("  "))
        .append(agreementCoins(payment - amount))

internal fun AgreementDialogLayout.judgment(
    a: Agreement, draft: JudgmentDraft, notice: Component?, review: (Player, JudgmentDraft) -> Unit,
): PaperDialogScreen {
    val split = draft.action == SPLIT
    val summary = if (split) {
        text("В резерве  ").append(agreementCoins(a.payment))
            .appendNewline().append(text("Исполнитель  ")).append(text(a.contractor.name, PERSON))
            .appendNewline().append(text("Остаток получит  ")).append(text(a.customer.name, PERSON))
    } else a.judgmentShares(checkNotNull(draft.workerAmount(a)))
    val body = if (notice == null) panel(summary) else panel(summary, notice)
    return screen("judgment", "Решение судьи", listOf(body), listOf(
        button("review_verdict", text("Проверить решение ›", EDIT), 0x10A018) { ctx ->
            review(ctx.player, draft.copy(
                share = if (split) ctx.text(shareId).orEmpty() else "",
                reason = ctx.text(verdictId).orEmpty(),
            ))
        },
    )).copy(inputs = buildList {
        if (split) add(PaperDialogTextInput(shareId, text("Исполнителю, монет"), draft.share.take(12), 284, 12))
        add(PaperDialogTextInput(verdictId, text("Причина решения  ·  до $MAX_TERMS символов"), draft.reason.take(MAX_TERMS), 284, MAX_TERMS))
    })
}

internal fun AgreementDialogLayout.confirmJudgment(
    a: Agreement, amount: Int, reason: String, commit: (Player) -> Unit,
): PaperDialogScreen = screen("verdict", "Проверка решения", listOf(
    panel(text("Раздел резерва  ·  ", GOLD).append(agreementCoins(a.payment)), Component.empty(), a.judgmentShares(amount)),
    panel(text("Причина решения", GOLD), Component.empty(), text(reason, WHITE)),
    panel(text("Решение закроет спор. Изменить его нельзя.", WARN)),
), listOf(
    button("apply_verdict", text("Вынести решение", GOOD), 0xF9060, accent = true) { commit(it.player) },
))

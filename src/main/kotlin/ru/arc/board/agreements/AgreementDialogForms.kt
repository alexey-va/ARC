package ru.arc.board.agreements

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.arc.board.agreements.AgreementDialogLayout.Companion.HALF_WIDTH
import ru.arc.board.agreements.AgreementLimits.MAX_DAYS
import ru.arc.board.agreements.AgreementLimits.MAX_PAYMENT
import ru.arc.board.agreements.AgreementLimits.MAX_TERMS
import ru.arc.board.agreements.agreementText as text
import ru.arc.board.boardText
import ru.arc.board.guis.finishBoardRow
import ru.arc.network.NetworkPlayerName
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNumberRangeInput
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.UUID

private val contractorInput = PaperDialogInputId.of("contractor")
private val nameLength = NetworkPlayerName.DEFAULT_POLICY.run {
    maxBodyLength + (bedrockPrefixes.maxOfOrNull { it.length } ?: 0)
}
private val termsId = PaperDialogInputId.of("terms")
private val paymentId = PaperDialogInputId.of("payment")
private val penaltyId = PaperDialogInputId.of("penalty")
private val daysId = PaperDialogInputId.of("days")

/** Preserve the actual text, including invalid numbers, across corrections and recipient changes. */
internal data class AgreementDraft(
    val contractor: String,
    val terms: String,
    val payment: String = "",
    val penalty: String = "",
    val days: Int = 1,
    val contractorId: UUID? = null,
) {
    val amount: Int? get() = payment.trim().toIntOrNull()
    val reduction: Int? get() = if (penalty.isBlank()) 0 else penalty.trim().toIntOrNull()

    fun problem(): Component? {
        val total = amount
        val fee = reduction
        return when {
            NetworkPlayerName.parseOrNull(contractor) == null -> text("Укажите ник исполнителя.", RED)
            terms.isBlank() -> text("Опишите работу и ожидаемый результат.", RED)
            boardText(terms, MAX_TERMS) == null -> text("Укажите условия одной строкой до $MAX_TERMS символов без спецзнаков.", RED)
            total == null || total !in 1..MAX_PAYMENT ->
                text("Введите целую сумму от ", RED).append(agreementCoins(1)).append(text(" до ", RED)).append(agreementCoins(MAX_PAYMENT))
            fee == null || fee !in 0..AgreementLimits.maxPenalty(total) ->
                text("Уберите неустойку или укажите целое число от ", RED).append(agreementCoins(0))
                    .append(text(" до ", RED)).append(agreementCoins(AgreementLimits.maxPenalty(total)))
            days !in 1..MAX_DAYS -> text("Выберите срок от 1 до $MAX_DAYS дней.", RED)
            else -> null
        }
    }

    fun capture(ctx: PaperDialogClickContext): AgreementDraft {
        val selected = ctx.number(daysId)
        return copy(
            terms = ctx.text(termsId).orEmpty(), payment = ctx.text(paymentId).orEmpty(),
            penalty = ctx.text(penaltyId).orEmpty(),
            days = selected?.takeIf { it.isFinite() && it == it.toInt().toFloat() }?.toInt() ?: 0,
        )
    }
}

internal fun AgreementDialogLayout.recipient(
    draft: AgreementDraft, names: List<String>, requestedPage: Int, notice: Component?,
    select: (Player, AgreementDraft) -> Unit, turn: (Player, AgreementDraft, Int) -> Unit,
): PaperDialogScreen {
    // At 320×240 three rows fit below the hint and input. Reserve two cells when paging.
    val size = if (names.size <= 5) 5 else 3
    val last = (names.size - 1).coerceAtLeast(0) / size
    val page = requestedPage.coerceIn(0, last)
    val visible = names.drop(page * size).take(size)
    val pageButtons = listOf(page > 0, page < last).count { it }
    fun typed(actor: PaperDialogClickContext) = draft.copy(
        contractor = actor.text(contractorInput).orEmpty().trim(), contractorId = null,
    )
    val choices = buildList {
        add(button("by_name", text("Выбрать по нику ›", EDIT), 0xF9066, if (names.isEmpty()) 190 else HALF_WIDTH,
            hint = text("В списке — видимые игроки этого сервера.\nПо нику можно выбрать автора и с другого сервера.")) {
            select(it.player, typed(it))
        })
        if (names.isNotEmpty() && (1 + visible.size + pageButtons) % 2 != 0) finishBoardRow(theme, "recipient")
        visible.forEachIndexed { index, name ->
            add(PaperDialogButton(PaperDialogActionId.of("player_$index"), text(name, WHITE), width = HALF_WIDTH) {
                select(it.player, draft.copy(contractor = name, contractorId = null))
            })
        }
    }
    val hint = text("По ").append(text("точному нику", EDIT)).append(text(" можно выбрать автора\nактивного объявления даже вне игры."))
    val help = panel(notice ?: hint)
    val pane = screen("recipient", "Выберите исполнителя", listOf(help), choices,
        if (names.isEmpty()) 1 else 2).copy(inputs = listOf(
        PaperDialogTextInput(contractorInput, text("Ник исполнителя"), draft.contractor.take(nameLength), 270, nameLength),
    ))
    return paged(pane, page, last, HALF_WIDTH) { ctx, target -> turn(ctx.player, typed(ctx), target) }
}

internal fun AgreementDialogLayout.form(
    draft: AgreementDraft, notice: Component?,
    review: (Player, AgreementDraft) -> Unit, change: (Player, AgreementDraft) -> Unit,
): PaperDialogScreen {
    val party = text("Исполнитель   ").append(text(draft.contractor, PERSON))
    val body = if (notice == null) panel(party) else panel(party, notice)
    return screen("form", "Условия договора", listOf(body), listOf(
        button("review", text("К проверке ›", EDIT), 0x10A018, HALF_WIDTH) { review(it.player, draft.capture(it)) },
        button("change", text("Сменить игрока ›", WHITE), 0x10A000, HALF_WIDTH) { change(it.player, draft.capture(it)) },
    ), columns = 2).copy(
        inputs = listOf(
            PaperDialogTextInput(termsId, text("Что нужно сделать  ·  до $MAX_TERMS символов"), draft.terms.take(MAX_TERMS), 284, MAX_TERMS),
            PaperDialogTextInput(paymentId, text("Оплата в монетах"), draft.payment.take(12), 284, 12),
            PaperDialogTextInput(penaltyId, text("Неустойка за опоздание  ·  необязательно"), draft.penalty.take(12), 284, 12),
        ),
        numberInputs = listOf(PaperDialogNumberRangeInput(daysId, text("Срок после второй подписи, дней"),
            1f, MAX_DAYS.toFloat(), draft.days.coerceIn(1, MAX_DAYS).toFloat(), step = 1f, width = 284)),
    )
}

package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import ru.arc.blokbank.BANK_MIN
import ru.arc.blokbank.BANK_TERM
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankView
import ru.arc.blokbank.bankPayout
import ru.arc.gui.DialogVillageFiller
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import kotlin.math.abs

private val amountInput = PaperDialogInputId.of("coins")
private const val MAX_INPUT = 24
private val wholeCoins = Regex("""[0-9]+|[0-9]{1,3}(?:[ \u00A0\u202F][0-9]{3})+""")

private fun parseCoins(raw: String): Int? {
    if (raw.length > MAX_INPUT) return null
    val value = raw.trim(' ', '\u00A0', '\u202F')
    return if (wholeCoins.matches(value)) value.filter { it in '0'..'9' }.toIntOrNull() else null
}

private fun BankDepositView.wouldChange(amount: Int) = amount != coins && amount * 100L != payoutMinor

internal fun BankView.canResize(term: BankDepositView) =
    !blocked && !overdue && term.plan in BankPlan.offers &&
        (BANK_MIN..(remainingCoins + term.coins)).any(term::wouldChange)

private fun BankPlan.cryptoRule() = text("При ").append(rate(minTermBps)).append(text(" или "))
    .append(rate(maxTermBps)).append(text(" сумма фиксируется."))

internal fun BankLayout.amounts(
    view: BankView, plan: BankPlan, custom: () -> Unit, choose: (Int) -> Unit,
): PaperDialogScreen {
    val max = view.remainingCoins
    val offers = BankPlan.AMOUNTS.filter { it <= max }
    val details = buildList {
        add("Ставка за сутки" to plan.range())
        add("Срок" to text("До $BANK_TERM суток", TIME))
        if (plan == BankPlan.CRYPTO) {
            add("Курс" to text("У каждого вклада свой", WARN))
            add("Фиксация суммы" to rate(plan.minTermBps).append(text(" или ")).append(rate(plan.maxTermBps)))
        }
        add("Можно внести" to coins(max * 100L))
    }
    return screen("amounts", plan.title, listOf(facts(*details.toTypedArray())), buildList {
        if (!view.canOpen) return@buildList
        val width = DialogVillageFiller.COMPACT
        offers.forEach { amount ->
            add(button("amount_$amount", coins(amount * 100L).append(text(" ›", WHITE)), 0xF9062, width) { choose(amount) })
        }
        add(button("custom", text("Своя сумма ›", PERSONAL), 0x10A018, width) { custom() })
        if (max !in offers) {
            add(button("amount_max", coins(max * 100L).append(text(" ›", WHITE)), 0xF9062, width) { choose(max) })
        }
        if (size % 2 != 0) add(DialogVillageFiller.compact(theme, "amount_landscape"))
    }, columns = 2)
}

/** Re-present invalid input in the same visit. Only the next screen can construct a payment. */
internal fun BankLayout.amountForm(
    view: BankView, plan: BankPlan, term: BankDepositView?,
    retry: (PaperDialogScreen, () -> PaperDialogScreen) -> Unit, choose: (Int) -> Unit,
): PaperDialogScreen {
    val limit = view.remainingCoins + (term?.coins ?: 0)
    val title = if (term == null) "Своя сумма" else "Изменить вклад №${view.numberOf(term)}"
    val field = text(if (term == null) "Сумма в целых монетах" else "Новая сумма в целых монетах", GOLD)
    var draft = ""
    fun form(error: Component?): PaperDialogScreen {
        val body = buildList {
            add(facts(*buildList {
                add("Вклад" to text(plan.title, WHITE))
                if (term != null) {
                    add("Внесено" to coins(term.coins * 100L))
                    add("Сейчас к выдаче" to coins(term.payoutMinor))
                }
                add("От" to coins(BANK_MIN * 100L))
                add("До" to coins(limit * 100L))
            }.toTypedArray()))
            if (error != null) add(prose(error))
        }
        val submit = button("review_amount", text("Проверить сумму ›", PERSONAL), 0x10A018) { context ->
            val raw = context.text(amountInput).orEmpty()
            draft = raw.take(MAX_INPUT)
            val amount = parseCoins(raw)
            val issue = when {
                amount == null -> text("Введите целую сумму цифрами.", RED)
                amount < BANK_MIN -> text("Минимум  ", RED).append(coins(BANK_MIN * 100L))
                amount > limit -> text("Максимум  ", RED).append(coins(limit * 100L))
                term != null && !term.wouldChange(amount) -> text("Укажите другую сумму вклада.", RED)
                else -> null
            }
            // A native snapshot would retain this error even after editing and returning from confirmation.
            if (issue != null) retry(form(issue)) { form(null) } else choose(requireNotNull(amount))
        }
        return screen(if (term == null) "custom" else "resize_amount", title, body, listOf(submit))
            .copy(inputs = listOf(PaperDialogTextInput(amountInput, field, draft, 258, MAX_INPUT)))
    }
    return form(null)
}

private fun BankLayout.quote(plan: BankPlan, amount: Int, term: BankDepositView? = null): List<PaperDialogBody> {
    val principal = amount * 100L
    val low = bankPayout(amount, plan.minTermBps)
    val high = bankPayout(amount, plan.maxTermBps)
    val facts = facts(*buildList {
        add("Вклад" to text(plan.title, GOLD))
        if (term == null) add("Из кошелька" to coins(principal))
        else {
            add("Сейчас к выдаче" to coins(term.payoutMinor))
            add("Новая сумма" to coins(principal))
            val debit = principal - term.payoutMinor
            add((if (debit > 0) "Из кошелька" else "В кошелёк") to coins(abs(debit)))
        }
        add("За сутки" to plan.range())
        add("Через $BANK_TERM суток" to coins(low).append(text(" — ")).append(coins(high)))
    }.toTypedArray())
    val rules = buildList {
        if (term != null) add(text("Начисления учтены. Срок начнётся заново.", TIME))
        if (plan == BankPlan.CRYPTO) {
            add(text("У каждого вклада свой случайный курс.", WARN))
            add(plan.cryptoRule())
        } else add(text("Проценты считаем от суммы вклада."))
        add(text("Забрать можно сразу. Считаем только полные сутки."))
        if (low < principal) add(text("Возможен убыток до ", RED).append(coins(principal - low)))
    }
    return listOf(facts, prose(*rules.toTypedArray()))
}

internal fun BankLayout.opening(
    view: BankView, plan: BankPlan, amount: Int, submit: (BankCommand.Open) -> Unit,
): PaperDialogScreen = screen("open", "Открыть вклад?", quote(plan, amount), listOf(
    button("commit_open", text("Внести ", GOOD).append(coins(amount * 100L)), 0xF9060, primary = true) {
        submit(BankCommand.Open(view.revision, plan, amount))
    }
))

internal fun BankLayout.resizing(
    view: BankView, term: BankDepositView, amount: Int, submit: (BankCommand.Resize) -> Unit,
): PaperDialogScreen {
    val debit = amount * 100L - term.payoutMinor
    val caption = text(if (debit > 0) "Добавить " else "Вернуть ", GOOD).append(coins(abs(debit)))
    return screen("resize", "Изменить вклад №${view.numberOf(term)}?", quote(term.plan, amount, term), listOf(
        button("commit_resize", caption, 0xF9060, primary = true) {
            submit(BankCommand.Resize(view.revision, term.id, term.payoutMinor, amount))
        }
    ))
}

package ru.arc.blokbank.ui

import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankLoan
import ru.arc.blokbank.BankView
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

internal fun BankLayout.creditButton(view: BankView, open: () -> Unit): PaperDialogButton {
    val loan = view.loan
    if (loan != null) {
        val label = text("Погасить ", if (view.overdue) WARN else WHITE)
            .append(coins(loan.repaymentMinor)).append(text(" ›", WHITE))
        val hint = if (view.overdue) text("Кредит просрочен.", RED) else text("Вернуть до  ").append(date(loan.dueAt))
        return button("repay", label, 0x10A018, hint = hint) { open() }
    }
    if (view.loanEligible) return button("borrow", text("Взять кредит ›", WHITE), 0x10A018) { open() }
    val caption = text("Кредит с ранга «Мастер»", WARN)
    val label = theme?.iconButtonLabel(caption, 206, 0x10A001) ?: caption
    return PaperDialogButton.decoration(PaperDialogActionId.of("credit_locked"), label, 206)
}

private fun fee() = text("${BankLoan.FEE_PERCENT}% один раз", GOLD)
private fun term() = text("${BankLoan.TERM_DAYS} суток", TIME)
private fun restrictions() = text("При просрочке нельзя открыть или изменить вклад.", WARN)

internal fun BankLayout.loans(choose: (Int) -> Unit): PaperDialogScreen =
    screen("loans", "Кредит", listOf(
        facts("Срок" to term(), "Переплата" to fee()),
        prose(text("Можно взять только один кредит."), restrictions()),
    ), BankLoan.AMOUNTS.map { amount ->
        row("loan_$amount", 0x10A018, text("Взять ", WHITE).append(coins(amount * 100L)),
            text("Вернуть ").append(coins(BankLoan.repayment(amount))).append(text(" ›", WHITE))) { choose(amount) }
    })

internal fun BankLayout.borrowing(view: BankView, amount: Int, submit: (BankCommand.Borrow) -> Unit): PaperDialogScreen {
    val principal = amount * 100L
    return screen("borrow", "Взять кредит?", listOf(
        facts("В кошелёк" to coins(principal), "Срок" to term(), "Переплата" to fee(),
            "Вернуть всего" to coins(BankLoan.repayment(amount))),
        prose(restrictions()),
    ), listOf(button("commit_borrow", text("Взять ", GOOD).append(coins(principal)), 0xF9060, primary = true) {
        submit(BankCommand.Borrow(view.revision, amount))
    }))
}

internal fun BankLayout.repayment(view: BankView, submit: (BankCommand.Repay) -> Unit): PaperDialogScreen {
    val loan = requireNotNull(view.loan)
    return screen("repay", "Погасить кредит?", buildList {
        add(facts("Получено" to coins(loan.coins * 100L), "Вернуть до" to date(loan.dueAt),
            "Из кошелька" to coins(loan.repaymentMinor)))
        if (view.overdue) add(prose(text("Кредит просрочен.", RED),
            text("Открытие и изменение вкладов пока недоступны.")))
    }, listOf(button("commit_repay", text("Погасить ", GOOD).append(coins(loan.repaymentMinor)), 0xF9060, primary = true) {
        submit(BankCommand.Repay(view.revision, loan.repaymentMinor))
    }))
}

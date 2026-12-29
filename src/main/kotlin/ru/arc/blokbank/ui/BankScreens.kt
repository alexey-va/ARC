package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import ru.arc.blokbank.BANK_LIMIT
import ru.arc.blokbank.BANK_SLOTS
import ru.arc.blokbank.BANK_TERM
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankMarket
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.paper.menu.PaperDialogScreen

internal fun BankLayout.home(
    view: BankView, notice: Component?, open: () -> Unit, select: (BankDepositView) -> Unit,
    statement: () -> Unit, news: () -> Unit,
): PaperDialogScreen {
    val count = view.deposits.size
    val capacity = when {
        count >= BANK_SLOTS -> text("Все места заняты.", WARN)
        !view.canOpen -> text("Внесён весь лимит  ", WARN).append(coins(BANK_LIMIT * 100L))
        else -> text("Можно внести ещё  ").append(coins(view.remainingCoins * 100L))
    }
    return screen("home", "БлокБанк", buildList {
        if (count == 0) {
            add(panel(text("Кассир", GOLD), text("— Сколько отложим? Забрать можно сразу.")))
            add(prose(text("До $BANK_SLOTS вкладов на общую сумму ").append(coins(BANK_LIMIT * 100L))))
            notice?.let { add(prose(it)) }
        } else {
            val header = text("Вклады  ", LIGHT).append(text("$count из $BANK_SLOTS", TIME)).append(text("     ")).append(capacity)
            add(prose(if (notice == null) header else notice.appendNewline().append(header), columnHeadings()))
        }
    }, buildList {
        view.deposits.forEachIndexed { index, term ->
            val number = index + 1
            val change = term.payoutMinor - term.coins * 100L
            val checking = term.checkUntil > 0
            val title = text("№$number  ", TIME).append(text(term.plan.title, if (checking) WARN else WHITE))
            val hint = text("Открыт  ").append(date(term.openedAt)).appendNewline()
                .append(text("К получению  ")).append(coins(term.payoutMinor)).appendNewline()
                .append(when {
                    checking -> text("Проверка по 115-ФЗ", WARN)
                    term.nextAt == 0L -> text("Срок истёк.", TIME)
                    else -> text("Следующий расчёт  ").append(date(term.nextAt))
                })
            add(row("deposit_$number", term.plan.icon, title, coins(change, signed = true).append(text(" ›", WHITE)),
                coins(term.coins * 100L), hint) { select(term) })
        }
        if (view.canOpen) {
            val caption = if (count == 0) "Открыть вклад ›" else "Открыть ещё один вклад ›"
            add(button("plans", text(caption, GOLD), 0xF9062, click = open))
        }
        add(button("statement", text("Моя выписка ›", PERSONAL), 0x10A01C, click = statement))
        add(button("news", text("Новости рынка ›", WHITE), 0x10A023, click = news))
    })
}

internal fun BankLayout.amounts(view: BankView, plan: BankPlan, choose: (Int) -> Unit): PaperDialogScreen {
    val offers = BankPlan.AMOUNTS.filter { it <= view.remainingCoins && view.canOpen }
    val columns = if (offers.size % 2 == 0 && offers.size > 1) 2 else 1
    return screen("amounts", plan.title, listOf(
        facts("Ставка за сутки" to plan.range(), "Срок" to text("До $BANK_TERM суток", TIME),
            "Остаток общего лимита" to coins(view.remainingCoins * 100L)),
        prose(text("Сколько внести?", GOLD))),
        offers.map { amount ->
            button("amount_$amount", coins(amount * 100L).append(text(" ›", WHITE)), 0xF9062,
                width = if (columns == 2) 143 else 206) { choose(amount) }
        }, columns = columns,
    )
}

internal fun BankLayout.opening(
    view: BankView, plan: BankPlan, amount: Int, submit: (BankCommand.Open) -> Unit,
): PaperDialogScreen {
    val principal = amount * 100L
    fun at(bps: Int) = principal + principal * bps * BANK_TERM / 10_000
    val low = at(plan.minBps)
    val high = at(plan.maxBps)
    val body = buildList {
        add(facts(
            "Вклад" to text(plan.title, GOLD),
            "Из кошелька" to coins(principal),
            "За полные сутки" to plan.range(),
            "Через $BANK_TERM суток" to coins(low).append(text(" — ")).append(coins(high)),
        ))
        val rules = text("Проценты считаем от суммы вклада.").appendNewline()
            .append(text("Можно закрыть раньше. Неполные сутки не считаются."))
        add(prose(if (low < principal) rules.appendNewline().append(text("Возможен убыток до ", RED))
            .append(coins(principal - low)) else rules))
    }
    return screen("open", "Открыть вклад?", body, listOf(
        button("commit_open", text("Внести ", GOOD).append(coins(principal)), 0xF9060, primary = true) {
            submit(BankCommand.Open(view.revision, plan, amount))
        }
    ))
}

internal fun BankView.numberOf(term: BankDepositView): Int =
    deposits.indexOfFirst { it.id == term.id }.also { require(it >= 0) } + 1

internal fun BankLayout.closing(
    view: BankView, term: BankDepositView, answer: String?, submit: (BankCommand.Close) -> Unit,
): PaperDialogScreen {
    val number = view.numberOf(term)
    return screen("close", "Закрыть вклад №$number?", buildList {
        answer?.let { add(panel(text("Проверка пройдена", GOOD), text(it))) }
        add(facts(
            "Вклад" to text(term.plan.title, GOLD),
            "Открыт" to date(term.openedAt),
            "Полных суток" to text("${term.days} из $BANK_TERM", TIME),
            "Внесено" to coins(term.coins * 100L),
            "Изменение" to coins(term.payoutMinor - term.coins * 100L, signed = true),
            "К получению" to coins(term.payoutMinor),
        ))
        val next = if (term.nextAt == 0L) text("Срок истёк. Сумма больше не меняется.", TIME)
            else text("Следующий расчёт  ").append(date(term.nextAt))
        val rates = term.ratesBps.map(::rate).reduceOrNull { a, b -> a.append(text("  ")).append(b) }
        if (rates == null) add(prose(next))
        else add(prose(text("Ставки по дням", GOLD), rates, next))
    }, listOf(
        button("commit_close", text("Забрать ", GOOD).append(coins(term.payoutMinor)), 0xF906C, primary = true) {
            submit(BankCommand.Close(view.revision, term.id, term.payoutMinor))
        }
    ))
}

/** History is stored as plain text. Restore white bitmap glyphs without parsing it as markup. */
private fun entry(line: String): Component {
    val parts = line.split("💰")
    return parts.drop(1).fold(text(parts.first())) { row, value -> row.append(text("💰", WHITE)).append(text(value)) }
}

internal fun BankLayout.statement(view: BankView) = screen("statement", "Моя выписка", buildList {
    add(facts(
        "Итог закрытых вкладов" to coins(view.earnedMinor, signed = true),
        "Репутация" to text("${view.reputation} из 100", TIME),
        "Проверок" to text(view.checks.toString(), WHITE),
    ))
    if (view.history.isEmpty()) add(prose(text("Операций пока нет.")))
    else add(panel(*view.history.map(::entry).toTypedArray()))
})

internal fun BankLayout.news(view: BankView): PaperDialogScreen {
    // Keep rates with the quoted bulletin even if the player leaves the dialog open over midnight.
    val market = BankMarket.entries.singleOrNull { it.headline == view.news }
    val rates = BankPlan.offers.map { plan ->
        plan.title to if (market != null) rate(market.rate(plan)) else plan.range()
    }
    return screen("news", "Новости рынка", listOf(
        panel(text("Сегодня на рынке", GOLD), text(view.news)),
        facts(*rates.toTypedArray()),
        prose(text("Завтра ставки могут измениться."),
            text("Банк берёт ставку в день расчёта.")),
    ))
}

internal fun BankLayout.problem(status: BankStatus, read: () -> Unit): PaperDialogScreen {
    val reason = when (status) {
        BankStatus.BUSY -> "Другая операция ещё идёт. Загляните чуть позже."
        BankStatus.INSUFFICIENT -> "В кошельке не хватает монет. Выберите меньшую сумму."
        BankStatus.STALE -> "Данные изменились. Проверьте сумму ещё раз."
        BankStatus.PENDING -> "Банк сверяет платёж. Не повторяйте операцию."
        BankStatus.LIMITED -> "Лимит вкладов или общей суммы исчерпан."
        else -> "Банк сейчас недоступен. Попробуйте позже."
    }
    return screen("home", "БлокБанк", listOf(prose(text(reason, if (status == BankStatus.PENDING) WARN else RED))),
        listOf(button("read", text("Проверить состояние ›", WHITE), 0x10A01C, click = read)))
}

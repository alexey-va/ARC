package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import ru.arc.blokbank.BANK_TERM
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankMarket
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.paper.menu.PaperDialogScreen

internal fun BankLayout.home(
    view: BankView, notice: Component?, deposit: () -> Unit, statement: () -> Unit, news: () -> Unit,
    event: (BankStory) -> Unit,
): PaperDialogScreen {
    val term = view.deposit
    val checking = view.checkUntil > 0
    return screen("home", "БлокБанк", buildList {
        notice?.let { add(prose(it)) }
        if (term == null) {
            add(panel(text("Кассир", GOLD), text("— Сколько отложим? Забрать можно сразу.")))
        } else {
            add(summary(term))
            add(prose(when {
                checking -> text("Перед закрытием идёт проверка по 115-ФЗ.", WARN)
                term.nextAt == 0L -> text("Срок истёк. Сумма больше не меняется.", TIME)
                else -> text("Следующий расчёт  ").append(date(term.nextAt))
            }))
        }
    }, buildList {
        when {
            term == null -> add(button("plans", text("Открыть вклад ›", GOLD), 0xF9062, click = deposit))
            checking -> add(button("check", text("Пройти проверку ›", WARN), 0xF9070, click = deposit))
            else -> add(button("close_offer", text("Закрыть вклад ›", GOLD), 0xF906C, click = deposit))
        }
        view.event?.let {
            val scene = BankStory.from(it)
            add(button("event", text(scene.title + " ›", TIME), 0x10A006, hint = text("Сценка без списаний.")) { event(scene) })
        }
        add(button("statement", text("Моя выписка ›", PERSONAL), 0x10A01C, click = statement))
        add(button("news", text("Новости рынка ›", WHITE), 0x10A023, click = news))
    })
}

private fun BankLayout.summary(term: BankDepositView) = facts(
    "Вклад" to text(term.plan.title, GOLD),
    "Полных суток" to text("${term.days} из $BANK_TERM", TIME),
    "Внесено" to coins(term.coins * 100L),
    "Изменение" to coins(term.payoutMinor - term.coins * 100L, signed = true),
    "К получению" to coins(term.payoutMinor),
)

internal fun BankLayout.amounts(plan: BankPlan, choose: (Int) -> Unit) = screen(
    "amounts", plan.title,
    listOf(facts("Ставка за сутки" to plan.range(), "Срок" to text("До $BANK_TERM суток", TIME)),
        prose(text("Сколько внести?", GOLD))),
    BankPlan.AMOUNTS.map { amount ->
        button("amount_$amount", coins(amount * 100L).append(text(" ›", WHITE)), 0xF9062, width = 143) { choose(amount) }
    }, columns = 2,
)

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

internal fun BankLayout.closing(
    view: BankView, answer: String?, submit: (BankCommand.Close) -> Unit,
): PaperDialogScreen {
    val term = requireNotNull(view.deposit)
    return screen("close", "Закрыть вклад?", buildList {
        answer?.let { add(panel(text("Проверка пройдена", GOOD), text(it))) }
        add(summary(term))
        if (term.nextAt > 0) add(prose(text("После закрытия начисления прекратятся.", WARN)))
    }, listOf(
        button("commit_close", text("Забрать ", GOOD).append(coins(term.payoutMinor)), 0xF906C, primary = true) {
            submit(BankCommand.Close(view.revision, term.payoutMinor))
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
    val rates = view.deposit?.ratesBps.orEmpty()
    if (rates.isNotEmpty()) add(prose(text("Ставки по дням", GOLD).appendNewline()
        .append(rates.map(::rate).reduce { a, b -> a.append(text("  ")).append(b) })))
    if (view.history.isEmpty()) add(prose(text("Операций пока нет.")))
    else add(panel(*view.history.map(::entry).toTypedArray()))
})

internal fun BankLayout.news(view: BankView): PaperDialogScreen {
    // Keep rates with the quoted bulletin even if the player leaves the dialog open over midnight.
    val market = BankMarket.entries.singleOrNull { it.headline == view.news }
    val rates = BankPlan.entries.map { plan ->
        plan.title to if (market != null) rate(market.rate(plan)) else plan.range()
    }
    return screen("news", "Новости рынка", listOf(
        panel(text("Сегодня на рынке", GOLD), text(view.news)),
        facts(*rates.toTypedArray()),
        prose(text("Ставка зависит от новостей в день расчёта."),
            text("Первый расчёт — через сутки после открытия.")),
    ))
}

internal fun BankLayout.problem(status: BankStatus, read: () -> Unit): PaperDialogScreen {
    val reason = when (status) {
        BankStatus.BUSY -> "Другая операция ещё идёт. Загляните чуть позже."
        BankStatus.INSUFFICIENT -> "В кошельке не хватает монет. Выберите меньшую сумму."
        BankStatus.STALE -> "Данные изменились. Проверьте сумму ещё раз."
        BankStatus.PENDING -> "Банк сверяет платёж. Не повторяйте операцию."
        BankStatus.LIMITED -> "Можно открыть один вклад на сумму из списка."
        else -> "Банк сейчас недоступен. Попробуйте позже."
    }
    return screen("home", "БлокБанк", listOf(prose(text(reason, if (status == BankStatus.PENDING) WARN else RED))),
        listOf(button("read", text("Проверить состояние ›", WHITE), 0x10A01C, click = read)))
}

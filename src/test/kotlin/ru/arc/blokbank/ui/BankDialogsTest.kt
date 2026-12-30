package ru.arc.blokbank.ui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.blokbank.BANK_LIMIT
import ru.arc.blokbank.BANK_MIN
import ru.arc.blokbank.BANK_SLOTS
import ru.arc.blokbank.BankCall
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankLoan
import ru.arc.blokbank.BankMarket
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.board.BoardReceipt
import ru.arc.board.ReceiptState
import ru.arc.board.money.BoardTransfer
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

class BankDialogsTest : FreeSpec({
    val ui = BankLayout(DialogDecoration.library())
    val plain = BankLayout(null)
    val context = mockk<PaperDialogClickContext>()
    val empty = BankView(4, emptyList(), "Ремонт моста.", 7, 0, 0L, emptyList())
    fun term(i: Int, plan: BankPlan = BankPlan.FARM, sum: Int = 500) = BankDepositView(
        plan, sum, sum * 100L, 0, 1800580000000L, emptyList(), UUID(0, i.toLong()), 1800493600000L, 0L)
    val pair = empty.copy(revision = 8, deposits = listOf(term(1), term(2)))
    val full = empty.copy(deposits = List(BANK_SLOTS) { term(it, BankPlan.offers[it]) })
    val debt = BankLoan(BoardReceipt(UUID(1, 2), UUID(3, 4), BoardTransfer.BANK_LOAN,
        1_000_000L, 1800493600000L, ReceiptState.CONFIRMED))
    val overdue = pair.copy(loan = debt, overdue = true)
    val ringing = pair.copy(call = BankCall(1_798_500_000_000L, 1, 2))
    val crypto = term(1, BankPlan.CRYPTO, 4_999_999).copy(payoutMinor = 899_999_820L,
        days = 2, nextAt = 0L, ratesBps = listOf(4000, 4000))
    val nearLimit = empty.copy(deposits = listOf(crypto))
    fun string(c: Component) = PlainTextComponentSerializer.plainText().serialize(c)
    fun body(s: PaperDialogScreen) = s.body.joinToString("\n") { string(it.text) }
    fun ids(s: PaperDialogScreen) = s.buttons.map { it.id.value }
    fun home(v: BankView) = ui.home(v, null, {}, {}, {}, {}, {}, {})
    fun click(s: PaperDialogScreen, id: String) = s.buttons.single { it.id.value == id }.onClick.handle(context)
    fun enter(s: PaperDialogScreen, raw: String?) {
        every { context.text(s.inputs.single().id) } returns raw
        click(s, "review_amount")
    }

    "the large vault emblem sits above the cashier even after closing the last deposit" {
        val mark = Character.toString(0xF9341)
        fun emblems(c: Component) = c.iterable(ComponentIteratorType.DEPTH_FIRST).filter { it.font()?.asString() == "arc:bank" }
        val closed = ui.home(empty, text("Вклад закрыт."), {}, {}, {}, {}, {}, {})
        for (screen in listOf(home(empty), closed)) {
            val greeting = screen.body.first().text
            val glyph = emblems(greeting).single()
            string(glyph) shouldBe mark
            glyph.color()?.value() shouldBe WHITE
            val rows = string(greeting).lines()
            rows.first().startsWith(mark) shouldBe true
            rows.indexOfFirst { "Кассир" in it } shouldBe 10
            screen.body.flatMap { emblems(it.text) }.size shouldBe 1
        }
        body(closed) shouldContain "Вклад закрыт."
        val heading = ui.screen("other", "БлокБанк").title
        val hidden = listOf(pair, full, empty.copy(call = ringing.call, blocked = true), empty.copy(loan = debt, overdue = true))
        for (view in hidden + empty) {
            val screen = home(view)
            screen.title shouldBe heading
            string(requireNotNull(screen.externalTitle)) shouldBe "БлокБанк"
            screen.buttons.flatMap { emblems(it.label) }.isEmpty() shouldBe true
            if (view != empty) screen.body.flatMap { emblems(it.text) }.isEmpty() shouldBe true
            val fallback = plain.home(view, null, {}, {}, {}, {}, {}, {})
            string(fallback.title) shouldBe "БлокБанк"
            fallback.body.flatMap { emblems(it.text) }.isEmpty() shouldBe true
            body(fallback).lines().first().isNotBlank() shouldBe true
            ids(fallback) shouldBe ids(screen)
        }
        val pending = ui.problem(BankStatus.PENDING) {}
        pending.title shouldBe heading
        pending.body.flatMap { emblems(it.text) }.isEmpty() shouldBe true
    }

    "six industries and crypto lead to a separate confirmation with the exact debit and risk" {
        var choice: BankPlan? = null
        var amount = 0
        val sent = mutableListOf<BankCommand>()
        val plans = ui.plans { choice = it }
        ids(plans) shouldBe listOf("plan_farm", "plan_forest", "plan_build", "plan_market", "plan_mine", "plan_port", "plan_crypto")
        click(plans, "plan_port")
        val amounts = ui.amounts(empty, requireNotNull(choice), {}) { amount = it }
        ids(amounts) shouldBe BankPlan.AMOUNTS.map { "amount_$it" } + listOf("custom", "amount_max")
        click(amounts, "amount_10000")
        val confirm = plain.opening(empty, requireNotNull(choice), amount) { sent += it }
        body(confirm) shouldContain "9 650💰 — 11 050💰"
        body(confirm) shouldContain "убыток до 350💰"
        string(confirm.buttons.single().label) shouldBe "Внести 10 000💰"
        sent.isEmpty() shouldBe true
        click(confirm, "commit_open")
        sent shouldBe listOf(BankCommand.Open(4, BankPlan.PORT, 10000))
        body(plain.opening(empty, BankPlan.FARM, 100) {}).contains("убыток") shouldBe false
        click(plans, "plan_crypto")
        choice shouldBe BankPlan.CRYPTO
        click(amounts, "amount_max")
        amount shouldBe BANK_LIMIT
        val max = plain.opening(empty, BankPlan.CRYPTO, amount) { sent += it }
        body(max) shouldContain "1 000 000💰 — 9 000 000💰"
        body(max) shouldContain "убыток до 4 000 000💰"
        body(max) shouldContain "При -80% или +80% сумма фиксируется."
        click(max, "commit_open")
        sent.last() shouldBe BankCommand.Open(4, BankPlan.CRYPTO, BANK_LIMIT)
    }

    "custom amounts keep invalid input and accept whole coins with grouped thousands only" {
        val chosen = mutableListOf<Int>()
        var custom = false
        click(ui.amounts(empty, BankPlan.FARM, { custom = true }) { chosen += it }, "custom")
        custom shouldBe true
        lateinit var form: PaperDialogScreen
        form = plain.amountForm(empty, BankPlan.FARM, null, { screen, _ -> form = screen }) { chosen += it }
        form.numberInputs.isEmpty() shouldBe true
        for (invalid in listOf(null, "", "0", "99", "5 000 001", "+100", "-100", "500.01", "5,000", "1e6",
            "1 00", "1 23 456", "99999999999999999999", "9".repeat(100))) {
            enter(form, invalid)
            form.id shouldBe "blokbank.custom"
            val field = form.inputs.single()
            field.initial shouldBe invalid.orEmpty().take(field.maxLength)
            form.body.size shouldBe 2
            chosen.isEmpty() shouldBe true
        }
        for (raw in listOf("100", "1234567", "1 234 567", "1\u00A0234\u00A0567", "1\u202f234\u202f567", " 5 000 000 ")) {
            enter(form, raw)
        }
        chosen shouldBe listOf(BANK_MIN, 1_234_567, 1_234_567, 1_234_567, 1_234_567, BANK_LIMIT)
        body(plain.opening(empty, BankPlan.FARM, 101) {}) shouldContain "101,70💰 — 103,12💰"
    }

    "selecting the second identical deposit binds both the inspection and new confirmation to its id" {
        val sent = mutableListOf<BankCommand>()
        var selected: BankDepositView? = null
        val home = plain.home(pair, null, {}, { selected = it }, {}, {}, {}, {})
        ids(home) shouldBe listOf("deposit_1", "deposit_2", "plans", "credit_locked", "statement", "news")
        string(home.buttons[0].label) shouldContain "№1  Фермы"
        string(home.buttons[1].label) shouldContain "№2  Фермы"
        click(home, "deposit_2")
        val term = requireNotNull(selected)
        term.id shouldBe pair.deposits[1].id
        val inspection = plain.inspection(pair, term) { sent += it }
        body(inspection) shouldContain "Вклад №2  Фермы"
        click(inspection, "answer_3")
        val fresh = pair.copy(revision = 9)
        val close = plain.closing(fresh, term, BankStory.CHECK.replies[3].second, {}) { sent += it }
        string(close.title) shouldContain "Вклад №2"
        body(close) shouldContain "Проверка пройдена"
        body(close) shouldContain string(date(term.openedAt))
        sent shouldBe listOf(BankCommand.Explain(8, term.id, 3))
        click(close, "commit_close")
        sent.last() shouldBe BankCommand.Close(9, term.id, 50000)
        ids(ui.problem(BankStatus.PENDING) {}) shouldBe listOf("read")
    }

    "slot and aggregate limits independently hide new deposits and oversize amounts" {
        ids(home(empty)) shouldBe listOf("plans", "credit_locked", "statement", "news")
        ids(home(full)) shouldBe (1..BANK_SLOTS).map { "deposit_$it" } + listOf("credit_locked", "statement", "news")
        ids(ui.amounts(full, BankPlan.FARM, {}) {}) shouldBe emptyList()
        val legacy = term(1, BankPlan.RISK, 10000)
        val old = empty.copy(deposits = listOf(legacy))
        ids(home(old)).contains("plans") shouldBe true
        val legacyCard = plain.closing(old, legacy, null, {}) {}
        body(legacyCard) shouldContain "Рискованный"
        ids(legacyCard) shouldBe listOf("commit_close")
        val almost = old.copy(deposits = listOf(legacy, term(2, sum = BANK_LIMIT - 12_500)))
        ids(ui.amounts(almost, BankPlan.FARM, {}) {}) shouldBe listOf("amount_100", "amount_1000", "custom", "amount_max")
        body(home(almost)) shouldContain string(coins(250000L))
        val atLimit = old.copy(deposits = listOf(legacy, term(2, sum = BANK_LIMIT - 10000)))
        ids(home(atLimit)).contains("plans") shouldBe false
        ids(ui.amounts(atLimit, BankPlan.MINE, {}) {}) shouldBe emptyList()
        ids(home(nearLimit)).contains("plans") shouldBe false
        body(home(nearLimit)) shouldContain "Остаток"
        val partial = empty.copy(deposits = listOf(term(1, sum = BANK_LIMIT - 1000)))
        val quick = ui.amounts(partial, BankPlan.PORT, {}) {}
        ids(quick) shouldBe listOf("amount_100", "amount_1000", "custom", "amount_landscape")
        string(quick.buttons.last().label) shouldContain Character.toString(0xF9091)
    }

    "resize accepts a new principal, accounts for the quoted payout and requires a separate confirmation" {
        val deposit = term(2, BankPlan.PORT, 10000).copy(payoutMinor = 1_010_000L)
        val view = pair.copy(deposits = listOf(term(1, sum = BANK_LIMIT - 20_000), deposit))
        val sent = mutableListOf<BankCommand>()
        var entered: Int? = null
        lateinit var form: PaperDialogScreen
        val card = ui.closing(view, deposit, null, {
            form = plain.amountForm(view, deposit.plan, deposit, { screen, _ -> form = screen }) { entered = it }
        }) { sent += it }
        click(card, "resize")
        body(form) shouldContain "20 000💰"
        for (invalid in listOf("99", "10000", "10100", "20 001")) {
            enter(form, invalid)
            entered shouldBe null
            form.inputs.single().initial shouldBe invalid
        }
        enter(form, "20 000")
        val more = plain.resizing(view, deposit, requireNotNull(entered)) { sent += it }
        body(more) shouldContain "Из кошелька  9 900💰"
        body(more) shouldContain "Срок начнётся заново."
        body(more) shouldContain "убыток до 700💰"
        sent.isEmpty() shouldBe true
        click(more, "commit_resize")
        sent.single() shouldBe BankCommand.Resize(8, deposit.id, deposit.payoutMinor, 20_000)
        val less = plain.resizing(nearLimit, crypto, 100) { sent += it }
        body(less) shouldContain "В кошелёк  8 999 898,20💰"
        string(less.buttons.single().label) shouldBe "Вернуть 8 999 898,20💰"
        click(less, "commit_resize")
        sent.last() shouldBe BankCommand.Resize(4, crypto.id, crypto.payoutMinor, 100)
        body(plain.closing(nearLimit, crypto, null, {}) {}) shouldContain "Сумма зафиксирована."
        ids(ui.closing(full, full.deposits.last(), null, {}) {}) shouldBe listOf("resize", "commit_close")
    }

    "only an eligible player can borrow and any borrower can repay the entire debt even when overdue" {
        val sent = mutableListOf<BankCommand>()
        val locked = plain.home(empty, null, {}, {}, {}, {}, { error("Unavailable") }, {})
        string(locked.buttons.single { it.id.value == "credit_locked" }.label) shouldContain "Мастер"
        click(locked, "credit_locked")
        val eligible = empty.copy(loanEligible = true)
        ids(home(eligible)).contains("borrow") shouldBe true
        var choice = 0
        val loans = plain.loans { choice = it }
        ids(loans) shouldBe listOf("loan_1000", "loan_5000", "loan_10000")
        for (amount in BankLoan.AMOUNTS) {
            click(loans, "loan_$amount")
            val confirm = plain.borrowing(eligible, choice) { sent += it }
            body(confirm) shouldContain "5% один раз"
            body(confirm) shouldContain "7 суток"
            body(confirm) shouldContain string(coins(BankLoan.repayment(amount)))
            sent.isEmpty() shouldBe true
            click(confirm, "commit_borrow")
            sent.removeAt(0) shouldBe BankCommand.Borrow(eligible.revision, amount)
        }
        val current = eligible.copy(loan = debt)
        ids(home(current)) shouldBe listOf("plans", "repay", "statement", "news")
        ids(home(overdue)) shouldBe listOf("deposit_1", "deposit_2", "repay", "statement", "news")
        ids(ui.closing(overdue, overdue.deposits.last(), null, {}) {}) shouldBe listOf("commit_close")
        val pay = plain.repayment(overdue) { sent += it }
        body(pay) shouldContain "Кредит просрочен."
        body(pay) shouldContain string(date(debt.dueAt))
        string(pay.buttons.single().label) shouldBe "Погасить 10 500💰"
        sent.isEmpty() shouldBe true
        click(pay, "commit_repay")
        sent.single() shouldBe BankCommand.Repay(8, 1_050_000L)
    }

    "a call leaves deposits accessible during grace and only allows answers, repayment and statements once blocked" {
        var answered = 0
        var repaid = 0
        var statement = 0
        val grace = home(ringing)
        ids(grace).containsAll(listOf("deposit_2", "plans", "answer_call")) shouldBe true
        val blocked = ringing.copy(blocked = true, loanEligible = true)
        ids(home(blocked)) shouldBe listOf("answer_call", "statement")
        ids(ui.closing(blocked, blocked.deposits.last(), null, {}) {}) shouldBe emptyList()
        val screen = plain.home(blocked.copy(loan = debt), null, {}, {}, { statement++ }, {}, { repaid++ }, { answered++ })
        body(screen) shouldContain "Счёт на проверке по 115-ФЗ"
        ids(screen) shouldBe listOf("answer_call", "repay", "statement")
        ids(screen).forEach { click(screen, it) }
        listOf(answered, repaid, statement) shouldBe listOf(1, 1, 1)
    }

    "bulletin rates cover all industries without suggesting discontinued plans" {
        for (day in BankMarket.entries) {
            val today = body(plain.news(empty.copy(news = day.headline)))
            for (plan in BankPlan.sectors) today shouldContain "${plan.title}  ${string(rate(day.rate(plan)))}"
            today.contains(BankPlan.CRYPTO.title) shouldBe false
            today.contains("…") shouldBe false
            today.contains(BankPlan.SAFE.title) shouldBe false
        }
        body(plain.news(empty)) shouldContain "+0,1% … +0,3%"
    }

    "the three cashier scenes and the phone demo stay separate from the wallet" {
        val scenes = mutableListOf<BankStory>()
        var calls = 0
        val demo = ui.demo(null, { calls++ }) { scenes += it }
        ids(demo).forEach { click(demo, it) }
        calls shouldBe 1
        scenes shouldBe listOf(BankStory.CHECK, BankStory.CARD, BankStory.MISTAKE)
        for (scene in BankStory.entries) {
            val answers = mutableListOf<Int>()
            val dialog = ui.story(scene) { answers += it }
            dialog.inputs.isEmpty() shouldBe true
            dialog.numberInputs.isEmpty() shouldBe true
            ids(dialog).forEach { click(dialog, it) }
            answers shouldBe scene.replies.indices.toList()
            scene.replies.all { it.second.isNotBlank() } shouldBe true
        }
    }

    "every action fits with its pack icon, including the long amount and conditional choices" {
        val screens = listOf(home(empty), home(full), home(nearLimit), home(overdue), home(ringing),
            home(ringing.copy(blocked = true)), home(empty.copy(loanEligible = true)), ui.demo(null, {}) {}, ui.plans {},
            ui.amounts(empty, BankPlan.PORT, {}) {}, ui.amountForm(empty, BankPlan.PORT, null, { _, _ -> }) {},
            ui.opening(empty, BankPlan.CRYPTO, BANK_LIMIT) {}, ui.closing(nearLimit, crypto, null, {}) {},
            ui.resizing(nearLimit, crypto, BANK_MIN) {}, ui.loans {}, ui.repayment(overdue) {}, ui.borrowing(empty, 10000) {},
            ui.problem(BankStatus.PENDING) {}) + BankStory.entries.map { ui.story(it) {} }
        screens.forEach { screen ->
            screen.buttons.forEach { button ->
                button.closeDialogBeforeAction shouldBe false
                button.label.iterable(ComponentIteratorType.DEPTH_FIRST).count {
                    it.font()?.asString() == "arc:dialog_button_icons"
                } shouldBe 1
            }
        }
        string(coins(-1)) shouldBe "−0,01💰"
        string(coins(10005)) shouldBe "100,05💰"
    }
})

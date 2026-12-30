package ru.arc.blokbank

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import ru.arc.board.BoardNotices
import ru.arc.board.BoardReconciliation
import ru.arc.board.BoardReceipt
import ru.arc.board.ReceiptState
import ru.arc.board.agreements.AgreementBook
import ru.arc.board.money.BoardTransfer
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferEvidence
import ru.arc.board.money.TransferStatus
import ru.arc.redis.InMemoryRedis
import ru.arc.util.Common
import java.util.UUID
import java.util.concurrent.CompletableFuture

class BankBookTest : StringSpec({
    "seven full days at most, simple signed interest and exact minor units for every offer" {
        val id = UUID.randomUUID()
        for (plan in BankPlan.entries - BankPlan.CRYPTO) for (coins in if (plan in BankPlan.offers) BankPlan.AMOUNTS else BankPlan.historicalAmounts) {
            val term = BankDeposit.open(plan, coins, BANK_NOW)
            term.validate()
            term.payout(BANK_NOW + BANK_DAY - 1) shouldBe coins * 100L
            term.view(BANK_NOW + BANK_DAY, id, 0).days shouldBe 1
            term.view(BANK_NOW + BANK_DAY * 80, id, 0) shouldBe term.view(BANK_NOW + BANK_DAY * 7, id, 0)
            term.view(BANK_NOW + BANK_DAY * 7, id, 0).nextAt shouldBe 0L
            term.rates.forEachIndexed { index, rate ->
                rate shouldBe BankMarket.at(BANK_NOW + BANK_DAY * (index + 1)).rate(plan)
            }
        }
        val term = BankDeposit(BankPlan.RISK, 10000, BANK_NOW, List(7) { -50 })
        term.payout(BANK_NOW + 7 * BANK_DAY) shouldBe 965000L
        term.copy(rates = List(7) { 150 }).payout(BANK_NOW + 7 * BANK_DAY) shouldBe 1105000L
        val smallest = BankDeposit(BankPlan.SAFE, 100, BANK_NOW, List(7) { 12 })
        smallest.payout(BANK_NOW + BANK_DAY) shouldBe 10012L
    }

    "sectors keep the three historical risk budgets but respond differently to one bulletin" {
        BankPlan.offers.size shouldBe 7
        BankPlan.sectors.map { it.rates.toList() }.distinct().size shouldBe 6
        for ((old, sectors) in listOf(
            BankPlan.SAFE to listOf(BankPlan.FARM, BankPlan.FOREST),
            BankPlan.TRADE to listOf(BankPlan.BUILD, BankPlan.MARKET),
            BankPlan.RISK to listOf(BankPlan.MINE, BankPlan.PORT),
        )) for (sector in sectors) {
            BankMarket.entries.map { it.rate(sector) }.sorted() shouldBe old.rates.sorted()
        }
        BankMarket.REPAIRS.rate(BankPlan.BUILD) shouldBe 70
        BankMarket.REPAIRS.rate(BankPlan.MARKET) shouldBe 0
        BankMarket.REPAIRS.rate(BankPlan.MINE) shouldBe -30
        BankMarket.REPAIRS.rate(BankPlan.PORT) shouldBe 130
    }

    "open and close after reconnect, preserving the accepted rate and rechecking the quote" {
        val f = BankFixture()
        f.view().revision shouldBe 0L
        f.run(BankCommand.Open(0, BankPlan.FARM, 99)).status shouldBe BankStatus.LIMITED
        for (old in BankPlan.entries - BankPlan.offers.toSet()) {
            f.run(BankCommand.Open(0, old, 100)).status shouldBe BankStatus.LIMITED
        }
        val start = f.open()
        start.history.single() shouldBe "Открыт вклад «Фермы» · 1 000💰"
        f.run(BankCommand.Open(0, BankPlan.MINE, 10000)).status shouldBe BankStatus.STALE
        f.now += BANK_DAY
        f.run(start.close()).status shouldBe BankStatus.STALE
        val today = f.view()
        val payout = today.deposits.single().payoutMinor
        val final = f.run(today.close())
        final.status shouldBe BankStatus.CLOSED
        final.view!!.earnedMinor shouldBe payout - 100000L
        final.view.reputation shouldBe 1
        final.view.deposits shouldBe emptyList()
        final.view.history.size shouldBe 2
        f.run(today.close()).status shouldBe BankStatus.STALE
        f.calls shouldBe listOf(-100000L, payout)
    }

    "identical deposits have separate receipts, schedules and withdrawals even in the same millisecond" {
        val f = BankFixture()
        val first = f.open().deposits.single()
        val pair = f.open()
        val second = pair.deposits.last()
        first.copy(id = second.id) shouldBe second
        (first.id == second.id) shouldBe false
        f.now += BANK_DAY / 2
        val three = f.open(BankPlan.MINE, 500)
        val third = three.deposits.last()
        f.now += BANK_DAY / 2
        val today = f.view()
        today.deposits.map { it.days } shouldBe listOf(1, 1, 0)
        val paid = today.deposits[1].payoutMinor
        val left = f.run(today.close(1)).view!!
        left.deposits.map { it.id } shouldBe listOf(first.id, third.id)
        left.earnedMinor shouldBe paid - 100000L
        f.run(today.close(1)).status shouldBe BankStatus.STALE
        f.run(BankCommand.Close(left.revision, second.id, paid)).status shouldBe BankStatus.STALE
        f.run(BankCommand.Close(left.revision, third.id, paid)).status shouldBe BankStatus.STALE
        f.calls shouldBe listOf(-100000L, -100000L, -50000L, paid)
        f.run(left.close(1)).view!!.deposits.single().id shouldBe first.id
    }

    "slots and aggregate cap are checked before debiting and restored only on successful return" {
        val f = BankFixture()
        for (sector in BankPlan.sectors) f.open(sector, 100)
        val full = f.view()
        full.deposits.size shouldBe BANK_SLOTS
        full.canOpen shouldBe false
        f.run(BankCommand.Open(full.revision, BankPlan.FARM, 100)).status shouldBe BankStatus.LIMITED
        f.calls.size shouldBe 6
        f.run(full.close(3)).view!!.canOpen shouldBe true
        f.open(BankPlan.MARKET, 100).deposits.size shouldBe 6
        val g = BankFixture()
        g.open(BankPlan.MARKET, 10000)
        val both = g.open(BankPlan.MINE, BANK_LIMIT - 10000)
        both.remainingCoins shouldBe 0
        g.run(BankCommand.Open(both.revision, BankPlan.FARM, 100)).status shouldBe BankStatus.LIMITED
        g.calls.size shouldBe 2
        g.run(both.close()).view!!.remainingCoins shouldBe 10000
    }

    "a check holds only the selected deposit and cannot be answered through a different id" {
        val f = BankFixture()
        f.open()
        val both = f.open(BankPlan.PORT, 100)
        f.roll = 0
        val checked = f.run(both.close(1)).view!!
        checked.deposits.map { it.checkUntil } shouldBe listOf(0L, f.now + 120000)
        f.run(BankCommand.Explain(checked.revision, checked.deposits.first().id, 1)).status shouldBe BankStatus.STALE
        f.roll = 99
        val held = f.run(checked.close()).view!!
        held.deposits.single().id shouldBe both.deposits.last().id
        f.run(held.close()).status shouldBe BankStatus.CHECK
        val clear = f.run(held.explain(1)).view!!
        f.calls shouldBe listOf(-100000L, -10000L, 100000L)
        f.run(clear.close()).status shouldBe BankStatus.CLOSED
        f.draws shouldBe 2
    }

    "whole coin quotations use long arithmetic throughout the five million limit" {
        val f = BankFixture()
        for (invalid in listOf(Int.MIN_VALUE, -1, 0, 99, BANK_LIMIT + 1, Int.MAX_VALUE)) {
            f.run(BankCommand.Open(0, BankPlan.CRYPTO, invalid)).status shouldBe BankStatus.LIMITED
        }
        f.calls shouldBe emptyList()
        val full = f.open(BankPlan.CRYPTO, 5_000_000)
        full.canOpen shouldBe false
        f.run(full.close()).status shouldBe BankStatus.CLOSED
        f.calls shouldBe listOf(-500_000_000L, 500_000_000L)
        bankPayout(5_000_000, 8_000) shouldBe 900_000_000L
        bankPayout(5_000_000, -8_000) shouldBe 100_000_000L
        bankPayout(12345, 28) shouldBe 1237956L
        bankPayout(12345, -28) shouldBe 1231044L
        f.open(BankPlan.FARM, 4_999_901).canOpen shouldBe false
    }

    "each of the 78125 crypto paths stops symmetrically before loss of the principal" {
        var net = 0L
        var hits = 0
        repeat(78_125) { index ->
            var path = index
            val schedule = BankCrypto.schedule { (path % 5).also { path /= 5 } }
            BankCrypto.validate(schedule)
            val delta = schedule.sum()
            check(delta in -8000..8000)
            if (kotlin.math.abs(delta) == 8000) hits++
            net += delta
        }
        hits shouldBe 43248
        net shouldBe 0L
        for (side in listOf(-1, 1)) {
            val term = BankDeposit(BankPlan.CRYPTO, BANK_LIMIT, BANK_NOW, BankCrypto.schedule { if (side > 0) 4 else 0 })
            term.rates shouldBe listOf(4000 * side, 4000 * side, 0, 0, 0, 0, 0)
            term.view(BANK_NOW, UUID.randomUUID(), 0).ratesBps shouldBe emptyList()
            val fixed = term.view(BANK_NOW + 2 * BANK_DAY, UUID.randomUUID(), 0)
            fixed.nextAt shouldBe 0L
            term.payout(BANK_NOW + 7 * BANK_DAY) shouldBe fixed.payoutMinor
            shouldThrowAny { term.copy(rates = List(7) { side * 4000 }).validate() }
        }
        shouldThrowAny { BankMarket.GLUT.rate(BankPlan.CRYPTO) }
    }

    "a full portfolio can change one amount, settling prior interest once without backdating the new principal" {
        val f = BankFixture()
        f.open(BankPlan.FARM, 12_345)
        repeat(5) { f.open(BankPlan.PORT, 100) }
        val original = f.view()
        val first = original.deposits.first()
        fun value(v: BankView, coins: Int) = BankCommand.Resize(v.revision, v.deposits.first().id, v.deposits.first().payoutMinor, coins)
        f.run(value(original, 4_999_501)).status shouldBe BankStatus.LIMITED
        f.run(value(original, Int.MAX_VALUE)).status shouldBe BankStatus.LIMITED
        f.now += BANK_DAY
        f.run(value(original, 150)).status shouldBe BankStatus.STALE
        val before = f.view()
        val accrued = before.deposits.first().payoutMinor
        val resize = value(before, 4_999_500)
        val enlarged = f.run(resize)
        enlarged.status shouldBe BankStatus.RESIZED
        val result = enlarged.view!!
        result.remainingCoins shouldBe 0
        result.deposits.drop(1) shouldBe before.deposits.drop(1)
        result.earnedMinor shouldBe accrued - first.payoutMinor
        result.deposits.first().payoutMinor shouldBe 499_950_000L
        result.deposits.first().days shouldBe 0
        f.calls.last() shouldBe accrued - 499_950_000L
        f.run(resize).status shouldBe BankStatus.STALE
        f.roll = 0
        val reducing = value(result, 150)
        val held = f.run(reducing)
        held.status shouldBe BankStatus.CHECK
        val checked = held.view!!
        f.run(value(checked, 151)).status shouldBe BankStatus.CHECK
        f.calls.size shouldBe 7
        f.now += 120_000L
        val reduced = f.run(value(f.view(), 150)).view!!
        reduced.deposits.first().coins shouldBe 150
        f.calls.last() shouldBe 499_935_000L
        f.status = TransferStatus.INSUFFICIENT
        f.run(value(reduced, 1000)).status shouldBe BankStatus.INSUFFICIENT
        f.view().deposits shouldBe reduced.deposits
    }

    "a loan is rank gated at issue, never doubled and remains repayable after demotion or expiry" {
        val f = BankFixture()
        f.view().loanEligible shouldBe false
        val borrow = BankCommand.Borrow(0, 10_000)
        f.run(borrow).status shouldBe BankStatus.INELIGIBLE
        f.eligible = true
        f.run(borrow.copy(coins = 10001)).status shouldBe BankStatus.INELIGIBLE
        f.view().loanEligible shouldBe true
        val taken = f.run(borrow)
        taken.status shouldBe BankStatus.BORROWED
        val loan = taken.view!!.loan!!
        loan.coins shouldBe 10_000
        loan.repaymentMinor shouldBe 1_050_000L
        f.run(borrow).status shouldBe BankStatus.STALE
        f.run(borrow.copy(revision = f.view().revision)).status shouldBe BankStatus.INELIGIBLE
        f.calls shouldBe listOf(1_000_000L)
        f.eligible = false
        val active = f.open(BankPlan.FARM, 1234)
        f.now = loan.dueAt - 1
        f.view().overdue shouldBe false
        f.now++
        val overdue = f.view()
        overdue.overdue shouldBe true
        overdue.canOpen shouldBe false
        f.run(BankCommand.Open(active.revision, BankPlan.PORT, 100)).status shouldBe BankStatus.OVERDUE
        f.run(BankCommand.Resize(active.revision, active.deposits.first().id, 123400L, 150)).status shouldBe BankStatus.OVERDUE
        f.run(overdue.close()).status shouldBe BankStatus.CLOSED
        val repay = BankCommand.Repay(f.view().revision, loan.repaymentMinor)
        f.run(repay.copy(repaymentMinor = 1)).status shouldBe BankStatus.STALE
        f.status = TransferStatus.INSUFFICIENT
        f.run(repay).status shouldBe BankStatus.INSUFFICIENT
        f.view().loan shouldBe loan
        f.status = TransferStatus.CONFIRMED
        val paid = f.run(repay.copy(revision = f.view().revision))
        paid.status shouldBe BankStatus.REPAID
        paid.view!!.loan shouldBe null
        paid.view.canOpen shouldBe true
        f.calls.last() shouldBe -1_050_000L
        f.run(repay).status shouldBe BankStatus.STALE
    }

    "an unknown issue, repayment or resize is reconciled from the original quote only once" {
        for (kind in listOf("borrow", "repay", "resize")) for (applied in listOf(true, false)) {
            val f = BankFixture().also { it.eligible = true }
            val issue = BankCommand.Borrow(0, 5000)
            val cmd = when (kind) {
                "borrow" -> issue
                "repay" -> BankCommand.Repay(f.run(issue).view!!.revision, 525000L)
                else -> f.open().let { BankCommand.Resize(it.revision, it.deposits.single().id, 100000L, 1_999_101) }
            }
            f.status = TransferStatus.UNKNOWN
            f.run(cmd).status shouldBe BankStatus.PENDING
            val count = f.calls.size
            val receipt = f.backend().records.read(f.id)!!.pending!!
            f.now += BANK_DAY
            f.run(cmd).status shouldBe BankStatus.PENDING
            val recovery = BoardReconciliation(BoardNotices(f.redis, f.wallet), AgreementBook(f.redis, f.wallet), f.backend()) { f.now }
            val decision = BoardReconciliation.Resolution("blokbank", f.id, receipt.operation, applied, "checked-3")
            recovery.apply(decision) shouldBe true
            recovery.apply(decision) shouldBe false
            val view = f.view()
            when (kind) {
                "borrow" -> (view.loan != null) shouldBe applied
                "repay" -> (view.loan == null) shouldBe applied
                else -> view.deposits.single().coins shouldBe if (applied) 1_999_101 else 1000
            }
            f.calls.size shouldBe count
        }
    }

    "short visits do not create an account, and the first call needs neither money nor a deposit" {
        val f = BankFixture()
        val calls = BankCalls(f.redis, f.backend()) { f.now }
        val invalid = UUID.randomUUID()
        val ids = listOf(invalid, f.id, f.id)
        f.redis.saveMapEntries(BANK_KEY, invalid.toString(), "{}").join()
        calls.due(ids) { true } shouldBe emptyList()
        f.now += 299_999
        calls.due(ids) { true } shouldBe emptyList()
        calls.due(emptyList()) { true } shouldBe emptyList()
        f.now++
        calls.due(ids) { true } shouldBe emptyList()
        f.now += 300_000
        calls.due(ids) { false } shouldBe emptyList()
        f.backend().records.read(f.id) shouldBe null
        val (id, call) = calls.due(ids) { true }.single()
        id shouldBe f.id
        call.startedAt shouldBe f.now
        call.message(f.now) shouldBe "Проверка счёта. Осталось 48 ч."
        f.view().call shouldBe call
        f.view().deposits shouldBe emptyList()
        f.calls shouldBe emptyList()
        // The second server and the original worker share the same five-minute deadline.
        val next = BankCalls(f.redis, f.backend()) { f.now }
        val revision = f.view().revision
        f.now += 299_999
        next.due(ids) { true } shouldBe emptyList()
        calls.due(ids) { true } shouldBe emptyList()
        f.now++
        next.due(ids) { true }.single() shouldBe (id to call)
        calls.due(ids) { true } shouldBe emptyList()
        f.view().revision shouldBe revision
        f.run(BankCommand.Answer(revision, 0, 0)).status shouldBe BankStatus.ANSWERED
        f.now += 300_000
        val resumed = calls.due(ids) { true }.single().second
        resumed shouldBe call.copy(step = 1)
        resumed.message(f.now) shouldBe "Вопрос 2 из 5. Осталось 47 ч 50 мин."
        f.calls shouldBe emptyList()
    }

    "two workers reading the same empty account reserve just one call and never race a payment" {
        val f = BankFixture()
        val left = BankCalls(f.redis, f.backend()) { f.now }
        val right = BankCalls(f.redis, f.backend()) { f.now }
        val ids = listOf(f.id)
        left.due(ids) { true } shouldBe emptyList()
        right.due(ids) { true } shouldBe emptyList()
        f.now += 300_000
        coroutineScope {
            val read = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val first = async { left.due(ids) { read.complete(Unit); resume.await(); true } }
            read.await()
            val winner = right.due(ids) { true }.single()
            resume.complete(Unit)
            first.await() shouldBe emptyList()
            f.view().call shouldBe winner.second
        }
        f.now += 300_000
        f.status = TransferStatus.UNKNOWN
        val attempt = BankCommand.Open(f.view().revision, BankPlan.FARM, 100)
        f.run(attempt).status shouldBe BankStatus.PENDING
        val pending = f.backend().records.read(f.id)
        left.due(ids) { true } shouldBe emptyList()
        right.due(ids) { true } shouldBe emptyList()
        f.backend().records.read(f.id) shouldBe pending
        f.calls shouldBe listOf(-10_000L)
    }

    "a loan alone is enough and resuming a legacy call does not move its original deadline" {
        val f = BankFixture().also { it.eligible = true }
        f.run(BankCommand.Borrow(0, 1000)).status shouldBe BankStatus.BORROWED
        val calls = BankCalls(f.redis, f.backend()) { f.now }
        calls.due(listOf(f.id)) { true } shouldBe emptyList()
        f.now += 300_000
        val call = calls.due(listOf(f.id)) { true }.single().second
        f.open()
        f.run(f.view().close()).status shouldBe BankStatus.CLOSED
        f.view().call shouldBe call
        f.view().deposits shouldBe emptyList()
        val current = f.backend().records.read(f.id)!!
        f.save(bankCodec.encode(current.copy(nextCallAt = 0)))
        val restarted = BankCalls(f.redis, f.backend()) { f.now }
        f.now += 120_000L
        restarted.due(listOf(f.id)) { true } shouldBe emptyList()
        f.view().blocked shouldBe false
        f.now = call.startedAt + 2 * BANK_DAY - 1
        restarted.due(listOf(f.id)) { true }.single().second shouldBe call
        call.message(f.now) shouldBe "Проверка счёта. Осталось 1 мин."
        f.view().blocked shouldBe false
        f.now++
        call.message(f.now) shouldBe "Операции по счёту приостановлены."
        f.view().blocked shouldBe true
        f.run(BankCommand.Open(f.view().revision, BankPlan.FARM, 100)).status shouldBe BankStatus.BLOCKED
    }

    "after 48 hours only five valid answers lift the hold, without a payment or an immediate new call" {
        val f = BankFixture().also { it.eligible = true }
        val calls = BankCalls(f.redis, f.backend()) { f.now }
        val ids = listOf(f.id)
        f.run(BankCommand.Borrow(0, 1000))
        f.open()
        calls.due(ids) { true } shouldBe emptyList()
        f.now += 300_000
        val call = calls.due(ids) { true }.single().second
        val revision = f.view().revision
        f.now += 2 * BANK_DAY - 1
        f.view().blocked shouldBe false
        f.now++
        val locked = f.view()
        locked.blocked shouldBe true
        f.run(locked.close()).status shouldBe BankStatus.BLOCKED
        f.run(BankCommand.Open(revision, BankPlan.FARM, 100)).status shouldBe BankStatus.BLOCKED
        f.run(BankCommand.Repay(revision, 105000L)).status shouldBe BankStatus.REPAID
        val count = f.calls.size
        for (step in 0 until BANK_CALL_STEPS) {
            val resume = f.view()
            resume.call shouldBe call.copy(step = step)
            val answer = BankCommand.Answer(resume.revision, step, step % 3)
            f.run(answer.copy(answer = 4)).status shouldBe BankStatus.STALE
            f.run(answer.copy(answer = -1)).status shouldBe BankStatus.STALE
            f.run(answer.copy(step = step + 1)).status shouldBe BankStatus.STALE
            val mistake = f.run(answer.copy(answer = 3))
            mistake.status shouldBe BankStatus.WRONG_ANSWER
            mistake.view shouldBe resume
            f.view() shouldBe resume
            f.run(answer).status shouldBe BankStatus.ANSWERED
            f.run(answer).status shouldBe BankStatus.STALE
        }
        f.view().blocked shouldBe false
        f.view().call shouldBe null
        f.calls.size shouldBe count
        f.now += BANK_DAY - 1
        calls.due(ids) { true } shouldBe emptyList()
        f.now++
        val again = calls.due(ids) { true }.single().second
        f.run(f.view().close()).status shouldBe BankStatus.CLOSED
        f.view().call shouldBe again
    }

    "the largest account recovers a pending resize without losing the outstanding loan or call" {
        val f = BankFixture().also { it.eligible = true }
        f.run(BankCommand.Borrow(0, 10000))
        repeat(6) { f.open(BankPlan.CRYPTO, 800000) }
        val calls = BankCalls(f.redis, f.backend()) { f.now }
        calls.due(listOf(f.id)) { true } shouldBe emptyList()
        f.now += 300_000L
        calls.due(listOf(f.id)) { true }.size shouldBe 1
        val before = f.view()
        f.status = TransferStatus.UNKNOWN
        val last = before.deposits.last()
        val resize = BankCommand.Resize(before.revision, last.id, last.payoutMinor, 1_000_000)
        f.run(resize).status shouldBe BankStatus.PENDING
        val held = f.backend().records.read(f.id)!!
        held.opening!!.coins shouldBe 1_000_000
        held.withdrawing shouldBe last.id
        val receipt = held.pending!!
        bankCodec.decode(bankCodec.encode(held)) shouldBe held
        shouldThrowAny { bankCodec.encode(held.copy(pending = receipt.copy(amountMinor = -1))) }
        shouldThrowAny { bankCodec.encode(held.copy(call = held.call!!.copy(step = BANK_CALL_STEPS))) }
        shouldThrowAny { bankCodec.encode(held.copy(loan = BankLoan(held.loan!!.receipt.copy(amountMinor = 1)))) }
        val recovered = held.settled(receipt.copy(state = ReceiptState.CONFIRMED))
        f.save(bankCodec.encode(recovered))
        val after = f.view()
        after.remainingCoins shouldBe 0
        after.loan shouldBe before.loan
        after.call shouldBe before.call
        after.deposits.dropLast(1) shouldBe before.deposits.dropLast(1)
        after.deposits.last().coins shouldBe 1_000_000
    }

    "a call completed before the deadline never holds the account" {
        val f = BankFixture()
        f.open()
        val messages = BankCalls(f.redis, f.backend()) { f.now }
        messages.due(listOf(f.id)) { true } shouldBe emptyList()
        f.now += 300_000
        messages.due(listOf(f.id)) { true }.single()
        repeat(BANK_CALL_STEPS) { n ->
            val view = f.view()
            f.run(BankCommand.Answer(view.revision, n, 2)).status shouldBe BankStatus.ANSWERED
        }
        f.now += 300_000L
        messages.due(listOf(f.id)) { true } shouldBe emptyList()
        f.view().blocked shouldBe false
        f.run(f.view().close()).status shouldBe BankStatus.CLOSED
        f.calls shouldBe listOf(-100000L, 100000L)
    }

    "portfolio records written before reinvestment and credit remain readable by the real store" {
        val f = BankFixture()
        f.open(BankPlan.MINE, 2500)
        val previous = f.backend().records.read(f.id)!!
        val json = com.google.gson.JsonParser.parseString(bankCodec.encode(previous)).asJsonObject
        json.remove("nextCallAt")
        json["positions"].asJsonArray[0].asJsonObject.remove("reinvestedMinor")
        f.save(json.toString())
        f.backend().records.read(f.id) shouldBe previous
        f.open(BankPlan.CRYPTO, 4_997_500).remainingCoins shouldBe 0
    }

    "115-FZ answer and timeout release just the check, never auto-pay or reroll" {
        for (explain in listOf(false, true)) {
            val f = BankFixture().also { it.roll = 0 }
            val open = f.open()
            val check = f.run(open.close())
            check.status shouldBe BankStatus.CHECK
            check.view!!.deposits.single().checkUntil shouldBe f.now + 120000
            f.run(check.view.close()).status shouldBe BankStatus.CHECK
            f.run(check.view.explain(4)).status shouldBe BankStatus.STALE
            if (explain) {
                f.run(check.view.explain(0)).status shouldBe BankStatus.CLEARED
            } else {
                f.now += 119999
                f.run(check.view.close()).status shouldBe BankStatus.CHECK
                f.now++
            }
            f.view().deposits.single().checkUntil shouldBe 0L
            f.calls shouldBe listOf(-100000L)
            f.run(f.view().close()).status shouldBe BankStatus.CLOSED
            f.calls shouldBe listOf(-100000L, 100000L)
            f.draws shouldBe 1
        }
    }

    "two callers race at the provider boundary and the pending reservation is never replayed" {
        val f = BankFixture()
        val started = CompletableDeferred<Unit>()
        val completion = CompletableFuture<TransferEvidence>()
        f.gate = { started.complete(Unit); completion }
        coroutineScope {
            val first = async { f.open() }
            started.await()
            f.run(BankCommand.Open(0, BankPlan.MARKET, 100)).status shouldBe BankStatus.PENDING
            f.run(BankCommand.Read).status shouldBe BankStatus.PENDING
            completion.complete(TransferEvidence(TransferStatus.CONFIRMED))
            first.await().deposits.single().coins shouldBe 1000
        }
        f.calls shouldBe listOf(-100000L)
    }

    "a second withdrawal or deposit cannot overtake the in-flight return of another receipt" {
        val f = BankFixture()
        f.open()
        val pair = f.open()
        val started = CompletableDeferred<Unit>()
        val completion = CompletableFuture<TransferEvidence>()
        f.gate = { started.complete(Unit); completion }
        coroutineScope {
            val second = async { f.run(pair.close(1)) }
            started.await()
            f.run(pair.close(1)).status shouldBe BankStatus.PENDING
            f.run(pair.close()).status shouldBe BankStatus.PENDING
            f.run(BankCommand.Open(pair.revision, BankPlan.MINE, 100)).status shouldBe BankStatus.PENDING
            completion.complete(TransferEvidence(TransferStatus.CONFIRMED))
            second.await().view!!.deposits shouldBe pair.deposits.take(1)
        }
        f.run(pair.close()).status shouldBe BankStatus.STALE
        f.calls shouldBe listOf(-100000L, -100000L, 100000L)
    }

    "a declined additional deposit leaves the first receipt and its check intact" {
        val f = BankFixture().also { it.roll = 0 }
        val checked = f.run(f.open().close()).view!!
        f.status = TransferStatus.INSUFFICIENT
        f.run(BankCommand.Open(checked.revision, BankPlan.PORT, 10000)).status shouldBe BankStatus.INSUFFICIENT
        val after = f.view()
        after.deposits shouldBe checked.deposits
        after.history shouldBe checked.history
        f.run(after.close()).status shouldBe BankStatus.CHECK
        f.draws shouldBe 1
        f.calls shouldBe listOf(-100000L, -1000000L)
    }

    "confirmed refusal leaves no active deposit and never mints or returns it" {
        val f = BankFixture()
        f.status = TransferStatus.INSUFFICIENT
        f.run(BankCommand.Open(0, BankPlan.MINE, 10000)).status shouldBe BankStatus.INSUFFICIENT
        f.view().deposits shouldBe emptyList()
        f.view().history shouldBe emptyList()
        f.status = TransferStatus.CONFIRMED
        val opened = f.open()
        f.status = TransferStatus.REJECTED
        f.run(opened.close()).status shouldBe BankStatus.UNAVAILABLE
        f.view().deposits shouldBe opened.deposits
        f.run(opened.close()).status shouldBe BankStatus.STALE
    }

    "uncertain provider outcomes require matching console evidence and keep the original close date" {
        for (opening in listOf(true, false)) for (applied in listOf(false, true)) {
            val f = BankFixture()
            val survivor = f.open(BankPlan.MINE, 500).deposits.single()
            val op = if (opening) BankCommand.Open(f.view().revision, BankPlan.FARM, 1000) else f.open().close(1)
            f.status = TransferStatus.UNKNOWN
            f.run(op).status shouldBe BankStatus.PENDING
            val pending = f.backend().records.read(f.id)!!.pending!!
            f.now += 3 * BANK_DAY
            f.run(op).status shouldBe BankStatus.PENDING
            val recovery = BoardReconciliation(BoardNotices(f.redis, f.wallet), AgreementBook(f.redis, f.wallet), f.backend()) { f.now }
            val resolution = BoardReconciliation.Resolution("blokbank", f.id, pending.operation, applied, "checked-1")
            recovery.apply(resolution.copy(operation = UUID.randomUUID())) shouldBe false
            recovery.apply(resolution) shouldBe true
            recovery.apply(resolution) shouldBe false
            f.view().deposits.first().id shouldBe survivor.id
            f.view().deposits.size shouldBe if (opening == applied) 2 else 1
            f.view().earnedMinor shouldBe 0L
            f.calls.size shouldBe if (opening) 2 else 3
        }
    }

    "invalid rates, foreign ownership and a forged principal cannot replace the original receipt" {
        val f = BankFixture()
        f.open()
        val stored = f.backend().records.read(f.id)!!
        bankCodec.decode(bankCodec.encode(stored)) shouldBe stored
        shouldThrowAny { bankCodec.encode(stored.copy(id = UUID.randomUUID())) }
        val position = stored.positions.single()
        fun forged(term: BankDeposit) = stored.copy(positions = listOf(position.copy(term = term)))
        shouldThrowAny { bankCodec.encode(forged(position.term.copy(coins = 5000))) }
        shouldThrowAny { bankCodec.encode(forged(position.term.copy(rates = List(7) { 9000 }))) }
        shouldThrowAny { bankCodec.encode(stored.copy(positions = listOf(position, position))) }
        shouldThrowAny { bankCodec.encode(stored.copy(lastReceipt = stored.lastReceipt!!.copy(kind = BoardTransfer.RESERVE))) }
        shouldThrowAny { bankCodec.decode(bankCodec.encode(stored).replace("\"term\":{", "\"term\":{\"extra\":1,")) }
    }

    "an old full deposit keeps the original schedule, receipt and hold while a second sector is opened" {
        val f = BankFixture()
        val debit = f.receipt(BoardTransfer.BANK_DEPOSIT, -1000000, ReceiptState.CONFIRMED)
        val raw = f.oldRecord(debit, until = BANK_NOW + 120000)
        f.save(raw)
        val old = f.view()
        old.deposits.single().id shouldBe debit.operation
        old.deposits.single().checkUntil shouldBe BANK_NOW + 120000
        old.remainingCoins shouldBe BANK_LIMIT - 10000
        f.redis.loadMap(BANK_KEY).join()[f.id.toString()] shouldBe raw
        val pair = f.open(BankPlan.PORT, 10000)
        pair.deposits.first() shouldBe old.deposits.single()
        f.redis.loadMap(BANK_KEY).join().getValue(f.id.toString()).contains("event") shouldBe false
        f.run(pair.close()).status shouldBe BankStatus.CHECK
        f.now += BANK_DAY
        val today = f.view()
        today.deposits.first().payoutMinor shouldBe 995000L
        f.run(today.close()).view!!.deposits.single().plan shouldBe BankPlan.PORT
        f.calls shouldBe listOf(-1000000L, 995000L)
        f.draws shouldBe 0
    }

    "a pre-upgrade closed account and both types of unresolved payment survive a restart" {
        for (opening in listOf(true, false)) for (applied in listOf(true, false)) {
            val f = BankFixture()
            val previous = if (opening) null else f.receipt(BoardTransfer.BANK_DEPOSIT, -1000000, ReceiptState.CONFIRMED)
            val attempt = if (opening) f.receipt(BoardTransfer.BANK_DEPOSIT, -1000000, ReceiptState.UNKNOWN)
                else f.receipt(BoardTransfer.BANK_RETURN, 1000000, ReceiptState.UNKNOWN)
            f.save(f.oldRecord(previous, pending = attempt))
            f.run(BankCommand.Read).status shouldBe BankStatus.PENDING
            f.now += 3 * BANK_DAY
            val recovery = BoardReconciliation(BoardNotices(f.redis, f.wallet), AgreementBook(f.redis, f.wallet), f.backend()) { f.now }
            val decision = BoardReconciliation.Resolution("blokbank", f.id, attempt.operation, applied, "checked-2")
            if (applied) {
                // A legacy intent recorded before the wallet was contacted is not evidence of payment.
                recovery.apply(decision) shouldBe false
                f.save(f.oldRecord(previous, pending = attempt.copy(openingBalance = 123456.78)))
            }
            recovery.apply(decision) shouldBe true
            recovery.apply(decision) shouldBe false
            f.view().deposits.isNotEmpty() shouldBe (opening == applied)
            f.view().earnedMinor shouldBe 0L
            f.calls shouldBe emptyList()
        }
        val f = BankFixture()
        f.save(f.oldRecord(f.receipt(BoardTransfer.BANK_RETURN, 1000000, ReceiptState.CONFIRMED), active = false))
        f.view().deposits shouldBe emptyList()
        f.open().deposits.single().plan shouldBe BankPlan.FARM
        f.calls shouldBe listOf(-100000L)
    }
})

private const val BANK_NOW = 1_798_543_161_905L
private fun BankView.close(index: Int = 0) = BankCommand.Close(revision, deposits[index].id, deposits[index].payoutMinor)
private fun BankView.explain(answer: Int) = BankCommand.Explain(revision, deposits.single().id, answer)

private class BankFixture {
    val id = UUID.randomUUID()
    val redis = InMemoryRedis()
    var now = BANK_NOW
    var eligible = false
    var roll = 99
    var draws = 0
    var status = TransferStatus.CONFIRMED
    var gate: (() -> CompletableFuture<TransferEvidence>)? = null
    val calls = mutableListOf<Long>()
    val wallet = BoardWallet { player, amount, kind, _, valid, save ->
        check(player == id && kind.withdraw == (amount < 0))
        save(123456.78).thenCompose {
            check(it && valid())
            calls += amount
            gate?.invoke() ?: CompletableFuture.completedFuture(TransferEvidence(status))
        }
    }
    fun backend() = BankBook(redis, wallet, { now }, { draws++; roll })
    suspend fun run(c: BankCommand) = backend().handle(id, c, { eligible }) { true }
    suspend fun view() = run(BankCommand.Read).view!!
    fun receipt(kind: BoardTransfer, amount: Long, state: ReceiptState) =
        BoardReceipt(UUID.randomUUID(), id, kind, amount, BANK_NOW, state)

    fun save(raw: String) {
        redis.saveMapEntries(BANK_KEY, id.toString(), raw).join()
    }

    fun oldRecord(last: BoardReceipt?, until: Long = 0, pending: BoardReceipt? = null, active: Boolean = true): String {
        val root = com.google.gson.JsonObject()
        root.addProperty("id", id.toString())
        root.addProperty("revision", 2)
        root.addProperty("checkUntil", until)
        root.addProperty("checks", 1)
        root.addProperty("reputation", 0)
        root.addProperty("earnedMinor", 0)
        root.add("history", com.google.gson.JsonArray())
        root.addProperty("lastEventAt", BANK_NOW)
        root.addProperty("event", "CALL")
        if (active) root.add("deposit", Common.gson.toJsonTree(BankDeposit(BankPlan.RISK, 10000, BANK_NOW, List(7) { -50 })))
        if (last != null) root.add("lastReceipt", Common.gson.toJsonTree(last))
        if (pending != null) root.add("pending", Common.gson.toJsonTree(pending))
        return root.toString()
    }

    suspend fun open(plan: BankPlan = BankPlan.FARM, coins: Int = 1000) = run(BankCommand.Open(view().revision, plan, coins)).also {
        it.status shouldBe BankStatus.OPENED
    }.view!!
}

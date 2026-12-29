package ru.arc.blokbank

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import ru.arc.board.BoardNotices
import ru.arc.board.BoardReconciliation
import ru.arc.board.agreements.AgreementBook
import ru.arc.board.money.BoardTransfer
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferEvidence
import ru.arc.board.money.TransferStatus
import ru.arc.redis.InMemoryRedis
import java.util.UUID
import java.util.concurrent.CompletableFuture

class BankBookTest : StringSpec({
    "seven full days at most, simple signed interest and exact minor units for every offer" {
        for (plan in BankPlan.entries) for (coins in BankPlan.AMOUNTS) {
            val term = BankDeposit.open(plan, coins, BANK_NOW)
            term.validate()
            term.view(BANK_NOW + BANK_DAY - 1).payoutMinor shouldBe coins * 100L
            term.view(BANK_NOW + BANK_DAY).days shouldBe 1
            term.view(BANK_NOW + BANK_DAY * 80) shouldBe term.view(BANK_NOW + BANK_DAY * 7)
            term.view(BANK_NOW + BANK_DAY * 7).nextAt shouldBe 0L
            term.rates.forEachIndexed { index, rate ->
                rate shouldBe BankMarket.at(BANK_NOW + BANK_DAY * (index + 1)).rate(plan)
            }
        }
        val term = BankDeposit(BankPlan.RISK, 10000, BANK_NOW, List(7) { -50 })
        term.view(BANK_NOW + 7 * BANK_DAY).payoutMinor shouldBe 965000L
        term.copy(rates = List(7) { 150 }).view(BANK_NOW + 7 * BANK_DAY).payoutMinor shouldBe 1105000L
        val smallest = BankDeposit(BankPlan.SAFE, 100, BANK_NOW, List(7) { 12 })
        smallest.view(BANK_NOW + BANK_DAY).payoutMinor shouldBe 10012L
    }

    "open and close after reconnect, preserving the accepted rate and rechecking the quote" {
        val f = BankFixture()
        f.run(BankCommand.Read).view!!.revision shouldBe 0L
        f.run(BankCommand.Open(0, BankPlan.SAFE, 150)).status shouldBe BankStatus.LIMITED
        val start = f.open()
        start.event shouldBe BankEvent.CALL
        start.history.single() shouldBe "Открыт «Надёжный» · 1 000💰"
        f.run(BankCommand.Open(0, BankPlan.RISK, 10000)).status shouldBe BankStatus.STALE
        f.run(BankCommand.Open(start.revision, BankPlan.SAFE, 100)).status shouldBe BankStatus.LIMITED
        val before = f.run(BankCommand.Resolve(start.revision)).view!!
        before.event shouldBe null
        f.run(BankCommand.Resolve(start.revision)).status shouldBe BankStatus.STALE
        f.now += BANK_DAY
        f.run(before.close()).status shouldBe BankStatus.STALE
        val today = f.view()
        val payout = today.deposit!!.payoutMinor
        val final = f.run(today.close())
        final.status shouldBe BankStatus.CLOSED
        final.view!!.earnedMinor shouldBe payout - 100000L
        final.view.reputation shouldBe 1
        final.view.deposit shouldBe null
        final.view.history.size shouldBe 2
        f.run(today.close()).status shouldBe BankStatus.STALE
        f.calls shouldBe listOf(-100000L, payout)
        val tomorrow = f.run(BankCommand.Open(final.view.revision, BankPlan.TRADE, 500)).view!!
        (tomorrow.event != null) shouldBe true
        val read = f.run(BankCommand.Resolve(tomorrow.revision)).view!!
        val returned = f.run(read.close()).view!!
        f.run(BankCommand.Open(returned.revision, BankPlan.TRADE, 500)).view!!.event shouldBe null
    }

    "115-FZ answer and timeout release just the check, never auto-pay or reroll" {
        for (explain in listOf(false, true)) {
            val f = BankFixture().also { it.roll = 0 }
            val open = f.open()
            val check = f.run(open.close())
            check.status shouldBe BankStatus.CHECK
            check.view!!.checkUntil shouldBe f.now + 120000
            f.run(check.view.close()).status shouldBe BankStatus.CHECK
            f.run(BankCommand.Explain(check.view.revision, 4)).status shouldBe BankStatus.STALE
            if (explain) {
                f.run(BankCommand.Explain(check.view.revision, 0)).status shouldBe BankStatus.CLEARED
            } else {
                f.now += 119999
                f.run(check.view.close()).status shouldBe BankStatus.CHECK
                f.now++
            }
            f.view().checkUntil shouldBe 0L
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
            f.run(BankCommand.Open(0, BankPlan.TRADE, 100)).status shouldBe BankStatus.PENDING
            f.run(BankCommand.Read).status shouldBe BankStatus.PENDING
            completion.complete(TransferEvidence(TransferStatus.CONFIRMED))
            first.await().deposit!!.coins shouldBe 1000
        }
        f.calls shouldBe listOf(-100000L)
    }

    "confirmed refusal leaves no active deposit and never mints or returns it" {
        val f = BankFixture()
        f.status = TransferStatus.INSUFFICIENT
        f.run(BankCommand.Open(0, BankPlan.RISK, 10000)).status shouldBe BankStatus.INSUFFICIENT
        f.view().deposit shouldBe null
        f.view().history shouldBe emptyList()
        f.status = TransferStatus.CONFIRMED
        val opened = f.open()
        f.status = TransferStatus.REJECTED
        f.run(opened.close()).status shouldBe BankStatus.UNAVAILABLE
        f.view().deposit shouldBe opened.deposit
        f.run(opened.close()).status shouldBe BankStatus.STALE
    }

    "uncertain provider outcomes require matching console evidence and keep the original close date" {
        for (opening in listOf(true, false)) for (applied in listOf(false, true)) {
            val f = BankFixture()
            val op = if (opening) BankCommand.Open(0, BankPlan.SAFE, 1000) else f.open().close()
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
            (f.view().deposit != null) shouldBe (opening == applied)
            f.view().earnedMinor shouldBe 0L
            f.calls.size shouldBe if (opening) 1 else 2
        }
    }

    "invalid rates, foreign ownership and a forged principal cannot replace the original receipt" {
        val f = BankFixture()
        f.open()
        val stored = f.backend().records.read(f.id)!!
        bankCodec.decode(bankCodec.encode(stored)) shouldBe stored
        shouldThrowAny { bankCodec.encode(stored.copy(id = UUID.randomUUID())) }
        shouldThrowAny { bankCodec.encode(stored.copy(deposit = stored.deposit!!.copy(coins = 5000))) }
        shouldThrowAny { bankCodec.encode(stored.copy(deposit = stored.deposit!!.copy(rates = List(7) { 9000 }))) }
        shouldThrowAny { bankCodec.encode(stored.copy(lastReceipt = stored.lastReceipt!!.copy(kind = BoardTransfer.RESERVE))) }
    }
})

private const val BANK_NOW = 1_798_543_161_905L
private fun BankView.close() = BankCommand.Close(revision, deposit!!.payoutMinor)
private class BankFixture {
    val id = UUID.randomUUID()
    val redis = InMemoryRedis()
    var now = BANK_NOW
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
    suspend fun run(c: BankCommand) = backend().handle(id, c) { true }
    suspend fun view() = run(BankCommand.Read).view!!
    suspend fun open() = run(BankCommand.Open(view().revision, BankPlan.SAFE, 1000)).also {
        it.status shouldBe BankStatus.OPENED
    }.view!!
}

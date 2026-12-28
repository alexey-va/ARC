package ru.arc.board.agreements

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import ru.arc.board.agreements.AgreementAction.*
import ru.arc.board.agreements.AgreementPhase.*
import ru.arc.board.agreements.AgreementResult.*
import ru.arc.board.money.BoardTransfer
import ru.arc.board.BoardNotices
import ru.arc.board.BoardReconciliation
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferEvidence
import ru.arc.board.money.TransferStatus
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.RedisOperations
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class AgreementBookTest : StringSpec({
    "both signatures use one immutable price and start the clock only on acceptance" {
        val f = AgreementCase()
        val offer = f.offer()
        f.calls.map { it.amount } shouldBe listOf(-1_000_000L)
        offer.dueAt shouldBe 0L
        offer.sheet().otherSigned shouldBe true
        f.draft.sheet().otherSigned shouldBe false
        offer.sheet().payment shouldBe "10 000"
        f.act(offer, f.buyer, SIGN).result shouldBe DENIED
        f.act(offer.copy(payment = 12_345), f.builder, SIGN).result shouldBe STALE
        f.act(offer.copy(terms = "Заменить условие"), f.builder, SIGN).result shouldBe STALE
        f.act(offer, f.builder, SIGN, present = false).result shouldBe DENIED
        f.now += DAY
        val active = f.change(offer, f.builder, SIGN)
        active.acceptedAt shouldBe f.now
        active.dueAt shouldBe f.now + DAY * 7
        f.act(offer, f.builder, SIGN).result shouldBe STALE
        f.act(active, f.buyer, APPROVE).result shouldBe DENIED
        f.act(active, f.buyer, WITHDRAW).result shouldBe DENIED
        f.act(active, f.judge, CLAIM).result shouldBe DENIED
        f.calls.size shouldBe 1
    }

    "exact deadline is on time even when the buyer accepts much later, and nobody can double claim" {
        val f = AgreementCase()
        val active = f.active()
        f.now = active.dueAt
        val submitted = f.change(active, f.builder, SUBMIT)
        f.now += 3 * DAY
        val approved = f.change(submitted, f.buyer, APPROVE)
        approved.late shouldBe false
        approved.claimable(f.builder.id) shouldBe 10_000
        approved.claimable(f.buyer.id) shouldBe 0
        f.act(approved, f.buyer, CLAIM).result shouldBe DENIED
        f.now += 35 * DAY
        f.book.maintain(f.now)
        f.current(approved) shouldBe approved
        val paid = f.change(approved, f.builder, CLAIM)
        paid.completed shouldBe true
        f.act(approved, f.builder, CLAIM).result shouldBe STALE
        f.act(paid, f.builder, CLAIM).result shouldBe DENIED
        f.assertConserved()
        f.now += 31 * DAY
        f.book.maintain(f.now)
        f.book.detail(paid.id, f.buyer.id, false) shouldBe null
    }

    "late fee is deducted once from the reserve and both shares survive restarts" {
        val f = AgreementCase()
        val active = f.active()
        f.now = active.dueAt + 1
        val submitted = f.change(active, f.builder, SUBMIT)
        val due = f.change(submitted, f.buyer, APPROVE)
        due.workerPay shouldBe 9_000
        due.customerRefund shouldBe 1_000
        val refunded = f.change(f.current(due), f.buyer, CLAIM)
        refunded.completed shouldBe false
        val paid = f.change(f.current(refunded), f.builder, CLAIM)
        paid.completed shouldBe true
        f.calls.map { it.amount } shouldBe listOf(-1_000_000L, 100_000L, 900_000L)
        f.assertConserved()
    }

    "a dispute freezes every participant action and only an independent authorized judge can allocate money" {
        val f = AgreementCase()
        val active = f.active()
        f.act(active, f.buyer, DISPUTE, " ").result shouldBe INVALID
        f.act(active, f.buyer, DISPUTE, "x".repeat(141)).result shouldBe INVALID
        val disputed = f.change(active, f.buyer, DISPUTE, "Нет второго этажа")
        f.book.list(f.buyer.id, true) shouldBe emptyList()
        f.book.list(f.judge.id, true) shouldBe listOf(disputed)
        f.book.list(f.judge.id, false) shouldBe emptyList()
        f.book.detail(disputed.id, f.judge.id, false) shouldBe null
        f.book.detail(disputed.id, f.judge.id, true) shouldBe disputed
        for (person in listOf(f.buyer, f.builder)) {
            disputed.actions(person.id, true) shouldBe emptyList()
            f.judgment(disputed, AWARD, 10_000, judge = person).result shouldBe DENIED
            f.act(disputed, person, SURRENDER).result shouldBe DENIED
        }
        f.judgment(disputed, RETURN, 0, authorized = false).result shouldBe DENIED
        f.judgment(disputed, SPLIT, 6000, reason = " ").result shouldBe INVALID
        for (amount in listOf(-1, 0, 10_000, 10_001, Int.MAX_VALUE)) {
            f.judgment(disputed, SPLIT, amount).result shouldBe INVALID
        }
        f.judgment(disputed, AWARD, 7000).result shouldBe INVALID
        f.judgment(disputed, RETURN, 1000).result shouldBe INVALID
        f.calls.size shouldBe 1
        val result = f.judgment(disputed, SPLIT, 7000)
        result.result shouldBe SUCCESS
        val ruled = f.current(checkNotNull(result.agreement))
        ruled.resolvedBy shouldBe f.judge.id
        ruled.judgeName shouldBe f.judge.name
        ruled.dispute shouldBe "Нет второго этажа"
        ruled.verdict shouldBe "Готовы фундамент и первый этаж"
        ruled.workerPay shouldBe 7000
        ruled.customerRefund shouldBe 3000
        f.book.detail(ruled.id, f.judge.id, true) shouldBe null
        f.book.list(f.judge.id, true) shouldBe emptyList()
        f.judgment(disputed, AWARD, 10_000).result shouldBe STALE
        val paid = f.change(ruled, f.builder, CLAIM)
        val closed = f.change(paid, f.buyer, CLAIM)
        closed.completed shouldBe true
        closed.judgedPayment shouldBe 7000
        f.assertConserved()
    }

    "a judge can award the full amount despite late delivery or order a full refund" {
        for ((action, amount) in listOf(AWARD to 10_000, RETURN to 0, SPLIT to 1, SPLIT to 9999)) {
            val f = AgreementCase()
            val active = f.active()
            f.now = active.dueAt + DAY
            val submitted = f.change(active, f.builder, SUBMIT)
            val disputed = f.change(submitted, f.builder, DISPUTE, "Заказчик изменил проект")
            f.act(disputed, f.buyer, APPROVE).result shouldBe DENIED
            val result = f.judgment(disputed, action, amount)
            result.result shouldBe SUCCESS
            var a = checkNotNull(result.agreement)
            a.workerPay shouldBe amount
            a.customerRefund shouldBe 10_000 - amount
            a.late shouldBe true
            for (who in listOf(f.buyer, f.builder)) {
                if (a.claimable(who.id) > 0) a = f.change(a, who, CLAIM)
            }
            a.completed shouldBe true
            f.assertConserved()
        }
        val single = AgreementCase(payment = 1, penalty = 0)
        val dispute = single.change(single.active(), single.builder, DISPUTE, "Проверка")
        dispute.actions(single.judge.id, staff = true) shouldBe listOf(AWARD, RETURN)
    }

    "withdrawal, refusal and surrender refund the customer only, never creating extra money" {
        for (how in listOf(WITHDRAW, DECLINE, SURRENDER)) {
            val f = AgreementCase()
            val start = if (how == SURRENDER) f.active() else f.offer()
            val cancelled = f.change(start, if (how == WITHDRAW) f.buyer else f.builder, how)
            cancelled.phase shouldBe AgreementPhase.CANCELLED
            cancelled.claimable(f.builder.id) shouldBe 0
            f.change(cancelled, f.buyer, CLAIM).completed shouldBe true
            f.assertConserved()
        }
    }

    "expired unsigned offers are refundable on the first read even before the leader sweep" {
        for (sweep in listOf(true, false)) {
            val f = AgreementCase()
            val offer = f.offer()
            f.now = offer.expiresAt
            val expired = checkNotNull(f.book.detail(offer.id, f.buyer.id, false))
            expired.phase shouldBe AgreementPhase.CANCELLED
            f.now += 500L
            if (sweep) f.book.maintain(f.now)
            f.change(expired, f.buyer, CLAIM).completed shouldBe true
            f.act(offer, f.builder, SIGN).result shouldBe STALE
            f.assertConserved()
        }
    }

    "the same proposal cannot be reserved twice or counter-signed by another player" {
        val f = AgreementCase()
        f.book.fund(f.draft, f.builder.id) { true }.result shouldBe DENIED
        val offer = f.offer()
        f.book.fund(f.draft, f.buyer.id) { true }.result shouldBe STALE
        f.book.fund(f.draft.copy(id = UUID.randomUUID()), f.buyer.id) { true }.result shouldBe LIMIT
        f.act(offer, f.judge, SIGN).result shouldBe DENIED
        f.calls.size shouldBe 1
        f.now += DAY
        f.book.fund(f.draft.copy(id = UUID.randomUUID()), f.buyer.id) { true }.result shouldBe STALE
    }

    "a stale list on a second backend cannot create two unsigned offers for one pair or exceed the open limit" {
        val f = AgreementCase()
        f.offer()
        suspend fun race(other: Party) {
            var stale = true
            val client = object : RedisOperations by f.redis {
                override fun loadMap(key: String): CompletableFuture<Map<String, String>> {
                    if (!stale) return f.redis.loadMap(key)
                    stale = false
                    return CompletableFuture.completedFuture(emptyMap())
                }
            }
            val draft = f.draft.copy(id = UUID.randomUUID(), contractor = other)
            AgreementBook(client, f.wallet) { f.now }.fund(draft, f.buyer.id) { true }.result shouldBe LIMIT
            f.book.records.read(draft.id) shouldBe null
        }
        race(f.builder)
        f.calls.size shouldBe 1
        for (index in 1 until AgreementLimits.MAX_OPEN) {
            val proposal = f.draft.copy(id = UUID.randomUUID(), contractor = Party(UUID.randomUUID(), "Builder$index"))
            f.book.fund(proposal, f.buyer.id) { true }.result shouldBe SUCCESS
        }
        race(f.judge)
        f.calls.size shouldBe AgreementLimits.MAX_OPEN
    }

    "joining shows only outstanding private actions and never repeats live transitions" {
        val f = AgreementCase()
        val participants = listOf(f.buyer.id, f.builder.id, f.judge.id)
        suspend fun inbox(time: Long = f.now) = f.backend().reminders(participants.associateWith { time })
        val offer = f.offer()
        inbox(f.now - 1) shouldBe emptyMap()
        inbox() shouldBe mapOf(f.builder.id to AgreementReminder.SIGN)
        val active = f.change(offer, f.builder, SIGN)
        inbox() shouldBe emptyMap()
        f.now = active.dueAt + 1
        val submitted = f.change(active, f.builder, SUBMIT)
        inbox() shouldBe mapOf(f.buyer.id to AgreementReminder.CHECK)
        val accepted = f.change(submitted, f.buyer, APPROVE)
        inbox() shouldBe mapOf(f.buyer.id to AgreementReminder.CLAIM, f.builder.id to AgreementReminder.CLAIM)
        val partiallyPaid = f.change(accepted, f.builder, CLAIM)
        inbox() shouldBe mapOf(f.buyer.id to AgreementReminder.CLAIM)
        f.change(partiallyPaid, f.buyer, CLAIM)
        inbox() shouldBe emptyMap()
        f.assertConserved()
    }

    "a refused reserve leaves no proposal, an uncertain one stays private and frozen across restarts" {
        val f = AgreementCase()
        f.status = TransferStatus.INSUFFICIENT
        f.book.fund(f.draft, f.buyer.id) { true }.result shouldBe INSUFFICIENT_FUNDS
        f.book.list(f.buyer.id, false) shouldBe emptyList()
        f.status = TransferStatus.UNKNOWN
        f.book.fund(f.draft, f.buyer.id) { true }.result shouldBe AgreementResult.REVIEW
        f.now += 42 * DAY
        f.book.maintain(f.now)
        f.backend().list(f.builder.id, false) shouldBe emptyList()
        val pending = f.backend().list(f.buyer.id, false).single()
        pending.phase shouldBe AgreementPhase.REVIEW
        pending.pending?.openingBalance shouldBe 100_000.001
        pending.actions(f.buyer.id) shouldBe emptyList()
        f.book.reminders(mapOf(f.buyer.id to f.now, f.builder.id to f.now)) shouldBe emptyMap()
        f.backend().fund(f.draft.copy(createdAt = f.now), f.buyer.id) { true }.result shouldBe STALE
        f.calls.size shouldBe 2
    }

    "a lost provider response cannot be retried by a second backend" {
        val f = AgreementCase()
        val cancelled = f.change(f.offer(), f.builder, DECLINE)
        f.status = TransferStatus.UNKNOWN
        f.act(cancelled, f.buyer, CLAIM).result shouldBe AgreementResult.REVIEW
        f.act(cancelled, f.buyer, CLAIM).result shouldBe STALE
        f.now += 90 * DAY
        f.book.maintain(f.now)
        val blocked = checkNotNull(f.backend().detail(cancelled.id, f.buyer.id, false))
        blocked.claimable(f.buyer.id) shouldBe 0
        blocked.phase shouldBe AgreementPhase.REVIEW
        f.calls.size shouldBe 2
    }

    "two backend sessions attempting the same claim can start only one provider call" {
        val f = AgreementCase()
        val cancelled = f.change(f.offer(), f.buyer, WITHDRAW)
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableFuture<TransferEvidence>()
        f.gate = { entered.complete(Unit); proceed }
        withTimeout(5_000) {
            coroutineScope {
                val winner = async { f.act(cancelled, f.buyer, CLAIM) }
                entered.await()
                try {
                    f.act(cancelled, f.buyer, CLAIM).result shouldBe STALE
                } finally {
                    proceed.complete(TransferEvidence(TransferStatus.CONFIRMED))
                }
                winner.await().result shouldBe SUCCESS
            }
        }
        f.calls.size shouldBe 2
        f.assertConserved()
    }

    "console reconciliation needs an exact old operation, proof and a separate decision and never calls the wallet" {
        val f = AgreementCase()
        val closed = f.change(f.offer(), f.builder, DECLINE)
        f.status = TransferStatus.UNKNOWN
        f.act(closed, f.buyer, CLAIM).result shouldBe AgreementResult.REVIEW
        val recovery = BoardReconciliation(BoardNotices(f.redis, f.wallet), f.book) { f.now }
        val operation = checkNotNull(f.current(closed).pending)
        val command = listOf("agreement", closed.id.toString(), operation.operation.toString(), "applied", "ledger-3527")
        val valid = checkNotNull(BoardReconciliation.parse(command))
        BoardReconciliation.parse(command.dropLast(1)) shouldBe null
        BoardReconciliation.parse(command + "extra") shouldBe null
        BoardReconciliation.parse(command.dropLast(1) + "bad proof") shouldBe null
        recovery.apply(valid) shouldBe false
        f.now += 120_000L
        recovery.apply(valid.copy(operation = UUID.randomUUID())) shouldBe false
        val report = recovery.report().joinToString()
        report.contains("opening=100000.001") shouldBe true
        report.contains(operation.operation.toString()) shouldBe true
        report.contains(closed.terms) shouldBe false
        recovery.apply(valid) shouldBe true
        recovery.apply(valid) shouldBe false
        recovery.apply(valid.copy(applied = false)) shouldBe false
        f.current(closed).completed shouldBe true
        f.calls.size shouldBe 2
    }

    "a verified failed claim becomes available again without replaying it during reconciliation" {
        val f = AgreementCase()
        val closed = f.change(f.offer(), f.builder, DECLINE)
        f.status = TransferStatus.UNKNOWN
        f.act(closed, f.buyer, CLAIM).result shouldBe AgreementResult.REVIEW
        val pending = checkNotNull(f.current(closed).pending)
        f.now += 121_000L
        val r = BoardReconciliation.Resolution("agreement", closed.id, pending.operation, false, "trace-38")
        BoardReconciliation(BoardNotices(f.redis, f.wallet), f.book) { f.now }.apply(r) shouldBe true
        f.calls.size shouldBe 2
        val ready = f.current(closed)
        ready.claimable(f.buyer.id) shouldBe 10000
        f.status = TransferStatus.CONFIRMED
        val finished = f.change(ready, f.buyer, CLAIM)
        finished.completed shouldBe true
        (checkNotNull(finished.refund).operation != pending.operation) shouldBe true
    }

    "codec isolates malformed rows and rejects forged receipts, actors and prices" {
        val f = AgreementCase()
        val a = f.active()
        val bad = UUID.randomUUID()
        f.redis.saveMap(AGREEMENTS_KEY, mapOf(bad.toString() to "{bad"))
        f.book.list(f.buyer.id, false) shouldBe listOf(a)
        shouldThrowAny { f.book.records.read(bad) }
        shouldThrowAny { agreementCodec.encode(a.copy(payment = Int.MAX_VALUE)) }
        shouldThrowAny { agreementCodec.encode(a.copy(judgedPayment = 9999)) }
        shouldThrowAny { agreementCodec.encode(a.copy(contractor = f.buyer)) }
        shouldThrowAny { agreementCodec.encode(a.copy(reserve = a.reserve?.copy(account = f.builder.id))) }
        shouldThrowAny { agreementCodec.encode(a.copy(terms = "a\u202Eb")) }
    }
})

private val DAY = TimeUnit.DAYS.toMillis(1)
private class AgreementCase(payment: Int = 10_000, penalty: Int = 1000) {
    val buyer = Party(UUID.randomUUID(), "Buyer")
    val builder = Party(UUID.randomUUID(), "Builder")
    val judge = Party(UUID.randomUUID(), "Judge")
    var now = 1_800_000_000_000L
    val redis = InMemoryRedis()
    val draft = Agreement(UUID.randomUUID(), 0, buyer, builder, "Построить дом", payment, penalty, 7, now)
    data class Call(val id: UUID, val kind: BoardTransfer, val amount: Long, val operation: UUID)
    val calls = mutableListOf<Call>()
    var status = TransferStatus.CONFIRMED
    var gate: (() -> CompletableFuture<TransferEvidence>)? = null
    val wallet = BoardWallet { id, amount, kind, op, valid, saveOpening ->
        saveOpening(100_000.001).thenCompose {
            check(it && valid())
            calls += Call(id, kind, amount, op)
            gate?.invoke() ?: CompletableFuture.completedFuture(TransferEvidence(status))
        }
    }
    fun backend() = AgreementBook(redis, wallet) { now }
    val book = backend()

    suspend fun offer(): Agreement {
        val outcome = book.fund(draft, buyer.id) { true }
        outcome.result shouldBe SUCCESS
        return checkNotNull(outcome.agreement)
    }

    suspend fun active() = change(offer(), builder, SIGN)

    suspend fun current(a: Agreement): Agreement = checkNotNull(backend().records.read(a.id))

    suspend fun act(a: Agreement, person: Party, action: AgreementAction, reason: String = "", present: Boolean = true) =
        backend().act(a, person.id, false, action, reason, { present }) { true }

    suspend fun change(a: Agreement, person: Party, action: AgreementAction, reason: String = ""): Agreement {
        val outcome = act(a, person, action, reason)
        outcome.result shouldBe SUCCESS
        return checkNotNull(outcome.agreement)
    }

    suspend fun judgment(
        a: Agreement, action: AgreementAction, amount: Int, reason: String = "Готовы фундамент и первый этаж",
        judge: Party = this.judge, authorized: Boolean = true,
    ) = backend().judge(a, judge, action, amount, reason) { authorized }

    fun assertConserved() {
        calls.sumOf { it.amount } shouldBe 0L
        calls.map { it.operation }.distinct().size shouldBe calls.size
        for (call in calls) call.id shouldBe if (call.kind == BoardTransfer.PAYOUT) builder.id else buyer.id
    }
}

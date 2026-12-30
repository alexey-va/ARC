package ru.arc.board.agreements

import ru.arc.board.BoardReceipt
import ru.arc.board.boardText
import ru.arc.board.money.BoardTransfer
import ru.arc.network.NetworkPlayerName
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object AgreementLimits {
    const val MAX_PAYMENT = 1_000_000
    const val MAX_DAYS = 30
    const val MAX_TERMS = 140
    const val OFFER_HOURS = 48
    const val MAX_OPEN = 12
    fun maxPenalty(payment: Int): Int = (payment - 1).coerceAtLeast(0)
    fun valid(payment: Int, penalty: Int, days: Int) =
        payment in 1..MAX_PAYMENT && penalty in 0..maxPenalty(payment) && days in 1..MAX_DAYS
}

internal data class Party(val id: UUID, val name: String) {
    fun checkIdentity() {
        requireNotNull(id)
        requireNotNull(NetworkPlayerName.parseOrNull(name))
    }
}

internal enum class AgreementPhase { FUNDING, OFFER, ACTIVE, SUBMITTED, DISPUTED, CANCELLED, SETTLED, REVIEW }
internal enum class AgreementAction { SIGN, WITHDRAW, DECLINE, SUBMIT, APPROVE, SURRENDER, DISPUTE, CLAIM, AWARD, RETURN, SPLIT }
internal enum class AgreementResult {
    SUCCESS, INVALID, PLAYER_NOT_FOUND, SELF, STALE, DENIED, INSUFFICIENT_FUNDS, BUSY, REVIEW, UNAVAILABLE, CANCELLED,
    LIMIT, MODERATION_REJECTED,
}

internal data class AgreementOutcome(val result: AgreementResult, val agreement: Agreement? = null)

/**
 * The two signatures bind the same immutable consideration. Money is reserved on
 * the first signature and the work clock starts only on the second one. No timer
 * or participant can decide unilaterally that another player's work was adequate.
 */
internal data class Agreement(
    val id: UUID,
    val revision: Long,
    val customer: Party,
    val contractor: Party,
    val terms: String,
    val payment: Int,
    val penalty: Int,
    val days: Int,
    val createdAt: Long,
    val acceptedAt: Long = 0,
    val submittedAt: Long = 0,
    val phase: AgreementPhase = AgreementPhase.FUNDING,
    val dispute: String = "",
    val raisedBy: UUID? = null,
    val resolvedBy: UUID? = null,
    val judgeName: String? = null,
    val verdict: String = "",
    val judgedPayment: Int? = null,
    val updatedAt: Long = createdAt,
    val reserve: BoardReceipt? = null,
    val payout: BoardReceipt? = null,
    val refund: BoardReceipt? = null,
) {
    val expiresAt: Long get() = createdAt + TimeUnit.HOURS.toMillis(AgreementLimits.OFFER_HOURS.toLong())
    val dueAt: Long get() = if (acceptedAt == 0L) 0 else acceptedAt + TimeUnit.DAYS.toMillis(days.toLong())
    val late: Boolean get() = submittedAt > dueAt && dueAt > 0
    val workerPay: Int get() = when {
        judgedPayment != null -> judgedPayment
        phase == AgreementPhase.CANCELLED -> 0
        late -> payment - penalty
        else -> payment
    }
    val customerRefund: Int get() = payment - workerPay
    val pending: BoardReceipt? get() = listOfNotNull(reserve, payout, refund).firstOrNull { !it.confirmed }
    val transferPending: Boolean get() = pending != null
    val closed: Boolean get() = phase == AgreementPhase.CANCELLED || phase == AgreementPhase.SETTLED
    val completed: Boolean get() = closed && (customerRefund == 0 || refund?.confirmed == true) &&
        (workerPay == 0 || payout?.confirmed == true)

    fun involves(viewer: UUID) = viewer == customer.id || viewer == contractor.id
    fun visibleTo(viewer: UUID, staff: Boolean): Boolean = when {
        viewer == customer.id -> true
        reserve?.confirmed != true -> false
        viewer == contractor.id -> true
        else -> staff && phase == AgreementPhase.DISPUTED
    }

    /** REVIEW is a read-only projection of an unfinished transfer, never another instruction to pay. */
    fun forDisplay(now: Long): Agreement =
        if (pending?.needsReview(now) == true) copy(phase = AgreementPhase.REVIEW) else this

    fun claimable(playerId: UUID): Int = when {
        !closed || transferPending || reserve?.confirmed != true -> 0
        playerId == customer.id && refund == null -> customerRefund
        playerId == contractor.id && payout == null -> workerPay
        else -> 0
    }

    fun actions(playerId: UUID, staff: Boolean = false): List<AgreementAction> = buildList {
        val buyer = customer.id == playerId
        val worker = contractor.id == playerId
        if (transferPending || reserve?.confirmed != true) return@buildList
        if (!buyer && !worker) {
            if (staff && phase == AgreementPhase.DISPUTED) {
                add(AgreementAction.AWARD)
                if (payment > 1) add(AgreementAction.SPLIT)
                add(AgreementAction.RETURN)
            }
            return@buildList
        }
        when (phase) {
            AgreementPhase.OFFER -> if (buyer) add(AgreementAction.WITHDRAW) else {
                add(AgreementAction.SIGN)
                add(AgreementAction.DECLINE)
            }
            AgreementPhase.ACTIVE, AgreementPhase.SUBMITTED -> {
                if (worker && phase == AgreementPhase.ACTIVE) add(AgreementAction.SUBMIT)
                if (buyer && submittedAt > 0) add(AgreementAction.APPROVE)
                if (worker) add(AgreementAction.SURRENDER)
                add(AgreementAction.DISPUTE)
            }
            AgreementPhase.CANCELLED, AgreementPhase.SETTLED -> if (claimable(playerId) > 0) add(AgreementAction.CLAIM)
            AgreementPhase.FUNDING, AgreementPhase.REVIEW, AgreementPhase.DISPUTED -> Unit
        }
    }

    fun expire(now: Long): Agreement =
        if (phase == AgreementPhase.OFFER && now >= expiresAt)
            copy(phase = AgreementPhase.CANCELLED, revision = revision + 1, updatedAt = expiresAt)
        else this

    fun decide(actor: UUID, staff: Boolean, action: AgreementAction, now: Long, reason: String = ""): Agreement? {
        if (now < updatedAt || expire(now) !== this || action !in actions(actor, staff)) return null
        val next = copy(revision = revision + 1, updatedAt = now)
        return when (action) {
            AgreementAction.SIGN -> next.copy(phase = AgreementPhase.ACTIVE, acceptedAt = now)
            AgreementAction.SUBMIT -> next.copy(phase = AgreementPhase.SUBMITTED, submittedAt = now)
            AgreementAction.WITHDRAW, AgreementAction.DECLINE, AgreementAction.SURRENDER ->
                next.copy(phase = AgreementPhase.CANCELLED, resolvedBy = actor)
            AgreementAction.APPROVE -> next.copy(phase = AgreementPhase.SETTLED, resolvedBy = actor)
            AgreementAction.DISPUTE -> next.copy(
                phase = AgreementPhase.DISPUTED,
                dispute = boardText(reason, AgreementLimits.MAX_TERMS) ?: return null,
                raisedBy = actor,
            )
            AgreementAction.CLAIM -> null // A claim needs its own durable intent before the provider call.
            AgreementAction.AWARD, AgreementAction.RETURN, AgreementAction.SPLIT -> null // Requires a signed ruling.
        }
    }

    /** A ruling replaces the default late fee. The original, fully funded price can never increase. */
    fun judge(actor: Party, action: AgreementAction, amountForWorker: Int, reason: String, now: Long): Agreement? {
        if (now < updatedAt || involves(actor.id) || action !in actions(actor.id, staff = true)) return null
        when (action) {
            AgreementAction.AWARD -> if (amountForWorker != payment) return null
            AgreementAction.RETURN -> if (amountForWorker != 0) return null
            AgreementAction.SPLIT -> if (amountForWorker !in 1 until payment) return null
            else -> return null
        }
        return copy(
            revision = revision + 1,
            updatedAt = now,
            phase = if (amountForWorker == 0) AgreementPhase.CANCELLED else AgreementPhase.SETTLED,
            resolvedBy = actor.id,
            judgeName = actor.name,
            verdict = boardText(reason, AgreementLimits.MAX_TERMS) ?: return null,
            judgedPayment = amountForWorker,
        )
    }

    fun beginClaim(actor: UUID, now: Long, operation: UUID): Agreement? {
        val amount = claimable(actor)
        if (amount <= 0 || now < updatedAt) return null
        val next = copy(revision = revision + 1, updatedAt = now)
        val kind = if (actor == customer.id) BoardTransfer.REFUND else BoardTransfer.PAYOUT
        val attempt = BoardReceipt(operation, actor, kind, amount * 100L, now)
        return if (kind == BoardTransfer.REFUND) next.copy(refund = attempt) else next.copy(payout = attempt)
    }

    fun withOpening(receipt: BoardReceipt): Agreement {
        require(pending?.operation == receipt.operation && receipt.openingBalance != null)
        return when (receipt.kind) {
            BoardTransfer.RESERVE -> copy(reserve = receipt)
            BoardTransfer.PAYOUT -> copy(payout = receipt)
            BoardTransfer.REFUND -> copy(refund = receipt)
            BoardTransfer.AD -> error("An advertisement is not a private payment")
            BoardTransfer.BANK_DEPOSIT,
            BoardTransfer.BANK_RETURN,
            BoardTransfer.BANK_LOAN,
            BoardTransfer.BANK_REPAY,
            -> error("Bank transfers require a bank receipt")
        }
    }

    /** A definite pre-debit refusal discards only the unsigned offer. A refused claim stays payable. */
    fun finishTransfer(attempt: BoardReceipt, receipt: BoardReceipt?, now: Long): Agreement? {
        require(pending == attempt && (receipt == null || receipt.operation == attempt.operation && receipt.kind == attempt.kind))
        val next = copy(revision = revision + 1, updatedAt = maxOf(now, updatedAt))
        return when (attempt.kind) {
            BoardTransfer.RESERVE -> if (receipt == null) null else next.copy(
                phase = if (receipt.confirmed) AgreementPhase.OFFER else AgreementPhase.FUNDING,
                reserve = receipt,
            )
            BoardTransfer.REFUND -> next.copy(refund = receipt)
            BoardTransfer.PAYOUT -> next.copy(payout = receipt)
            BoardTransfer.AD -> error("An advertisement is not a private payment")
            BoardTransfer.BANK_DEPOSIT,
            BoardTransfer.BANK_RETURN,
            BoardTransfer.BANK_LOAN,
            BoardTransfer.BANK_REPAY,
            -> error("Bank transfers require a bank receipt")
        }
    }

    fun validate() {
        requireNotNull(id)
        customer.checkIdentity()
        contractor.checkIdentity()
        require(customer.id != contractor.id && revision > 0)
        require(boardText(terms, AgreementLimits.MAX_TERMS) == terms && AgreementLimits.valid(payment, penalty, days))
        require(createdAt in 1..Long.MAX_VALUE / 2 && updatedAt in createdAt..Long.MAX_VALUE / 2)
        require(phase != AgreementPhase.REVIEW && AgreementPhase.entries.contains(phase))
        require(acceptedAt == 0L || acceptedAt in createdAt until expiresAt && acceptedAt <= updatedAt)
        require(submittedAt == 0L || acceptedAt > 0 && submittedAt in acceptedAt..updatedAt)
        require(dispute.isEmpty() == (raisedBy == null))
        raisedBy?.let { require(involves(it) && boardText(dispute, AgreementLimits.MAX_TERMS) == dispute) }
        require(phase != AgreementPhase.DISPUTED || raisedBy != null)
        require(raisedBy == null || phase == AgreementPhase.DISPUTED || closed)
        require(closed || resolvedBy == null)
        if (judgedPayment != null) {
            require(closed && raisedBy != null && acceptedAt > 0 && !involves(requireNotNull(resolvedBy)))
            Party(resolvedBy, requireNotNull(judgeName)).checkIdentity()
            require(boardText(verdict, AgreementLimits.MAX_TERMS) == verdict)
            require(judgedPayment in 0..payment && (judgedPayment == 0) == (phase == AgreementPhase.CANCELLED))
        } else {
            require(verdict.isEmpty() && judgeName == null && (raisedBy == null || phase == AgreementPhase.DISPUTED))
            require(phase != AgreementPhase.SETTLED || (resolvedBy == customer.id && submittedAt != 0L))
            if (phase == AgreementPhase.CANCELLED) {
                if (acceptedAt != 0L) require(resolvedBy == contractor.id)
                else require(resolvedBy?.let(::involves) ?: (updatedAt >= expiresAt))
            }
        }
        when (phase) {
            AgreementPhase.FUNDING, AgreementPhase.OFFER -> require(acceptedAt == 0L)
            AgreementPhase.ACTIVE -> require(acceptedAt > 0L && submittedAt == 0L)
            AgreementPhase.SUBMITTED -> require(submittedAt != 0L)
            AgreementPhase.SETTLED, AgreementPhase.DISPUTED -> require(acceptedAt > 0L)
            AgreementPhase.CANCELLED -> Unit
            AgreementPhase.REVIEW -> error("Review is a display state")
        }
        val funding = requireNotNull(reserve)
        funding.validate(BoardTransfer.RESERVE, customer.id, -payment * 100L)
        require(funding.confirmed == (phase != AgreementPhase.FUNDING))
        require(closed || payout == null && refund == null)
        refund?.validate(BoardTransfer.REFUND, customer.id, customerRefund * 100L)
        payout?.validate(BoardTransfer.PAYOUT, contractor.id, workerPay * 100L)
        val receipts = listOfNotNull(reserve, payout, refund)
        require(receipts.count { !it.confirmed } <= 1 && receipts.map { it.operation }.distinct().size == receipts.size)
    }
}

package ru.arc.blokbank

import ru.arc.board.BoardReceipt
import ru.arc.board.money.BoardTransfer
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

private const val MAX_RETURN_MINOR = BANK_LIMIT * 180L
private const val MIN_RETURN_MINOR = BANK_MIN * 20L

/** V1 loan terms. Older receipts must keep these terms if a new tariff is added. */
internal data class BankLoan(val receipt: BoardReceipt) {
    val coins: Int get() = (receipt.amountMinor / 100).toInt()
    val dueAt: Long get() = receipt.startedAt + TERM_DAYS * BANK_DAY
    val repaymentMinor: Long get() = repayment(coins)

    fun validate(owner: UUID) {
        require(receipt.confirmed)
        validateIssue(receipt, owner)
    }

    companion object {
        const val TERM_DAYS = 7
        const val FEE_PERCENT = 5
        val AMOUNTS = listOf(1_000, 5_000, 10_000)
        fun repayment(coins: Int) = coins.toLong() * (100 + FEE_PERCENT)

        fun validateIssue(receipt: BoardReceipt, owner: UUID) {
            require(AMOUNTS.any { receipt.amountMinor == it * 100L })
            require(receipt.startedAt <= Long.MAX_VALUE - TERM_DAYS * BANK_DAY)
            receipt.validate(BoardTransfer.BANK_LOAN, owner, receipt.amountMinor)
        }
    }
}

/** A resize reinvests the old payout in the same slot. Only the difference crosses the wallet. */
internal data class BankPosition(
    val term: BankDeposit, val receipt: BoardReceipt, val checkUntil: Long = 0, val reinvestedMinor: Long = 0,
) {
    val id: UUID get() = receipt.operation

    fun validate(owner: UUID) {
        term.validate()
        require(receipt.confirmed && receipt.startedAt == term.openedAt && checkUntil >= 0)
        require(reinvestedMinor == 0L || (term.plan in BankPlan.offers && reinvestedMinor in MIN_RETURN_MINOR..MAX_RETURN_MINOR))
        val delta = reinvestedMinor - term.coins * 100L
        receipt.validate(if (delta < 0) BoardTransfer.BANK_DEPOSIT else BoardTransfer.BANK_RETURN, owner, delta)
    }
}

internal data class BankAccount(
    val id: UUID,
    val revision: Long = 0,
    val positions: List<BankPosition> = emptyList(),
    val checks: Int = 0,
    val reputation: Int = 0,
    val earnedMinor: Long = 0,
    val history: List<String> = emptyList(),
    val pending: BoardReceipt? = null,
    val opening: BankDeposit? = null,
    val withdrawing: UUID? = null,
    val lastReceipt: BoardReceipt? = null,
    val loan: BankLoan? = null,
    val call: BankCall? = null,
    val nextCallAt: Long = 0,
) {
    fun overdue(now: Long) = loan != null && now >= loan.dueAt
    fun blocked(now: Long) = call?.blocked(now) == true

    fun validate() {
        requireNotNull(id)
        require(revision in 1..Long.MAX_VALUE - 4 && checks >= 0 && reputation in 0..100)
        require(history.size <= 6 && history.all { it.length <= 110 })
        positions.forEach { it.validate(id) }
        require(positions.distinctBy { it.id }.size == positions.size)
        require(positions.size <= BANK_SLOTS && positions.sumOf { it.term.coins } <= BANK_LIMIT)
        require(nextCallAt >= 0)
        call?.let {
            require(positions.isNotEmpty())
            it.validate()
        }
        loan?.let { debt ->
            debt.validate(id)
            require(positions.none { it.id == debt.receipt.operation })
        }
        lastReceipt?.let { receipt ->
            require(receipt.confirmed)
            val position = positions.singleOrNull { it.id == receipt.operation }
            if (position != null) require(receipt == position.receipt)
            else when (receipt.kind) {
                BoardTransfer.BANK_LOAN -> require(loan?.receipt == receipt)
                BoardTransfer.BANK_REPAY -> {
                    require(loan == null && BankLoan.AMOUNTS.any { -BankLoan.repayment(it) == receipt.amountMinor })
                    receipt.validate(BoardTransfer.BANK_REPAY, id, receipt.amountMinor)
                }
                BoardTransfer.BANK_RETURN -> {
                    require(receipt.amountMinor in MIN_RETURN_MINOR..MAX_RETURN_MINOR)
                    receipt.validate(BoardTransfer.BANK_RETURN, id, receipt.amountMinor)
                }
                else -> error("Unmatched bank receipt")
            }
        }
        if (pending == null) require(opening == null && withdrawing == null)
        else validateIntent(pending)
    }

    private fun validateIntent(attempt: BoardReceipt) {
        require(!attempt.confirmed && attempt.operation != lastReceipt?.operation &&
            attempt.operation != loan?.receipt?.operation && positions.none { it.id == attempt.operation })
        if (opening == null && withdrawing == null) {
            when (attempt.kind) {
                BoardTransfer.BANK_LOAN -> {
                    require(loan == null)
                    BankLoan.validateIssue(attempt, id)
                }
                BoardTransfer.BANK_REPAY -> {
                    val debt = requireNotNull(loan)
                    require(attempt.startedAt >= debt.receipt.startedAt)
                    attempt.validate(BoardTransfer.BANK_REPAY, id, -debt.repaymentMinor)
                }
                else -> error("Missing deposit intent")
            }
            return
        }
        val previous = withdrawing?.let { target -> positions.single { it.id == target } }
        if (previous != null) {
            require(attempt.startedAt >= previous.term.openedAt && attempt.startedAt >= previous.checkUntil)
        }
        opening?.let { term ->
            term.validate()
            require(term.openedAt == attempt.startedAt)
            if (previous == null) require(positions.size < BANK_SLOTS)
            else require(term.plan in BankPlan.offers && term.plan == previous.term.plan && term.coins != previous.term.coins)
            require(positions.sumOf { it.term.coins } - (previous?.term?.coins ?: 0) + term.coins <= BANK_LIMIT)
        }
        val delta = (previous?.term?.payout(attempt.startedAt) ?: 0L) - (opening?.coins ?: 0) * 100L
        attempt.validate(if (delta < 0) BoardTransfer.BANK_DEPOSIT else BoardTransfer.BANK_RETURN, id, delta)
    }

    fun reply(status: BankStatus, now: Long): BankReply {
        if (pending != null) return BankReply(BankStatus.PENDING)
        return BankReply(status, BankView(revision, positions.map { it.term.view(now, it.id, it.checkUntil) },
            BankMarket.at(now).headline, reputation, checks, earnedMinor, history,
            loan = loan, overdue = overdue(now), call = call, blocked = blocked(now)))
    }

    /** Both the provider and reconciliation settle only the saved operation, never the current selection. */
    fun settled(receipt: BoardReceipt?): BankAccount {
        val attempt = checkNotNull(pending)
        val base = copy(revision = revision + 1, pending = null, opening = null, withdrawing = null)
        if (receipt == null) return base
        require(receipt.operation == attempt.operation && receipt.amountMinor == attempt.amountMinor &&
            receipt.kind == attempt.kind && receipt.account == id && receipt.startedAt == attempt.startedAt)
        if (!receipt.confirmed) return copy(revision = base.revision, pending = receipt)
        fun record(entry: String) = base.copy(history = (listOf(entry) + history).take(6), lastReceipt = receipt)
        val amount = money(abs(receipt.amountMinor))
        when (receipt.kind) {
            BoardTransfer.BANK_LOAN -> return record("Получен кредит · $amount").copy(loan = BankLoan(receipt))
            BoardTransfer.BANK_REPAY -> return record("Кредит погашен · $amount").copy(loan = null)
            else -> Unit
        }
        if (withdrawing == null) {
            val term = requireNotNull(opening)
            return record("Открыт вклад «${term.plan.title}» · $amount").copy(
                positions = positions + BankPosition(term, receipt),
            )
        }
        val term = positions.single { it.id == withdrawing }.term
        val value = term.payout(attempt.startedAt)
        val gain = value - term.coins * 100L
        val earnedTrust = if (attempt.startedAt - term.openedAt >= BANK_DAY) 1 else 0
        val entry = when {
            opening == null -> "Закрыт вклад «${term.plan.title}» · $amount"
            receipt.amountMinor < 0 -> "Доплата по вкладу «${term.plan.title}» · $amount"
            else -> "Возврат по вкладу «${term.plan.title}» · $amount"
        }
        val updated = if (opening == null) positions.filterNot { it.id == withdrawing }
        else positions.map { if (it.id == withdrawing) BankPosition(opening, receipt, reinvestedMinor = value) else it }
        return record(entry).copy(positions = updated, call = call.takeIf { updated.isNotEmpty() },
            earnedMinor = Math.addExact(earnedMinor, gain), reputation = (reputation + earnedTrust).coerceAtMost(100))
    }
}

private fun money(minor: Long): String {
    val whole = String.format(Locale.US, "%,d", minor / 100).replace(',', ' ')
    val tail = if (minor % 100 == 0L) "" else "," + (minor % 100).toString().padStart(2, '0')
    return "$whole$tail💰"
}

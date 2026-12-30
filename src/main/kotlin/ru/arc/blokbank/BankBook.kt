package ru.arc.blokbank

import kotlinx.coroutines.CancellationException
import ru.arc.board.BoardReceipt
import ru.arc.board.BoardRecords
import ru.arc.board.executeOnce
import ru.arc.board.money.BoardTransfer
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferStatus
import ru.arc.redis.RedisOperations
import ru.arc.util.Logging
import java.util.UUID
import kotlin.random.Random

/** One CAS field per player, including the pending receipt. No balance mutation inside a retryable transform. */
internal class BankBook(
    redis: RedisOperations,
    private val wallet: BoardWallet,
    private val clock: () -> Long = System::currentTimeMillis,
    private val draw: () -> Int = { Random.nextInt(100) },
) {
    val records = BoardRecords(redis, BANK_KEY, bankCodec, BankAccount::id)

    suspend fun handle(
        id: UUID, command: BankCommand, eligible: () -> Boolean = { false }, valid: () -> Boolean,
    ): BankReply {
        val result = process(id, command, eligible, valid)
        val view = result.view ?: return result
        return result.copy(view = view.copy(loanEligible = view.loan == null && eligible()))
    }

    private suspend fun process(
        id: UUID, command: BankCommand, eligible: () -> Boolean, valid: () -> Boolean,
    ): BankReply {
        val existing = records.read(id)
        val current = existing ?: BankAccount(id)
        if (current.pending != null) return BankReply(BankStatus.PENDING)
        val now = clock()
        if (command === BankCommand.Read) return current.reply(BankStatus.READY, now)
        if (command.revision != current.revision) return BankReply(BankStatus.STALE)
        if (current.blocked(now) && command !is BankCommand.Answer && command !is BankCommand.Repay) {
            return current.reply(BankStatus.BLOCKED, now)
        }
        if (current.overdue(now) && (command is BankCommand.Open || command is BankCommand.Resize)) {
            return current.reply(BankStatus.OVERDUE, now)
        }
        val next = current.copy(revision = current.revision + 1)
        fun receipt(kind: BoardTransfer, minor: Long) = BoardReceipt(UUID.randomUUID(), id, kind, minor, now)
        return when (command) {
            is BankCommand.Answer -> {
                val call = current.call ?: return BankReply(BankStatus.STALE)
                if (command.step != call.step || command.answer !in 0 until BANK_CALL_ANSWERS) {
                    return BankReply(BankStatus.STALE)
                }
                if (command.answer == BANK_CALL_WRONG_ANSWER) return current.reply(BankStatus.WRONG_ANSWER, now)
                val after = if (call.step + 1 == BANK_CALL_STEPS) next.copy(call = null, nextCallAt = now + BANK_DAY)
                else next.copy(call = call.copy(step = call.step + 1))
                update(current, after, BankStatus.ANSWERED)
            }
            is BankCommand.Borrow -> {
                if (current.loan != null || command.coins !in BankLoan.AMOUNTS || !eligible()) {
                    return BankReply(BankStatus.INELIGIBLE)
                }
                val intent = next.copy(pending = receipt(BoardTransfer.BANK_LOAN, command.coins * 100L))
                // The permanent rank can change between the dialog and wallet dispatch.
                pay(existing, intent) { valid() && eligible() }
            }
            is BankCommand.Repay -> {
                val debt = current.loan ?: return BankReply(BankStatus.STALE)
                if (command.repaymentMinor != debt.repaymentMinor || now < debt.receipt.startedAt) return BankReply(BankStatus.STALE)
                pay(current, next.copy(pending = receipt(BoardTransfer.BANK_REPAY, -debt.repaymentMinor)), valid)
            }
            is BankCommand.Open -> {
                if (command.plan !in BankPlan.offers || command.coins !in BANK_MIN..BANK_LIMIT ||
                    current.positions.size >= BANK_SLOTS || current.positions.sumOf { it.term.coins } + command.coins > BANK_LIMIT
                ) return BankReply(BankStatus.LIMITED)
                val term = BankDeposit.open(command.plan, command.coins, now)
                pay(existing, next.copy(opening = term, pending = receipt(BoardTransfer.BANK_DEPOSIT, -command.coins * 100L)), valid)
            }
            is BankCommand.Close -> redeem(current, command.id, command.payoutMinor, null, now, valid)
            is BankCommand.Resize -> redeem(current, command.id, command.payoutMinor, command.coins, now, valid)
            is BankCommand.Explain -> {
                val position = current.positions.singleOrNull { it.id == command.id } ?: return BankReply(BankStatus.STALE)
                if (position.checkUntil <= now || command.answer !in 0..3) return BankReply(BankStatus.STALE)
                update(current, next.withCheck(command.id, now), BankStatus.CLEARED)
            }
            BankCommand.Read -> error("Read has no mutation")
        }
    }

    /** Closing and changing the principal quote the same accrued value and use one signed transfer. */
    private suspend fun redeem(
        current: BankAccount, id: UUID, quote: Long, newCoins: Int?, now: Long, valid: () -> Boolean,
    ): BankReply {
        val position = current.positions.singleOrNull { it.id == id } ?: return BankReply(BankStatus.STALE)
        val term = position.term
        if (now < term.openedAt || term.payout(now) != quote) return BankReply(BankStatus.STALE)
        if (newCoins != null && (term.plan !in BankPlan.offers || newCoins !in BANK_MIN..BANK_LIMIT ||
                newCoins == term.coins || current.positions.sumOf { it.term.coins } - term.coins + newCoins > BANK_LIMIT)
        ) return BankReply(BankStatus.LIMITED)
        val delta = quote - (newCoins ?: 0) * 100L
        if (delta == 0L) return BankReply(BankStatus.STALE)
        if (position.checkUntil > now) return current.reply(BankStatus.CHECK, now)
        val next = current.copy(revision = current.revision + 1)
        if (delta > 0 && position.checkUntil == 0L && draw() < 15 - current.reputation / 10) {
            return update(current, next.withCheck(id, now + 120_000L).copy(checks = current.checks + 1), BankStatus.CHECK)
        }
        val kind = if (delta < 0) BoardTransfer.BANK_DEPOSIT else BoardTransfer.BANK_RETURN
        val attempt = BoardReceipt(UUID.randomUUID(), current.id, kind, delta, now)
        val replacement = newCoins?.let { BankDeposit.open(term.plan, it, now) }
        return pay(current, next.copy(pending = attempt, withdrawing = id, opening = replacement), valid)
    }

    private fun BankAccount.withCheck(id: UUID, until: Long) =
        copy(positions = positions.map { if (it.id == id) it.copy(checkUntil = until) else it })

    private suspend fun update(current: BankAccount, after: BankAccount, status: BankStatus): BankReply =
        if (records.decide(current, after)) after.reply(status, clock()) else BankReply(BankStatus.STALE)

    private suspend fun pay(before: BankAccount?, intent: BankAccount, valid: () -> Boolean): BankReply {
        val attempt = checkNotNull(intent.pending)
        try {
            if (!records.begin(before, intent)) return BankReply(BankStatus.STALE)
            var calling = intent
            val evidence = wallet.executeOnce(attempt, {
                val now = clock()
                valid() && (attempt.kind == BoardTransfer.BANK_REPAY || !intent.blocked(now)) &&
                    (intent.opening == null || !intent.overdue(now))
            }) { receipt ->
                val saved = intent.copy(pending = receipt)
                records.begin(intent, saved).also { if (it) calling = saved }
            }
            val result = calling.settled(checkNotNull(calling.pending).finish(evidence))
            if (records.finish(calling, result)) {
                when (evidence.status) {
                    TransferStatus.CONFIRMED -> {
                        val status = when {
                            attempt.kind == BoardTransfer.BANK_LOAN -> BankStatus.BORROWED
                            attempt.kind == BoardTransfer.BANK_REPAY -> BankStatus.REPAID
                            intent.opening != null && intent.withdrawing != null -> BankStatus.RESIZED
                            intent.opening != null -> BankStatus.OPENED
                            else -> BankStatus.CLOSED
                        }
                        val delta = result.earnedMinor - intent.earnedMinor
                        Logging.info("BlokBank committed operation={} kind={} amountMinor={} netInterestMinor={}",
                            attempt.operation, attempt.kind, attempt.amountMinor, delta)
                        return result.reply(status, clock())
                    }
                    TransferStatus.INSUFFICIENT -> return BankReply(BankStatus.INSUFFICIENT)
                    TransferStatus.REJECTED -> return BankReply(BankStatus.UNAVAILABLE)
                    TransferStatus.UNKNOWN -> Unit
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Logging.warn("BlokBank payment interrupted operation={} reason={}", attempt.operation, failure.javaClass.simpleName)
        }
        Logging.warn("BlokBank requires reconciliation operation={}", attempt.operation)
        return BankReply(BankStatus.PENDING)
    }
}

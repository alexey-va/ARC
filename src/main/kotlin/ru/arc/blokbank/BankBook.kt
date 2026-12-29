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

    suspend fun handle(id: UUID, command: BankCommand, valid: () -> Boolean): BankReply {
        val existing = records.read(id)
        val current = existing ?: BankAccount(id)
        if (current.pending != null) return BankReply(BankStatus.PENDING)
        val now = clock()
        val revision = when (command) {
            BankCommand.Read -> return current.reply(BankStatus.READY, now)
            is BankCommand.Open -> command.revision
            is BankCommand.Close -> command.revision
            is BankCommand.Explain -> command.revision
        }
        if (revision != current.revision) return BankReply(BankStatus.STALE)
        val next = current.copy(revision = revision + 1)
        return when (command) {
            is BankCommand.Open -> {
                if (command.plan !in BankPlan.offers || command.coins !in BankPlan.AMOUNTS ||
                    current.positions.size >= BANK_SLOTS || current.positions.sumOf { it.term.coins } + command.coins > BANK_LIMIT
                ) return BankReply(BankStatus.LIMITED)
                val term = BankDeposit.open(command.plan, command.coins, now)
                val receipt = BoardReceipt(UUID.randomUUID(), id, BoardTransfer.BANK_DEPOSIT, -command.coins * 100L, now)
                pay(existing, next.copy(opening = term, pending = receipt), valid)
            }
            is BankCommand.Close -> {
                val position = current.positions.singleOrNull { it.id == command.id } ?: return BankReply(BankStatus.STALE)
                val term = position.term
                if (now < term.openedAt || term.payout(now) != command.payoutMinor) return BankReply(BankStatus.STALE)
                if (position.checkUntil > now) return current.reply(BankStatus.CHECK, now)
                // A positive timestamp, even after expiry, means this deposit was already checked.
                if (position.checkUntil == 0L && draw() < 15 - current.reputation / 10) {
                    update(current, next.withCheck(command.id, now + 120_000L).copy(checks = current.checks + 1), BankStatus.CHECK)
                } else {
                    val receipt = BoardReceipt(UUID.randomUUID(), id, BoardTransfer.BANK_RETURN, command.payoutMinor, now)
                    pay(current, next.copy(pending = receipt, withdrawing = command.id), valid)
                }
            }
            is BankCommand.Explain -> {
                val position = current.positions.singleOrNull { it.id == command.id } ?: return BankReply(BankStatus.STALE)
                if (position.checkUntil <= now || command.answer !in 0..3) return BankReply(BankStatus.STALE)
                // Answering never transfers money. Only a fresh confirmation can release this deposit.
                update(current, next.withCheck(command.id, now), BankStatus.CLEARED)
            }
            BankCommand.Read -> error("Read has no mutation")
        }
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
            val evidence = wallet.executeOnce(attempt, valid) { receipt ->
                val saved = intent.copy(pending = receipt)
                records.begin(intent, saved).also { if (it) calling = saved }
            }
            val result = calling.settled(checkNotNull(calling.pending).finish(evidence))
            if (records.finish(calling, result)) {
                when (evidence.status) {
                    TransferStatus.CONFIRMED -> {
                        val opening = attempt.kind == BoardTransfer.BANK_DEPOSIT
                        val delta = result.earnedMinor - intent.earnedMinor
                        Logging.info("BlokBank committed operation={} kind={} amountMinor={} netInterestMinor={}",
                            attempt.operation, attempt.kind, attempt.amountMinor, delta)
                        return result.reply(if (opening) BankStatus.OPENED else BankStatus.CLOSED, clock())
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

package ru.arc.blokbank

import kotlinx.coroutines.CancellationException
import ru.arc.board.BoardReceipt
import ru.arc.board.BoardRecords
import ru.arc.board.executeOnce
import ru.arc.board.money.BoardTransfer
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferStatus
import ru.arc.board.receiptFields
import ru.arc.redis.RedisOperations
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import ru.arc.util.Common
import ru.arc.util.Logging
import java.util.UUID
import kotlin.random.Random

internal const val BANK_KEY = "arc.blokbank.accounts.v1"
private val required = setOf("id", "revision", "checkUntil", "checks", "reputation", "earnedMinor", "history", "lastEventAt")
internal val bankCodec = BoundedJsonCodec(
    Common.gson,
    BankAccount::class.java,
    JsonObjectContract(
        allowedFields = required + setOf("deposit", "event", "pending", "lastReceipt"),
        requiredFields = required,
        fieldContracts = mapOf(
            "deposit" to JsonObjectContract(setOf("plan", "coins", "openedAt", "rates")),
            "pending" to receiptFields,
            "lastReceipt" to receiptFields,
        ),
    ),
    JsonResourceBounds(maxCharacters = 8192, maxDepth = 5, maxContainerEntries = 24, maxTotalNodes = 100, maxStringCharacters = 128),
    BankAccount::validate,
)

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
            is BankCommand.Resolve -> command.revision
        }
        if (revision != current.revision) return BankReply(BankStatus.STALE)
        val next = current.copy(revision = revision + 1)
        return when (command) {
            is BankCommand.Open -> {
                if (current.deposit != null || command.coins !in BankPlan.AMOUNTS) return BankReply(BankStatus.LIMITED)
                val term = BankDeposit.open(command.plan, command.coins, now)
                val receipt = BoardReceipt(UUID.randomUUID(), id, BoardTransfer.BANK_DEPOSIT, -command.coins * 100L, now)
                pay(existing, next.copy(deposit = term, pending = receipt), valid)
            }
            is BankCommand.Close -> {
                val term = current.deposit ?: return BankReply(BankStatus.STALE)
                if (now < term.openedAt || term.view(now).payoutMinor != command.payoutMinor) return BankReply(BankStatus.STALE)
                if (current.checkUntil > now) return current.reply(BankStatus.CHECK, now)
                // Never re-roll a check after a reconnect, an answer, expiry or a rejected wallet call.
                if (current.checkUntil == 0L && draw() < 15 - current.reputation / 10) {
                    update(current, next.copy(checkUntil = now + 120_000L, checks = current.checks + 1), BankStatus.CHECK)
                } else {
                    val receipt = BoardReceipt(UUID.randomUUID(), id, BoardTransfer.BANK_RETURN, command.payoutMinor, now)
                    pay(current, next.copy(pending = receipt), valid)
                }
            }
            is BankCommand.Explain -> {
                if (current.checkUntil <= now || command.answer !in 0..3) return BankReply(BankStatus.STALE)
                // Answering is never consent to a money transfer. The player reviews the fresh total again.
                update(current, next.copy(checkUntil = now), BankStatus.CLEARED)
            }
            is BankCommand.Resolve -> {
                if (current.event == null) return BankReply(BankStatus.STALE)
                update(current, next.copy(event = null), BankStatus.READY)
            }
            BankCommand.Read -> error("Read has no mutation")
        }
    }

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
                        val delta = if (opening) 0L else attempt.amountMinor - checkNotNull(intent.deposit).coins * 100L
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

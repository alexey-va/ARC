package ru.arc.board.agreements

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
import java.util.concurrent.TimeUnit

internal const val AGREEMENTS_KEY = "arc.board.agreements.v1"

internal enum class AgreementReminder(val message: String) {
    CLAIM("Есть выплата или возврат."),
    CHECK("Работа ждёт приёмки."),
    SIGN("Есть предложение на подпись."),
}

private val partyContract = JsonObjectContract(setOf("id", "name"))
private val agreementRequired = setOf(
    "id", "revision", "customer", "contractor", "terms", "payment", "penalty", "days", "createdAt",
    "acceptedAt", "submittedAt", "phase", "dispute", "updatedAt", "reserve", "verdict",
)
internal val agreementCodec = BoundedJsonCodec(
    Common.gson,
    Agreement::class.java,
    JsonObjectContract(
        allowedFields = agreementRequired + setOf("raisedBy", "resolvedBy", "payout", "refund", "judgeName", "judgedPayment"),
        requiredFields = agreementRequired,
        fieldContracts = mapOf(
            "customer" to partyContract, "contractor" to partyContract, "reserve" to receiptFields,
            "payout" to receiptFields, "refund" to receiptFields,
        ),
    ),
    JsonResourceBounds(maxCharacters = 8192, maxDepth = 4, maxContainerEntries = 32, maxTotalNodes = 100, maxStringCharacters = 256),
    Agreement::validate,
)

/** Only frozen money needs a provider call. A decision assigns claims and never edits a balance. */
internal class AgreementBook(
    redis: RedisOperations,
    private val wallet: BoardWallet,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    internal val records = BoardRecords(redis, AGREEMENTS_KEY, agreementCodec, Agreement::id)

    /** One read for the whole join batch. New transitions already have their own online notification. */
    suspend fun reminders(arrivals: Map<UUID, Long>): Map<UUID, AgreementReminder> {
        if (arrivals.isEmpty()) return emptyMap()
        val now = clock()
        val reminders = mutableMapOf<UUID, AgreementReminder>()
        for (row in records.rows().values) {
            if (row.transferPending || row.reserve?.confirmed != true) continue
            val a = row.expire(now)
            fun add(id: UUID, reminder: AgreementReminder) {
                if (a.updatedAt > (arrivals[id] ?: return)) return
                reminders[id] = minOf(reminders[id] ?: reminder, reminder)
            }
            when {
                a.phase == AgreementPhase.OFFER -> add(a.contractor.id, AgreementReminder.SIGN)
                a.phase == AgreementPhase.SUBMITTED -> add(a.customer.id, AgreementReminder.CHECK)
                a.closed -> {
                    if (a.claimable(a.customer.id) > 0) add(a.customer.id, AgreementReminder.CLAIM)
                    if (a.claimable(a.contractor.id) > 0) add(a.contractor.id, AgreementReminder.CLAIM)
                }
            }
        }
        return reminders
    }

    suspend fun list(viewer: UUID, disputes: Boolean): List<Agreement> {
        val now = clock()
        return records.rows().values.asSequence()
            .filter { if (disputes) it.phase == AgreementPhase.DISPUTED && !it.involves(viewer) else it.visibleTo(viewer, false) }
            .map { it.expire(now).forDisplay(now) }
            .sortedWith(compareBy<Agreement>({ it.completed }, { it.claimable(viewer) == 0 }, { it.phase != AgreementPhase.OFFER })
                .thenByDescending { it.updatedAt })
            .toList()
    }

    suspend fun detail(id: UUID, viewer: UUID, staff: Boolean): Agreement? {
        val now = clock()
        return records.read(id)?.takeIf { it.visibleTo(viewer, staff) }?.expire(now)?.forDisplay(now)
    }

    /** [valid] rechecks the local session and its signed proposal on Paper immediately before withdrawal. */
    suspend fun fund(draft: Agreement, actor: UUID, valid: () -> Boolean): AgreementOutcome {
        val now = clock()
        if (draft.customer.id != actor || draft.phase != AgreementPhase.FUNDING || draft.revision != 0L ||
            draft.reserve != null || draft.acceptedAt != 0L || draft.submittedAt != 0L
        ) return AgreementOutcome(AgreementResult.DENIED)
        if (now < draft.createdAt || now - draft.createdAt > TimeUnit.MINUTES.toMillis(10)) return AgreementOutcome(AgreementResult.STALE)
        val active = records.rows().values.filter { it.customer.id == actor && !it.expire(now).closed }
        if (active.any { it.id == draft.id }) return AgreementOutcome(AgreementResult.STALE)
        if (active.size >= AgreementLimits.MAX_OPEN ||
            active.any { it.contractor.id == draft.contractor.id && it.phase in listOf(AgreementPhase.FUNDING, AgreementPhase.OFFER) }
        ) return AgreementOutcome(AgreementResult.LIMIT)
        val attempt = BoardReceipt(UUID.randomUUID(), actor, BoardTransfer.RESERVE, -draft.payment * 100L, now)
        val intent = draft.copy(revision = 1, reserve = attempt, createdAt = now, updatedAt = now)
        return transfer(null, intent, valid)
    }

    suspend fun act(
        shown: Agreement,
        actor: UUID,
        staff: Boolean,
        action: AgreementAction,
        reason: String,
        stillPresent: suspend () -> Boolean = { true },
        valid: () -> Boolean,
    ): AgreementOutcome {
        val current = records.read(shown.id) ?: return AgreementOutcome(AgreementResult.STALE)
        val now = clock()
        if (!current.visibleTo(actor, staff)) return AgreementOutcome(AgreementResult.DENIED)
        val expired = current.expire(now)
        if (expired !== current) {
            if (!records.change(current, expired)) return AgreementOutcome(AgreementResult.STALE)
            if (expired != shown || action != AgreementAction.CLAIM) {
                return AgreementOutcome(AgreementResult.STALE, expired)
            }
            return claim(expired, actor, valid)
        }
        if (current != shown) return AgreementOutcome(AgreementResult.STALE, current.forDisplay(now))
        if (current.pending?.needsReview(now) == true) return AgreementOutcome(AgreementResult.REVIEW)
        if (current.transferPending) return AgreementOutcome(AgreementResult.BUSY)
        if (action !in current.actions(actor, staff)) return AgreementOutcome(AgreementResult.DENIED)
        if (action == AgreementAction.CLAIM) return claim(current, actor, valid)
        if (!stillPresent()) return AgreementOutcome(AgreementResult.DENIED)
        val changed = current.decide(actor, staff, action, clock(), reason) ?: return AgreementOutcome(AgreementResult.INVALID)
        return if (records.decide(current, changed)) AgreementOutcome(AgreementResult.SUCCESS, changed)
        else AgreementOutcome(AgreementResult.STALE)
    }

    suspend fun judge(
        shown: Agreement, judge: Party, action: AgreementAction, amountForWorker: Int, reason: String,
        authorized: suspend () -> Boolean,
    ): AgreementOutcome {
        val current = records.read(shown.id) ?: return AgreementOutcome(AgreementResult.STALE)
        if (current.involves(judge.id) || !authorized()) return AgreementOutcome(AgreementResult.DENIED)
        if (current != shown || current.phase != AgreementPhase.DISPUTED) return AgreementOutcome(AgreementResult.STALE)
        val decision = current.judge(judge, action, amountForWorker, reason, clock())
            ?: return AgreementOutcome(AgreementResult.INVALID)
        if (!records.decide(current, decision)) return AgreementOutcome(AgreementResult.STALE)
        Logging.info("Agreement ruled id={} judge={} workerCoins={} customerCoins={}",
            current.id, judge.id, decision.workerPay, decision.customerRefund)
        return AgreementOutcome(AgreementResult.SUCCESS, decision)
    }

    private suspend fun claim(current: Agreement, actor: UUID, valid: () -> Boolean): AgreementOutcome {
        val intent = current.beginClaim(actor, clock(), UUID.randomUUID()) ?: return AgreementOutcome(AgreementResult.DENIED)
        return transfer(current, intent, valid)
    }

    private suspend fun transfer(before: Agreement?, intent: Agreement, valid: () -> Boolean): AgreementOutcome {
        val attempt = checkNotNull(intent.pending)
        try {
            if (!records.begin(before, intent)) return AgreementOutcome(AgreementResult.STALE)
            if (before == null) {
                // Concurrent offers from different backends have different IDs. Count the inserted intent too.
                val active = records.rows().values.filter { it.customer.id == intent.customer.id && !it.expire(clock()).closed }
                if (active.size > AgreementLimits.MAX_OPEN || active.any { it.id != intent.id &&
                        it.contractor.id == intent.contractor.id && it.phase in listOf(AgreementPhase.FUNDING, AgreementPhase.OFFER)
                    }) {
                    if (records.finish(intent, null)) return AgreementOutcome(AgreementResult.LIMIT)
                    return AgreementOutcome(AgreementResult.REVIEW)
                }
            }
            var calling = intent
            val evidence = wallet.executeOnce(attempt, valid) { receipt ->
                val saved = intent.withOpening(receipt)
                records.begin(intent, saved).also { if (it) calling = saved }
            }
            val recorded = checkNotNull(calling.pending)
            val result = calling.finishTransfer(recorded, recorded.finish(evidence), clock())
            if (records.finish(calling, result)) {
                val status = when (evidence.status) {
                    TransferStatus.CONFIRMED -> AgreementResult.SUCCESS
                    TransferStatus.INSUFFICIENT -> AgreementResult.INSUFFICIENT_FUNDS
                    TransferStatus.REJECTED -> AgreementResult.UNAVAILABLE
                    TransferStatus.UNKNOWN -> AgreementResult.REVIEW
                }
                if (status != AgreementResult.REVIEW) return AgreementOutcome(status, result)
            }
        } catch (_: Exception) {
            // The intent may already be durable. Neither a lost acknowledgement nor a failed read authorizes a retry.
        }
        Logging.warn("Agreement requires reconciliation agreement={} operation={}", intent.id, attempt.operation)
        return AgreementOutcome(AgreementResult.REVIEW)
    }

    /** Only expired, unsigned proposals change automatically. Never drop unclaimed or ambiguous money. */
    suspend fun maintain(now: Long) {
        for (row in records.rows().values) {
            val expired = row.expire(now)
            when {
                row !== expired -> records.change(row, expired)
                row.completed && now - row.updatedAt > TimeUnit.DAYS.toMillis(30) -> records.change(row, null)
            }
        }
    }
}

package ru.arc.board.money

import java.util.UUID
import java.util.concurrent.CompletionStage

private const val BOARD_REASON_PREFIX = "arc-board:"
private const val BANK_REASON_PREFIX = "arc-blokbank:"

internal enum class BoardTransfer(private val reasonKey: String, val withdraw: Boolean) {
    AD("${BOARD_REASON_PREFIX}ad", true),
    RESERVE("${BOARD_REASON_PREFIX}reserve", true),
    PAYOUT("${BOARD_REASON_PREFIX}payout", false),
    REFUND("${BOARD_REASON_PREFIX}refund", false),
    BANK_DEPOSIT("${BANK_REASON_PREFIX}deposit", true),
    BANK_RETURN("${BANK_REASON_PREFIX}return", false),
    BANK_LOAN("${BANK_REASON_PREFIX}loan", false),
    BANK_REPAY("${BANK_REASON_PREFIX}repay", true),
    ;

    val isBank: Boolean get() = isBankReason(reasonKey)

    fun reason(operationId: UUID): String = "$reasonKey:$operationId"

    fun matchesDirection(amount: Double): Boolean = amount.isFinite() &&
        (if (withdraw) amount < 0.0 else amount > 0.0)

    companion object {
        private val reasonPattern =
            Regex("((?:$BOARD_REASON_PREFIX|$BANK_REASON_PREFIX)[a-z]+):[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

        fun isBankReason(reason: String): Boolean = reason.startsWith(BANK_REASON_PREFIX, ignoreCase = true)

        fun fromReason(reason: String): BoardTransfer? {
            if (!reason.startsWith(BOARD_REASON_PREFIX) && !reason.startsWith(BANK_REASON_PREFIX)) return null
            val match = reasonPattern.matchEntire(reason) ?: return null
            return entries.firstOrNull { it.reasonKey == match.groupValues[1] }
        }
    }
}

enum class TransferStatus { CONFIRMED, INSUFFICIENT, REJECTED, UNKNOWN }

/** Minor-unit evidence is present only for balances representable in whole minor units. */
data class TransferEvidence(
    val status: TransferStatus,
    val beforeMinor: Long? = null,
    val afterMinor: Long? = null,
    val code: String = "",
)

/**
 * Call once on a worker for a durable intent. On that worker, [transfer] records the
 * opening balance through the supplied callback before dispatching the native call.
 * Reconcile UNKNOWN without repeating the mutation.
 */
internal fun interface BoardWallet {
    fun transfer(
        playerId: UUID,
        amountMinor: Long,
        kind: BoardTransfer,
        operationId: UUID,
        valid: () -> Boolean,
        saveOpening: (Double) -> CompletionStage<Boolean>,
    ): CompletionStage<TransferEvidence>
}

package ru.arc.board.money

import java.util.UUID
import java.util.concurrent.CompletionStage

internal enum class BoardTransfer(val reasonPart: String, val withdraw: Boolean) {
    AD("ad", true),
    RESERVE("reserve", true),
    PAYOUT("payout", false),
    REFUND("refund", false),
    ;

    fun reason(operationId: UUID): String = "arc-board:$reasonPart:$operationId"

    companion object {
        private val reasonPattern = Regex("arc-board:([a-z]+):[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

        fun fromReason(reason: String): BoardTransfer? {
            if (!reason.startsWith("arc-board:")) return null
            val match = reasonPattern.matchEntire(reason) ?: return null
            return entries.firstOrNull { it.reasonPart == match.groupValues[1] }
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

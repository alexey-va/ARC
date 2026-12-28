package ru.arc.board

import ru.arc.board.money.BoardTransfer
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferEvidence
import ru.arc.board.money.TransferStatus
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.future.await
import kotlinx.coroutines.future.future
import java.util.UUID
import java.util.concurrent.TimeUnit

/** An attempt is persisted in the same Redis field as the goods it pays for. */
internal data class BoardReceipt(
    val operation: UUID,
    val account: UUID,
    val kind: BoardTransfer,
    val amountMinor: Long,
    val startedAt: Long,
    val state: ReceiptState = ReceiptState.CALLING,
    val beforeMinor: Long? = null,
    val afterMinor: Long? = null,
    val code: String = "",
    val openingBalance: Double? = null,
) {
    val confirmed: Boolean get() = state == ReceiptState.CONFIRMED
    fun needsReview(now: Long) = state == ReceiptState.UNKNOWN ||
        state == ReceiptState.CALLING && now - startedAt >= TimeUnit.MINUTES.toMillis(2)

    fun finish(evidence: TransferEvidence): BoardReceipt? = when (evidence.status) {
        TransferStatus.INSUFFICIENT, TransferStatus.REJECTED -> null
        else -> copy(
            state = if (evidence.status == TransferStatus.CONFIRMED) ReceiptState.CONFIRMED else ReceiptState.UNKNOWN,
            beforeMinor = evidence.beforeMinor, afterMinor = evidence.afterMinor, code = evidence.code.take(80),
        )
    }

    fun validate(expected: BoardTransfer, player: UUID, amount: Long) {
        require(kind == expected && account == player && amountMinor == amount && amount != 0L)
        require(startedAt > 0 && code.length <= 80 && ReceiptState.entries.contains(state))
        requireNotNull(operation)
        openingBalance?.let { require(it.isFinite() && it >= 0.0) }
    }
}

internal enum class ReceiptState { CALLING, CONFIRMED, UNKNOWN }

/** Only a caller that won and verified the attempt may cross the provider boundary. */
internal suspend fun BoardWallet.executeOnce(
    attempt: BoardReceipt,
    valid: () -> Boolean,
    saveOpening: suspend (BoardReceipt) -> Boolean,
): TransferEvidence {
    check(attempt.state == ReceiptState.CALLING)
    return try {
        coroutineScope {
            transfer(attempt.account, attempt.amountMinor, attempt.kind, attempt.operation, valid) { balance ->
                future { saveOpening(attempt.copy(openingBalance = balance)) }
            }.await()
        }
    } catch (failure: Exception) {
        // Loss of the continuation says nothing about whether the provider applied the change.
        TransferEvidence(TransferStatus.UNKNOWN, code = failure.javaClass.simpleName)
    }
}

package ru.arc.board.money

import dev.unnm3d.rediseconomy.api.RedisEconomyAPI
import dev.unnm3d.rediseconomy.currency.Currency
import ru.arc.ARC
import ru.arc.audit.AuditManager
import ru.arc.audit.BalanceEvidence
import ru.arc.audit.EconomyActionClassifier
import ru.arc.audit.EconomyAttributionResolver
import ru.arc.audit.EconomyLedgerContext
import ru.arc.audit.EconomySessionSnapshot
import ru.arc.core.LifecycleTaskScope
import ru.arc.economy.minorToDouble
import ru.arc.economy.paymentPlayerName
import ru.arc.economy.toExactMinor
import ru.arc.util.Logging.warn
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.absoluteValue

/**
 * Performs one cached Vault mutation on Paper's owning thread. Redis reads run on workers.
 * The caller composes the result without waiting on the worker that runs confirmation.
 */
internal class RedisBoardWallet(
    private val tasks: LifecycleTaskScope,
    private val apiProvider: () -> RedisEconomyAPI? = { RedisEconomyAPI.getAPI() },
    private val submitConfirmation: (() -> TransferEvidence) -> CompletionStage<TransferEvidence> =
        { confirmation -> ARC.instance.submitBackground(confirmation) },
) : BoardWallet {
    override fun transfer(
        playerId: UUID,
        amountMinor: Long,
        kind: BoardTransfer,
        operationId: UUID,
        valid: () -> Boolean,
        saveOpening: (Double) -> CompletionStage<Boolean>,
    ): CompletionStage<TransferEvidence> {
        val amount = amountMinor.minorToDouble()
        if (amountMinor == 0L || kind.withdraw != (amountMinor < 0L) ||
            !amount.supportsMinorPrecision() || amount.exactMinorEvidence() != amountMinor
        ) {
            return rejected("invalid_transfer_amount")
        }
        val token = try {
            tasks.token()
        } catch (_: IllegalStateException) {
            return rejected("lifecycle_stale")
        }

        return try {
            val api = apiProvider() ?: return rejected("provider_unavailable")
            val currency = api.getCurrencyByName(VAULT) ?: return rejected("provider_unavailable")
            if (!currency.safeVault()) return rejected("provider_currency_unavailable")
            if (!currency.hasAccount(playerId)) return rejected("provider_account_missing")
            val cached = currency.getBalance(playerId).safeBalance() ?: return rejected("provider_balance_invalid")
            val before = readBalance(currency, playerId, BEFORE_TIMEOUT_MILLIS)
                ?: return rejected("provider_balance_unavailable")
            if (before != cached) return rejected("provider_balance_changed", before)
            // Match the native addition/subtraction with the original balance and the exact payment amount.
            val expected = before + amount
            if (expected < 0.0) {
                return CompletableFuture.completedFuture(TransferEvidence(TransferStatus.INSUFFICIENT, before.exactMinorEvidence()))
            }
            if (expected.safeBalance() == null) return rejected("provider_balance_invalid", before)
            val transfer = PreparedTransfer(playerId, operationId, amount, kind.reason(operationId), api, currency, before, expected)
            val opening = try {
                saveOpening(before).handle { saved, failure -> failure == null && saved == true }
            } catch (failure: Exception) {
                if (failure is InterruptedException) Thread.currentThread().interrupt()
                return rejected("opening_unconfirmed", before)
            }
            opening.thenCompose { saved ->
                if (saved) dispatch(transfer, token, valid) else rejected("opening_unconfirmed", before)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            rejected("provider_read_interrupted")
        } catch (_: RuntimeException) {
            rejected("provider_unavailable")
        } catch (_: LinkageError) {
            rejected("provider_unavailable")
        }
    }

    private fun dispatch(
        transfer: PreparedTransfer,
        token: LifecycleTaskScope.Token,
        valid: () -> Boolean,
    ): CompletionStage<TransferEvidence> =
        tasks.callSync(token) { mutate(transfer, token, valid) }.handle { result, failure ->
            if (failure == null) result else {
                val cause = if (failure is CompletionException) failure.cause ?: failure else failure
                if (cause is Error && cause !is LinkageError) throw cause
                rejected(if (cause is CancellationException) "lifecycle_stale" else "native_dispatch_failed", transfer.before)
            }
        }.thenCompose { it }

    private fun mutate(
        transfer: PreparedTransfer,
        token: LifecycleTaskScope.Token,
        valid: () -> Boolean,
    ): CompletionStage<TransferEvidence> {
        val playerId = transfer.playerId
        val api = transfer.api
        val currency = transfer.currency
        val before = transfer.before
        var called = false
        try {
            if (apiProvider() !== api || api.getCurrencyByName(VAULT) !== currency || !currency.safeVault()) {
                return rejected("provider_changed", before)
            }
            if (!currency.hasAccount(playerId) || currency.getBalance(playerId).safeBalance() != before) {
                return rejected("provider_balance_changed", before)
            }
            val name = api.paymentPlayerName(playerId, lastKnownName = null)?.takeIf(String::isNotBlank)
                ?: return rejected("player_offline", before)
            val session = AuditManager.session(playerId)
            val submittedAt = System.currentTimeMillis()
            if (!valid() || !tasks.isCurrent(token)) return rejected("transfer_stale", before)

            called = true
            val amount = transfer.amount
            val response = try {
                if (amount < 0.0) currency.withdrawPlayer(playerId, name, -amount, transfer.reason)
                else currency.depositPlayer(playerId, name, amount, transfer.reason)
            } catch (_: RuntimeException) {
                null
            }
            val cachedAfter = currency.getBalance(playerId).safeBalance()
            val verdict = when {
                response == null -> ProviderVerdict.UNCONFIRMED
                !response.transactionSuccess() && cachedAfter == before -> ProviderVerdict.REFUSED
                response.transactionSuccess() && response.amount == amount.absoluteValue &&
                    response.balance.safeBalance() == transfer.expected && cachedAfter == transfer.expected -> ProviderVerdict.ACCEPTED
                else -> ProviderVerdict.UNCONFIRMED
            }
            return submitConfirmation { confirm(transfer, verdict, name, session, submittedAt) }.exceptionally { failure ->
                val cause = if (failure is CompletionException) failure.cause ?: failure else failure
                if (cause is Error && cause !is LinkageError) throw cause
                TransferEvidence(TransferStatus.UNKNOWN, before.exactMinorEvidence(), code = "provider_readback_unavailable")
            }
        } catch (_: RuntimeException) {
            // Once the provider call starts, its effects may survive an exception or a worker shutdown.
        } catch (_: LinkageError) {
            // An optional provider can disappear or expose a different API after reload.
        }
        return if (called) {
            CompletableFuture.completedFuture(TransferEvidence(TransferStatus.UNKNOWN, before.exactMinorEvidence(), code = "provider_call_unconfirmed"))
        }
        else rejected("native_check_failed", before)
    }

    private fun confirm(
        transfer: PreparedTransfer,
        verdict: ProviderVerdict,
        playerName: String,
        session: EconomySessionSnapshot?,
        submittedAt: Long,
    ): TransferEvidence {
        val playerId = transfer.playerId
        val currency = transfer.currency
        val before = transfer.before.exactMinorEvidence()
        val target = if (verdict == ProviderVerdict.REFUSED) transfer.before else transfer.expected
        var observed: Double? = null
        try {
            repeat(READBACK_ATTEMPTS) { attempt ->
                val persisted = readBalance(currency, playerId, READBACK_TIMEOUT_MILLIS)
                if (persisted != null) observed = persisted
                if (persisted != null && persisted == target && currency.getBalance(playerId).safeBalance() == target) {
                    val after = persisted.exactMinorEvidence()
                    return when (verdict) {
                        ProviderVerdict.ACCEPTED -> {
                            auditConfirmed(transfer, playerName, session, submittedAt)
                            TransferEvidence(TransferStatus.CONFIRMED, before, after)
                        }
                        ProviderVerdict.REFUSED ->
                            TransferEvidence(TransferStatus.REJECTED, before, after, "provider_rejected")
                        ProviderVerdict.UNCONFIRMED ->
                            TransferEvidence(TransferStatus.UNKNOWN, before, after, "provider_call_unconfirmed")
                    }
                }
                if (attempt + 1 < READBACK_ATTEMPTS) Thread.sleep(READBACK_DELAY_MILLIS)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return TransferEvidence(TransferStatus.UNKNOWN, before, observed?.exactMinorEvidence(), "provider_readback_unconfirmed")
    }

    private fun auditConfirmed(
        transfer: PreparedTransfer,
        playerName: String,
        session: EconomySessionSnapshot?,
        submittedAt: Long,
    ) {
        val attribution = EconomyAttributionResolver.resolve("${transfer.reason}\nCall:${javaClass.name}", transfer.amount, VAULT, ARC.serverName)
        val context = EconomyLedgerContext(
            accountId = transfer.playerId.toString(),
            correlationId = transfer.operationId.toString(),
            world = session?.world,
            sessionId = session?.sessionId,
            sessionStartedAt = session?.startedAt,
            balanceBefore = transfer.before,
            balanceAfter = transfer.expected,
            balanceEvidence = BalanceEvidence.EXACT_BEFORE_AFTER,
            requestedAmount = transfer.amount,
            action = EconomyActionClassifier.classify(attribution.metadata.source, transfer.amount, attribution.reason).label,
            capturedAt = submittedAt,
        )
        try {
            AuditManager.economyOperation(playerName, transfer.amount, attribution.type, attribution.reason, attribution.metadata, context)
        } catch (_: RuntimeException) {
            // Audit storage cannot reverse a confirmed transfer.
            warn("Could not submit confirmed board transfer {} to economy audit", transfer.operationId)
        }
    }

    private data class PreparedTransfer(
        val playerId: UUID,
        val operationId: UUID,
        val amount: Double,
        val reason: String,
        val api: RedisEconomyAPI,
        val currency: Currency,
        val before: Double,
        val expected: Double,
    )

    private enum class ProviderVerdict { ACCEPTED, REFUSED, UNCONFIRMED }

    private companion object {
        const val VAULT = "vault"
        const val BEFORE_TIMEOUT_MILLIS = 500L
        const val READBACK_TIMEOUT_MILLIS = 175L
        const val READBACK_ATTEMPTS = 5
        const val READBACK_DELAY_MILLIS = 30L

        fun Currency.safeVault(): Boolean = isEnabled && currencyName == VAULT && transactionTax == 0.0
        fun Double.supportsMinorPrecision(): Boolean = isFinite() && Math.ulp(this) * 4 < 0.001
        fun Double.safeBalance(): Double? = takeIf { it >= 0.0 && it.supportsMinorPrecision() }

        fun Double.exactMinorEvidence(): Long? =
            try { toExactMinor() } catch (_: ArithmeticException) { null }

        fun rejected(code: String, before: Double? = null): CompletableFuture<TransferEvidence> =
            CompletableFuture.completedFuture(TransferEvidence(TransferStatus.REJECTED, before?.exactMinorEvidence(), code = code))

        fun readBalance(currency: Currency, playerId: UUID, timeoutMillis: Long): Double? =
            try {
                currency.getAccountRedis(playerId).toCompletableFuture().get(timeoutMillis, TimeUnit.MILLISECONDS)?.safeBalance()
            } catch (_: TimeoutException) {
                null
            } catch (_: ExecutionException) {
                null
            } catch (_: RuntimeException) {
                null
            }
    }
}

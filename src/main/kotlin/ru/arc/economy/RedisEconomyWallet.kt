package ru.arc.economy

import com.google.common.cache.Cache
import com.google.common.cache.CacheBuilder
import dev.unnm3d.rediseconomy.api.RedisEconomyAPI
import dev.unnm3d.rediseconomy.transaction.AccountID
import org.bukkit.Bukkit
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

data class CurrencyMoneyEvidence(
    val providerAccepted: Boolean?,
    val providerCallAttempted: Boolean,
    val balanceAfterMinor: Long?,
    val failureCode: String? = null,
)

data class CurrencyTransactionEvidence(
    val transactionId: String?,
    val historyAvailable: Boolean,
) {
    val found: Boolean get() = transactionId != null
}

interface CurrencyWallet {
    val available: Boolean

    /** Returns a wallet for an explicitly named RedisEconomy currency. */
    fun walletForCurrency(currency: String): CurrencyWallet? =
        if (currency == "vault") this else null

    fun balanceMinor(playerId: UUID): Long?

    fun withdraw(
        playerId: UUID,
        amountMinor: Long,
        reason: String,
        expectedBalanceBeforeMinor: Long,
    ): CurrencyMoneyEvidence

    fun deposit(
        playerId: UUID,
        amountMinor: Long,
        reason: String,
        expectedBalanceBeforeMinor: Long,
    ): CurrencyMoneyEvidence

    fun findTransaction(
        playerId: UUID,
        amountMinor: Long,
        reason: String,
        notBeforeMillis: Long,
    ): CompletableFuture<CurrencyTransactionEvidence> =
        CompletableFuture.completedFuture(CurrencyTransactionEvidence(null, false))
}

// The UUID overloads update the username index, including on other servers.
// A reverse lookup alone can return any historic alias, including a currency name.
internal fun RedisEconomyAPI.paymentPlayerName(playerId: UUID, lastKnownName: String?): String? {
    Bukkit.getPlayer(playerId)?.takeIf { it.isOnline }?.let { return it.name }
    val name = lastKnownName?.takeIf(String::isNotBlank) ?: return null
    if (getUUIDFromUsernameCache(name) != playerId) return null
    val owner = Bukkit.getPlayerExact(name) ?: Bukkit.getOfflinePlayerIfCached(name)
    return name.takeIf { owner == null || owner.uniqueId == playerId }
}

private data class MountDebit(val playerId: UUID, val currency: String, val transaction: String, val amountMinor: Long)

/** Exact RedisEconomy 4.5.12 adapter shared by mount purchases and physical rewards. Provider mutation calls are never retried. */
class RedisEconomyWallet private constructor(
    private val apiProvider: () -> RedisEconomyAPI?,
    private val currencyName: String,
    private val payers: Cache<MountDebit, String>,
) : CurrencyWallet {
    constructor(
        apiProvider: () -> RedisEconomyAPI? = RedisEconomyAPI::getAPI,
        currencyName: String = "vault",
    ) : this(apiProvider, currencyName, CacheBuilder.newBuilder().maximumSize(512).expireAfterWrite(1, TimeUnit.HOURS).build())

    override val available: Boolean get() = apiProvider()?.getCurrencyByName(currencyName) != null

    override fun walletForCurrency(currency: String): CurrencyWallet? =
        if (currency == currencyName) this else RedisEconomyWallet(apiProvider, currency, payers)

    override fun balanceMinor(playerId: UUID): Long? =
        runCatching { apiProvider()?.getCurrencyByName(currencyName)?.getBalance(playerId)?.toProviderMinorOrNull() }.getOrNull()

    override fun withdraw(
        playerId: UUID,
        amountMinor: Long,
        reason: String,
        expectedBalanceBeforeMinor: Long,
    ): CurrencyMoneyEvidence = mutate(playerId, amountMinor, reason, expectedBalanceBeforeMinor, deposit = false)

    override fun deposit(
        playerId: UUID,
        amountMinor: Long,
        reason: String,
        expectedBalanceBeforeMinor: Long,
    ): CurrencyMoneyEvidence = mutate(playerId, amountMinor, reason, expectedBalanceBeforeMinor, deposit = true)

    override fun findTransaction(
        playerId: UUID,
        amountMinor: Long,
        reason: String,
        notBeforeMillis: Long,
    ): CompletableFuture<CurrencyTransactionEvidence> {
        require(amountMinor != 0L) { "Mount provider history amount cannot be zero" }
        require(REASON_PATTERN.matches(reason)) { "Invalid mount provider history reason" }
        val api = apiProvider()
            ?: return CompletableFuture.completedFuture(CurrencyTransactionEvidence(null, false))
        val currency = api.getCurrencyByName(currencyName)
            ?: return CompletableFuture.completedFuture(CurrencyTransactionEvidence(null, false))
        if (!currency.shouldSaveTransactions()) {
            return CompletableFuture.completedFuture(CurrencyTransactionEvidence(null, false))
        }
        return api.exchange
            .getTransactions(AccountID(playerId), HISTORY_LIMIT)
            .toCompletableFuture()
            .handle { transactions, failure ->
                if (failure != null || transactions == null) return@handle CurrencyTransactionEvidence(null, false)
                val match =
                    transactions.entries.firstOrNull { (_, transaction) ->
                        transaction.timestamp >= notBeforeMillis &&
                            transaction.currencyName == currency.currencyName &&
                            transaction.reason.orEmpty().lineSequence().firstOrNull() == reason &&
                            transaction.amount.toProviderMinorOrNull() == amountMinor
                    }
                CurrencyTransactionEvidence(match?.key?.toString(), true)
            }
    }

    private fun mutate(
        playerId: UUID,
        amountMinor: Long,
        reason: String,
        expectedBalanceBeforeMinor: Long,
        deposit: Boolean,
    ): CurrencyMoneyEvidence {
        require(amountMinor > 0L) { "Mount money mutation must be positive" }
        require(REASON_PATTERN.matches(reason)) { "Invalid mount money mutation reason" }
        val api = apiProvider() ?: return CurrencyMoneyEvidence(false, false, null, "provider_unavailable")
        val currency = api.getCurrencyByName(currencyName)
            ?: return CurrencyMoneyEvidence(false, false, null, "provider_unavailable")
        val before = currency.getBalance(playerId).toProviderMinorOrNull()
            ?: return CurrencyMoneyEvidence(false, false, null, "provider_balance_unavailable")
        if (before != expectedBalanceBeforeMinor) {
            return CurrencyMoneyEvidence(false, false, before, "provider_balance_changed_before_call")
        }
        if (currency.transactionTax != 0.0) {
            return CurrencyMoneyEvidence(false, false, before, "provider_transaction_tax_nonzero")
        }
        // Ownership checks may finish after logout. Only the exact matching refund
        // can use the name observed at debit, never a reward or a different wallet.
        val debit = MountDebit(playerId, currencyName, reason.substringAfter(':'), amountMinor)
        val refundName = if (deposit && reason.startsWith("arc-mount-refund:")) payers.getIfPresent(debit) else null
        val playerName = api.paymentPlayerName(playerId, refundName)
            ?: return CurrencyMoneyEvidence(false, false, before, "player_name_unavailable")
        val amount = BigDecimal.valueOf(amountMinor, 2).toDouble()
        val response = try {
            if (deposit) currency.depositPlayer(playerId, playerName, amount, reason)
            else currency.withdrawPlayer(playerId, playerName, amount, reason)
        } catch (_: Throwable) {
            null
        }
        val after = currency.getBalance(playerId).toProviderMinorOrNull()
        // The purchase coordinator accepts an exact balance delta even if the response was lost.
        if (!deposit && reason.startsWith("arc-mount:") && after == before - amountMinor) {
            payers.put(debit, playerName)
        } else if (deposit && reason.startsWith("arc-mount-refund:")) {
            payers.invalidate(debit)
        }
        val accepted = response?.transactionSuccess()
        return CurrencyMoneyEvidence(
            providerAccepted = accepted,
            providerCallAttempted = true,
            balanceAfterMinor = after,
            failureCode = when (accepted) {
                true -> null
                false -> "provider_rejected"
                null -> "provider_threw"
            },
        )
    }

    companion object {
        private const val HISTORY_LIMIT = 512
        private val REASON_PATTERN = Regex("arc-(?:mount(?:-refund)?|reward):[0-9a-f-]{36}")
    }
}

internal fun Double.toProviderMinorOrNull(): Long? {
    if (!isFinite()) return null
    val scaled = this * 100.0
    if (!scaled.isFinite() || scaled < Long.MIN_VALUE.toDouble() || scaled > Long.MAX_VALUE.toDouble()) return null
    val nearest = scaled.roundToLong()
    return nearest.takeIf { abs(scaled - nearest.toDouble()) <= PROVIDER_MINOR_DRIFT_TOLERANCE }
}

private const val PROVIDER_MINOR_DRIFT_TOLERANCE = 0.05

internal fun Double.toExactMinor(): Long =
    BigDecimal.valueOf(this)
        .movePointRight(2)
        .setScale(0, RoundingMode.UNNECESSARY)
        .longValueExact()

internal fun Long.minorToDouble(): Double = BigDecimal.valueOf(this, 2).toDouble()

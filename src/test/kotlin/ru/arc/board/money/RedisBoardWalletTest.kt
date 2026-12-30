package ru.arc.board.money

import dev.unnm3d.rediseconomy.api.RedisEconomyAPI
import dev.unnm3d.rediseconomy.api.TransactionEvent
import dev.unnm3d.rediseconomy.currency.Currency
import dev.unnm3d.rediseconomy.transaction.AccountID
import dev.unnm3d.rediseconomy.transaction.Transaction
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import net.milkbowl.vault.economy.EconomyResponse
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.audit.AdminEconomyCommandTracker
import ru.arc.audit.AuditManager
import ru.arc.audit.AuditMetadata
import ru.arc.audit.BalanceEvidence
import ru.arc.audit.EconomyFlow
import ru.arc.audit.EconomyLedgerContext
import ru.arc.audit.EconomySource
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.hooks.RedisEcoListener
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit

class RedisBoardWalletTest : StringSpec({
    "publishes one confirmed ad burn with a verified player name even without a provider event" {
        walletTest {
            outcome(BoardTransfer.AD, -115L) shouldBe TransferEvidence(TransferStatus.CONFIRMED, 10_000L, 9_885L)
            calls.single() shouldBe ProviderCall(player.name, -1.15, BoardTransfer.AD.reason(operationId))
            reads shouldBe 2
            audit.single().let {
                it.flow shouldBe EconomyFlow.BURN
                it.amount shouldBe -1.15
                it.context.correlationId shouldBe operationId.toString()
                it.context.accountId shouldBe player.uniqueId.toString()
                it.context.balanceEvidence shouldBe BalanceEvidence.EXACT_BEFORE_AFTER
                it.context.balanceBefore shouldBe 100.0
                it.context.balanceAfter shouldBe 98.85
            }
        }
    }

    "audits reserve, payout and refund once as transfers when the provider also emits events" {
        walletTest {
            emitsProviderEvents = true
            outcome(BoardTransfer.RESERVE, -125L).status shouldBe TransferStatus.CONFIRMED
            outcome(BoardTransfer.PAYOUT, 25L).status shouldBe TransferStatus.CONFIRMED
            outcome(BoardTransfer.REFUND, 100L).status shouldBe TransferStatus.CONFIRMED
            calls.map { it.signedAmount } shouldBe listOf(-1.25, 0.25, 1.0)
            audit.map { it.flow } shouldBe List(3) { EconomyFlow.TRANSFER }
            audit.map { it.context.action } shouldBe listOf(
                "player_contract_reserve",
                "player_contract_payout",
                "player_contract_refund",
            )
        }
    }

    "audits one Blokbank deposit and one return as transfers when the provider also emits events" {
        walletTest {
            emitsProviderEvents = true
            outcome(BoardTransfer.BANK_DEPOSIT, -125L) shouldBe
                TransferEvidence(TransferStatus.CONFIRMED, 10_000L, 9_875L)
            val depositId = operationId
            outcome(BoardTransfer.BANK_RETURN, 150L) shouldBe
                TransferEvidence(TransferStatus.CONFIRMED, 9_875L, 10_025L)
            val returnId = operationId

            calls shouldBe listOf(
                ProviderCall(player.name, -1.25, "arc-blokbank:deposit:$depositId"),
                ProviderCall(player.name, 1.50, "arc-blokbank:return:$returnId"),
            )
            audit.map { it.metadata.source } shouldBe List(2) { EconomySource.BLOKBANK }
            audit.map { it.flow } shouldBe List(2) { EconomyFlow.TRANSFER }
            audit.map { it.context.action } shouldBe listOf("blokbank_deposit", "blokbank_return")
            audit.map { it.context.correlationId } shouldBe listOf(depositId.toString(), returnId.toString())
        }
    }

    "audits a Blokbank loan as a single mint and repayment as a single burn with provider events" {
        walletTest {
            emitsProviderEvents = true
            readAfter = { attempt ->
                if (attempt == 1) CompletableFuture() else CompletableFuture.completedFuture(cached)
            }
            outcome(BoardTransfer.BANK_LOAN, 100_000L) shouldBe
                TransferEvidence(TransferStatus.CONFIRMED, 10_000L, 110_000L)
            val loanId = operationId
            reads shouldBe 3

            readAfter = { CompletableFuture.completedFuture(cached) }
            outcome(BoardTransfer.BANK_REPAY, -105_000L) shouldBe
                TransferEvidence(TransferStatus.CONFIRMED, 110_000L, 5_000L)
            val repayId = operationId

            calls shouldBe listOf(
                ProviderCall(player.name, 1_000.0, "arc-blokbank:loan:$loanId"),
                ProviderCall(player.name, -1_050.0, "arc-blokbank:repay:$repayId"),
            )
            audit.map { it.metadata.source } shouldBe List(2) { EconomySource.BLOKBANK }
            audit.map { it.metadata.currency } shouldBe List(2) { "vault" }
            audit.map { it.flow } shouldBe listOf(EconomyFlow.MINT, EconomyFlow.BURN)
            audit.map { it.amount } shouldBe listOf(1_000.0, -1_050.0)
            audit.map { it.context.action } shouldBe listOf("blokbank_loan", "blokbank_repay")
            audit.map { it.context.correlationId } shouldBe listOf(loanId.toString(), repayId.toString())
        }
    }

    "does not suppress invalid Blokbank provider events or reclassify them as admin mint" {
        walletTest {
            AdminEconomyCommandTracker.track(listOf("money", player.name, "vault", "give", "1.25"), "console") shouldBe true
            emitProviderEvent(1.25, BoardTransfer.BANK_REPAY.reason(operationId))
            val admin = AdminEconomyCommandTracker.consumeDelta(player.name, 1.25)
            admin?.actor shouldBe "console"
            emitProviderEvent(1.25, BoardTransfer.BANK_DEPOSIT.reason(operationId))
            emitProviderEvent(-1.25, BoardTransfer.BANK_LOAN.reason(operationId))
            emitProviderEvent(1.25, BoardTransfer.BANK_RETURN.reason(operationId), "tokens")
            emitProviderEvent(1.25, BoardTransfer.BANK_LOAN.reason(operationId), "tokens")
            emitProviderEvent(-1.25, "arc-blokbank:unsupported:$operationId")

            audit.map { it.metadata.source } shouldBe List(6) { EconomySource.UNKNOWN }
            audit.map { it.flow } shouldBe List(6) { EconomyFlow.UNKNOWN }
            audit.map { it.metadata.currency } shouldBe listOf("vault", "vault", "vault", "tokens", "tokens", "vault")
            audit.map { it.context.action } shouldBe listOf(
                "source_credit", "source_credit", "source_debit", "source_credit", "source_credit", "source_debit",
            )
        }
    }

    "preserves a native sub-cent balance through a reserve and payout of 100 coins" {
        walletTest {
            val opening = 100.001
            cached = opening
            val reserved = opening - 100.0
            outcome(BoardTransfer.RESERVE, -10_000L) shouldBe TransferEvidence(TransferStatus.CONFIRMED)
            cached shouldBe reserved
            outcome(BoardTransfer.PAYOUT, 10_000L) shouldBe TransferEvidence(TransferStatus.CONFIRMED)
            cached shouldBe opening
            audit.map { it.context.balanceBefore to it.context.balanceAfter } shouldBe
                listOf(opening to reserved, reserved to opening)
            calls.map { it.signedAmount } shouldBe listOf(-100.0, 100.0)
        }
    }

    "holds a sub-cent disagreement before and after the provider mutation" {
        walletTest {
            cached = 100.001
            readBefore = { CompletableFuture.completedFuture(100.002) }
            outcome(BoardTransfer.RESERVE, -100L).code shouldBe "provider_balance_changed"
            calls.size shouldBe 0

            readBefore = { CompletableFuture.completedFuture(cached) }
            readAfter = { CompletableFuture.completedFuture(102.0) }
            outcome(BoardTransfer.PAYOUT, 200L).status shouldBe TransferStatus.UNKNOWN
            calls.size shouldBe 1
            audit.size shouldBe 0
        }
    }

    "saves the exact opening balance on the worker before the Paper callback" {
        walletTest {
            cached = 100.001
            val saved = CompletableFuture<Boolean>()
            val opening = CompletableFuture<Double>()
            val pending = request(BoardTransfer.REFUND, 2_500L, saveOpening = { before ->
                Thread.currentThread() shouldNotBe mainThread
                opening.complete(before)
                saved
            }) {
                Thread.currentThread() shouldBe mainThread
                saved.isDone shouldBe true
                true
            }
            opening.get(5, TimeUnit.SECONDS) shouldBe 100.001
            scheduler.executeImmediate()
            pending.isDone shouldBe false
            calls.size shouldBe 0

            saved.complete(true)
            scheduler.executeImmediate()
            pending.finish().status shouldBe TransferStatus.CONFIRMED
            calls.size shouldBe 1
        }
    }

    "rejects a refusal or exception saving the opening balance without reaching the provider" {
        walletTest {
            val failures: List<(Double) -> CompletionStage<Boolean>> = listOf(
                { CompletableFuture.completedFuture(false) },
                { CompletableFuture.failedFuture(IllegalStateException("opening write failed")) },
                { error("opening write threw") },
            )
            failures.forEach { save ->
                outcome(BoardTransfer.RESERVE, -100L, saveOpening = save) { error("native callback ran") } shouldBe
                    TransferEvidence(TransferStatus.REJECTED, 10_000L, code = "opening_unconfirmed")
            }
            reads shouldBe 3
            calls.size shouldBe 0
            audit.size shouldBe 0
        }
    }

    "retries only the Redis read when confirmation initially times out" {
        walletTest {
            readAfter = { attempt ->
                if (attempt == 1) CompletableFuture() else CompletableFuture.completedFuture(cached)
            }
            outcome(BoardTransfer.PAYOUT, 25L).status shouldBe TransferStatus.CONFIRMED
            reads shouldBe 3
            calls.size shouldBe 1
            audit.size shouldBe 1
        }
    }

    "holds an accepted payment after persistent read failure without retrying the mutation" {
        walletTest {
            emitsProviderEvents = true
            readAfter = { CompletableFuture.failedFuture(IllegalStateException("Redis unavailable")) }
            val result = outcome(BoardTransfer.PAYOUT, 25L)
            result shouldBe TransferEvidence(TransferStatus.UNKNOWN, 10_000L, code = "provider_readback_unconfirmed")
            reads shouldBe 6
            calls.size shouldBe 1
            audit.size shouldBe 0
        }
    }

    "retries only the Redis read for a bank deposit and holds an unconfirmed return" {
        walletTest {
            emitsProviderEvents = true
            readAfter = { attempt ->
                if (attempt == 1) CompletableFuture() else CompletableFuture.completedFuture(cached)
            }
            outcome(BoardTransfer.BANK_DEPOSIT, -125L).status shouldBe TransferStatus.CONFIRMED
            reads shouldBe 3
            calls.size shouldBe 1

            readAfter = { CompletableFuture.failedFuture(IllegalStateException("Redis unavailable")) }
            outcome(BoardTransfer.BANK_RETURN, 150L) shouldBe
                TransferEvidence(TransferStatus.UNKNOWN, 9_875L, code = "provider_readback_unconfirmed")
            reads shouldBe 9
            calls.map { it.signedAmount } shouldBe listOf(-1.25, 1.50)
            audit.map { it.context.action } shouldBe listOf("blokbank_deposit")
        }
    }

    "holds an unconfirmed Blokbank loan without depositing twice or publishing it as confirmed" {
        walletTest {
            emitsProviderEvents = true
            readAfter = { CompletableFuture.failedFuture(IllegalStateException("Redis unavailable")) }

            outcome(BoardTransfer.BANK_LOAN, 100_000L) shouldBe
                TransferEvidence(TransferStatus.UNKNOWN, 10_000L, code = "provider_readback_unconfirmed")
            cached shouldBe 1_100.0
            reads shouldBe 6
            calls.single() shouldBe ProviderCall(player.name, 1_000.0, "arc-blokbank:loan:$operationId")
            audit.size shouldBe 0
        }
    }

    "keeps a lost provider reply unknown even when the expected delta is visible" {
        walletTest {
            failure = ProviderFault.LOST_REPLY
            outcome(BoardTransfer.REFUND, 125L) shouldBe
                TransferEvidence(TransferStatus.UNKNOWN, 10_000L, 10_125L, "provider_call_unconfirmed")
            calls.size shouldBe 1
            audit.size shouldBe 0
        }
    }

    "acknowledges the provider refusal only after unchanged cache and Redis balances" {
        walletTest {
            failure = ProviderFault.REFUSAL
            outcome(BoardTransfer.PAYOUT, 125L) shouldBe
                TransferEvidence(TransferStatus.REJECTED, 10_000L, 10_000L, "provider_rejected")
            calls.size shouldBe 1
            audit.size shouldBe 0
        }
    }

    "rejects a stale request at the final main thread check" {
        walletTest {
            var checked = false
            outcome(BoardTransfer.AD, -25L) {
                Thread.currentThread() shouldBe mainThread
                checked = true
                false
            }.code shouldBe "transfer_stale"
            checked shouldBe true
            calls.size shouldBe 0
        }
    }

    "rejects a queued request after its lifecycle closes" {
        walletTest {
            val pending = request(BoardTransfer.REFUND, 25L) { error("stale callback ran") }
            pending.isDone shouldBe false
            tasks.cancelAll()
            scheduler.executeImmediate()
            pending.finish().code shouldBe "lifecycle_stale"
            calls.size shouldBe 0
        }
    }

    "rejects a player who left before the owning thread callback" {
        walletTest {
            val pending = request(BoardTransfer.RESERVE, -25L)
            player.disconnect()
            scheduler.executeImmediate()
            pending.finish().code shouldBe "player_offline"
            verify(exactly = 0) { api.getUsernameFromUUIDCache(any()) }
            calls.size shouldBe 0
        }
    }

    "rejects a balance change before main thread dispatch" {
        walletTest {
            val pending = request(BoardTransfer.AD, -25L)
            cached = 98.0
            scheduler.executeImmediate()
            pending.finish().code shouldBe "provider_balance_changed"
            calls.size shouldBe 0
        }
    }

    "returns insufficient funds and refuses the wrong currency, tax and sign before any mutation" {
        walletTest {
            outcome(BoardTransfer.AD, -10_001L) shouldBe TransferEvidence(TransferStatus.INSUFFICIENT, 10_000L)
            outcome(BoardTransfer.AD, 25L).code shouldBe "invalid_transfer_amount"
            every { currency.transactionTax } returns 0.01
            outcome(BoardTransfer.PAYOUT, 25L).code shouldBe "provider_currency_unavailable"
            every { currency.transactionTax } returns 0.0
            every { currency.currencyName } returns "tokens"
            outcome(BoardTransfer.PAYOUT, 25L).code shouldBe "provider_currency_unavailable"
            reads shouldBe 1
            calls.size shouldBe 0
        }
    }

    "rejects a reversed sign, zero and non-Vault currency for Blokbank before provider mutation" {
        walletTest {
            val validAmounts = mapOf(
                BoardTransfer.BANK_DEPOSIT to -125L,
                BoardTransfer.BANK_RETURN to 125L,
                BoardTransfer.BANK_LOAN to 100_000L,
                BoardTransfer.BANK_REPAY to -105_000L,
            )
            for ((kind, amount) in validAmounts) {
                outcome(kind, -amount).code shouldBe "invalid_transfer_amount"
                outcome(kind, 0L).code shouldBe "invalid_transfer_amount"
            }
            every { currency.currencyName } returns "tokens"
            for ((kind, amount) in validAmounts) {
                outcome(kind, amount).code shouldBe "provider_currency_unavailable"
            }
            reads shouldBe 0
            calls.size shouldBe 0
            audit.size shouldBe 0
        }
    }
})

private data class ProviderCall(val playerName: String, val signedAmount: Double, val reason: String)
private data class AuditCall(val amount: Double, val metadata: AuditMetadata, val context: EconomyLedgerContext) {
    val flow: EconomyFlow get() = metadata.flow
}
private enum class ProviderFault { REFUSAL, LOST_REPLY }

private fun walletTest(test: WalletTestScope.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        mockkStatic(AuditManager::class) {
            WalletTestScope(paper.addPlayer("NamedBoardPlayer")).use(test)
        }
    }
}

private class WalletTestScope(val player: PlayerMock) : AutoCloseable {
    val mainThread: Thread = Thread.currentThread()
    var operationId: UUID = UUID.randomUUID()
        private set
    val api = mockk<RedisEconomyAPI>()
    val currency = mockk<Currency>()
    val scheduler = TestTaskScheduler()
    val tasks = LifecycleTaskScope(scheduler)
    val calls = mutableListOf<ProviderCall>()
    val audit = mutableListOf<AuditCall>()
    var cached = 100.0
    var readBefore: () -> CompletableFuture<Double> = { CompletableFuture.completedFuture(cached) }
    var readAfter: (Int) -> CompletableFuture<Double> = { CompletableFuture.completedFuture(cached) }
    var reads = 0
    var emitsProviderEvents = false
    var failure: ProviderFault? = null
    private var readsAtRequest = 0
    private val worker = BoundedAsyncExecutor("board-wallet-test", protectJvmShutdown = false)
    private val wallet = RedisBoardWallet(tasks, { api }) { worker.submit(it) }

    init {
        every { api.getCurrencyByName("vault") } returns currency
        every { currency.currencyName } returns "vault"
        every { currency.isEnabled } returns true
        every { currency.transactionTax } returns 0.0
        every { currency.hasAccount(player.uniqueId) } returns true
        every { currency.getBalance(player.uniqueId) } answers { cached }
        every { currency.getAccountRedis(player.uniqueId) } answers {
            Thread.currentThread() shouldNotBe mainThread
            reads++
            if (reads == readsAtRequest + 1) readBefore()
            else readAfter(reads - readsAtRequest - 1)
        }
        every { currency.withdrawPlayer(player.uniqueId, any(), any(), any()) } answers {
            mutate(secondArg(), -thirdArg<Double>(), arg(3))
        }
        every { currency.depositPlayer(player.uniqueId, any(), any(), any()) } answers {
            mutate(secondArg(), thirdArg(), arg(3))
        }
        every { AuditManager.economyOperation(any(), any(), any(), any(), any(), any()) } answers {
            val context = arg<EconomyLedgerContext>(5)
            if (context.balanceEvidence == BalanceEvidence.EXACT_BEFORE_AFTER) Thread.currentThread() shouldNotBe mainThread
            audit += AuditCall(secondArg(), arg(4), context)
        }
    }

    fun request(
        kind: BoardTransfer,
        amountMinor: Long,
        saveOpening: (Double) -> CompletionStage<Boolean> = { CompletableFuture.completedFuture(true) },
        valid: () -> Boolean = { true },
    ): CompletableFuture<TransferEvidence> {
        operationId = UUID.randomUUID()
        readsAtRequest = reads
        return worker.submit { wallet.transfer(player.uniqueId, amountMinor, kind, operationId, valid, saveOpening).toCompletableFuture() }
            .get(5, TimeUnit.SECONDS)
    }

    fun outcome(
        kind: BoardTransfer,
        amountMinor: Long,
        saveOpening: (Double) -> CompletionStage<Boolean> = { CompletableFuture.completedFuture(true) },
        valid: () -> Boolean = { true },
    ): TransferEvidence {
        val result = request(kind, amountMinor, saveOpening, valid)
        scheduler.executeImmediate()
        return result.finish()
    }

    private fun mutate(name: String, amount: Double, reason: String): EconomyResponse {
        Thread.currentThread() shouldBe mainThread
        calls += ProviderCall(name, amount, reason)
        if (failure == ProviderFault.REFUSAL) {
            return EconomyResponse(0.0, cached, EconomyResponse.ResponseType.FAILURE, "refused")
        }
        cached += amount
        if (emitsProviderEvents) emitProviderEvent(amount, reason)
        if (failure == ProviderFault.LOST_REPLY) error("reply lost")
        return EconomyResponse(kotlin.math.abs(amount), cached, EconomyResponse.ResponseType.SUCCESS, null)
    }

    fun emitProviderEvent(amount: Double, reason: String, currencyName: String = "vault") {
        RedisEcoListener().onTransaction(TransactionEvent(
            Transaction(AccountID(player.uniqueId), AccountID(), currencyName, 1L, amount, null, "$reason\nCall:ru.arc.board.money.RedisBoardWallet"),
        ))
    }

    override fun close() {
        tasks.close()
        worker.closeAsync().get(5, TimeUnit.SECONDS)
    }
}

private fun CompletableFuture<TransferEvidence>.finish(): TransferEvidence = get(5, TimeUnit.SECONDS)

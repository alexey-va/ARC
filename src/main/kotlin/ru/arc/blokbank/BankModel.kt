package ru.arc.blokbank

import ru.arc.board.BoardReceipt
import ru.arc.board.money.BoardTransfer
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

internal const val BANK_DAY = 86_400_000L
internal const val BANK_TERM = 7

internal enum class BankPlan(val title: String, val minBps: Int, val maxBps: Int) {
    SAFE("Надёжный", 10, 30),
    TRADE("Предприниматель", 0, 70),
    RISK("Рискованный", -50, 150);

    companion object {
        val AMOUNTS = listOf(100, 500, 1000, 2500, 5000, 10000)
    }
}

internal enum class BankEvent { CALL, CARD, MISTAKE }
internal enum class BankStatus { READY, OPENED, CLOSED, CHECK, CLEARED, BUSY, INSUFFICIENT, STALE, PENDING, UNAVAILABLE, LIMITED }
internal sealed interface BankCommand {
    data object Read : BankCommand
    data class Open(val revision: Long, val plan: BankPlan, val coins: Int) : BankCommand
    data class Close(val revision: Long, val payoutMinor: Long) : BankCommand
    data class Explain(val revision: Long, val answer: Int) : BankCommand
    data class Resolve(val revision: Long) : BankCommand
}

internal data class BankReply(val status: BankStatus, val view: BankView? = null)
internal data class BankView(
    val revision: Long, val deposit: BankDepositView?, val news: String,
    val reputation: Int, val checks: Int, val earnedMinor: Long,
    val history: List<String>, val event: BankEvent?, val checkUntil: Long,
)
internal data class BankDepositView(
    val plan: BankPlan, val coins: Int, val payoutMinor: Long, val days: Int,
    val nextAt: Long, val ratesBps: List<Int>,
)

/** One fictional market bulletin for the whole server per Moscow day. No claim about actual shop turnover. */
internal enum class BankMarket(val headline: String, val safe: Int, val trade: Int, val risk: Int) {
    GLUT("Картофельный кризис. Склады полны, покупателей нет.", 10, 0, -50),
    FOG("Туман в порту. Суда с пряностями встали на рейде.", 12, 5, -30),
    REPAIRS("На мосту ремонт. Обозы идут в объезд.", 16, 20, 0),
    FAIR("На ярмарке раскупили всю выпечку ещё до обеда.", 20, 35, 50),
    BUILD("В городе стройка. Кирпич разбирают прямо с телег.", 24, 50, 100),
    GOLD("Старатели нашли золотую жилу. Кирки подорожали вдвое.", 28, 65, 130),
    HOLIDAY("Директор в отпуске. Банк побил рекорд по прибыли.", 30, 70, 150);

    fun rate(plan: BankPlan): Int = when (plan) {
        BankPlan.SAFE -> safe
        BankPlan.TRADE -> trade
        BankPlan.RISK -> risk
    }

    companion object {
        fun at(time: Long): BankMarket {
            val day = (time + 10_800_000L) / BANK_DAY
            return entries[Random(day xor 0x426c6f6b42616e6bL).nextInt(entries.size)]
        }
    }
}

/** Lock the schedule when accepting the quote. Even a future catalogue change cannot reprice this deposit. */
internal data class BankDeposit(
    val plan: BankPlan, val coins: Int, val openedAt: Long, val rates: List<Int>,
) {
    fun validate() {
        require(coins in BankPlan.AMOUNTS && openedAt in 1..Long.MAX_VALUE - 8 * BANK_DAY)
        require(rates.size == BANK_TERM && rates.all { it in plan.minBps..plan.maxBps })
    }

    fun view(now: Long): BankDepositView {
        val days = ((now - openedAt).coerceAtLeast(0) / BANK_DAY).coerceAtMost(BANK_TERM.toLong()).toInt()
        val matured = rates.take(days)
        // Every denomination is a multiple of 100 coins, so the result is exact in hundredths.
        val payout = coins * 100L + coins / 100L * matured.sum()
        return BankDepositView(plan, coins, payout, days,
            if (days < BANK_TERM) openedAt + (days + 1) * BANK_DAY else 0L, matured)
    }

    companion object {
        fun open(plan: BankPlan, coins: Int, now: Long) = BankDeposit(
            plan, coins, now, (1..BANK_TERM).map { BankMarket.at(now + it * BANK_DAY).rate(plan) },
        )
    }
}

internal data class BankAccount(
    val id: UUID,
    val revision: Long = 0,
    val deposit: BankDeposit? = null,
    val checkUntil: Long = 0,
    val checks: Int = 0,
    val reputation: Int = 0,
    val earnedMinor: Long = 0,
    val history: List<String> = emptyList(),
    val event: BankEvent? = null,
    val lastEventAt: Long = 0,
    val pending: BoardReceipt? = null,
    val lastReceipt: BoardReceipt? = null,
) {
    fun validate() {
        requireNotNull(id)
        require(revision in 1..Long.MAX_VALUE - 4 && checkUntil >= 0 && checks >= 0 && reputation in 0..100)
        require(history.size <= 6 && history.all { it.length <= 110 } && lastEventAt >= 0)
        deposit?.validate()
        require(deposit != null || checkUntil == 0L)
        lastReceipt?.let {
            require(it.confirmed)
            val principal = it.kind == BoardTransfer.BANK_DEPOSIT
            if (principal) require(-it.amountMinor in BankPlan.AMOUNTS.map { amount -> amount * 100L })
            else require(it.amountMinor in 9_650L..1_105_000L)
            it.validate(if (principal) BoardTransfer.BANK_DEPOSIT else BoardTransfer.BANK_RETURN, id, it.amountMinor)
        }
        pending?.let {
            require(!it.confirmed)
            val value = requireNotNull(deposit)
            if (it.kind == BoardTransfer.BANK_DEPOSIT) {
                require(value.openedAt == it.startedAt && checkUntil == 0L)
                it.validate(BoardTransfer.BANK_DEPOSIT, id, -value.coins * 100L)
            } else {
                require(it.startedAt >= value.openedAt)
                it.validate(BoardTransfer.BANK_RETURN, id, value.view(it.startedAt).payoutMinor)
            }
        }
        if (deposit != null && pending?.kind != BoardTransfer.BANK_DEPOSIT) {
            val receipt = requireNotNull(lastReceipt)
            require(receipt.startedAt == deposit.openedAt)
            receipt.validate(BoardTransfer.BANK_DEPOSIT, id, -deposit.coins * 100L)
        }
    }

    fun reply(status: BankStatus, now: Long): BankReply {
        if (pending != null) return BankReply(BankStatus.PENDING)
        return BankReply(status, BankView(revision, deposit?.view(now), BankMarket.at(now).headline,
            reputation, checks, earnedMinor, history, event, checkUntil.takeIf { it > now } ?: 0L))
    }

    /** A single settlement path for the original provider reply and an independently reconciled operation. */
    fun settled(receipt: BoardReceipt?): BankAccount {
        val attempt = checkNotNull(pending)
        val opening = attempt.kind == BoardTransfer.BANK_DEPOSIT
        val base = copy(revision = revision + 1, pending = null)
        if (receipt == null) return if (opening) base.copy(deposit = null) else base
        require(receipt.operation == attempt.operation && receipt.amountMinor == attempt.amountMinor)
        if (!receipt.confirmed) return base.copy(pending = receipt)
        val term = checkNotNull(deposit)
        val summary = if (opening) "Открыт «${term.plan.title}»" else "Возврат по вкладу"
        val entry = "$summary · ${money(kotlin.math.abs(receipt.amountMinor))}"
        val updated = base.copy(history = (listOf(entry) + history).take(6), lastReceipt = receipt)
        if (opening) {
            if (event != null || lastEventAt > 0 && attempt.startedAt - lastEventAt < BANK_DAY) return updated
            val scene = if (lastEventAt == 0L) BankEvent.CALL else BankEvent.entries.random(Random(attempt.operation.leastSignificantBits))
            return updated.copy(event = scene, lastEventAt = attempt.startedAt)
        }
        val gain = attempt.amountMinor - term.coins * 100L
        val earnedTrust = if (attempt.startedAt - term.openedAt >= BANK_DAY) 1 else 0
        return updated.copy(deposit = null, checkUntil = 0L, earnedMinor = Math.addExact(earnedMinor, gain),
            reputation = (reputation + earnedTrust).coerceAtMost(100))
    }
}

private fun money(minor: Long): String {
    val whole = String.format(Locale.US, "%,d", minor / 100).replace(',', ' ')
    val tail = if (minor % 100 == 0L) "" else "," + (minor % 100).toString().padStart(2, '0')
    return "$whole$tail💰"
}

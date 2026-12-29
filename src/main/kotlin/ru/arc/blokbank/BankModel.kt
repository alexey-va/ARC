package ru.arc.blokbank

import ru.arc.board.BoardReceipt
import ru.arc.board.money.BoardTransfer
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

internal const val BANK_DAY = 86_400_000L
internal const val BANK_TERM = 7
internal const val BANK_SLOTS = 6
internal const val BANK_LIMIT = 20_000

/** Daily basis points in BankMarket order. The first three schedules belong to existing deposits only. */
internal enum class BankPlan(val title: String, vararg val rates: Int) {
    SAFE("Надёжный",          10,  12,  16,  20,  24,  28,  30),
    TRADE("Предприниматель",  0,   5,  20,  35,  50,  65,  70),
    RISK("Рискованный",     -50, -30,   0,  50, 100, 130, 150),

    FARM("Фермы",            10,  28,  16,  30,  12,  20,  24),
    FOREST("Лесопилки",      20,  12,  28,  16,  30,  24,  10),
    BUILD("Стройка",         20,   5,  70,   0,  65,  35,  50),
    MARKET("Торговля",       65,  35,   0,  70,  20,   5,  50),
    MINE("Шахты",             0,  50, -30, -50, 100, 150, 130),
    PORT("Морские рейсы",    50, -50, 130, 100,   0, -30, 150);

    val minBps = rates.min()
    val maxBps = rates.max()

    companion object {
        val offers = listOf(FARM, FOREST, BUILD, MARKET, MINE, PORT)
        val AMOUNTS = listOf(100, 500, 1000, 2500, 5000, 10000)
    }
}

internal enum class BankStatus { READY, OPENED, CLOSED, CHECK, CLEARED, BUSY, INSUFFICIENT, STALE, PENDING, UNAVAILABLE, LIMITED }
internal sealed interface BankCommand {
    data object Read : BankCommand
    data class Open(val revision: Long, val plan: BankPlan, val coins: Int) : BankCommand
    data class Close(val revision: Long, val id: UUID, val payoutMinor: Long) : BankCommand
    data class Explain(val revision: Long, val id: UUID, val answer: Int) : BankCommand
}

internal data class BankReply(val status: BankStatus, val view: BankView? = null)
internal data class BankView(
    val revision: Long, val deposits: List<BankDepositView>, val news: String,
    val reputation: Int, val checks: Int, val earnedMinor: Long, val history: List<String>,
) {
    val remainingCoins: Int get() = BANK_LIMIT - deposits.sumOf { it.coins }
    val canOpen: Boolean get() = deposits.size < BANK_SLOTS && remainingCoins >= BankPlan.AMOUNTS.first()
}
internal data class BankDepositView(
    val plan: BankPlan, val coins: Int, val payoutMinor: Long, val days: Int,
    val nextAt: Long, val ratesBps: List<Int>, val id: UUID, val openedAt: Long, val checkUntil: Long,
)

/** One fictional market bulletin for the whole server per Moscow day. */
internal enum class BankMarket(val headline: String) {
    GLUT("Склады полны картошки. Купцы скупают урожай за полцены."),
    FOG("Туман закрыл порт. Пекари скупают муку у местных фермеров."),
    REPAIRS("Мост на ремонте. У строителей большой заказ, а купцы едут в объезд."),
    FAIR("На ярмарке раскупили весь мёд. Даже шахтёры взяли выходной."),
    BUILD("На верфи строят корабли. Лесопилки работают в две смены."),
    GOLD("В шахте нашли золото. Руду везут по суше в обход порта."),
    HOLIDAY("Корабли вернулись с пряностями и серебром. На пристани торги.");

    fun rate(plan: BankPlan): Int = plan.rates[ordinal]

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

    private fun days(now: Long) = ((now.coerceAtLeast(openedAt) - openedAt) / BANK_DAY).coerceAtMost(BANK_TERM.toLong()).toInt()

    // All denominations are multiples of 100, so each daily change is exact in hundredths.
    fun payout(now: Long) = coins * 100L + coins / 100L * rates.take(days(now)).sum()

    fun view(now: Long, id: UUID, checkUntil: Long): BankDepositView {
        val days = days(now)
        return BankDepositView(plan, coins, payout(now), days,
            if (days < BANK_TERM) openedAt + (days + 1) * BANK_DAY else 0L,
            rates.take(days), id, openedAt, if (checkUntil > now) checkUntil else 0L)
    }

    companion object {
        fun open(plan: BankPlan, coins: Int, now: Long) = BankDeposit(
            plan, coins, now, (1..BANK_TERM).map { BankMarket.at(now + it * BANK_DAY).rate(plan) },
        )
    }
}

/** The confirmed debit is the identity even for identical amounts accepted at exactly the same instant. */
internal data class BankPosition(val term: BankDeposit, val receipt: BoardReceipt, val checkUntil: Long = 0) {
    val id: UUID get() = receipt.operation

    fun validate(owner: UUID) {
        term.validate()
        require(receipt.confirmed && receipt.startedAt == term.openedAt && checkUntil >= 0)
        receipt.validate(BoardTransfer.BANK_DEPOSIT, owner, -term.coins * 100L)
    }
}

internal data class BankAccount(
    val id: UUID,
    val revision: Long = 0,
    val positions: List<BankPosition> = emptyList(),
    val checks: Int = 0,
    val reputation: Int = 0,
    val earnedMinor: Long = 0,
    val history: List<String> = emptyList(),
    val pending: BoardReceipt? = null,
    val opening: BankDeposit? = null,
    val withdrawing: UUID? = null,
    val lastReceipt: BoardReceipt? = null,
) {
    fun validate() {
        requireNotNull(id)
        require(revision in 1..Long.MAX_VALUE - 4 && checks >= 0 && reputation in 0..100)
        require(history.size <= 6 && history.all { it.length <= 110 })
        positions.forEach { it.validate(id) }
        require(positions.distinctBy { it.id }.size == positions.size)
        opening?.validate()
        require(positions.size + (if (opening == null) 0 else 1) <= BANK_SLOTS)
        require(positions.sumOf { it.term.coins } + (opening?.coins ?: 0) <= BANK_LIMIT)
        lastReceipt?.let {
            require(it.confirmed)
            if (it.kind == BoardTransfer.BANK_DEPOSIT) {
                require(positions.any { position -> position.receipt == it })
            } else {
                require(it.amountMinor in 9_650L..1_105_000L)
                it.validate(BoardTransfer.BANK_RETURN, id, it.amountMinor)
                require(positions.none { position -> position.id == it.operation })
            }
        }
        require((opening != null) == (pending?.kind == BoardTransfer.BANK_DEPOSIT))
        require((withdrawing != null) == (pending?.kind == BoardTransfer.BANK_RETURN))
        pending?.let {
            require(!it.confirmed && it.operation != lastReceipt?.operation && positions.none { p -> p.id == it.operation })
            if (opening != null) {
                require(opening.openedAt == it.startedAt)
                it.validate(BoardTransfer.BANK_DEPOSIT, id, -opening.coins * 100L)
            } else {
                val position = positions.single { p -> p.id == withdrawing }
                require(it.startedAt >= position.term.openedAt && it.startedAt >= position.checkUntil)
                it.validate(BoardTransfer.BANK_RETURN, id, position.term.payout(it.startedAt))
            }
        }
    }

    fun reply(status: BankStatus, now: Long): BankReply {
        if (pending != null) return BankReply(BankStatus.PENDING)
        return BankReply(status, BankView(revision, positions.map { it.term.view(now, it.id, it.checkUntil) },
            BankMarket.at(now).headline, reputation, checks, earnedMinor, history))
    }

    /** Both the provider and reconciliation settle only the saved operation, never the current selection. */
    fun settled(receipt: BoardReceipt?): BankAccount {
        val attempt = checkNotNull(pending)
        val base = copy(revision = revision + 1, pending = null, opening = null, withdrawing = null)
        if (receipt == null) return base
        require(receipt.operation == attempt.operation && receipt.amountMinor == attempt.amountMinor)
        if (!receipt.confirmed) return copy(revision = base.revision, pending = receipt)
        val term = opening ?: positions.single { it.id == withdrawing }.term
        val summary = if (opening != null) "Открыт вклад" else "Закрыт вклад"
        val entry = "$summary «${term.plan.title}» · ${money(kotlin.math.abs(receipt.amountMinor))}"
        val updated = base.copy(history = (listOf(entry) + history).take(6), lastReceipt = receipt)
        if (opening != null) return updated.copy(positions = positions + BankPosition(opening, receipt))
        val gain = attempt.amountMinor - term.coins * 100L
        val earnedTrust = if (attempt.startedAt - term.openedAt >= BANK_DAY) 1 else 0
        return updated.copy(positions = positions.filterNot { it.id == withdrawing },
            earnedMinor = Math.addExact(earnedMinor, gain), reputation = (reputation + earnedTrust).coerceAtMost(100))
    }
}

private fun money(minor: Long): String {
    val whole = String.format(Locale.US, "%,d", minor / 100).replace(',', ' ')
    val tail = if (minor % 100 == 0L) "" else "," + (minor % 100).toString().padStart(2, '0')
    return "$whole$tail💰"
}

package ru.arc.blokbank

import java.security.SecureRandom
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

internal const val BANK_DAY = 86_400_000L
internal const val BANK_TERM = 7
internal const val BANK_SLOTS = 6
internal const val BANK_MIN = 100
internal const val BANK_LIMIT = 5_000_000
private const val CRYPTO_LIMIT_BPS = 8_000

/** Apply simple interest once to the whole term, rounding a fractional hundredth toward zero. */
internal fun bankPayout(coins: Int, totalBps: Int) = coins * 100L + coins.toLong() * totalBps / 100L

/** Independent private paths. Symmetric steps keep the conditional mean zero even near either stop. */
internal object BankCrypto {
    private val random = SecureRandom()
    private val moves = intArrayOf(-4000, -2000, 0, 2000, 4000)

    fun schedule(draw: () -> Int = { random.nextInt(moves.size) }): List<Int> {
        var total = 0
        return List(BANK_TERM) {
            val room = CRYPTO_LIMIT_BPS - abs(total)
            moves[draw()].coerceIn(-room, room).also { total += it }
        }
    }

    fun validate(rates: List<Int>) {
        var total = 0
        for (rate in rates) {
            require(rate in moves && abs(rate) <= CRYPTO_LIMIT_BPS - abs(total))
            total += rate
        }
    }
}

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
    PORT("Морские рейсы",    50, -50, 130, 100,   0, -30, 150),
    CRYPTO("Крипта",       -4000, 4000);

    val minBps = rates.min()
    val maxBps = rates.max()
    val minTermBps get() = if (this == CRYPTO) -CRYPTO_LIMIT_BPS else minBps * BANK_TERM
    val maxTermBps get() = if (this == CRYPTO) CRYPTO_LIMIT_BPS else maxBps * BANK_TERM

    companion object {
        val sectors = listOf(FARM, FOREST, BUILD, MARKET, MINE, PORT)
        val offers = sectors + CRYPTO
        val AMOUNTS = listOf(BANK_MIN, 1_000, 10_000, 100_000, 500_000, 1_000_000)
        val historicalAmounts = listOf(100, 500, 1000, 2500, 5000, 10000)
    }
}

internal enum class BankStatus {
    READY, OPENED, RESIZED, CLOSED, BORROWED, REPAID, CHECK, CLEARED,
    BUSY, INSUFFICIENT, STALE, PENDING, UNAVAILABLE, LIMITED, INELIGIBLE, OVERDUE, ANSWERED, WRONG_ANSWER, BLOCKED,
}
internal sealed interface BankCommand {
    val revision: Long
    data object Read : BankCommand { override val revision = 0L }
    data class Answer(override val revision: Long, val step: Int, val answer: Int) : BankCommand
    data class Borrow(override val revision: Long, val coins: Int) : BankCommand
    data class Repay(override val revision: Long, val repaymentMinor: Long) : BankCommand
    data class Open(override val revision: Long, val plan: BankPlan, val coins: Int) : BankCommand
    data class Resize(override val revision: Long, val id: UUID, val payoutMinor: Long, val coins: Int) : BankCommand
    data class Close(override val revision: Long, val id: UUID, val payoutMinor: Long) : BankCommand
    data class Explain(override val revision: Long, val id: UUID, val answer: Int) : BankCommand
}

internal data class BankReply(val status: BankStatus, val view: BankView? = null)
internal data class BankView(
    val revision: Long, val deposits: List<BankDepositView>, val news: String,
    val reputation: Int, val checks: Int, val earnedMinor: Long, val history: List<String>,
    val call: BankCall? = null, val blocked: Boolean = false,
    val loan: BankLoan? = null, val loanEligible: Boolean = false, val overdue: Boolean = false,
) {
    val remainingCoins: Int get() = BANK_LIMIT - deposits.sumOf { it.coins }
    val canOpen: Boolean get() = !blocked && !overdue && deposits.size < BANK_SLOTS && remainingCoins >= BANK_MIN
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

    fun rate(plan: BankPlan): Int {
        require(plan != BankPlan.CRYPTO)
        return plan.rates[ordinal]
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
        require(openedAt in 1..Long.MAX_VALUE - 8 * BANK_DAY)
        require(if (plan in BankPlan.offers) coins in BANK_MIN..BANK_LIMIT else coins in BankPlan.historicalAmounts)
        if (plan == BankPlan.CRYPTO) BankCrypto.validate(rates)
        require(rates.size == BANK_TERM && rates.all { it in plan.minBps..plan.maxBps })
    }

    private fun days(now: Long) = ((now.coerceAtLeast(openedAt) - openedAt) / BANK_DAY).coerceAtMost(BANK_TERM.toLong()).toInt()

    fun payout(now: Long) = bankPayout(coins, rates.take(days(now)).sum())

    fun view(now: Long, id: UUID, checkUntil: Long): BankDepositView {
        val days = days(now)
        val applied = rates.take(days)
        val stopped = plan == BankPlan.CRYPTO && abs(applied.sum()) == CRYPTO_LIMIT_BPS
        return BankDepositView(plan, coins, bankPayout(coins, applied.sum()), days,
            if (days < BANK_TERM && !stopped) openedAt + (days + 1) * BANK_DAY else 0L,
            applied, id, openedAt, if (checkUntil > now) checkUntil else 0L)
    }

    companion object {
        fun open(plan: BankPlan, coins: Int, now: Long) = BankDeposit(
            plan, coins, now, if (plan == BankPlan.CRYPTO) BankCrypto.schedule()
            else (1..BANK_TERM).map { BankMarket.at(now + it * BANK_DAY).rate(plan) },
        )
    }
}

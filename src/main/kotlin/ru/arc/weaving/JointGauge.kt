package ru.arc.weaving

import kotlin.math.abs

/** The moving pin and the acceptance window use the same integer marks on the vise. */
internal data class JointGauge(
    val mark: Int,
    val center: Int,
    val tolerance: Int,
    val slipped: Boolean = false,
) {
    val aligned get() = abs(mark - center) <= tolerance

    companion object {
        const val TRAVEL = 40
        const val RETRY_TICKS = 16
        fun sample(elapsed: Int, fitted: Int, total: Int): JointGauge {
            // Alternating jaw pressure keeps the work square. More intricate joints need a finer fit.
            val sweep = TRAVEL - abs(elapsed % (2 * TRAVEL) - TRAVEL)
            val center = if (fitted == total) 15 else 26
            return JointGauge(sweep, center, if (total >= 6) 4 else 6)
        }
    }
}

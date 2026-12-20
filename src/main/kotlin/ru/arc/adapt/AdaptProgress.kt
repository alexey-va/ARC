package ru.arc.adapt

import art.arcane.adapt.api.world.PlayerData
import kotlin.math.ceil

/** Compare the earned budget, not the spendable balance. Refunds and region grants are not rewards. */
internal class AdaptProgress(val data: PlayerData) {
    private var xp = data.masterXp
    private var earned = data.maxPower - data.regionPowerBonus

    fun newPoints(): Int {
        val currentXp = data.masterXp
        if (currentXp == xp) return 0
        val current = data.maxPower - data.regionPowerBonus
        val gained = if (currentXp > xp) current - earned else 0
        earned = current
        xp = currentXp
        return if (gained > 0 && data.availablePower > 0) gained else 0
    }
}

/** Adapt awards points between whole character levels. Region grants are not earned points. */
internal fun xpToNextPower(
    masterXp: Double, earned: Int, perLevel: Double, maxLevel: Int, xpForLevel: (Double) -> Double,
): Long? {
    if (!masterXp.isFinite() || masterXp < 0 || !perLevel.isFinite() || perLevel <= 0 || earned < 0) return null
    val level = (earned + 1.0) / perLevel
    if (level > maxLevel) return null
    val remaining = xpForLevel(level) - masterXp
    return if (remaining.isFinite() && remaining > 0) ceil(remaining).toLong() else null
}

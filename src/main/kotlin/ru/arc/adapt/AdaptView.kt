package ru.arc.adapt

/** The catalogue includes offers for every visible skill. Only a selected skill needs ability descriptions. */
internal data class AdaptView(
    val level: Int,
    val points: Int,
    val skills: List<AdaptSkillView>,
    val maxPower: Int = points,
    val xpToNextPower: Long? = null,
)

internal data class AdaptSkillView(
    val id: String,
    val name: String,
    val description: String,
    val level: Int,
    val xp: Double,
    val nextXp: Double?,
    val abilities: List<AdaptAbilityView>,
) {
    val fullyLearned: Boolean
        get() = abilities.isNotEmpty() && abilities.all { it.level >= it.maxLevel }

    /** Prefer an offer within the point budget, then the lowest required skill level. */
    fun nextAbility(points: Int): AdaptAbilityView? = abilities.asSequence()
        .filter { it.learnableLevel != null }
        .minWithOrNull(compareBy({ it.power > points }, { it.requiredLevel }, { it.power }))
}

internal data class AdaptAbilityView(
    val id: String,
    val name: String,
    val description: String,
    val level: Int,
    val maxLevel: Int,
    val requiredLevel: Int?,
    val blockedReason: String? = null,
    val power: Int = 1,
    val permanent: Boolean = false,
) {
    val learnableLevel: Int?
        get() = requiredLevel?.takeIf { blockedReason == null && level < maxLevel && it >= 0 && power >= 0 }

    fun canLearn(skillLevel: Int, points: Int): Boolean =
        points >= power && learnableLevel?.let { skillLevel >= it } == true
}

/** The provider must revalidate this exact target level, skill threshold, points and permanence before learning. */
internal data class AdaptOffer(
    val skillId: String,
    val abilityId: String,
    val level: Int,
    val requiredLevel: Int,
    val power: Int = 1,
    val permanent: Boolean = false,
)

/**
 * Earliest skill level that could fund this ability alone, including its previous ranks.
 * Adapt 2.2.7 PlayerSkillLine.updateLevel awards 1 per level for 13 levels, then 2, etc.
 * Buying a different ability never pushes this threshold back.
 */
internal fun requiredSkillLevel(totalCost: Int): Int? {
    if (totalCost < 0) return null
    var remaining = totalCost
    var award = 1
    while (remaining > 13 * award) {
        remaining -= 13 * award
        award++
    }
    return 13 * (award - 1) + (remaining + award - 1) / award
}

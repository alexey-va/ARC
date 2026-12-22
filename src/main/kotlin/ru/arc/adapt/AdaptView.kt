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
    val knowledge: Long,
) {
    val fullyLearned: Boolean
        get() = abilities.isNotEmpty() && abilities.all { it.level >= it.maxLevel }

    /** Prefer an offer within the point budget, then the least knowledge required. */
    fun nextAbility(points: Int): AdaptAbilityView? = abilities.asSequence()
        .filter { it.learnableCost != null }
        .minWithOrNull(compareBy({ it.power > points }, { it.cost }, { it.power }))
}

internal data class AdaptAbilityView(
    val id: String,
    val name: String,
    val description: String,
    val level: Int,
    val maxLevel: Int,
    val cost: Int?,
    val blockedReason: String? = null,
    val power: Int = 1,
    val permanent: Boolean = false,
) {
    val learnableCost: Int?
        get() = cost?.takeIf { blockedReason == null && level < maxLevel && it >= 0 && power >= 0 }

    fun canLearn(knowledge: Long, points: Int): Boolean =
        points >= power && learnableCost?.let { knowledge >= it } == true
}

/** The provider must revalidate this exact target level, both costs and permanence before learning. */
internal data class AdaptOffer(
    val skillId: String,
    val abilityId: String,
    val level: Int,
    val cost: Int,
    val power: Int = 1,
    val permanent: Boolean = false,
)

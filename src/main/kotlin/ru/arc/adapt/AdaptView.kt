package ru.arc.adapt

/** Snapshot of one player's loaded profile. Only the requested skill needs its abilities populated. */
internal data class AdaptView(val level: Int, val points: Int, val skills: List<AdaptSkillView>)

internal data class AdaptSkillView(
    val id: String,
    val name: String,
    val description: String,
    val level: Int,
    val xp: Double,
    val nextXp: Double?,
    val abilities: List<AdaptAbilityView>,
    val knowledge: Long,
)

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
)

/** The provider must revalidate this exact target level, both costs and permanence before learning. */
internal data class AdaptOffer(
    val skillId: String,
    val abilityId: String,
    val level: Int,
    val cost: Int,
    val power: Int = 1,
    val permanent: Boolean = false,
)

package ru.arc.weaving

/** One player's mastery. Carry is in hundredths, keyed by stable ItemsAdder id, never by enum order. */
internal data class FurnitureSkill(
    val xp: Int = 0,
    val remainder: Map<String, Int> = emptyMap(),
) {
    init {
        require(xp in 0..thresholds.last())
        require(remainder.all { (id, value) -> id in materials && value in 0..99 })
    }

    val level = thresholds.indexOfLast { it <= xp } + 1
    val nextXp: Int? get() = thresholds.getOrNull(level)
    val bonusPercent: Int get() = if (level == 1) 0 else level * 5

    fun canAssemble(id: String, creative: Boolean) = creative || level >= requiredLevel(id)

    private fun credit(id: String, base: Int) = remainder.getOrDefault(id, 0) + base * bonusPercent

    fun output(id: String, base: Int): Int =
        if (id in materials) base + credit(id, base) / 100 else base

    /** Quote consecutive jobs of this material, including any rate changes when reaching a new level. */
    fun batchesUntilBonus(pattern: LoomPattern): Int {
        require(pattern.recipe.amount > 0)
        var skill = this
        var batches = 1
        while (pattern.quantity(skill) == pattern.recipe.amount) {
            skill = skill.completed(pattern)
            batches++
        }
        return batches
    }

    /** This is a pure quote until the single successful inventory exchange. The new rate starts on the next job. */
    fun completed(pattern: WorkshopPattern): FurnitureSkill {
        val earned = when (pattern) {
            is AssemblyPattern -> 2
            is LoomPattern -> pattern.recipe.amount
        }
        val updated = if (pattern is LoomPattern) {
            val left = credit(pattern.id, earned) % 100
            if (left == 0) remainder - pattern.id else remainder + (pattern.id to left)
        } else remainder
        return FurnitureSkill(minOf(xp + earned, thresholds.last()), updated)
    }

    companion object {
        private val thresholds = intArrayOf(0, 4, 12, 24, 40, 60, 84, 112, 144, 180)
        private val materials = WorkshopProduct.entries.mapTo(mutableSetOf()) { it.id }

        /** Unlock whole sets together, independent of translations, pagination and catalog load order. */
        fun requiredLevel(id: String): Int {
            Cabinet.byId(id)?.let { return it.level }
            val name = id.substringAfter(':')
            return when (id.substringBefore(':')) {
                "royal" -> 10
                "gardenplus" -> when {
                    name.startsWith("banc_") -> 8
                    name.startsWith("dreapleafplante_") -> 7
                    name.startsWith("windowpotside_") -> 6
                    "_big_" in name -> 4
                    name.startsWith("plantesuspendu") -> 3
                    name.startsWith("rosier_") || name.startsWith("lilas_") || name.startsWith("peony_") -> 2
                    else -> 1
                }
                "furnituresplus" -> when {
                    name.startsWith("amethyst_") || name == "amethys_buffet_table" -> 9
                    name.startsWith("iron_sofa_") || name == "radio" -> 8
                    name.startsWith("iron_") -> 7
                    name.startsWith("cyan_") || name.startsWith("gray_") -> if ("_sofa_" in name) 6 else 5
                    name.startsWith("red_") || name.startsWith("white_") -> when {
                        "_sofa_" in name -> 4
                        name.endsWith("_chair") || name.endsWith("lowtable") -> 1
                        name.endsWith("bedside_table") || name.endsWith("diningtable") ||
                            name.endsWith("paint") || name.endsWith("_wooden_lamp") -> 2
                        else -> 3
                    }
                    else -> 1
                }
                else -> 1
            }
        }
    }
}

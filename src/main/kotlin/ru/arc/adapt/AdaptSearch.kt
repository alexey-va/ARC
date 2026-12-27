package ru.arc.adapt

/** Nine abilities fit as six and three, not a full page followed by one lonely button. */
internal fun abilityPageSize(count: Int): Int {
    val pages = (count + 7) / 8
    return if (pages <= 1) 8 else 2 * ((count + 2 * pages - 1) / (2 * pages))
}

/** A search result links to the ability and to its containing page in the skill. */
internal data class AdaptHit(val skill: AdaptSkillView, val index: Int) {
    val ability get() = skill.abilities[index]
    val sourcePage get() = index / abilityPageSize(skill.abilities.size)
}

internal enum class AdaptFilter(val title: String) {
    NAME("Поиск"), READY("Можно изучить"), LEARNED("Изученные")
}

internal data class AdaptSearch(val filter: AdaptFilter, val query: String = "") {
    private val needle = normalize(query)

    fun results(view: AdaptView): List<AdaptHit> = buildList {
        for (skill in view.skills) {
            val skillMatches = filter == AdaptFilter.NAME && needle in normalize(skill.name)
            for ((index, ability) in skill.abilities.withIndex()) {
                val matches = when (filter) {
                    AdaptFilter.NAME -> needle.isNotEmpty() && (skillMatches || needle in normalize(ability.name) ||
                        ability.shortName?.let { needle in normalize(it) } == true)
                    AdaptFilter.READY -> ability.canLearn(skill.level, view.points)
                    AdaptFilter.LEARNED -> ability.level > 0
                }
                if (matches) add(AdaptHit(skill, index))
            }
        }
    }

    private fun normalize(value: String) = value.trim().lowercase().replace('ё', 'е')
}

/** Concise captions for the 100 px cells. Keep full titles in tooltips, detail pages and search. */
internal val AdaptAbilityView.shortName: String?
    get() = when (id) {
        "crafting-stations" -> "Своя мастерская"
        "architect-stonecutter-savant" -> "Свой камнерез"
        "sword-poison-blade" -> "Ядовитый клинок"
        "ranged-pinning-shot" -> "Замедляющий удар"
        "hunter-regen" -> "Заживление"
        "hunter-resistance" -> "Защита охотника"
        "agility-vault" -> "Через забор"
        "enchanting-bookshelf-attunement" -> "Сила полок"
        "nether-wither-resist" -> "От иссушения"
        "nether-strider-bond" -> "Друг лавомерки"
        "kinetics-soft-catch" -> "Мягкая посадка"
        "tragoul-curse-of-frailty" -> "Слабость"
        else -> null
    }

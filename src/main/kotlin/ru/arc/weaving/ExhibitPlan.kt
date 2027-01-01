package ru.arc.weaving

import io.papermc.paper.persistence.PersistentDataContainerView
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

internal class ExhibitPlan(
    val number: Int, val width: Int, val height: Int, val fit: String, val finish: String,
) {
    fun create(): Exhibit = when (number) {
        in 1..4 -> showExhibit(number)
        in 5..8 -> kineticExhibit(number)
        in 9..13 -> householdExhibit(number)
        14, 15, 16, 21 -> domesticExhibit(number)
        17, 18, 23, 24 -> parlourExhibit(number)
        19, 20, 22, 29 -> salonExhibit(number)
        25, 26, 27, 28, 30, 31, 32 -> gothicExhibit(number)
        in 33..36 -> makerExhibit(number)
        in 37..40 -> designerExhibit(number)
        41 -> Watchman(Cabinet.SPEAR_GUARD)
        42 -> Watchman(Cabinet.FOREST_ARCHER)
        43 -> Watchman(Cabinet.NIGHT_WATCH)
        44 -> Watchman(Cabinet.COPPER_WARDEN)
        45 -> Watchman(Cabinet.DESERT_GUARD)
        else -> error("Unknown furniture plan $number")
    }
}

/** A finished piece carries only its visual recipe. It cannot itself mint more copies or store loot. */
internal data class ExhibitProduct private constructor(val blueprint: String, val title: String) {
    fun mark(data: PersistentDataContainer) {
        data.set(patternKey, PersistentDataType.STRING, blueprint)
        data.set(nameKey, PersistentDataType.STRING, title)
    }

    companion object {
        private val patternKey = NamespacedKey("arc", "exhibit_pattern")
        private val nameKey = NamespacedKey("arc", "exhibit_title")
        fun marked(data: PersistentDataContainerView) = data.has(patternKey) || data.has(nameKey)

        fun read(data: PersistentDataContainerView): ExhibitProduct? {
            if (!data.has(patternKey, PersistentDataType.STRING) || !data.has(nameKey, PersistentDataType.STRING)) return null
            return create(data.get(patternKey, PersistentDataType.STRING) ?: return null,
                data.get(nameKey, PersistentDataType.STRING) ?: return null)
        }

        fun create(pattern: String, title: String): ExhibitProduct? {
            if (pattern.length !in 1..1024 || title.length !in 1..48 ||
                title.isBlank() || title.any { it.isISOControl() || it == '§' }
            ) return null
            return ExhibitProduct(pattern, title)
        }
    }
}

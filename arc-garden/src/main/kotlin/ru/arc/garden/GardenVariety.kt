package ru.arc.garden

import java.util.UUID

/** Genetics change the public bloom effect only. The species still defines every growth and loot rule. */
internal enum class GardenSpecies(
    val id: String, val label: String, val seedTitle: String, val hue: String, val rgb: Int,
    val pattern: String, val epithet: String, val noun: String, val height: Double,
) {
    STRAWBERRY("strawberry", "Клубника", "Семена клубники", "алый", 0xFF5361, "звезда", "Алая", "искра", .87),
    BLUEBERRY("blueberry", "Голубика", "Саженец голубики", "лазурный", 0x65BFFF, "венок", "Лазурная", "роса", 1.24),
    CHERRY("cherry", "Вишня", "Саженец вишни", "розовый", 0xFFA8DE, "сердце", "Розовая", "заря", 1.84);

    val seedId get() = "customcrops:${id}_seeds"
    fun stage(number: Int) = "customcrops:${id}_stage_$number"

    companion object {
        fun find(id: String) = entries.firstOrNull { it.id == id }
    }
}

internal data class GardenPollen(val pigment: GardenSpecies, val cultivated: Boolean)

/** A single immutable pedigree travels with the seed and the corresponding CustomCrops state. */
internal data class GardenVariety(
    val species: GardenSpecies,
    val pigment: GardenSpecies,
    val accent: GardenSpecies?,
    val author: UUID,
    val breeder: String,
    val name: String,
) {
    fun pollen() = GardenPollen(pigment, true)
    fun rename(owner: UUID, before: String, proposed: String): GardenVariety? {
        val normalized = proposed.trim().replace(repeatedSpace, " ")
        if (owner != author || before != name || !validName(normalized)) return null
        return copy(name = normalized)
    }

    /** Delimiters cannot occur in any accepted field. Unknown versions fail closed. */
    fun encode() = listOf("1", species.id, pigment.id, accent?.id.orEmpty(), author, breeder, name).joinToString("|")

    companion object {
        private val repeatedSpace = Regex(" +")
        private val allowedName = Regex("[А-Яа-яЁёA-Za-z][А-Яа-яЁёA-Za-z0-9 -]{0,20}[А-Яа-яЁёA-Za-z0-9]")
        private val allowedBreeder = Regex("[a-zA-Z0-9_.-]{1,32}")

        fun validName(value: String) = value.length in 2..22 && allowedName.matches(value)

        fun cross(
            mother: GardenSpecies, variety: GardenVariety?, pollen: GardenPollen, owner: UUID, playerName: String,
        ): GardenVariety {
            val color = pollen.pigment
            val accent = if (variety != null && pollen.cultivated) {
                if (variety.pigment != color) variety.pigment else GardenSpecies.entries.first { it != color }
            } else null
            val name = if (accent == null) "${color.epithet} ${mother.noun}" else "Лунная ${mother.noun}"
            return GardenVariety(mother, color, accent, owner, playerName.takeIf(allowedBreeder::matches) ?: "Gardener", name)
        }

        fun decode(encoded: String?, expected: GardenSpecies): GardenVariety? {
            if (encoded == null || encoded.length !in 48..145) return null
            val fields = encoded.split('|', limit = 8)
            if (fields.size != 7 || fields[0] != "1" || fields[1] != expected.id) return null
            val color = GardenSpecies.find(fields[2]) ?: return null
            val accent = if (fields[3].isEmpty()) null else GardenSpecies.find(fields[3]) ?: return null
            if (accent == color || !allowedBreeder.matches(fields[5]) || !validName(fields[6])) return null
            val author = runCatching { UUID.fromString(fields[4]) }.getOrNull() ?: return null
            if (author.toString() != fields[4]) return null
            return GardenVariety(expected, color, accent, author, fields[5], fields[6])
        }
    }
}

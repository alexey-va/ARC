package ru.arc.weaving

import io.papermc.paper.persistence.PersistentDataContainerView
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

internal fun exhibitKey(key: String) = NamespacedKey("arc", "exhibit_data_$key")

/**
 * A kit can be passed to another player. Carry only the public appearance, saved performance
 * or work in progress belonging to this design. Never copy tile NBT, books, container contents,
 * access codes, guest permissions, ownership, personal messages or inventory slot references.
 */
internal object ExhibitSettings {
    private val fields = mapOf(
        Cabinet.DIORAMA to listOf("model", "model_view"),
        Cabinet.RAILWAY to listOf("railway"),
        Cabinet.OCEANARIUM to listOf("reef"),
        Cabinet.PLANETARIUM to listOf("sky"),
        Cabinet.CONSERVATORY to listOf("flowers"),
        Cabinet.FOSSIL to listOf("skeleton"),
        Cabinet.SKYWHALE to listOf("lanterns"),
        Cabinet.FISHING_PRIZE to listOf("fish_record"),
        Cabinet.PUPPET_STAGE to listOf("performance"),
        Cabinet.DUET to listOf("performance"),
        Cabinet.STAR_COUNCIL to listOf("council"),
        Cabinet.BELFRY to listOf("performance", "tones", "chime"),
        Cabinet.SENTINELS to listOf("house"),
    )

    private fun keys(design: Cabinet): List<String> = when (design.number) {
        in 33..36 -> listOf("maker_work")
        in 37..40 -> listOf("designer")
        in 41..45 -> listOf("gaze")
        else -> fields[design].orEmpty()
    }

    fun copy(design: Cabinet, from: PersistentDataContainerView, to: PersistentDataContainer) {
        for (field in keys(design)) {
            val key = exhibitKey(field)
            if (!from.has(key, PersistentDataType.STRING)) continue
            val stored = from.get(key, PersistentDataType.STRING) ?: continue
            if (stored.length in 1..4096) to.set(key, PersistentDataType.STRING, stored)
        }
    }

    fun resetWarning(design: Cabinet, data: PersistentDataContainerView, keepsKit: Boolean): String? {
        val privateField = when (design) {
            Cabinet.SECRET_PASSAGE -> "spines"
            Cabinet.CHRONICLER -> "chronicle"
            Cabinet.OATHS -> "vows"
            else -> null
        }
        if (privateField != null && data.has(exhibitKey(privateField))) {
            return when (design) {
                Cabinet.SECRET_PASSAGE -> "Код сбросится"
                Cabinet.CHRONICLER -> "Запись сотрётся"
                else -> "Именные ленты исчезнут"
            }
        }
        if (!keepsKit && (ExhibitProduct.marked(data) || keys(design).any { data.has(exhibitKey(it)) })) {
            return "Комплект с работой не выпадет"
        }
        return null
    }
}

package ru.arc.helpcenter

import ru.arc.cosmetics.CosmeticCategory
import ru.arc.cosmetics.CosmeticOption
import ru.arc.cosmetics.WardrobeCollection
import ru.arc.cosmetics.WardrobeSnapshot
import ru.arc.cosmetics.collectionId

/** Only public or player-visible entries contribute. Missing providers do not count as zero progress. */
internal class WardrobeIndex(snapshot: WardrobeSnapshot) {
    private val cosmetics = snapshot.cosmetics
    private val particles = snapshot.particles
    private val knownEffects = particles.presets.map { it.collectionId() }.toSet()
    val missingEffects = if (particles.available) WardrobeCollection.effects.filterKeys { it !in knownEffects } else emptyMap()
    val missingItems = if (cosmetics.available) cosmetics.entries.filterNot { it.owned } else emptyList()

    val rows = buildList {
        if (cosmetics.available) for (category in CosmeticCategory.entries) {
            val options = cosmetics.entries.filter { it.entry.category == category }
            if (options.isNotEmpty()) add(Count(category.caption, options.count(CosmeticOption::owned), options.size))
        }
        if (particles.available && (knownEffects.isNotEmpty() || missingEffects.isNotEmpty()))
            add(Count("Эффекты", knownEffects.size, knownEffects.size + missingEffects.size))
    }
    val unlocked = rows.sumOf { it.owned }
    val total = rows.sumOf { it.total }

    data class Count(val caption: String, val owned: Int, val total: Int)
}

internal val CosmeticCategory.caption: String get() = when (this) {
    CosmeticCategory.HAT -> "Головные уборы"
    CosmeticCategory.BODY -> "На спину"
    CosmeticCategory.BALLOON -> "Спутники"
}

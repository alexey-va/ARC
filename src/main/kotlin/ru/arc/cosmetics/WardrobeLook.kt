package ru.arc.cosmetics

import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackPosition
import ru.arc.backpacks.WardrobeBackpack
import ru.arc.backwings.BackWing

/** Only a recipe travels between servers. Backpack contents, permissions and player items never enter it. */
internal data class WardrobeLook(
    val name: String,
    val cosmetics: Set<String>,
    val particle: String?,
    val design: BackpackDesign?,
    val position: BackpackPosition?,
    val theme: Boolean = false,
) {
    fun encode(): String? {
        if (theme || (design == null) != (position == null) || cosmetics.size > 6 ||
            cosmetics.any { !ID.matches(it) } || particle != null && particle !in WardrobeCollection.effects) return null
        return listOf("1", cosmetics.sorted().joinToString(","), particle.orEmpty(), design?.id.orEmpty(), position?.id.orEmpty())
            .joinToString("|").takeIf { it.length <= MAX_LENGTH }
    }

    /** Changing a theme replaces its starter accessories. A personal slot restores the whole selection. */
    fun target(current: CosmeticsSnapshot): Set<String> {
        if (!theme) return cosmetics
        val replaceStarters = cosmetics.any { it in WardrobeCollection.starterAccessories }
        val withHat = current.entries.any { it.entry.id in cosmetics && it.entry.category == CosmeticCategory.HAT }
        val withWing = cosmetics.any { it in wingIds }
        return current.entries.filter {
            it.equipped && !(replaceStarters && it.entry.id in WardrobeCollection.starterAccessories) &&
                !(withHat && it.entry.category == CosmeticCategory.HAT) && !(withWing && it.entry.id in wingIds)
        }.mapTo(linkedSetOf()) { it.entry.id } + cosmetics
    }

    companion object {
        const val SLOT_COUNT = 3
        private const val MAX_LENGTH = 168 // leaves room for the metadata key in LuckPerms' assignment column
        private val ID = Regex("[A-Za-z0-9_-]{1,100}")
        private val wingIds = BackWing.entries.mapTo(hashSetOf()) { it.cosmeticId }
        fun key(slot: Int): String {
            require(slot in 0 until SLOT_COUNT)
            return "arc-wardrobe-look-${slot + 1}"
        }
        fun decode(value: String?, catalog: CosmeticsSnapshot): WardrobeLook? {
            if (value == null || value.length > MAX_LENGTH) return null
            val parts = value.split('|')
            if (parts.size != 5 || parts.first() != "1") return null
            val ids = if (parts[1].isEmpty()) emptySet() else parts[1].split(',').toSet()
            val effect = parts[2].ifEmpty { null }
            val design = BackpackDesign.entries.firstOrNull { it.id == parts[3] }
            val position = BackpackPosition.entries.firstOrNull { it.id == parts[4] }
            val look = create(ids, effect, design, position, catalog)
            if (look.encode() != value) return null
            // Retire only the two obsolete cosmetics. A stored functional pack and all other slots survive.
            if (ids.none { it in retiredBackpackIds }) return look
            val remaining = ids - retiredBackpackIds
            // A retired-only recipe must not turn into the explicit "remove everything" recipe.
            // Keep the original value replaceable/deletable, but never offer it for application.
            if (remaining.isEmpty() && effect == null && design == null) return look.copy(name = "Старый образ")
            return create(remaining, effect, design, position, catalog)
        }

        fun create(ids: Set<String>, effect: String?, design: BackpackDesign?, position: BackpackPosition?,
                   catalog: CosmeticsSnapshot): WardrobeLook {
            val label = listOfNotNull(
                design?.label ?: catalog.entries.firstOrNull { it.entry.id in ids }?.entry?.name,
                WardrobeCollection.effects[effect],
            ).joinToString(" · ").ifBlank { if (ids.isEmpty()) "Без украшений" else "Мой образ" }
            return WardrobeLook(label, ids, effect, design, position)
        }
    }
}

internal data class WardrobeSnapshot(
    val cosmetics: CosmeticsSnapshot,
    val particles: ParticlePresetsSnapshot,
    val backpack: WardrobeBackpack,
    val slots: List<WardrobeLook?>,
    val themes: List<WardrobeLook>,
    val preferences: WardrobePreferences,
    val backpackObscured: Boolean,
    val canSave: Boolean,
    internal val storageReady: Boolean = true,
    internal val slotValues: List<String?> = slots.map { it?.encode() },
) {
    fun wornLook(): WardrobeLook = WardrobeLook.create(cosmetics.equippedIds() - retiredBackpackIds, particles.outfitPreset(),
        backpack.design, backpack.position.takeIf { backpack.design != null }, cosmetics)

    fun sameSelection(other: WardrobeSnapshot): Boolean =
        cosmetics.equippedIds() == other.cosmetics.equippedIds() && particles.playerId == other.particles.playerId &&
            particles.storedSelection == other.particles.storedSelection && particles.activeIds() == other.particles.activeIds() &&
            particles.legacyId == other.particles.legacyId && particles.available == other.particles.available &&
            backpack == other.backpack
}

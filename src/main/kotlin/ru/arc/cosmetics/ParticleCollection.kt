package ru.arc.cosmetics

private val collectionPresets = mapOf(
    "arc_angel" to "angel",
    "arc_rainbow" to "rainbows",
    "arc_raincloud" to "raincloud",
    "arc_angler" to null,
    "arc_wayfarer" to null,
    "arc_frost" to null,
    "arc_meadow" to null,
    "arc_ember" to null,
    "arc_petals" to null,
)

internal val particleCollectionPresetIds = collectionPresets.keys + collectionPresets.values.filterNotNull()

/** Stable card key. The option's native [ParticlePresetOption.id] is the command argument. */
internal fun ParticlePresetOption.collectionId(): String = canonicalId ?: id

/** Identifies the whole active particle selection when one restorable collection preset matches it. */
internal fun ParticlePresetsSnapshot.outfitPreset(): String? =
    if (activeParticles.isEmpty()) null else presets.mapNotNull { preset ->
        preset.canonicalId?.takeIf { activeParticles == preset.signature() && resolvePreset(it) != null }
    }.singleOrNull()

/** Resolves a saved key using the provider's current player-filtered options and native load rules. */
internal fun ParticlePresetsSnapshot.resolvePreset(id: String): ParticlePresetOption? {
    if (id !in collectionPresets) return null
    return presets.singleOrNull { preset ->
        preset.canonicalId == id && canLoadPreset(preset) &&
            expectedParticlePresetTarget(emptyMap(), preset.particles, presetsReplaceActive, onePerStyle) == preset.signature()
    }
}

internal fun ParticlePresetsSnapshot.canLoadPreset(preset: ParticlePresetOption): Boolean =
    available && preset.id !in shadowedPresetIds && preset.id.isNotBlank() &&
        preset.id.none { it.isWhitespace() || Character.isISOControl(it) }

/** The unfiltered definitions establish equivalence only. Player permissions come from [ParticlePresetsSnapshot.presets]. */
internal fun ParticlePresetsSnapshot.withParticleCollection(
    definitions: Map<String, ParticlePresetOption>,
): ParticlePresetsSnapshot {
    val options = presets.toMutableList()
    for ((canonical, alias) in collectionPresets) {
        val definition = definitions[canonical]?.takeIf { it.id == canonical } ?: continue
        if (alias != null) {
            val alternative = definitions[alias]?.takeIf { it.id == alias } ?: continue
            if (!equivalent(definition, alternative)) continue
        }

        val choices = options.filter { it.id == canonical || it.id == alias }
        if (choices.any { !equivalent(definition, it) }) continue
        val representative = choices.minWithOrNull(compareBy({ !canLoadPreset(it) }, { it.id != canonical })) ?: continue
        options.removeAll(choices.toSet())
        options.add(representative.copy(canonicalId = canonical))
    }
    return copy(presets = options.sortedWith(compareBy<ParticlePresetOption, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id }))
}

private fun ParticlePresetsSnapshot.equivalent(first: ParticlePresetOption, second: ParticlePresetOption): Boolean =
    first.name.isNotBlank() && first.name == second.name && first.particles.isNotEmpty() && first.signature() == second.signature() &&
        (presetsReplaceActive || !onePerStyle ||
            expectedParticlePresetTarget(emptyMap(), first.particles, false, true) ==
            expectedParticlePresetTarget(emptyMap(), second.particles, false, true))

private fun ParticlePresetOption.signature(): Map<ParticlePresetSignature, Int> = particles.groupingBy { it }.eachCount()

package ru.arc.cosmetics

import org.bukkit.entity.Player
import java.util.UUID

internal data class ParticlePresetOption(val id: String, val name: String, val active: Boolean)

internal data class ParticlePresetsSnapshot(
    val available: Boolean,
    val presets: List<ParticlePresetOption> = emptyList(),
    val activeCount: Int = 0,
    val visible: Boolean = false,
    val playerId: UUID? = null,
    val legacyId: String? = null,
    val limit: Int = 1,
    val storedSelection: String? = null,
) {
    // Includes effects temporarily hidden by a lower rank or a revoked grant.
    fun savedIds(): List<String> = storedSelection?.takeUnless { it == "off" }
        ?.split(',', limit = MAX_WARDROBE_EFFECTS + 1) ?: activeIds().toList()
    fun hasDormant(): Boolean = savedIds().size > activeCount
    fun canAdd(): Boolean = legacyId == null && activeCount < limit && savedIds().size < MAX_WARDROBE_EFFECTS &&
        savedIds().all { it in WardrobeCollection.effects } && savedIds().distinct().size == savedIds().size
    fun activeIds(): Set<String> = presets.filter { it.active }.mapTo(linkedSetOf()) { it.id }
}

internal data class ParticlePresetChange(val applied: Boolean, val snapshot: ParticlePresetsSnapshot)

internal fun ParticlePresetsSnapshot.outfitPreset(): String? = presets.singleOrNull { it.active }?.id

internal fun ParticlePresetsSnapshot.resolvePreset(id: String): ParticlePresetOption? =
    if (available && id in WardrobeCollection.effects) presets.singleOrNull { it.id == id } else null

internal const val MAX_WARDROBE_EFFECTS = 5

internal fun particleLimit(player: Player): Int = when {
    player.hasPermission("playerparticles.particles.max.$MAX_WARDROBE_EFFECTS") -> MAX_WARDROBE_EFFECTS
    player.hasPermission("playerparticles.particles.max.3") -> 3
    player.hasPermission("playerparticles.particles.max.2") -> 2
    else -> 1
}

// Rank and individual grants already live in LuckPerms. They do not require a plugin command or API.
private val rankRequirements = mapOf(
    "arc_raincloud" to listOf("effect.cloud", "effect.dripping_water", "style.overhead"),
    "arc_rainbow" to listOf("effect.dust", "effect.entity_effect", "style.orbit", "style.feet"),
    "arc_angel" to listOf("effect.dust", "style.wings", "style.halo"),
    "legacy_dolphin" to listOf("effect.dolphin", "style.arrows"),
    "legacy_dragon_breath" to listOf("effect.dragon_breath", "style.arrows"),
    "legacy_rain" to listOf("effect.cloud", "effect.dripping_water", "style.death", "style.overhead"),
).mapValues { (_, nodes) -> nodes.map { "playerparticles.$it" } }

internal fun permitted(player: Player, id: String, previous: LegacyWardrobeParticles): Boolean {
    val requirements = rankRequirements[id]
    if (id in WardrobeCollection.effects) {
        if (requirements == null) return player.hasPermission("arc.wardrobe.starter")
        if (player.hasPermission("arc.cosmetics.particles.$id")) return true
    } else if (previous.selected[player.uniqueId] != id || requirements == null) return false
    return requirements.all { player.hasPermission(it) }
}

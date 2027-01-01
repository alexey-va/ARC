package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.api.EliteMobDamagedByPlayerEvent
import com.magmaguy.elitemobs.api.EliteMobDeathEvent
import com.magmaguy.elitemobs.api.EliteMobRemoveEvent
import com.magmaguy.elitemobs.api.EliteMobSpawnEvent
import com.magmaguy.elitemobs.api.PlayerDamagedByEliteMobEvent
import com.magmaguy.elitemobs.api.internal.RemovalReason
import com.magmaguy.elitemobs.mobconstructor.EliteEntity
import com.magmaguy.elitemobs.mobconstructor.custombosses.CustomBossEntity
import org.bukkit.NamespacedKey
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin

/** Installed only on Survival. Native scaled combat uses the multiplier as well as actual HP. */
internal class SurvivalEliteCombat(plugin: Plugin) : Listener {
    private val originalHealth = NamespacedKey(plugin, "original_elite_health_multiplier")

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun spawn(event: EliteMobSpawnEvent) = scaleHealth(event.eliteMobEntity)

    // EliteMobs can populate its registry before the addon attaches. Adopt these on first contact.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun attacked(event: EliteMobDamagedByPlayerEvent) {
        val elite = event.eliteMobEntity
        if (!elite.hasCustomData(originalHealth)) scaleHealth(elite)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun attack(event: PlayerDamagedByEliteMobEvent) {
        val elite = event.eliteMobEntity
        if (!elite.isEnemy()) return
        if (!elite.hasCustomData(originalHealth)) scaleHealth(elite)
        event.damage *= DAMAGE_FACTOR
    }

    // Player class minions are custom, non-boss actors with all loot disabled before spawn.
    private fun EliteEntity.isEnemy() = isNaturalEntity || this is CustomBossEntity || isEliteLoot

    private fun scaleHealth(elite: EliteEntity) {
        if (!elite.isEnemy() || elite.livingEntity == null || elite.isDying) return
        val multiplier = elite.healthMultiplier
        val prior = elite.getCustomData(originalHealth) as? Double
        if (prior != null && multiplier == prior * HEALTH_FACTOR) return
        val maximum = elite.maxHealth
        val current = elite.health
        if (!multiplier.isFinite() || multiplier <= 0.0 || !maximum.isFinite() || maximum <= 0.0 ||
            !current.isFinite() || current <= 0.0) return

        elite.addCustomData(originalHealth, multiplier)
        elite.healthMultiplier = multiplier * HEALTH_FACTOR
        if (elite is CustomBossEntity && elite.isNormalizedCombat) elite.setNormalizedMaxHealth()
        else elite.setMaxHealth()
        elite.health = elite.maxHealth * (current / maximum).coerceAtMost(1.0)
    }

    // Native skill and class XP read both authored multipliers at NORMAL priority.
    @EventHandler(priority = EventPriority.LOWEST)
    fun beforeRewards(event: EliteMobDeathEvent) = restoreMultiplier(event.eliteEntity)

    @EventHandler
    fun removed(event: EliteMobRemoveEvent) {
        // A suspended encounter reuses the same boss and its remaining HP on the next spawn.
        if (event.removalReason == RemovalReason.CHUNK_UNLOAD || event.removalReason == RemovalReason.WORLD_UNLOAD) return
        restoreMultiplier(event.eliteMobEntity)
    }

    private fun restoreMultiplier(elite: EliteEntity) {
        val original = elite.getCustomData(originalHealth) as? Double ?: return
        elite.removeCustomData(originalHealth)
        if (elite.healthMultiplier == original * HEALTH_FACTOR) elite.healthMultiplier = original
    }

    private companion object {
        const val HEALTH_FACTOR = 0.8
        const val DAMAGE_FACTOR = 0.8
    }
}

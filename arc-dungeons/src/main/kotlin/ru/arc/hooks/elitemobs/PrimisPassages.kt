package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.api.EliteMobSpawnEvent
import com.magmaguy.elitemobs.mobconstructor.custombosses.RegionalBossEntity
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener

internal object PrimisPassages : Listener {
    private val combatPhases = setOf(
        "primis_ice_mage_p2.yml",
        "primis_crystaline_summoner_p2.yml",
        "primis_mountain_pass_guardian_p2.yml",
    )

    // EliteMobs applies these blocks at NORMAL. Keep entrances open even if the party wipes.
    // Only reuse air at positions the combat phase itself writes. Death-only walls stay intact.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onSpawn(event: EliteMobSpawnEvent) {
        val boss = event.eliteMobEntity as? RegionalBossEntity ?: return
        if (boss.customBossesConfigFields.filename !in combatPhases || boss.spawnLocation?.world?.name != "em_primis") return
        val cleared = boss.onRemoveTransitiveBlocks.orEmpty().associateBy { it.relativeLocation }
        boss.onSpawnTransitiveBlocks = boss.onSpawnTransitiveBlocks.orEmpty().map { block ->
            cleared[block.relativeLocation]?.takeIf { it.isAir } ?: block
        }
    }
}

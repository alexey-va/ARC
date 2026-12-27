package ru.arc.dungeons

import com.magmaguy.elitemobs.api.EliteMobDeathEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.ItemSpawnEvent
import ru.arc.eliteloot.BladeLoot
import ru.arc.eliteloot.EliteLootEffects
import ru.arc.eliteloot.prepareEliteDrop
import ru.arc.logging.ArcLogging

/** Native loot is presented only as it is generated. Existing inventories are never replayed. */
class ElitePickupListener : Listener {
    private val blades = BladeLoot()

    @EventHandler(priority = EventPriority.LOWEST)
    fun beginNativeLoot(event: EliteMobDeathEvent) = blades.begin(event)

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishNativeLoot(event: EliteMobDeathEvent) = blades.finish(event)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun prepareLootSpawn(event: ItemSpawnEvent) {
        if (ArcDungeonsPlugin.instance.emHook == null) return
        try {
            val generated = blades.spawned(event.entity) ?: return
            // Assign the prepared stack even when the processor changes metadata in place.
            event.entity.itemStack = prepareEliteDrop(generated)
        } catch (failure: Exception) {
            ArcLogging.warn("EliteLoot drop preparation failed; native reward retained", failure)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onLootSpawn(event: ItemSpawnEvent) {
        if (ArcDungeonsPlugin.instance.emHook != null) EliteLootEffects.drop(event.entity)
    }
}

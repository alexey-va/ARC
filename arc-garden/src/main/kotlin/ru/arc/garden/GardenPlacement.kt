package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import net.momirealms.customcrops.api.event.CropPlantEvent
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Entity
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.paper.protection.PaperBlockProtection
import java.io.File

/**
 * ItemsAdder 4.0.18 shares one chunk budget between furniture and vehicles.
 * CustomCrops 3.6.59 debits its seed before spawning the display and cannot recover a refused spawn.
 * Check the same live entity marker while the cancellable plant event still owns the original seed.
 */
internal class GardenPlacement(private val itemsAdder: Plugin) : Listener {
    @Volatile var limit = readLimit()
        private set

    private fun readLimit(): Int = YamlConfiguration().apply {
        load(File(itemsAdder.dataFolder, "config.yml"))
    }.getInt("entities.max-furniture-vehicles-per-chunk")

    @EventHandler(priority = EventPriority.MONITOR)
    fun reload(event: ItemsAdderLoadDataEvent) { limit = readLimit() }

    fun blocked(event: CropPlantEvent): String? {
        val location = event.location()
        if (isProtected(location)) return "protected"
        val stage = event.cropConfig().stageWithModelByPoint(event.point())?.stageID()
        if (stage?.startsWith("customcrops:") != true) return null
        if (!CustomStack.isInRegistry(stage)) return "unavailable"
        val maximum = limit
        if (maximum > 0 && atCapacity(location.chunk.entities, maximum)) return "crowded"
        return null
    }

    companion object {
        private val marker = NamespacedKey("itemsadder", "placeable_behaviour_type")
        fun isProtected(location: Location): Boolean {
            val plant = location.block
            return PaperBlockProtection.isProtected(plant) ||
                PaperBlockProtection.isProtected(plant.getRelative(0, -1, 0))
        }

        internal fun atCapacity(entities: Array<out Entity>, maximum: Int): Boolean {
            if (maximum <= 0) return false
            var count = 0
            for (entity in entities) {
                val data = entity.persistentDataContainer
                if (!data.has(marker, PersistentDataType.STRING)) continue
                when (data.get(marker, PersistentDataType.STRING)) {
                    "furniture", "vehicle" -> if (++count >= maximum) return true
                }
            }
            return false
        }
    }
}

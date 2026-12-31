package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Entity
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.io.File

/** ItemsAdder shares one chunk budget between furniture and vehicles. Check before debiting a seed. */
internal class GardenPlacement(private val itemsAdder: Plugin) : Listener {
    @Volatile var limit = readLimit()
        private set

    private fun readLimit(): Int {
        val settings = YamlConfiguration().apply { load(File(itemsAdder.dataFolder, "config.yml")) }
        return settings.getInt("entities.furniture.max_per_chunk", settings.getInt("entities.max-furniture-vehicles-per-chunk"))
    }

    fun refresh() { limit = readLimit() }

    @EventHandler(priority = EventPriority.MONITOR)
    fun reload(event: ItemsAdderLoadDataEvent) = refresh()

    fun blocked(location: Location, stage: String): String? {
        if (!location.block.type.isAir) return "occupied"
        if (!CustomStack.isInRegistry(stage)) return "unavailable"
        if (limit > 0 && atCapacity(location.chunk.entities, limit)) return "crowded"
        return null
    }

    companion object {
        private val marker = NamespacedKey("itemsadder", "placeable_behaviour_type")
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

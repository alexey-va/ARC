package ru.arc.garden

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

internal enum class KitchenWall(val title: String) {
    NONE("Без полки"),
    CUPBOARD("Шкаф с посудой"),
    DRYER("Сушилка"),
    SPICES("Полка специй"),
    HERBS("Полка с зеленью"),
}

/** Optional parts of one piece of furniture. An undecorated 0.4.0 module has neither key. */
internal data class KitchenFittings(val sink: Boolean = false, val wall: KitchenWall = KitchenWall.NONE) {
    fun write(data: PersistentDataContainer) {
        if (sink) data.set(SINK, PersistentDataType.BYTE, 1.toByte()) else data.remove(SINK)
        if (wall != KitchenWall.NONE) data.set(WALL, PersistentDataType.STRING, wall.name) else data.remove(WALL)
    }

    companion object {
        private val SINK = NamespacedKey("arcgarden", "kitchen_sink")
        private val WALL = NamespacedKey("arcgarden", "kitchen_wall")

        fun read(data: PersistentDataContainer, station: BrewStation): KitchenFittings {
            val sink = station == BrewStation.COUNTER && data.has(SINK, PersistentDataType.BYTE) &&
                data.get(SINK, PersistentDataType.BYTE) == 1.toByte()
            val name = if (data.has(WALL, PersistentDataType.STRING)) data.get(WALL, PersistentDataType.STRING) else null
            return KitchenFittings(sink, KitchenWall.entries.firstOrNull { it.name == name } ?: KitchenWall.NONE)
        }
    }
}

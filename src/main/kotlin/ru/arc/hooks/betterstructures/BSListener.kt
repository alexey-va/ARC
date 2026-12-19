package ru.arc.hooks.betterstructures

import com.magmaguy.betterstructures.api.BuildPlaceEvent
import com.magmaguy.betterstructures.api.ChestFillEvent
import com.magmaguy.betterstructures.config.generators.GeneratorConfigFields
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import ru.arc.bschests.PersonalLootModule
import java.util.UUID

class BSListener : Listener {

    private val genCoords = mutableMapOf<UUID, MutableSet<ChunkCoords>>()
    private val r = 7

    private data class ChunkCoords(val x: Int, val z: Int)

    @EventHandler
    fun onChestFill(event: ChestFillEvent) {
        PersonalLootModule.processChestGen(event.container.block)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    @Synchronized
    fun onStructureGen(event: BuildPlaceEvent) {
        if (event.isCancelled) return
        val structureTypes = event.fitAnything.schematicContainer.generatorConfigFields.structureTypes
        if (!structureTypes.contains(GeneratorConfigFields.StructureType.SURFACE)) return
        val location = event.fitAnything.location
        if (location.y() < 64) return
        val worldId = location.world?.uid ?: return

        val coords = ChunkCoords(location.blockX shr 4, location.blockZ shr 4)
        val occupied = genCoords.getOrPut(worldId) { mutableSetOf() }

        for (x in -r..r) {
            for (z in -r..r) {
                if (ChunkCoords(coords.x + x, coords.z + z) in occupied) {
                    event.isCancelled = true
                    return
                }
            }
        }
        occupied.add(coords)
    }

    @Synchronized
    fun diagnostics(): String =
        "BetterStructures radiusChunks=$r worlds=${genCoords.size} occupiedChunks=${genCoords.values.sumOf { it.size }}"
}

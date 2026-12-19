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
    private val defaultRadius = 7
    private val resourceRadius = 4
    private val resourceWorlds = setOf("mining", "survival_nether", "vanilla_nether", "world_the_end")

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
        val world = location.world ?: return
        val radius = if (world.name in resourceWorlds) resourceRadius else defaultRadius

        val coords = ChunkCoords(location.blockX shr 4, location.blockZ shr 4)
        val occupied = genCoords.getOrPut(world.uid) { mutableSetOf() }

        for (x in -radius..radius) {
            for (z in -radius..radius) {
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
        "BetterStructures radiusChunks=$defaultRadius resourceRadiusChunks=$resourceRadius " +
            "resourceWorlds=${resourceWorlds.joinToString(",")} worlds=${genCoords.size} occupiedChunks=${genCoords.values.sumOf { it.size }}"

    internal fun queueDiagnostics(): String? = BetterStructuresQueues.read()
}

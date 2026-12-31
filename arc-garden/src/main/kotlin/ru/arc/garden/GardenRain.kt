package ru.arc.garden

import org.bukkit.Location
import org.bukkit.World
import java.lang.reflect.Method

/** Paper 1.21.11 only exposes a world-wide storm flag. Vanilla knows the actual precipitation,
 * height and rain cover at the crop, including for the custom biomes on Survival. */
internal class GardenRain(private val warn: (String) -> Unit) {
    private class Probe(world: World) {
        private val block = Class.forName("net.minecraft.core.BlockPos")
        private val position = block.getConstructor(Int::class.java, Int::class.java, Int::class.java)
        private val handle: Method = world.javaClass.getMethod("getHandle")
        private val raining = Class.forName("net.minecraft.world.level.Level").getMethod("isRainingAt", block)

        fun at(world: World, at: Location) =
            raining.invoke(handle.invoke(world), position.newInstance(at.blockX, at.blockY, at.blockZ)) == true
    }

    private var probe: Probe? = null
    private var unavailable = false
    fun at(at: Location): Boolean {
        val world = at.world ?: return false
        if (!world.hasStorm() || unavailable) return false
        return try {
            (probe ?: Probe(world).also { probe = it }).at(world, at)
        } catch (failure: ReflectiveOperationException) {
            unavailable = true
            warn("Local precipitation unavailable, automatic rain watering paused (${failure.javaClass.simpleName})")
            false
        }
    }
}

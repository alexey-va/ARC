package art.arcane.iris.platform.generation

import org.bukkit.generator.ChunkGenerator

/** Minimal public contract of the optional Iris 5 generator, on the test classpath only. */
class BukkitChunkGenerator(private val studio: Boolean) : ChunkGenerator() {
    fun isStudio(): Boolean = studio
}

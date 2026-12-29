package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block

/** Only this complete, surveyed foundation in rc_origin_spawn enables the native machines. */
internal object FoundryStand {
    const val WORLD = "rc_origin_spawn"
    const val X = -11
    const val Y = 71
    const val Z = -53

    fun base(x: Int, z: Int): Material? {
        if (x !in X - 2..X || z !in Z - 2..Z + 2 || x != X && z !in Z - 1..Z + 1) return null
        return if (z % 2 == 0) Material.CHISELED_TUFF_BRICKS else Material.WAXED_CHISELED_COPPER
    }

    fun at(block: Block): Boolean = block.world.name == WORLD && when (block.y) {
        Y -> base(block.x, block.z) != null
        Y + 1 -> block.x == X && block.z in Z - 2..Z + 2 && block.z % 2 != 0
        else -> false
    }

    fun present(world: World): Boolean {
        if (world.name != WORLD || !world.isChunkLoaded(X shr 4, Z shr 4)) return false
        for (x in X - 2..X) for (z in Z - 2..Z + 2) {
            val expected = base(x, z) ?: continue
            if (world.getBlockAt(x, Y, z).type != expected) return false
        }
        return true
    }
}

internal data class FoundryReading(val stage: FoundryStage, val progress: Double = 0.0, val ingots: Int = 0)

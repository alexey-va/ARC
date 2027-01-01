package ru.arc.meteor

import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldedit.math.BlockVector3
import com.sk89q.worldguard.WorldGuard
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion
import com.sk89q.worldguard.protection.regions.ProtectedRegion
import com.sk89q.worldguard.protection.regions.RegionQuery
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.LandWorld
import org.bukkit.World
import org.bukkit.plugin.Plugin
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.concurrent.atomic.AtomicBoolean

/** Main thread. Null means the provider cannot attest to the entire footprint. */
internal fun interface MeteorSiteProtection {
    fun unclaimed(world: World, chunksX: IntRange, chunksZ: IntRange): Boolean?
}

// Keep WorldGuard bytecode out of the Lands adapter. Survival can have Lands alone.
internal object MeteorWorldGuardProtection : MeteorSiteProtection {
    override fun unclaimed(world: World, chunksX: IntRange, chunksZ: IntRange): Boolean? {
        val regions = WorldGuard.getInstance().platform.regionContainer.get(BukkitAdapter.adapt(world)) ?: return null
        // WGHook.isUnclaimed checks a single point. A small or underground region can miss every chunk centre.
        val volume = ProtectedCuboidRegion(
            "arc_meteor_query",
            BlockVector3.at(chunksX.first shl 4, world.minHeight, chunksZ.first shl 4),
            BlockVector3.at((chunksX.last shl 4) + 15, world.maxHeight - 1, (chunksZ.last shl 4) + 15),
        )
        return regions.getApplicableRegions(volume, RegionQuery.QueryOption.NONE).regions
            .none { it.id != ProtectedRegion.GLOBAL_REGION }
    }
}

internal fun meteorLandsProtection(owner: Plugin, provider: Plugin): MeteorSiteProtection =
    MeteorSiteLands(LandsIntegration.of(owner), LandsHealth(provider))

internal class MeteorSiteLands(
    private val api: LandsIntegration,
    private val health: Health,
) : MeteorSiteProtection {
    interface Health {
        fun readable(world: LandWorld): Boolean
        fun locked(world: LandWorld, x: Int, z: Int): Boolean
    }

    private val ready = AtomicBoolean()

    init {
        api.onLoad { ready.set(true) }
    }

    override fun unclaimed(world: World, chunksX: IntRange, chunksZ: IntRange): Boolean? {
        if (!ready.get()) return null
        val claims = api.getWorld(world) ?: return null
        if (claims.world !== world || !health.readable(claims)) return null
        for (x in chunksX) for (z in chunksZ) {
            if (health.locked(claims, x, z)) return null
            // LandsHook.isUnclaimed uses getArea at one Y. Use the same chunk index as chunkOwnership.
            if (claims.getLandByUnloadedChunk(x, z) != null) return false
        }
        return true
    }
}

/**
 * Lands' public index can also return null on failed data loads and locked chunks.
 * Same native health contract as ArcRegen/ChunkGuards, resolved once by exact signatures
 * (Lands 9.4.0 and 8.9.6). An unknown binding must not open the arena.
 */
private class LandsHealth(private val provider: Plugin) : MeteorSiteLands.Health {
    private val lookup = MethodHandles.publicLookup()
    private val data = Class.forName("me.angeschossen.lands.Dgduf.RLHXh", false, provider.javaClass.classLoader)
    private val worldType = Class.forName("${data.name}.ztTjN.UhzX.ztTjN", false, provider.javaClass.classLoader)
    private val getData = try {
        lookup.findVirtual(provider.javaClass, "ztTjN", MethodType.methodType(data))
    } catch (_: NoSuchMethodException) {
        lookup.findVirtual(provider.javaClass, "igzHW", MethodType.methodType(data))
    }
    private val failed = lookup.findVirtual(data, "wybtH", MethodType.methodType(Boolean::class.java))
    private val locked = lookup.findVirtual(
        worldType, "HXvGq", MethodType.methodType(Boolean::class.java, Int::class.java, Int::class.java),
    )

    override fun readable(world: LandWorld) =
        worldType.isInstance(world) && failed.invoke(getData.invoke(provider)) == false

    // HXvGq includes the per-world failure flag and the transient lock set.
    override fun locked(world: LandWorld, x: Int, z: Int) = locked.invoke(world, x, z) != false
}

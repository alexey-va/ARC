package ru.arc.hooks.lands

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.lands.offlineLandPlayer
import java.util.UUID
import java.util.concurrent.CompletableFuture

class LandsHook(private val integration: LandsIntegration = LandsIntegration.of(ARC.instance)) {

    fun getSpawnLocation(playerUuid: UUID): CompletableFuture<Location?> =
        integration.offlineLandPlayer(playerUuid)
            .thenApply { it?.editLand?.spawn }
            .exceptionally { null }

    fun canBuild(player: Player, chunk: Chunk): Boolean {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return false
        val landWorld = integration.getWorld(chunk.world) ?: return true
        val location = chunk.getBlock(1, 1, 1).location
        return landWorld.hasRoleFlag(landPlayer, location, Flags.BLOCK_BREAK, Material.STONE, false) &&
            landWorld.hasRoleFlag(landPlayer, location, Flags.BLOCK_PLACE, Material.STONE, false)
    }

    fun isClaimed(location: Location): Boolean {
        val landWorld = integration.getWorld(location.world) ?: return false
        return landWorld.getArea(location.blockX, location.blockY, location.blockZ) != null
    }

    /** Returns null when Lands cannot answer for this world; callers placing rewards must fail closed then. */
    fun isUnclaimed(location: Location): Boolean? {
        val world = location.world ?: return null
        val landWorld = integration.getWorld(world) ?: return null
        return landWorld.getArea(location.blockX, location.blockY, location.blockZ) == null
    }

    fun isLandOwner(player: Player, location: Location): Boolean =
        integration.getArea(location)?.land?.ownerUID == player.uniqueId

    /** Paper-thread lookup for a claim, including when its chunk or the player is offline. */
    internal fun chunkOwnership(playerId: UUID, world: World, chunkX: Int, chunkZ: Int): LandOwnership {
        val landWorld = integration.getWorld(world) ?: return LandOwnership.UNAVAILABLE
        val land = landWorld.getLandByUnloadedChunk(chunkX, chunkZ) ?: return LandOwnership.UNCLAIMED
        return if (land.ownerUID == playerId) LandOwnership.OWNED else LandOwnership.FOREIGN
    }

    // The chunk may have unloaded while checking for an existing bed home.
    fun canSetHome(ownerId: UUID, location: Location): Boolean =
        integration.getUnloadedArea(location)?.isTrusted(ownerId) != false

    /** True only when the exact location is inside claimed land where this player can build. */
    fun isProtectedFor(
        player: Player,
        location: Location,
    ): Boolean {
        val world = location.world ?: return false
        val landWorld = integration.getWorld(world) ?: return false
        if (landWorld.getArea(location.blockX, location.blockY, location.blockZ) == null) return false
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return false
        return landWorld.hasRoleFlag(landPlayer, location, Flags.BLOCK_BREAK, Material.STONE, false) &&
            landWorld.hasRoleFlag(landPlayer, location, Flags.BLOCK_PLACE, Material.STONE, false)
    }
}

internal enum class LandOwnership {
    OWNED,
    UNCLAIMED,
    FOREIGN,
    UNAVAILABLE,
}

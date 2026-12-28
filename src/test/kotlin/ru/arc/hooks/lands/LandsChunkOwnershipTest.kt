package ru.arc.hooks.lands

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.LandWorld
import org.bukkit.World
import java.util.UUID

class LandsChunkOwnershipTest : StringSpec({
    "ownership uses the current claim for an offline UUID without loading the chunk" {
        val playerId = UUID.randomUUID()
        var claimOwner = playerId
        val world = mockk<World>()
        val land = mockk<Land> { every { ownerUID } answers { claimOwner } }
        val landWorld = mockk<LandWorld> {
            every { getLandByUnloadedChunk(-2, 3) } returns land
            every { getLandByUnloadedChunk(-2, 4) } returns null
        }
        val integration = mockk<LandsIntegration> { every { getWorld(world) } returns landWorld }
        val hook = LandsHook(integration)

        hook.chunkOwnership(playerId, world, -2, 3) shouldBe LandOwnership.OWNED
        claimOwner = UUID.randomUUID()
        hook.chunkOwnership(playerId, world, -2, 3) shouldBe LandOwnership.FOREIGN
        hook.chunkOwnership(playerId, world, -2, 4) shouldBe LandOwnership.UNCLAIMED

        verify(exactly = 0) { landWorld.getLandByChunk(any(), any()) }
        verify(exactly = 0) { integration.getLandPlayer(any()) }
    }

    "an unmanaged world cannot become a wilderness result" {
        val world = mockk<World>()
        val integration = mockk<LandsIntegration> { every { getWorld(world) } returns null }

        LandsHook(integration).chunkOwnership(UUID.randomUUID(), world, 0, 0) shouldBe LandOwnership.UNAVAILABLE
    }
})

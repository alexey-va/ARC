package ru.arc.enchanting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.land.LandWorld
import me.angeschossen.lands.api.player.LandPlayer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

class AdvancedLandsProtectionTest : StringSpec({
    "leave other Lands releases and unknown AE versions untouched" {
        val ae = mockk<Plugin>()
        val lands = mockk<Plugin>()
        val owner = mockk<JavaPlugin>()
        every { ae.description.version } returns "9.25.1"
        every { lands.description.version } returns "8.9.6"
        bindAdvancedLandsProtection(owner, ae, null) shouldBe null
        bindAdvancedLandsProtection(owner, ae, lands) shouldBe null
        every { ae.description.version } returns "9.25.2"
        every { lands.description.version } returns "9.4.0"
        bindAdvancedLandsProtection(owner, ae, lands) shouldBe null
    }

    "block effects respect the actual land actor and wilderness without loading other chunks" {
        val world = mockk<World>()
        val target = Location(world, -0.5, 65.0, -16.5)
        val actor = mockk<LandPlayer>()
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        val claims = mockk<LandWorld>()
        val integration = mockk<LandsIntegration>()
        every { player.world } returns world
        every { player.uniqueId } returns id
        every { player.inventory.itemInMainHand.type } returns Material.DIAMOND_PICKAXE
        every { world.isChunkLoaded(-1, -2) } returns false
        advancedEffectCanBreak(integration, player, target) shouldBe false
        advancedEffectCanBreak(integration, player, Location(mockk(), 1.0, 64.0, 2.0)) shouldBe false
        verify(exactly = 0) { integration.getWorld(any<World>()) }

        every { world.isChunkLoaded(-1, -2) } returns true
        every { integration.getWorld(world) } returns null
        advancedEffectCanBreak(integration, player, target) shouldBe true
        every { integration.getWorld(world) } returns claims
        every { integration.getLandPlayer(id) } returns null
        advancedEffectCanBreak(integration, player, target) shouldBe false
        every { integration.getLandPlayer(id) } returns actor
        every { claims.hasRoleFlag(actor, target, Flags.BLOCK_BREAK, Material.DIAMOND_PICKAXE, false) } returnsMany
            listOf(false, true)
        advancedEffectCanBreak(integration, player, target) shouldBe false
        advancedEffectCanBreak(integration, player, target) shouldBe true
    }
})

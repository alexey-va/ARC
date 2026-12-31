package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.ServicePriority
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class GardenAccessTest : FunSpec({
    test("an adjacent bed and its crop are checked independently, including in creative") {
        withAccess { owner, player, at ->
            val neighbour = at.clone().add(1.0, 0.0, 0.0)
            val crop = neighbour.clone().add(0.0, 1.0, 0.0)
            val protection = ArcBlockProtectionService { id, x, y, z ->
                id == player.world.uid && x == 0 && y == 65 && z == -1
            }
            server.servicesManager.register(ArcBlockProtectionService::class.java, protection, owner, ServicePriority.Normal)
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                player.gameMode = mode
                GardenAccess.allowed(player, at) shouldBe true
                GardenAccess.allowed(player, neighbour) shouldBe false
                GardenAccess.allowedBreak(player, neighbour) shouldBe false
                GardenAccess.allowedBreak(player, crop) shouldBe true
            }
            server.servicesManager.unregister(protection)
            GardenAccess.allowed(player, neighbour) shouldBe true
        }
    }

    test("a query never loads a neighbouring chunk or grants access across worlds") {
        withAccess { _, player, at ->
            val outside = at.clone().add(-16.0, 0.0, 0.0)
            player.world.isChunkLoaded(-2, -1) shouldBe false
            GardenAccess.allowed(player, outside) shouldBe false
            player.world.isChunkLoaded(-2, -1) shouldBe false
            val other = addSimpleWorld("Other")
            other.loadChunk(-1, -1)
            GardenAccess.allowedBreak(player, at.clone().apply { world = other }) shouldBe false
            GardenAccess.allowed(player, at) shouldBe true
        }
    }

    test("an absent provider is optional but an installed one with a missing API blocks both actions") {
        withAccess { _, player, at ->
            GardenAccess.allowed(player, at) shouldBe true
            val lands = createSimplePlugin("Lands")
            GardenAccess.allowed(player, at) shouldBe false
            server.pluginManager.disablePlugin(lands)
            GardenAccess.allowedBreak(player, at) shouldBe false
        }
    }

    test("claims use the exact actor, position and action and recover after provider failure") {
        withAccess { owner, player, at ->
            val provider = createSimplePlugin("Regions")
            var broken = false
            val guard = GardenProtection(owner, "Regions", Plugin::class.java.name) {
                GardenClaim { actor, target, breaking ->
                    if (broken) error("unavailable")
                    actor == player && target.blockX == -1 && !breaking
                }
            }
            guard.allowed(player, at, false) shouldBe true
            guard.allowed(player, at, true) shouldBe false
            guard.allowed(player, at.clone().add(1.0, 0.0, 0.0), false) shouldBe false
            guard.allowed(addPlayer("Visitor"), at, false) shouldBe false
            broken = true
            repeat(2) { guard.allowed(player, at, false) shouldBe false }
            broken = false
            guard.allowed(player, at, false) shouldBe true
            server.pluginManager.disablePlugin(provider)
            guard.allowed(player, at, false) shouldBe false
            server.pluginManager.enablePlugin(provider)
            guard.allowed(player, at, false) shouldBe true
        }
    }
})

private fun withAccess(check: MockBukkitTestRuntime.(Plugin, Player, Location) -> Unit) =
    failOnUnsupportedMockBukkitOperation {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.createSimplePlugin("ArcGarden")
            GardenAccess.install(owner)
            val player = paper.addPlayer("Gardener")
            player.world.loadChunk(-1, -1)
            player.world.loadChunk(0, -1)
            paper.check(owner, player, Location(player.world, -0.5, 65.0, -0.5))
        }
    }

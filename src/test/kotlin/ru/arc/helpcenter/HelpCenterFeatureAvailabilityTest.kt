package ru.arc.helpcenter

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.command.CommandExecutor
import org.bukkit.command.PluginCommand
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.ServicePriority
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.ARC
import ru.arc.adapt.AdaptSkills
import ru.arc.contracts.api.ArcContractsService
import ru.arc.paper.testing.MockBukkitTestRuntime

class HelpCenterFeatureAvailabilityTest {
    @Test
    fun `skills require a ready dialog or a standalone legacy provider`() {
        MockBukkitTestRuntime.open().use { paper ->
            val gateway = BukkitHelpCenterGateway()
            val player = paper.addPlayer("Miner")
            mockkObject(AdaptSkills) {
                every { AdaptSkills.isAvailable() } returns false
                every { AdaptSkills.open(player) } returns Unit
                assertFalse(HelpCenterFeature.SKILLS in gateway.features())
                val old = paper.createSimplePlugin("AuraSkills")
                assertTrue(HelpCenterFeature.SKILLS in gateway.features())
                assertFalse(gateway.openSkillsDialog(player))
                paper.createSimplePlugin("Adapt")
                assertFalse(HelpCenterFeature.SKILLS in gateway.features())
                paper.server.pluginManager.disablePlugin(old)
                every { AdaptSkills.isAvailable() } returns true
                assertTrue(HelpCenterFeature.SKILLS in gateway.features())
                assertTrue(gateway.openSkillsDialog(player))
                verify(exactly = 1) { AdaptSkills.open(player) }
            }
        }
    }

    @Test
    fun `orders require a ready contracts service even when the plugin is enabled`() {
        MockBukkitTestRuntime.open().use { paper ->
            val gateway = BukkitHelpCenterGateway()
            val plugin = paper.createSimplePlugin("ArcContracts")
            assertFalse(HelpCenterFeature.CONTRACTS in gateway.features())
            val service = mockk<ArcContractsService>()
            every { service.isAvailable } returns false
            paper.server.servicesManager.register(ArcContractsService::class.java, service, plugin, ServicePriority.Normal)
            assertFalse(HelpCenterFeature.CONTRACTS in gateway.features())
            every { service.isAvailable } returns true
            assertTrue(HelpCenterFeature.CONTRACTS in gateway.features())
        }
    }

    @Test
    fun `settlements require an enabled ArcCivs provider`() {
        MockBukkitTestRuntime.open().use { paper ->
            val gateway = BukkitHelpCenterGateway()
            assertFalse(HelpCenterFeature.CIVS in gateway.features())
            val plugin = paper.createSimplePlugin("ArcCivs")
            assertTrue(HelpCenterFeature.CIVS in gateway.features())
            paper.server.pluginManager.disablePlugin(plugin)
            assertFalse(HelpCenterFeature.CIVS in gateway.features())
        }
    }

    @Test
    fun `garden book requires the enabled local ArcGarden command on survival and respects its permission`() {
        MockBukkitTestRuntime.open().use { paper ->
            val gateway = BukkitHelpCenterGateway()
            val player = paper.addPlayer("Gardener")
            val plugin = paper.createSimplePlugin("ArcGarden")
            val command = PluginCommand::class.java.getDeclaredConstructor(String::class.java, Plugin::class.java)
                .apply { isAccessible = true }.newInstance("garden", plugin)
            val previous = ARC.serverName
            try {
                ARC.serverName = "survival"
                assertFalse(gateway.canOpenGardenBook(player))
                paper.server.commandMap.register("arcgarden", command)
                assertTrue(gateway.canOpenGardenBook(player))
                ARC.serverName = "spawn"
                assertFalse(gateway.canOpenGardenBook(player))
                ARC.serverName = "survival"
                command.permission = "test.garden"
                assertFalse(gateway.canOpenGardenBook(player))
                player.addAttachment(plugin, "test.garden", true)
                assertTrue(gateway.canOpenGardenBook(player))
                paper.server.pluginManager.disablePlugin(plugin)
                assertFalse(gateway.canOpenGardenBook(player))
            } finally {
                ARC.serverName = previous
            }
        }
    }

    @Test
    fun `farming shortcut requires a local shop and access to its section`() {
        MockBukkitTestRuntime.open().use { paper ->
            val gateway = BukkitHelpCenterGateway()
            val player = paper.addPlayer("Gardener")
            val access = player.addAttachment(paper.createSimplePlugin("GardenAccess"))
            val previous = ARC.serverName
            try {
                ARC.serverName = "spawn"
                access.setPermission("economyshopgui.shop", true)
                access.setPermission("economyshopgui.shop.all", true)
                assertFalse(gateway.canOpenFarmingShop(player))
                paper.createSimplePlugin("EconomyShopGUI-Premium")
                assertTrue(gateway.canOpenFarmingShop(player))
                ARC.serverName = "survival"
                access.setPermission("economyshopgui.shop.all", false)
                assertFalse(gateway.canOpenFarmingShop(player))
                access.setPermission("economyshopgui.shop.farming", true)
                assertTrue(gateway.canOpenFarmingShop(player))
                ARC.serverName = "parkour"
                assertFalse(gateway.canOpenFarmingShop(player))
            } finally {
                ARC.serverName = previous
            }
        }
    }

    @Test
    fun `worksite menu is local to spawn and requires its own executor`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ArcFarms")
            val gateway = BukkitHelpCenterGateway()
            val command = PluginCommand::class.java.getDeclaredConstructor(String::class.java, Plugin::class.java)
                .apply { isAccessible = true }.newInstance("arcfarms", plugin)
            paper.server.commandMap.register("arcfarms", command)
            val previous = ARC.serverName
            try {
                ARC.serverName = "spawn"
                assertFalse(HelpCenterFeature.FARMS in gateway.features())
                command.setExecutor(CommandExecutor { _, _, _, _ -> true })
                assertTrue(HelpCenterFeature.FARMS in gateway.features())
                ARC.serverName = "survival"
                assertFalse(HelpCenterFeature.FARMS in gateway.features())
            } finally {
                ARC.serverName = previous
            }
        }
    }

    @Test
    fun `mine lift requires an enabled plugin with its command executor installed`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ArcFarms")
            val gateway = BukkitHelpCenterGateway()
            assertFalse(HelpCenterFeature.MINE_LIFT in gateway.features())
            val command = PluginCommand::class.java.getDeclaredConstructor(String::class.java, Plugin::class.java)
                .apply { isAccessible = true }.newInstance("minelift", plugin)
            paper.server.commandMap.register("arcfarms", command)
            assertFalse(HelpCenterFeature.MINE_LIFT in gateway.features())
            command.setExecutor(CommandExecutor { _, _, _, _ -> true })
            assertTrue(HelpCenterFeature.MINE_LIFT in gateway.features())
            paper.server.pluginManager.disablePlugin(plugin)
            assertFalse(HelpCenterFeature.MINE_LIFT in gateway.features())
        }
    }
}

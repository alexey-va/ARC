package ru.arc.helpcenter

import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.metadata.FixedMetadataValue
import org.bukkit.plugin.ServicePriority
import org.junit.jupiter.api.Test
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime

class PylonCropsTest {
    @Test
    fun `only known crop and seed pairs qualify for the placement workaround`() {
        PylonCrops.supports(Material.WHEAT, Material.WHEAT_SEEDS) shouldBe true
        PylonCrops.supports(Material.CARROTS, Material.CARROT) shouldBe true
        PylonCrops.supports(Material.WHEAT, Material.CARROT) shouldBe false
        PylonCrops.supports(Material.TRIPWIRE, Material.STRING) shouldBe false
        PylonCrops.supports(Material.REDSTONE_WIRE, Material.REDSTONE) shouldBe false
        PylonCrops.supports(Material.STONE, Material.STONE) shouldBe false
    }

    @Test
    fun `scan uses break protections once and never exposes a farm reward trigger`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PylonProbe")
            val player = paper.addPlayer("Researcher")
            val block = paper.addSimpleWorld("crops").getBlockAt(2, 65, 2).apply { type = Material.WHEAT }
            val key = "blockbreakevent-prevent-trigger"
            var protected = true
            var seen = 0
            var onBreak: (BlockBreakEvent) -> Unit = { it.isCancelled = true }
            paper.server.servicesManager.register(ArcBlockProtectionService::class.java,
                ArcBlockProtectionService { _, _, _, _ -> protected }, plugin, ServicePriority.Normal)
            paper.server.pluginManager.registerEvents(object : Listener {
                @EventHandler(priority = EventPriority.HIGHEST)
                fun checkPermission(event: BlockBreakEvent) {
                    seen++
                    event.block.hasMetadata(key) shouldBe true
                    event.isDropItems shouldBe false
                    event.expToDrop shouldBe 0
                    onBreak(event)
                }
            }, plugin)
            fun allowed() = PylonCrops.canRemove(plugin, player, block, Material.WHEAT_SEEDS)
            player.gameMode = GameMode.SURVIVAL
            allowed() shouldBe false
            seen shouldBe 0
            protected = false
            allowed() shouldBe false
            seen shouldBe 1
            block.hasMetadata(key) shouldBe false
            onBreak = { protected = true }
            allowed() shouldBe false
            protected = false
            onBreak = { block.type = Material.STONE }
            allowed() shouldBe false
            block.type = Material.WHEAT
            onBreak = {}
            player.gameMode = GameMode.ADVENTURE
            allowed() shouldBe false
            seen shouldBe 3
            player.gameMode = GameMode.CREATIVE
            allowed() shouldBe true
            block.hasMetadata(key) shouldBe false
            block.setMetadata(key, FixedMetadataValue(plugin, true))
            player.gameMode = GameMode.SURVIVAL
            allowed() shouldBe true
            block.hasMetadata(key) shouldBe true
            seen shouldBe 5
        }
    }
}

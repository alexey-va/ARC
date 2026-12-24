package ru.arc.adapt

import io.kotest.matchers.shouldBe
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.junit.jupiter.api.Test
import ru.arc.dungeons.api.CompassStrip
import ru.arc.paper.testing.MockBukkitTestRuntime

class VisitCompassTest {
    @Test
    fun `automatic visit follows movement only in the destination world and retires without disturbing another compass`() {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.createSimplePlugin("VisitNavigation")
            val player = paper.addPlayer("Visitor")
            val at = Location(player.world, 4.0, 64.0, 4.0)
            val other = paper.addSimpleWorld("outside")
            val activity = BossBar.bossBar(Component.text("Activity").append(CompassStrip.render(0f, emptyList())),
                1f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS)
            var goal: Location? = null
            VisitCompass(owner) { goal }.use {
                paper.performTicks(5)
                player.activeBossBars().count() shouldBe 0
                for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                    player.gameMode = mode
                    player.teleport(at)
                    goal = at.clone().add(0.0, 0.0, 20.0)
                    paper.performTicks(5)
                    val bar = player.activeBossBars().single()
                    bar.name() shouldBe CompassStrip.render(0f, 0.0, "◇", 0x9bd48d, 20)
                    player.teleport(at.clone().add(0.0, 0.0, 5.0).apply { yaw = 90f })
                    paper.performTicks(1)
                    bar.name() shouldBe CompassStrip.render(90f, 0.0, "◇", 0x9bd48d, 15)
                    player.teleport(other.spawnLocation)
                    paper.performTicks(1)
                    player.activeBossBars().count() shouldBe 0
                    player.teleport(at)
                    paper.performTicks(5)
                    player.activeBossBars().count() shouldBe 1
                    player.showBossBar(activity)
                    paper.performTicks(5)
                    player.activeBossBars().single() shouldBe activity
                    player.hideBossBar(activity)
                    paper.performTicks(5)
                    player.activeBossBars().count() shouldBe 1
                    goal = null
                    paper.performTicks(5)
                    player.activeBossBars().count() shouldBe 0
                }
                goal = at.clone().add(0.0, 11.0, 0.0)
                paper.performTicks(5)
                player.activeBossBars().single().name() shouldBe CompassStrip.render(0f, 0.0, "↑", 0x9bd48d, 11)
            }
            player.activeBossBars().count() shouldBe 0
        }
    }
}

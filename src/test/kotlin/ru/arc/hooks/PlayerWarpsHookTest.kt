package ru.arc.hooks

import com.olziedev.playerwarps.api.PlayerWarpsAPI
import com.olziedev.playerwarps.api.events.WarpEvent
import com.olziedev.playerwarps.api.events.warp.PlayerWarpTeleportCostCalcEvent
import com.olziedev.playerwarps.api.player.WPlayer
import com.olziedev.playerwarps.api.warp.Warp
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.Bukkit
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class PlayerWarpsHookTest {
    @Test
    fun `zero even legacy player prices at calculation time without rewriting records or changing server prices`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("WarpTest")
            val console = UUID.randomUUID()
            val api = mockk<PlayerWarpsAPI>()
            val warp = mockk<Warp>()
            val visitor = mockk<WPlayer>()
            mockkStatic(PlayerWarpsAPI::class)
            try {
                every { PlayerWarpsAPI.getInstance() } returns api
                every { api.consoleUUID } returns console
                Bukkit.getPluginManager().registerEvents(PlayerWarpsHook(), plugin)
                fun price(owner: UUID?, before: Double): Double {
                    every { warp.getUUID() } returns owner
                    val event = PlayerWarpTeleportCostCalcEvent(warp, visitor, before)
                    return WarpEvent.callEvent(event, null, true).cost
                }
                price(UUID.randomUUID(), 15_000.0) shouldBe 0.0
                price(UUID.randomUUID(), 0.0) shouldBe 0.0
                price(UUID.randomUUID(), 30_000.0) shouldBe 0.0
                price(console, 250.0) shouldBe 250.0
                price(null, 500.0) shouldBe 500.0
                verify(exactly = 0) { warp.setWarpCost(any()) }
            } finally {
                unmockkStatic(PlayerWarpsAPI::class)
            }
        }
    }
}

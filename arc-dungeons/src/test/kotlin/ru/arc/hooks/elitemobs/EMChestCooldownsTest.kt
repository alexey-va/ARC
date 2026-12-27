package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.config.customtreasurechests.CustomTreasureChestConfigFields
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import java.util.UUID

class EMChestCooldownsTest : FreeSpec({
    "one pass reads each viewer once and timers only for chests with nearby players" {
        val world = mockk<World>()
        val other = mockk<World>()
        fun player(level: World) = mockk<Player> {
            every { uniqueId } returns UUID.randomUUID()
            every { location } returns Location(level, 3.0, 64.0, 4.0)
        }
        val ready = player(world)
        val waiting = player(world)
        val foreign = player(other)
        val viewers = listOf(ready, waiting, foreign).map(::ChestViewer)
        val key = Location(other, 0.0, 64.0, 0.0)
        var reads = 0
        fun timers(): List<String> {
            reads++
            return listOf("${waiting.uniqueId}:1030".uppercase(), "${ready.uniqueId}extra:1030")
        }
        chestReceivers(viewers, key, world, 24.9, ::timers) shouldBe emptyList()
        reads shouldBe 0
        chestReceivers(viewers, key, world, 25.0, ::timers) shouldBe listOf(ready)
        reads shouldBe 1
        chestReceivers(viewers, key, world, 25.0) { null } shouldBe emptyList()
        val center = chestParticleCenter(key, world)
        center.world shouldBe world
        listOf(center.x, center.y, center.z) shouldBe listOf(0.5, 64.5, 0.5)
        key.world shouldBe other
        listOf(key.x, key.y, key.z) shouldBe listOf(0.0, 64.0, 0.0)
        for (viewer in viewers) verify(exactly = 1) { viewer.player.location }
    }

    "native timer snapshots work without the removed getter and follow native replacements" {
        val fields = mockk<CustomTreasureChestConfigFields>()
        val nativeTimers = CustomTreasureChestConfigFields::class.java
            .getDeclaredField("restockTimers").apply { isAccessible = true }
        val player = UUID.randomUUID()
        val timers = arrayListOf("$player:1030", "invalid")
        nativeTimers.set(fields, timers)

        val snapshot = EMChestCooldowns.timers(fields)
        snapshot shouldBe timers
        timers shouldBe listOf("$player:1030", "invalid")

        nativeTimers.set(fields, arrayListOf("$player:1060"))
        EMChestCooldowns.timers(fields) shouldBe listOf("$player:1060")
        snapshot shouldBe listOf("$player:1030", "invalid")
    }

    "an uninitialised native timer list remains absent" {
        val fields = mockk<CustomTreasureChestConfigFields>()
        val nativeTimers = CustomTreasureChestConfigFields::class.java
            .getDeclaredField("restockTimers").apply { isAccessible = true }
        nativeTimers.set(fields, null)

        EMChestCooldowns.timers(fields) shouldBe null
    }
})

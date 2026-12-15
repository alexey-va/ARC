package ru.arc.iteminfo

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.entity.Player

class ItemInfoRuntimeCadenceTest : StringSpec({
    "chest preview viewers update every tick while others retain the five-tick cadence" {
        val player = mockk<Player>()
        every { player.hasPermission("arc.chest-preview") } returns false
        (1L..5L).map { shouldUpdateItemInfo(it, player) } shouldBe
            listOf(true, false, false, false, true)
        verify(exactly = 3) { player.hasPermission("arc.chest-preview") }
        every { player.hasPermission("arc.chest-preview") } returns true
        (6L..10L).map { shouldUpdateItemInfo(it, player) } shouldBe
            listOf(true, true, true, true, true)
        verify(exactly = 7) { player.hasPermission("arc.chest-preview") }
        every { player.hasPermission("arc.chest-preview") } throws IllegalStateException()
        shouldUpdateItemInfo(11L, player) shouldBe false
        shouldUpdateItemInfo(15L, player) shouldBe true
    }
})

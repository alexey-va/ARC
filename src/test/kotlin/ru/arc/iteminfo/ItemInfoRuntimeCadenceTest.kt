package ru.arc.iteminfo

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.entity.Player
import ru.arc.chestpreview.ChestPreviewPreferences
import ru.arc.chestpreview.ChestPreviewSettings
import java.util.UUID

class ItemInfoRuntimeCadenceTest : StringSpec({
    "one arbitration reads each setting once and keeps no user data after failure or a nested update" {
        fun viewer(): Player = mockk { every { uniqueId } returns UUID.randomUUID() }
        val first = viewer()
        val second = viewer()
        val defaults = ChestPreviewSettings(scale = 1.15f)
        var lookups = 0
        var reads = 0
        var mode = "off"
        val preferences = InspectionPreferences(defaults) { id ->
            lookups++
            if (id == second.uniqueId) null else { key ->
                reads++
                when (key) {
                    ItemInfoMode.META_KEY -> mode
                    ChestPreviewPreferences.META_KEY -> "scale=0.75"
                    else -> null
                }
            }
        }
        preferences.during(first) { /* suppressed */ }
        lookups shouldBe 0
        preferences.during(first) {
            repeat(2) {
                preferences.item(first).mode shouldBe ItemInfoMode.OFF
                preferences.chest(first).scale shouldBe 0.75f
            }
            lookups shouldBe 1
            reads shouldBe 4
            mode = "bossbar"
            preferences.during(second) {
                preferences.item(second) shouldBe ItemInfoPreferences.DEFAULT
                (preferences.chest(second) === defaults) shouldBe true
                preferences.item(first).mode shouldBe ItemInfoMode.BOSSBAR
            }
            preferences.item(first).mode shouldBe ItemInfoMode.OFF
        }
        lookups shouldBe 3
        runCatching {
            preferences.during(first) {
                preferences.item(first).mode shouldBe ItemInfoMode.BOSSBAR
                error("failed arbitration")
            }
        }.exceptionOrNull()?.message shouldBe "failed arbitration"
        mode = "hologram"
        preferences.item(first).mode shouldBe ItemInfoMode.HOLOGRAM
        lookups shouldBe 5
    }

    "absent or default chest overrides reuse the current settings object" {
        val settings = ChestPreviewSettings(enabled = false, scale = 1.25f)
        listOf(null, " Default ", "scale=500", "x".repeat(513)).forEach { raw ->
            (ChestPreviewPreferences.settingsFor(settings) { raw } === settings) shouldBe true
        }
        ChestPreviewPreferences.settingsFor(settings) { "enabled=true" } shouldBe settings.copy(enabled = true)
    }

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

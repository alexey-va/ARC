package ru.arc.adapt

import art.arcane.adapt.api.world.PlayerData
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class AdaptProgressTest : StringSpec({
    "show the next point between whole character levels using the configured XP curve" {
        fun remaining(xp: Double, earned: Int) = xpToNextPower(xp, earned, 0.65, 1000) { 1200 * it + 100 * it * it }
        remaining(1.0, 0) shouldBe 2082L
        remaining(2045.0, 0) shouldBe 38L
        remaining(2082.0, 0) shouldBe 1L
        remaining(2083.0, 1) shouldBe 2557L
        remaining(63999.0, 12) shouldBe 1L
        remaining(101200000.0, 650) shouldBe null
        remaining(Double.NaN, 0) shouldBe null
        xpToNextPower(1.0, 0, 0.0, 1000) { error("Disabled") } shouldBe null
        xpToNextPower(1.0, 0, 1.0, 1000) { Double.NaN } shouldBe null
    }

    "award a point when character XP crosses the actual threshold, even within level one" {
        val profile = ProgressFixture()
        profile.reward(2045.0, 0) shouldBe 0
        profile.reward(2089.0, 1) shouldBe 1
        profile.progress.newPoints() shouldBe 0
        profile.reward(14000.0, 4) shouldBe 3
        profile.progress.newPoints() shouldBe 0
    }

    "a loaded profile, reconnection, region bonuses, spending and refunds are silent" {
        val profile = ProgressFixture()
        profile.reward(2089.0, 1) shouldBe 1
        AdaptProgress(profile.data).newPoints() shouldBe 0
        profile.regional = 2
        profile.progress.newPoints() shouldBe 0
        profile.reward(2578.0, 1) shouldBe 0
        profile.regional = 0
        profile.spent = 1
        profile.progress.newPoints() shouldBe 0
        profile.spent = 0
        profile.progress.newPoints() shouldBe 0
        profile.reward(4700.0, 2) shouldBe 1
    }

    "avoid an obsolete invitation if a player already spent the point and ignore a reset" {
        val profile = ProgressFixture()
        profile.spent = 1
        profile.reward(2089.0, 1) shouldBe 0
        profile.spent = 0
        profile.reward(1.0, 0) shouldBe 0
        profile.reward(2089.0, 1) shouldBe 1
    }

    "an upgrade marker requires a skill level, free points and an unlocked next level" {
        val ability = AdaptAbilityView("moon", "Лунный прыжок", "", 0, 5, 8)
        ability.canLearn(8, 1) shouldBe true
        ability.canLearn(7, 1) shouldBe false
        ability.canLearn(8, 0) shouldBe false
        listOf(ability.copy(blockedReason = "Требуется щит"), ability.copy(level = 5),
            ability.copy(requiredLevel = null), ability.copy(requiredLevel = -1), ability.copy(power = -1))
            .forEach { it.canLearn(8, 1) shouldBe false }
    }
})

private class ProgressFixture {
    private var xp = 1.0
    private var earned = 0
    var spent = 0
    var regional = 0
    val data = mockk<PlayerData> {
        every { getMasterXp() } answers { xp }
        every { getMaxPower() } answers { earned + regional }
        every { getRegionPowerBonus() } answers { regional }
        every { getAvailablePower() } answers { earned + regional - spent }
    }
    val progress = AdaptProgress(data)

    fun reward(experience: Double, points: Int): Int {
        xp = experience
        earned = points
        return progress.newPoints()
    }
}

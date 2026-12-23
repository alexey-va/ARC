package ru.arc.adapt

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.command.Command
import org.bukkit.entity.Player

class AdaptIntegrationTest : StringSpec({
    val ability = AdaptAbilityView("axe-chop", "Рубка", "", 0, 5, 6, power = 1)
    val quote = AdaptOffer("axes", "axe-chop", 1, requiredLevel = 6, power = 1)

    "each threshold is the first level that funded one path in Adapt 2.2.7" {
        requiredSkillLevel(-1) shouldBe null
        requiredSkillLevel(0) shouldBe 0
        requiredSkillLevel(5) shouldBe 5
        requiredSkillLevel(104) shouldBe 46
        requiredSkillLevel(227) shouldBe 71
        var accumulated = 0
        for (level in 1..1000) {
            requiredSkillLevel(accumulated + 1) shouldBe level
            accumulated += 1 + (level - 1) / 13
            requiredSkillLevel(accumulated) shouldBe level
        }
    }

    "catalogue finds the nearest valid upgrade and agrees with the purchase check" {
        val pickup = ability.copy(id = "axe-drop-to-inventory", name = "Автосбор", maxLevel = 1, requiredLevel = 5)
        val unavailable = listOf(
            ability.copy(requiredLevel = 1, blockedReason = "Требуется щит"), ability.copy(requiredLevel = null),
            ability.copy(requiredLevel = -1), ability.copy(power = -1), ability.copy(level = 5, requiredLevel = 1),
        )
        val axes = AdaptSkillView("axes", "Топоры", "", 1, 0.0, 1500.0,
            unavailable + ability.copy(power = 2, requiredLevel = 2) + ability + pickup)
        axes.nextAbility(1) shouldBe pickup
        axes.nextAbility(2)?.requiredLevel shouldBe 2
        axes.copy(abilities = unavailable).nextAbility(1) shouldBe null
        val offer = AdaptOffer(axes.id, pickup.id, 1, requiredLevel = 5)
        for (points in 0..1) for (skillLevel in 1..6) {
            val ready = axes.nextAbility(points)?.canLearn(skillLevel, points) == true
            ready shouldBe (validateOffer(offer, pickup, skillLevel, points) == null)
        }
    }

    "only an unchanged quote can consume the last available point at the required level" {
        validateOffer(quote, ability, 6, 1) shouldBe null
        validateOffer(quote, ability, 5, 1) shouldBe "Нужен уровень навыка 6."
        validateOffer(quote, ability, 6, 0) shouldBe "Не хватает очков навыков. Повышайте уровни любых навыков."
        validateOffer(quote, ability.copy(blockedReason = "Требуется щит"), 6, 1) shouldBe "Требуется щит"
    }

    "a repeated click or a change in the catalog cannot buy a different upgrade" {
        listOf(
            ability.copy(level = 1), ability.copy(maxLevel = 0), ability.copy(id = "axe-cleave"),
            ability.copy(requiredLevel = 7), ability.copy(requiredLevel = 5), ability.copy(power = 2),
            ability.copy(permanent = true), ability.copy(requiredLevel = null),
        ).forEach { changed -> validateOffer(quote, changed, 99, 10).shouldNotBeNull() }
        validateOffer(quote.copy(requiredLevel = -1), ability.copy(requiredLevel = -1), 99, 1).shouldNotBeNull()
        validateOffer(quote.copy(power = 0), ability.copy(power = 0), 99, 0).shouldNotBeNull()
        validateOffer(quote.copy(power = -1), ability.copy(power = -1), 99, 1).shouldNotBeNull()
    }

    "sidebar shows the same fraction of the current level as the skill dialog" {
        adaptProgressPercent(7.5, 15.0) shouldBe 50
        adaptProgressPercent(3.0, 4.5) shouldBe 66
        adaptProgressPercent(-1.0, 10.0) shouldBe 0
        adaptProgressPercent(12.0, 10.0) shouldBe 100
        adaptProgressPercent(1.0, 0.0) shouldBe 0
        adaptProgressPercent(Double.NaN, 1.0) shouldBe 0
    }

    "a player cannot direct the menu at another player or use admin diagnostics" {
        val sender = mockk<Player>(relaxed = true)
        val command = mockk<Command>()
        listOf(arrayOf("Other"), arrayOf("debug"), arrayOf("xp", "add", "Other")).forEach { args ->
            AdaptSkills.onCommand(sender, command, "skills", args) shouldBe true
        }
        verify(exactly = 3) { sender.sendMessage("Чтобы открыть свои навыки, введите /skills.") }
        verify(exactly = 0) { sender.performCommand(any()) }
    }
})

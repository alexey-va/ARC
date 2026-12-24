package ru.arc.adapt

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogDecoration
import kotlin.math.sqrt

class AdaptDailyQuestTest : StringSpec({
    "only a free or fully cooled down profile can take another route" {
        val now = 1_798_100_000_000L
        trainingAvailable(0, now) shouldBe true
        trainingAvailable(now, now) shouldBe false
        trainingAvailable(now, now + TRAINING_DAY - 1) shouldBe false
        trainingAvailable(now, now + TRAINING_DAY) shouldBe true
        activeTraining(now) shouldBe null
        for (route in Training.entries) {
            val accepted = -route.code.toLong()
            trainingAvailable(accepted, now + TRAINING_DAY) shouldBe false
            activeTraining(accepted) shouldBe route
            route.reached(43.65, 71.0, -29.5) shouldBe false
            route.reached(route.x + 6.0, route.y.toDouble(), route.z.toDouble()) shouldBe true
            route.reached(route.x.toDouble(), route.y + 6.0, route.z.toDouble()) shouldBe false
        }
    }

    "the nonlinear master curve advances exactly one permanent point and stops at cap" {
        val curve = { l: Double -> l * l * 100.0 }
        val inverse = { xp: Double -> sqrt(xp / 100.0) }
        for (earned in 0 until 650) {
            val xp = curve((earned + 0.9) / 0.65)
            val delta = requireNotNull(trainingXp(xp, earned, 0.65, 1000, curve, inverse))
            (inverse(xp + delta) * 0.65).toInt() shouldBe earned + 1
        }
        trainingXp(curve(1000.0), 650, 0.65, 1000, curve, inverse) shouldBe null
        trainingXp(1.0, 0, 0.65, 1000, curve) { 4.0 } shouldBe null
    }

    "skills remain accessible without accepting and all destinations have an explicit action" {
        for (theme in listOf(null, DialogDecoration.library())) for (route in Training.entries) {
            var accepted = 0
            var opened = 0
            val screen = AdaptDialogLayout(theme).training(route, { opened++ }) { accepted++ }
            screen.buttons.map { PlainTextComponentSerializer.plainText().serialize(it.label) } shouldBe
                listOf("Взять задание", "Навыки ›")
            screen.buttons.last().onClick.handle(mockk())
            opened shouldBe 1
            accepted shouldBe 0
            screen.buttons.first().onClick.handle(mockk())
            accepted shouldBe 1
        }
    }
})

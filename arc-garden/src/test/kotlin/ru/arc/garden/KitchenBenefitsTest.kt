package ru.arc.garden

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class KitchenBenefitsTest : FunSpec({
    test("only a perfect run earns the top grade and the best crop adds its bonus once per dish") {
        val minutesByMarks = mapOf(
            1 to listOf(8, 15, 25),
            2 to listOf(10, 17, 17, 17, 27),
            3 to listOf(12, 19, 19, 19, 19, 19, 29),
        )
        for (recipe in KitchenRecipe.entries) {
            val minutes = minutesByMarks.getValue(recipe.stages.size)
            for ((marks, base) in minutes.withIndex()) {
                val grade = when (marks) {
                    0 -> "Домашнее"
                    minutes.lastIndex -> "Мастерское"
                    else -> "Отличное"
                }
                for ((quality, bonus) in listOf(0, 2, 4).withIndex()) {
                    val meal = recipe.benefits(marks, quality)
                    meal.grade shouldBe grade
                    meal.minutes shouldBe base + bonus
                    meal.effects shouldBe recipe.benefits(0).effects
                }
            }
        }
    }

    test("every effect has beginner meals and only three-station dishes offer distinct pairs") {
        val pairs = mutableSetOf<Set<KitchenEffect>>()
        val recipes = KitchenRecipe.entries
        for (recipe in recipes) {
            val effects = recipe.benefits(0).effects
            if (recipe.stages.size == 3) {
                effects.size shouldBe 2
                effects.toSet().size shouldBe 2
                pairs.add(effects.toSet()) shouldBe true
            } else {
                effects.size shouldBe 1
            }
        }
        for (effect in KitchenEffect.entries) {
            val meals = recipes.filter { it.benefits(0).effects.first() == effect }
            meals.size shouldBe 10
            meals.count { it.stages.size == 1 } shouldBe 5
            pairs.count { effect in it } shouldBe 3
        }
    }

    test("the two pies support travel on land and underwater") {
        KitchenRecipe.APPLE_PIE.benefits(6, KitchenRecipe.APPLE_PIE.maxQuality) shouldBe KitchenBenefits(
            29, listOf(KitchenEffect.SPEED, KitchenEffect.JUMP_BOOST), "Мастерское",
        )
        KitchenRecipe.PIKE_PIE.benefits(6, KitchenRecipe.PIKE_PIE.maxQuality) shouldBe KitchenBenefits(
            33, listOf(KitchenEffect.WATER_BREATHING, KitchenEffect.NIGHT_VISION), "Мастерское",
        )
    }

    test("a plain apple cannot provide a star and does not mask another starred crop") {
        val plain = setOf(KitchenRecipe.HONEY_APPLE, KitchenRecipe.APPLE_PIE, KitchenRecipe.LAYERED_PERCH)
        for (recipe in KitchenRecipe.entries) {
            recipe.maxQuality shouldBe if (recipe in plain) 0 else 2
        }
    }

    test("invalid marks and harvest grades cannot produce bonus time") {
        for (recipe in KitchenRecipe.entries) {
            shouldThrow<IllegalArgumentException> { recipe.benefits(-1) }
            shouldThrow<IllegalArgumentException> { recipe.benefits(recipe.stages.size * 2 + 1) }
            shouldThrow<IllegalArgumentException> { recipe.benefits(0, -1) }
            shouldThrow<IllegalArgumentException> { recipe.benefits(0, 3) }
        }
    }
})

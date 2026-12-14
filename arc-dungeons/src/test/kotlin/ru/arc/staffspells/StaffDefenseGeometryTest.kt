package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe

class StaffDefenseGeometryTest : FreeSpec({
    "a guard keeps its original panels through contact and every break phase fits one scene" {
        StaffSpell.available.forEach { spell ->
            val original = staffDefenseParts(spell, 8, 32, false).map { it.identity }
            for (age in 0..13) {
                val guard = staffDefenseParts(spell, 8 + age, 32, false, .5, age)
                guard.take(original.size).map { it.identity } shouldBe original
                val ward = staffDefenseParts(spell, 388 + age, 400, true, 0.0, age, age)
                if (age >= STAFF_WARD_BREAK_TICKS) ward.isEmpty() shouldBe true
                for (scene in listOf(guard, ward)) {
                    (scene.size <= StaffSpellDisplayEffects.MAX_PARTS) shouldBe true
                    scene.mapNotNull { it.identity }.distinct().size shouldBe scene.size
                    scene.all { it.center.isFinite && it.rotation.isFinite && it.scale.isFinite &&
                        minOf(it.scale.x, it.scale.y, it.scale.z) > 0f } shouldBe true
                }
            }
        }
    }

    "the last icicle panel becomes a six arm star at the feet only on depletion" {
        fun frame(age: Int, depleted: Boolean) = staffDefenseParts(StaffSpell.ICICLE, 388 + age, 400, true,
            if (depleted) 0.0 else .5, age, age.takeIf { depleted })
        frame(8, false).none { it.identity?.contains("-star-") == true } shouldBe true
        frame(4, true).none { it.identity?.contains("-star-") == true } shouldBe true
        val star = frame(8, true).filter { it.identity?.contains("-star-") == true }
        star.size shouldBe 6
        star.all { it.center.y in 0.01f..0.15f && it.center.length() < 1f } shouldBe true
    }
})

package ru.arc.garden

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlin.random.Random

class GardenRulesTest : StringSpec({
    "every crop resolves its seed, intermediate models, first and last harvest amounts" {
        fun check(ids: String, models: String, amounts: IntRange) {
            for (id in ids.split(' ')) {
                val seed = if (id == "apple") "APPLE" else "customcrops:${id}_seeds"
                val crop = GardenRules.bySeed.getValue(seed)
                crop.id shouldBe id
                crop.max shouldBe models.lastIndex
                for ((point, stage) in models.withIndex()) {
                    crop.model(point) shouldBe "customcrops:${id}_stage_$stage"
                    crop.mature(point) shouldBe (point == crop.max)
                }
                crop.valid(-1) shouldBe false
                crop.valid(crop.max + 1) shouldBe false
                crop.valid(99) shouldBe (id == "tomato")
                GardenRules.drops(planted(id, crop.max - 1), false, Rolls()) shouldBe emptyList()
                for (high in listOf(false, true)) {
                    val count = if (high) amounts.last else amounts.first
                    val expected = if (id == "apple") listOf(GardenDrop("APPLE", count))
                    else listOf(GardenDrop(seed)) + List(count) { GardenDrop("customcrops:$id") }
                    GardenRules.drops(planted(id), false, Rolls(.0, .0, .0, high = high)) shouldBe expected
                }
            }
        }
        GardenRules.crops.size shouldBe 15
        GardenRules.bySeed.size shouldBe 15
        check("cabbage chinese_cabbage corn pineapple", "1234", 1..1)
        check("eggplant garlic hop", "1234", 1..2)
        check("pepper", "123445", 1..2)
        check("tomato", "122334", 1..2)
        check("strawberry", "122334", 1..1)
        check("cherry blueberry", "112223334", 1..1)
        check("apple grape pitaya", "122344556", 2..3)
    }

    "only the three breeding crops regrow at their own second stage without a spare seed" {
        val repeat = mapOf("strawberry" to 1, "blueberry" to 2, "cherry" to 2)
        for ((id, crop) in GardenRules.crops) {
            crop.repeat shouldBe repeat[id]
            val expected = if (id in repeat) listOf(GardenDrop("customcrops:$id")) else emptyList()
            GardenRules.drops(planted(id), true, Rolls(.0)) shouldBe expected
        }
        GardenRules.drops(GardenBed(), false, Rolls()) shouldBe emptyList()
    }

    "fertilizer ids, icons, lifetimes and restrictions cover every grade" {
        GardenRules.fertilizers.size shouldBe 15
        var glyph = 0xB006
        for (family in listOf("quality", "soil_retain", "speed_grow", "yield_increase", "variation")) {
            for (grade in 1..3) {
                val id = "${family}_$grade"
                val fertilizer = GardenRules.byFertilizerItem.getValue("customcrops:$id")
                fertilizer shouldBe GardenRules.fertilizers.getValue(id)
                fertilizer.icon.single().code shouldBe glyph++
                fertilizer.times shouldBe if (family == "quality" || family == "soil_retain") 28 else 14
                fertilizer.beforePlant shouldBe (family != "soil_retain" && family != "variation")
            }
        }
    }

    "rain replaces evaporation, and empty beds still consume fertilizer time at both water limits" {
        val bed = GardenBed(0, "quality_1", 7)
        GardenRules.tickPot(bed, raining = false)
        bed shouldBe GardenBed(0, "quality_1", 6)
        repeat(5) { GardenRules.tickPot(bed, raining = true) }
        bed shouldBe GardenBed(5, "quality_1", 1)
        GardenRules.tickPot(bed, raining = true)
        bed shouldBe GardenBed(5)
        GardenRules.tickPot(bed, raining = false)
        bed shouldBe GardenBed(4)
    }

    "all soil-retention grades prevent evaporation through their last active tick" {
        for (grade in 1..3) {
            val bed = GardenBed(1, "soil_retain_$grade", 28)
            repeat(28) { GardenRules.tickPot(bed, raining = false) }
            bed shouldBe GardenBed(1)
            GardenRules.tickPot(bed, raining = false)
            bed shouldBe GardenBed()
        }
    }

    "growth previews stay dry or mature, otherwise roll speed bonuses in descending order and clamp" {
        val bed = planted("grape", 2, "speed_grow_3")
        GardenRules.grow(bed.copy(water = 0), Rolls()) shouldBe 2
        GardenRules.grow(bed.copy(uses = 0), Rolls()) shouldBe 3
        GardenRules.grow(bed, Rolls(.099)) shouldBe 6
        GardenRules.grow(bed, Rolls(.1, .399)) shouldBe 5
        GardenRules.grow(bed, Rolls(.1, .4, .799)) shouldBe 4
        GardenRules.grow(bed, Rolls(.1, .4, .8)) shouldBe 3
        GardenRules.grow(bed.copy(fertilizer = "speed_grow_2"), Rolls(.1, .699)) shouldBe 4
        GardenRules.grow(bed.copy(fertilizer = "speed_grow_1"), Rolls(.5)) shouldBe 3
        GardenRules.grow(planted("corn", 2, "speed_grow_3"), Rolls(.0)) shouldBe 3
        GardenRules.grow(planted("tomato"), Rolls()) shouldBe 5
        bed shouldBe planted("grape", 2, "speed_grow_3")
    }

    "the golden mutation rolls once on reaching maturity and ignores yield boosts" {
        listOf(.01, .03, .05, .09).forEachIndexed { grade, chance ->
            val bed = planted("tomato", 4, if (grade == 0) null else "variation_$grade")
            GardenRules.grow(bed, Rolls(chance - .0001)) shouldBe 99
            GardenRules.grow(bed, Rolls(chance)) shouldBe 5
        }
        val tomato = GardenRules.crops.getValue("tomato")
        tomato.mature(99) shouldBe true
        tomato.model(99) shouldBe "customcrops:tomato_stage_golden"
        val bed = planted("tomato", 99, "yield_increase_3")
        GardenRules.grow(bed, Rolls()) shouldBe 99
        GardenRules.drops(bed, false, Rolls()) shouldBe listOf(
            GardenDrop("customcrops:tomato_seeds"), GardenDrop("customcrops:golden_tomato"),
        )
    }

    "each fruit gets a separate draw from the current quality ratio" {
        fun check(fertilizer: String?, silver: Double, gold: Double) {
            val bed = planted("grape", fertilizer = fertilizer)
            val drops = GardenRules.drops(bed, false, Rolls(silver - .001, silver, gold, high = true))
            drops.map { it.itemId } shouldBe listOf(
                "customcrops:grape_seeds", "customcrops:grape",
                "customcrops:grape_silver_star", "customcrops:grape_golden_star",
            )
        }
        check(null, .85, .95)
        check("quality_1", .7, .9)
        check("quality_2", .55, .85)
        check("quality_3", .4, .8)
    }

    "the first successful yield bonus applies once to the harvest, never to the seed" {
        fun apples(grade: Int, vararg rolls: Double) = GardenRules.drops(
            planted("apple", fertilizer = "yield_increase_$grade"), false, Rolls(*rolls),
        ).single().amount
        apples(1, .1, .4, .8) shouldBe 2
        apples(1, .1, .4, .799) shouldBe 3
        apples(2, .2, .599) shouldBe 4
        apples(2, .2, .6, .999) shouldBe 3
        apples(3, .4, .999) shouldBe 4
        apples(3, .399) shouldBe 5
        val bed = planted("cherry", fertilizer = "yield_increase_3")
        val fruit = List(4) { GardenDrop("customcrops:cherry") }
        GardenRules.drops(bed, true, Rolls(.0, .0, .0, .0, .0)) shouldBe fruit
        GardenRules.drops(bed, false, Rolls(.0, .0, .0, .0, .0)) shouldBe
            listOf(GardenDrop("customcrops:cherry_seeds")) + fruit
    }
})

private fun planted(id: String, point: Int = GardenRules.crops.getValue(id).max, fertilizer: String? = null) =
    GardenBed(1, fertilizer, if (fertilizer == null) 0 else 1, GardenPlant(id, point))

/** Force the low/high quantity and provide only the rolls expected to be consumed. */
private class Rolls(vararg val values: Double, val high: Boolean = false) : Random() {
    private var index = 0
    override fun nextInt(from: Int, until: Int) = if (high) until - 1 else from
    override fun nextDouble() = values[index++]
    override fun nextBits(bitCount: Int): Int = error("Unexpected random draw")
}

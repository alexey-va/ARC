package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.UUID

class BrewBatchTest : FunSpec({
    val home = BrewCell(UUID.randomUUID(), GardenPos(-1, 66, 15))
    val player = UUID.randomUUID()

    test("all recipes reach ten through their exact physical stages or three unattended, including after reload") {
        BrewRecipe.entries.size shouldBe 26
        for (recipe in BrewRecipe.entries) {
            BrewRecipe.find(recipe.id) shouldBe recipe
            recipe.stages.first() shouldBe BrewStation.KETTLE
            (recipe.ingredients.size in 1..3) shouldBe true
            if (recipe.alcohol > 0) recipe.stages.contains(BrewStation.VAT) shouldBe true
            var order = BrewBatch(player, recipe, home, 100000L)
            for (stage in recipe.stages) {
                order.station shouldBe stage
                val end = order.start + stage.seconds * 1000L
                order.left(end - 1) shouldBe 1L
                order.left(end) shouldBe 0L
                order.progress(order.start - 10) shouldBe 0.0
                order.progress(end) shouldBe 1.0
                order.beat(end) shouldBe null
                for (time in order.start..end step 200L) {
                    if (order.beat(time)?.cue != true) continue
                    val hit = order.tap(time)
                    hit.hits shouldBe order.hits + 1
                    hit.tap(time + 1) shouldBe hit
                    order = checkNotNull(BrewBatch.read(hit.encode()))
                }
                val next = order.next ?: continue
                val dest = order.cell.move(1, 0)
                order.advance(dest, next, end - 1) shouldBe null
                order.advance(dest, stage, end) shouldBe null
                order.advance(dest.copy(world = UUID.randomUUID()), next, end) shouldBe null
                order = checkNotNull(order.advance(dest, next, end))
            }
            order.quality shouldBe 10
            order.copy(hits = 0).quality shouldBe 3
            order.next shouldBe null
            order.stale(order.start + 86_400_000L) shouldBe true
        }
    }

    test("mashing early spends just the present round and corrupted receipts are rejected") {
        val batch = BrewBatch(player, BrewRecipe.RUM, home, 500L)
        val early = batch.tap(batch.start + 100)
        early.tap(batch.start + 3200) shouldBe early
        early.hits shouldBe 0
        early.presses shouldBe 1
        BrewBatch.read(batch.encode()) shouldBe batch
        for (bad in listOf(batch.copy(presses = -1), batch.copy(index = 4), batch.copy(hits = 1),
            batch.copy(start = -70), batch.copy(presses = 8))) BrewBatch.read(bad.encode()) shouldBe null
        BrewBatch.read("2" + batch.encode().drop(1)) shouldBe null
        BrewBatch.read(batch.encode() + "|1") shouldBe null
    }

    test("pipes can turn a corner and cross the loaded chunk boundary, not a gap, wall, floor or private section") {
        val join = home.move(1, 0)
        val end = join.move(0, 1)
        val cells = setOf(home, join, end, home.move(0, 3), home.copy(pos = home.pos.copy(y = 67)))
        val line = brewLine(home) { it in cells }
        line.size shouldBe 3
        line.pipePath(end) shouldBe listOf(home, join, end)
        brewLine(home) { it != join && it in cells }.pipePath(end) shouldBe emptyList()
        brewLine(home) { true }.size shouldBe (MAX_RUN + 1)
        brewLine(home) { false }.size shouldBe 0
    }
})

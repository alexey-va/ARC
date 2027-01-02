package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.entity.Display
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import kotlin.math.abs

class KitchenMasteryTest : FunSpec({
    val chef = UUID.randomUUID()
    val start = 1_800_000_000_000L
    val first = KitchenBeat.FIRST
    val second = KitchenBeat.SECOND

    test("two cook-only windows follow real time even when stirring earlier or on the second hit") {
        for (recipe in KitchenRecipe.entries) {
            val order = KitchenBatch(chef, recipe, start)
            fun at(percent: Int) = start + percent * recipe.station.seconds * 10L
            order.beat(at(8) - 1) shouldBe null
            order.beat(at(8)) shouldBe first
            order.beat(at(29) - 1) shouldBe first
            order.beat(at(29)) shouldBe null
            order.hit(UUID.randomUUID(), at(15), first) shouldBe order
            order.hit(chef, at(15), second) shouldBe order
            val one = order.hit(chef, at(15), first)
            one.hit(chef, at(18), first) shouldBe one
            one.beat(at(20)) shouldBe null
            one.left(at(20)) shouldBe order.left(at(20))
            val faster = one.stir(at(30))
            faster.beat(at(36) - 1) shouldBe null
            faster.beat(at(36)) shouldBe second
            faster.beat(at(62) - 1) shouldBe second
            faster.beat(at(62)) shouldBe null
            faster.hit(chef, at(40), first) shouldBe faster
            val both = faster.hit(chef, at(40), second)
            both shouldBe one.stir(at(40)).hit(chef, at(40), second)
            both.mastered shouldBe (order.next == null)
            both.beat(at(45)) shouldBe null
            both.canCollect(chef, at(75) - 1) shouldBe false
            both.canCollect(chef, at(75)) shouldBe true
            order.canCollect(chef, at(100) - 1) shouldBe false
            order.canCollect(chef, at(100)) shouldBe true
            val missed = order.hit(chef, at(40), second)
            missed.mastered shouldBe false
            for (batch in listOf(order, one, missed, both)) KitchenBatch.read(batch.encode()) shouldBe batch
        }
    }

    test("old receipts keep their progress and malformed marks never recover a serving") {
        val old = "1|$chef|FRUIT|$start|1"
        KitchenBatch.read(old) shouldBe KitchenBatch(chef, KitchenRecipe.FRUIT, start, true)
        for (mask in listOf("", "4", "-1", "3|extra", "true")) {
            KitchenBatch.read("2|$chef|FRUIT|$start|1|$mask") shouldBe null
        }
        KitchenBatch.read("$old|3") shouldBe null
    }

    test("a serving reflects all stations and the best crop, including a missed early cue") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                for (recipe in KitchenRecipe.entries) {
                    val stage = recipe.stages.lastIndex
                    val quality = minOf(1, recipe.maxQuality)
                    val batch = KitchenBatch(chef, recipe, start, stage = stage, priorHits = stage * 2, quality = quality)
                    batch.dish() shouldBe KitchenFood.serve(recipe, stage * 2, quality)
                    batch.copy(hits = 2).dish() shouldBe KitchenFood.serve(recipe, stage * 2 + 1, quality)
                    val earned = batch.copy(hits = 3).dish()
                    earned shouldBe KitchenFood.serve(recipe, batch.totalMarks, quality)
                    if (stage > 0) {
                        val late = batch.copy(hits = 3, priorHits = stage * 2 - 1)
                        late.mastered shouldBe false
                        late.dish() shouldBe batch.copy(hits = 2).dish()
                    }
                    val lore = requireNotNull(earned.itemMeta.lore())
                    PlainTextComponentSerializer.plainText().serialize(lore.last()) shouldBe "★ Мастерская подача"
                    lore.last().decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
                }
            }
        }
    }

    test("the two private diamonds follow real placement yaws, fit the native target and reject a near miss") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val origin = Location(paper.addPlayer("Chef").world, 20.5, 80.001, 15.5)
                for (station in KitchenStation.entries) for (builtIn in listOf(false, true)) for (yaw in listOf(0f, 90f, 173.7f, -135f)) {
                    origin.yaw = yaw
                    val layout = KitchenLayout(origin, station, builtIn)
                    val half = if (station == KitchenStation.GRILL && !builtIn) .575 else .49
                    for (beat in KitchenBeat.entries) {
                        val point = layout.target(beat)
                        (abs(point.x - origin.x) < half && abs(point.z - origin.z) < half) shouldBe true
                        val frame = layout.cue(chef, beat, 40L)
                        frame.audience shouldBe SceneAudience.Private(chef)
                        frame.parts.size shouldBe 3
                        for (part in frame.parts) {
                            part.pose.location() shouldBe point
                            part.style.billboard shouldBe Display.Billboard.CENTER
                            part.style.glowing shouldBe false
                        }
                        val eye = point.clone().add(.0, .0, 3.0).apply { this.yaw = 180f }
                        kitchenOnTarget(eye, point, 4.5) shouldBe true
                        kitchenOnTarget(eye, point, 2.8) shouldBe false
                        kitchenOnTarget(eye.clone().add(.18, .0, .0), point, 4.5) shouldBe false
                        kitchenOnTarget(eye.apply { this.yaw = 0f }, point, 4.5) shouldBe false
                    }
                }
            }
        }
    }
})

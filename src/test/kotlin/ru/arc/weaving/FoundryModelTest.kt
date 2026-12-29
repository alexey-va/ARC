package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import ru.arc.helpcenter.PylonRecipeBook
import ru.arc.paper.testing.MockBukkitTestRuntime

class FoundryModelTest : FunSpec({
    test("the museum follows the two Pylon recipes in the factory guide") {
        val book = PylonRecipeBook.bundled
        val alloy = book.recipes("pylon:bronze_ingot").single { it.type == "pylon:crude_alloy_furnace" }
        alloy.ingredients.associate { it.id to it.amount } shouldBe
            mapOf("minecraft:copper_ingot" to "2", "pylon:tin_ingot" to "1")
        alloy.count shouldBe 2
        val grind = book.recipes("pylon:bronze_dust").single { it.type == "pylon:grindstone" }
        grind.ingredients.associate { it.id to it.amount } shouldBe mapOf("pylon:bronze_ingot" to "1")
        grind.count shouldBe 1
    }

    test("the two smelts feed one alloy batch and only one of its ingots is ground") {
        MockBukkitTestRuntime.open().use {
            val model = FoundryModel()
            fun items(stage: FoundryStage, progress: Double = 0.0, count: Int = 0) =
                model.frame(stage, progress, count).items.associate { it.key to it.stack.type }

            items(FoundryStage.IDLE) shouldBe mapOf(
                "raw0" to Material.RAW_COPPER, "raw1" to Material.RAW_COPPER, "tin" to Material.IRON_INGOT,
            )
            items(FoundryStage.SMELT, .5).keys shouldBe setOf("raw1", "tin")
            items(FoundryStage.SMELT, .5, 1).keys shouldBe setOf("copper0", "tin")
            items(FoundryStage.TRANSFER, .25, 2).keys shouldBe setOf("copper0", "copper1", "tin")
            items(FoundryStage.ALLOY, .5) shouldBe emptyMap()
            items(FoundryStage.FEED, .5).keys shouldBe setOf("bronze", "mill-stock")
            items(FoundryStage.GRIND, .5).keys shouldBe setOf("bronze", "mill-stock")
            items(FoundryStage.DONE) shouldBe mapOf("bronze" to Material.COPPER_INGOT, "dust" to Material.GLOWSTONE_DUST)
            items(FoundryStage.SMELT) shouldBe items(FoundryStage.IDLE)
        }
    }

    test("moving stock reaches the next machine and finished products stay on their shelf") {
        MockBukkitTestRuntime.open().use {
            val model = FoundryModel()
            fun part(stage: FoundryStage, p: Double, key: String) = model.frame(stage, p).items.single { it.key == key }.pos
            for (key in listOf("copper0", "copper1", "tin")) {
                check(part(FoundryStage.TRANSFER, 0.0, key).x < -.5f)
                check(part(FoundryStage.TRANSFER, 1.0, key).x in -.5f.. .5f)
            }
            for (key in listOf("bronze", "mill-stock")) {
                val path = (0..8).map { part(FoundryStage.FEED, it / 8.0, key) }
                check(path.zipWithNext().all { (a, b) -> a.x <= b.x })
                // Native work is sampled less often than the short transfers. The pose must still match.
                path.last().copy(ticks = 0) shouldBe part(FoundryStage.GRIND, 0.0, key).copy(ticks = 0)
            }
            part(FoundryStage.GRIND, 0.0, "mill-stock").x shouldBe 2f
            part(FoundryStage.GRIND, 1.0, "bronze") shouldBe part(FoundryStage.DONE, 0.0, "bronze")
            val finished = model.frame(FoundryStage.DONE)
            check(finished.items.all { it.pos.x in 1.5f..2.5f && it.pos.z > .55f })
            for (stage in FoundryStage.entries) for (step in 0..8) {
                val f = model.frame(stage, step / 8.0)
                f.labels.single { it.key == "guide" }.text shouldBe "/завод"
                val parts = f.boxes + f.items.map { it.pos } + f.labels.map { it.pos }
                parts.map { it.key }.distinct().size shouldBe parts.size
                check(parts.size <= 32)
                check(parts.all { it.x in -2.5f..2.5f && it.y in 0f..4f && it.z in -1f.. .85f && it.width > 0 })
                check(f.boxes.none { it.material in setOf(Material.FURNACE, Material.BLAST_FURNACE, Material.GRINDSTONE) })
            }
        }
    }
})

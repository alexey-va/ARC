package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.inventory.ItemStack
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.abs

class KitchenSceneTest : FunSpec({
    test("each furniture stage shows the exact selection, timed action and only serves on the last station") {
        withFurniture { origin ->
            val plain = PlainTextComponentSerializer.plainText()
            for (recipe in KitchenRecipe.entries) for ((index, station) in recipe.stages.withIndex()) {
                val layout = KitchenLayout(origin, station)
                val inputs = recipe.ingredients.mapIndexed { i, _ -> ItemStack(Material.APPLE, i + 1) }
                fun parts(progress: Double, stirred: Boolean = false) =
                    layout.frame(inputs, recipe, progress, stirred, 45, null).parts
                fun status(progress: Double, stirred: Boolean = false) =
                    parts(progress, stirred).filterIsInstance<ScenePart.Text<String>>().single().text

                val selecting = parts(-1.0)
                selecting.filterIsInstance<ScenePart.Item<String>>().map { it.item() } shouldBe inputs
                selecting.none { it is ScenePart.Text } shouldBe true
                selecting.none { it.key == "hearth" } shouldBe true
                val hearth = parts(.4).filterIsInstance<ScenePart.Block<String>>().singleOrNull { it.key == "hearth" }
                hearth?.block()?.material shouldBe (if (station == KitchenStation.POT) Material.CAMPFIRE else null)
                parts(1.0).none { it.key == "hearth" } shouldBe true
                for (p in listOf(.29, .30, .80, .81)) {
                    val text = status(p)
                    text.children().contains(GardenWaterCan.RMB) shouldBe (p in 0.30..0.80)
                    plain.serialize(text).contains(station.action) shouldBe (p in 0.30..0.80)
                }
                status(.6, true).children().contains(GardenWaterCan.RMB) shouldBe false
                val done = parts(1.0)
                val items = done.filterIsInstance<ScenePart.Item<String>>()
                val instruction = plain.serialize(status(1.0))
                if (index < recipe.stages.lastIndex) {
                    done.none { it.key == "dish" || it.key == "plate" || it.key == "blade" } shouldBe true
                    done.count { it.key == "tray" } shouldBe 1
                    items.map { it.item() } shouldBe inputs
                    instruction.contains("${index + 1}/${recipe.stages.size}") shouldBe true
                    instruction.endsWith("На поднос") shouldBe true
                } else {
                    done.none { it.key.startsWith("tray") } shouldBe true
                    items.single().item() shouldBe KitchenFood.serve(recipe)
                    instruction.endsWith(if (station == KitchenStation.POT) "Миска" else "Забрать") shouldBe true
                }
            }
        }
    }

    test("the pot retains its original three soups and tints the new stocks") {
        withFurniture { origin ->
            val layout = KitchenLayout(origin, KitchenStation.POT)
            val stocks = KitchenRecipe.entries.filter { KitchenStation.POT in it.stages }.associateWith { recipe ->
                val frame = layout.frame(listOf(ItemStack(Material.APPLE)), recipe, .4, false, 1, null)
                val stock = frame.parts.filterIsInstance<ScenePart.Block<String>>().single { it.key == "broth" }
                stock.block().material.also { it shouldBe recipe.broth }
            }
            stocks.getValue(KitchenRecipe.PERCH_SOUP) shouldBe Material.YELLOW_TERRACOTTA
            stocks.getValue(KitchenRecipe.COMPOTE) shouldBe Material.RED_TERRACOTTA
            stocks.getValue(KitchenRecipe.CHOWDER) shouldBe Material.ORANGE_TERRACOTTA
            (stocks.values.distinct().size >= 5) shouldBe true
        }
    }

    test("grill lip follows furniture yaw and a flip lifts the catch clear of its resting plane") {
        withFurniture { origin ->
            val layout = KitchenLayout(origin.clone().apply { yaw = 90f }, KitchenStation.GRILL)
            fun catch(age: Long?) = layout.frame(
                listOf(ItemStack(Material.COD)), KitchenRecipe.CARP, .5, false, 50, age,
            ).parts.first { it.key == "food-0" }.pose.location()

            val rest = catch(null)
            (abs(rest.x - (origin.x + .48)) < .0001) shouldBe true
            (abs(rest.z - origin.z) < .0001) shouldBe true
            (catch(10).y > rest.y + .25) shouldBe true
            catch(20) shouldBe rest
            val installed = KitchenLayout(origin.clone().apply { yaw = 173.7f }, KitchenStation.GRILL)
            for (progress in listOf(.5, 1.0)) {
                val item = installed.frame(listOf(ItemStack(Material.COD)), KitchenRecipe.CARP,
                    progress, false, 50, null).parts.single { it is ScenePart.Item }.pose.location()
                // In the client the player stood south of the grill. The fixed spit hides the north edge.
                (item.z > origin.z + .45) shouldBe true
            }
        }
    }

    test("staging reuses existing handles and a cleared or closed scene leaves nothing on the pot") {
        withFurniture { origin ->
            val root = mockk<Entity>()
            every { root.location } returns origin
            every { root.isValid } returns true
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            val item = mockk<PacketItemDisplay>(relaxed = true) { every { isValid } returns true }
            val broth = mockk<PacketBlockDisplay>(relaxed = true) { every { isValid } returns true }
            every { displays.spawnItem(any(), any()) } returns item
            every { displays.spawnBlock(any(), any()) } returns broth
            val scene = KitchenScene(displays, root, KitchenStation.POT)
            val ingredients = listOf(ItemStack(Material.COD))
            repeat(2) { scene.update(ingredients, null, -1.0, false) }
            verify(exactly = 1) { displays.spawnItem(any(), any()) }
            verify(exactly = 1) { displays.spawnBlock(any(), any()) }
            scene.update(emptyList(), null, -1.0, false)
            scene.close()
            scene.close()
            verify(exactly = 1) { item.remove() }
            verify(exactly = 1) { broth.remove() }
        }
    }
})

private fun withFurniture(check: (Location) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        check(Location(paper.addPlayer("Chef").world, 20.5, 80.001, 1.5))
    }
}

package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.abs

class BrewSceneWorktopsTest : FunSpec({
    test("each compact station shows selected ingredients, cooking and exactly one real serving for all nine meals") {
        withWorktop { base ->
            for (recipe in KitchenRecipe.entries) {
                val module = BrewStation.entries.single { it.kitchen == recipe.station }
                val empty = worktop(base, module)
                empty.none { it.key.startsWith("product-") || it.key == "meal" } shouldBe true
                val choice = BrewDishView(recipe.ingredients.take(1), null, -1.0, null)
                val selected = worktop(base, module, choice)
                selected.count { it.key.startsWith("product-") } shouldBe 1
                val active = BrewDishView(recipe.ingredients, recipe, .35, -1)
                val cooking = worktop(base, module, active)
                cooking.count { it.key.startsWith("product-") } shouldBe recipe.ingredients.size
                cooking.none { it.key == "meal" } shouldBe true
                val done = worktop(base, module, active.copy(progress = 1.0, target = null))
                done.none { it.key.startsWith("product-") || it.key == "cleaver" } shouldBe true
                val meal = done.filterIsInstance<ScenePart.Item<String>>().single { it.key == "meal" }
                meal.item().isSimilar(KitchenFood.serve(recipe)) shouldBe true
            }
        }
    }

    test("the stock, grill and knife move under active input while the counter has no fake staff cue") {
        withWorktop { base ->
            for (recipe in listOf(KitchenRecipe.PERCH_SOUP, KitchenRecipe.CARP, KitchenRecipe.SLAW)) {
                val module = BrewStation.entries.single { it.kitchen == recipe.station }
                val active = BrewDishView(recipe.ingredients, recipe, .37, null)
                val before = worktop(base, module, active, tick = 0).associateBy { it.key }
                val after = worktop(base, module, active, tick = 8, impulse = 1f).associateBy { it.key }
                before.keys shouldBe after.keys
                (after.getValue("product-0").pose != before.getValue("product-0").pose) shouldBe true
                if (module == BrewStation.PREP) {
                    (after.getValue("cleaver").pose != before.getValue("cleaver").pose) shouldBe true
                    after.getValue("board").pose shouldBe before.getValue("board").pose
                }
            }
            val corner = worktop(base, BrewStation.COUNTER)
            corner.none { it is ScenePart.Text || it.key.startsWith("product-") } shouldBe true
            corner.any { it.key == "drink-set" } shouldBe true
        }
    }

    test("the counter, bowls and all moving parts clear the four boundaries at every cabinet heading") {
        withWorktop { base ->
            for (heading in listOf(0f, 90f, 180f, 270f)) {
                base.yaw = heading
                for (module in listOf(BrewStation.PREP, BrewStation.HOB, BrewStation.GRILL, BrewStation.COUNTER)) {
                    val recipe = KitchenRecipe.entries.firstOrNull { it.station == module.kitchen && it.ingredients.size == 3 }
                    val cycle = recipe?.let { BrewDishView(it.ingredients, it, .5, null) }
                    for (tick in 0L..92L step 4) {
                        val parts = worktop(base, module, cycle, tick, (tick % 20L) / 16f, models = tick % 8 == 0L)
                        parts.map { it.key }.distinct().size shouldBe parts.size
                        for (part in parts) for (point in bounds(part)) {
                            check(abs(point.x) <= .501f && abs(point.z) <= .501f && point.y in 1.079f..1.96f) {
                                "$module ${part.key} @ $tick, yaw $heading: $point"
                            }
                        }
                    }
                }
            }
        }
    }
})

private fun withWorktop(body: (Location) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper -> body(Location(paper.addPlayer("Chef").world, 0.0, 0.0, 0.0)) }
}

private fun worktop(
    base: Location, module: BrewStation, view: BrewDishView? = null,
    tick: Long = 0L, impulse: Float = 0f, models: Boolean = true,
): List<ScenePart<String>> {
    val builder = BrewSceneBuilder(base, module, setOf(BlockFace.NORTH, BlockFace.EAST), null,
        view?.progress == 1.0, view, { ItemStack(Material.APPLE) }) { name ->
        if (models && name in setOf("elitecreatures:restaurant_table_soup", "elitecreatures:restaurant_drink"))
            ItemStack(Material.PAPER) else null
    }
    return buildList { builder.draw(this, tick = tick, impulse = impulse) { worktop(); worktopFrame() } }
}

private fun bounds(part: ScenePart<String>): List<Vector3f> {
    // Measured geometry in the deployed restaurant pack, in the NONE item transform.
    val (low, high) = when {
        part is ScenePart.Block -> Vector3f() to Vector3f(1f)
        part.key == "casserole" -> Vector3f(-.5f, -.5f, -.563f) to Vector3f(.532f, .65f, .563f)
        part.key == "drink-set" -> Vector3f(-.371f, -.5f, -.375f) to Vector3f(.371f, .063f, .438f)
        else -> Vector3f(-.5f, -.5f, -.032f) to Vector3f(.5f, .5f, .032f)
    }
    val shape = part.pose.transformation()
    val origin = part.pose.location()
    return (0..7).map { flags ->
        val v = Vector3f(if (flags and 1 == 0) low.x else high.x,
            if (flags and 2 == 0) low.y else high.y, if (flags and 4 == 0) low.z else high.z)
        v.mul(shape.scale).rotate(shape.leftRotation).add(shape.translation)
            .add(origin.x.toFloat(), origin.y.toFloat(), origin.z.toFloat())
    }
}

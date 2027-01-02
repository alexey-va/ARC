package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material

class KitchenCatalogTest : FunSpec({
    val recipes = KitchenRecipe.entries

    test("each starting station offers ten quick meals and ten multi-station meals") {
        recipes.size shouldBe 60
        recipes.map { it.title }.distinct().size shouldBe recipes.size
        for (station in KitchenStation.entries) {
            val menu = station.matches(emptyList())
            menu.groupingBy { it.stages.size }.eachCount() shouldBe mapOf(1 to 10, 2 to 7, 3 to 3)
            for (recipe in menu) {
                recipe.stages.first() shouldBe station
                recipe.stages.distinct() shouldBe recipe.stages
            }
        }
    }

    test("no full order is a subset of another dish, even at a different station") {
        for (recipe in recipes) {
            val items = recipe.ingredients
            (items.size in 2..4) shouldBe true
            items.distinct() shouldBe items
            KitchenStation.entries.flatMap { it.matches(items.reversed()) } shouldBe listOf(recipe)
            for (item in items) {
                val partial = recipe.station.matches(items - item)
                (recipe in partial) shouldBe true
                partial.none { it.ingredients.size == items.size - 1 } shouldBe true
            }
        }
    }

    test("every dish uses the garden and the menu covers every crop and regular catch") {
        val crops = GardenRules.crops.keys
        val used = recipes.flatMap { it.ingredients }.toSet()
        val fish = used.filter { kitchenFishLabel(it) != null }.toSet()
        used.intersect(crops) shouldBe crops
        fish.size shouldBe 16
        used - crops - fish shouldBe setOf(
            "wheat", "bread", "sugar", "egg", "cocoa_beans", "carrot", "potato", "honeycomb",
        )
        for (recipe in recipes) {
            recipe.ingredients.any { it in crops } shouldBe true
            recipe.isFish shouldBe recipe.ingredients.any { it in fish }
        }
        recipes.count { it.isFish } shouldBe 33
        kitchenLabel("apple") shouldBe "Яблоко"
    }

    test("only a pot finish returns a bowl after eating") {
        val bowls = setOf(
            Material.BEETROOT_SOUP, Material.MUSHROOM_STEW, Material.RABBIT_STEW, Material.SUSPICIOUS_STEW,
        )
        for (recipe in recipes) {
            (recipe.material in bowls) shouldBe (recipe.stages.last() == KitchenStation.POT)
        }
    }
})

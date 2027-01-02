package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import net.kyori.adventure.text.Component
import io.kotest.matchers.shouldBe
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class KitchenBatchTest : FunSpec({
    val chef = UUID.randomUUID()
    val other = UUID.randomUUID()
    val start = 1_800_000_000_000L

    test("a follow-up air swing across a tick boundary is still the same kitchen gesture") {
        val clicks = GardenClicks(guardTicks = 3)
        clicks.begin(chef, 43) shouldBe true
        clicks.begin(other, 43) shouldBe true
        clicks.begin(chef, 44) shouldBe false
        clicks.begin(chef, 45) shouldBe false
        clicks.begin(chef, 46) shouldBe true
        clicks.forget(chef)
        clicks.begin(chef, 46) shouldBe true
    }

    test("sixty distinct unordered recipes with no ambiguous complete order") {
        KitchenStation.entries.map { it.matches(emptySet()).size } shouldBe listOf(20, 20, 20)
        KitchenStation.entries.map { it.furnitureId }.distinct().size shouldBe 3
        for (recipe in KitchenRecipe.entries) {
            recipe.station.matches(recipe.ingredients.reversed()) shouldBe listOf(recipe)
            recipe.station.matches(recipe.ingredients + recipe.ingredients.first()) shouldBe emptyList()
            recipe.ingredients.forEach { kitchenLabel(it).isBlank() shouldBe false }
        }
        KitchenStation.POT.matches(listOf("tomato", "perch_fish")) shouldBe emptyList()
    }

    test("loaded or unloaded the same meal finishes once, the optional action saves a quarter") {
        for (recipe in KitchenRecipe.entries) {
            val duration = recipe.station.seconds * 1000L
            val order = KitchenBatch(chef, recipe, start)
            order.stir(start + duration * 29 / 100) shouldBe order
            order.stir(start + duration * 81 / 100) shouldBe order
            order.progress(start - 200) shouldBe 0.0
            order.canCollect(chef, start + duration - 1) shouldBe false
            order.canCollect(chef, start + duration) shouldBe true
            val saved = order.stir(start + duration / 2)
            saved.stir(start + duration / 2) shouldBe saved
            val read = KitchenBatch.read(saved.encode())!!
            read shouldBe saved
            read.progress(start + duration / 2) shouldBe .75
            read.canCollect(chef, start + duration * 3 / 4) shouldBe true
            read.canCollect(other, start + 86_399_999) shouldBe false
            read.canCollect(other, start + 86_400_000) shouldBe false
            read.abandoned(start + 86_400_000) shouldBe true
        }
        for (data in listOf("", "garbage", "1|$chef|SARDINE|-1|1", "2|$chef|FRUIT|1|0", "1|$chef|CARP|3|9")) {
            KitchenBatch.read(data) shouldBe null
        }
    }

    test("every transfer follows the recipe in order and starts a fresh timer without losing prior cues") {
        for (recipe in KitchenRecipe.entries) {
            var batch = KitchenBatch(chef, recipe, start, quality = recipe.maxQuality)
            for ((step, station) in recipe.stages.withIndex()) {
                batch.station shouldBe station
                batch.stage shouldBe step
                batch.priorHits shouldBe step * 2
                batch.hits shouldBe 0
                batch.stirred shouldBe false
                batch.quality shouldBe recipe.maxQuality
                KitchenBatch.read(batch.encode()) shouldBe batch
                val finish = batch.start + station.seconds * 1000L
                for (target in KitchenStation.entries) {
                    batch.advance(target, finish - 1) shouldBe null
                    if (target != batch.next) batch.advance(target, finish) shouldBe null
                }
                val ready = batch.copy(hits = 3, stirred = true)
                ready.mastered shouldBe (step == recipe.stages.lastIndex)
                if (ready.next != null) {
                    runCatching { ready.dish() }.exceptionOrNull()!!::class shouldBe IllegalStateException::class
                    batch = requireNotNull(ready.advance(requireNotNull(ready.next), finish + 30_000L))
                    batch.start shouldBe finish + 30_000L
                }
            }
        }
    }

    test("corrupt steps, marks, grades and legacy receipts for multi-stage dishes are never accepted") {
        val prefix = "3|$chef|PIKE_PIE|$start|1|3"
        for (suffix in listOf("", "|0|0", "|-1|0|0", "|3|0|0", "|1|3|0", "|0|1|0", "|1|-1|0",
            "|1|1|3", "|1|1|-1", "|1|1|0|extra", "|one|0|0")) KitchenBatch.read(prefix + suffix) shouldBe null
        KitchenBatch.read("1|$chef|PIKE_PIE|$start|0") shouldBe null
        KitchenBatch.read("2|$chef|PIKE_PIE|$start|0|3") shouldBe null
        KitchenBatch.read("2|$chef|PERCH_SOUP|$start|0|3") shouldBe KitchenBatch(chef, KitchenRecipe.PERCH_SOUP, start, hits = 3)
    }

    test("choosing never escrows a stack and changing the trophy invalidates the entire debit") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                val order = KitchenOrder(chef, KitchenStation.POT, false)
                val inventory = arrayOf<ItemStack?>(ItemStack(Material.APPLE, 7), ItemStack(Material.COD), null)
                val length = NamespacedKey("arcfishing", "length_mm")
                inventory[1]!!.editMeta { meta -> meta.persistentDataContainer.set(length, PersistentDataType.INTEGER, 240) }
                order.add(KitchenChoice("garlic", 0, inventory[0]!!.asOne())) shouldBe true
                order.add(KitchenChoice("perch_fish", 0, inventory[1]!!.asOne())) shouldBe false
                order.debit(inventory) shouldBe null
                order.add(KitchenChoice("perch_fish", 1, inventory[1]!!.asOne())) shouldBe true
                order.recipe shouldBe KitchenRecipe.PERCH_SOUP
                val result = order.debit(inventory)!!
                result[0]!!.amount shouldBe 6
                result[1] shouldBe null
                inventory[0]!!.amount shouldBe 7
                inventory[1]!!.editMeta { meta -> meta.persistentDataContainer.set(length, PersistentDataType.INTEGER, 250) }
                order.debit(inventory) shouldBe null
                inventory[0]!!.amount shouldBe 7
            }
        }
    }

    test("a full bag keeps the portion and bowls intact, a single plain bowl frees its own slot") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use {
                val dish = KitchenFood.serve(KitchenRecipe.COMPOTE)
                val full = arrayOf<ItemStack?>(ItemStack(Material.BOWL, 2), ItemStack(Material.STONE, 64))
                kitchenPortion(full, 0, true, dish) shouldBe null
                full[0]!!.amount shouldBe 2
                full[1] = null
                val served = kitchenPortion(full, 0, true, dish)!!
                served[1] shouldBe dish
                served[0]!!.amount shouldBe 1
                kitchenPortion(served, 0, true, dish)!![0] shouldBe dish
                served[0]!!.editMeta { meta -> meta.customName(Component.text("Моя миска")) }
                kitchenPortion(served, 0, true, dish) shouldBe null
                kitchenPortion(full, 1, false, dish)!![1] shouldBe dish
                kitchenPortion(full, 0, false, dish) shouldBe null
            }
        }
    }
})

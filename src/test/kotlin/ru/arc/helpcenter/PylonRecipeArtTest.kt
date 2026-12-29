package ru.arc.helpcenter

import com.google.gson.Gson
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import ru.arc.paper.menu.PaperDialogBody

class PylonRecipeArtTest {
    @Test
    fun `shapeless examples fill individual slots and keep the original ingredient totals`() {
        val recipes = requireNotNull(javaClass.getResourceAsStream("/pylon/recipes.json"))
            .bufferedReader(Charsets.UTF_8).use { Gson().fromJson(it, Array<PylonRecipe>::class.java) }
        val slot = Character.toString(0xF2009)
        for (recipe in recipes) withClue(recipe.id) {
            val grid = PylonArt.displayGrid(recipe)
            if (!recipe.shapeless) {
                grid shouldBe recipe.shape
                return@withClue
            }
            recipe.shape shouldBe emptyList()
            grid.map { it.length } shouldBe listOf(3, 3, 3)
            val cells = grid.joinToString("")
            val (plain, art) = branches(PylonArt.recipe(recipe))
            art.split(slot).size - 1 shouldBe 9
            plain shouldContain "Пример раскладки"
            cells.count { it != ' ' } shouldBe recipe.ingredients.sumOf { it.amount.toInt() }
            recipe.ingredients.forEachIndexed { index, part ->
                cells.count { it == '1' + index } shouldBe part.amount.toInt()
                plain shouldContain "${index + 1}. ${part.label}"
                art shouldContain part.name
                art shouldContain part.quantity
            }
            when (recipe.result) {
                "pylon:cleansing_potion" -> grid shouldBe listOf("   ", "1 2", "   ")
                "pylon:explosive_target_super" -> grid shouldBe listOf("11 ", "11 ", "   ")
                "minecraft:gunpowder" -> grid shouldBe listOf("   ", "123", "   ")
            }
        }
    }

    @Test
    fun `every recipe keeps its complete result and quantity in the picture and vanilla fallback`() {
        val recipes = requireNotNull(javaClass.getResourceAsStream("/pylon/recipes.json"))
            .bufferedReader(Charsets.UTF_8).use { Gson().fromJson(it, Array<PylonRecipe>::class.java) }
        for (entry in recipes) withClue("${entry.id} → ${entry.result}") {
            val expected = if (entry.result.startsWith("fluid:")) "${entry.resultName} · ${entry.count} мВ"
                else "${entry.resultName} ×${entry.count}"
            val (plain, art) = branches(PylonArt.recipe(entry))
            for (branch in listOf(plain, art)) {
                branch shouldContain expected
                if (entry.result == "pylon:cleansing_potion") branch shouldContain "Результат · Зелье очищения ×1"
                branch shouldNotContain "Выход ·"
                branch shouldNotContain "Порядок не важен"
                entry.chance?.let { branch shouldContain "Шанс около $it %" }
                entry.ingredients.getOrNull(6)?.let { branch shouldContain it.label }
            }
            val buttons = entry.ingredients.map { part ->
                plain shouldContain part.label
                val name = PylonArt.listName(part.id, part.name)
                check('…' !in name) { "Shorten ${part.id} in short-names.tsv" }
                name
            }
            buttons.distinct().size shouldBe buttons.size
            val shapeless = entry.type == "minecraft:crafting_shapeless"
            plain.contains("Положите материалы в любые ячейки верстака") shouldBe shapeless
            art.contains("Положите материалы") shouldBe shapeless
            art.contains("в любые ячейки верстака") shouldBe shapeless

            // The 248px plate has 4px side borders. A split footer also needs the icon and a gap.
            val width = PylonArt.width(expected)
            when {
                entry.shape.isEmpty() && entry.ingredients.size >= 6 && entry.notes.isNotEmpty() -> {
                    (width <= 236) shouldBe true
                    val pairs = entry.ingredients.chunked(2)
                    val left = pairs.maxOf { PylonArt.width(it.first().label) }
                    val right = pairs.maxOf { PylonArt.width(it.getOrNull(1)?.label.orEmpty()) }
                    (left + 18 <= minOf(147, 274 - right)) shouldBe true
                    for (part in entry.ingredients) art shouldContain part.label
                }
                entry.chance != null -> (width + PylonArt.width("Шанс около ${entry.chance} %") + 6 <= 226) shouldBe true
                else -> (width <= 240) shouldBe true
            }
        }
    }

    @Test
    fun `only server ingredients have a recipe link or a dedicated guide`() {
        val recipes = requireNotNull(javaClass.getResourceAsStream("/pylon/recipes.json"))
            .bufferedReader(Charsets.UTF_8).use { Gson().fromJson(it, Array<PylonRecipe>::class.java) }
        val book = PylonRecipeBook.bundled
        for (part in recipes.flatMap { it.ingredients }.distinct()) withClue(part.label) {
            val guide = book.material(part.id)
            if (part.id.startsWith("minecraft:") || part.id.startsWith("#minecraft:") || part.id.startsWith("#paper:")) {
                part.hasGuide shouldBe false
                guide shouldBe null
                return@withClue
            }
            part.hasGuide shouldBe true
            if (guide == null) (book.recipes(part.id).isNotEmpty()) shouldBe true
            else {
                (PylonArt.width(guide.station) <= 202) shouldBe true
                (PylonArt.width("Нужно · ${part.label}") <= 240) shouldBe true
                (PylonArt.wrap(guide.steps, 224).size <= 6) shouldBe true
                val branches = branches(PylonArt.material(part, guide))
                for (branch in branches) {
                    branch shouldContain part.label
                    branch shouldContain guide.station
                    for (word in guide.steps.split(' ')) branch shouldContain word
                }
            }
        }
    }

    @Test
    fun `the operation guide keeps the long fluid name and actual yield on each page`() {
        val recipe = PylonRecipeBook.bundled.recipes("fluid:pylon:dirty_hydraulic_fluid").maxBy { it.count }
        for (page in PylonArt.methods(recipe)) {
            for (branch in branches(page)) branch shouldContain "Грязная гидравлическая жидкость · 1280 мВ"
        }
    }

    private fun branches(body: PaperDialogBody): List<String> {
        val text = body.text as TranslatableComponent
        text.key() shouldBe "arc.ui.pylon.atlas"
        return text.arguments().map { PlainTextComponentSerializer.plainText().serialize(it.value() as Component) }
    }
}

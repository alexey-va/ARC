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
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody

class PylonRecipeArtTest {
    private val packGlyphs = Regex("""\p{Co}""")

    @Test
    fun `compact recipes leave one space after the divider without cutting off the name or arrow`() {
        fun entry(ref: String, name: String, caption: String = name, learned: Boolean = false, price: Long? = null): String {
            val button = PylonPage(true).entry("item", ref, name, Component.empty(), learned, price) {}
            val (plain, art) = branches(button.label)
            plain shouldBe if (learned) "✔ $name ›" else "$name ›"
            val marker = if (learned) "✔" else price?.toString().orEmpty()
            art.replace(packGlyphs, "") shouldBe "$marker$caption›"
            val start = art.xOf(caption)
            start - 34 shouldBe PylonArt.width(" ")
            val arrow = art.xOf("›")
            arrow shouldBe 134
            (start + PylonArt.width(caption) + 2 <= arrow) shouldBe true
            (arrow + PylonArt.width("›") < 139) shouldBe true
            advance(art) shouldBe button.width - 4
            return art
        }
        val barrel = entry("minecraft:barrel", "1 отделение")
        barrel.xOf(Character.toString(0xF3180)) shouldBe 8
        val priced = entry("tech/pylon:vacuum_hoppers_2", "Вакуумные воронки II", "Вакуумный сбор II", price = 15)
        priced.xOf("15") shouldBe 4
        priced.xOf(Character.toString(0xF3628)) shouldBe 18
        val learned = entry("tech/pylon:hydraulic_combat", "Боевая гидравлика", "Гидравлика в бою", learned = true)
        learned.xOf("✔") shouldBe 12
    }

    @Test
    fun `full recipes leave one space after the divider and keep the status and distinct purifier tiers`() {
        fun row(ref: String, name: String, caption: String = name, status: String = ""): String {
            val button = PylonPage(true).row("part", ref, name, status, Component.empty()) {}
            val (plain, art) = branches(button.label)
            plain shouldBe if (status.isEmpty()) "$name ›" else "$name · $status ›"
            art.replace(packGlyphs, "") shouldBe "$caption$status›"
            val start = art.xOf(caption)
            start - 30 shouldBe PylonArt.width(" ")
            val right = if (status.isEmpty()) 232 else art.xOf(status) - 6
            (start + PylonArt.width(caption) <= right) shouldBe true
            art.xOf("›") shouldBe 238
            advance(art) shouldBe button.width - 4
            return art
        }
        val short = row("book", "Чармы и модули", status = "Рецепт")
        short.xOf(Character.toString(0xF301B)) shouldBe 6
        short.xOf("Рецепт") + PylonArt.width("Рецепт") shouldBe 232
        row("pylon:hydraulic_breaker", "Гидравлический разрушитель блоков")
        for ((tier, numeral) in listOf(2 to "II", 3 to "III")) {
            row("pylon:solar_hydraulic_purifier_$tier", "Солнечный очиститель гидрожидкости $numeral",
                "Солнечный очиститель $numeral")
        }
    }

    private fun String.xOf(label: String): Int {
        this shouldContain label
        return advance(substringBefore(label))
    }

    // Measure the actual serialized label. The default font table omits these pack bitmaps and signed spacers.
    private fun advance(value: String) = value.codePoints().map { point ->
        when (point) {
            in 0xF9F00..0xF9F09 -> 1 shl (point - 0xF9F00)
            in 0xF9F10..0xF9F19 -> -(1 shl (point - 0xF9F10))
            0xE1D0, 0xE1D1 -> 142
            0xF2004, 0xF2005 -> 249
            0xF3180 -> 17 // Vanilla barrel top
            0xF301B -> 17 // Book
            0xF304D, 0xF300D -> 16 // Hydraulic breaker and solar purifier
            0xF3628 -> 9 // Research point
            else -> DialogTextLayout.glyphWidth(point.toChar())
        }
    }.sum()

    @Test
    fun `chest faces stay distinct in the crafting grid and ingredient list without changing the text`() {
        val ingredients = listOf(PylonIngredient("minecraft:chest", "Сундук", "1"),
            PylonIngredient("minecraft:ender_chest", "Эндер-сундук", "1"),
            PylonIngredient("minecraft:iron_ingot", "Железный слиток", "1"))
        val recipe = PylonRecipe("example", "minecraft:crafting_shaped", "Верстак", "test", "Пример",
            1, ingredients, listOf("   ", "312", "   "), emptyList(), null, null)
        val (plain, art) = branches(PylonArt.recipe(recipe))
        ingredients.forEach { plain shouldContain it.label }
        val points = art.codePoints().toArray().toList()
        for ((mode, columns) in listOf(1 to 12, 2 to 6)) {
            for (base in listOf(0xF4000, 0xF4100)) {
                val start = base + mode * 64
                for (layer in listOf(0, 16, 32)) {
                    for (x in 0 until columns) points.count { it == start + layer + x } shouldBe 1
                }
                points.count { it == start + 48 } shouldBe 1
            }
        }
        for (style in listOf(0xF3400, 0xF3600)) {
            points.count { it == style + 41 || it in style + 400..style + 414 } shouldBe 0
            points.count { it == style + 210 } shouldBe 1
        }
    }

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

    private fun branches(body: PaperDialogBody) = branches(body.text)

    private fun branches(label: Component): List<String> {
        val text = label as TranslatableComponent
        text.key() shouldBe "arc.ui.pylon.atlas"
        return text.arguments().map { PlainTextComponentSerializer.plainText().serialize(it.value() as Component) }
    }
}

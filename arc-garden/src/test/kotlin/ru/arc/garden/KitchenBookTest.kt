package ru.arc.garden

import com.google.gson.Gson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class KitchenBookTest : FunSpec({
    test("kitchen keeps its existing pages but offers no drink purchases while brewing is disabled") {
        val book = KitchenVisit()
        kitchenBook(book.player, book.dialogs, brewing = false)
        book.page.ids() shouldBe listOf("pot", "grill", "table", "controls", "products", "advanced")
        book.follow("pot").id shouldBe "garden.kitchen.pot"
    }

    test("all 60 recipes have one starting station and a correct route, serving and duration") {
        val book = KitchenVisit()
        val home = book.page
        home.id shouldBe "garden.kitchen"
        plain(home.title) shouldBe "Кухня"
        home.contents() shouldContain "0 / 60"
        plain(home.button("brew_modules").label) shouldContain "Собрать кухню"
        home.ids() shouldBe listOf("pot", "grill", "table", "controls", "products", "advanced", "brew", "brew_modules")
        inspect("home", home)
        val seen = mutableListOf<KitchenRecipe>()
        for (station in KitchenStation.entries) {
            val id = station.name.lowercase()
            val first = book.follow(id, home)
            val pages = book.pages(first)
            pages.size shouldBe 4
            val stationMeals = station.matches(emptyList())
            stationMeals.size shouldBe 20
            stationMeals.take(3).forEach { plain(home.button(id).tooltip) shouldContain it.title }
            pages.flatMap { it.recipes() } shouldBe stationMeals
            for ((index, page) in pages.withIndex()) {
                page.id shouldBe "garden.kitchen.$id"
                plain(page.title) shouldBe "${station.title} · ${index + 1} / 4"
                plain(page.button("buy").label) shouldContain "${station.price}💰"
                page.contents() shouldContain station.action
                inspect("$id-${index + 1}", page)
                for (recipe in page.recipes()) {
                    seen += recipe
                    plain(page.button(recipe.action()).tooltip) shouldContain recipe.title
                    val card = book.follow(recipe.action(), page)
                    card.id shouldBe "garden.kitchen.recipe.${recipe.name.lowercase()}"
                    plain(card.title) shouldBe recipe.title
                    val contents = card.contents()
                    for (ingredient in recipe.ingredients) contents shouldContain kitchenLabel(ingredient)
                    contents shouldContain "${recipe.stages.sumOf { it.seconds }} с"
                    recipe.stages.forEachIndexed { stage, step ->
                        contents shouldContain "${stage + 1}. ${step.title}"
                        contents shouldContain "${step.action} · ${step.seconds} с"
                    }
                    contents shouldContain if (recipe.stages.last() == KitchenStation.POT) "пустой миской" else "пустой рукой"

                    val maximum = recipe.stages.size * KitchenBeat.entries.size
                    val grades = listOf(0, 1, maximum).map { recipe.benefits(it) }
                    val benefit = book.follow("effects", card)
                    for (effect in grades.first().effects) contents shouldContain "${effect.title} I"
                    contents shouldContain grades.joinToString(" / ") { it.minutes.toString() } + " мин"
                    for (grade in grades) {
                        benefit.contents() shouldContain grade.grade
                        benefit.contents() shouldContain "${grade.minutes} мин"
                    }
                    val star = recipe.ingredients.any { it != "apple" && it in GardenRules.crops }
                    ("Серебро +2 мин" in benefit.contents()) shouldBe star
                    ("Золото +4 мин" in benefit.contents()) shouldBe star
                    inspect("recipe-${recipe.name.lowercase()}", card)
                    if (recipe in listOf(KitchenRecipe.PERCH_SOUP, KitchenRecipe.APPLE_PIE, KitchenRecipe.PIKE_PIE))
                        inspect("effects-${recipe.name.lowercase()}", benefit)
                }
            }
            val confirmation = book.follow("buy", pages.last())
            confirmation.id shouldBe "garden.purchase"
            plain(confirmation.title) shouldBe station.title
            confirmation.contents() shouldContain station.price.toString()
            book.follow("cancel")
        }
        seen.size shouldBe 60
        seen.toSet() shouldBe KitchenRecipe.entries.toSet()
        verify(exactly = 3) { book.dialogs.back(book.player) }
        verify(exactly = 0) { book.dialogs.beginFlow(any()) }
        verify(exactly = 0) { book.player.performCommand(any()) }
        verify(exactly = 0) { book.player.inventory }
    }

    test("built-in worktops keep their matching module, route names and right-click controls") {
        for (module in BrewStation.entries.filter { it.kitchen != null }) {
            val book = KitchenVisit()
            val station = requireNotNull(module.kitchen)
            kitchenBook(book.player, book.dialogs, station, builtIn = true)
            val page = book.page
            plain(page.title) shouldContain module.title
            plain(page.button("buy").tooltip) shouldContain module.title
            inspect("fitted-${module.name.lowercase()}", page)
            plain(book.follow("buy", page).title) shouldBe module.title
            val last = book.pages(page).last()
            val meal = last.recipes().last()
            val card = book.follow(meal.action(), last)
            meal.stages.forEachIndexed { i, step ->
                val fitted = BrewStation.entries.single { it.kitchen == step }
                card.contents() shouldContain "${i + 1}. ${fitted.title}"
            }
            inspect("fitted-${module.name.lowercase()}-card", card)
            val guide = book.follow("controls", page)
            val json = gson.serialize(guide.body.last().text)
            json shouldContain "arc.ui.control.rmb"
            ("arc.ui.control.lmb" in json) shouldBe false
            guide.contents() shouldContain "мастерской подачи"
            inspect("fitted-guide", guide)
            book.follow("tray").contents() shouldContain "с плиты миской"
        }
    }

    test("selected products filter recipes and only the matching products are green on the card") {
        val selected = listOf("strawberry", "blueberry")
        val book = KitchenVisit(KitchenStation.POT, selected)
        val page = book.page
        page.recipes() shouldBe KitchenStation.POT.matches(selected)
        page.contents() shouldContain "✔ Выбрано · Клубника + Голубика"
        inspect("selected", page)
        val card = book.follow(KitchenRecipe.COMPOTE.action())
        card.contents() shouldContain "Клубника + Голубика + Яблоко"
        card.highlighted() shouldBe listOf("Клубника", "Голубика")
        inspect("selected-card", card)
        val incompatible = KitchenVisit(KitchenStation.POT, listOf("tuna_fish", "egg")).page
        incompatible.recipes() shouldBe emptyList()
        incompatible.contents() shouldContain "Нет совпадений"
        inspect("incompatible", incompatible)
        val trial = KitchenVisit(KitchenStation.GRILL, listOf("pepper"), GameMode.CREATIVE)
        val list = trial.page
        list.contents() shouldContain "нет расхода и выдачи"
        list.contents() shouldContain "в режиме выживания"
        ("buy" in list.ids()) shouldBe false
        list.recipes().all { "pepper" in it.ingredients } shouldBe true
        inspect("creative", list)
        val trialCard = trial.follow(list.recipes().first().action())
        trialCard.contents() shouldContain "без расхода"
        inspect("creative-card", trialCard)
    }

    test("leaving a garden world hides purchase and keeps the selected recipe readable") {
        val book = KitchenVisit(KitchenStation.TABLE, listOf("apple"))
        every { book.player.world.name } returns "world_nether"
        val card = book.follow("buy")
        card.id shouldBe "garden.kitchen.table"
        ("buy" in card.ids()) shouldBe false
        card.contents() shouldContain "✔ Выбрано · Яблоко"
        card.contents() shouldContain "${KitchenStation.TABLE.price}💰"
        card.contents() shouldContain "мире новых биомов"
        inspect("other-world", card)
        every { book.player.world.name } returns "world_iris_survival"
        kitchenBook(book.player, book.dialogs, KitchenStation.TABLE)
        book.page.button("buy").closeDialogBeforeAction shouldBe false
    }

    test("the product index reaches every ingredient just once and only returns matching recipes") {
        val book = KitchenVisit()
        val groups = book.follow("products")
        groups.ids() shouldBe listOf("fish", "harvest", "pantry", "by_effect")
        inspect("products", groups)
        val seen = mutableListOf<String>()
        for (group in listOf("fish", "harvest", "pantry")) {
            val pages = book.pages(book.follow(group, groups))
            for ((index, page) in pages.withIndex()) {
                inspect("$group-${index + 1}", page)
                for (id in page.ids().filter { it.startsWith("product_") }) {
                    val ingredient = id.removePrefix("product_")
                    seen += ingredient
                    group shouldBe when {
                        kitchenFishLabel(ingredient) != null -> "fish"
                        ingredient in GardenRules.crops -> "harvest"
                        else -> "pantry"
                    }
                    val results = book.pages(book.follow(id, page))
                    val recipes = results.flatMap { it.recipes() }
                    recipes shouldBe KitchenRecipe.entries.filter { ingredient in it.ingredients }
                    val card = book.follow(recipes.first().action(), results.first())
                    card.highlighted() shouldBe listOf(kitchenLabel(ingredient))
                    if (ingredient in setOf("perch_fish", "tomato", "apple", "egg")) {
                        results.forEachIndexed { i, result -> inspect("product-$ingredient-${i + 1}", result) }
                    }
                }
            }
        }
        seen.sorted() shouldBe KitchenRecipe.entries.flatMap { it.ingredients }.distinct().sorted()
    }

    test("each effect finds every matching dish including its second effect and no unrelated dishes") {
        val book = KitchenVisit()
        val search = book.follow("products")
        plain(search.title) shouldBe "Подбор блюда"
        val index = book.follow("by_effect")
        index.ids() shouldBe KitchenEffect.entries.map { it.name.lowercase() }
        inspect("by-effect", index)
        val results = mutableListOf<KitchenRecipe>()
        for (effect in KitchenEffect.entries) {
            val id = effect.name.lowercase()
            plain(index.button(id).label) shouldContain effect.title
            val pages = book.pages(book.follow(id, index))
            val meals = pages.flatMap { it.recipes() }
            meals shouldBe KitchenRecipe.entries.filter { effect in it.benefits(0).effects }
            pages.forEachIndexed { i, page ->
                plain(page.title) shouldContain effect.title
                inspect("effect-$id-${i + 1}", page)
            }
            results += meals
        }
        results.groupingBy { it }.eachCount() shouldBe KitchenRecipe.entries.associateWith { it.benefits(0).effects.size }
    }

    test("advanced chapter starts with all three-step meals and pages without duplicates") {
        val book = KitchenVisit()
        val pages = book.pages(book.follow("advanced"))
        pages.forEachIndexed { i, page -> inspect("advanced-${i + 1}", page) }
        val meals = pages.flatMap { it.recipes() }
        meals.size shouldBe 30
        meals shouldBe KitchenRecipe.entries.filter { it.stages.size > 1 }.sortedByDescending { it.stages.size }
        meals.take(9).all { it.stages.size == 3 } shouldBe true
    }

    test("the cookbook names the next free station and preserves cooked marks in examples and cards") {
        val owner = UUID.randomUUID()
        val tray = KitchenBatch(owner, KitchenRecipe.APPLE_PIE, 100, stage = 1)
        val book = KitchenVisit(cooked = listOf(KitchenRecipe.APPLE_PIE, KitchenRecipe.PERCH_SOUP), tray = tray)
        val home = book.page
        home.contents() shouldContain "2 / 60"
        home.contents() shouldContain "На подносе · Яблочный пирог"
        home.contents() shouldContain "Дальше · Гриль · Этап 3 / 3"
        plain(home.button("table").tooltip) shouldContain "✔ Яблочный пирог"
        inspect("home-tray", home)
        val action = KitchenRecipe.APPLE_PIE.action()
        val page = book.pages(book.follow("table")).single { action in it.ids() }
        gson.serialize(page.button(action).label).uppercase() shouldContain "#9BD48D"
        val card = book.follow(action, page)
        card.title.color()?.value() shouldBe 0x9BD48D
        inspect("marked-card", card)
        ("На подносе" in KitchenVisit(mode = GameMode.CREATIVE, tray = tray).page.contents()) shouldBe false
    }

    test("guide explains controls, commitment, carrying and the last station's serving") {
        for (station in listOf(null, KitchenStation.TABLE)) {
            val book = KitchenVisit(station)
            val guide = book.follow("controls")
            guide.id shouldBe "garden.kitchen.controls"
            val text = guide.contents()
            for (phrase in listOf("инвентаре", "подтверждение", "сбросить выбор", "начать готовку", "30–80%",
                "один раз", "Друг", "ромбам на каждом этапе")) text shouldContain phrase
            val json = gson.serialize(guide.body.last().text)
            for ((key, fallback, glyph) in listOf(
                Triple("rmb", "ПКМ", "\uE53C"), Triple("lmb", "ЛКМ", "\uE53B"), Triple("shift", "Shift", "\uE53D"),
            )) {
                json shouldContain "\"translate\":\"arc.ui.control.$key\""
                json shouldContain "\"fallback\":\"$fallback\""
                json shouldContain glyph
            }
            inspect("controls", guide)
            val tray = book.follow("tray")
            for (phrase in listOf("личном подносе", "после выхода", "до выхода", "текущему станку", "следующему",
                "свободному станку", "из котелка миской", "с гриля или стола")) tray.contents() shouldContain phrase
            inspect("tray", tray)
        }
    }
})

private class KitchenVisit(
    station: KitchenStation? = null, selected: List<String> = emptyList(), mode: GameMode = GameMode.SURVIVAL,
    cooked: List<KitchenRecipe> = emptyList(), tray: KitchenBatch? = null,
) {
    val player = mockk<Player>()
    val dialogs = mockk<PaperDialogRuntime>()
    private val click = mockk<PaperDialogClickContext>()
    private val screens = mutableListOf<PaperDialogScreen>()
    val page get() = screens.last()

    init {
        every { player.server.pluginManager.isPluginEnabled("LuckPerms") } returns false
        every { player.isOnline } returns true
        every { player.world.name } returns "vanilla"
        every { player.gameMode } returns mode
        every { player.persistentDataContainer.has(NamespacedKey("arcgarden", "cooked"), PersistentDataType.STRING) } returns
            cooked.isNotEmpty()
        every { player.persistentDataContainer.has(NamespacedKey("arcgarden", "kitchen_tray"), PersistentDataType.STRING) } returns
            (tray != null)
        every { player.persistentDataContainer.get(any(), PersistentDataType.STRING) } returns null
        every { player.persistentDataContainer.get(NamespacedKey("arcgarden", "cooked"), PersistentDataType.STRING) } returns
            cooked.joinToString(",") { it.name }
        if (tray != null) {
            every { player.uniqueId } returns tray.owner
            every { player.persistentDataContainer.get(NamespacedKey("arcgarden", "kitchen_tray"), PersistentDataType.STRING) } returns
                tray.encode()
        }
        every { dialogs.openInFlow(player, capture(screens), any(), any(), false) } returns Unit
        every { dialogs.back(player) } returns true
        kitchenBook(player, dialogs, station, selected)
    }

    fun follow(id: String, on: PaperDialogScreen = page): PaperDialogScreen {
        on.button(id).onClick.handle(click)
        return page
    }

    fun pages(first: PaperDialogScreen): List<PaperDialogScreen> {
        val pages = mutableListOf(first)
        while ("next" in pages.last().ids()) {
            check(pages.size < 12)
            val next = follow("next", pages.last())
            next.id shouldBe first.id
            plain(follow("previous", next).title) shouldBe plain(pages.last().title)
            pages += next
        }
        return pages
    }
}

private fun KitchenRecipe.action() = "dish_${name.lowercase()}"
private fun PaperDialogScreen.ids() = buttons.map { it.id.value }
private fun PaperDialogScreen.recipes() = ids().filter { it.startsWith("dish_") }
    .map { KitchenRecipe.valueOf(it.removePrefix("dish_").uppercase()) }

private val gson = GsonComponentSerializer.gson()
private fun PaperDialogScreen.button(id: String) = buttons.single { it.id.value == id }
private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component).replace(Regex("\\p{Co}"), "")
private fun PaperDialogScreen.contents() = body.joinToString("\n") { plain(it.text) }
private fun PaperDialogScreen.highlighted() = body.first().text.iterable(ComponentIteratorType.DEPTH_FIRST)
    .filterIsInstance<TextComponent>().filter { it.color()?.value() == 0x9BD48D }.map { it.content() }

private fun inspect(name: String, screen: PaperDialogScreen) {
    screen.exitButton shouldBe null
    screen.canCloseWithEscape shouldBe true
    screen.body.all { it.width <= 300 } shouldBe true
    screen.buttons.chunked(screen.columns).all { row -> row.sumOf { it.width } + (row.size - 1) * 2 <= 300 } shouldBe true
    screen.body.any { "arc:dialog_panel_evergreen" in gson.serialize(it.text) } shouldBe true
    (screen.buttons.size % screen.columns) shouldBe 0
    screen.buttons.forEach { button ->
        if (button.id.value.startsWith("fill_")) {
            gson.serialize(button.label) shouldContain Character.toString(0xF9091)
            return@forEach
        }
        if (button.id.value in setOf("previous", "next")) return@forEach
        button.closeDialogBeforeAction shouldBe false
        plain(button.tooltip).isNotBlank() shouldBe true
        check("arc:dialog_button_icons" in gson.serialize(button.label)) { "$name: ${plain(button.label)}" }
        val width = requireNotNull(DialogTextLayout.naturalWidth(Component.text(plain(button.label))))
        (width in 1..button.width - 34) shouldBe true
    }
    exportGardenDialog("kitchen-$name", screen)
}

internal fun exportGardenDialog(name: String, screen: PaperDialogScreen) {
    val directory = System.getenv("GARDEN_DIALOG_PREVIEW")?.let(Path::of) ?: return
    Files.createDirectories(directory)
    fun json(value: Component) = gson.serializeToTree(value)
    val export = mapOf(
        "title" to json(screen.title), "columns" to screen.columns,
        "body" to screen.body.map { mapOf("contents" to json(it.text), "width" to it.width) },
        "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "label" to json(it.label), "tooltip" to json(it.tooltip), "width" to it.width) },
    )
    Files.writeString(directory.resolve("$name.json"), Gson().toJson(export))
}

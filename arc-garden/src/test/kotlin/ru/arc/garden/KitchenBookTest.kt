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
import org.bukkit.persistence.PersistentDataType
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import java.nio.file.Files
import java.nio.file.Path

class KitchenBookTest : FunSpec({
    test("kitchen keeps its existing pages but offers no drink purchases while brewing is disabled") {
        val book = KitchenVisit()
        kitchenBook(book.player, book.dialogs, brewing = false)
        book.page.buttons.map { it.id.value } shouldBe listOf("pot", "grill", "table", "controls")
        book.follow("pot").id shouldBe "garden.kitchen.pot"
    }

    test("kitchen opens all nine live recipes and the correct purchase confirmation in the existing flow") {
        for (station in KitchenStation.entries) {
            val book = KitchenVisit()
            val home = book.page
            home.id shouldBe "garden.kitchen"
            plain(home.title) shouldBe "Кухня"
            plain(home.button("brew_modules").label) shouldContain "Собрать кухню"
            home.buttons.map { it.id.value } shouldBe listOf("pot", "grill", "table", "controls", "brew", "brew_modules")
            inspect("home", home)
            val id = station.name.lowercase()
            val card = book.follow(id)
            card.id shouldBe "garden.kitchen.$id"
            plain(card.title) shouldBe "${station.title} · ${station.seconds} с"
            val recipes = KitchenRecipe.entries.filter { it.station == station }
            recipes.size shouldBe 3
            recipes.forEach { recipe ->
                plain(home.button(id).tooltip) shouldContain recipe.title
                card.contents() shouldContain recipe.title
                card.contents() shouldContain recipe.ingredients.joinToString(" + ", transform = ::kitchenLabel)
            }
            card.contents() shouldContain station.action
            card.contents() shouldContain if (station == KitchenStation.POT) "пустую миску" else "пустой рукой"
            plain(card.button("buy").label) shouldContain "${station.price}💰"
            inspect(id, card)
            val confirmation = book.follow("buy")
            confirmation.id shouldBe "garden.purchase"
            plain(confirmation.title) shouldBe station.title
            confirmation.contents() shouldContain station.price.toString()
            book.follow("cancel")
            verify(exactly = 1) { book.dialogs.back(book.player) }
            verify(exactly = 0) { book.dialogs.beginFlow(any()) }
            verify(exactly = 0) { book.player.performCommand(any()) }
        }
    }

    test("fitted worktops keep their own titles and purchase the matching module with right-click controls") {
        for (module in BrewStation.entries.filter { it.kitchen != null }) {
            val book = KitchenVisit()
            val station = requireNotNull(module.kitchen)
            kitchenBook(book.player, book.dialogs, station, builtIn = true)
            val page = book.page
            plain(page.title) shouldBe "${module.title} · ${station.seconds} с"
            plain(page.button("buy").tooltip) shouldContain module.title
            inspect("fitted-${module.name.lowercase()}", page)
            plain(book.follow("buy").title) shouldBe module.title
            kitchenBook(book.player, book.dialogs, station, builtIn = true)
            val guide = book.follow("controls")
            val json = gson.serialize(guide.body.last().text)
            json shouldContain "arc.ui.control.rmb"
            ("arc.ui.control.lmb" in json) shouldBe false
            guide.contents() shouldContain "с плиты миской"
            guide.contents() shouldContain "мастерской подачи"
            inspect("fitted-guide", guide)
        }
    }

    test("station entry marks just the chosen products without hiding alternative recipes or charging the player") {
        val book = KitchenVisit(KitchenStation.POT, listOf("strawberry", "blueberry"))
        val card = book.page
        card.contents() shouldContain "Клубника + Голубика + Яблоко"
        card.contents() shouldContain "✔ Выбрано · Клубника + Голубика"
        card.highlighted() shouldBe listOf("Клубника", "Голубика")
        card.contents() shouldContain "Окунь + Чеснок"
        card.contents() shouldContain "Кукуруза + Капуста + Томат"
        inspect("selected", card)
        val trial = KitchenVisit(KitchenStation.GRILL, listOf("pepper"), GameMode.CREATIVE).page
        trial.highlighted() shouldBe listOf("Перец", "Перец")
        trial.contents() shouldContain "нет расхода и выдачи"
        trial.buttons.map { it.id.value } shouldBe listOf("controls")
        trial.contents() shouldContain "в режиме выживания"
        inspect("creative", trial)
        verify(exactly = 0) { book.player.inventory }
    }

    test("leaving a garden world hides purchase and keeps the selected recipe readable") {
        val book = KitchenVisit(KitchenStation.TABLE, listOf("apple"))
        every { book.player.world.name } returns "world_nether"
        val card = book.follow("buy")
        card.id shouldBe "garden.kitchen.table"
        card.buttons.map { it.id.value } shouldBe listOf("controls")
        card.contents() shouldContain "✔ Выбрано · Яблоко"
        card.contents() shouldContain "${KitchenStation.TABLE.price}💰"
        card.contents() shouldContain "мире новых биомов"
        inspect("other-world", card)
        every { book.player.world.name } returns "world_iris_survival"
        kitchenBook(book.player, book.dialogs, KitchenStation.TABLE)
        book.page.button("buy").closeDialogBeforeAction shouldBe false
    }

    test("guide explains controls, commitment and portions from both the index and a direct station visit") {
        for (station in listOf(null, KitchenStation.TABLE)) {
            val guide = KitchenVisit(station).follow("controls")
            guide.id shouldBe "garden.kitchen.controls"
            guide.buttons.isEmpty() shouldBe true
            val text = guide.contents()
            for (phrase in listOf("инвентаре", "подтверждение", "сбросить выбор", "начать готовку", "30–80%",
                "один раз", "Друг", "из котелка миской", "с гриля или стола")) text shouldContain phrase
            val json = gson.serialize(guide.body.last().text)
            for ((key, fallback, glyph) in listOf(
                Triple("rmb", "ПКМ", "\uE53C"), Triple("lmb", "ЛКМ", "\uE53B"), Triple("shift", "Shift", "\uE53D"),
            )) {
                json shouldContain "\"translate\":\"arc.ui.control.$key\""
                json shouldContain "\"fallback\":\"$fallback\""
                json shouldContain glyph
            }
            inspect("controls", guide)
        }
    }
})

private class KitchenVisit(
    station: KitchenStation? = null, selected: List<String> = emptyList(), mode: GameMode = GameMode.SURVIVAL,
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
        every { player.persistentDataContainer.get(any(), PersistentDataType.STRING) } returns null
        every { dialogs.openInFlow(player, capture(screens), any(), any(), false) } returns Unit
        every { dialogs.back(player) } returns true
        kitchenBook(player, dialogs, station, selected)
    }

    fun follow(id: String): PaperDialogScreen {
        page.button(id).onClick.handle(click)
        return page
    }
}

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
    screen.buttons.forEach { button ->
        button.closeDialogBeforeAction shouldBe false
        plain(button.tooltip).isNotBlank() shouldBe true
        gson.serialize(button.label).split("arc:dialog_button_icons").size shouldBe 2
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
        "buttons" to screen.buttons.map { mapOf("label" to json(it.label), "tooltip" to json(it.tooltip), "width" to it.width) },
    )
    Files.writeString(directory.resolve("$name.json"), Gson().toJson(export))
}

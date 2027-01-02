package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class BrewBookTest : FunSpec({
    test("kitchen entry and all drink chapters show the published recipes once without starting a batch") {
        val visit = BrewVisit()
        kitchenBook(visit.player, visit.dialogs)
        val home = visit.click("brew")
        home.id shouldBe "garden.brew.home"
        inspect("home", home)
        val seen = mutableListOf<String>()
        for (chapter in home.buttons.take(4)) {
            val id = chapter.id.value
            val page = visit.click(id, home)
            page.id shouldBe "garden.brew.chapter.$id"
            inspect("chapter-$id", page)
            for (entry in page.buttons) {
                val recipe = requireNotNull(BrewRecipe.find(entry.id.value))
                seen += recipe.id
                plain(chapter.tooltip) shouldContain recipe.title
                plain(entry.label) shouldContain recipe.title
                val card = visit.click(recipe.id, page)
                card.id shouldBe "garden.brew.recipe.${recipe.id}"
                plain(card.title) shouldBe recipe.title
                plain(card.externalTitle) shouldBe recipe.title
                card.buttons.map { it.id.value } shouldBe listOf("modules", "guide")
                val body = card.contents()
                recipe.ingredients.groupingBy { it }.eachCount().forEach { (key, count) ->
                    body shouldContain brewLabel(key) + if (count > 1) " × $count" else ""
                }
                recipe.stages.forEachIndexed { index, stage ->
                    body shouldContain "${index + 1}. ${stage.title}"
                    body shouldContain stage.action
                    body shouldContain "${stage.seconds} с"
                }
                body shouldContain "${recipe.stages.sumOf { it.seconds }} с"
                body shouldContain when {
                    recipe.alcohol == 0 -> "Без алкоголя"
                    recipe.alcohol < 0 -> "Опьянение −${-recipe.alcohol}"
                    else -> "Опьянение +${recipe.alcohol}"
                }
                inspect("recipe-${recipe.id}", card)
            }
        }
        seen.sorted() shouldBe BrewRecipe.entries.map { it.id }.sorted()
        verify(exactly = 0) { visit.dialogs.beginFlow(any()) }
        verify(exactly = 0) { visit.player.inventory }
    }

    test("only a kettle can offer a start and its confirmation keeps the exact recipe and mode") {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
            val visit = BrewVisit(reader(mode))
            val started = mutableListOf<BrewRecipe>()
            BrewBook(visit.player, visit.dialogs) { started += it }.home()
            visit.click("aged")
            val card = visit.click("whiskey")
            inspect("kettle-whiskey", card)
            val confirmation = visit.click("order")
            confirmation.contents() shouldContain "Пшеница × 2 + Кукуруза"
            confirmation.contents() shouldContain if (mode == GameMode.CREATIVE) "Проба без расхода" else "спишутся сразу"
            inspect("confirm-${mode.name.lowercase()}", confirmation)
            visit.click("cancel")
            verify(exactly = 1) { visit.dialogs.back(visit.player) }
            started.isEmpty() shouldBe true
            visit.click("order", card)
            visit.click("start")
            started shouldBe listOf(BrewRecipe.WHISKEY)
            visit.click("order", card)
            every { visit.player.gameMode } returns GameMode.ADVENTURE
            every { visit.player.sendMessage(any<Component>()) } returns Unit
            visit.click("start")
            started shouldBe listOf(BrewRecipe.WHISKEY)
        }
    }

    test("module prices are read from the same fixtures as payment and stale choices cannot change into demo grants") {
        val visit = BrewVisit()
        kitchenBook(visit.player, visit.dialogs)
        val modules = visit.click("brew_modules")
        modules.contents() shouldContain "бок к боку"
        plain(modules.title) shouldBe "Собрать кухню"
        modules.contents() shouldContain "Мойка для столешницы"
        modules.fittingsHint()
        plain(modules.button("counter").tooltip) shouldContain "Мойка"
        modules.buttons.map { it.id.value } shouldBe listOf("hob", "kettle", "grill", "vat", "prep", "still", "counter", "cask")
        val catalogue = BrewVisit()
        BrewBook(catalogue.player, catalogue.dialogs).home()
        catalogue.click("modules").id shouldBe modules.id
        inspect("modules", modules)
        for (station in BrewStation.entries) {
            val id = station.name.lowercase()
            plain(modules.button(id).label) shouldContain "${station.price}💰"
            plain(modules.button(id).tooltip) shouldContain station.title
            val payment = visit.click(id, modules)
            payment.id shouldBe "garden.purchase"
            plain(payment.title) shouldBe station.title
            payment.fittingsHint()
            payment.contents() shouldContain "на столешнице — осмотр"
            if (station == BrewStation.COUNTER) {
                payment.contents() shouldContain "столешница повернётся сама"
                payment.contents() shouldContain "включить воду"
            }
            payment.contents() shouldContain "${station.price}💰"
            plain(payment.button("pay").label) shouldContain "${station.price}💰"
            inspect("buy-$id", payment)
            visit.click("cancel")
        }
        every { visit.player.gameMode } returns GameMode.CREATIVE
        val demo = visit.click("kettle", modules)
        demo.fittingsHint()
        plain(demo.button("kettle").label) shouldContain "Взять"
        plain(demo.button("kettle").tooltip) shouldContain "Взять для пробы"
        inspect("demo", demo)
        every { visit.player.world.name } returns "world_nether"
        val locked = visit.click("kettle", demo)
        locked.buttons.isEmpty() shouldBe true
        locked.contents() shouldContain "Мойка для столешницы"
        locked.contents() shouldContain "в режиме выживания"
        for (station in BrewStation.entries) locked.contents() shouldContain "${station.price}💰"
        inspect("other-world", locked)
        verify(exactly = 0) { visit.player.inventory }
    }

    test("fittings close to the world and change one part, with a reversible sink only on a counter") {
        val visit = BrewVisit()
        val book = BrewBook(visit.player, visit.dialogs)
        for (station in BrewStation.entries) {
            val counter = station == BrewStation.COUNTER
            for (wall in KitchenWall.entries) for (sink in if (counter) listOf(false, true) else listOf(false)) {
                val current = KitchenFittings(sink, wall)
                val changes = mutableListOf<KitchenFittings>()
                book.fittings(station, current) { changes += it }
                val page = visit.page
                page.id shouldBe "garden.brew.fittings"
                plain(page.title) shouldBe if (sink) "Мойка" else station.title
                page.contents() shouldContain wall.title
                page.contents() shouldContain "бесплатно"
                page.contents() shouldContain "два свободных блока"
                val choices = KitchenWall.entries.filterNot { it == wall }
                page.buttons.map { it.id.value } shouldBe
                    listOfNotNull("surface".takeIf { counter }) + choices.map { it.name.lowercase() }
                page.buttons.all { it.closeDialogBeforeAction } shouldBe true
                changes.isEmpty() shouldBe true
                if (counter) {
                    val surface = page.button("surface")
                    plain(surface.label) shouldBe if (sink) "Вернуть столешницу" else "Установить мойку"
                    gson.serialize(surface.tooltip) shouldContain "arc.ui.control.rmb"
                    visit.click("surface", page)
                    changes.single() shouldBe current.copy(sink = !sink)
                }
                for (choice in choices) {
                    val id = choice.name.lowercase()
                    plain(page.button(id).label) shouldBe choice.title
                    visit.click(id, page)
                    changes.last() shouldBe current.copy(wall = choice)
                }
                changes.size shouldBe page.buttons.size
                when {
                    counter && wall == KitchenWall.NONE && !sink -> inspect("fittings-counter", page)
                    counter && wall == KitchenWall.CUPBOARD && sink -> inspect("fittings-sink", page)
                    station == BrewStation.HOB && wall == KitchenWall.HERBS -> inspect("fittings-hob", page)
                }
            }
        }
        verify(exactly = 0) { visit.player.inventory }
    }

    test("the recessed sink tap can be operated through its corner without removing any fittings") {
        val visit = BrewVisit()
        var toggles = 0
        BrewBook(visit.player, visit.dialogs).fittings(BrewStation.COUNTER, KitchenFittings(true, KitchenWall.DRYER),
            tap = { toggles++ }) { error("Tap changed the fittings") }
        val page = visit.page
        page.columns shouldBe 2
        page.button("tap").closeDialogBeforeAction shouldBe true
        visit.click("tap", page)
        toggles shouldBe 1
        inspect("fittings-hidden-sink", page)
    }

    test("a neighbouring front opens the named corner without changing or closing the current section") {
        val visit = BrewVisit()
        val book = BrewBook(visit.player, visit.dialogs)
        val names = listOf("Угол слева", "Угол справа")
        for (station in listOf(BrewStation.HOB, BrewStation.COUNTER)) {
            for (labels in listOf(names.take(1), names.takeLast(1), names)) {
                val opened = mutableListOf<String>()
                val corners = labels.reversed().associateWith { name -> { opened += name } }
                val current = KitchenFittings(station == BrewStation.COUNTER, KitchenWall.SPICES)
                book.fittings(station, current, corners) { error("Navigation edited the current section") }
                val page = visit.page
                val links = page.buttons.filterNot { it.closeDialogBeforeAction }
                links.map { plain(it.label) } shouldBe labels.map { "$it ›" }
                if (page.columns == 2) for (link in links) {
                    page.buttons.indexOf(link) shouldBe names.indexOf(plain(link.label).removeSuffix(" ›"))
                }
                if (current.sink && labels.size == 2) page.buttons.last().id.value shouldBe "surface"
                links.forEach { link ->
                    plain(link.tooltip) shouldBe "Оформить угловую секцию"
                    visit.click(link.id.value, page)
                }
                opened shouldBe labels
                page.buttons.count { it.closeDialogBeforeAction } shouldBe if (current.sink) 5 else 4
                val side = if (labels.size == 2) "both" else if (labels.first() == names.first()) "left" else "right"
                inspect("fittings-${station.name.lowercase()}-$side", page)
            }
        }
        verify(exactly = 0) { visit.player.inventory }
    }

    test("Creative receives only the demo variant and a full inventory keeps its contents") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val player = paper.addPlayer("BrewReader")
                player.teleport(paper.addSimpleWorld("vanilla").spawnLocation)
                player.gameMode = GameMode.CREATIVE
                val visit = BrewVisit(player)
                BrewBook(player, visit.dialogs).modules()
                visit.click("kettle").contents() shouldContain "В инвентаре"
                val item = player.inventory.storageContents.filterNotNull().single { !it.type.isAir }
                item.isSimilar(BrewBlocks.demoItem(BrewStation.KETTLE)) shouldBe true
                item.isSimilar(BrewBlocks.item(BrewStation.KETTLE)) shouldBe false
                visit.click("kettle").contents() shouldContain "В инвентаре"
                player.inventory.storageContents.filterNotNull().single { !it.type.isAir }.amount shouldBe 2
                player.inventory.storageContents = Array(player.inventory.storageContents.size) { ItemStack(Material.STONE, 64) }
                visit.click("vat").contents() shouldContain "Освободите место"
                player.inventory.storageContents.all { it?.type == Material.STONE && it.amount == 64 } shouldBe true
            }
        }
    }

    test("guide explains the timing, finishing and personal effects with pack and fallback mouse hints") {
        val visit = BrewVisit()
        BrewBook(visit.player, visit.dialogs).home()
        val guide = visit.click("guide")
        for (entry in listOf("золотой зоне", "Можно пропустить", "пустой бутылочкой", "/brew quiet", "/brew info"))
            guide.contents() shouldContain entry
        val json = guide.body.joinToString { gson.serialize(it.text) }
        json shouldContain "arc.ui.control.rmb"
        json shouldContain "\"fallback\":\"ПКМ\""
        json shouldContain "\uE53C"
        inspect("guide", guide)
        val creative = BrewVisit(reader(GameMode.CREATIVE))
        BrewBook(creative.player, creative.dialogs).home()
        val trial = creative.click("guide")
        trial.contents() shouldContain "завершить пробу"
        ("бутылочкой" in trial.contents()) shouldBe false
        inspect("guide-creative", trial)
    }
})

private fun reader(mode: GameMode = GameMode.SURVIVAL) = mockk<Player> {
    every { server.pluginManager.isPluginEnabled("LuckPerms") } returns false
    every { isOnline } returns true
    every { world.name } returns "vanilla"
    every { gameMode } returns mode
    every { persistentDataContainer.get(any(), PersistentDataType.STRING) } returns null
    every { persistentDataContainer.has(any(), PersistentDataType.STRING) } returns false
}

private class BrewVisit(val player: Player = reader()) {
    val dialogs = mockk<PaperDialogRuntime>()
    private val context = mockk<PaperDialogClickContext>()
    private val pages = mutableListOf<PaperDialogScreen>()
    val page get() = pages.last()

    init {
        every { dialogs.openInFlow(player, capture(pages), any(), any(), false) } returns Unit
        every { dialogs.back(player) } returns true
    }

    fun click(id: String, on: PaperDialogScreen = pages.last()): PaperDialogScreen {
        on.button(id).onClick.handle(context)
        return pages.last()
    }
}

private val gson = GsonComponentSerializer.gson()
private fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value).replace(Regex("\\p{Co}"), "")
private fun PaperDialogScreen.button(id: String) = buttons.single { it.id.value == id }
private fun PaperDialogScreen.contents() = body.joinToString("\n") { plain(it.text) }

private fun PaperDialogScreen.fittingsHint() {
    contents() shouldContain "Пустой рукой по низу своей тумбы"
    val json = body.joinToString { gson.serialize(it.text) }
    for ((key, fallback) in listOf("shift" to "Shift", "rmb" to "ПКМ")) {
        json shouldContain "arc.ui.control.$key"
        json shouldContain "\"fallback\":\"$fallback\""
    }
}

private fun inspect(name: String, screen: PaperDialogScreen) {
    screen.exitButton shouldBe null
    screen.canCloseWithEscape shouldBe true
    screen.body.all { it.width <= 300 } shouldBe true
    screen.body.any { "arc:dialog_panel_" in gson.serialize(it.text) } shouldBe true
    screen.buttons.chunked(screen.columns).forEach { row ->
        if (screen.id != "garden.brew.fittings") row.size shouldBe screen.columns
        (row.sumOf { it.width } + (row.size - 1) * 2 <= 300) shouldBe true
    }
    screen.buttons.forEach { button ->
        button.closeDialogBeforeAction shouldBe (button.id.value == "start" ||
            screen.id == "garden.brew.fittings" && !button.id.value.startsWith("corner_"))
        plain(button.tooltip).isNotBlank() shouldBe true
        gson.serialize(button.label).split("arc:dialog_button_icons").size shouldBe 2
    }
    exportGardenDialog("brew-$name", screen)
}

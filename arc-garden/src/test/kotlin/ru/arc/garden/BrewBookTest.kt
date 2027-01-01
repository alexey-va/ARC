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
        modules.contents() shouldContain "столешница повернётся сама"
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
            payment.contents() shouldContain "${station.price}💰"
            plain(payment.button("pay").label) shouldContain "${station.price}💰"
            inspect("buy-$id", payment)
            visit.click("cancel")
        }
        every { visit.player.gameMode } returns GameMode.CREATIVE
        val demo = visit.click("kettle", modules)
        plain(demo.button("kettle").label) shouldContain "Взять"
        plain(demo.button("kettle").tooltip) shouldContain "Взять для пробы"
        inspect("demo", demo)
        every { visit.player.world.name } returns "world_nether"
        val locked = visit.click("kettle", demo)
        locked.buttons.isEmpty() shouldBe true
        for (station in BrewStation.entries) locked.contents() shouldContain "${station.price}💰"
        inspect("other-world", locked)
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
}

private class BrewVisit(val player: Player = reader()) {
    val dialogs = mockk<PaperDialogRuntime>()
    private val context = mockk<PaperDialogClickContext>()
    private val pages = mutableListOf<PaperDialogScreen>()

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

private fun inspect(name: String, screen: PaperDialogScreen) {
    screen.exitButton shouldBe null
    screen.canCloseWithEscape shouldBe true
    screen.body.all { it.width <= 300 } shouldBe true
    screen.body.any { "arc:dialog_panel_" in gson.serialize(it.text) } shouldBe true
    screen.buttons.chunked(screen.columns).forEach { row ->
        row.size shouldBe screen.columns
        (row.sumOf { it.width } + (row.size - 1) * 2 <= 300) shouldBe true
    }
    screen.buttons.forEach { button ->
        button.closeDialogBeforeAction shouldBe (button.id.value == "start")
        plain(button.tooltip).isNotBlank() shouldBe true
        gson.serialize(button.label).split("arc:dialog_button_icons").size shouldBe 2
    }
    exportGardenDialog("brew-$name", screen)
}

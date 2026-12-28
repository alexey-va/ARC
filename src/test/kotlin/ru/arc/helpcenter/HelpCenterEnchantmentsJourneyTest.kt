package ru.arc.helpcenter

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import ru.arc.config.ConfigManager
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

class HelpCenterEnchantmentsJourneyTest {
    private lateinit var paper: MockBukkitTestRuntime
    private lateinit var player: Player
    private lateinit var navigation: HelpCenterNavigation
    private lateinit var controller: HelpCenterEnchantmentsController
    private lateinit var screen: PaperDialogScreen
    private lateinit var directory: Path
    private var canPurchase = true
    private var fixtureGroup = "UNIQUE"
    private var purchaseReturn: (() -> Unit)? = null
    private val executed = mutableListOf<String>()
    private val purchases = mutableListOf<String>()

    @BeforeEach
    fun setup() {
        fixtureGroup = "UNIQUE"
        paper = MockBukkitTestRuntime.open()
        val plugin = paper.createSimplePlugin("EnchantmentsJourneyTest")
        Tasks.install(BukkitTaskScheduler(plugin))
        player = paper.addPlayer("Viewer")
        ConfigManager.clear()
        directory = Files.createTempDirectory("enchantments-journey")
        navigation = HelpCenterNavigation(plugin)

        controller = HelpCenterEnchantmentsController(
            settings = HelpCenterConfig.load(directory).snapshot(),
            guide = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot(),
            navigation = navigation,
            show = { _, value -> screen = value },
            executeInventory = { _, command -> executed += command; true },
            catalog = { fixtureCatalog(fixtureGroup) },
            canPurchase = { _, _ -> canPurchase },
            openPurchase = { _, id, returnTo -> purchases += id; purchaseReturn = returnTo; true },
            acquisition = { CompletableFuture.completedFuture(HelpCenterEnchantmentAcquisition(listOf(
                HelpCenterEnchantmentSourceFact("natural-books", mapOf("kill" to "0,2", "fishing" to "0,5", "worlds" to "Survival")),
                HelpCenterEnchantmentSourceFact("natural-dust", mapOf("kill" to "0,8", "fishing" to "1,5", "worlds" to "Survival", "min" to "1", "max" to "15")),
            ))) },
        )
    }

    @AfterEach
    fun cleanup() {
        controller.close()
        navigation.close()
        Tasks.reset()
        ConfigManager.clear()
        paper.close()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun `overview explains book use and opens both non-purchase services`() {
        open()

        assertEquals(
            listOf("equipment", "search", "special", "acquisition", "enchanter", "recycle", "alchemy"),
            screen.buttons.map { it.id.value },
        )
        assertEquals(2, screen.columns)
        assertTrue(body().contains("AE"))
        assertTrue(body().contains("Успех и риск разрушения указаны на книге"))
        assertTrue(body().contains("Белый свиток защищает предмет при неудаче"))

        click("recycle")
        click("alchemy")
        assertEquals(listOf("tinkerer", "alchemist"), executed)
    }

    @Test
    fun `detail table shows catalogue values and selected-enchantment purchase returns to detail`() {
        openDetail()

        assertEquals("help.enchantments.details", screen.id)
        assertTrue(body().contains("Необычная"), body())
        assertTrue(body().contains("4"))
        assertTrue(body().contains("Мечи, Трезубцы"))
        assertTrue(body().contains("Эффект на четвёртом уровне"))
        assertTrue(body().contains("книга расходуется"))
        assertEquals(listOf("purchase_book", "acquisition"), screen.buttons.map { it.id.value })

        click("purchase_book")
        assertEquals(listOf("aquatic_grip"), purchases)
        assertNotNull(purchaseReturn)
        purchaseReturn?.invoke()
        assertEquals("help.enchantments.details", screen.id)
        assertEquals(listOf("purchase_book", "acquisition"), screen.buttons.map { it.id.value })
    }

    @Test
    fun `purchase actions are absent outside spawn and stale random-shop action is rechecked`() {
        canPurchase = false
        open()
        click("acquisition")
        assertFalse(screen.buttons.any { it.id.value == "enchanter" })
        assertTrue(body().contains("Ищите лут в данжах."))
        assertFalse(body().contains("%"))

        openDetail()
        assertTrue(body().contains("Купить книгу можно у зачарователя на спавне"))
        assertFalse(screen.buttons.any { it.id.value == "purchase_book" })

        canPurchase = true
        open()
        assertTrue(screen.buttons.any { it.id.value == "enchanter" })
        click("acquisition")
        assertFalse(screen.buttons.any { it.id.value == "enchanter" })
        assertEquals(listOf("boxes"), screen.buttons.map { it.id.value })
        click("back")
        canPurchase = false
        click("enchanter")
        assertTrue(executed.isEmpty())
        assertFalse(screen.buttons.any { it.id.value == "enchanter" })

        canPurchase = true
        open()
        click("enchanter")
        assertEquals(listOf("enchanter"), executed)
    }

    @Test
    fun `fabled detail links to current acquisition instead of claiming an exclusive source`() {
        fixtureGroup = "FABLED"
        openDetail()

        assertFalse(body().contains("Только зачарователь на спавне"))
        assertTrue(screen.buttons.any { it.id.value == "acquisition" })
        click("acquisition")
        assertEquals("help.enchantments.acquisition", screen.id)
    }

    @Test
    fun `tinkerer source leads before conversion parameters and reuses the inventory service`() {
        controller.close()
        controller = HelpCenterEnchantmentsController(
            settings = HelpCenterConfig.load(directory).snapshot(),
            guide = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot(),
            navigation = navigation,
            show = { _, value -> screen = value },
            executeInventory = { _, command -> executed += command; true },
            acquisition = { CompletableFuture.completedFuture(HelpCenterEnchantmentAcquisition(listOf(
                HelpCenterEnchantmentSourceFact("unavailable", mapOf("source" to "external-sources")),
                HelpCenterEnchantmentSourceFact("secret-result", mapOf("group" to "SIMPLE", "magic" to "22", "mystery" to "78", "min" to "1", "max" to "14")),
                HelpCenterEnchantmentSourceFact("tinkerer-source", mapOf("input" to "1", "output" to "1")),
                HelpCenterEnchantmentSourceFact("denizen-monsters", mapOf("base" to "2", "cap" to "5", "health" to "20", "end" to "0,2", "spawner" to "0,15", "world" to "spawn_end", "cooldown" to "1s")),
            ))) },
        )
        controller.openTopic(player, HelpCenterEnchantmentGuideTopic.SECRET_DUST) {}
        click("sources")
        assertTrue(body().indexOf("Тинкер") < body().indexOf("Магическая пыль"), body())
        assertTrue(body().contains("Магическая пыль"), body())
        assertTrue(body().contains("один расчёт за 1 с."), body())
        assertFalse(body().contains("1s с"))
        assertFalse(body().contains("spawn_end"))
        assertTrue(body().contains("Для эндерменов в Краю"))
        assertFalse(body().contains("недоступны"), body())
        assertFalse(screen.buttons.any { it.id.value == "next" })
        click("tinkerer")
        assertEquals(listOf("tinkerer"), executed)
    }

    @Test
    fun `representative long usage and dynamic source cards export their actual decorated components`() {
        var boxSourceAvailable = true
        canPurchase = true
        controller.close()
        controller = HelpCenterEnchantmentsController(
            settings = HelpCenterConfig.load(directory).snapshot().copy(decorationFont = "arc:dialog_ui"),
            guide = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot(),
            navigation = navigation,
            show = { _, value -> screen = value },
            executeInventory = { _, _ -> true },
            catalog = { fixtureCatalog() },
            canPurchase = { _, _ -> canPurchase },
            acquisition = { topicId -> CompletableFuture.completedFuture(if (topicId == "ae_lootbox_enchanted") HelpCenterEnchantmentAcquisition(listOf(
                HelpCenterEnchantmentSourceFact("scope", mapOf("server" to "survival")),
                HelpCenterEnchantmentSourceFact("box-rolls", mapOf("min" to "2", "max" to "3", "pool" to "ae_enchanted")),
                HelpCenterEnchantmentSourceFact("pool-source", mapOf("pool" to "private_recipe", "per_roll" to "5,7", "amount" to "1")),
                HelpCenterEnchantmentSourceFact("no-drop"),
                HelpCenterEnchantmentSourceFact("unavailable", mapOf("source" to "cmi-kits")),
                if (boxSourceAvailable) HelpCenterEnchantmentSourceFact("crate-source", mapOf(
                    "source" to "case_daily", "crate" to "Ежедневный тайник", "item" to "ae_lootbox_enchanted", "chance" to "5,7", "amount" to "1",
                )) else HelpCenterEnchantmentSourceFact("unavailable", mapOf("source" to "crate-rewards")),
            ) + if (boxSourceAvailable) listOf(
                HelpCenterEnchantmentSourceFact("box-content", mapOf("item" to "random_book", "per_roll" to "100", "amount" to "1", "group" to "random")),
            ) else listOf("SIMPLE" to "50", "UNIQUE" to "15", "ELITE" to "14", "ULTIMATE" to "9", "LEGENDARY" to "9", "FABLED" to "3").map { (group, chance) ->
                HelpCenterEnchantmentSourceFact("box-content", mapOf("item" to "random_book", "per_roll" to chance, "amount" to "1", "group" to group))
            }) else HelpCenterEnchantmentAcquisition(
                facts = listOf(
                    HelpCenterEnchantmentSourceFact("scope", mapOf("server" to "survival")),
                    HelpCenterEnchantmentSourceFact("pool-item", mapOf("box" to "ae_lootbox", "pool" to "ae", "per_roll" to "3,31", "per_box" to "4,90", "amount" to "1")),
                    HelpCenterEnchantmentSourceFact("pool-item-value", mapOf("box" to "ae_lootbox", "item" to "slotincreaser", "valueKind" to "none", "min" to "", "max" to "", "group" to "random", "level" to "")),
                    HelpCenterEnchantmentSourceFact("slot-settings", mapOf("base" to "7", "max" to "11", "increment" to "1")),
                    HelpCenterEnchantmentSourceFact("unavailable", mapOf("source" to "ae-native")),
                ),
                relatedTopics = listOf("ae_lootbox"),
            )) },
        )
        val screens = linkedMapOf<String, PaperDialogScreen>()
        controller.openTopic(player, HelpCenterEnchantmentGuideTopic.ENCHANTED_BOX) {}
        click("sources")
        screens["ae-enchanted-box-synthetic-source"] = screen
        val boxSources = body()
        assertTrue(boxSources.contains("Ежедневный тайник"), boxSources)
        assertTrue(boxSources.contains("Шанс одного розыгрыша этой награды: 5,7%"), boxSources)
        assertTrue(boxSources.indexOf("Кейс") < boxSources.indexOf("Содержимое и параметры"), boxSources)
        assertTrue(boxSources.contains("2–3 независимых наград"), boxSources)
        assertTrue(boxSources.contains("Шанс за одну награду: 100%"), boxSources)
        assertFalse(boxSources.contains("Способ получения пока не указан"), boxSources)
        assertFalse(boxSources.contains("не удалось загрузить"), boxSources)
        listOf("Вы на сервере", "survival", "private_recipe", "ae_enchanted", "cmi-kits", "crate-rewards").forEach {
            assertFalse(boxSources.contains(it), boxSources)
        }

        boxSourceAvailable = false
        controller.openTopic(player, HelpCenterEnchantmentGuideTopic.ENCHANTED_BOX) {}
        click("sources")
        screens["ae-enchanted-box-source-unavailable"] = screen
        assertTrue(body().contains("Способы получения пока не удалось загрузить."), body())
        assertTrue(body().indexOf("не удалось загрузить") < body().indexOf("Содержимое и параметры"), body())
        assertTrue(body().contains("2–3 независимых наград"), body())
        assertTrue(body().contains("Шанс за одну награду: 50%"), body())
        assertTrue(body().contains("Редкость: Обычная"), body())
        assertFalse(body().contains("Тайники с ключами"), body())
        assertFalse(body().contains("нулевой шанс"), body())
        assertTrue(screen.buttons.any { it.id.value == "next" })
        click("next")
        screens["ae-enchanted-box-contents-2"] = screen
        listOf("15%", "14%", "9%", "Необычная", "Редкая", "Эпическая").forEach { assertTrue(body().contains(it), body()) }
        click("next")
        screens["ae-enchanted-box-contents-3"] = screen
        listOf("9%", "3%", "Легендарная", "Мифическая").forEach { assertTrue(body().contains(it), body()) }
        assertFalse(screen.buttons.any { it.id.value == "next" })

        controller.openTopic(player, HelpCenterEnchantmentGuideTopic.TOOL_ORB) {}
        screens["ae-orb-usage"] = screen
        assertFalse(screen.buttons.single { it.id.value == "sources" }.closeDialogBeforeAction)
        controller.openTopic(player, HelpCenterEnchantmentGuideTopic.SLOT_INCREASER) {}
        screens["ae-slot-usage"] = screen
        click("sources")
        screens["ae-slot-sources"] = screen
        assertTrue(body().contains("3,31%"), body())
        assertTrue(body().contains("11"), body())
        assertFalse(body().contains("недоступны"), body())
        assertFalse(screen.buttons.any { it.id.value == "next" })

        controller.open(player) {}
        screens["ae-overview"] = screen
        click("acquisition")
        screens["ae-acquisition"] = screen
        assertTrue(body().contains("Ищите лут в данжах."), body())
        assertEquals(listOf("boxes"), screen.buttons.map { it.id.value })
        click("boxes")
        screens["ae-boxes-catalog"] = screen
        assertEquals("help.enchantments.boxes", screen.id)
        assertEquals(5, screen.buttons.size)
        assertEquals(HelpCenterEnchantmentGuideTopic.entries.filter { it.container }.map { "item_${it.id}" }, screen.buttons.map { it.id.value })
        click("back")
        assertEquals("help.enchantments.acquisition", screen.id)
        assertTrue(body().contains("Ищите лут в данжах."), body())

        controller.openTopic(player, HelpCenterEnchantmentGuideTopic.BASE_BOX) {}
        click("sources")
        screens["ae-discovery-summary"] = screen
        assertTrue(body().contains("Ищите тайники на поверхности."), body())
        for (id in listOf("ae-acquisition", "ae-discovery-summary")) {
            val view = screens.getValue(id)
            val panel = view.body.single()
            assertEquals(300, panel.width)
            val paragraphs = plain(panel.text).replace(Regex("\\p{Co}"), "").trim().split(Regex("\\n\\s*\\n"))
            assertEquals(3, paragraphs.size, paragraphs.toString())
            val lines = paragraphs.flatMap { it.lines() }.map { it.trim() }
            assertEquals(5, lines.size, lines.toString())
            assertEquals("Копайте руду или собирайте урожай.", lines[1])
            assertEquals("Рядом может появиться шкатулка.", lines[2])
            assertEquals("Убивайте монстров.", lines[3])
            assertEquals("Мобы из спавнеров не считаются.", lines[4])
            assertFalse(lines.any { "%" in it || "чанк" in it || "попыт" in it })
            assertFalse(view.buttons.any { it.id.value in setOf("next", "previous") })
        }

        val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
        val gson = GsonComponentSerializer.gson()
        fun export(serialize: (Component) -> Any): Map<String, Any> = screens.mapValues { (_, view) -> mapOf(
            "title" to serialize(view.title), "columns" to view.columns,
            "body" to view.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
            "inputs" to emptyList<Any>(),
            "buttons" to view.buttons.map { mapOf("id" to it.id.value, "text" to serialize(it.label), "tooltip" to serialize(it.tooltip), "width" to it.width) },
            "exit" to view.exitButton?.let { mapOf("text" to serialize(it.label), "width" to it.width) },
        ) }
        val output = Path.of("build/reports/ae-help-preview")
        Files.createDirectories(output)
        val json = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()
        Files.writeString(output.resolve("content.json"), json.toJson(export(legacy::serialize)))
        Files.writeString(output.resolve("components.json"), json.toJson(export { JsonParser.parseString(gson.serialize(it)) }))
    }

    private fun open() = controller.open(player) {}

    private fun openDetail() {
        open()
        click("equipment")
        click("equip_${HelpCenterEnchantmentsEquipment.SWORD.ordinal}")
        click("enchant_0")
    }

    private fun click(id: String, input: String = "") {
        val context = mockk<PaperDialogClickContext>()
        every { context.text(any()) } returns input
        (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }.onClick.handle(context)
        paper.performTicks(2)
    }

    private fun body() = screen.body.joinToString("\n") { plain(it.text) }

    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)

    private fun fixtureCatalog(group: String = "UNIQUE"): HelpCenterEnchantmentsCatalog {
        val entry = HelpCenterEnchantmentsCatalog.fromApiData(
            id = "aquatic_grip",
            displayLore = listOf("Акватический хват IV"),
            description = "Улучшает дыхание под водой.",
            maxLevelDescription = "Эффект на четвёртом уровне: дыхание заметно дольше.",
            materials = setOf("DIAMOND_SWORD", "TRIDENT"),
            group = group,
            maxLevel = 4,
            baseDisplayName = "<#d6a5ff>%group-color%Акватический хват",
        )
        return HelpCenterEnchantmentsCatalog(available = true, entries = listOf(entry))
    }
}

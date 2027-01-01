package ru.arc.helpcenter

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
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
import ru.arc.gui.ArcDialogPresentation
import ru.arc.ui.MenuControls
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
    private var randomReturn: (() -> Unit)? = null
    private var randomOpens = 0
    private var randomAvailable = true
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
            openRandomShop = { _, returnTo -> randomOpens++; randomReturn = returnTo; randomAvailable },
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
            listOf("search", "enchanter", "special", "acquisition", "recycle", "alchemy"),
            screen.buttons.map { it.id.value },
        )
        assertEquals(2, screen.columns)
        assertEquals(5, body().lines().size)
        assertTrue(body().contains("Шанс успеха и риск разрушения — на книге"))
        assertTrue(body().contains("Белый свиток защищает вещь при неудаче"))
        assertTrue(body().contains("Книга расходуется"))
        assertEquals("Случайная книга ›", plain(screen.buttons.single { it.id.value == "enchanter" }.label))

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
        assertEquals(1, randomOpens)
        assertTrue(executed.isEmpty())
        val original = screen
        randomReturn!!.invoke()
        assertTrue(original !== screen)
        assertEquals("help.enchantments", screen.id)
        randomAvailable = false
        val beforeFailure = screen
        click("enchanter")
        assertTrue(beforeFailure !== screen)
        assertEquals("help.enchantments", screen.id)
        assertEquals(2, randomOpens)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `direct book entry resolves the AE id without case sensitivity and links to the catalogue`() {
        controller.openEntry(player, "AQUATIC_GRIP") {}
        assertEquals("help.enchantments.details.direct", screen.id)
        assertEquals("Акватический хват", plain(screen.title))
        click("catalog")
        assertEquals("help.enchantments", screen.id)
        click("search")
        click("enchant_0")
        assertEquals("help.enchantments.details", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "catalog" })
        click("back")
        assertEquals("help.enchantments.results", screen.id)
        controller.openEntry(player, "missing") {}
        assertEquals("help.enchantments", screen.id)
    }

    @Test
    fun `filter cancellation through the registered reopener restores pending text`() {
        open()
        click("search")
        val resumeSearch = requireNotNull(navigation.returnTarget(player))
        click("equipment", "дыхание")
        assertEquals("help.enchantments.equipment", screen.id)
        resumeSearch()
        assertEquals("дыхание", screen.inputs.single().initial)
        assertTrue(screen.buttons.any { it.id.value == "enchant_0" })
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
            catalog = { previewCatalog() },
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
        val boxSources = flattenedBody()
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
        assertTrue(flattenedBody().contains("2–3 независимых наград"), body())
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
        click("search")
        screens["ae-search"] = screen
        click("next")
        screens["ae-search-page-2"] = screen
        click("equipment", "Вечный")
        screens["ae-equipment"] = screen
        click("next")
        screens["ae-equipment-page-2"] = screen
        click("previous")
        click("equip_0")
        screens["ae-search-eternal"] = screen
        click("enchant_0")
        screens["ae-details"] = screen
        click("back")
        click("equipment", "Вечный")
        click("equip_5")
        screens["ae-search-filtered"] = screen
        click("search_submit", "Только для лука")
        screens["ae-search-empty"] = screen
        controller.open(player) {}
        click("special")
        screens["ae-special"] = screen
        click("next")
        screens["ae-special-page-2"] = screen
        canPurchase = false
        controller.open(player) {}
        screens["ae-overview-survival"] = screen
        canPurchase = true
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
        assertTrue(body().contains("На поверхности нажмите ПКМ по шкатулке."), body())
        for (id in listOf("ae-acquisition", "ae-discovery-summary")) {
            val view = screens.getValue(id)
            val panel = view.body.single()
            assertEquals(300, panel.width)
            val paragraphs = plain(panel.text).replace(Regex("\\p{Co}"), "").trim().split(Regex("\\n\\s*\\n"))
            assertEquals(3, paragraphs.size, paragraphs.toString())
            val lines = paragraphs.flatMap { it.lines() }.map { it.trim() }
            assertEquals(listOf(
                "Добывайте камень и руду киркой.",
                "Собирайте спелый урожай вручную.",
                "Сломайте блок, где видна шкатулка.",
                "Убивайте монстров.",
                "Мобы из спавнеров не считаются.",
            ), lines.drop(1))
            assertFalse(lines.any { "%" in it || "чанк" in it || "попыт" in it })
            assertFalse(view.buttons.any { it.id.value in setOf("next", "previous") })
        }

        val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
        val gson = GsonComponentSerializer.gson()
        val presentation = ArcDialogPresentation("arc:dialog_ui")
        val prepared = screens.mapValues { (_, raw) -> MenuControls.decorate(presentation.screen(raw, footerIsBack = true)) }
        val collect = prepared.getValue("ae-discovery-summary").body.single().text
            .iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TranslatableComponent>()
            .single { it.key() == "arc.ui.control.rmb" }
        assertEquals("ПКМ", collect.fallback())
        val eternal = prepared.getValue("ae-search-eternal")
        assertEquals(2, eternal.columns)
        assertEquals(
            listOf("search_submit", "equipment", "enchant_0", "enchant_1", "enchant_2", "fill_end"),
            eternal.buttons.map { it.id.value },
        )
        prepared.forEach { (key, view) ->
            assertTrue(view.body.all { it.width <= 300 } && view.inputs.all { it.width <= 300 }, key)
            assertEquals(0, view.buttons.size % view.columns, key)
            view.buttons.forEach { action ->
                val id = action.id.value
                assertTrue(action.width * view.columns + (view.columns - 1) * 2 <= 300, "$key $id")
                if (id == "fill_end") {
                    assertTrue(plain(action.label).contains(Character.toString(0xF9091)), key)
                    assertEquals(Component.empty(), action.tooltip, key)
                } else {
                    val icons = action.label.iterable(ComponentIteratorType.DEPTH_FIRST)
                        .count { it.font()?.asString() == "arc:dialog_button_icons" }
                    assertEquals(1, icons, "$key $id")
                }
            }
            // The native 320×240 GUI reserves 33px for the title and another 33px for its footer.
            val rows = view.buttons.size / view.columns
            val used = view.body.sumOf { plain(it.text).lines().size * 9 + 8 + 10 } +
                view.inputs.size * (33 + 10) + if (rows == 0) -10 else rows * 22 - 2
            assertTrue(used <= 174, "$key uses $used GUI px")
        }
        fun export(serialize: (Component) -> Any): Map<String, Any> = prepared.mapValues { (_, view) -> mapOf(
            "title" to serialize(view.title), "columns" to view.columns,
            "body" to view.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
            "inputs" to view.inputs.map { mapOf("id" to it.id.value, "label" to serialize(it.label), "initial" to it.initial, "width" to it.width) },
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
        click("search")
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

    private fun flattenedBody() = body().replace(Regex("\\p{Co}"), "").replace(Regex("\\s+"), " ")

    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)

    private fun previewCatalog(): HelpCenterEnchantmentsCatalog {
        fun book(id: String, name: String, materials: Set<String>, description: String, group: String = "FABLED", level: Int = 1) =
            HelpCenterEnchantmentsCatalog.fromApiData(id, listOf(name), description, description, materials, group, level,
                baseDisplayName = "&f\uE184 %group-color%$name")
        val armor = setOf("DIAMOND_HELMET", "DIAMOND_CHESTPLATE", "DIAMOND_LEGGINGS", "DIAMOND_BOOTS")
        val tools = setOf("DIAMOND_AXE", "DIAMOND_PICKAXE", "DIAMOND_SHOVEL", "DIAMOND_HOE")
        val names = listOf("Автоплавка", "Ангельский", "Бегун", "Бессмертие", "Благословение", "Блок", "Броня", "Буря",
            "Вакуум", "Вампир", "Взрыв", "Водяное дыхание", "Возмездие", "Воронка", "Защита", "Зоркость", "Исцеление")
        return HelpCenterEnchantmentsCatalog(true, names.mapIndexed { index, name ->
            book("fixture_$index", name, armor, "Описание эффекта.")
        } + listOf(
            book("immortal", "Вечный", armor, "Шанс восстановить прочность брони при получении урона.", level = 4),
            book("abiding", "Вечный", setOf("DIAMOND_SWORD", "BOW"), "Делает предмет неломаемым.", "LEGENDARY"),
            book("unbreakable", "Вечный", tools, "Делает предмет неломаемым."),
        ))
    }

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

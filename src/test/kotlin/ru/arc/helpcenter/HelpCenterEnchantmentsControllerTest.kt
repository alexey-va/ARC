package ru.arc.helpcenter

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
import java.util.concurrent.CompletableFuture

class HelpCenterEnchantmentsControllerTest {
    private lateinit var paper: MockBukkitTestRuntime
    private lateinit var player: Player
    private lateinit var controller: HelpCenterController
    private lateinit var screen: PaperDialogScreen
    private var screenDisplays = 0
    private lateinit var inventoryReturn: HelpCenterInventoryReturnRuntime
    private lateinit var fixtureCatalog: HelpCenterEnchantmentsCatalog
    private val executed = mutableListOf<String>()
    private val directory = Files.createTempDirectory("enchantments-controller")
    private var sourceResult = CompletableFuture.completedFuture(sourceReport("3,31"))

    @BeforeEach
    fun setup() {
        paper = MockBukkitTestRuntime.open()
        val plugin = paper.createSimplePlugin("EnchantmentsControllerTest")
        Tasks.install(BukkitTaskScheduler(plugin))
        player = paper.addPlayer("Viewer")
        ConfigManager.clear()

        val gateway = mockk<HelpCenterGateway>()
        every { gateway.serverName } returns "survival"
        every { gateway.features() } returns HelpCenterFeature.entries.toSet()
        every { gateway.execute(player, any()) } answers {
            executed += secondArg<String>()
            player.openInventory(Bukkit.createInventory(null, 9))
            true
        }

        inventoryReturn = HelpCenterInventoryReturnRuntime(plugin, returnOnClose = { true })
        val navigation = HelpCenterNavigation(plugin, inventoryReturn::cancel)
        fixtureCatalog = HelpCenterEnchantmentsCatalog(
            available = true,
            entries = (1..9).map { number ->
                enchantment(
                    id = "sword_$number",
                    name = "Меч %02d".format(number),
                    material = "DIAMOND_SWORD",
                    description = "Описание меча $number",
                )
            } + enchantment(
                id = "axe",
                name = "Топор",
                material = "DIAMOND_AXE",
                description = "Поджигает цель",
            ),
        )

        controller = HelpCenterController(
            settings = HelpCenterConfig.load(directory).snapshot(),
            gateway = gateway,
            openLands = {},
            inventoryReturn = inventoryReturn,
            inviteToLand = { _, _ -> },
            navigation = navigation,
            showDialog = { _, value ->
                screen = value
                screenDisplays++
            },
            closeDialog = {},
            enchantmentsGuide = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot(),
            enchantmentsCatalog = { fixtureCatalog },
            enchantmentAcquisition = { sourceResult },
        )
    }

    @AfterEach
    fun cleanup() {
        controller.close()
        Tasks.reset()
        ConfigManager.clear()
        paper.close()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun `spears show all thirteen compatible enchantments across pages and preserve navigation`() {
        val ids = listOf(
            "forcefield", "berserk", "ravenous", "permafrost", "blind", "poison", "infernal",
            "vampire", "iceaspect", "lifesteal", "disarm", "strife", "magnet",
        ).sorted()
        val materials = setOf(
            "WOODEN_SPEAR", "STONE_SPEAR", "COPPER_SPEAR", "IRON_SPEAR",
            "GOLDEN_SPEAR", "DIAMOND_SPEAR", "NETHERITE_SPEAR",
            "DIAMOND_SWORD", "DIAMOND_AXE", "TRIDENT",
        )
        fixtureCatalog = HelpCenterEnchantmentsCatalog(
            available = true,
            entries = ids.map { id ->
                HelpCenterEnchantmentsCatalog.fromApiData(
                    id = id,
                    displayLore = listOf(id),
                    description = "Описание $id",
                    maxLevelDescription = "Описание $id",
                    materials = materials,
                    group = "SIMPLE",
                    maxLevel = 3,
                )
            } + enchantment("bow_only", "Только лук", "BOW", "Для лука"),
        )

        open()
        click("search")
        click("equipment")
        val equipmentButtons = screen.buttons.map { it.id.value }
        val spearButton = screen.buttons.single { plain(it.label) == "Копья ›" }
        spearButton.label.color()?.value() shouldBe 0xffb277
        assertEquals(2, screen.columns)
        assertEquals(10, equipmentButtons.count { it.startsWith("equip_") })
        click("next")
        assertTrue(body().contains("Страница 2/2"))
        assertEquals(
            listOf("Кирки", "Лопаты", "Мотыги", "Удочки", "Луки", "Арбалеты", "Щиты", "Элитры", "Прочие предметы"),
            screen.buttons.filter { it.id.value.startsWith("equip_") }.map { plain(it.label).removeSuffix(" ›") },
        )
        click("previous")
        assertEquals(equipmentButtons, screen.buttons.map { it.id.value })
        click(spearButton.id.value)

        assertEquals("help.enchantments.results", screen.id)
        assertTrue(searchSummary().contains("Найдено 13"))
        assertTrue(searchSummary().contains("Страница 1/2"))
        assertEquals(ids.take(8), results())
        click("next")
        assertTrue(searchSummary().contains("Страница 2/2"))
        assertEquals(ids.drop(8), results())
        assertFalse(screen.buttons.any { it.id.value == "next" })
        click("enchant_4")
        assertEquals("help.enchantments.details", screen.id)
        assertEquals(ids.last(), plain(screen.title))
        listOf("Мечи", "Топоры", "Трезубцы", "Копья").forEach { assertTrue(body().contains(it), body()) }
        click("back")
        assertTrue(searchSummary().contains("Страница 2/2"))
        assertEquals(ids.drop(8), results())
        click("previous")
        assertEquals(ids.take(8), results())
        click("back")
        assertEquals("help.enchantments", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "equipment" })
    }

    @Test
    fun `equipment filter keeps its page when returning from enchantment details`() {
        open()
        click("search")
        click("equipment")
        click("equip_${HelpCenterEnchantmentsEquipment.SWORD.ordinal}")
        assertEquals("help.enchantments.results", screen.id)
        assertTrue(searchSummary().contains("Найдено 9"))

        click("next")
        assertTrue(searchSummary().contains("Страница 2/2"))
        assertEquals(listOf("search_submit", "equipment", "enchant_0", "previous"), screen.buttons.map { it.id.value })
        assertEquals("Меч 09 ›", plain(screen.buttons.single { it.id.value == "enchant_0" }.label))

        click("enchant_0")
        assertEquals("help.enchantments.details", screen.id)
        assertTrue(body().contains("Описание меча 9"))
        click("back")

        assertEquals("help.enchantments.results", screen.id)
        assertTrue(searchSummary().contains("Найдено 9"))
        assertTrue(searchSummary().contains("Страница 2/2"))
        assertEquals(listOf("search_submit", "equipment", "enchant_0", "previous"), screen.buttons.map { it.id.value })
        assertEquals("Меч 09 ›", plain(screen.buttons.single { it.id.value == "enchant_0" }.label))
    }

    @Test
    fun `search input filters the catalogue when submitted`() {
        open()
        click("search")
        assertEquals("help.enchantments.results", screen.id)
        assertEquals("", screen.inputs.single().initial)

        click("search_submit", "Поджигает")

        assertTrue(searchSummary().contains("Найдено 1"))
        assertEquals(listOf("search_submit", "equipment", "enchant_0"), screen.buttons.map { it.id.value })
        assertEquals("Топор ›", plain(screen.buttons.single { it.id.value == "enchant_0" }.label))
        assertFalse(screen.buttons.any { it.id.value == "enchant_1" })
    }

    @Test
    fun `equipment keeps unsubmitted search text and resetting it preserves the query`() {
        open()
        assertFalse(screen.buttons.any { it.id.value == "equipment" })
        click("search")
        click("equipment", "Поджигает")
        click("equip_5")
        assertEquals("Мечи", plain(screen.title))
        assertEquals("Поджигает", screen.inputs.single().initial)
        assertTrue(results().isEmpty())
        assertTrue(body().contains("Все предметы"))
        click("equipment", "Поджигает")
        assertEquals("✔ Мечи", plain(screen.buttons.single { it.id.value == "equip_5" }.label))
        click("next")
        click("previous")
        click("equip_0")
        assertEquals("Поджигает", screen.inputs.single().initial)
        assertEquals(listOf("Топор"), results())
        click("equipment", "Меч 06")
        click("back")
        assertEquals("Меч 06", screen.inputs.single().initial)
        assertEquals(listOf("Меч 06"), results())
    }

    @Test
    fun `all three Eternal books keep distinct labels after filtering and open their own detail`() {
        fun book(id: String, vararg materials: String) = HelpCenterEnchantmentsCatalog.fromApiData(
            id, listOf("Вечный"), "Эффект $id", "Эффект $id", materials.toSet(), "FABLED", 1,
            baseDisplayName = "&f\uE184 %group-color%Вечный",
        )
        fixtureCatalog = HelpCenterEnchantmentsCatalog(true, listOf(
            book("immortal", "IRON_HELMET", "DIAMOND_BOOTS"),
            book("abiding", "DIAMOND_SWORD", "BOW"),
            book("unbreakable", "STONE_PICKAXE", "IRON_AXE"),
        ))
        open()
        click("search")
        click("search_submit", "Вечный")
        val expected = listOf("Вечный · мечи, луки", "Вечный · броня", "Вечный · инструмент")
        assertEquals(expected, results())
        assertEquals(2, screen.columns)
        listOf("abiding", "immortal", "unbreakable").forEachIndexed { index, id ->
            click("enchant_$index")
            assertEquals("Вечный", plain(screen.title))
            assertTrue(body().contains("Эффект $id"))
            click("back")
            assertEquals("Вечный", screen.inputs.single().initial)
            assertEquals(expected, results())
        }
        click("equipment", "Вечный")
        click("equip_5")
        assertEquals(listOf(expected.first()), results())
        assertTrue(fixtureCatalog.entries.all { it.name == "\uE184 Вечный" })
    }

    @Test
    fun `long homonyms across pages keep the equipment and expose the full name on hover and click`() {
        val name = "Кровопускание"
        fixtureCatalog = HelpCenterEnchantmentsCatalog(true, (1..7).map {
            enchantment("short_$it", "Аура $it", "BOW", "Описание $it")
        } + listOf(
            enchantment("first", name, "TRIDENT", "При метании"),
            enchantment("second", name, "DIAMOND_CHESTPLATE", "При получении урона"),
        ))
        open()
        click("search")
        assertEquals(8, results().size)
        assertTrue(results().last().endsWith("… · трезубцы"), results().toString())
        assertTrue(plain(screen.buttons.single { it.id.value == "enchant_7" }.tooltip).contains(name))
        click("next")
        assertEquals(2, screen.columns)
        assertTrue(results().single().endsWith("… · нагрудники"), results().toString())
        click("enchant_0")
        assertEquals(name, plain(screen.title))
        assertTrue(body().contains("При получении урона"))
        click("back")
        assertTrue(searchSummary().contains("Страница 2/2"))
        click("previous")
        assertEquals(8, results().size)
    }

    @Test
    fun `an axe filter still distinguishes player and mob triggers with the same name`() {
        fixtureCatalog = HelpCenterEnchantmentsCatalog(true, listOf(
            enchantment("cleave", "Рассечение", "IRON_AXE", "По игроку"),
            enchantment("ambit", "Рассечение", "IRON_AXE", "По мобу"),
        ))
        open()
        click("search")
        click("equipment", "Рассечение")
        click("equip_6")
        assertEquals(listOf("Рассечение · мобы", "Рассечение · игрок"), results())
    }

    @Test
    fun `special item opens its own card and returns to the item list`() {
        open()
        click("special")
        assertEquals("help.enchantments.special", screen.id)
        assertEquals(10, screen.buttons.count { it.id.value.startsWith("item_") })

        click("item_whitescroll")
        assertEquals("help.enchantments.topic.whitescroll", screen.id)
        assertTrue(body().contains("защитит вещь от разрушения"))
        assertTrue(body().contains("Как использовать"))
        assertTrue(body().contains("ЛКМ"))

        click("back")
        assertEquals("help.enchantments.special", screen.id)
        assertEquals(10, screen.buttons.count { it.id.value.startsWith("item_") })
    }

    @Test
    fun `global search has one direct enchantment destination without guide suffix`() {
        controller.search(player, "зачарование")
        paper.performTicks(2)

        assertEquals(1, screen.buttons.count { it.id.value == "result_enchants" })
        assertFalse(screen.buttons.any { it.id.value == "result_guide_enchants" })
        assertFalse(screen.buttons.any { plain(it.label).contains("· справка") })
        click("result_enchants")
        assertEquals("help.enchantments", screen.id)
    }

    @Test
    fun `colloquial slot sphere search includes the slot increaser`() {
        controller.search(player, "сфера увеличения слотов")
        paper.performTicks(2)
        click("result_ae_slotincreaser")
        assertEquals("help.enchantments.topic.slotincreaser", screen.id)
    }

    @Test
    fun `every individual item and box is searchable and directly opens its own usage page`() {
        val guide = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot()
        HelpCenterEnchantmentGuideTopic.entries.forEach { topic ->
            val label = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(guide.text(topic.labelKey))
            controller.search(player, plain(label))
            paper.performTicks(2)
            click("result_ae_${topic.id}")
            assertEquals("help.enchantments.topic.${topic.id}", screen.id)
            assertTrue(body().contains("Как использовать"), topic.id)
            assertFalse(screen.buttons.single { it.id.value == "sources" }.closeDialogBeforeAction)
        }
    }

    @Test
    fun `special item pagination separates each orb and tracker and preserves the visited page`() {
        open()
        click("special")
        click("next")
        val secondPage = screen.buttons.filter { it.id.value.startsWith("item_") }.map { it.id.value }
        assertEquals(9, secondPage.size)
        assertTrue(secondPage.containsAll(listOf("item_orb_weapon", "item_orb_armor", "item_orb_tool", "item_slotincreaser", "item_fishtrak")))
        click("item_slotincreaser")
        assertTrue(body().contains("Осталось зачарований"))
        click("back")
        assertEquals(secondPage, screen.buttons.filter { it.id.value.startsWith("item_") }.map { it.id.value })
    }

    @Test
    fun `source overview opens all five boxes through one catalogue and restores the original source page`() {
        sourceResult = CompletableFuture() // This short guide must not wait for the reward catalogue.
        open()
        click("acquisition")

        assertEquals(listOf("boxes"), screen.buttons.map { it.id.value })
        assertEquals("Шкатулки ›", plain(screen.buttons.single { it.id.value == "boxes" }.label))
        assertFalse(screen.buttons.single { it.id.value == "boxes" }.closeDialogBeforeAction)
        val originalBody = body()
        val originalButtons = screen.buttons.map { it.id.value }
        assertTrue(originalBody.contains("Ищите лут в данжах."))
        assertTrue(originalBody.contains("Добывайте камень и руду киркой."))
        assertTrue(originalBody.contains("Собирайте спелый урожай вручную."))
        assertTrue(originalBody.contains("Сломайте блок, где видна шкатулка."))
        assertTrue(originalBody.contains("Мобы из спавнеров не считаются."))
        assertFalse(originalBody.contains("%"))
        sourceResult = CompletableFuture.completedFuture(sourceReport("3,31"))
        click("boxes")

        val expected = listOf("ae_lootbox", "ae_lootbox_enchanted", "ae_lootbox_master", "enchant_supply", "enchant_boss_supply")
        assertEquals("help.enchantments.boxes", screen.id)
        assertEquals(expected.map { "item_$it" }, screen.buttons.map { it.id.value })
        // The longest box label is 152 px, wider than half of a 300 px guide.
        assertEquals(1, screen.columns)
        screen.buttons.forEach { button ->
            assertEquals(288, button.width)
            val labelWidth = requireNotNull(ru.arc.paper.menu.DialogTextLayout.naturalWidth(button.label))
            assertTrue(labelWidth <= button.width - 8)
        }
        expected.forEach { topic ->
            click("item_$topic")
            assertEquals("help.enchantments.topic.$topic", screen.id)
            assertTrue(body().contains("Как использовать"))
            click("sources")
            assertEquals("help.enchantments.sources.$topic", screen.id)
            click("back")
            assertEquals("help.enchantments.topic.$topic", screen.id)
            click("back")
            assertEquals("help.enchantments.boxes", screen.id)
            assertEquals(5, screen.buttons.size)
        }

        click("back")
        assertEquals("help.enchantments.acquisition", screen.id)
        assertEquals(originalBody, body())
        assertEquals(originalButtons, screen.buttons.map { it.id.value })
        click("back")
        assertEquals("help.enchantments", screen.id)
    }

    @Test
    fun `source refresh uses new data and late completion cannot replace another page`() {
        controller.search(player, "увеличитель слотов")
        paper.performTicks(2)
        click("result_ae_slotincreaser")
        val pending = CompletableFuture<HelpCenterEnchantmentAcquisition>()
        sourceResult = pending
        click("sources")
        assertTrue(body().contains("Проверяем"))
        click("back")
        pending.complete(sourceReport("3,31"))
        paper.performTicks(2)
        assertEquals("help.enchantments.topic.slotincreaser", screen.id)

        sourceResult = CompletableFuture.completedFuture(sourceReport("7,25"))
        click("sources")
        assertEquals("help.enchantments.sources.slotincreaser", screen.id)
        assertTrue(body().contains("7,25%"), body())
        assertFalse(body().contains("3,31%"))
        assertTrue(body().contains("4,90%"))
        assertFalse(screen.buttons.single { it.id.value == "item_ae_lootbox" }.closeDialogBeforeAction)
        click("item_ae_lootbox")
        assertEquals("help.enchantments.topic.ae_lootbox", screen.id)
        click("back")
        assertEquals("help.enchantments.sources.slotincreaser", screen.id)
    }

    @Test
    fun `each personal chest source is a complete acquisition route with readable odds`() {
        val tiers = HelpCenterEnchantmentSourceFact("personal-loot-tiers", mapOf(
            "item" to "ae_lootbox", "scout" to "0", "hunter" to "3,125", "relic" to "25",
        ))
        val other = HelpCenterEnchantmentSourceFact("personal-loot-other", mapOf("item" to "ae_lootbox", "chance" to "1,5"))
        for (fact in listOf(tiers, other)) {
            open()
            sourceResult = CompletableFuture.completedFuture(HelpCenterEnchantmentAcquisition(listOf(fact)))
            openEnchantedBoxSources()
            val visible = body()
            assertTrue(visible.contains("Таинственная шкатулка чар"), visible)
            assertTrue(visible.contains("при первом открытии"), visible)
            assertFalse(visible.contains("Способ получения пока не указан"))
            assertFalse(visible.contains("ae_lootbox") || visible.contains("<"))
            if (fact == tiers) {
                assertTrue(visible.contains("Ресурсные миры"))
                for (rank in listOf("I — 0%", "II — 3,125%", "III — 25%")) assertTrue(visible.contains(rank), visible)
                assertTrue(visible.contains("У каждого своя добыча"))
            } else {
                assertTrue(visible.contains("вне ресурсных миров"))
                assertTrue(visible.contains("1,5%"))
            }
            click("back")
        }
    }

    @Test
    fun `closing the controller discards an outstanding acquisition result`() {
        controller.search(player, "увеличитель слотов")
        paper.performTicks(2)
        click("result_ae_slotincreaser")
        sourceResult = CompletableFuture()
        click("sources")
        val beforeClose = screenDisplays
        controller.close()
        sourceResult.complete(sourceReport("55"))
        paper.performTicks(2)
        assertEquals(beforeClose, screenDisplays)
    }

    @Test
    fun `kit sources state the access condition for both commands without promising a permission`() {
        sourceResult = CompletableFuture.completedFuture(HelpCenterEnchantmentAcquisition(listOf(
            HelpCenterEnchantmentSourceFact("box-content", mapOf("item" to "slotincreaser", "per_roll" to "3,31", "amount" to "1")),
            HelpCenterEnchantmentSourceFact("cmi-kit-source", mapOf("kit" to "aelootbox", "item" to "ae_lootbox", "amount" to "1", "cooldown" to "24h")),
            HelpCenterEnchantmentSourceFact("gkit-source", mapOf("kit" to "enchant", "amount" to "2", "chance" to "10", "cooldown" to "168h")),
        )))
        open()
        openEnchantedBoxSources()

        val visible = body()
        visible.contains("/kit aelootbox") shouldBe true
        visible.contains("/gkit") shouldBe true
        visible.contains("Отдельный розыгрыш при получении набора: 10%.") shouldBe true
        visible.contains("Интервал: 24 ч") shouldBe true
        visible.contains("Интервал: 168 ч") shouldBe true
        (visible.split("Только при наличии доступа к этому набору").size - 1) shouldBe 2
        (visible.split("могут действовать другие условия").size - 1) shouldBe 2
        (visible.indexOf("Набор чар") < visible.indexOf("Шанс за одну награду")) shouldBe true
        visible.contains("VIP") shouldBe false
        executed.isEmpty() shouldBe true
    }

    @Test
    fun `unavailable sources produce one short message without provider diagnostics or an invented chance`() {
        sourceResult = CompletableFuture.completedFuture(HelpCenterEnchantmentAcquisition(
            listOf("cmi-kits", "ae-gkits", "survival-sources").map {
                HelpCenterEnchantmentSourceFact("unavailable", mapOf("source" to it))
            },
        ))
        open()
        openEnchantedBoxSources()

        body().split("Способы получения пока не удалось загрузить.").size shouldBe 2
        body().contains("Наборы /kit") shouldBe false
        body().contains("Наборы чар /gkit") shouldBe false
        body().contains("Находки на Выживании") shouldBe false
        body().contains("нулевой шанс") shouldBe false
        body().contains("%") shouldBe false
        body().contains("cmi-kits") shouldBe false
        body().contains("ae-gkits") shouldBe false
        body().contains("survival-sources") shouldBe false
    }

    @Test
    fun `known contents do not count as a way to obtain the box and remain visible without acquisition data`() {
        for (unavailable in listOf(false, true)) {
            sourceResult = CompletableFuture.completedFuture(HelpCenterEnchantmentAcquisition(buildList {
                add(HelpCenterEnchantmentSourceFact("scope", mapOf("server" to "survival")))
                add(HelpCenterEnchantmentSourceFact("pool-source", mapOf("pool" to "private_recipe", "per_roll" to "4,2", "amount" to "1")))
                add(HelpCenterEnchantmentSourceFact("box-rolls", mapOf("min" to "2", "max" to "3", "pool" to "ae_enchanted")))
                add(HelpCenterEnchantmentSourceFact("box-content", mapOf("item" to "random_book", "per_roll" to "100", "amount" to "1", "group" to "random")))
                if (unavailable) add(HelpCenterEnchantmentSourceFact("unavailable", mapOf("source" to "crate-rewards")))
            }))
            open()
            openEnchantedBoxSources()

            val visible = body()
            val expected = if (unavailable) "Способы получения пока не удалось загрузить." else "Способ получения пока не указан."
            visible.contains(expected) shouldBe true
            (visible.indexOf(expected) < visible.indexOf("Содержимое и параметры")) shouldBe true
            visible.contains("2–3 независимых наград") shouldBe true
            visible.contains("Случайная книга AE") shouldBe true
            visible.contains("Шанс за одну награду: 100%") shouldBe true
            listOf("survival", "private_recipe", "ae_enchanted", "crate-rewards", "Вы на сервере", "нулевой шанс").forEach {
                visible.contains(it) shouldBe false
            }
            screen.buttons.any { it.id.value == "next" } shouldBe false
        }
    }

    @Test
    fun `recycling inventory bridge returns to the enchantment overview`() {
        open()
        click("recycle")
        assertEquals(listOf("tinkerer"), executed)
        val beforeReturn = screenDisplays

        player.closeInventory()
        paper.performTicks(2)

        assertEquals(beforeReturn + 1, screenDisplays)
        assertEquals("help.enchantments", screen.id)
    }

    private fun openEnchantedBoxSources() {
        click("acquisition")
        click("boxes")
        click("item_ae_lootbox_enchanted")
        click("sources")
    }

    private fun open() = controller.open(player, HelpCenterPage.ENCHANTMENTS)

    private fun click(id: String, input: String = "") {
        val context = mockk<PaperDialogClickContext>()
        every { context.text(any()) } returns input
        (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }.onClick.handle(context)
        paper.performTicks(2)
    }

    private fun searchSummary() = plain(screen.inputs.single().label)

    private fun results() = screen.buttons.filter { it.id.value.startsWith("enchant_") }
        .map { plain(it.label).removeSuffix(" ›") }

    private fun body() = screen.body.joinToString("\n") { plain(it.text) }

    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)

    private fun sourceReport(chance: String) = HelpCenterEnchantmentAcquisition(
        facts = listOf(
            HelpCenterEnchantmentSourceFact("scope", mapOf("server" to "survival")),
            HelpCenterEnchantmentSourceFact("pool-item", mapOf("box" to "ae_lootbox", "pool" to "ae", "per_roll" to chance, "per_box" to "4,90", "amount" to "1")),
            HelpCenterEnchantmentSourceFact("slot-settings", mapOf("base" to "7", "max" to "11", "increment" to "1")),
        ),
        relatedTopics = listOf("ae_lootbox"),
    )

    private fun enchantment(id: String, name: String, material: String, description: String) =
        HelpCenterEnchantmentsCatalog.fromApiData(
            id = id,
            displayLore = listOf(name),
            description = description,
            maxLevelDescription = description,
            materials = setOf(material),
            group = "SIMPLE",
            maxLevel = 3,
        )
}

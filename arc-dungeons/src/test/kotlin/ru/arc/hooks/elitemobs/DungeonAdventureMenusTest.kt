package ru.arc.hooks.elitemobs

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.ServicePriority
import org.bukkit.configuration.file.YamlConfiguration
import ru.arc.dungeons.api.ArcDungeonNavigation
import ru.arc.dungeons.menu.DungeonsMenus
import ru.arc.eliteloot.LostLootModule
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.io.File

class DungeonAdventureMenusTest : FreeSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    fun entry(number: Int, type: String = "OPEN_DUNGEON", name: String = "Пещера $number") = DungeonCatalogEntry(
        id = "dungeon_$number.yml", name = name, type = type, level = number * 5, lowestLevel = number * 5,
        highestLevel = number * 5, description = listOf("Лесные приключения"), difficulties = emptyList(),
        permissionGranted = true, maxPlayers = 5, dynamic = false, availableLevels = emptyList(),
    )

    fun fixture(
        player: Player,
        entries: List<DungeonCatalogEntry>,
        parties: Boolean = true,
        dungeon: EMDungeonQol = mockk(relaxed = true),
        portable: Boolean = false,
    ): Triple<DungeonSaveMenus, DungeonAdventureService, MutableList<PaperDialogScreen>> {
        every { dungeon.portable } returns portable
        every { dungeon.panelView(player) } returns null
        every { dungeon.lastReturn(player) } returns null
        every { dungeon.partiesAvailable() } returns parties
        every { dungeon.spawnTeleportBlockReason(player) } returns null
        val defaults = YamlConfiguration.loadConfiguration(File("src/main/resources/modules/elitemobs.yml"))
        every { dungeon.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, Component>>>()
            val template = defaults.getString("dungeon-qol.${firstArg<String>()}") ?: secondArg<String>()
            MiniMessage.miniMessage().deserialize(template, TagResolver.resolver(values.map { (name, value) -> Placeholder.component(name, value) }))
        }
        val data = mockk<DungeonAdventureService>(relaxed = true)
        every { data.catalog(player) } returns entries
        every { data.combatLevel(player) } returns 40
        every { data.stats(player) } returns listOf(DungeonAdventureValue("combatLevel", "40"), DungeonAdventureValue("score", "1234"), DungeonAdventureValue("activeQuests", "2"))
        every { data.skills(player) } returns listOf("Мечи", "Топоры", "Луки", "Арбалеты", "Трезубцы", "Мотыги", "Броня", "Булавы", "Копья", "Посохи", "Жезлы")
            .mapIndexed { index, name -> DungeonSkillInfo("SKILL_$index", name, 40, 1250, 4000, 0.3125) }
        val progression = mockk<DungeonProgression>(relaxed = true)
        every { dungeon.progression } returns progression
        every { progression.view(player) } answers { DungeonProgressionView(DungeonProgressionAvailability.READY,
            data.skills(player).orEmpty().map { DungeonProgressionSkill(it, null, "Опыт за бой с элитными мобами.") }) }
        val screens = mutableListOf<PaperDialogScreen>()
        val classes = mockk<DungeonClassService>()
        every { classes.view(player) } returns DungeonClassesView(DungeonClassAvailability.LOADING)
        val menus = DungeonSaveMenus(dungeon, crystals = { "27" }, adventure = data, classService = classes,
            readQuests = { _, here -> check(!here); emptyList() }) { _, screen, _ -> screens += screen }
        return Triple(menus, data, screens)
    }

    "Survival has one personal home including guide return and never consults the hosting catalog" {
        val player = paper.addPlayer("traveller")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val (menus, data, screens) = fixture(player, listOf(entry(1)), dungeon = dungeon, portable = true)
        every { data.gear(player) } returns null
        every { data.catalog(player) } throws AssertionError("A local catalog was requested on Survival")
        val navigation = mockk<ArcDungeonNavigation>()
        paper.server.servicesManager.register(ArcDungeonNavigation::class.java, navigation,
            paper.createSimplePlugin("GuildGuide"), ServicePriority.Normal)
        every { navigation.escapeGoesBack(player.uniqueId) } returns true
        var returnFromGuide: Runnable? = null
        every { navigation.openGuide(player, any()) } answers { returnFromGuide = secondArg(); true }
        val click = mockk<PaperDialogClickContext>()
        val plain = PlainTextComponentSerializer.plainText()
        fun home() {
            val screen = screens.last()
            screen.id shouldBe "dungeon.main"
            screen.columns shouldBe 2
            screen.buttons.map { it.id.value } shouldBe listOf(
                "gear", "skills", "classes", "quests", "stats", "lost_loot", "guide", "travel",
            )
            screen.buttons.all { it.width == 230 } shouldBe true
            screen.body.any { plain.serialize(it.text).contains("Гильдии на спавне") } shouldBe true
        }
        fun press(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(click)
        menus.main(player)
        home()
        for ((key, screen) in listOf("gear" to "gear", "skills" to "progression", "classes" to "classes",
            "quests" to "quests", "stats" to "statistics")) {
            press(key)
            screens.last().id shouldBe "dungeon.$screen"
            if (key == "quests") screens.last().buttons.none { it.id.value.startsWith("scope_") } shouldBe true
            requireNotNull(screens.last().exitButton).onClick.handle(click)
            home()
        }
        val before = screens.size
        press("guide")
        requireNotNull(returnFromGuide).run()
        screens.size shouldBe before + 1
        home()
        verify(exactly = 1) { navigation.openGuide(player, any()) }
        io.mockk.mockkObject(LostLootModule) {
            every { LostLootModule.open(player) } returns true
            press("lost_loot")
            verify(exactly = 1) { LostLootModule.open(player) }
        }
        press("travel")
        verify(exactly = 1) { dungeon.action(player, "tp", emptyList()) }
        verify(exactly = 0) { data.catalog(any()); data.enter(any(), any(), any(), any()) }
        every { navigation.escapeGoesBack(player.uniqueId) } returns false
        menus.main(player)
        home()
        screens.last().exitButton?.id?.value shouldBe "close"
    }

    "outside a dungeon personal sections remain usable and local unavailable actions explain their scope" {
        val player = paper.addPlayer("survival-menu")
        val (menus, data, screens) = fixture(player, emptyList(), parties = false)
        val plain = PlainTextComponentSerializer.plainText()
        menus.main(player)
        screens.last().id shouldBe "dungeon.main"
        val main = screens.last()
        main.buttons.none { it.id.value in setOf("catalog", "party", "current", "share") } shouldBe true
        main.body.any { plain.serialize(it.text).contains("Гильдия") } shouldBe true
        menus.catalog(player)
        screens.last().inputs.isEmpty() shouldBe true
        screens.last().buttons.map { it.id.value } shouldBe listOf("travel")
        main.buttons.single { it.id.value == "stats" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.statistics"
        main.buttons.single { it.id.value == "gear" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.gear"
        verify(exactly = 0) { data.enter(any(), any(), any(), any()) }
    }

    "newcomers see Primis only when available and guide failure keeps the menu open" {
        val player = paper.addPlayer("newcomer")
        val primis = entry(1, name = "Примис").copy(id = "primis_adventure.yml", level = 1, lowestLevel = 1, highestLevel = 20)
        val (menus, data, screens) = fixture(player, listOf(primis))
        val plain = PlainTextComponentSerializer.plainText()
        every { data.stats(player) } returns listOf(DungeonAdventureValue("dungeons", "0"))
        menus.main(player)
        val main = screens.last()
        main.columns shouldBe 3
        main.buttons.size shouldBe 12
        main.buttons.all { it.width == 156 } shouldBe true
        main.body.any { plain.serialize(it.text).contains("выберите Примис") } shouldBe true
        main.buttons.single { it.id.value == "guide" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.main"
        plain.serialize(screens.last().body.last().text) shouldBe "Сейчас недоступно"
        every { data.catalog(player) } returns listOf(primis.copy(permissionGranted = false))
        menus.main(player)
        screens.last().body.size shouldBe 1
        every { data.catalog(player) } returns listOf(primis)
        every { data.stats(player) } returns listOf(DungeonAdventureValue("dungeons", "1"))
        menus.main(player)
        screens.last().body.size shouldBe 1
    }

    "sharing belongs to gear and a stale button cannot send a different item" {
        val player = paper.addPlayer("collector")
        val (menus, data, screens) = fixture(player, emptyList())
        every { data.gear(player) } returns null
        val item = ItemStack.of(Material.DIAMOND_SWORD)
        item.editMeta {
            it.displayName(Component.text("Клинок"))
            it.lore(listOf(Component.text("Сталь")))
        }
        player.inventory.setItemInMainHand(item)
        menus.gear(player)
        screens.last().buttons.none { it.id.value == "share" } shouldBe true
        player.addAttachment(paper.createSimplePlugin("SharePermission"), "elitemobs.shareitem", true)
        menus.main(player)
        screens.last().buttons.none { it.id.value == "share" } shouldBe true
        menus.gear(player)
        val share = screens.last().buttons.single { it.id.value == "share" }
        player.inventory.setItemInMainHand(ItemStack.of(Material.STONE))
        share.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.gear"
        screens.last().buttons.none { it.id.value == "share" } shouldBe true
        PlainTextComponentSerializer.plainText().serialize(screens.last().body.last().text).contains("основную руку") shouldBe true
    }

    "native spawn travel rechecks its configured destination when the button is pressed" {
        val player = paper.addPlayer("travel-scope")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.insideInstance(player) } returns false
        every { dungeon.lastReturn(player) } returns null
        every { dungeon.text(any(), any(), *anyVararg()) } answers { MiniMessage.miniMessage().deserialize(secondArg<String>()) }
        every { dungeon.spawnTeleportBlockReason(player) } returns null
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, adventure = mockk(relaxed = true)) { _, screen, _ -> screens += screen }
        menus.travelMenu(player)
        val stale = screens.last().buttons.single { it.id.value == "spawn" }
        every { dungeon.spawnTeleportBlockReason(player) } returns Component.text("Спавн не настроен")
        stale.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.travel"
        val disabled = screens.last().buttons.single { it.id.value == "spawn" }
        disabled.closeDialogBeforeAction shouldBe false
        PlainTextComponentSerializer.plainText().serialize(disabled.tooltip) shouldBe "Спавн не настроен"
    }

    "catalog searches literal words and combines them with type filters" {
        val entries = listOf(entry(2, name = "Тёмный лес"), entry(1, "INSTANCED_DUNGEON", "Замок"), entry(3, name = "Ёж и пещера"))
        filterDungeonCatalog(entries, DungeonCatalogQuery("темный лес")).map { it.id } shouldBe listOf("dungeon_2.yml")
        filterDungeonCatalog(entries, DungeonCatalogQuery("еж")).map { it.id } shouldBe listOf("dungeon_3.yml")
        filterDungeonCatalog(entries, DungeonCatalogQuery(kind = "instanced")).map { it.id } shouldBe listOf("dungeon_1.yml")
        filterDungeonCatalog(entries, DungeonCatalogQuery("лесные", "open")).map { it.id } shouldBe listOf("dungeon_2.yml", "dungeon_3.yml")
    }

    "search filter page and detail return preserve the catalog state" {
        val player = paper.addPlayer("searcher")
        val (menus, _, screens) = fixture(player, (1..23).map { entry(it) })
        menus.catalog(player)
        screens.last().columns shouldBe 2
        screens.last().buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 10
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { input.text(any()) } returns "Пещера"
        screens.last().buttons.single { it.id.value == "search" }.onClick.handle(input)
        screens.last().inputs.single().initial shouldBe "Пещера"
        screens.last().buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 9
        screens.last().buttons.size % 2 shouldBe 0
        screens.last().buttons.single { it.id.value == "next" }.onClick.handle(input)
        screens.last().buttons.single { it.id.value == "next" }.onClick.handle(input)
        screens.last().buttons.map { it.id.value }.takeLast(2) shouldBe listOf("previous", "next")
        screens.last().buttons.none { it.id.value == "refresh" } shouldBe true
        val beforeDetail = screens.last().buttons.filter { it.id.value.startsWith("dungeon_") }.map { it.label }
        screens.last().buttons.first { it.id.value.startsWith("dungeon_") }.onClick.handle(input)
        screens.last().id shouldBe "dungeon.catalog.detail"
        screens.last().buttons.single { it.id.value == "bestiary" }.closeDialogBeforeAction shouldBe false
        screens.last().exitButton!!.onClick.handle(input)
        screens.last().inputs.single().initial shouldBe "Пещера"
        screens.last().buttons.filter { it.id.value.startsWith("dungeon_") }.map { it.label } shouldBe beforeDetail
        every { input.text(any()) } returns "нет такого данжа"
        screens.last().buttons.single { it.id.value == "search" }.onClick.handle(input)
        screens.last().buttons.none { it.id.value.startsWith("dungeon_") } shouldBe true
        screens.last().inputs.single().initial shouldBe "нет такого данжа"
        screens.last().buttons.map { it.id.value } shouldBe listOf("filter_open", "filter_instanced", "filter_level", "search", "reset_search")
        screens.last().buttons.single { it.id.value == "reset_search" }.onClick.handle(input)
        screens.last().inputs.single().initial shouldBe ""
        screens.last().buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 10
        screens.last().buttons.none { it.id.value == "reset_search" } shouldBe true
    }

    "type and level toggles preserve recommendation order and can be reset independently of search" {
        val player = paper.addPlayer("level-search")
        val dynamic = entry(8, "DYNAMIC_DUNGEON", "Шахты").copy(dynamic = true, lowestLevel = 5, highestLevel = 200, availableLevels = listOf(35, 40, 45))
        val open = entry(4, name = "Оазис").copy(highestLevel = 55)
        val (menus, _, screens) = fixture(player, listOf(open, dynamic, entry(10), dynamic.copy(id = "closed", availableLevels = emptyList())))
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        val plain = PlainTextComponentSerializer.plainText()
        fun click(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(input)
        fun cards() = screens.last().buttons.filter { it.id.value.startsWith("dungeon_") }
        every { input.text(any()) } returns ""
        menus.catalog(player)
        click("filter_level")
        cards().map { plain.serialize(it.label) } shouldBe listOf("Оазис · ур. 20 ›", "Шахты · ур. 40 ›")
        plain.serialize(cards().first().tooltip).contains("20–55") shouldBe true
        plain.serialize(cards().last().tooltip).contains("35–45") shouldBe true
        click("filter_instanced")
        plain.serialize(cards().single().label) shouldBe "Шахты · ур. 40 ›"
        every { input.text(any()) } returns "оазис"
        click("search")
        cards().isEmpty() shouldBe true
        click("reset_search")
        plain.serialize(cards().single().label) shouldBe "Шахты · ур. 40 ›"
        click("search")
        click("filter_all")
        screens.last().inputs.single().initial shouldBe ""
        cards().size shouldBe 4
        every { input.text(any()) } returns ""
        click("filter_open")
        cards().size shouldBe 2
        click("filter_open")
        cards().size shouldBe 4
    }

    "the first and fourth pages of 36 separate trips pair arrows and wrap without a refresh button" {
        val player = paper.addPlayer("paginator")
        val (menus, _, screens) = fixture(player, (1..36).map { entry(it, "INSTANCED_DUNGEON") } + entry(37))
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { input.text(any()) } returns ""
        val plain = PlainTextComponentSerializer.plainText()
        fun click(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(input)
        fun checkPage(page: Int, count: Int) {
            val screen = screens.last()
            screen.buttons.count { it.id.value.startsWith("dungeon_") } shouldBe count
            screen.buttons.size % screen.columns shouldBe 0
            screen.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "next")
            screen.buttons.takeLast(2).all { plain.serialize(it.tooltip).contains("страницу") } shouldBe true
            screen.buttons.none { it.id.value == "refresh" } shouldBe true
            plain.serialize(screen.body.single().text) shouldBe "Ваш боевой уровень 40   ·   Найдено 36   ·   Страница $page / 4"
        }
        menus.catalog(player)
        click("filter_instanced")
        checkPage(1, 10)
        click("previous")
        checkPage(4, 6)
        click("next")
        checkPage(1, 10)
    }

    "the odd last page keeps both framed arrows, wraps to page one and has a distinct back footer" {
        val player = paper.addPlayer("last-page")
        val (menus, _, screens) = fixture(player, (1..53).map { entry(it) })
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { input.text(any()) } returns ""
        val plain = PlainTextComponentSerializer.plainText()
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "previous" }.onClick.handle(input)
        val last = screens.last()
        last.buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 3
        last.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "next")
        last.buttons.indexOfFirst { it.id.value == "previous" } % last.columns shouldBe 0
        last.buttons.single { it.id.value == "guide" }.onClick.handle(input)
        plain.serialize(screens.last().body.first().text).endsWith("Страница 6 / 6") shouldBe true
        plain.serialize(screens.last().body.last().text) shouldBe "Сейчас недоступно"
        val previous = screens.last().buttons.first { it.id.value == "previous" }
        val next = screens.last().buttons.last()
        plain.serialize(previous.label).contains("‹ Страница 5") shouldBe true
        plain.serialize(next.label).contains("Страница 1 ›") shouldBe true
        plain.serialize(previous.label).codePoints().anyMatch { it == 0xF9063 } shouldBe true
        plain.serialize(next.label).codePoints().anyMatch { it == 0xF9064 } shouldBe true
        for (pageButton in listOf(previous, next)) {
            val arrow = pageButton.label.children().single { it.font()?.asString() == "arc:dialog_button_icons" }
            arrow.shadowColor() shouldBe null
            pageButton.width shouldBe 220
        }
        plain.serialize(last.exitButton!!.label) shouldBe "‹ Назад"
        next.onClick.handle(input)
        plain.serialize(screens.last().body.single().text).endsWith("Страница 1 / 6") shouldBe true
        screens.last().buttons.single { it.id.value == "previous" }.onClick.handle(input)
        screens.last().buttons.single { it.id.value == "previous" }.onClick.handle(input)
        plain.serialize(screens.last().body.single().text).endsWith("Страница 5 / 6") shouldBe true
        screens.last().buttons.single { it.id.value == "next" }.onClick.handle(input)
        screens.last().exitButton!!.onClick.handle(input)
        screens.last().id shouldBe "dungeon.main"
    }

    "instance panel isolates its final global button and returns to the context without closing" {
        val player = paper.addPlayer("runner")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("dungeon-run")
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", instanced = true), null)
        every { dungeon.insideInstance(player) } returns true
        every { dungeon.continuation(player) } returns null
        every { dungeon.partiesAvailable() } returns false
        every { dungeon.text(any(), any(), *anyVararg()) } answers { MiniMessage.miniMessage().deserialize(secondArg<String>()) }
        val data = mockk<DungeonAdventureService>(relaxed = true)
        every { data.stats(player) } returns emptyList()
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, adventure = data) { _, screen, _ -> screens += screen }
        menus.panel(player)
        val panel = screens.last()
        panel.columns shouldBe 2
        panel.buttons.last().id.value shouldBe "global"
        panel.buttons.none { it.id.value == "panel_padding" } shouldBe true
        panel.buttons.none { it.id.value in setOf("party", "saves", "entry", "resume", "scoreboard", "about") } shouldBe true
        panel.buttons.any { it.id.value == "quit" } shouldBe true
        panel.buttons.last().closeDialogBeforeAction shouldBe false
        panel.buttons.last().onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.main"
        screens.last().buttons.single { it.id.value == "current" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.panel"
    }

    "catalog and travel remain readable inside an instance but cannot leave it" {
        val player = paper.addPlayer("locked-runner")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("locked-world")
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", instanced = true), null)
        every { dungeon.insideInstance(player) } returns true
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val data = mockk<DungeonAdventureService>(relaxed = true)
        every { data.catalog(player) } returns listOf(entry(1))
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, adventure = data) { _, screen, _ -> screens += screen }
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(mockk(relaxUnitFun = true))
        screens.last().buttons.map { it.id.value } shouldBe listOf("bestiary")
        PlainTextComponentSerializer.plainText().serialize(screens.last().body.last().text).contains("Сначала завершите") shouldBe true
        verify(exactly = 0) { data.enter(any(), any(), any(), any()) }
        menus.travelMenu(player)
        screens.last().buttons.single { it.id.value == "spawn" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.travel"
        screens.last().buttons.single { it.id.value == "spawn" }.closeDialogBeforeAction shouldBe false
        verify(exactly = 0) { dungeon.action(any(), any(), any()) }
    }

    "skills paginate all types and refresh native perk selections without losing the page" {
        val player = paper.addPlayer("perk-selection")
        val (menus, data, screens) = fixture(player, emptyList())
        val skill = DungeonSkillInfo("SKILL_6", "Броня", 40, 1250, 4000, 0.3125)
        val perk = DungeonSkillPerkInfo("armor_guard", "Стойкость", 1, 10, false, listOf("Снижает входящий урон"), "5%")
        every { data.perks(player, skill.id) } returns DungeonSkillPerkView(skill, 3, listOf(perk))
        every { data.togglePerk(player, skill.id, perk.id) } returns DungeonAdventureActionResult.PERK_ACTIVATED
        menus.skills(player)
        screens.last().buttons.count { it.id.value.startsWith("progression_") } shouldBe 6
        screens.last().buttons.single { it.id.value == "next" }.onClick.handle(mockk())
        val lastSkillsPage = screens.last()
        lastSkillsPage.buttons.count { it.id.value.startsWith("progression_") } shouldBe 5
        lastSkillsPage.buttons.map { it.id.value }.takeLast(3) shouldBe listOf("books", "previous", "next")
        lastSkillsPage.buttons.size % lastSkillsPage.columns shouldBe 0
        lastSkillsPage.buttons.indexOfFirst { it.id.value == "books" } % lastSkillsPage.columns shouldBe 0
        lastSkillsPage.buttons.single { it.id.value == "refresh" }.onClick.handle(mockk())
        screens.last().buttons.count { it.id.value.startsWith("progression_") } shouldBe 5
        screens.last().buttons.map { it.id.value }.takeLast(2) shouldBe listOf("previous", "next")
        screens.last().buttons.single { it.id.value == "progression_skill_6" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.progression.skill_6"
        screens.last().buttons.single { it.id.value == "perks" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.skill.perks"
        every { data.perks(player, skill.id) } returns DungeonSkillPerkView(skill, 3, listOf(perk.copy(active = true)))
        screens.last().buttons.single { it.id.value == "perk_0" }.onClick.handle(mockk())
        verify(exactly = 1) { data.togglePerk(player, skill.id, perk.id) }
        PlainTextComponentSerializer.plainText().serialize(screens.last().buttons.single().label).contains("✔") shouldBe true
        screens.last().exitButton!!.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.progression.skill_6"
        screens.last().exitButton!!.onClick.handle(mockk())
        screens.last().buttons.count { it.id.value.startsWith("progression_") } shouldBe 5
    }

    "single native level is shown as text and passed directly while missing levels cannot start a trip" {
        val player = paper.addPlayer("single-level")
        val dungeon = entry(1, "DYNAMIC_DUNGEON").copy(dynamic = true, highestLevel = 200, availableLevels = listOf(5),
            difficulties = listOf(DungeonDifficultyInfo("normal", "Обычная", null, "+5")))
        val (menus, data, screens) = fixture(player, listOf(dungeon))
        every { data.enter(player, dungeon.id, "normal", 5) } returns DungeonAdventureActionResult.REQUESTED
        val click = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        val plain = PlainTextComponentSerializer.plainText()
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(click)
        screens.last().numberInputs.isEmpty() shouldBe true
        plain.serialize(screens.last().body.first().text).contains("Тип данжа") shouldBe true
        val enter = screens.last().buttons.single { it.id.value == "enter_0" }
        plain.serialize(enter.tooltip) shouldBe "Снаряжение до ур. 10"
        enter.closeDialogBeforeAction shouldBe false
        io.mockk.mockkObject(DungeonsMenus) {
            every { DungeonsMenus.closeDialog(player) } returns Unit
            enter.onClick.handle(click)
            verify(exactly = 1) { DungeonsMenus.closeDialog(player) }
        }
        verify(exactly = 1) { data.enter(player, dungeon.id, "normal", 5) }
        verify(exactly = 0) { click.number(any()) }
        every { data.catalog(player) } returns listOf(dungeon.copy(level = 0, availableLevels = emptyList()))
        menus.catalog(player)
        val card = screens.last().buttons.single { it.id.value == "dungeon_0" }
        plain.serialize(card.label) shouldBe "Пещера 1 ›"
        card.onClick.handle(click)
        screens.last().numberInputs.isEmpty() shouldBe true
        screens.last().buttons.map { it.id.value } shouldBe listOf("bestiary")
    }

    "a refused entry keeps the current dialog flow available for Back" {
        val player = paper.addPlayer("stale-entry")
        val dungeon = entry(1)
        val (menus, data, screens) = fixture(player, listOf(dungeon))
        every { data.enter(player, dungeon.id, null, null) } returns DungeonAdventureActionResult.NO_PERMISSION
        val click = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(click)
        val enter = screens.last().buttons.single { it.id.value == "enter_0" }
        enter.closeDialogBeforeAction shouldBe false
        enter.onClick.handle(click)
        screens.last().id shouldBe "dungeon.catalog.detail"
        screens.last().exitButton!!.onClick.handle(click)
        screens.last().id shouldBe "dungeon.catalog"
    }

    "dynamic entry forwards the selected native level and stable difficulty id" {
        val player = paper.addPlayer("dynamic-selection")
        val dungeon = entry(8, "DYNAMIC_DUNGEON").copy(dynamic = true, availableLevels = listOf(35, 40, 45),
            difficulties = listOf(DungeonDifficultyInfo("hard_id", "Сложная", 45, "+5")))
        val (menus, data, screens) = fixture(player, listOf(dungeon))
        every { data.enter(player, dungeon.id, "hard_id", 45) } returns DungeonAdventureActionResult.REQUESTED
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(mockk(relaxUnitFun = true))
        screens.last().numberInputs.single().step shouldBe 5f
        screens.last().numberInputs.single().initial shouldBe 40f
        PlainTextComponentSerializer.plainText().serialize(screens.last().buttons.single { it.id.value == "enter_0" }.tooltip) shouldBe
            "Снаряжение до уровня данжа + 5"
        val selected = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { selected.number(any()) } returns 45f
        io.mockk.mockkObject(DungeonsMenus) {
            every { DungeonsMenus.closeDialog(player) } returns Unit
            screens.last().buttons.single { it.id.value == "enter_0" }.onClick.handle(selected)
            verify(exactly = 1) { DungeonsMenus.closeDialog(player) }
        }
        verify(exactly = 1) { data.enter(player, dungeon.id, "hard_id", 45) }
        verify(exactly = 1) { selected.reportOutcome("requested", null, "dungeon:${dungeon.id}") }
    }

    "each native mode keeps its own icon, label and exact click target" {
        val player = paper.addPlayer("entry-icons")
        val modes = listOf("Обычная", "Сложная", "Мифическая").mapIndexed { index, label ->
            DungeonDifficultyInfo(index.toString(), label, null)
        }
        val manor = entry(1, "DYNAMIC_DUNGEON", "Поместье вампиров").copy(
            dynamic = true, availableLevels = listOf(5), difficulties = modes)
        val (menus, data, screens) = fixture(player, listOf(manor))
        val click = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        val plain = PlainTextComponentSerializer.plainText()
        menus.catalog(player)
        val card = screens.last().buttons.single { it.id.value == "dungeon_0" }
        val hint = plain.serialize(card.tooltip)
        card.onClick.handle(click)
        val detail = screens.last()
        val facts = plain.serialize(detail.body.first().text)
        facts.contains("Тип данжа") shouldBe true
        facts.contains("Инстанс") shouldBe true
        facts.contains("поход") shouldBe false
        (detail.body.first().width < 200) shouldBe true
        listOf(0xE18B, 0xE524, 0xE5B1).forEachIndexed { index, point ->
            val control = screens.last().buttons.single { it.id.value == "enter_$index" }
            val label = plain.serialize(control.label)
            label.contains(modes[index].name) shouldBe true
            label.codePoints().anyMatch { it == point } shouldBe true
            hint.contains(String(Character.toChars(point)) + " " + modes[index].name) shouldBe true
            every { data.enter(player, manor.id, modes[index].id, 5) } returns DungeonAdventureActionResult.FAILED
            control.onClick.handle(click)
            verify(exactly = 1) { data.enter(player, manor.id, modes[index].id, 5) }
        }
        val neutral = detail.buttons.first().copy(label = Component.text("Особый режим"))
        DungeonDialogStyle.difficulty(neutral, DungeonDifficultyInfo("special", "Особый", 1)) shouldBe neutral
        val wide = detail.buttons.first().copy(id = ru.arc.paper.menu.PaperDialogActionId.of("catalog"), label = Component.text("Ш".repeat(90)))
        DungeonDialogStyle.section(wide) shouldBe wide
    }

    "resolved production components export representative layouts with real frame glyphs" {
        val player = paper.addPlayer("preview")
        val (menus, data, screens) = fixture(player, (1..13).map { entry(it, if (it % 2 == 0) "INSTANCED_DUNGEON" else "OPEN_DUNGEON") })
        val selected = mutableListOf<PaperDialogScreen>()
        menus.main(player); selected += screens.last()
        menus.catalog(player); selected += screens.last()
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(mockk(relaxUnitFun = true)); selected += screens.last()
        menus.skills(player); selected += screens.last()
        screens.last().buttons.single { it.id.value == "next" }.onClick.handle(mockk()); selected += screens.last()
        menus.statistics(player); selected += screens.last()
        every { data.gear(player) } returns DungeonGearView(
            listOf(DungeonAdventureValue("combatLevel", "40"), DungeonAdventureValue("weaponLevel", "42"),
                DungeonAdventureValue("armorLevel", "38"), DungeonAdventureValue("weaponFactor", "× 1.08"),
                DungeonAdventureValue("critChance", "15%"), DungeonAdventureValue("health", "20"), DungeonAdventureValue("defenseMatch", "23%")),
            listOf(DungeonEquipmentInfo("helmet", "Шлем искателя", 40, listOf("§fУровень: 40")),
                DungeonEquipmentInfo("mainhand", "Клинок лесного стража", 42, listOf("§fУровень: 42"))), emptyList(), emptyList())
        menus.gear(player); selected += screens.last()
        val current = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("preview-instance")
        every { current.panelView(player) } returns DungeonPanelView(world.uid,
            DungeonVisit("run", name = "Королевство гоблинов", instanced = true,
                stats = DungeonVisitStats(level = 40, difficulty = "hard", playerCount = 3)), null)
        every { current.continuation(player) } returns null
        every { current.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, Component>>>()
            val template = YamlConfiguration.loadConfiguration(File("src/main/resources/modules/elitemobs.yml"))
                .getString("dungeon-qol.${firstArg<String>()}") ?: secondArg<String>()
            MiniMessage.miniMessage().deserialize(template, TagResolver.resolver(values.map { (name, value) -> Placeholder.component(name, value) }))
        }
        DungeonSaveMenus(current, crystals = { "27" }, adventure = data) { _, screen, _ -> selected += screen }.panel(player)
        every { data.catalog(player) } returns emptyList()
        menus.main(player); selected += screens.last()
        menus.catalog(player); selected += screens.last()
        every { data.stats(player) } returns listOf(DungeonAdventureValue("combatLevel", "250"),
            DungeonAdventureValue("score", "2 147 483 647"), DungeonAdventureValue("activeQuests", "128"))
        menus.main(player); selected += screens.last()
        val manor = entry(1, "DYNAMIC_DUNGEON", "Поместье вампиров").copy(
            dynamic = true, availableLevels = listOf(5), description = listOf("Победите Короля вампиров."),
            difficulties = listOf("Обычная", "Сложная", "Мифическая").mapIndexed { index, name ->
                DungeonDifficultyInfo(index.toString(), name, null)
            })
        val entries = listOf(manor) + (2..53).map { entry(it) }
        every { data.catalog(player) } returns entries
        menus.catalog(player)
        selected += screens.last()
        val click = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { click.text(any()) } returns ""
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(click)
        selected += screens.last()
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "previous" }.onClick.handle(click)
        selected += screens.last()
        val (portable, _, portableScreens) = fixture(player, emptyList(), portable = true)
        portable.main(player)
        selected += portableScreens.last()
        val legacy = LegacyComponentSerializer.builder().character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build()
        val content = linkedMapOf<String, Map<String, String>>()
        val glyphs = sortedSetOf<Int>()
        fun encoded(component: Component): String {
            fun visit(node: Component) {
                (node as? TextComponent)?.content()?.codePoints()?.forEach { point ->
                    if (point in 0xE000..0xF8FF || point in 0xF0000..0xFFFFD) glyphs += point
                }
                node.children().forEach(::visit)
            }
            visit(component)
            return legacy.serialize(component)
        }
        val meta = selected.mapIndexed { index, screen ->
            val group = "screen_$index"
            content[group] = buildMap {
                put("title", encoded(screen.title))
                screen.body.forEachIndexed { i, body -> put("body_$i", encoded(body.text)) }
                screen.inputs.forEachIndexed { i, input -> put("input_$i", encoded(input.label)); put("initial_$i", input.initial) }
                screen.buttons.forEachIndexed { i, button -> put("button_$i", encoded(button.label)); put("tip_$i", encoded(button.tooltip)) }
                screen.exitButton?.let { put("exit", encoded(it.label)) }
            }
            mapOf("source" to group, "id" to "${screen.id}-$index", "columns" to screen.columns,
                "body" to screen.body.mapIndexed { i, body -> mapOf("key" to "body_$i", "width" to body.width) },
                "buttons" to screen.buttons.mapIndexed { i, button -> mapOf("id" to button.id.value, "key" to "button_$i", "tip" to "tip_$i", "width" to button.width) },
                "inputs" to screen.inputs.mapIndexed { i, input -> mapOf("key" to "input_$i", "initial" to "initial_$i", "width" to input.width, "maxLength" to input.maxLength) },
                "exit" to screen.exitButton?.let { mapOf("width" to it.width) })
        }
        glyphs.any { it in 0xE570..0xE59E } shouldBe true
        val path = Path.of("build/reports/dungeon-adventure/content.json")
        Files.createDirectories(path.parent)
        Files.writeString(path.resolveSibling("components.json"), GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(
            selected.mapIndexed { index, screen -> "${screen.id}-$index" to mapOf(
                "id" to screen.id, "body" to screen.body.map {
                    mapOf("text" to GsonComponentSerializer.gson().serializeToTree(it.text), "width" to it.width)
                }, "actions" to screen.buttons.map { it.id.value },
                "columns" to screen.columns, "title" to GsonComponentSerializer.gson().serializeToTree(screen.title),
                "buttons" to screen.buttons.map { mapOf("label" to GsonComponentSerializer.gson().serializeToTree(it.label), "width" to it.width) },
                "inputs" to screen.inputs.map { mapOf("label" to GsonComponentSerializer.gson().serializeToTree(it.label), "width" to it.width) },
            ) }.toMap(),
        ))
        Files.writeString(path, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(mapOf("content" to content, "screens" to meta,
            "glyphs" to glyphs.map { mapOf("character" to String(Character.toChars(it)), "provider" to "minecraft:default") })))
        val plain = PlainTextComponentSerializer.plainText()
        selected.single { it.id == "dungeon.statistics" }.body.single().width.let { it < 320 } shouldBe true
        val short = selected.first().body.first()
        val large = selected[10].body.first()
        plain.serialize(short.text).contains("27") shouldBe true
        plain.serialize(large.text).contains("2 147 483 647") shouldBe true
        (short.width < large.width && large.width < 320) shouldBe true
        selected.first().buttons.all { button -> plain.serialize(button.label).codePoints().anyMatch { it in 0xE000..0xF8FF || it in 0x10A000..0x10A01F } } shouldBe true
        selected.first().body.count { plain.serialize(it.text).codePoints().anyMatch { point -> point in 0x100000..0x101FFF } } shouldBe 1
        selected.flatMap { it.body }.none { plain.serialize(it.text).contains("Параметр") || plain.serialize(it.text).contains("Значение") } shouldBe true
        val panel = selected.single { it.id == "dungeon.panel" }
        panel.buttons.none { it.id.value == "lost_loot" } shouldBe true
        plain.serialize(panel.buttons.last().label) shouldBe "Главное меню ›"
    }
})

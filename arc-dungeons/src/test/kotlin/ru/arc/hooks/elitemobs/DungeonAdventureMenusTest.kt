package ru.arc.hooks.elitemobs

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
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService
import ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService.Stage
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
import java.io.File
import java.util.UUID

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
        every { data.lootWaits(player, any()) } returns emptyList()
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
        val plain = DungeonAtlasTestText()
        fun home() {
            val screen = screens.last()
            screen.id shouldBe "dungeon.main"
            screen.columns shouldBe 2
            screen.buttons.map { it.id.value } shouldBe listOf(
                "gear", "skills", "classes", "quests", "stats", "lost_loot", "guide", "travel",
            )
            DungeonAtlas.present(screen, false).buttons.all { it.width == 143 } shouldBe true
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
        val plain = DungeonAtlasTestText()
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
        val guidance = mockk<PrimisQuestGuidanceService>()
        paper.server.servicesManager.register(PrimisQuestGuidanceService::class.java, guidance,
            paper.createSimplePlugin("PrimisGuide"), ServicePriority.Normal)
        every { guidance.stage(player.uniqueId) } returns Stage.NOT_ACCEPTED
        val plain = DungeonAtlasTestText()
        every { data.stats(player) } returns listOf(DungeonAdventureValue("dungeons", "0"))
        menus.main(player)
        val main = screens.last()
        main.columns shouldBe 2
        main.buttons.size shouldBe 12
        DungeonAtlas.present(main, false).buttons.all { it.width == 143 } shouldBe true
        plain.serialize(main.body.single().text).contains("Каталог → Примис") shouldBe true
        for ((stage, tip) in listOf(Stage.ACTIVE_OBJECTIVE to "у маяка", Stage.READY_TO_TURN_IN to "к старпому",
            Stage.COMPLETED to "Задания", Stage.UNAVAILABLE to "Задания")) {
            every { guidance.stage(player.uniqueId) } returns stage
            menus.main(player)
            val summary = plain.serialize(screens.last().body.single().text)
            summary.contains(tip) shouldBe true
            summary.contains("Каталог → Примис") shouldBe false
        }
        every { guidance.stage(player.uniqueId) } returns Stage.NOT_ACCEPTED
        main.buttons.single { it.id.value == "guide" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.main"
        plain.serialize(screens.last().body.last().text) shouldBe "Сейчас недоступно"
        every { data.catalog(player) } returns listOf(primis.copy(permissionGranted = false))
        menus.main(player)
        plain.serialize(screens.last().body.single().text).contains("Примис") shouldBe false
        every { data.catalog(player) } returns listOf(primis)
        every { data.stats(player) } returns listOf(DungeonAdventureValue("dungeons", "1"))
        menus.main(player)
        plain.serialize(screens.last().body.single().text).contains("Примис") shouldBe false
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
        val (menus, _, screens) = fixture(player, (1..43).map { entry(it) })
        menus.catalog(player)
        screens.last().columns shouldBe 2
        screens.last().buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 20
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { input.text(any()) } returns "Пещера"
        screens.last().buttons.single { it.id.value == "search" }.onClick.handle(input)
        screens.last().inputs.single().initial shouldBe "Пещера"
        screens.last().buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 20
        val filtered = DungeonAtlas.present(screens.last(), true)
        filtered.buttons.size % 2 shouldBe 0
        filtered.buttons.indexOfFirst { it.id.value == "dungeon_0" } % filtered.columns shouldBe 0
        filtered.buttons.takeLast(2).map { it.id.value } shouldBe listOf("fill_previous", "next")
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
        screens.last().buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 20
        screens.last().buttons.none { it.id.value == "reset_search" } shouldBe true
    }

    "type and level toggles preserve recommendation order and can be reset independently of search" {
        val player = paper.addPlayer("level-search")
        val dynamic = entry(8, "DYNAMIC_DUNGEON", "Шахты").copy(dynamic = true, lowestLevel = 5, highestLevel = 200, availableLevels = listOf(35, 40, 45))
        val open = entry(4, name = "Оазис").copy(highestLevel = 55)
        val (menus, _, screens) = fixture(player, listOf(open, dynamic, entry(10), dynamic.copy(id = "closed", availableLevels = emptyList())))
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        val plain = DungeonAtlasTestText()
        fun click(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(input)
        fun cards() = screens.last().buttons.filter { it.id.value.startsWith("dungeon_") }
        every { input.text(any()) } returns ""
        menus.catalog(player)
        click("filter_level")
        cards().map { plain.serialize(it.label) } shouldBe listOf("20  Оазис ›", "40  Шахты ›")
        plain.serialize(cards().first().tooltip).contains("20–55") shouldBe true
        plain.serialize(cards().last().tooltip).contains("35–45") shouldBe true
        click("filter_instanced")
        plain.serialize(cards().single().label) shouldBe "40  Шахты ›"
        every { input.text(any()) } returns "оазис"
        click("search")
        cards().isEmpty() shouldBe true
        click("reset_search")
        plain.serialize(cards().single().label) shouldBe "40  Шахты ›"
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

    "36 filtered trips fit on two pages with one available direction at each end" {
        val player = paper.addPlayer("paginator")
        val (menus, _, screens) = fixture(player, (1..36).map { entry(it, "INSTANCED_DUNGEON") } + entry(37))
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { input.text(any()) } returns ""
        val plain = DungeonAtlasTestText()
        fun click(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(input)
        fun checkPage(page: Int, count: Int, direction: String) {
            val screen = screens.last()
            screen.buttons.count { it.id.value.startsWith("dungeon_") } shouldBe count
            val presented = DungeonAtlas.present(screen, true)
            presented.buttons.size % screen.columns shouldBe 0
            val arrow = screen.buttons.single { it.id.value in setOf("previous", "next") }
            arrow.id.value shouldBe direction
            plain.serialize(arrow.tooltip).contains("страницу") shouldBe true
            screen.buttons.none { it.id.value == "refresh" } shouldBe true
            plain.serialize(screen.inputs.single().label) shouldBe "Поиск  ·  Боевой ур. 40  ·  Найдено 36"
            plain.serialize(screen.title) shouldBe "Каталог данжей · $page / 2"
        }
        menus.catalog(player)
        click("filter_instanced")
        checkPage(1, 20, "next")
        click("next")
        checkPage(2, 16, "previous")
        click("previous")
        checkPage(1, 20, "next")
    }

    "the pager keeps its columns, blank fallback and separate back footer on an odd last page" {
        val player = paper.addPlayer("last-page")
        val (menus, _, screens) = fixture(player, (1..53).map { entry(it) })
        val input = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { input.text(any()) } returns ""
        val plain = DungeonAtlasTestText()
        val pack = DungeonAtlasTestText(art = true)
        fun present() = DungeonAtlas.present(screens.last(), true)
        fun click(id: String) = present().buttons.single { it.id.value == id }.onClick.handle(input)
        fun checkFiller(screen: PaperDialogScreen, id: String) {
            val cell = screen.buttons.single { it.id.value == id }
            cell.tooltip shouldBe Component.empty()
            plain.serialize(cell.label) shouldBe ""
            pack.serialize(cell.label).codePoints().anyMatch { it == 0xF9091 } shouldBe true
            val count = screens.size
            cell.onClick.handle(input)
            screens.size shouldBe count
        }
        menus.catalog(player)
        val first = present()
        first.buttons.takeLast(2).map { it.id.value } shouldBe listOf("fill_previous", "next")
        checkFiller(first, "fill_previous")
        plain.serialize(first.buttons.last().label) shouldBe "Страница 2 ›"
        pack.serialize(first.buttons.last().label).contains('\uE1D4') shouldBe true
        click("next")
        val middle = present()
        middle.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "next")
        middle.buttons.takeLast(2).map { plain.serialize(it.label) } shouldBe listOf("‹ Страница 1", "Страница 3 ›")
        click("next")
        val last = present()
        last.buttons.count { it.id.value.startsWith("dungeon_") } shouldBe 13
        last.buttons.takeLast(3).map { it.id.value } shouldBe listOf("fill_previous", "previous", "fill_tail")
        last.buttons.indexOfFirst { it.id.value == "previous" } % last.columns shouldBe 0
        checkFiller(last, "fill_previous")
        checkFiller(last, "fill_tail")
        last.buttons.none { it.id.value in setOf("guide", "next") } shouldBe true
        plain.serialize(last.title) shouldBe "Каталог данжей · 3 / 3"
        val previous = last.buttons.single { it.id.value == "previous" }
        plain.serialize(previous.label) shouldBe "‹ Страница 2"
        pack.serialize(previous.label).contains('\uE1D3') shouldBe true
        last.buttons.all { it.width == 143 } shouldBe true
        plain.serialize(last.exitButton!!.label) shouldBe "‹ Назад"
        click("previous")
        plain.serialize(screens.last().title) shouldBe "Каталог данжей · 2 / 3"
        click("next")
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

    "all native skills fit one page and perk selections still refresh in place" {
        val player = paper.addPlayer("perk-selection")
        val (menus, data, screens) = fixture(player, emptyList())
        val skill = DungeonSkillInfo("SKILL_8", "Копья", 40, 1250, 4000, 0.3125)
        val perk = DungeonSkillPerkInfo("armor_guard", "Стойкость", 1, 10, false, listOf("Снижает входящий урон"), "5%")
        every { data.perks(player, skill.id) } returns DungeonSkillPerkView(skill, 3, listOf(perk))
        every { data.togglePerk(player, skill.id, perk.id) } returns DungeonAdventureActionResult.PERK_ACTIVATED
        menus.skills(player)
        val overview = screens.last()
        overview.buttons.count { it.id.value.startsWith("progression_") } shouldBe 11
        overview.buttons.last().id.value shouldBe "books"
        val presented = DungeonAtlas.present(overview, true)
        presented.buttons.size % presented.columns shouldBe 0
        presented.buttons.indexOfFirst { it.id.value == "books" } % presented.columns shouldBe 0
        presented.buttons.none { it.id.value in setOf("refresh", "previous", "next") } shouldBe true
        screens.last().buttons.single { it.id.value == "progression_skill_8" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.progression.skill_8"
        screens.last().buttons.single { it.id.value == "perks" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.skill.perks"
        every { data.perks(player, skill.id) } returns DungeonSkillPerkView(skill, 3, listOf(perk.copy(active = true)))
        screens.last().buttons.single { it.id.value == "perk_0" }.onClick.handle(mockk())
        verify(exactly = 1) { data.togglePerk(player, skill.id, perk.id) }
        PlainTextComponentSerializer.plainText().serialize(screens.last().buttons.single().label).contains("✔") shouldBe true
        screens.last().exitButton!!.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.progression.skill_8"
        screens.last().exitButton!!.onClick.handle(mockk())
        screens.last().buttons.map { it.id.value } shouldBe overview.buttons.map { it.id.value }
    }

    "boss pages refresh in place and clamp to a shorter list without tracking anything" {
        val player = paper.addPlayer("boss-pager")
        val (menus, data, screens) = fixture(player, emptyList())
        val bosses = List(41) { DungeonBossInfo(UUID.randomUUID(), "Босс $it", "Мир", 70) }
        every { data.bosses(player) } returns bosses
        fun click(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(mockk())
        fun controls() = screens.last().buttons.map { it.id.value }.filterNot { it.startsWith("boss_") }
        menus.bosses(player)
        screens.last().buttons.count { it.id.value.startsWith("boss_") } shouldBe 20
        controls() shouldBe listOf("refresh", "next")
        click("next")
        controls() shouldBe listOf("refresh", "previous", "next")
        click("next")
        controls() shouldBe listOf("refresh", "previous")
        click("refresh")
        DungeonAtlasTestText().serialize(screens.last().buttons.first().label) shouldBe "Босс 40"
        every { data.bosses(player) } returns bosses.take(20)
        click("refresh")
        controls() shouldBe listOf("refresh")
        screens.last().buttons.count { it.id.value.startsWith("boss_") } shouldBe 20
        verify(exactly = 0) { data.track(any(), any()) }
    }

    "single native level is shown as text and passed directly while missing levels cannot start a trip" {
        val player = paper.addPlayer("single-level")
        val dungeon = entry(1, "DYNAMIC_DUNGEON").copy(dynamic = true, highestLevel = 200, availableLevels = listOf(5),
            difficulties = listOf(DungeonDifficultyInfo("normal", "Обычная", null, "+5")))
        val (menus, data, screens) = fixture(player, listOf(dungeon))
        every { data.enter(player, dungeon.id, "normal", 5) } returns DungeonAdventureActionResult.REQUESTED
        val click = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        val plain = DungeonAtlasTestText()
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(click)
        screens.last().numberInputs.isEmpty() shouldBe true
        plain.serialize(screens.last().body.first().text).contains("Ур. 5") shouldBe true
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
        plain.serialize(card.label) shouldBe "—  Пещера 1 ›"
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

    "catalogue difficulty icons do not change the font of the space or the mode name" {
        fun checkFont(node: Component, inherited: String = "minecraft:default") {
            val font = node.font()?.asString() ?: inherited
            if (node is TextComponent && node.content().any { it.isLetter() || it == ' ' }) {
                font shouldBe "minecraft:default"
            }
            node.children().forEach { checkFont(it, font) }
        }
        val art = DungeonAtlasTestText(art = true)
        val modes = listOf("Лёгкая", "Обычная", "Средняя", "Сложная", "Мифическая", "Истребление", "Легендарная")
        for (name in modes) {
            val hint = DungeonDialogStyle.modeHint(DungeonDifficultyInfo("mode", name, null))
            DungeonAtlasTestText().serialize(hint) shouldBe name
            art.serialize(hint).substringAfter(' ') shouldBe name
            checkFont(art.visible(hint))
        }
        val map = entry(1, "INSTANCED_DUNGEON", "Легенды гильдии").copy(
            id = "spn_legends_of_the_guild.yml", level = 150, lowestLevel = 150, highestLevel = 150,
            description = listOf("Пройдите испытание гильдии и победите последнего противника."),
            difficulties = listOf("Лёгкая", "Обычная", "Легендарная").mapIndexed { i, label ->
                DungeonDifficultyInfo(i.toString(), label, null)
            },
        )
        val player = paper.addPlayer("legend-hint")
        val (menus, _, screens) = fixture(player, listOf(map))
        menus.catalog(player)
        val tip = screens.last().buttons.single { it.id.value == "dungeon_0" }.tooltip
        art.serialize(tip).lines().last().substringAfter(' ') shouldBe "Легендарная"
        checkFont(art.visible(tip))
        exportDungeonScreens("legend-hint", listOf(screens.last()))
    }

    "a compact map hint shows the full title once and keeps each difficulty on its own row" {
        val player = paper.addPlayer("goblin-hint")
        val modes = listOf("Лёгкая", "Средняя", "Сложная")
        val map = entry(1, "INSTANCED_DUNGEON", "Королевство гоблинов").copy(
            id = "goblin_kingdom.yml", level = 1, lowestLevel = 1, highestLevel = 1,
            description = listOf("Победите трёх вожаков гоблинов."),
            difficulties = modes.mapIndexed { index, label -> DungeonDifficultyInfo(index.toString(), label, null) },
        )
        val (menus, _, screens) = fixture(player, listOf(map))
        menus.catalog(player)
        val card = screens.last().buttons.single { it.id.value == "dungeon_0" }
        for (pack in listOf(false, true)) {
            val text = DungeonAtlasTestText(pack)
            text.serialize(card.label).contains("Гоблины") shouldBe true
            val rows = text.serialize(card.tooltip).lines()
            rows.take(3) shouldBe listOf(map.name, "Инстанс · ур. 1", map.description.single())
            rows.takeLast(3).map { it.substringAfter(' ') } shouldBe modes
        }
        exportDungeonScreens("goblin-hint", listOf(screens.last()))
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
        val plain = DungeonAtlasTestText()
        menus.catalog(player)
        val card = screens.last().buttons.single { it.id.value == "dungeon_0" }
        val pack = DungeonAtlasTestText(art = true)
        val hint = pack.serialize(card.tooltip)
        card.onClick.handle(click)
        val detail = screens.last()
        val facts = plain.serialize(detail.body.first().text)
        facts.contains("Ур. 5") shouldBe true
        facts.contains("Инстанс") shouldBe true
        facts.contains("поход") shouldBe false
        (detail.body.first().width <= DungeonAtlas.GRID) shouldBe true
        listOf(0xE18B, 0xE50B, 0xE5B1).forEachIndexed { index, point ->
            val control = screens.last().buttons.single { it.id.value == "enter_$index" }
            val label = pack.serialize(control.label)
            label.contains(modes[index].name) shouldBe true
            label.codePoints().anyMatch { it == point } shouldBe true
            hint.contains(String(Character.toChars(point)) + " " + modes[index].name) shouldBe true
            every { data.enter(player, manor.id, modes[index].id, 5) } returns DungeonAdventureActionResult.FAILED
            control.onClick.handle(click)
            verify(exactly = 1) { data.enter(player, manor.id, modes[index].id, 5) }
        }
        val neutral = detail.buttons.first().copy(label = Component.text("Особый режим"))
        plain.serialize(DungeonDialogStyle.difficulty(neutral, DungeonDifficultyInfo("special", "Особый", 1)).label) shouldBe "Особый режим"
        val wide = detail.buttons.first().copy(id = ru.arc.paper.menu.PaperDialogActionId.of("catalog"), label = Component.text("Ш".repeat(90)))
        DungeonAtlas.action(wide, wide = true).onClick shouldBe wide.onClick
    }

    "a repeat run only explains the current loot wait, keeps entry open and shows seats before joining" {
        val player = paper.addPlayer("repeat-visit")
        val trip = entry(5, "INSTANCED_DUNGEON", "Шахты").copy(maxPlayers = 3)
        val (menus, data, screens) = fixture(player, listOf(trip))
        val click = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        val plain = DungeonAtlasTestText()
        fun open(wait: List<DungeonLootWait>): PaperDialogScreen {
            every { data.lootWaits(player, trip.id) } returns wait
            menus.catalog(player)
            screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(click)
            return screens.last()
        }
        open(emptyList()).body.none { plain.serialize(it.text).contains("без добычи") } shouldBe true
        val one = open(listOf(DungeonLootWait(60_001)))
        plain.serialize(one.body.single().text).contains("Один враг без добычи ещё 2 мин.") shouldBe true
        one.buttons.any { it.id.value == "enter_0" } shouldBe true
        val many = open(listOf(DungeonLootWait(180_000), DungeonLootWait(10)))
        plain.serialize(many.body.single().text).contains("Врагов без добычи · 2\nПервый таймер истечёт через 1 мин.") shouldBe true
        val lobby = DungeonLobbyInfo("lobby", "Шахты", "Обычная", 25, listOf("Explorer", "Guide"), true, false)
        every { data.lobbies(player, trip.id) } returns listOf(lobby, lobby.copy(id = "ongoing", waiting = false, level = 100))
        many.buttons.single { it.id.value == "lobbies" }.onClick.handle(click)
        val offer = screens.last().buttons.single { it.id.value == "lobby_0" }
        plain.serialize(offer.label).contains("2/3") shouldBe true
        plain.serialize(offer.label).contains("Войти") shouldBe true
        plain.serialize(offer.label).contains("·") shouldBe false
        val watch = screens.last().buttons.single { it.id.value == "lobby_1" }
        plain.serialize(watch.label).contains("Смотреть") shouldBe true
        plain.serialize(watch.label).contains("100") shouldBe true
        exportDungeonScreens("lobbies", listOf(screens.last()))
        plain.serialize(offer.tooltip).contains("Explorer, Guide") shouldBe true
        verify(exactly = 0) { data.join(any(), any(), any(), any()) }
        verify(exactly = 0) { data.enter(any(), any(), any(), any()) }
    }

    "resolved production components export representative layouts with real frame glyphs" {
        val player = paper.addPlayer("preview")
        val plugin = mockk<EMDungeonQol>(relaxed = true)
        val (menus, data, screens) = fixture(player, (1..13).map { entry(it, if (it % 2 == 0) "INSTANCED_DUNGEON" else "OPEN_DUNGEON") }, dungeon = plugin)
        val selected = mutableListOf<PaperDialogScreen>()
        menus.main(player); selected += screens.last()
        menus.catalog(player); selected += screens.last()
        screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(mockk(relaxUnitFun = true)); selected += screens.last()
        menus.skills(player); selected += screens.last()
        screens.last().buttons.single { it.id.value == "progression_skill_8" }.onClick.handle(mockk()); selected += screens.last()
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
        repeat(2) { screens.last().buttons.single { it.id.value == "next" }.onClick.handle(click) }
        selected += screens.last()
        val (portable, _, portableScreens) = fixture(player, emptyList(), portable = true)
        portable.main(player)
        selected += portableScreens.last()
        val guidance = mockk<PrimisQuestGuidanceService>()
        paper.server.servicesManager.register(PrimisQuestGuidanceService::class.java, guidance,
            paper.createSimplePlugin("PrimisPreview"), ServicePriority.Normal)
        every { guidance.stage(player.uniqueId) } returns Stage.NOT_ACCEPTED
        every { data.stats(player) } returns listOf(DungeonAdventureValue("combatLevel", "1"), DungeonAdventureValue("dungeons", "0"))
        val primis = entry(1, name = "Примис").copy(id = "primis_adventure.yml", lowestLevel = 1, highestLevel = 20)
        every { data.catalog(player) } returns listOf(primis)
        menus.main(player); selected += screens.last()
        val parties = mockk<DungeonParties>()
        every { plugin.parties } returns parties
        every { parties.view(player) } returns DungeonPartyView(available = true)
        menus.party(player); selected += screens.last()
        every { parties.view(player) } returns DungeonPartyView(available = true, inParty = true, members = listOf(
            DungeonPartyMember("Explorer", leader = true, online = true),
            DungeonPartyMember("Guide", leader = false, online = false),
        ))
        menus.party(player)
        for (pack in listOf(false, true)) {
            val rows = DungeonAtlasTestText(pack).serialize(screens.last().body.first().text).lines()
            rows.single { "Guide" in it }.contains("не в сети") shouldBe true
            rows.single { "Explorer" in it }.contains("не в сети") shouldBe false
        }
        exportDungeonScreens("party-members", listOf(screens.last()))
        val supplies = mockk<DungeonSupplyShop>()
        every { plugin.supplies } returns supplies
        every { supplies.list() } returns DEFAULT_SUPPLY_OFFERS
        every { supplies.quote(player, any()) } returns null
        every { plugin.supplyView(player) } returns null
        menus.shop(player); selected += screens.last()
        menus.quests(player, here = false); selected += screens.last()
        menus.classes(player); selected += screens.last()
        menus.travelMenu(player); selected += screens.last()
        every { data.bosses(player) } returns emptyList()
        menus.bosses(player); selected += screens.last()
        val dynamic = manor.copy(id = "the_mines_dungeon.yml", name = "Шахты", level = 40,
            description = listOf("Победите пятерых хранителей шахт."), availableLevels = listOf(35, 40, 45))
        every { data.catalog(player) } returns listOf(dynamic)
        every { data.lootWaits(player, dynamic.id) } returns listOf(DungeonLootWait(410_000))
        fun mines() {
            menus.catalog(player)
            screens.last().buttons.single { it.id.value == "dungeon_0" }.onClick.handle(click)
            selected += screens.last()
        }
        mines()
        every { click.text(any()) } returns "нет такого данжа"
        menus.catalog(player)
        screens.last().buttons.single { it.id.value == "search" }.onClick.handle(click)
        selected += screens.last()
        every { plugin.insideInstance(player) } returns true
        mines()
        every { plugin.insideInstance(player) } returns false
        every { guidance.stage(player.uniqueId) } returns Stage.READY_TO_TURN_IN
        every { data.catalog(player) } returns listOf(primis)
        menus.main(player); selected += screens.last()
        exportDungeonScreens("adventure", selected)
        val atlas = DungeonAtlasTestText(art = true)
        val shop = selected.single { it.id == "dungeon.shop" }
        shop.columns shouldBe 2
        DEFAULT_SUPPLY_OFFERS.forEach { offer ->
            val control = shop.buttons.single { it.id.value == "supply_${offer.id}" }
            control.width shouldBe DungeonAtlas.HALF
            val label = atlas.serialize(control.label)
            label.contains("×${offer.amount}") shouldBe true
            label.contains(offer.price.toInt().toString()) shouldBe true
            label.contains('…') shouldBe false
        }
        val plain = DungeonAtlasTestText()
        selected.single { it.id == "dungeon.statistics" }.body.single().width.let { it < 320 } shouldBe true
        val illustrated = DungeonAtlas.present(selected.first(), back = false)
        illustrated.columns shouldBe 2
        illustrated.buttons.all { it.width == 143 } shouldBe true
        illustrated.exitButton?.width shouldBe 92
        illustrated.buttons.map { it.id } shouldBe selected.first().buttons.map { it.id }
        illustrated.buttons.map { it.onClick } shouldBe selected.first().buttons.map { it.onClick }
        selected.flatMap { it.body }.none { plain.serialize(it.text).contains("Параметр") || plain.serialize(it.text).contains("Значение") } shouldBe true
        val panel = selected.single { it.id == "dungeon.panel" }
        panel.buttons.none { it.id.value == "lost_loot" } shouldBe true
        plain.serialize(panel.buttons.last().label) shouldBe "Главное меню ›"
        plain.serialize(panel.body.first().text).contains("Ур. 40") shouldBe true
        val wrapped = selected.first { it.id == "dungeon.catalog.detail" && it.numberInputs.isNotEmpty() }
        val goal = plain.serialize(wrapped.body.first().text).replace('\n', ' ')
        goal.contains("Победите пятерых хранителей шахт.") shouldBe true
    }
})

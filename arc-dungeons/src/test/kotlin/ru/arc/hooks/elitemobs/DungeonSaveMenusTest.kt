package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Location
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class DungeonSaveMenusTest : FreeSpec({
    lateinit var paper: MockBukkitTestRuntime

    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "supply button buys directly inside and outside a dungeon and only success plays a sound" {
        for (view in listOf(null, DungeonPanelView(UUID.randomUUID(), DungeonVisit("run"), null))) {
            for (outcome in listOf(SupplyResult.BOUGHT, SupplyResult.NO_MONEY)) {
                val player = mockk<org.bukkit.entity.Player>(relaxed = true)
                every { player.uniqueId } returns UUID.randomUUID()
                val dungeon = mockk<EMDungeonQol>(relaxed = true)
                every { dungeon.supplyView(player) } returns view
                every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(firstArg<String>()) }
                val offer = SupplyOffer("food", org.bukkit.Material.BREAD, 1, 1.0)
                val quote = SupplyQuote(offer, org.bukkit.inventory.ItemStack(org.bukkit.Material.BREAD), player.uniqueId)
                val supplies = mockk<DungeonSupplyShop>()
                every { dungeon.supplies } returns supplies
                every { supplies.list() } returns listOf(offer)
                every { supplies.quote(player, offer) } returns quote
                every { supplies.buy(player, quote, view) } returns outcome
                val shown = mutableListOf<PaperDialogScreen>()
                val menus = DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }
                menus.shop(player)
                shown.last().buttons.map { it.id.value }.take(2) shouldBe listOf("skill_boosts", "supply_food")
                shown.last().buttons.single { it.id.value == "supply_food" }.onClick.handle(mockk())
                verify(exactly = 1) { supplies.buy(player, quote, view) }
                shown.map { it.id }.distinct().size shouldBe 1
                verify(exactly = if (outcome.success) 1 else 0) {
                    player.playSound(any<org.bukkit.Location>(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.65f, 1.2f)
                }
            }
        }
    }

    "only a confirmed boost refund promises the crystals back" {
        val player = paper.addPlayer("refund")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val offer = DEFAULT_SKILL_XP_BOOSTS.first()
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        every { dungeon.supplies.list() } returns emptyList()
        every { dungeon.skillBoosts.currentExpiry(player) } returns null
        every { dungeon.skillBoosts.list() } returns listOf(offer)
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, crystals = { "0" }) { _, screen, _ -> shown += screen }
        menus.shop(player)
        shown.last().buttons.single().onClick.handle(mockk())
        for (result in listOf(SkillXpBoostResult.GRANT_FAILED, SkillXpBoostResult.REFUND_FAILED)) {
            every { dungeon.skillBoosts.buy(player, offer, any()) } answers {
                thirdArg<(SkillXpBoostResult) -> Unit>()(result)
            }
            shown.last().buttons.single().onClick.handle(mockk())
            val message = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(shown.last().body.last().text)
            message.contains("Кристаллы возвращены") shouldBe (result == SkillXpBoostResult.GRANT_FAILED)
            message.contains("Возврат кристаллов не подтверждён") shouldBe (result == SkillXpBoostResult.REFUND_FAILED)
        }
    }

    "supplies and skill boosts return safely from the global menu and the dungeon panel" {
        val world = paper.addSimpleWorld("supplies-navigation")
        for (view in listOf(null, DungeonPanelView(world.uid, DungeonVisit("run"), null))) {
            val player = paper.addPlayer("supplies-${view != null}")
            val dungeon = mockk<EMDungeonQol>(relaxed = true)
            every { dungeon.panelView(player) } returns view
            every { dungeon.continuation(player) } returns null
            every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
            every { dungeon.supplies.list() } returns emptyList()
            every { dungeon.skillBoosts.currentExpiry(player) } returns null
            every { dungeon.skillBoosts.list() } returns emptyList()
            val shown = mutableListOf<PaperDialogScreen>()
            val menus = DungeonSaveMenus(dungeon, crystals = { "27" }, adventure = mockk(relaxed = true)) { _, screen, _ -> shown += screen }

            if (view == null) menus.main(player) else menus.panel(player)
            shown.last().buttons.single { it.id.value == "shop" }.onClick.handle(mockk())
            shown.last().id shouldBe "dungeon.shop"
            shown.last().buttons.single { it.id.value == "skill_boosts" }.onClick.handle(mockk())
            shown.last().id shouldBe "dungeon.skill-boosts"
            shown.last().exitButton!!.onClick.handle(mockk())
            shown.last().id shouldBe "dungeon.shop"
            shown.last().exitButton!!.closeDialogBeforeAction shouldBe false
            shown.last().exitButton!!.onClick.handle(mockk())
            shown.last().id shouldBe if (view == null) "dungeon.main" else "dungeon.panel"
        }
    }

    "dungeon panel hides unavailable actions and keeps global navigation last" {
        val player = paper.addPlayer("panel-order")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("panel-order-world")
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", instanced = true), null)
        every { dungeon.continuation(player) } returns null
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()

        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.panel(player)

        shown.single().buttons.map { it.id.value } shouldBe listOf(
            "quests", "shop", "gear", "quit", "global",
        )
        shown.single().buttons.none { it.id.value == "shops" || it.id.value == "skill_boosts" } shouldBe true
    }

    "quest overview and detail distinguish completion from tracking" {
        val player = paper.addPlayer("quest-viewer")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.panelView(player) } returns null
        every { dungeon.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, Component>>>()
            ru.arc.util.TextUtils.mm(secondArg<String>(),
                net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver(values.map { (name, value) ->
                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component(name, value)
                }))
        }
        val ids = List(4) { UUID.randomUUID() }
        var entries: List<DungeonQuestInfo>? = listOf(
            DungeonQuestInfo(ids[0], "В процессе и отслеживается", true, false, true, listOf("Скелеты 3 / 10"),
                listOf(DungeonQuestGoalState.ACTIVE)),
            DungeonQuestInfo(ids[1], "В процессе без отслеживания", false, false, true, listOf("Вернитесь к кузнецу"),
                listOf(DungeonQuestGoalState.NEXT)),
            DungeonQuestInfo(ids[2], "Готово и отслеживается", true, true, true, listOf("Сдайте награду"),
                listOf(DungeonQuestGoalState.COMPLETE)),
            DungeonQuestInfo(ids[3], "Готово без отслеживания", false, true, true, listOf("Сдайте награду"),
                listOf(DungeonQuestGoalState.NEXT)),
        )
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, readQuests = { _, here -> here shouldBe false; entries },
            readOffers = { error("All accepted quests do not depend on nearby offers") }) { _, screen, _ -> shown += screen }
        menus.quests(player)
        shown.last().id shouldBe "dungeon.quests"
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all", "quest_0", "quest_1", "quest_2", "quest_3")
        val plainText = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        plainText.serialize(shown.last().title) shouldBe "Задания"
        shown.last().buttons.take(2).map { plainText.serialize(it.label) } shouldBe listOf("○ Здесь", "✔ Все мои")
        shown.last().body.isEmpty() shouldBe true
        val cards = shown.last().buttons.drop(2)
        cards.map { plainText.serialize(it.label) }.take(2) shouldBe listOf("✔ В процессе и отслеживается ›", "○ В процессе без отслеживания ›")
        cards.map { plainText.serialize(it.label).contains("· К сдаче") } shouldBe listOf(false, false, true, true)
        listOf("В процессе · Отслеживается", "В процессе · Не отслеживается",
            "Готово к сдаче · Отслеживается", "Готово к сдаче · Не отслеживается").forEachIndexed { index, status ->
            val entry = entries!![index]
            plainText.serialize(cards[index].tooltip) shouldBe "${entry.name}\n$status"
        }

        shown.last().buttons.first { it.id.value == "quest_0" }.onClick.handle(mockk())
        shown.last().id shouldBe "dungeon.quest"
        shown.last().body.any { net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.text) == "В процессе · Отслеживается" } shouldBe true
        shown.last().body.any { plainText.serialize(it.text) == "○ Скелеты 3 / 10" } shouldBe true
        shown.last().body.single { plainText.serialize(it.text) == "○ Скелеты 3 / 10" }.width shouldBe 320

        shown.last().exitButton!!.onClick.handle(mockk())
        shown.last().buttons.first { it.id.value == "quest_1" }.onClick.handle(mockk())
        shown.last().body.any { net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.text) == "В процессе · Не отслеживается" } shouldBe true
        shown.last().exitButton!!.onClick.handle(mockk())
        shown.last().buttons.first { it.id.value == "quest_2" }.onClick.handle(mockk())
        shown.last().body.any { net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.text) == "Готово к сдаче · Отслеживается" } shouldBe true
        shown.last().exitButton!!.onClick.handle(mockk())
        shown.last().buttons.first { it.id.value == "quest_3" }.onClick.handle(mockk())
        shown.last().body.any { net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.text) == "Готово к сдаче · Не отслеживается" } shouldBe true

        entries = entries!!.map { it.copy(tracked = it.id == ids[1]) }
        menus.quests(player)
        shown.last().buttons.drop(2).map { plainText.serialize(it.label).first() } shouldBe listOf('○', '✔', '○', '○')
        entries = entries.map { it.copy(tracked = false) }
        menus.quests(player)
        shown.last().buttons.drop(2).map { plainText.serialize(it.label).first() } shouldBe List(4) { '○' }

        entries = emptyList()
        menus.quests(player)
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all")
        plainText.serialize(shown.last().body.single().text) shouldBe "У вас пока нет принятых заданий."
        shown.last().exitButton!!.id.value shouldBe "back"
        entries = null
        menus.quests(player)
        plainText.serialize(shown.last().body.single().text) shouldBe "Данные заданий ещё загружаются. Попробуйте обновить страницу."
        shown.last().buttons.last().id.value shouldBe "refresh"
    }

    "quest overview lists scoped offers in related worlds with distant NPC locations and refreshes pagination" {
        val player = paper.addPlayer("available-quests")
        val world = paper.addSimpleWorld("em_primis")
        val otherWorld = paper.addSimpleWorld("em_primis_wormhole")
        player.teleport(Location(world, 0.0, 64.0, 0.0))
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, Component>>>()
            ru.arc.util.TextUtils.mm(secondArg<String>(),
                net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver(values.map { (name, value) ->
                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component(name, value)
                }))
        }
        var offers = (1..3).map { index ->
            DungeonQuestOffer("offer-$index", "Поход $index", "Проводник $index",
                Location(world, 10_000.0 + index, 64.0, 0.0), "Primis")
        } + DungeonQuestOffer("castle", "Тайна замка", "Стражник",
            Location(otherWorld, 25.0, 70.0, -8.0), "Дальний замок")
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, readQuests = { _, here -> here shouldBe true; emptyList() },
            readOffers = { offers + offers.take(1) }) { _, screen, _ -> shown += screen }
        val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        fun body() = shown.last().body.joinToString("\n") { plain.serialize(it.text) }

        menus.quests(player, here = true)
        body().contains("Можно взять сейчас: 4") shouldBe true
        body().contains("! Поход 1\nПроводник 1 · Primis\n10001, 64, 0 · 10001 м · ! на компасе") shouldBe true
        body().contains("Тайна замка") shouldBe false
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all", "next")
        shown.last().buttons.single { it.id.value == "next" }.onClick.handle(mockk())
        body().contains("! Тайна замка\nСтражник · Дальний замок\n25, 70, -8 · в другом мире") shouldBe true
        body().contains("Поход 1") shouldBe false

        offers = emptyList()
        shown.last().buttons.single { it.id.value == "scope_here" }.onClick.handle(mockk())
        body() shouldBe "Здесь пока нет заданий."
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all")
        shown.last().exitButton!!.id.value shouldBe "back"
    }

    "switching from local quests keeps foreign quest detail, history and abandonment on the selected page" {
        val player = paper.addPlayer("scope")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.panelView(player) } returns DungeonPanelView(player.world.uid, DungeonVisit("open"), null)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(firstArg<String>()) }
        var all = List(8) { DungeonQuestInfo(UUID.randomUUID(), "Задание $it", false, false, true, emptyList()) }
        val target = all[6].id
        val shown = mutableListOf<PaperDialogScreen>()
        var reopenList: (() -> Unit)? = null
        val menus = DungeonSaveMenus(dungeon,
            readQuests = { _, here -> if (here) emptyList() else all },
            readOffers = { emptyList() },
            abandonQuest = { _, id ->
                id shouldBe target
                all = all.filterNot { it.id == id }
                DungeonQuestAbandonChange.ABANDONED
            },
        ) { _, screen, reopen ->
            shown += screen
            if (screen.id == "dungeon.quests") reopenList = reopen
        }
        fun click(id: String) = shown.last().buttons.single { it.id.value == id }.onClick.handle(mockk())
        menus.quests(player)
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all")
        click("scope_all")
        click("next")
        click("scope_all")
        click("quest_0")
        shown.last().id shouldBe "dungeon.quest"
        reopenList!!.invoke()
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all", "quest_0", "quest_1", "previous")
        click("quest_0")
        click("abandon")
        click("confirm_abandon")
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all", "quest_0", "previous")
        click("scope_here")
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all")
    }

    "opening outside a run shows the complete global menu" {
        val player = paper.addPlayer("outside-main")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.panelView(player) } returns null
        every { dungeon.partiesAvailable() } returns true
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val data = mockk<DungeonAdventureService>(relaxed = true)
        every { data.stats(player) } returns emptyList()
        every { data.catalog(player) } returns listOf(mockk<DungeonCatalogEntry>(relaxed = true))
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon, adventure = data) { _, screen, _ -> shown += screen }.panel(player)
        shown.single().id shouldBe "dungeon.main"
        shown.single().columns shouldBe 2
        shown.single().buttons.map { it.id.value } shouldBe listOf(
            "catalog", "quests", "party", "classes", "skills", "gear", "bosses", "shop", "lost_loot", "travel", "stats", "guide",
        )
        shown.single().exitButton!!.closeDialogBeforeAction shouldBe false
        verify(exactly = 0) { dungeon.action(any(), any(), any()) }
    }

    "global menu reads zero nonzero and unavailable crystal balances" {
        val observed = mutableListOf<String?>()
        listOf("0", "27", null).forEach { balance ->
            val player = paper.addPlayer("balance-${observed.size}")
            val dungeon = mockk<EMDungeonQol>(relaxed = true)
            every { dungeon.panelView(player) } returns null
            every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
            val data = mockk<DungeonAdventureService>(relaxed = true)
            every { data.stats(player) } returns emptyList()
            val shown = mutableListOf<PaperDialogScreen>()
            DungeonSaveMenus(dungeon, crystals = { observed += balance; balance }, adventure = data) { _, screen, _ -> shown += screen }.main(player)
            observed.last() shouldBe balance
            shown.single().id shouldBe "dungeon.main"
        }
    }

    "global menu keeps unavailable return inside the teleport page" {
        val player = paper.addPlayer("outside-actions")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.panelView(player) } returns null
        every { dungeon.lastReturn(player) } returns null
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val data = mockk<DungeonAdventureService>(relaxed = true)
        every { data.stats(player) } returns emptyList()
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon, adventure = data) { _, screen, _ -> shown += screen }.main(player)
        shown.last().buttons.single { it.id.value == "travel" }.onClick.handle(mockk())
        shown.last().id shouldBe "dungeon.travel"
        shown.last().buttons.single { it.id.value == "return" }.also {
            it.closeDialogBeforeAction shouldBe false
            it.onClick.handle(mockk())
        }
        verify(exactly = 0) { dungeon.returnToLast(any(), any()) }
        shown.last().id shouldBe "dungeon.travel"
    }

    "global teleport page passes the captured safe departure to the return owner" {
        val player = paper.addPlayer("outside-return")
        val world = paper.addSimpleWorld("outside-return-world")
        val departure = DungeonDeparture(Location(world, 4.5, 71.0, -2.5, 180f, 12f), "run", 42L)
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.panelView(player) } returns null
        every { dungeon.lastReturn(player) } returns departure
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.travelMenu(player)
        shown.single().buttons.single { it.id.value == "return" }.also {
            it.closeDialogBeforeAction shouldBe true
            it.onClick.handle(mockk())
        }
        verify { dungeon.returnToLast(player, departure) }
    }

    "global menu opens from the dungeon panel and returns to the current run" {
        val player = paper.addPlayer("about")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("about-world")
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", name = "Пещера"), null)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon) { _, screen, _ -> screens += screen }
        menus.panel(player)
        screens.last().buttons.single { it.id.value == "global" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.main"
        screens.last().buttons.single { it.id.value == "current" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.panel"
    }

    "party section manages the native party directly without a command hop" {
        val player = paper.addPlayer("party")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("party-world")
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run"), null)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val parties = mockk<DungeonParties>()
        every { dungeon.partiesAvailable() } returns true
        every { dungeon.parties } returns parties
        every { parties.view(player) } returns DungeonPartyView(available = true)
        every { parties.create(player) } returns com.magmaguy.elitemobs.parties.PartyOperationResult.SUCCESS
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon) { _, screen, _ -> screens += screen }
        menus.panel(player)
        screens.last().buttons.any { it.id.value == "main" } shouldBe false
        screens.last().buttons.single { it.id.value == "party" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.party"
        screens.last().buttons.single { it.id.value == "create_party" }.onClick.handle(mockk())
        verify { parties.create(player) }
        screens.last().exitButton!!.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.panel"
        every { parties.view(player) } returns DungeonPartyView(available = false)
        screens.last().buttons.single { it.id.value == "party" }.onClick.handle(mockk())
        screens.last().buttons.map { it.id.value } shouldBe listOf("guide")
        screens.last().body.last().text shouldBe Component.text("<#d7b486>Группы EliteMobs на этом сервере недоступны или у вас нет доступа.")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
    }

    "quest detail switches tracking and abandons only after confirmation" {
        val player = paper.addPlayer("quest-actions")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.panelView(player) } returns DungeonPanelView(player.world.uid, DungeonVisit("open"), null)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val questId = UUID.randomUUID()
        var entries = listOf(DungeonQuestInfo(questId, "Поход", false, false, true, listOf("Зачистить 2 / 5")))
        val tracked = mutableListOf<Pair<UUID, Boolean>>()
        val abandoned = mutableListOf<UUID>()
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(
            dungeon,
            readQuests = { _, here -> here shouldBe true; entries },
            readOffers = { emptyList() },
            changeTracking = { _, id, enabled -> tracked += id to enabled; DungeonQuestTrackingChange.TRACKED },
            abandonQuest = { _, id -> abandoned += id; entries = emptyList(); DungeonQuestAbandonChange.ABANDONED },
        ) { _, screen, _ -> shown += screen }

        menus.quests(player)
        shown.last().buttons.single { it.id.value == "quest_0" }.onClick.handle(mockk())
        shown.last().buttons.single { it.id.value == "track" }.onClick.handle(mockk())
        tracked shouldBe listOf(questId to true)
        shown.last().id shouldBe "dungeon.quest"

        shown.last().buttons.single { it.id.value == "abandon" }.onClick.handle(mockk())
        shown.last().id shouldBe "dungeon.quest.abandon"
        abandoned shouldBe emptyList()
        shown.last().buttons.single { it.id.value == "confirm_abandon" }.onClick.handle(mockk())
        abandoned shouldBe listOf(questId)
        shown.last().id shouldBe "dungeon.quests"
        shown.last().buttons.map { it.id.value } shouldBe listOf("scope_here", "scope_all")
    }

    "locked classes point to the first instructor and keep navigation alive when the guide is absent" {
        val player = paper.addPlayer("beginner")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val service = mockk<DungeonClassService>()
        val first = dungeonClassForm("adventurer", "Приключенец").copy(unlocked = false)
        every { service.view(player) } returns DungeonClassesView(DungeonClassAvailability.READY,
            roots = listOf(first.id), forms = mapOf(first.id to first))
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, classService = service) { _, screen, _ -> shown += screen }
        val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        menus.classes(player)
        val directions = plain.serialize(shown.last().body.single().text)
        directions.contains("Роуэн") shouldBe true
        directions.contains("301, 91, 217") shouldBe true
        shown.last().buttons.single { it.id.value == "guild" }.also {
            it.closeDialogBeforeAction shouldBe true
            it.onClick.handle(mockk())
        }
        verify(exactly = 1) { dungeon.action(player, "tp", emptyList()) }

        every { dungeon.insideInstance(player) } returns true
        menus.classes(player)
        shown.last().buttons.map { it.id.value } shouldBe listOf("class_adventurer", "guide")
        shown.last().buttons.last().onClick.handle(mockk())
        shown.size shouldBe 3
        shown.last().id shouldBe "dungeon.classes"
        shown.last().body.any { plain.serialize(it.text).contains("Гайд сейчас недоступен") } shouldBe true
        shown.last().buttons.first().onClick.handle(mockk())
        shown.last().id shouldBe "dungeon.classes.adventurer"
        verify(exactly = 1) { dungeon.action(player, "tp", emptyList()) }
    }

    "class section shows a native progression page and selects an unlocked form" {
        val player = paper.addPlayer("classes")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val classes = mockk<DungeonClassService>()
        val form = dungeonClassForm("warrior", "Воин")
        every { classes.view(player) } returns DungeonClassesView(
            availability = DungeonClassAvailability.READY,
            roots = listOf(form.id),
            forms = mapOf(form.id to form),
        )
        every { classes.select(player, form.id) } returns DungeonClassChange.APPLIED
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, classService = classes) { _, screen, _ -> screens += screen }

        menus.classes(player)
        screens.last().id shouldBe "dungeon.classes"
        val rootButton = screens.last().buttons.single { it.id.value == "class_warrior" }
        rootButton.label shouldBe Component.text("<#c4abff><name> ›")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
        rootButton.tooltip shouldBe Component.text("<#e8dfd2><role><newline><newline><#e8dfd2>Открыть ветку класса")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
        rootButton.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.classes.warrior"
        val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        val detail = screens.last().body.joinToString("\n") { plain.serialize(it.text) }
        detail.contains("Получаемый урон: −5%") shouldBe true
        detail.contains("Предпросмотр") shouldBe true
        listOf("F +", "F, F", "Ресурс", "Восстанавливается", "Сильная атака").forEach {
            detail.contains(it) shouldBe false
        }
        screens.last().buttons.single { it.id.value == "class_select_warrior" }.onClick.handle(mockk())

        verify(exactly = 1) { classes.select(player, "warrior") }
        screens.last().id shouldBe "dungeon.classes.warrior"
        screens.last().body.first().text shouldBe Component.text("<#9bd48d>✔ Активирован класс <name>.")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
    }

    "class selection is muted while EliteMobs locks the run" {
        val player = paper.addPlayer("class-locked")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val classes = mockk<DungeonClassService>(relaxed = true)
        val form = dungeonClassForm("warrior", "Воин")
        every { classes.view(player) } returns DungeonClassesView(
            availability = DungeonClassAvailability.READY,
            runLocked = true,
            roots = listOf(form.id),
            forms = mapOf(form.id to form),
        )
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, classService = classes) { _, screen, _ -> screens += screen }

        menus.classes(player)
        screens.last().buttons.single { it.id.value == "class_warrior" }.onClick.handle(mockk())
        screens.last().buttons.single { it.id.value == "class_select_warrior" }.onClick.handle(mockk())

        verify(exactly = 0) { classes.select(any(), any()) }
    }

    "class detail puts selection before clearly labelled progression choices" {
        val player = paper.addPlayer("class-path")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val classes = mockk<DungeonClassService>()
        val root = dungeonClassForm("paladin", "Паладин").copy(children = listOf("guardian"))
        val child = dungeonClassForm("guardian", "Страж").copy(
            rootId = root.id,
            parentId = root.id,
            requiredLevel = 31,
            unlocked = false,
            blockers = listOf(DungeonClassRequirement("Броня", "12 / 30")),
        )
        every { classes.view(player) } returns DungeonClassesView(
            availability = DungeonClassAvailability.READY,
            roots = listOf(root.id),
            forms = mapOf(root.id to root, child.id to child),
        )
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, classService = classes) { _, screen, _ -> screens += screen }

        menus.classes(player)
        screens.last().buttons.single().onClick.handle(mockk())

        screens.last().buttons.map { it.id.value } shouldBe listOf("class_select_paladin", "class_guardian")
        screens.last().buttons.last().label shouldBe Component.text("<#ffffff>[Недоступно] <name> ›")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
        screens.last().buttons.last().tooltip shouldBe Component.text("<#e8dfd2>Откроется на <level> уровне<newline><newline><#e8dfd2>Показать требования и пассивы")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
    }

    "class admin can open a locked form from its detail" {
        val player = paper.addPlayer("class-admin")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val classes = mockk<DungeonClassService>()
        val grants = mockk<DungeonClassGrantService>()
        val form = dungeonClassForm("guardian", "Страж").copy(unlocked = false)
        every { classes.view(player) } returns DungeonClassesView(
            availability = DungeonClassAvailability.READY,
            roots = listOf(form.id),
            forms = mapOf(form.id to form),
        )
        every { grants.grant(player, form.id) } returns DungeonClassGrantResult(
            DungeonClassGrantResult.Status.APPLIED,
            form.id,
            form.name,
        )
        val screens = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(
            dungeon,
            classService = classes,
            classGrants = grants,
            canGrantClasses = { true },
        ) { _, screen, _ -> screens += screen }

        menus.classes(player)
        screens.last().buttons.single().onClick.handle(mockk())
        val adminButton = screens.last().buttons.single { it.id.value == "class_admin_grant_guardian" }
        adminButton.label shouldBe Component.text("<#c4a7e7>Открыть класс")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
        adminButton.onClick.handle(mockk())

        verify(exactly = 1) { grants.grant(player, form.id) }
        screens.last().body.first().text shouldBe Component.text("<#9bd48d>✔ Класс <name> открыт.")
            .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)
    }

    "only an eligible trainer page offers the native trial and captures its displayed fee" {
        val player = paper.addPlayer("class-trial")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val classes = mockk<DungeonClassService>()
        val trials = mockk<DungeonClassTrials>()
        val form = dungeonClassForm("warrior", "Воин").copy(unlocked = false, parentId = "adventurer")
        var view = DungeonClassesView(DungeonClassAvailability.READY, roots = listOf(form.id), forms = mapOf(form.id to form))
        every { classes.view(player) } answers { view }
        val quote = DungeonClassTrialQuote(form.id, 12.5, "12.5", 30)
        every { trials.quote(player, form.id) } returns quote
        every { trials.admit(player, quote) } returns Unit
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, classService = classes, classTrials = trials, canGrantClasses = { false }) {
            _, screen, _ -> shown += screen
        }
        menus.classDetail(player, form.id)
        shown.last().buttons.none { it.id.value.startsWith("class_trial_") } shouldBe true
        verify(exactly = 0) { trials.quote(any(), any()) }
        menus.classDetail(player, form.id, atTrainer = true)
        val trialButton = shown.last().buttons.single { it.id.value == "class_trial_warrior" }
        trialButton.closeDialogBeforeAction shouldBe true
        shown.last().exitButton shouldBe null
        shown.last().buttons.none { it.id.value == "class_adventurer" } shouldBe true
        trialButton.onClick.handle(mockk())
        verify(exactly = 1) { trials.admit(player, quote) }

        view = view.copy(runLocked = true)
        trialButton.onClick.handle(mockk())
        verify(exactly = 1) { trials.admit(player, quote) }
        shown.last().buttons.none { it.id.value.startsWith("class_trial_") } shouldBe true
        view = view.copy(runLocked = false)
        every { trials.quote(player, form.id) } returns null
        menus.classDetail(player, form.id, atTrainer = true)
        shown.last().buttons.none { it.id.value.startsWith("class_trial_") } shouldBe true
    }

    "trainer navigation retains its branch but cannot enroll a different root instructor" {
        val player = paper.addPlayer("class-trial-branch")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val classes = mockk<DungeonClassService>()
        val trials = mockk<DungeonClassTrials>()
        val root = dungeonClassForm("adventurer", "Искатель").copy(children = listOf("warrior"))
        val warrior = dungeonClassForm("warrior", "Воин").copy(parentId = root.id, children = listOf("berserker"))
        val child = dungeonClassForm("berserker", "Берсерк").copy(parentId = warrior.id, rootId = warrior.id, unlocked = false)
        every { classes.view(player) } returns DungeonClassesView(DungeonClassAvailability.READY,
            forms = listOf(root, warrior, child).associateBy { it.id })
        every { trials.quote(player, any()) } answers {
            if (secondArg<String>() == child.id) DungeonClassTrialQuote(child.id, 40.0, "40", 60) else null
        }
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, classService = classes, classTrials = trials, canGrantClasses = { false }) {
            _, screen, _ -> shown += screen
        }
        menus.classDetail(player, root.id, atTrainer = true)
        shown.last().buttons.single { it.id.value == "class_warrior" }.onClick.handle(mockk())
        shown.last().buttons.single { it.id.value == "class_berserker" }.onClick.handle(mockk())
        shown.last().buttons.none { it.id.value.startsWith("class_trial_") } shouldBe true
        verify(exactly = 0) { trials.quote(player, child.id) }

        menus.classDetail(player, warrior.id, atTrainer = true)
        shown.last().buttons.single { it.id.value == "class_berserker" }.onClick.handle(mockk())
        shown.last().buttons.any { it.id.value == "class_trial_berserker" } shouldBe true
        shown.last().buttons.single { it.id.value == "class_warrior" }.onClick.handle(mockk())
        shown.last().exitButton shouldBe null
        shown.last().buttons.none { it.id.value == "class_adventurer" } shouldBe true
    }

    "root close is separate from the quit action" {
        val player = paper.addPlayer("viewer")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("dungeon")
        val saves = DungeonSaveView(world.uid, "run", emptyList(), null, null)
        every { dungeon.view(player) } returns saves
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", instanced = true), saves)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        var screen: PaperDialogScreen? = null
        DungeonSaveMenus(dungeon) { _, shown, _ -> screen = shown }.panel(player)
        screen!!.exitButton!!.onClick.handle(mockk())
        verify(exactly = 0) { dungeon.quit(any()) }
        val quit = screen!!.buttons.single { it.id.value == "quit" }
        quit.closeDialogBeforeAction shouldBe true
        quit.onClick.handle(mockk())
        verify { dungeon.panelAction(player, any(), "quit") }
    }

    "autosave settings apply one choice without closing and return to saves" {
        val player = paper.addPlayer("interval")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("interval-world")
        every { dungeon.view(player) } returns DungeonSaveView(world.uid, "run", emptyList(), null, null)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        every { dungeon.canConfigureAutosaves() } returns true
        every { dungeon.autosaveSeconds(player) } returns 120
        every { dungeon.setAutosaveSeconds(player, 60) } returns DungeonSaveEdit(true, Component.empty())
        val screens = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> screens += screen }.open(player)
        screens.last().buttons.single { it.id.value == "autosaves" }.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.autosaves"
        screens.last().buttons.map { it.id.value } shouldBe listOf("auto_60", "auto_120", "auto_300", "auto_0")
        screens.last().buttons.all { !it.closeDialogBeforeAction } shouldBe true
        val initial = screens.size
        screens.last().buttons.single { it.id.value == "auto_120" }.onClick.handle(mockk())
        screens.size shouldBe initial + 1
        screens.last().id shouldBe "dungeon.autosaves"
        verify(exactly = 0) { dungeon.setAutosaveSeconds(any(), any()) }
        screens.last().exitButton!!.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.saves"
        screens.last().buttons.single { it.id.value == "autosaves" }.onClick.handle(mockk())
        screens.last().buttons.single { it.id.value == "auto_120" }.onClick.handle(mockk())
        screens.last().buttons.single { it.id.value == "auto_60" }.onClick.handle(mockk())
        verify(exactly = 1) { dungeon.setAutosaveSeconds(player, 60) }
        screens.last().id shouldBe "dungeon.autosaves"
        screens.last().exitButton!!.onClick.handle(mockk())
        screens.last().id shouldBe "dungeon.saves"
    }

    "history reopener reads updated autosave interval instead of the old saves snapshot" {
        val player = paper.addPlayer("fresh-settings")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("fresh-settings-world")
        every { dungeon.view(player) } returns DungeonSaveView(world.uid, "run", emptyList(), null, null)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        every { dungeon.canConfigureAutosaves() } returns true
        var seconds = 120
        every { dungeon.autosaveSeconds(player) } answers { seconds }
        every { dungeon.autosaveDescription(player) } answers { Component.text("interval=$seconds") }
        every { dungeon.setAutosaveSeconds(player, 60) } answers { seconds = 60; DungeonSaveEdit(true, Component.empty()) }
        val screens = mutableListOf<PaperDialogScreen>()
        val reopeners = mutableMapOf<String, () -> Unit>()
        DungeonSaveMenus(dungeon) { _, screen, reopen -> screens += screen; reopen?.let { reopeners[screen.id] = it } }.open(player)
        val reopenSaves = reopeners.getValue("dungeon.saves")
        screens.last().buttons.single { it.id.value == "autosaves" }.onClick.handle(mockk())
        screens.last().buttons.single { it.id.value == "auto_60" }.onClick.handle(mockk())
        reopenSaves()
        screens.last().id shouldBe "dungeon.saves"
        screens.last().body[1].text shouldBe Component.text("interval=60")
    }

    "start exists only while the instance is waiting and menus have no refresh action" {
        val player = paper.addPlayer("viewer")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("dungeon")
        val saves = DungeonSaveView(world.uid, "run", emptyList(), null, null)
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", waiting = false, canResume = true, instanced = true), saves)
        var screen: PaperDialogScreen? = null
        DungeonSaveMenus(dungeon) { _, shown, _ -> screen = shown }.panel(player)
        screen!!.buttons.none { it.id.value == "start" } shouldBe true
        screen!!.buttons.none { it.id.value == "refresh" } shouldBe true

        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", waiting = true, canResume = false, instanced = true), saves)
        DungeonSaveMenus(dungeon) { _, shown, _ -> screen = shown }.panel(player)
        screen!!.buttons.any { it.id.value == "start" } shouldBe true
        screen!!.buttons.none { it.id.value == "refresh" } shouldBe true
        screen!!.buttons.single { it.id.value == "start" }.onClick.handle(mockk())
        verify { dungeon.panelAction(player, any(), "start") }
    }

    "save captures expected view and shows error in the form" {
        val player = paper.addPlayer("editor")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("dungeon")
        val expected = DungeonSaveView(world.uid, "run", emptyList(), null, null)
        every { dungeon.view(player) } returns expected
        every { dungeon.saveBlockReason(player, expected) } returns null
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        every { dungeon.save(player, "base", expected) } returns DungeonSaveEdit(false, Component.text("error"))
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.open(player)
        shown.last().buttons.single { it.id.value == "save" }.onClick.handle(mockk<PaperDialogClickContext> {
            every { text(any()) } returns ""
        })
        shown.last().buttons.single { it.id.value == "save" }.onClick.handle(mockk<PaperDialogClickContext> {
            every { text(any()) } returns "base"
        })
        verify { dungeon.save(player, "base", expected) }
        shown.last().id shouldBe "dungeon.saves.save"
        shown.last().inputs.single().initial shouldBe "base"
    }

    "renders a blocked save before opening the form and never writes from its muted button" {
        val player = paper.addPlayer("blocked")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("dungeon")
        val expected = DungeonSaveView(world.uid, "run", emptyList(), null, null)
        every { dungeon.view(player) } returns expected
        every { dungeon.saveBlockReason(player, expected) } returns null
        every { dungeon.saveBlockReason(player, expected) } returns Component.text("В бою")
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.open(player)
        val save = shown.single().buttons.single { it.id.value == "save" }
        save.tooltip shouldBe Component.text("В бою")
        save.onClick.handle(mockk<PaperDialogClickContext> { every { text(any()) } returns "ignored" })
        verify(exactly = 0) { dungeon.save(any(), any(), any()) }
    }

    "point detail, back, and delete confirmation use the captured point view" {
        val player = paper.addPlayer("points")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val world = paper.addSimpleWorld("dungeon")
        val point = DungeonSavePoint("point-id", "Boss", DungeonSaveKind.MANUAL, Location(world, 1.0, 2.0, 3.0), 100L)
        val expected = DungeonSaveView(world.uid, "run", listOf(point), null, null)
        every { dungeon.view(player) } returns expected
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        every { dungeon.remove(player, point, expected) } returns DungeonSaveEdit(true, Component.text("removed"))
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.open(player)
        shown.last().buttons.single { it.id.value == "point_0" }.onClick.handle(mockk())
        shown.last().exitButton!!.onClick.handle(mockk())
        shown.last().buttons.single { it.id.value == "point_0" }.onClick.handle(mockk())
        shown.last().buttons.single { it.id.value == "remove" }.onClick.handle(mockk())
        shown.last().buttons.single { it.id.value == "confirm" }.onClick.handle(mockk())
        verify { dungeon.remove(player, point, expected) }
    }
})

private fun dungeonClassForm(id: String, name: String) = DungeonClassForm(
    id = id,
    name = name,
    rootId = id,
    parentId = null,
    children = emptyList(),
    path = listOf(name),
    unlocked = true,
    selected = false,
    active = false,
    requiredLevel = 1,
    level = 1,
    cap = 20,
    xp = "0 / 100",
    foundations = listOf(DungeonClassRequirement("Мечи", "10 / 10")),
    blockers = emptyList(),
    weapons = listOf("Мечи"),
    passives = listOf(DungeonClassPassive(name, 1, listOf(
        DungeonClassPassiveEffect("Получаемый урон", -.05, true),
    ))),
)

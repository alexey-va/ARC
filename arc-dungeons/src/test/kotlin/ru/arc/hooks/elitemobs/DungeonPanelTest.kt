package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Location
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class DungeonPanelTest : FreeSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "default panel exposes native actions for lobby, open, and ongoing visits" {
        val player = paper.addPlayer("panel")
        val world = paper.addSimpleWorld("dungeon")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.continuation(player) } returns null
        every { dungeon.partiesAvailable() } returns true
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()
        val visits = listOf(
            DungeonVisit("lobby", waiting = true, instanced = true, contentId = "crypt"),
            DungeonVisit("open", instanced = false, contentId = "forest"),
            DungeonVisit("ongoing", canResume = true, instanced = true, contentId = "crypt"),
        )
        for (visit in visits) {
            every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, visit, null)
            DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.panel(player)
            shown.last().id shouldBe "dungeon.panel"
            val ids = shown.last().buttons.map { it.id.value }
            ids.contains("saves") shouldBe false
            ids.contains("entry") shouldBe false
            ids.contains("resume") shouldBe false
            ids shouldContain "party"
            ids shouldContain "bestiary"
            ids.last() shouldBe "global"
            ids.contains("panel_padding") shouldBe false
            ids.contains("scoreboard") shouldBe false
            ids.contains("about") shouldBe false
            ids.contains("quit") shouldBe true
            ids.contains("start") shouldBe visit.waiting
            if (visit.waiting) ids.take(2) shouldBe listOf("start", "party")
            shown.last().buttons.single { it.id.value == "quit" }.onClick.handle(mockk())
            verify { dungeon.panelAction(player, DungeonPanelView(world.uid, visit, null), "quit") }
        }
        shown.first().buttons.single { it.id.value == "start" }.closeDialogBeforeAction shouldBe true
    }

    "starting and stopped runs do not expose a stale objective or another start" {
        val player = paper.addPlayer("goal")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        val run = DungeonVisit("mine", instanced = true, objective = "Король")
        every { dungeon.continuation(player) } returns null
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(firstArg<String>()) }
        val menus = DungeonSaveMenus(dungeon, readQuests = { _, _ -> emptyList() }) { _, screen, _ ->
            val visit = dungeon.panelView(player)!!.visit
            for (pack in listOf(false, true)) {
                val plain = DungeonAtlasTestText(pack)
                val keys = screen.body.joinToString("\n") { plain.serialize(it.text) }
                keys.contains("panel.starting") shouldBe visit.starting
                keys.contains("panel.objective") shouldBe (visit.canResume && !visit.objective.isNullOrBlank())
            }
            screen.buttons.none { it.id.value == "start" } shouldBe true
        }
        for (visit in listOf(run.copy(starting = true, canResume = false), run, run.copy(objective = null), run.copy(canResume = false))) {
            every { dungeon.panelView(player) } returns DungeonPanelView(player.world.uid, visit, null)
            menus.panel(player)
        }
    }

    "panel cards show real quest and bestiary progress without save counts or false zeroes" {
        val player = paper.addPlayer("progress")
        val world = paper.addSimpleWorld("progress-dungeon")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.continuation(player) } returns null
        val saves = DungeonSaveView(world.uid, "run", emptyList(), world.spawnLocation, null)
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid,
            DungeonVisit("run", contentId = "crypt"), saves)
        every { dungeon.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, Component>>>()
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(secondArg<String>(),
                net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver(values.map { (name, value) ->
                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component(name, value)
                }))
        }
        var quests: List<DungeonQuestInfo>? = listOf(
            DungeonQuestInfo(java.util.UUID.randomUUID(), "Сданные цели", false, true, true,
                listOf("Цель", "Вернуться к NPC"), listOf(DungeonQuestGoalState.COMPLETE, DungeonQuestGoalState.NEXT)),
            DungeonQuestInfo(java.util.UUID.randomUUID(), "В пути", true, false, true,
                listOf("Цель", "Цель"), listOf(DungeonQuestGoalState.COMPLETE, DungeonQuestGoalState.ACTIVE)),
        )
        var discovered: Int? = 7
        var total = 12
        val classes = mockk<DungeonClassService>()
        every { classes.view(player) } returns DungeonClassesView(DungeonClassAvailability.READY)
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon, classService = classes, readQuests = { _, here -> here shouldBe true; quests }, bestiaryProgress = { owner, content ->
            owner shouldBe player
            content shouldBe "crypt"
            DungeonBestiaryProgress(discovered, total)
        }) { _, screen, _ -> shown += screen }
        fun button(id: String) = shown.last().buttons.single { it.id.value == id }
        fun hint(id: String) = DungeonAtlasTestText().serialize(button(id).tooltip)
        menus.panel(player)
        for (pack in listOf(false, true)) {
            val plain = DungeonAtlasTestText(pack)
            for ((id, title, metric) in listOf(Triple("quests", "Задания", "1/2"), Triple("bestiary", "Бестиарий", "7/12"))) {
                val label = plain.serialize(button(id).label)
                label.contains(title) shouldBe true
                label.contains(metric) shouldBe true
                label.contains("·") shouldBe false
            }
            val body = shown.last().body.joinToString("\n") { plain.serialize(it.text) }
            listOf("Ручные точки", "Автоточки").forEach { body.contains(it) shouldBe false }
        }
        listOf("1 / 2 к сдаче", "Цели заданий", "2 / 3").forEach { hint("quests").contains(it) shouldBe true }
        listOf("Изучено врагов", "7 / 12").forEach { hint("bestiary").contains(it) shouldBe true }
        quests = null
        discovered = null
        menus.panel(player)
        hint("quests").contains("Загружается…") shouldBe true
        hint("bestiary").contains("… / 12") shouldBe true
        hint("quests").contains("Цели заданий") shouldBe false
        hint("bestiary").contains("0 / 12") shouldBe false
        DungeonAtlasTestText().serialize(button("bestiary").label).contains("…/12") shouldBe true
        quests = emptyList()
        menus.panel(player)
        hint("quests").contains("Нет активных") shouldBe true
        // The live Primis catalogue is wider than the small fixture even on a first visit.
        total = 238
        for (count in listOf(0, 238, null)) {
            discovered = count
            menus.panel(player)
            val counter = "${count ?: "…"}/238"
            for (pack in listOf(true, false)) {
                val plain = DungeonAtlasTestText(pack)
                val label = plain.serialize(button("bestiary").label)
                label.contains(if (pack) "Враги" else "Бестиарий") shouldBe true
                label.contains(counter) shouldBe true
                label.removeSuffix(" ›").replace(counter, "").contains("…") shouldBe false
                shown.last().body.any { plain.serialize(it.text).contains("Класс не выбран") } shouldBe true
            }
            hint("bestiary").contains("Бестиарий") shouldBe true
        }
        exportDungeonScreens("panel-progress", shown)
    }

    "saves action opens the child and child back returns to the root" {
        val player = paper.addPlayer("navigation")
        val world = paper.addSimpleWorld("dungeon")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.continuation(player) } returns null
        val view = DungeonSaveView(world.uid, "run", emptyList(), Location(world, 0.0, 70.0, 0.0), null)
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run", canResume = true), view)
        every { dungeon.view(player) } returns view
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.panel(player)
        shown.last().buttons.map { it.id.value }.contains("entry") shouldBe true
        shown.last().buttons.map { it.id.value }.contains("resume") shouldBe false
        shown.last().buttons.single { it.id.value == "saves" }.onClick.handle(mockk())
        shown.last().id shouldBe "dungeon.saves"
        shown.last().exitButton!!.onClick.handle(mockk())
        shown.last().id shouldBe "dungeon.panel"
    }

    "continuation is an explicit root action tied to the displayed saved departure" {
        val player = paper.addPlayer("continue")
        val world = paper.addSimpleWorld("continue-dungeon")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.continuation(player) } returns null
        val expected = DungeonSaveView(world.uid, "run", emptyList(), world.spawnLocation, Location(world, 12.0, 70.0, 4.0))
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run"), expected)
        every { dungeon.continuation(player) } returns expected
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()
        val menus = DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }
        menus.panel(player)
        shown.last().buttons.map { it.id.value }.contains("entry") shouldBe true
        val resume = shown.last().buttons.single { it.id.value == "resume" }
        resume.closeDialogBeforeAction shouldBe true
        verify(exactly = 0) { dungeon.travel(player, any(), any()) }
        resume.onClick.handle(mockk())
        verify(exactly = 1) { dungeon.travel(player, expected, "exit") }
        every { dungeon.continuation(player) } returns null
        menus.panel(player)
        shown.last().buttons.map { it.id.value }.contains("resume") shouldBe false
        verify(exactly = 1) { dungeon.travel(player, expected, "exit") }
    }

    "root and child footers follow the default back preference" {
        val player = paper.addPlayer("footer")
        val world = paper.addSimpleWorld("dungeon")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.continuation(player) } returns null
        val view = DungeonSaveView(world.uid, "run", emptyList(), null, null)
        every { dungeon.panelView(player) } returns DungeonPanelView(world.uid, DungeonVisit("run"), view)
        every { dungeon.view(player) } returns view
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.panel(player)
        shown.last().buttons.map { it.id.value }.contains("saves") shouldBe true
        shown.last().buttons.map { it.id.value }.contains("entry") shouldBe false
        shown.last().buttons.map { it.id.value }.contains("resume") shouldBe false
        shown.last().exitButton!!.id.value shouldBe "back"
        shown.last().buttons.single { it.id.value == "saves" }.onClick.handle(mockk())
        shown.last().exitButton!!.id.value shouldBe "back"
    }

    "panel actions carry the displayed expected view to the authoritative qol" {
        val player = paper.addPlayer("stale")
        val world = paper.addSimpleWorld("dungeon")
        val dungeon = mockk<EMDungeonQol>(relaxed = true)
        every { dungeon.continuation(player) } returns null
        val expected = DungeonPanelView(world.uid, DungeonVisit("run", waiting = true, instanced = true), null)
        every { dungeon.panelView(player) } returns expected
        every { dungeon.text(any(), any(), *anyVararg()) } answers { Component.text(secondArg<String>()) }
        var action: String? = null
        every { dungeon.panelAction(player, expected, any()) } answers { action = thirdArg() }
        val shown = mutableListOf<PaperDialogScreen>()
        DungeonSaveMenus(dungeon) { _, screen, _ -> shown += screen }.panel(player)
        shown.single().buttons.map { it.id.value }.contains("party") shouldBe false
        shown.single().buttons.single { it.id.value == "start" }.onClick.handle(mockk<PaperDialogClickContext>(relaxed = true))
        verify { dungeon.panelAction(player, expected, "start") }
        action shouldBe "start"
    }
})

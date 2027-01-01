package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.entity.Player
import ru.arc.paper.api.ArcSidebarFrame
import ru.arc.paper.api.ArcSidebarHandle
import java.util.UUID
import java.util.concurrent.CompletableFuture

class DungeonScoreboardTest : FreeSpec({
    "refresh gathers native panel data and async reads use snapshots only" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        every { qol.scoreboardView(player) } returns DungeonScoreboardView(
            DungeonVisit("run", name = "Крипта", stats = DungeonVisitStats(3, "normal", 12)), true)
        every { qol.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, net.kyori.adventure.text.Component>>>().toMap()
            val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
            val body = values.entries.fold(secondArg<String>()) { text, (key, value) ->
                text.replace("<$key>", plain.serialize(value))
            }
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(body)
        }
        val sidebar = mockk<ArcSidebarHandle>(relaxed = true)
        val frame = slot<ArcSidebarFrame>()
        val board = DungeonScoreboard(
            qol,
            sidebar = sidebar,
            party = { null },
            combatClass = { DungeonCombatClass("Оккультист", 39) },
        ) { "42" }
        board.refresh(listOf(player))
        verify(exactly = 1) { sidebar.show(player, capture(frame)) }
        frame.captured.hiddenNameEntries shouldBe emptySet()
        frame.captured.rows.map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize) shouldBe
            scoreboardLines(board, id)
        CompletableFuture.supplyAsync { board.value(id, "line_1") }.get() shouldBe "Крипта"
        board.value(id, "active") shouldBe "true"
        val lines = scoreboardLines(board, id)
        lines.joinToString("\n") shouldContain "Кристаллы"
        lines shouldBe listOf(
            "Крипта",
            "Открытый данж",
            "Прохождение идёт",
            "",
            "| Уровень: 12",
            "| Сложность: Обычная",
            "| Участников: 3",
            "| Оккультист · ур. 39",
            "| Кристаллы: 💎 42",
            "",
            "Shift + F — меню данжа",
        )
    }

    "long dungeon names wrap at word boundaries without widening the sidebar" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        every { qol.scoreboardView(player) } returns DungeonScoreboardView(
            DungeonVisit(
                "run",
                name = "&f⚔ &a[ур. на выбор] &bПодземелье Освящённого призыва в долине",
                instanced = true,
            ),
            true,
        )
        every { qol.text(any(), any(), *anyVararg()) } answers {
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(secondArg<String>())
        }

        val board = DungeonScoreboard(qol, party = { null }) { null }
        board.refresh(listOf(player))

        visibleText(board.value(id, "line_1")) shouldBe "Подземелье Освящённого призыва"
        visibleText(board.value(id, "line_2")) shouldBe "в долине"
        visibleText(board.value(id, "line_3")) shouldBe "Отдельное прохождение"
    }

    "legacy difficulty labels are plain components even with formatted Russian text or literal tags" {
        val qol = mockk<EMDungeonQol>()
        val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        plain.serialize(dungeonDifficulty(qol, "§a§lЛёгкий")) shouldBe "Лёгкая"
        plain.serialize(dungeonDifficulty(qol, "&6&lЛегендарный&2")) shouldBe "Легендарная"
        plain.serialize(dungeonDifficulty(qol, "§e&l<bold>Особый")) shouldBe "<bold>Особый"
        plain.serialize(dungeonDisplayName(DungeonVisit("run", name = "", contentId = "spn_the_hell_ring"))) shouldBe
            "Адское кольцо"
    }

    "the Legends sidebar survives repeated refresh during the start countdown" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        every { qol.scoreboardView(player) } returns DungeonScoreboardView(
            DungeonVisit("run", instanced = true, canResume = false, starting = true,
                contentId = "spn_legends_of_the_guild", stats = DungeonVisitStats(1, "§a§lЛёгкий", 150)), true)
        every { qol.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, net.kyori.adventure.text.Component>>>()
            val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
            val body = values.fold(secondArg<String>()) { text, (key, value) -> text.replace("<$key>", plain.serialize(value)) }
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(body)
        }
        val board = DungeonScoreboard(qol, party = { null }, combatClass = { null }, quest = { null }, crystals = { null })
        repeat(2) { board.refresh(listOf(player)) }
        val lines = scoreboardLines(board, id)
        lines.first() shouldBe "Легенды гильдии"
        lines[2] shouldBe "Поход начинается…"
        lines.joinToString() shouldContain "Сложность: Лёгкая"
    }

    "hex colour codes survive wrapping and do not consume visible width" {
        val lines = wrapLegacyScoreboardText("§#12ab34Очень длинное название", 12, 3)

        lines.map(::visibleText) shouldBe listOf("Очень", "длинное", "название")
        lines.all { it.startsWith("§#12ab34") } shouldBe true
    }

    "nonparticipant in an instance gets an observer board and an absent dungeon clears it" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        var view: DungeonScoreboardView? = DungeonScoreboardView(
            DungeonVisit("run", instanced = true, objective = "Гоблины · 2 / 3"), false)
        every { qol.scoreboardView(player) } answers { view }
        every { qol.text(any(), any(), *anyVararg()) } answers {
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(secondArg<String>())
        }
        val board = DungeonScoreboard(qol, party = { null }) { null }
        board.refresh(listOf(player)); board.value(id, "active") shouldBe "true"
        (1..15).map { board.value(id, "line_$it") }.joinToString("\n") shouldContain "вы вне состава"
        (1..15).map { board.value(id, "line_$it") }.joinToString("\n") shouldContain "Меню похода — для участников"
        scoreboardLines(board, id).contains("Отдельное прохождение") shouldBe true
        view = null
        board.refresh(listOf(player)); board.value(id, "active") shouldBe "false"
    }

    "finished state and open unknown stats stay explicit and truthful" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        every { qol.scoreboardView(player) } returns DungeonScoreboardView(DungeonVisit("run", canResume = false), true)
        every { qol.text(any(), any(), *anyVararg()) } answers {
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(secondArg<String>())
        }
        val board = DungeonScoreboard(qol, party = { null }) { null }
        board.refresh(listOf(player))
        board.value(id, "active") shouldBe "true"
        (1..15).map { board.value(id, "line_$it") }.joinToString("\n") shouldContain "Поход окончен"
        board.clear()
        board.value(id, "active") shouldBe "false"
    }

    "party section shows the leader and members without exceeding the sidebar limit" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        every { qol.scoreboardView(player) } returns DungeonScoreboardView(
            DungeonVisit("run", name = "Крипта", instanced = true, stats = DungeonVisitStats(5, "hard", 20)), true)
        every { qol.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, net.kyori.adventure.text.Component>>>().toMap()
            val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
            values.entries.fold(secondArg<String>()) { text, (key, value) -> text.replace("<$key>", plain.serialize(value)) }
                .let(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage()::deserialize)
        }
        val party = DungeonPartyView(
            available = true,
            inParty = true,
            members = listOf(
                DungeonPartyMember("Лидер", leader = true, online = true),
                DungeonPartyMember("Друг", leader = false, online = true),
            ),
        )
        val board = DungeonScoreboard(qol, party = { party }) { "42" }

        board.refresh(listOf(player))

        val lines = scoreboardLines(board, id)
        lines.joinToString("\n") shouldContain "Группа · 2"
        lines.joinToString("\n") shouldContain "★ Лидер"
        lines.joinToString("\n") shouldContain "● Друг"
        lines.count { it.isNotBlank() } shouldBe 11
        lines.count { it.isBlank() } shouldBe 3
        lines.first() shouldBe "Крипта"
        lines.last() shouldBe "Shift + F — меню данжа"
    }

    "active Mines objectives take priority without changing quest tracking or overflowing a full party frame" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        val mines = DungeonVisit("run", instanced = true, contentId = "the_mines_dungeon",
            stats = DungeonVisitStats(5, "hard", 20),
            objective = "Одолейте четырёх стражей и Плетельщицу душ Дайне · 2 / 5")
        var visit = mines
        every { qol.scoreboardView(player) } answers { DungeonScoreboardView(visit, true) }
        val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        every { qol.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, net.kyori.adventure.text.Component>>>()
            val body = values.fold(secondArg<String>()) { text, (key, value) -> text.replace("<$key>", plain.serialize(value)) }
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(body)
        }
        val quest = DungeonQuestInfo(UUID.randomUUID(), "Крушение!", true, false, true, listOf("Найдите маяк"))
        var questReads = 0
        val party = DungeonPartyView(available = true, inParty = true,
            members = List(5) { DungeonPartyMember("Игрок${it + 1}", leader = it == 0, online = true) })
        val sidebar = mockk<ArcSidebarHandle>(relaxed = true)
        val frame = slot<ArcSidebarFrame>()
        val board = DungeonScoreboard(qol, sidebar = sidebar, party = { party },
            combatClass = { DungeonCombatClass("Оккультист", 39) }, crystals = { "42" },
            quest = { questReads++; quest })

        board.refresh(listOf(player))
        verify(exactly = 1) { sidebar.show(player, capture(frame)) }
        val rows = frame.captured.rows.map(plain::serialize)
        rows.size shouldBe ArcSidebarFrame.MAX_ROWS
        rows.take(3) shouldBe listOf("Шахты", "○ Одолейте четырёх стражей и", "Плетельщицу душ Дайне · 2 / 5")
        rows.joinToString("\n") shouldContain "★ Игрок1"
        rows.last() shouldBe "Shift + F — меню данжа"

        visit = mines.copy(objective = "Победите противника с необычайно длинным именем на нижнем уровне шахты · 123 / 500")
        board.refresh(listOf(player))
        scoreboardLines(board, id)[1] shouldContain "123 / 500"
        questReads shouldBe 0

        visit = DungeonVisit("open", contentId = "primis_adventure")
        board.refresh(listOf(player))
        scoreboardLines(board, id).take(2) shouldBe listOf("Задание · Крушение!", "○ Найдите маяк")
        questReads shouldBe 1
    }

    "tracked quest replaces low-priority dungeon overview and keeps compact goal counters" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val qol = mockk<EMDungeonQol>()
        every { qol.scoreboardView(player) } returns DungeonScoreboardView(
            DungeonVisit("run", name = "Крипта", stats = DungeonVisitStats(3, "normal", 12)), true)
        every { qol.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, net.kyori.adventure.text.Component>>>().toMap()
            val plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
            values.entries.fold(secondArg<String>()) { text, (key, value) -> text.replace("<$key>", plain.serialize(value)) }
                .let(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage()::deserialize)
        }
        val quest = DungeonQuestInfo(
            UUID.randomUUID(), "Крушение!", tracked = true, complete = false, trackable = true,
            lines = listOf(
                "Скелеты 3 / 10",
                "Найти очень длинно названный реликт 123 / 500",
                "Вернуться к капитану",
                "Открыть дверь",
            ),
            lineStates = listOf(
                DungeonQuestGoalState.ACTIVE,
                DungeonQuestGoalState.ACTIVE,
                DungeonQuestGoalState.COMPLETE,
                DungeonQuestGoalState.NEXT,
            ),
        )
        val board = DungeonScoreboard(
            qol,
            party = { null },
            combatClass = { DungeonCombatClass("Оккультист", 39) },
            crystals = { "42" },
            quest = { quest },
        )

        board.refresh(listOf(player))

        val lines = scoreboardLines(board, id)
        lines.first() shouldBe "Задание · Крушение!"
        lines.joinToString("\n") shouldContain "○ Скелеты 3 / 10"
        lines.joinToString("\n") shouldContain "123 / 500"
        lines.joinToString("\n") shouldContain "▶ Открыть дверь"
        lines.joinToString("\n").contains("Вернуться к капитану") shouldBe false
        lines.joinToString("\n").contains("… ещё") shouldBe false
        lines.joinToString("\n").contains("Крипта") shouldBe false
        lines.joinToString("\n").contains("Прохождение идёт") shouldBe false
        (lines.size <= 15) shouldBe true
        lines.last() shouldBe "Shift + F — меню данжа"
    }

    "section spacing has no leading or trailing rows and keeps every blank separator" {
        val rows = joinDungeonScoreboardSections(
            emptyList(),
            listOf("Поход"),
            emptyList(),
            listOf("Группа"),
            listOf("Меню"),
        )

        rows.map(::visibleText) shouldBe listOf("Поход", "", "Группа", "", "Меню")
        rows.filter(String::isEmpty).size shouldBe 2
    }
})

private fun scoreboardLines(board: DungeonScoreboard, playerId: UUID): List<String> =
    (1..15).map { visibleText(board.value(playerId, "line_$it")) }.dropLastWhile(String::isEmpty)

private fun visibleText(value: String): String =
    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(
        net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder()
            .character('§')
            .hexColors()
            .build()
            .deserialize(value),
    )

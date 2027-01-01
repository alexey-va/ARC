package ru.arc.hooks.elitemobs

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player
import ru.arc.dungeons.api.ArcDungeonNavigation
import ru.arc.util.TextUtils
import ru.arc.dungeons.menu.DungeonsMenus
import ru.arc.paper.menu.DialogTables
import ru.arc.dungeons.menu.MenuEscapeBehavior
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal class DungeonSaveMenus(
    private val dungeon: EMDungeonQol,
    private val crystals: (Player) -> String? = ::readDungeonCrystals,
    private val readQuests: (Player, Boolean) -> List<DungeonQuestInfo>? = ::readDungeonQuests,
    private val changeTracking: (Player, UUID, Boolean) -> DungeonQuestTrackingChange = ::changeDungeonQuestTracking,
    private val abandonQuest: (Player, UUID) -> DungeonQuestAbandonChange = ::abandonDungeonQuest,
    private val classService: DungeonClassService = NativeDungeonClassService,
    private val classTrials: DungeonClassTrials = NativeDungeonClassTrials,
    private val classGrants: DungeonClassGrantService = NativeDungeonClassGrantService,
    private val canGrantClasses: (Player) -> Boolean = { it.hasPermission("arc.dungeon.admin.classgrant") },
    private val adventure: DungeonAdventureService = NativeDungeonAdventureService,
    private val bestiaryProgress: (Player, String) -> DungeonBestiaryProgress = { player, contentId ->
        dungeon.bestiary.progress(player.uniqueId, contentId)
    },
    private val readOffers: (Player) -> List<DungeonQuestOffer>? = ::readAvailableDungeonQuests,
    private val show: (Player, PaperDialogScreen, (() -> Unit)?) -> Unit = { player, screen, reopen ->
        val close = PaperDialogButton(PaperDialogActionId.of("close"), dungeon.text("saves.dialog.close-label", "<#e8dfd2>Закрыть"), width = 200, closeDialogBeforeAction = true) { }
        // A root Close is already the footer, so never move a second Close into the grid.
        val prepared = if (screen.exitButton?.id?.value == "close" && !MenuEscapeBehavior.goesBack(player)) screen.copy(exitButton = null) else screen
        DungeonsMenus.openDialog(player, prepared, close, reopen = reopen)
    },
) {
    private val questsPerPage = 6
    private val nameInput = PaperDialogInputId.of("name")
    private val partyPlayerInput = PaperDialogInputId.of("party_player")
    private val timeFormat = DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault())
    private val global by lazy { DungeonAdventureMenus(dungeon, this, adventure, crystals, show) }
    private val bestiaryMenus by lazy { DungeonBestiaryMenus(dungeon, dungeon.bestiary::entries,
        dungeon.bestiary::loadProgress, dungeon.bestiary.tasks) }

    internal fun bestiary(player: Player, contentId: String, name: String, back: () -> Unit) =
        bestiaryMenus.open(player, contentId, name, back)

    internal fun main(player: Player, feedback: Component? = null) = global.main(player, feedback)
    internal fun catalog(player: Player) = global.catalog(player)
    internal fun statistics(player: Player) = global.statistics(player)
    internal fun gear(player: Player) = global.gear(player)
    internal fun skills(player: Player) = global.skills(player)
    internal fun bosses(player: Player) = global.bosses(player)
    internal fun travelMenu(player: Player) = global.travel(player)

    internal fun panel(player: Player, feedback: Component? = null) {
        val view = dungeon.panelView(player) ?: run { unavailable(player); return }
        val classView = classService.view(player)
        val visit = view.visit
        val continuation = dungeon.continuation(player)
        val state = when {
            visit.waiting -> text("panel.waiting", "<#d7b486>Сбор группы · готовьтесь к старту")
            visit.starting -> text("panel.starting", "<#d7b486>Поход начинается…")
            visit.canResume -> text("panel.ongoing", "<#9bd48d>Прохождение идёт")
            else -> text("panel.finished", "<#e8dfd2>Прохождение остановлено · можно выйти")
        }
        val matchExit = visit.instanced || dungeon.insideInstance(player)
        val activeGoal = visit.objective?.takeIf {
            visit.instanced && visit.canResume && !visit.waiting && !visit.starting && it.isNotBlank()
        }
        val visitStats = visit.stats
        val quests = readQuests(player, true)
        val readyQuests = quests.orEmpty().count { it.complete }
        val goals = quests.orEmpty().flatMap { it.lineStates }.filter { it != DungeonQuestGoalState.NEXT }
        val questHint = when {
            quests == null -> text("table.loading-value", "Загружается…")
            quests.isEmpty() -> text("table.no-quests", "Нет активных")
            else -> text("table.quests-progress", "<ready> / <total> к сдаче",
                "ready" to Component.text(readyQuests), "total" to Component.text(quests.size))
        }.let { status ->
            if (goals.isEmpty()) status else status.appendNewline().append(text("panel.goals-progress",
                "<#e8dfd2>Цели заданий <#99f1c9><done> / <total>",
                "done" to Component.text(goals.count { it == DungeonQuestGoalState.COMPLETE }),
                "total" to Component.text(goals.size)))
        }
        val balance = crystals(player)
        val summary = buildList {
            add(text("panel.intro", "<#ffb277><name>", "name" to dungeonDisplayName(visit)))
            when {
                visit.secondaryWorld -> add(text("panel.secondary-world", "<#e8dfd2>Вернитесь через портал"))
                activeGoal != null -> add(text("panel.objective", "<#f4bd6a>Цель <#e8dfd2>· <goal>", "goal" to Component.text(activeGoal)))
                visit.instanced -> add(state)
            }
            if (visitStats != null) {
                val line = DungeonAtlas.together(
                    visitStats.levelLabel?.let { text("panel.summary-level", "<#ffdc98>Ур. <level>", "level" to Component.text(it)) },
                    visitStats.difficulty?.let { dungeonDifficulty(dungeon, it) },
                    visitStats.playerCount?.let { text("panel.count", "<#e8dfd2>Игроков <count>", "count" to Component.text(it)) },
                )
                if (line != Component.empty()) add(line)
            }
            add(DungeonAtlas.together(
                if (classView.availability != DungeonClassAvailability.DISABLED) classSummary(classView) else null,
                text("panel.balance", "<#e8dfd2>Кристаллы <#dab7ff><amount>", "amount" to Component.text(balance ?: "—")),
            ))
        }
        val body = mutableListOf(DungeonAtlas.plate(summary))
        feedback?.let { body += PaperDialogBody(plain(it), 468) }
        show(player, PaperDialogScreen(
            id = "dungeon.panel", title = text("panel.title", "<#ffb277>Панель данжа"), body = body,
            buttons = listOfNotNull(
                if (visit.waiting) action("start", "panel.start-label", "<#9bd48d>Начать поход", "panel.start-tooltip", "Запустить прохождение для собранной группы", close = true) {
                    dungeon.panelAction(player, view, "start")
                } else null,
                if (dungeon.partiesAvailable()) partyButton(player) else null,
                action("quests", "quests.label", "<#c4a7e7>Задания ›", "quests.local-tooltip",
                    "Принятые и доступные задания этого данжа") { quests(player, here = true) }.let { button ->
                    val entry = button.copy(tooltip = button.tooltip.appendNewline().append(questHint))
                    if (quests.isNullOrEmpty()) entry else DungeonAtlas.metric(entry, "$readyQuests/${quests.size}")
                },
                shopButton(player),
                view.saves?.let {
                    action("saves", "panel.saves-label", "<#c4a7e7>Сохранения ›", "panel.saves-tooltip", "Ваши ручные точки, автосохранения и место прошлого выхода") { open(player) }
                },
                view.saves?.takeIf { it.entry != null }?.let { saves ->
                    action("entry", "panel.entry-label", "<#92bed8>К началу данжа ›", "panel.entry-tooltip", "Обычный портал к началу данжа", close = true) {
                        dungeon.travel(player, saves, "entry")
                    }
                },
                continuation?.takeUnless { visit.waiting || visit.starting }?.let { departure ->
                    action("resume", "panel.resume-label", "<#92bed8>К месту выхода ›", "panel.resume-tooltip", "Открыть личный портал к месту прошлого выхода из этого данжа", close = true) {
                        dungeon.travel(player, departure, "exit")
                    }
                },
                action("gear", "adventure.gear-label", "<#86dcf1>Снаряжение ›", "adventure.gear-tooltip", "Проверить оружие, броню и боевые параметры") { gear(player) },
                visit.contentId?.let { contentId ->
                    action("bestiary", "bestiary.label", "<#c4abff>Бестиарий ›", "bestiary.tooltip",
                        "Изученные противники, способности и шансы добычи. Победите противника, чтобы открыть запись.") {
                        bestiary(player, contentId, plainDungeonQuestText(visit.name ?: "Данж")) { panel(player) }
                    }.let { button ->
                        val progress = bestiaryProgress(player, contentId)
                        if (progress.total <= 0) button else {
                            val done = progress.discovered?.toString() ?: "…"
                            val hint = text("panel.bestiary-count", "<#e8dfd2>Изучено врагов <#99f1c9><done> / <total>",
                                "done" to Component.text(done), "total" to Component.text(progress.total))
                            DungeonAtlas.metric(button.copy(tooltip = button.tooltip.appendNewline().append(hint)),
                                "$done/${progress.total}", shortName = text("panel.bestiary-short", "Враги"))
                        }
                    }
                },
                if (!visit.secondaryWorld) action("quit", "panel.quit-label", "<#d7b486>Выйти из данжа",
                    if (matchExit) "panel.quit-tooltip" else "panel.quit-open-tooltip",
                    if (matchExit) "Покинуть текущий поход" else "Вернуться на спавн", close = true) {
                    dungeon.panelAction(player, view, "quit")
                } else null,
                action("global", "adventure.global-label", "<#e5ba73>Главное меню ›", "adventure.global-tooltip", "Каталог данжей, навыки, классы, статистика и боссы") { main(player) },
            ),
            exitButton = if (MenuEscapeBehavior.goesBack(player)) back {} else close(), columns = 2,
        )) { panel(player) }
    }

    internal fun quests(player: Player, here: Boolean = dungeon.panelView(player) != null, requestedPage: Int = 0, feedback: Component? = null) {
        val entries = readQuests(player, here)
        // Offers arrive nearest first. Keep one destination for each available quest.
        val offers = if (here && entries != null) readOffers(player)?.distinctBy(DungeonQuestOffer::id) else emptyList()
        val offersPerPage = 3
        val pageCount = maxOf(1, (entries.orEmpty().size + questsPerPage - 1) / questsPerPage,
            (offers.orEmpty().size + offersPerPage - 1) / offersPerPage)
        val page = requestedPage.coerceIn(0, pageCount - 1)
        val listed = entries.orEmpty().drop(page * questsPerPage).take(questsPerPage)
        val body = mutableListOf<PaperDialogBody>()
        val loading = entries == null || offers == null
        if (loading) {
            body += PaperDialogBody(questsLoading(), 468)
        } else if (entries.isNullOrEmpty() && offers.isNullOrEmpty()) {
            body += PaperDialogBody(if (here) text("quests.local-empty", "<#e8dfd2>Здесь пока нет заданий.")
                else text("quests.global-empty", "<#e8dfd2>У вас пока нет принятых заданий."), 468)
        }
        if (offers != null && page * offersPerPage < offers.size) {
            body += PaperDialogBody(text("quests.available-heading", "<#c4abff>Можно взять сейчас: <count>",
                "count" to Component.text(offers.size)), 468)
            offers.drop(page * offersPerPage).take(offersPerPage).forEach { offer ->
                val location = offer.location
                val destination = "${location.blockX}, ${location.blockY}, ${location.blockZ}"
                val sameWorld = location.world?.uid == player.world.uid
                val where = if (sameWorld) text("quests.offer-nearby",
                    "<#e8dfd2><coordinates> · <distance> м · ! на компасе",
                    "coordinates" to Component.text(destination),
                    "distance" to Component.text(kotlin.math.ceil(location.distance(player.location)).toLong()))
                else text("quests.offer-other-world", "<#e8dfd2><coordinates> · в другом мире",
                    "coordinates" to Component.text(destination))
                body += PaperDialogBody(text("quests.available-offer",
                    "<#9bd48d>! <quest><newline><#e8dfd2><npc> · <world><newline><where>",
                    "quest" to Component.text(plainDungeonQuestText(offer.name)),
                    "npc" to Component.text(plainDungeonQuestText(offer.npcName)),
                    "world" to Component.text(plainDungeonQuestText(offer.worldName)),
                    "where" to where), 468)
            }
        }
        if (pageCount > 1) body += PaperDialogBody(text("quests.page", "<#f2eee8>Страница <current> из <total>",
            "current" to Component.text(page + 1), "total" to Component.text(pageCount)), 468)
        feedback?.takeUnless { loading && it == questsLoading() }?.let { body += PaperDialogBody(plain(it), 468) }
        fun scope(local: Boolean, label: Component, tooltip: Component): PaperDialogButton {
            val selected = here == local
            return pointButton(if (local) "scope_here" else "scope_all",
                if (selected) text("quests.scope-selected", "<#9bd48d>✔ <label>", "label" to label)
                else text("quests.scope-option", "<white>○ <label>", "label" to label),
                tooltip) { quests(player, local, if (selected) page else 0) }
        }
        val scopes = if (dungeon.portable) emptyList() else listOf(
            scope(true, text("quests.here", "Здесь"), text("quests.here-tooltip", "Принятые и доступные задания этой локации и связанных миров")),
            scope(false, text("quests.all", "Все мои"), text("quests.all-tooltip", "Принятые задания из всех данжей")),
        )
        val questButtons = listed.mapIndexed { index, quest ->
            val tooltip = Component.text(plainDungeonQuestText(quest.name))
                .append(Component.newline()).append(questStatus(quest))
            pointButton("quest_$index", questName(quest), tooltip) { quest(player, quest.id, here, page) }
        }
        show(player, PaperDialogScreen(
            id = "dungeon.quests", title = text("quests.title", "<#c4a7e7>Задания"), body = body,
            buttons = scopes + questButtons + listOfNotNull(
                if (page > 0) action("previous", "quests.previous", "<#92bed8>‹ Предыдущая страница", "quests.previous-tooltip", "Показать предыдущие задания") { quests(player, here, page - 1) } else null,
                if (page + 1 < pageCount) action("next", "quests.next", "<#92bed8>Следующая страница ›", "quests.next-tooltip", "Показать следующие задания") { quests(player, here, page + 1) } else null,
                if (loading) action("refresh", "quests.refresh", "<#92bed8>Обновить", "quests.refresh-tooltip", "Прочитать текущий прогресс из EliteMobs") { quests(player, here, page) } else null,
            ), exitButton = back { if (dungeon.portable) main(player) else panel(player) }, columns = 2,
        )) { quests(player, here, page) }
    }

    private fun quest(player: Player, questId: UUID, here: Boolean, page: Int, feedback: Component? = null) {
        val entries = readQuests(player, here)
        val entry = entries?.firstOrNull { it.id == questId } ?: run {
            quests(player, here, page, if (entries == null) null else questChanged())
            return
        }
        val body = mutableListOf(
            PaperDialogBody(plain(readableQuestText(TextUtils.legacy(entry.name))), 468),
            PaperDialogBody(questStatus(entry), 468),
        )
        if (entry.lines.isEmpty() && !entry.complete) body += PaperDialogBody(text("quests.no-progress", "<#f2eee8>Текущих целей нет."), 468)
        if (entry.lines.isNotEmpty()) {
            val checklist = Component.empty().children(entry.lines.flatMapIndexed { index, goal ->
                val row = dungeonQuestChecklistLine(goal, entry.lineStates.getOrElse(index) { DungeonQuestGoalState.ACTIVE })
                if (index == 0) listOf(row) else listOf(Component.newline(), row)
            })
            body += PaperDialogBody(checklist, 320)
        }
        if (!entry.trackable) body += PaperDialogBody(text("quests.not-trackable", "<#d7b486>Это задание нельзя выбрать для отслеживания."), 468)
        feedback?.let { body += PaperDialogBody(plain(it), 468) }
        val buttons = buildList {
            if (entry.trackable) add(action(
                "track",
                if (entry.tracked) "quests.untrack" else "quests.track",
                if (entry.tracked) "<#f2eee8>Перестать отслеживать" else "<#9bd48d>Отслеживать",
                if (entry.tracked) "quests.stop-tracking-hint" else "quests.tracking-hint",
                if (entry.tracked) "Отключить отслеживание этого задания" else "Направить компас к заданию. В походе на табло остаётся цель данжа.",
            ) {
                val result = changeTracking(player, questId, !entry.tracked)
                if (result == DungeonQuestTrackingChange.LOADING || result == DungeonQuestTrackingChange.MISSING) {
                    quests(player, here, page, trackingMessage(result))
                } else {
                    quest(player, questId, here, page, trackingMessage(result))
                }
            })
            add(action("abandon", "quests.abandon", "<#ff6b61>Отказаться от задания", "quests.abandon-tooltip", "Открыть подтверждение отказа") {
                confirmAbandon(player, questId, here, page)
            })
        }
        show(player, PaperDialogScreen(
            id = "dungeon.quest", title = text("quests.detail-title", "<#c4a7e7>Задание"), body = body,
            buttons = buttons, exitButton = back { quests(player, here, page) }, columns = 2,
        )) { quest(player, questId, here, page) }
    }

    private fun confirmAbandon(player: Player, questId: UUID, here: Boolean, page: Int) {
        val entries = readQuests(player, here)
        val entry = entries?.firstOrNull { it.id == questId } ?: run {
            quests(player, here, page, if (entries == null) null else questChanged())
            return
        }
        show(player, PaperDialogScreen(
            id = "dungeon.quest.abandon", title = text("quests.abandon-title", "<#ff8b82>Отказаться от задания?"),
            body = listOf(
                PaperDialogBody(plain(readableQuestText(TextUtils.legacy(entry.name))), 468),
                PaperDialogBody(text("quests.abandon-warning", "<#ffb277>Прогресс будет потерян. Повторно взять задание можно будет только когда оно снова доступно по его правилам. Это действие нельзя отменить."), 468),
            ),
            buttons = listOf(action("confirm_abandon", "quests.confirm-abandon", "<#ff6b61>Отказаться", "quests.confirm-abandon-tooltip", "Удалить принятое задание и его прогресс") {
                when (val result = abandonQuest(player, questId)) {
                    DungeonQuestAbandonChange.FAILED -> quest(player, questId, here, page, abandonMessage(result))
                    else -> quests(player, here, page, abandonMessage(result))
                }
            }),
            exitButton = back { quest(player, questId, here, page) }, columns = 1,
        )) { confirmAbandon(player, questId, here, page) }
    }

    private fun questName(quest: DungeonQuestInfo): Component {
        val name = Component.text(compactDungeonQuestText(quest.name, if (quest.complete) 21 else 30))
        val caption = if (quest.complete) text("quests.ready-label", "<name> <#9bd48d>· К сдаче", "name" to name) else name
        return if (quest.tracked) text("quests.open-tracked", "<#9bd48d>✔ <name> <#c4a7e7>›", "name" to caption)
        else text("quests.open-untracked", "<white>○ <name> <#c4a7e7>›", "name" to caption)
    }

    private fun questsLoading() = text("quests.unavailable", "<#d7b486>Данные заданий ещё загружаются. Попробуйте обновить страницу.")
    private fun questChanged() = text("quests.changed", "<#d7b486>Задание изменилось или было завершено. Список обновлён.")

    private fun questStatus(quest: DungeonQuestInfo): Component = when {
        quest.complete && quest.tracked -> text("quests.status-complete-tracked", "<#9bd48d>Готово к сдаче · <#9bd48d>Отслеживается")
        quest.complete -> text("quests.status-complete-untracked", "<#9bd48d>Готово к сдаче · <#f2eee8>Не отслеживается")
        quest.tracked -> text("quests.status-in-progress-tracked", "<#f2eee8>В процессе · <#9bd48d>Отслеживается")
        else -> text("quests.status-in-progress-untracked", "<#f2eee8>В процессе · <#f2eee8>Не отслеживается")
    }

    private fun trackingMessage(result: DungeonQuestTrackingChange): Component = when (result) {
        DungeonQuestTrackingChange.TRACKED -> text("quests.tracking-changed", "<#9bd48d>✔ Теперь отслеживается это задание.")
        DungeonQuestTrackingChange.UNTRACKED -> text("quests.tracking-stopped", "<#f2eee8>Отслеживание выключено.")
        DungeonQuestTrackingChange.LOADING -> questsLoading()
        DungeonQuestTrackingChange.MISSING -> questChanged()
        DungeonQuestTrackingChange.UNTRACKABLE -> text("quests.not-trackable", "<#d7b486>Это задание нельзя выбрать для отслеживания.")
        DungeonQuestTrackingChange.FAILED -> text("quests.tracking-failed", "<#d7b486>Не удалось изменить отслеживание. Попробуйте ещё раз.")
    }

    private fun abandonMessage(result: DungeonQuestAbandonChange): Component = when (result) {
        DungeonQuestAbandonChange.ABANDONED -> text("quests.abandon-success", "<#9bd48d>✔ Вы отказались от задания.")
        DungeonQuestAbandonChange.LOADING -> questsLoading()
        DungeonQuestAbandonChange.MISSING -> questChanged()
        DungeonQuestAbandonChange.FAILED -> text("quests.abandon-failed", "<#d7b486>Не удалось отказаться от задания. Оно осталось в списке.")
    }

    internal fun open(player: Player, feedback: Component? = null) {
        val view = dungeon.view(player) ?: run {
            val panel = dungeon.panelView(player)
            if (panel == null || panel.visit.secondaryWorld) unavailable(player) else {
                show(player, PaperDialogScreen(id = "dungeon.saves.unavailable", title = text("saves.dialog.title", "<#c4a7e7>Сохранения"),
                    body = listOfNotNull(PaperDialogBody(availability(dungeon.saveBlockReason(player, null)), 468),
                        feedback?.let { PaperDialogBody(it, 468) }),
                    buttons = listOf(autosaveSettingsButton(player), guide(player) { open(player, it) }), exitButton = back { panel(player) })) { open(player) }
            }
            return
        }
        val blocked = dungeon.saveBlockReason(player, view)
        val body = mutableListOf(
            PaperDialogBody(text("saves.dialog.body", "<#e8dfd2>Ваши места в этом данже. Сохраняется только позиция: добыча и монстры не откатываются."), 468),
            PaperDialogBody(dungeon.autosaveDescription(player), 468),
            DungeonAtlas.facts(saveRows(view)),
            PaperDialogBody(availability(blocked), 468),
        )
        if (view.points.none { it.kind == DungeonSaveKind.MANUAL }) body += PaperDialogBody(text("saves.dialog.empty", "<#e8dfd2>Ручных точек пока нет. Сохраните удобное место для возвращения."), 468)
        feedback?.let { body += PaperDialogBody(plain(it), 468) }
        show(player, PaperDialogScreen(
            id = "dungeon.saves", title = text("saves.dialog.title", "<#c4a7e7>Сохранения"), body = body,
            buttons = listOf(
                action("save", "saves.dialog.save-label", "<#c4a7e7>Сохранить здесь ›", "saves.dialog.save-tooltip", "Запомнить текущую позицию") {
                    if (blocked == null) saveForm(player, view) else open(player)
                }.let { if (blocked == null) it else it.copy(label = text("saves.dialog.save-disabled", "<#e8dfd2>[Недоступно] Сохранить здесь"), tooltip = blocked) },
                autosaveSettingsButton(player),
            ) + listOfNotNull(view.exit?.let { locationButton(player, "exit", "saves.dialog.exit-label", "<#92bed8>Место прошлого выхода ›", "saves.dialog.exit-tooltip", it, view) }) +
                view.points.mapIndexed { index, point -> pointButton("point_$index", pointLabel(point), pointTooltip(point)) { detail(player, point, view) } },
            exitButton = back { panel(player) }, columns = 2,
        )) { open(player) }
    }

    private fun unavailable(player: Player, feedback: Component? = null) = main(player, feedback)

    private fun crystalBalance(player: Player) = PaperDialogBody(crystals(player)?.let {
        text("panel.crystals", "<#e8dfd2>Ваши кристаллы: <#c7a0e8>💎 <value>", "value" to Component.text(it))
    } ?: text("panel.crystals-unavailable", "<#e8dfd2>Кристаллы: баланс сейчас недоступен"), 468)

    internal fun lostLoot(player: Player) = action("lost_loot", "lost-loot.label", "<#c4a7e7>Потерянная добыча ›", "lost-loot.tooltip", "Забрать или продать сохранённый лут со всех данжей", close = true) {
        ru.arc.eliteloot.LostLootModule.open(player)
    }

    internal fun classes(player: Player, feedback: Component? = null) {
        val view = classService.view(player)
        val firstClass = view.forms["adventurer"]?.takeIf {
            view.availability == DungeonClassAvailability.READY && view.forms.values.none(DungeonClassForm::unlocked)
        }
        val body = mutableListOf<PaperDialogBody>()
        feedback?.let { body += PaperDialogBody(plain(it), 468) }
        when (view.availability) {
            DungeonClassAvailability.DISABLED -> body += PaperDialogBody(text(
                "classes.disabled", "<#ffffff>[Недоступно] Система классов EliteMobs выключена на этом сервере.",
            ), 468)
            DungeonClassAvailability.LOADING -> body += PaperDialogBody(text(
                "classes.loading", "<#e8dfd2>Профиль класса загружается. Откройте страницу ещё раз через несколько секунд.",
            ), 468)
            DungeonClassAvailability.READY -> {
                val active = view.activeForm
                val rows = mutableListOf(
                    text("classes.current-label", "<#e8dfd2>Активный класс") to (active?.let {
                        text("classes.current-value", "<#ffffff><name>", "name" to Component.text(it.name))
                    } ?: text("classes.none", "<#ffffff>Не выбран")),
                    text("classes.change-label", "<#e8dfd2>Смена класса") to classChangeState(view),
                )
                active?.let {
                    rows.add(1, text("classes.level-label", "<#e8dfd2>Уровень") to Component.text("${it.level} / ${it.cap}"))
                    rows.add(2, text("classes.path-label", "<#e8dfd2>Ветка") to Component.text(it.path.joinToString(" › ")))
                }
                if (firstClass == null) {
                    body += PaperDialogBody(text("classes.body", "<#e8dfd2>Выберите ветку, чтобы посмотреть требования и способности."), 468)
                    body += classTable(rows, DialogTables.Frame.ARTIFACT)
                } else body += PaperDialogBody(text("classes.first-trainer",
                    "<#e8dfd2>Чтобы открыть класс «<name>», пройдите испытание у наставника.<newline><#ffb277>Роуэн <#92bed8>· Гильдия · 301, 91, 217",
                    "name" to Component.text(firstClass.name)), 468)
                if (active != null) body += passivesTable(active)
            }
        }
        val buttons = if (view.availability != DungeonClassAvailability.READY) emptyList() else buildList {
            for (rootId in view.roots) view.forms[rootId]?.let { root ->
                val activeTree = view.activeForm?.rootId == root.id
                add(PaperDialogButton(
                    PaperDialogActionId.of("class_${root.id}"),
                    text(
                        if (activeTree) "classes.root-active" else if (root.unlocked) "classes.root" else "classes.root-locked",
                        if (activeTree) "<#9bd48d>✔ <name> ›"
                        else if (root.unlocked) "<#c4abff><name> ›"
                        else "<#ffffff>[Недоступно] <name> ›",
                        "name" to Component.text(root.name),
                    ),
                    tooltip = text(
                        if (root.unlocked) "classes.root-tooltip" else "classes.root-locked-tooltip",
                        if (root.unlocked) "<#e8dfd2><role><newline><newline><#e8dfd2>Открыть ветку класса"
                        else "<#e8dfd2><role><newline><newline><#e8dfd2>Показать требования и пассивы",
                        "role" to text("classes.catalog.${root.id}.role", root.weapons.joinToString(" / ")),
                    ),
                    width = 230,
                    onClick = { classDetail(player, root.id) },
                ))
            }
            if (firstClass != null) {
                if (!view.canChange || dungeon.insideInstance(player)) add(guide(player) { classes(player, it) })
                else if (player.world.name != "em_adventurers_guild") add(action(
                    "guild", "classes.guild-label", "<#92bed8>В Гильдию", "classes.guild-tooltip", "Перейти в Гильдию к наставникам классов", close = true,
                ) { dungeon.action(player, "tp") })
            }
            view.activeForm?.let {
                if (view.canChange) add(action(
                    "class_clear", "classes.clear-label", "<#ff6b61>Отключить класс",
                    "classes.clear-tooltip", "Играть без класса; накопленный прогресс сохранится",
                ) { classes(player, classChangeMessage(classService.clear(player), null, clear = true)) })
                else add(disabledClassAction(
                    "class_clear", "classes.clear-disabled", "<#ffffff>[Недоступно] Отключить класс", classLockReason(view),
                ) { classes(player) })
            }
        }
        show(player, PaperDialogScreen(
            id = "dungeon.classes", title = text("classes.title", "<#c4abff>Классы"),
            body = body, buttons = buttons,
            exitButton = back { if (dungeon.panelView(player) == null) unavailable(player) else panel(player) }, columns = 2,
        )) { classes(player) }
    }

    internal fun classDetail(player: Player, formId: String, feedback: Component? = null, atTrainer: Boolean = false) {
        val view = classService.view(player)
        val form = view.forms[formId]
        if (view.availability != DungeonClassAvailability.READY || form == null) {
            classes(player, text("classes.changed", "<#ffffff>Список классов изменился. Страница обновлена."))
            return
        }
        val state = when {
            form.active && view.runLocked -> text("classes.state-run", "<#9bd48d>Активен · до конца похода")
            form.active -> text("classes.state-active", "<#9bd48d>Активен")
            form.unlocked -> text("classes.state-unlocked", "<#ffffff>Открыт")
            else -> text("classes.state-locked", "<#ffffff>Заблокирован")
        }
        val intro = when {
            form.active -> text("classes.detail-active", "<#9bd48d>Пассивы класса работают автоматически.")
            form.unlocked -> text("classes.detail-unlocked", "<#e8dfd2>Класс открыт. Нажмите «Выбрать», чтобы сделать его активным.")
            else -> text("classes.detail-locked", "<#e8dfd2>Класс закрыт. Условия открытия указаны ниже.")
        }
        val trial = if (atTrainer && !view.runLocked) classTrials.quote(player, formId) else null
        val body = mutableListOf(
            PaperDialogBody(intro, 468),
            classTable(buildList {
                if (form.unlocked) {
                    add(text("classes.state-label", "<#e8dfd2>Состояние") to state)
                    add(text("classes.level-label", "<#e8dfd2>Уровень") to Component.text("${form.level} / ${form.cap}"))
                    add(text("classes.xp-label", "<#e8dfd2>Опыт") to Component.text(form.xp))
                }
                add(text("classes.path-label", "<#e8dfd2>Ветка") to Component.text(form.path.joinToString(" › ")))
                add(text("classes.weapons-label", "<#e8dfd2>Оружие") to Component.text(form.weapons.joinToString(", ")))
            }, DialogTables.Frame.ARTIFACT),
            PaperDialogBody(if (form.active) text(
                "classes.passives-active", "<#e8dfd2>Показан вклад каждой ступени; условия бонусов указаны в скобках.",
            ) else text(
                "classes.passives-preview", "<#e8dfd2>Предпросмотр после выбора, <level> ур. Условия — в скобках.",
                "level" to Component.text(if (form.unlocked) form.level else form.requiredLevel),
            ), 468),
            passivesTable(form),
        )
        if (form.blockers.isNotEmpty()) {
            body.add(2, classTable(
                form.blockers.map { Component.text(it.name) to Component.text(it.progress) },
                DialogTables.Frame.LEGENDARY,
                text("classes.requirement", "<#e8dfd2>Чтобы открыть") to text("classes.progress", "<#e8dfd2>Сейчас"),
            ))
        }
        if (!form.unlocked && !atTrainer) body += PaperDialogBody(text(
            "classes.trial-location", "<#e8dfd2>Испытание запускается у наставника этого класса.",
        ), 468)
        if (form.unlocked && form.children.isNotEmpty()) body += PaperDialogBody(text(
            "classes.next-heading",
            "<#e8dfd2>Следующие ступени — выберите направление развития:",
        ), 468)
        feedback?.let { body.add(0, PaperDialogBody(plain(it), 468)) }

        val buttons = buildList {
            if (trial != null) add(PaperDialogButton(
                PaperDialogActionId.of("class_trial_${form.id}"),
                text("classes.trial-label", "<#d7b486>Испытание · <white>💎</white> <#c7a0e8><fee>", "fee" to Component.text(trial.feeText)),
                tooltip = text("classes.trial-tooltip",
                    "Одиночный бой с наставником, <level> ур. Цена в кристаллах EliteMobs: <fee>. Оплата при начале боя. Победа откроет и выберет этот класс.",
                    "level" to Component.text(trial.level), "fee" to Component.text(trial.feeText)),
                width = 230, closeDialogBeforeAction = true,
                onClick = {
                    val current = classService.view(player)
                    if (current.availability != DungeonClassAvailability.READY || current.runLocked) {
                        classDetail(player, form.id, text("classes.trial-unavailable",
                            "<#d7b486>Испытание сейчас недоступно. Условия обновлены."), atTrainer)
                    } else classTrials.admit(player, trial)
                },
            ))
            else if (!form.active) {
                if (!form.unlocked && canGrantClasses(player)) {
                    if (view.runLocked) add(disabledClassAction(
                        "class_admin_grant_${form.id}", "classes.admin-disabled", "<#ffffff>[Недоступно] Открыть класс",
                        classLockReason(view),
                    ) { classDetail(player, form.id, atTrainer = atTrainer) })
                    else add(action(
                        "class_admin_grant_${form.id}", "classes.admin-label", "<#c4a7e7>Открыть класс",
                        "classes.admin-tooltip", "Открыть и выбрать класс, повысив только необходимые боевые навыки",
                    ) {
                        classDetail(player, form.id, classAdminGrantMessage(classGrants.grant(player, form.id)), atTrainer)
                    })
                } else if (form.unlocked && view.canChange) add(action(
                    "class_select_${form.id}", "classes.select-label", "<#9bd48d>Выбрать класс",
                    "classes.select-tooltip", "Сделать <name> активным классом",
                ) {
                    classDetail(player, form.id, classChangeMessage(classService.select(player, form.id), form.name), atTrainer)
                }.copy(tooltip = text("classes.select-tooltip", "Сделать <name> активным классом", "name" to Component.text(form.name))))
                else add(disabledClassAction(
                    "class_select_${form.id}", "classes.select-disabled", "<#ffffff>[Недоступно] Выбрать класс",
                    if (!form.unlocked) text("classes.select-locked-tooltip", "Сначала выполните условия открытия класса") else classLockReason(view),
                ) { classDetail(player, form.id, atTrainer = atTrainer) })
            }
            if (form.unlocked) form.children.mapNotNull(view.forms::get).forEach {
                add(classNextDestination(player, it, atTrainer && it.rootId == form.rootId))
            }
            if (!atTrainer || form.id != form.rootId) form.parentId?.let(view.forms::get)?.let { parent ->
                add(classPreviousDestination(player, parent, atTrainer))
            }
        }
        show(player, PaperDialogScreen(
            id = "dungeon.classes.${form.id}",
            title = text("classes.detail-title", "<#c4abff><name>", "name" to Component.text(form.name)),
            body = body, buttons = buttons, exitButton = if (atTrainer) null else back { classes(player) }, columns = 2,
        )) { classDetail(player, form.id, atTrainer = atTrainer) }
    }

    private fun classNextDestination(player: Player, form: DungeonClassForm, atTrainer: Boolean = false) = PaperDialogButton(
        PaperDialogActionId.of("class_${form.id}"),
        text(
            if (form.active) "classes.next-active" else if (form.unlocked) "classes.next" else "classes.next-locked",
            if (form.active) "<#9bd48d>✔ <name> ›"
            else if (form.unlocked) "<#c4abff><name> ›"
            else "<#ffffff>[Недоступно] <name> ›",
            "name" to Component.text(form.name),
        ),
        tooltip = text(
            if (form.unlocked) "classes.form-tooltip" else "classes.form-locked-tooltip",
            if (form.unlocked) "<#e8dfd2>Открыть ступень класса<newline><newline><#e8dfd2>Уровень ветки: <level>"
            else "<#e8dfd2>Откроется на <level> уровне<newline><newline><#e8dfd2>Показать требования и пассивы",
            "level" to Component.text(form.requiredLevel),
        ),
        width = 230,
        onClick = { classDetail(player, form.id, atTrainer = atTrainer) },
    )

    private fun classPreviousDestination(player: Player, form: DungeonClassForm, atTrainer: Boolean = false) = PaperDialogButton(
        PaperDialogActionId.of("class_${form.id}"),
        text(
            "classes.previous",
            "<#c4abff>‹ <name>",
            "name" to Component.text(form.name),
        ),
        tooltip = text("classes.previous-tooltip", "Вернуться на предыдущую ступень этой ветки"),
        width = 230,
        onClick = { classDetail(player, form.id, atTrainer = atTrainer) },
    )

    private fun disabledClassAction(
        id: String,
        key: String,
        fallback: String,
        tooltip: Component,
        vararg values: Pair<String, Component>,
        refresh: () -> Unit,
    ) = PaperDialogButton(
        PaperDialogActionId.of(id), text(key, fallback, *values), tooltip = tooltip,
        width = 230, onClick = { refresh() },
    )

    private fun classSummary(view: DungeonClassesView): Component = when (view.availability) {
        DungeonClassAvailability.DISABLED -> text("classes.disabled-short", "<#ffffff>Недоступны")
        DungeonClassAvailability.LOADING -> text("classes.loading-short", "<#e8dfd2>Загрузка…")
        DungeonClassAvailability.READY -> view.activeForm?.let {
            text("classes.summary", "<#ffffff><name> · <level> ур.",
                "name" to Component.text(it.name), "level" to Component.text(it.level))
        } ?: text("panel.no-class", "<#ffffff>Класс не выбран")
    }

    private fun classAdminGrantMessage(result: DungeonClassGrantResult): Component = when (result.status) {
        DungeonClassGrantResult.Status.APPLIED -> if (result.skillIncreases.isEmpty()) {
            text("classes.admin-applied", "<#9bd48d>✔ Класс <name> открыт.", "name" to Component.text(result.formName))
        } else {
            text(
                "classes.admin-applied-with-skills",
                "<#9bd48d>✔ Класс <name> открыт. Повышены навыки: <skills>.",
                "name" to Component.text(result.formName),
                "skills" to Component.text(result.skillIncreases.joinToString(", ") { "${it.name} ${it.previousLevel} → ${it.newLevel}" }),
            )
        }
        DungeonClassGrantResult.Status.ALREADY_GRANTED ->
            text("classes.admin-already", "<#e8dfd2>Класс <name> уже открыт.", "name" to Component.text(result.formName))
        DungeonClassGrantResult.Status.DISABLED -> text("classes.admin-disabled-system", "<#d7b486>Система классов сейчас выключена.")
        DungeonClassGrantResult.Status.NOT_READY -> text("classes.admin-loading", "<#d7b486>Профиль класса ещё загружается.")
        DungeonClassGrantResult.Status.UNKNOWN_FORM -> text("classes.admin-unknown", "<#d7b486>Эта форма класса больше не существует.")
        DungeonClassGrantResult.Status.RUN_LOCKED -> text("classes.admin-run-locked", "<#d7b486>Класс зафиксирован до завершения текущего похода.")
        DungeonClassGrantResult.Status.FAILED -> text("classes.admin-failed", "<#d7b486>Не удалось открыть класс. Изменения отменены.")
    }

    private fun classChangeState(view: DungeonClassesView): Component = when {
        view.runLocked -> text("classes.change-run", "<#ffffff>После завершения похода")
        view.combatLocked -> text("classes.change-combat", "<#ffffff>После выхода из боя")
        else -> text("classes.change-ready", "<#9bd48d>Доступна")
    }

    private fun classLockReason(view: DungeonClassesView): Component = when {
        view.runLocked -> text("classes.lock-run", "<#ffffff>Класс зафиксирован до завершения текущего похода")
        view.combatLocked -> text("classes.lock-combat", "<#ffffff>Сменить класс можно после выхода из боя")
        else -> text("classes.locked", "<#ffffff>Класс сейчас изменить нельзя")
    }

    private fun classChangeMessage(result: DungeonClassChange, name: String?, clear: Boolean = false): Component = when (result) {
        DungeonClassChange.APPLIED -> if (clear) text("classes.result.cleared", "<#9bd48d>✔ Класс отключён. Прогресс сохранён.")
            else text("classes.result.selected", "<#9bd48d>✔ Активирован класс <name>.", "name" to Component.text(name.orEmpty()))
        DungeonClassChange.UNCHANGED -> text("classes.result.unchanged", "<#e8dfd2>Этот класс уже выбран.")
        DungeonClassChange.NOT_READY -> text("classes.result.loading", "<#e8dfd2>Профиль ещё загружается. Попробуйте снова через несколько секунд.")
        DungeonClassChange.LOCKED -> text("classes.result.locked", "<#ffffff>Сейчас класс изменить нельзя.")
        DungeonClassChange.UNKNOWN -> text("classes.result.unknown", "<#ffffff>Эта форма класса больше недоступна. Список обновлён.")
    }

    private fun passivesTable(form: DungeonClassForm) = classTable(
        form.passives.filter { it.effects.isNotEmpty() }.map { passive ->
            Component.text(passive.source).color(TextColor.color(0xe8dfd2)).append(Component.newline()).append(text(
                "classes.passive-level", "<#e8dfd2>Ур. эффекта: <level>", "level" to Component.text(passive.contributionLevel),
            )) to passive.effects.map { effect ->
                Component.text("${effect.label}: ").color(TextColor.color(0xe8dfd2)).append(Component.text(dungeonPassivePercent(effect.fraction))
                    .color(TextColor.fromHexString(if (effect.beneficial) "#9bd48d" else "#ff6b61")))
            }.reduce { result, effect -> result.append(Component.newline()).append(effect) }
        },
        DialogTables.Frame.EPIC,
        text("classes.passive-source", "<#e8dfd2>Источник") to text("classes.passive-effect", "<#e8dfd2>Пассивный эффект"),
    )

    private fun classTable(
        rows: List<Pair<Component, Component>>,
        frame: DialogTables.Frame,
        headers: Pair<Component, Component>? = null,
    ) = DungeonDialogStyle.table(rows, frame, headers, DialogTables.Columns.VALUE_WIDE)

    private fun autosaveSettingsButton(player: Player) = action("autosaves", "saves.settings.label", "<#c4a7e7>Автосохранение ›", "saves.settings.tooltip", "Выбрать интервал или отключить автоматические точки") { autosaveSettings(player) }

    private fun autosaveSettings(player: Player, feedback: Component? = null) {
        val seconds = dungeon.autosaveSeconds(player)
        val body = mutableListOf(
            PaperDialogBody(text("saves.settings.body", "<#e8dfd2>Выберите интервал между автоматическими точками.<newline><#e8dfd2>Личная настройка сохраняется после выхода и действует во всех данжах этого сервера. Ручные точки и возврат к месту выхода не меняются."), 468),
            PaperDialogBody(text("saves.settings.current", "<#e8dfd2>Сейчас: <value>", "value" to autosaveIntervalLabel(seconds)), 468),
            PaperDialogBody(dungeon.autosaveDescription(player), 468),
        )
        if (!dungeon.canConfigureAutosaves()) body += PaperDialogBody(text("saves.settings.unavailable", "<#e8dfd2>Настройка автосохранения сейчас недоступна."), 468)
        feedback?.let { body += PaperDialogBody(it, 468) }
        show(player, PaperDialogScreen(
            id = "dungeon.autosaves", title = text("saves.settings.title", "<#c4a7e7>Автосохранение"), body = body,
            buttons = if (dungeon.canConfigureAutosaves()) DUNGEON_AUTOSAVE_INTERVALS.map { interval ->
                PaperDialogButton(PaperDialogActionId.of("auto_$interval"),
                    text(if (seconds == interval) "saves.settings.selected" else "saves.settings.option",
                        if (seconds == interval) "<#9bd48d>✔ <value>" else "<white>○ <value>", "value" to autosaveIntervalLabel(interval)),
                    tooltip = text("saves.settings.option-tooltip", "Применить только к вашим автоматическим точкам"), width = 230,
                    onClick = {
                        if (dungeon.autosaveSeconds(player) == interval) autosaveSettings(player)
                        else {
                            val result = dungeon.setAutosaveSeconds(player, interval)
                            autosaveSettings(player, result.message.takeUnless { result.success })
                        }
                    })
            } else listOf(guide(player) { autosaveSettings(player, it) }),
            exitButton = back { open(player) }, columns = 2,
        )) { autosaveSettings(player) }
    }

    private fun autosaveIntervalLabel(seconds: Int): Component = when {
        seconds == 0 -> text("saves.settings.off", "Выключено")
        seconds % 60 == 0 -> text("saves.settings.minutes", "<value> мин", "value" to Component.text(seconds / 60))
        else -> text("saves.settings.seconds", "<value> с", "value" to Component.text(seconds))
    }

    private fun partyButton(player: Player) = action("party", "panel.party-label", "<#e5ba73>Группа ›", "panel.party-tooltip", "Как собрать пати и управлять группой EliteMobs") { party(player) }

    internal fun shopButton(player: Player) = action("shop", "panel.shop-label", "<#f4d87a>Припасы ›", "panel.shop-tooltip", "Припасы, кейсы и бусты опыта за кристаллы") { shop(player) }

    private fun skillBoostButton(player: Player) = action("skill_boosts", "boosts.label", "<#9bd48d>Бусты опыта ›", "boosts.tooltip", "Временный бонус к опыту боевых навыков EliteMobs") { skillBoosts(player) }

    private fun skillBoosts(player: Player, feedback: Component? = null) {
        val expiry = dungeon.skillBoosts.currentExpiry(player)
        val remaining = expiry?.let { java.time.Duration.between(Instant.now(), it) }
            ?.takeUnless { it.isNegative }
        val body = mutableListOf(
            PaperDialogBody(text("boosts.body", "<#e8dfd2>Бонус <#9bd48d>+25%<#e8dfd2> действует на опыт всех боевых навыков EliteMobs. Новая покупка продлевает оставшееся время."), 468),
            crystalBalance(player),
            PaperDialogBody(if (remaining == null || remaining.isZero) text("boosts.inactive", "<#e8dfd2>Сейчас бонус не активен.")
                else text("boosts.active", "<#9bd48d>✔ Бонус активен ещё <time>", "time" to Component.text(boostDuration(remaining))), 468),
        )
        feedback?.let { body += PaperDialogBody(plain(it), 468) }
        show(player, PaperDialogScreen(
            id = "dungeon.skill-boosts", title = text("boosts.title", "<#9bd48d>Бусты опыта"), body = body,
            buttons = dungeon.skillBoosts.list().map { offer ->
                action("boost_${offer.id}", "boosts.${offer.id}.label", "<#9bd48d>+25% · <time> <#e8dfd2>· 💎 <price>",
                    "boosts.${offer.id}.tooltip", "Продлить бонус на <time>") {
                    dungeon.skillBoosts.buy(player, offer) { result ->
                        if (result.success) player.playSound(player.location, org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.35f)
                        skillBoosts(player, skillBoostResult(result))
                    }
                }.copy(
                    label = text("boosts.${offer.id}.label", "<#9bd48d>+25% · <time> <#e8dfd2>· 💎 <price>",
                        "time" to Component.text(boostDuration(offer.duration)), "price" to price(offer.price)),
                    tooltip = text("boosts.${offer.id}.tooltip", "Продлить бонус на <time>", "time" to Component.text(boostDuration(offer.duration))),
                )
            }, exitButton = back { shop(player) }, columns = 1,
        )) { skillBoosts(player) }
    }

    private fun boostDuration(duration: java.time.Duration): String {
        val minutes = duration.toMinutes().coerceAtLeast(0)
        return if (minutes % 60L == 0L) "${minutes / 60} ч" else "${minutes} мин"
    }

    private fun skillBoostResult(result: SkillXpBoostResult): Component = when (result) {
        SkillXpBoostResult.BOUGHT -> text("boosts.result.bought", "<#9bd48d>✔ Бонус активирован и время добавлено.")
        SkillXpBoostResult.NO_MONEY -> text("boosts.result.no-money", "<#d7b486>Не хватает кристаллов.")
        SkillXpBoostResult.PENDING -> text("boosts.result.pending", "<#d7b486>Предыдущая покупка ещё выполняется.")
        SkillXpBoostResult.CHANGED -> text("boosts.result.changed", "<#d7b486>Предложение изменилось. Выберите его заново.")
        SkillXpBoostResult.PAYMENT_FAILED -> text("boosts.result.payment-failed", "<#d7b486>Не удалось списать кристаллы. Покупка отменена.")
        SkillXpBoostResult.GRANT_FAILED -> text("boosts.result.grant-failed", "<#d7b486>Не удалось включить бонус. Кристаллы возвращены.")
        SkillXpBoostResult.REFUND_FAILED -> text("boosts.result.refund-failed", "<#ff6b61>Бонус не включён. Возврат кристаллов не подтверждён.<newline><#e8dfd2>Не повторяйте покупку. Обратитесь к администрации.")
    }

    internal fun party(player: Player, feedback: Component? = null) {
        val view = dungeon.parties.view(player)
        val body = mutableListOf<PaperDialogBody>()
        if (!view.available) body += PaperDialogBody(text("party.unavailable", "<#d7b486>Группы EliteMobs на этом сервере недоступны или у вас нет доступа."), 468)
        else if (view.inParty) {
            body += DungeonAtlas.facts(view.members.map { member ->
                text(if (member.leader) "party.leader" else "party.member",
                    if (member.leader) "<#f4d87a>Лидер" else "<#e8dfd2>Участник") to
                    if (member.online) text("party.member-value", "<#9bd48d><name>", "name" to Component.text(member.name))
                    else text("party.member-offline", "<#dbac9f><name>  (не в сети)", "name" to Component.text(member.name))
            })
            if (view.invitableNames.isNotEmpty()) body += PaperDialogBody(text("party.invitable", "<#e8dfd2>Можно пригласить: <#92bed8><players>",
                "players" to Component.text(view.invitableNames.joinToString(", "))), 468)
        } else body += DungeonAtlas.plate(listOf(
            text("party.prepare", "<#ffe6a5>Соберите группу до входа в данж"),
            text("party.join", "<#e8dfd2>Для вступления нужно приглашение"),
        ))
        feedback?.let { body += PaperDialogBody(plain(it), 468) }
        val inputs = if (view.available && view.inParty && view.invitableNames.isNotEmpty())
            listOf(PaperDialogTextInput(partyPlayerInput, text("party.player-input", "<#e8dfd2>Ник игрока"), maxLength = 16)) else emptyList()
        val buttons = if (!view.available) listOf(guide(player) { party(player, it) }) else buildList {
            if (!view.inParty) {
                add(action("create_party", "party.create-label", "<#9bd48d>Создать группу", "party.create-tooltip", "Создать новую группу EliteMobs") {
                    party(player, partyResult(dungeon.parties.create(player)))
                })
                add(action("accept_party", "party.accept-label", "<#92bed8>Принять приглашение", "party.accept-tooltip", "Принять последнее действующее приглашение") {
                    party(player, partyResult(dungeon.parties.accept(player)))
                })
            } else {
                if (view.invitableNames.isNotEmpty()) add(PaperDialogButton(
                    PaperDialogActionId.of("invite_party"), text("party.invite-label", "<#92bed8>Пригласить"),
                    tooltip = text("party.invite-tooltip", "Отправить приглашение указанному игроку"), width = 230,
                    onClick = { context -> party(player, partyResult(dungeon.parties.invite(player, context.text(partyPlayerInput).orEmpty()))) },
                ))
                add(action("leave_party", "party.leave-label", "<#d7b486>Покинуть группу", "party.leave-tooltip", "Выйти из текущей группы") {
                    party(player, partyResult(dungeon.parties.leave(player)))
                })
            }
        }
        show(player, PaperDialogScreen(
            id = "dungeon.party", title = text("party.title", "<#e5ba73>Группа"),
            body = body, inputs = inputs, buttons = buttons,
            exitButton = back { if (dungeon.panelView(player) == null) unavailable(player) else panel(player) }, columns = 2,
        )) { party(player) }
    }

    private fun partyResult(result: com.magmaguy.elitemobs.parties.PartyOperationResult): Component = when (result) {
        com.magmaguy.elitemobs.parties.PartyOperationResult.SUCCESS -> text("party.result.success", "<#9bd48d>✔ Группа обновлена.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.PLAYER_UNAVAILABLE -> text("party.result.player-unavailable", "<#d7b486>Игрок не найден или не в сети.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.ALREADY_IN_PARTY -> text("party.result.already", "<#d7b486>Вы уже состоите в группе.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.SELF_INVITE -> text("party.result.self", "<#d7b486>Себя приглашать не нужно.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.TARGET_ALREADY_IN_PARTY -> text("party.result.target-party", "<#d7b486>Этот игрок уже состоит в группе.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.TARGET_NO_PERMISSION -> text("party.result.target-access", "<#d7b486>Этому игроку недоступны группы EliteMobs.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.INVITE_ALREADY_PENDING -> text("party.result.pending", "<#d7b486>У игрока уже есть действующее приглашение.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.PARTY_FULL -> text("party.result.full", "<#d7b486>В группе уже пять участников.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.NO_PENDING_INVITE -> text("party.result.no-invite", "<#d7b486>Действующего приглашения нет.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.INVITE_EXPIRED -> text("party.result.expired", "<#d7b486>Приглашение устарело. Попросите отправить новое.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.NOT_IN_PARTY -> text("party.result.not-in-party", "<#d7b486>Вы не состоите в группе.")
        com.magmaguy.elitemobs.parties.PartyOperationResult.DISABLED,
        com.magmaguy.elitemobs.parties.PartyOperationResult.NO_PERMISSION -> text("party.result.unavailable", "<#d7b486>Группы сейчас недоступны.")
    }

    private fun tableLabel(key: String, fallback: String) = text("table.$key", fallback)

    private fun table(rows: List<Pair<Component, Component>>, frame: DialogTables.Frame) = DungeonDialogStyle.table(rows, frame)

    private fun saveRows(view: DungeonSaveView) = listOf(
        tableLabel("manual-count", "Ручные точки") to text("table.manual-value", "<value> / 5",
            "value" to Component.text(view.points.count { it.kind == DungeonSaveKind.MANUAL })),
        tableLabel("auto-count", "Автоточки") to text("table.auto-value", "<value> / 3",
            "value" to Component.text(view.points.count { it.kind == DungeonSaveKind.AUTO })),
    )

    private fun availability(reason: Component?): Component = reason?.let {
        text("saves.dialog.unavailable", "<#d7b486>Сохраниться здесь нельзя<newline><reason>", "reason" to it)
    } ?: text("saves.dialog.ready", "<#9bd48d>✔ Здесь можно сохраниться")

    private fun guide(player: Player, returnTo: (Component?) -> Unit) = action("guide", "panel.guide-label", "<white>Гайд ›", "panel.guide-tooltip", "Правила и советы по прохождению данжей") {
        val opened = Bukkit.getServicesManager().load(ArcDungeonNavigation::class.java)
            ?.openGuide(player, Runnable { returnTo(null) }) == true
        if (!opened) returnTo(text("panel.guide-unavailable", "<#d7b486>Гайд сейчас недоступен. Попробуйте позже."))
    }

    private fun close() = action("close", "saves.dialog.close-label", "<#e8dfd2>Закрыть", "saves.dialog.close-tooltip", "Вернуться в игру", close = true) { }.copy(width = 200)

    internal fun shop(player: Player, feedback: Component? = null) {
        val view = dungeon.supplyView(player)
        val offers = dungeon.supplies.list().map { offer ->
            val quote = dungeon.supplies.quote(player, offer)
            val name = when (offer.id) {
                "merchant" -> text("shop.scroll-short", "Свиток купца")
                "enchant_case" -> text("shop.enchant-short", "Кейс чар")
                "loot_case" -> text("shop.basic-short", "Кейс до ур. 20")
                "loot_case_large" -> text("shop.large-short", "Кейс до ур. 40")
                else -> supplyName(offer)
            }
            val cost = price(offer.price)
            val action = pointButton("supply_${offer.id}", text("shop.purchase-line",
                "<#f4d87a><name> ×<amount> <#e8dfd2>· <price> крист.",
                "name" to name, "amount" to Component.text(offer.amount), "price" to cost),
                if (quote == null) supplyUnavailable() else supplyDescription(offer)) {
                if (quote == null) shop(player, supplyUnavailable())
                else {
                    val result = dungeon.supplies.buy(player, quote, view)
                    if (result.success) player.playSound(player.location, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.65f, 1.2f)
                    shop(player, supplyResult(result))
                }
            }
            val short = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(name)
            action to DungeonAtlas.offer(action, "$short ×${offer.amount}", cost.content(), quote != null)
        }
        val compact = offers.all { it.second != null }
        val balance = crystals(player) ?: "—"
        val body = mutableListOf(DungeonAtlas.plate(listOf(
            if (compact) text("shop.price-column", "<#e8dfd2>Слева цена в кристаллах · У вас <#dab7ff><amount>",
                "amount" to Component.text(balance))
            else text("panel.balance", "<#e8dfd2>Кристаллы <#dab7ff><amount>", "amount" to Component.text(balance)),
            text("shop.immediate", "<#ffcf83>Покупка сразу по нажатию"),
            text("shop.case-reward", "<#e8dfd2>Кейс сразу выдаёт личную награду"),
        )))
        feedback?.let { body += PaperDialogBody(it, DungeonAtlas.GRID) }
        show(player, PaperDialogScreen(id = "dungeon.shop", title = text("shop.title", "<#f4d87a>Припасы и кейсы"), body = body,
            buttons = listOf(skillBoostButton(player)) + offers.map { (full, short) -> if (compact) requireNotNull(short) else full },
            exitButton = back { panel(player) }, columns = if (compact) 2 else 1,
        )) { shop(player) }
    }

    private fun supplyUnavailable() = text("shop.item-unavailable",
        "<#e8dfd2>Этот предмет сейчас недоступен. Кристаллы не списываются.")

    private fun supplyResult(result: SupplyResult): Component = when (result) {
        SupplyResult.BOUGHT -> text("shop.bought", "<#9bd48d>✔ Покупка завершена. Предмет добавлен в инвентарь.")
        SupplyResult.CHANGED -> text("shop.changed", "<#d7b486>Товар изменился. Вернитесь в магазин и выберите его заново.")
        SupplyResult.OUTSIDE -> text("shop.outside", "<#d7b486>Данж изменился. Откройте меню данжа заново (в данже — Shift + F); покупка не выполнена.")
        SupplyResult.NO_SPACE -> text("shop.no-space", "<#d7b486>Освободите место в инвентаре. Кристаллы не списаны.")
        SupplyResult.NO_MONEY -> text("shop.no-money", "<#d7b486>Не хватает кристаллов. Покупка не выполнена.")
        SupplyResult.ITEM_UNAVAILABLE -> text("shop.item-unavailable", "<#e8dfd2>Этот предмет сейчас недоступен. Кристаллы не списываются.")
        SupplyResult.PAYMENT_FAILED -> text("shop.payment-failed", "<#d7b486>Не удалось завершить оплату. Покупка не выполнена.")
    }

    private fun supplyName(offer: SupplyOffer): Component = text("shop.stock.${offer.id}.name", when (offer.id) {
        "beef" -> "Стейки"; "bread" -> "Хлеб"; "arrows" -> "Стрелы"; "healing" -> "Зелье лечения"; "merchant" -> "Свиток торговца"; "enchant_case" -> "Кейс чар EliteMobs"; "loot_case" -> "Кейс снаряжения"; "loot_case_large" -> "Кейс опытного бойца"; else -> offer.id
    })
    private fun supplyDescription(offer: SupplyOffer): Component = text("shop.stock.${offer.id}.description", when (offer.id) {
        "beef" -> "<#e8dfd2>Обычные стейки для восстановления сытости."
        "bread" -> "<#e8dfd2>Обычный хлеб для восстановления сытости."
        "arrows" -> "<#e8dfd2>Обычные стрелы для лука и арбалета."
        "healing" -> "<#e8dfd2>Восстанавливает 2 сердца после питья.<newline><#e8dfd2>Зажмите ПКМ, чтобы выпить. После использования останется пустая бутылочка."
        "merchant" -> "<#e8dfd2>Настоящий свиток EliteMobs. ПКМ вызывает странствующего торговца и расходует свиток.<newline><#e8dfd2>Между вызовами — 60 секунд."
        "enchant_case" -> "<#e8dfd2>Одна книга EliteMobs с чарами I уровня.<newline>Критические удары — 40%; Ледокол — 30%;<newline>Молния — 20%; Огнемёт — 10%.<newline><newline>Открывается сразу. Книга привязана к вам.<newline>Применяется у зачарователя EliteMobs; его цена и шанс успеха оплачиваются отдельно."
        "loot_case", "loot_case_large" -> {
            val cap = if (offer.id == "loot_case_large") 40 else 20
            "<#fff2df>Случайное снаряжение <#ffd67d>до ${cap}-го уровня<newline>" +
                "<#fff2df>Сила зависит от <#86e5ff>вашего боевого уровня<newline>" +
                "<#9bd48d>Кейс откроется сразу<newline><#d6c2ff>Добыча привяжется к вам"
        }
        else -> ""
    })
    private fun price(value: Double) = Component.text(value.toBigDecimal().stripTrailingZeros().toPlainString())

    private fun saveForm(player: Player, expected: DungeonSaveView, feedback: Component? = null, name: String = "") {
        val body = mutableListOf(PaperDialogBody(text("saves.dialog.save-body", "<#e8dfd2>Введите имя точки. Такое же имя заменит вашу ручную точку."), 468))
        val blocked = dungeon.saveBlockReason(player, expected)
        body += PaperDialogBody(availability(blocked), 468)
        if (expected.points.count { it.kind == DungeonSaveKind.MANUAL } >= 5) body += PaperDialogBody(text("saves.dialog.replace-only", "<#d7b486>Все 5 мест заняты. Укажите имя существующей точки, чтобы заменить её, или сначала удалите ненужную."), 468)
        feedback?.let { body += PaperDialogBody(plain(it), 468) }
        show(player, PaperDialogScreen(
            id = "dungeon.saves.save",
            title = text("saves.dialog.save-title", "<#c4a7e7>Сохранить точку"),
            body = body,
            inputs = listOf(PaperDialogTextInput(nameInput, text("saves.dialog.name", "<#e8dfd2>Имя точки"), initial = name.take(32), maxLength = 32, width = 300)),
            buttons = listOf(
                action("save", "saves.dialog.confirm-save-label", "<#9bd48d>Сохранить", "saves.dialog.confirm-save-tooltip", "<#e8dfd2>Сохранить точку") { context ->
                    val entered = context.text(nameInput)?.trim().orEmpty()
                    if (blocked != null) saveForm(player, expected, name = entered) else {
                        val result = dungeon.save(player, entered, expected)
                        if (result.success) open(player, result.message) else saveForm(player, expected, result.message, entered)
                    }
                }.let { if (blocked == null) it else it.copy(label = text("saves.dialog.save-disabled", "<#e8dfd2>[Недоступно] Сохранить здесь"), tooltip = blocked) },
            ),
            exitButton = back { open(player) },
            columns = 1,
        ), null)
    }

    private fun detail(player: Player, point: DungeonSavePoint, expected: DungeonSaveView) {
        show(player, PaperDialogScreen(
            id = "dungeon.saves.point",
            title = text("saves.dialog.point-title", "<#c4a7e7>Сохранение"),
            body = listOf(PaperDialogBody(plain(Component.text(point.name)), 468), table(listOf(
                tableLabel("kind", "Тип") to text(
                    if (point.kind == DungeonSaveKind.MANUAL) "saves.dialog.manual" else "saves.dialog.auto",
                    if (point.kind == DungeonSaveKind.MANUAL) "ручная" else "авто"),
                tableLabel("saved-at", "Сохранено") to Component.text(timeFormat.format(Instant.ofEpochMilli(point.savedAt))),
                tableLabel("coordinates", "Координаты") to locationText(point.location),
            ), DialogTables.Frame.LEGENDARY)),
            buttons = listOf(
                action("travel", "saves.dialog.travel-label", "<#92bed8>Перейти ›", "saves.dialog.travel-tooltip", "Телепортироваться к точке", close = true) { dungeon.travel(player, expected, point.id) },
                action("remove", "saves.dialog.remove-label", "<#ff6b61>Удалить ›", "saves.dialog.remove-tooltip", "Удалить эту точку") { confirmRemove(player, point, expected) },
            ),
            exitButton = back { open(player) },
            columns = 2,
        )) { reopenPoint(player, point.id, false) }
    }

    private fun confirmRemove(player: Player, point: DungeonSavePoint, expected: DungeonSaveView) {
        show(player, PaperDialogScreen(
            id = "dungeon.saves.remove",
            title = text("saves.dialog.remove-title", "<#ff6b61>Удалить точку?"),
            body = listOf(PaperDialogBody(text("saves.dialog.remove-body", "<#e8dfd2>Точка «<name>» будет удалена.", "name" to plain(Component.text(point.name))), 468)),
            buttons = listOf(
                action("confirm", "saves.dialog.confirm-remove-label", "<#ff6b61>Удалить", "saves.dialog.confirm-remove-tooltip", "Удалить точку") {
                    val result = dungeon.remove(player, point, expected)
                    open(player, result.message)
                },
            ),
            exitButton = back { detail(player, point, expected) },
            columns = 1,
        )) { reopenPoint(player, point.id, true) }
    }

    private fun reopenPoint(player: Player, id: String, removing: Boolean) {
        val view = dungeon.view(player) ?: run { open(player); return }
        val point = view.points.firstOrNull { it.id == id }
        if (point == null) open(player)
        else if (removing) confirmRemove(player, point, view) else detail(player, point, view)
    }

    private fun locationButton(player: Player, id: String, labelKey: String, labelFallback: String, tooltipKey: String, location: Location, expected: DungeonSaveView) =
        PaperDialogButton(PaperDialogActionId.of(id), text(labelKey, labelFallback), text(tooltipKey, "Координаты: <coords>", "coords" to locationText(location)), width = 230, closeDialogBeforeAction = true) { dungeon.travel(player, expected, id) }

    private fun pointLabel(point: DungeonSavePoint): Component =
        if (point.kind == DungeonSaveKind.AUTO) text("saves.dialog.auto-label", "<#c4a7e7>Авто · <time> ›", "name" to plain(Component.text(point.name)), "time" to plain(Component.text(timeFormat.format(Instant.ofEpochMilli(point.savedAt)))))
        else text("saves.dialog.manual-label", "<#c4a7e7><name> ›", "name" to plain(Component.text(point.name)))

    private fun pointTooltip(point: DungeonSavePoint): Component =
        text("saves.dialog.point-tooltip", "<#e8dfd2><kind> · <time><newline><#e8dfd2>Координаты: <coords>",
            "kind" to text(if (point.kind == DungeonSaveKind.MANUAL) "saves.dialog.manual" else "saves.dialog.auto", if (point.kind == DungeonSaveKind.MANUAL) "ручная" else "авто"),
            "time" to plain(Component.text(timeFormat.format(Instant.ofEpochMilli(point.savedAt)))),
            "coords" to locationText(point.location),
        )

    private fun locationText(location: Location): Component = plain(Component.text("${location.blockX}, ${location.blockY}, ${location.blockZ}"))
    private fun text(key: String, fallback: String, vararg values: Pair<String, Component>): Component = plain(dungeon.text(key, fallback, *values))
    private fun plain(value: Component): Component = value.decoration(TextDecoration.ITALIC, false)
    private fun action(id: String, labelKey: String, labelFallback: String, tooltipKey: String, tooltipFallback: String, close: Boolean = false, onClick: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), text(labelKey, labelFallback), text(tooltipKey, tooltipFallback), width = 230, closeDialogBeforeAction = close, onClick = onClick)
    private fun pointButton(id: String, label: Component, tooltip: Component, onClick: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, tooltip, width = 230, onClick = { onClick() })
    private fun back(action: () -> Unit) = PaperDialogButton(PaperDialogActionId.of("back"), text("saves.dialog.back-label", "<#e8dfd2>‹ Назад"), width = 200, onClick = { action() })
}

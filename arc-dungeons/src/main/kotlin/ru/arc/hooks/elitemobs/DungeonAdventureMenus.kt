package ru.arc.hooks.elitemobs

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.dungeons.api.ArcDungeonNavigation
import ru.arc.dungeons.menu.DungeonsMenus
import ru.arc.dungeons.menu.MenuEscapeBehavior
import ru.arc.paper.menu.*
import ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService
import ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService.Stage
import java.util.Locale
import kotlin.math.ceil

internal data class DungeonCatalogQuery(
    val search: String = "",
    val kind: String = "all",
    val page: Int = 0,
    val myLevel: Boolean = false,
)

/** Preserve the installed registry's recommendation order when narrowing its results. */
internal fun filterDungeonCatalog(
    entries: List<DungeonCatalogEntry>,
    query: DungeonCatalogQuery,
    combatLevel: Int? = null,
): List<DungeonCatalogEntry> {
    val words = query.search.lowercase(Locale.ROOT).replace('ё', 'е').split(' ').filter(String::isNotBlank)
    return entries.filter { entry ->
        val open = entry.type == "OPEN_DUNGEON"
        if (query.kind == "open" && !open || query.kind == "instanced" && open) return@filter false
        if (query.myLevel) {
            if (combatLevel == null) return@filter false
            if (entry.dynamic) {
                if (entry.availableLevels.isEmpty()) return@filter false
            } else if (combatLevel !in entry.lowestLevel..entry.highestLevel) return@filter false
        }
        if (words.isEmpty()) return@filter true
        val searchable = (listOfNotNull(entry.name, dungeonCard(entry.id)?.short) + entry.description).joinToString(" ", transform = ::plainDungeonQuestText)
            .lowercase(Locale.ROOT).replace('ё', 'е')
        words.all(searchable::contains)
    }
}

internal class DungeonAdventureMenus(
    private val dungeon: EMDungeonQol,
    private val local: DungeonSaveMenus,
    private val data: DungeonAdventureService,
    private val crystals: (Player) -> String?,
    private val show: (Player, PaperDialogScreen, (() -> Unit)?) -> Unit,
) {
    private val searchInput = PaperDialogInputId.of("dungeon_search")
    private val levelInput = PaperDialogInputId.of("dungeon_level")
    private val pageSize = 10
    private val progression by lazy {
        DungeonSkillProgressionMenus(
            dungeon = dungeon,
            read = { player -> dungeon.progression?.view(player) ?: DungeonProgressionView(DungeonProgressionAvailability.LOADING) },
            preview = { player, book -> dungeon.progression?.preview(player, book) },
            consume = { player, book, complete -> dungeon.progression?.consume(player, book, complete)
                ?: complete(DungeonProgressionBookResult.LOADING) },
            openPerks = { player, skill, page -> skillPerks(player, skill, page) },
            returnTo = { player -> main(player) },
            show = show,
        )
    }

    fun main(player: Player, feedback: Component? = null) {
        val stats = data.stats(player).orEmpty().associate { it.key to clean(it.value) }
        val balance = crystals(player)
        val body = mutableListOf<PaperDialogBody>()
        val gearButton = button("gear", "gear-label", "<#86dcf1>Снаряжение ›", "Вещи, боевые параметры и выбранные перки") { gear(player) }
        val skillsButton = button("skills", "skills-label", "<#c4abff>Навыки ›", "Опыт, способности и книги прохождений") { skills(player) }
        val classesButton = button("classes", "classes-label", "<#c4abff>Классы ›", "Выбор класса, пассивы и ветки развития") { local.classes(player) }
        val questsButton = button("quests", "quests-label", "<#c4abff>Задания ›", "Прогресс, отслеживание и управление заданиями") { local.quests(player, here = false) }
        val statsButton = button("stats", "stats-label", "<#86dcf1>Статистика ›", "Рейтинг, пройденные данжи и достижения") { statistics(player) }
        if (dungeon.portable) {
            body += DungeonAtlas.overview(stats, balance)
            body += PaperDialogBody(text("portable-intro", "<#e8dfd2>Входы в данжи находятся в <#ffb277>Гильдии на спавне."), 468)
            feedback?.let { body += PaperDialogBody(it, 468) }
            val buttons = listOf(
                gearButton, skillsButton, classesButton, questsButton, statsButton, local.lostLoot(player),
                guide(player) { main(player, it) },
                button("travel", "portable-guild-label", "<#92bed8>В Гильдию на спавне",
                    "Перейти к порталам и заданиям Гильдии", close = true) { dungeon.action(player, "tp") },
            )
            show(player, PaperDialogScreen(id = "dungeon.main", title = text("title", "<#ffb277>Данжи и приключения"),
                body = body, buttons = buttons, exitButton = rootExit(player), columns = 2)) { main(player) }
            return
        }
        val current = dungeon.panelView(player)
        val installed = data.catalog(player)
        val inside = dungeon.insideInstance(player)
        val hint = if (current == null && !inside && stats["dungeons"] == "0" &&
            installed.any { it.id.removeSuffix(".yml") == "primis_adventure" && it.permissionGranted }
        ) primisHint(player) else null
        val summary = when {
            installed.isEmpty() -> text("empty-location", "<#e8dfd2>Вход в данжи <#ffcf83>· Телепорты → Гильдия")
            else -> hint
        }
        body += DungeonAtlas.overview(stats, balance, summary)
        feedback?.let { body += PaperDialogBody(it, DungeonAtlas.GRID) }
        val buttons = listOfNotNull(
            if (installed.isNotEmpty()) button("catalog", "catalog-label", "<#ffb277>Каталог данжей ›", "Поиск данжей и выбор сложности") {
                catalog(player, context = it)
            } else null,
            questsButton,
            if (dungeon.partiesAvailable()) button("party", "party-label", "<#e5ba73>Группа ›", "Собрать группу и пригласить друзей") { local.party(player) } else null,
            classesButton,
            skillsButton,
            gearButton,
            button("bosses", "bosses-label", "<#ffb277>Боссы ›", "Найти живого босса и включить отслеживание") { bosses(player) },
            local.shopButton(player),
            local.lostLoot(player),
            if (!inside) button("travel", "travel-label", "<#92bed8>Телепорты ›", "Гильдия, магазины, спавн и личный возврат") { travel(player) } else null,
            current?.let {
                button("current", "current-label", "<#ffb277>Текущий данж ›", "Вернуться к быстрым действиям текущего похода") { local.panel(player) }
            } ?: if (inside) button("quit", "quit-label", "<#ff6b61>Выйти из данжа", "Покинуть наблюдение", close = true) {
                dungeon.action(player, "quit")
            } else null,
            statsButton,
            guide(player) { main(player, it) },
        )
        show(player, PaperDialogScreen(id = "dungeon.main", title = text("title", "<#ffb277>Данжи и приключения"),
            body = body, buttons = buttons, exitButton = rootExit(player), columns = 2)) { main(player) }
    }

    private fun primisHint(player: Player): Component? {
        val guidance = player.server.servicesManager.load(PrimisQuestGuidanceService::class.java)
        return when (guidance?.stage(player.uniqueId)) {
            Stage.NOT_ACCEPTED -> text("primis-start", "<#e8dfd2>Первый поход <#ffcf83>· Каталог → Примис")
            Stage.ACTIVE_OBJECTIVE -> text("primis-active", "<#ffcf83>Примис <#e8dfd2>· Найдите старосту у маяка")
            Stage.READY_TO_TURN_IN -> text("primis-return", "<#ffcf83>Примис <#e8dfd2>· Вернитесь к старпому")
            Stage.COMPLETED, Stage.UNAVAILABLE, null -> null
        }
    }

    private fun guide(player: Player, returnTo: (Component?) -> Unit) =
        button("guide", "guide-label", "<white>Гайд ›", "Правила и советы по данжам") {
            val opened = Bukkit.getServicesManager().load(ArcDungeonNavigation::class.java)
                ?.openGuide(player, Runnable { returnTo(null) }) == true
            if (!opened) returnTo(unavailable())
        }

    fun catalog(
        player: Player,
        requested: DungeonCatalogQuery = DungeonCatalogQuery(),
        feedback: Component? = null,
        context: PaperDialogClickContext? = null,
    ) {
        val allEntries = data.catalog(player)
        val combatLevel = data.combatLevel(player)?.takeIf { it > 0 }
        val entries = filterDungeonCatalog(allEntries, requested, combatLevel)
        fun entered(context: PaperDialogClickContext) = context.text(searchInput)?.trim()?.take(80) ?: requested.search
        val controls = buildList<PaperDialogButton> {
            if (allEntries.isEmpty()) {
                if (!dungeon.insideInstance(player)) add(button("travel", "travel-label", "<#92bed8>Телепорты ›", "Перейти к Гильдии") { travel(player) })
                return@buildList
            }
            fun filter(kind: String, caption: String, selected: Boolean, hint: String) {
                val key = "filter-$kind-${if (selected) "on" else "off"}"
                add(button("filter_$kind", key, if (selected) "<#9bd48d>✔ $caption" else "<white>$caption",
                    if (selected) "Снять фильтр «$caption»" else hint) {
                    val updated = if (kind == "level") requested.copy(myLevel = !selected)
                        else requested.copy(kind = if (selected) "all" else kind)
                    catalog(player, updated.copy(search = entered(it), page = 0), context = it)
                })
            }
            filter("open", "Открытые миры", requested.kind == "open", "Показать открытые миры и арены")
            filter("instanced", "Инстансы", requested.kind == "instanced", "Показать данжи с отдельной картой для вашей группы")
            if (combatLevel != null || requested.myLevel) filter("level", "Мой уровень", requested.myLevel, "Миры и инстансы под ваш боевой уровень")
            add(button("search", "search-label", "<white>Найти", "Искать по названию и описанию") {
                catalog(player, requested.copy(search = entered(it), page = 0), context = it)
            })
            if (requested.search.isNotEmpty()) {
                add(button("reset_search", "reset-search", "<white>Сбросить поиск", "Очистить запрос и сохранить фильтры") {
                    catalog(player, requested.copy(search = "", page = 0), context = it)
                })
                if (requested.kind != "all" || requested.myLevel) add(button("filter_all", "filter-all", "<white>Все данжи", "Сбросить поиск и все фильтры") {
                    catalog(player, context = it)
                })
            }
        }
        // Six rows beside the search field at 320×240. Reserve the last row only when paging.
        val capacity = 12 - (controls.size + 1) / 2 * 2
        val perPage = if (entries.size <= capacity) capacity else capacity - 2
        val pages = ((entries.size + perPage - 1) / perPage).coerceAtLeast(1)
        val query = requested.copy(page = requested.page.coerceIn(0, pages - 1))
        val listed = entries.drop(query.page * perPage).take(perPage)
        fun pageButton(next: Boolean): PaperDialogButton {
            val target = (query.page + (if (next) 1 else -1) + pages) % pages
            val key = if (next) "next" else "previous"
            val caption = text("catalog-$key", if (next) "<#92bed8>Страница <page> ›" else "<#92bed8>‹ Страница <page>",
                "page" to Component.text(target + 1))
            val hint = if (next) "Перейти на следующую страницу" else "Перейти на предыдущую страницу"
            val button = PaperDialogButton(PaperDialogActionId.of(key), caption, text("$key-label-tooltip", "<#e8dfd2>$hint"),
                width = DungeonAtlas.HALF, onClick = { click ->
                    val search = entered(click)
                    val page = if (search == query.search) target else 0
                    catalog(player, query.copy(search = search, page = page), context = click)
                })
            return button
        }
        val body = mutableListOf<PaperDialogBody>()
        if (allEntries.isEmpty()) body += PaperDialogBody(noLocalDungeons(), 444)
        else if (listed.isEmpty()) body += PaperDialogBody(text("catalog-empty", "<#e8dfd2>Ничего не найдено. Измените запрос или снимите фильтры."), DungeonAtlas.GRID)
        feedback?.let { body += PaperDialogBody(it, 444) }
        val buttons = buildList<PaperDialogButton> {
            addAll(controls)
            listed.forEachIndexed { index, entry ->
                val level = entry.level.takeIf { it > 0 }
                val name = Component.text(clean(entry.name))
                val caption = if (level != null) text("catalog-card", "<white><name> <#ffb277>· ур. <level> ›",
                    "name" to name, "level" to Component.text(level)) else text("catalog-card-unrated", "<white><name> ›", "name" to name)
                val card = PaperDialogButton(PaperDialogActionId.of("dungeon_$index"), caption, catalogTooltip(entry),
                    width = DungeonAtlas.HALF, onClick = { detail(player, entry.id, query, context = it) })
                val full = clean(entry.name)
                val short = dungeonCard(entry.id)?.takeIf { it.name == full }?.short ?: full
                add(DungeonAtlas.card(card, level?.toString() ?: "—", short,
                    if (!entry.permissionGranted) 0xffa099 else if (entry.dynamic) 0x99f1c9 else 0xffdc98,
                    includeTitle = short != full))
            }
            if (pages > 1) {
                add(pageButton(next = false))
                add(pageButton(next = true))
            }
        }
        val inputs = if (allEntries.isEmpty()) emptyList() else listOf(PaperDialogTextInput(searchInput,
            text("search-status", "<white>Поиск  <#e8dfd2>·  Боевой ур. <#86dcf1><level>  <#e8dfd2>·  Найдено <white><count>",
                "level" to Component.text(combatLevel?.toString() ?: "—"), "count" to Component.text(entries.size)),
            initial = query.search, maxLength = 80, width = DungeonAtlas.GRID))
        val title = text("catalog-title", "<#ffb277>Каталог данжей")
        show(player, PaperDialogScreen(id = "dungeon.catalog", title = if (pages == 1) title else title.append(Component.text(" · ${query.page + 1} / $pages")),
            body = body, inputs = inputs, buttons = buttons, exitButton = back { main(player) }, columns = 2)) {
            catalog(player, query)
        }
        val reason = when {
            allEntries.isEmpty() -> "empty_catalog"
            entries.isEmpty() -> "no_matches"
            else -> null
        }
        context?.reportOutcome("succeeded", reason, "dungeon.catalog")
    }

    private fun detail(
        player: Player,
        id: String,
        query: DungeonCatalogQuery,
        feedback: Component? = null,
        context: PaperDialogClickContext? = null,
    ) {
        val target = "dungeon:${id.lowercase(Locale.ROOT)}"
        val entry = data.catalog(player).firstOrNull { it.id == id } ?: run {
            context?.reportOutcome("rejected", "missing", target)
            catalog(player, query, changed())
            return
        }
        val blocked = dungeon.insideInstance(player)
        val levels = entry.availableLevels
        val reason = when {
            blocked -> leaveFirst()
            !entry.permissionGranted -> noPermission()
            entry.dynamic && levels.isEmpty() -> text("level-unavailable", "<#e8dfd2>Сейчас нет доступных уровней данжа.")
            else -> null
        }
        val selectLevel = reason == null && entry.dynamic && levels.size > 1
        val details = buildList {
            add(DungeonAtlas.together(typeLabel(entry),
                levelRange(entry)?.let { text("trip-level", "<#e8dfd2>Ур. <#ffcf83><level>", "level" to Component.text(it)) },
                entry.maxPlayers?.takeIf { it > 0 }?.let {
                    text("party-limit", "<#e8dfd2>До <count> игроков", "count" to Component.text(it))
                }))
            addAll(DungeonAtlas.objective(entry.description.map(::clean)) { line ->
                dungeon.text("panel.objective", "<#f4bd6a>Цель <#e8dfd2>· <goal>",
                    "goal" to Component.text(line)).decoration(TextDecoration.ITALIC, false)
            })
            if (reason == null && entry.type != "OPEN_DUNGEON") addAll(lootNotice(data.lootWaits(player, id)))
            if (reason == null && entry.difficulties.any { it.id.isNotBlank() })
                add(text("choose-mode", "<#99f1c9>Выберите сложность для входа"))
        }
        val body = mutableListOf(DungeonAtlas.plate(details))
        reason?.let { body += PaperDialogBody(it, 400) }
        feedback?.takeIf { it != reason }?.let { body += PaperDialogBody(it, 400) }
        val difficulties = if (reason != null) emptyList() else entry.difficulties.ifEmpty { listOf(DungeonDifficultyInfo("", "Войти", null)) }
        val buttons = difficulties.mapIndexed { index, difficulty ->
            val caption = if (difficulty.id.isBlank()) text("enter-default", "<#9bd48d>Войти в данж")
                else text("enter-difficulty", "<#9bd48d><difficulty> · войти", "difficulty" to Component.text(clean(difficulty.name)))
            val tooltip = entryTooltip(entry, difficulty, selectLevel)
            val enter = PaperDialogButton(PaperDialogActionId.of("enter_$index"), caption, tooltip, width = 230, onClick = { click ->
                val level = when {
                    !entry.dynamic -> null
                    selectLevel -> click.number(levelInput)?.toInt() ?: entry.level
                    else -> levels.single()
                }
                val result = data.enter(player, id, difficulty.id.takeIf { it.isNotBlank() }, level)
                when (result) {
                    DungeonAdventureActionResult.REQUESTED -> click.reportOutcome("requested", null, target)
                    DungeonAdventureActionResult.FAILED -> click.reportOutcome("failed", "entry_failed", target)
                    else -> click.reportOutcome("rejected", result.name.lowercase(Locale.ROOT), target)
                }
                if (result in ACCEPTED_ACTIONS) DungeonsMenus.closeDialog(player)
                else detail(player, id, query, resultText(result))
            })
            DungeonDialogStyle.difficulty(enter, difficulty)
        } + listOf(button("bestiary", "bestiary-label", "<#c4abff>Бестиарий ›", "Противники, способности и шансы добычи; записи открываются после победы") {
            local.bestiary(player, entry.id, clean(entry.name)) { detail(player, id, query) }
        }) + if (reason == null && entry.type != "OPEN_DUNGEON") listOf(button("lobbies", "lobbies-label", "<#e5ba73>Другие группы ›", "Войти в собирающуюся группу или наблюдать за походом") {
            lobbies(player, id, query, entry.maxPlayers)
        }) else emptyList()
        show(player, PaperDialogScreen(id = "dungeon.catalog.detail", title = Component.text(clean(entry.name)).color(net.kyori.adventure.text.format.TextColor.color(0xffb277)).decoration(TextDecoration.ITALIC, false),
            body = body, numberInputs = if (selectLevel) listOf(PaperDialogNumberRangeInput(levelInput,
                text("level-input", "<white>Уровень данжа"), levels.first().toFloat(), levels.last().toFloat(),
                initial = levels.minBy { kotlin.math.abs(it - entry.level) }.toFloat(), step = 5f, width = DungeonAtlas.GRID)) else emptyList(),
            buttons = buttons, exitButton = back { catalog(player, query) }, columns = 2)) { detail(player, id, query) }
        context?.reportOutcome("succeeded", null, target)
    }

    private fun lootNotice(waits: List<DungeonLootWait>): List<Component> {
        val remaining = waits.minOfOrNull { it.remainingMillis } ?: return emptyList()
        val minutes = Component.text((remaining - 1) / 60_000 + 1)
        return if (waits.size == 1) listOf(text("loot-delay", "<#ffcf83>Один враг без добычи ещё <minutes> мин.", "minutes" to minutes))
        else listOf(
            text("loot-delays", "<#ffcf83>Врагов без добычи · <count>", "count" to Component.text(waits.size)),
            text("loot-soonest", "<#ffcf83>Первый таймер истечёт через <minutes> мин.", "minutes" to minutes),
        )
    }

    private fun entryTooltip(entry: DungeonCatalogEntry, difficulty: DungeonDifficultyInfo, selectLevel: Boolean): Component {
        if (entry.type == "OPEN_DUNGEON") return text("open-entry", "<#e8dfd2>Перейти в открытый мир")
        val limit = difficulty.gearLimitAt(entry.level) ?: return text("start-entry", "<#e8dfd2>Создать инстанс")
        val offset = difficulty.gearLimit?.takeIf { it.startsWith('+') || it.startsWith('-') }?.toIntOrNull()
        if (!selectLevel || offset == null) return text("gear-limit", "<#e8dfd2>Снаряжение до ур. <limit>", "limit" to Component.text(limit))
        val bonus = when {
            offset > 0 -> " + $offset"
            offset < 0 -> " − ${-offset}"
            else -> ""
        }
        return text("relative-gear-limit", "<#e8dfd2>Снаряжение до уровня данжа<bonus>", "bonus" to Component.text(bonus))
    }

    private fun lobbies(player: Player, content: String, query: DungeonCatalogQuery, capacity: Int?, requestedPage: Int = 0, feedback: Component? = null) {
        val entries = data.lobbies(player, content)
        val pages = ((entries.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        val page = requestedPage.coerceIn(0, pages - 1)
        val body = mutableListOf(PaperDialogBody(text("lobbies-intro", "<#e8dfd2>Выберите собирающуюся группу. Идущий поход можно посмотреть, если наблюдение разрешено."), 468))
        if (entries.isEmpty()) body += PaperDialogBody(text("lobbies-empty", "<#e8dfd2>Открытых групп пока нет. Вы можете создать свой инстанс в карточке данжа."), 468)
        feedback?.let { body += PaperDialogBody(it, 468) }
        val contentButtons = entries.drop(page * pageSize).take(pageSize).mapIndexed { index, lobby ->
            val places = capacity?.takeIf { it > 0 }?.let { "${lobby.players.size}/$it" } ?: lobby.players.size.toString()
            val button = PaperDialogButton(PaperDialogActionId.of("lobby_$index"),
                if (lobby.waiting) text("lobby-join-short", "<#9bd48d>Войти") else text("lobby-watch-short", "<#92bed8>Смотреть"),
                text("lobby-tooltip", "<#e8dfd2>Уровень <level> · <difficulty><newline><newline><players>",
                    "level" to Component.text(lobby.level), "difficulty" to Component.text(clean(lobby.difficulty)),
                    "players" to Component.text(lobby.players.joinToString(", "))),
                width = 230, onClick = {
                    val result = data.join(player, content, lobby.id, !lobby.waiting)
                    if (result in ACCEPTED_ACTIONS) DungeonsMenus.closeDialog(player)
                    else lobbies(player, content, query, capacity, page, resultText(result))
                })
            DungeonAtlas.metric(button, places, lobby.level, if (lobby.waiting) 0x99f1c9 else 0x92bed8)
        }
        val buttons = if (pages > 1) paginatedButtons(
            contentButtons,
            refresh { lobbies(player, content, query, capacity, page) },
            button("previous", "previous-label", "<#92bed8>‹ Предыдущая страница", "Предыдущие группы") { lobbies(player, content, query, capacity, (page - 1 + pages) % pages) },
            button("next", "next-label", "<#92bed8>Следующая страница ›", "Следующие группы") { lobbies(player, content, query, capacity, (page + 1) % pages) },
        ) else contentButtons + refresh { lobbies(player, content, query, capacity, page) }
        show(player, PaperDialogScreen(id = "dungeon.catalog.lobbies", title = text("lobbies-title", "<#e5ba73>Группы данжа"),
            body = body, buttons = buttons, exitButton = back { detail(player, content, query) }, columns = 2)) { lobbies(player, content, query, capacity, page) }
    }

    fun statistics(player: Player) {
        val entries = data.stats(player)
        show(player, PaperDialogScreen(id = "dungeon.statistics", title = text("stats-title", "<#86dcf1>Статистика приключений"),
            body = listOf(if (entries == null) PaperDialogBody(loading(), 320) else DungeonAtlas.facts(entries.filter { it.key != "money" }.map {
                label(it.key, STAT_LABELS[it.key] ?: it.key) to value(it.value)
            })), buttons = listOf(refresh { statistics(player) }), exitButton = back { main(player) })) { statistics(player) }
    }

    fun skills(player: Player, requestedPage: Int = 0) = progression.open(player, requestedPage)

    private fun skillPerks(player: Player, skillId: String, skillPage: Int, requestedPage: Int = 0, feedback: Component? = null) {
        val view = data.perks(player, skillId) ?: run { progression.detail(player, skillId, skillPage); return }
        val pages = ((view.perks.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        val page = requestedPage.coerceIn(0, pages - 1)
        val body = mutableListOf(DungeonAtlas.facts(listOf(
            label("skillLevel", "Уровень навыка") to Component.text(view.skill.level),
            label("activePerks", "Активные перки") to Component.text("${view.perks.count { it.active }} / ${view.maxActive}"),
        )), PaperDialogBody(text("skill-perks-intro", "<#e8dfd2>✔ — выбранный перк. Нажмите для переключения. Требования и эффект указаны в подсказке."), 468))
        feedback?.let { body += PaperDialogBody(it, 468) }
        val contentButtons = view.perks.drop(page * pageSize).take(pageSize).mapIndexed { index, perk ->
            val unlocked = view.skill.level >= perk.requiredLevel
            PaperDialogButton(PaperDialogActionId.of("perk_$index"),
                text(if (perk.active) "perk-active" else if (unlocked) "perk-ready" else "perk-locked",
                    if (perk.active) "<#9bd48d>✔ <name>" else if (unlocked) "<#c4abff>○ <name>" else "<white>[<level>] <name>",
                    "name" to Component.text(clean(perk.name)), "level" to Component.text(perk.requiredLevel)),
                text("perk-tooltip", "<#e8dfd2>Ступень <tier> · нужен уровень <level><newline><newline><description><newline><newline><#c4abff><bonus>",
                    "tier" to Component.text(perk.tier), "level" to Component.text(perk.requiredLevel),
                    "description" to Component.text(perk.description.map(::clean).joinToString("\n")), "bonus" to Component.text(clean(perk.bonus))),
                width = 230, onClick = { skillPerks(player, skillId, skillPage, page, resultText(data.togglePerk(player, skillId, perk.id))) })
        }
        val buttons = if (pages > 1) paginatedButtons(
            contentButtons,
            refresh { skillPerks(player, skillId, skillPage, page) },
            button("previous", "previous-label", "<#92bed8>‹ Предыдущая страница", "Предыдущие перки") { skillPerks(player, skillId, skillPage, (page - 1 + pages) % pages) },
            button("next", "next-label", "<#92bed8>Следующая страница ›", "Следующие перки") { skillPerks(player, skillId, skillPage, (page + 1) % pages) },
        ) else contentButtons
        show(player, PaperDialogScreen(id = "dungeon.skill.perks", title = text("skill-perks-title", "<#c4abff><name> · перки",
            "name" to Component.text(clean(view.skill.name))), body = body, buttons = buttons,
            exitButton = back { progression.detail(player, skillId, skillPage) }, columns = 2)) { skillPerks(player, skillId, skillPage, page) }
    }

    private fun shareableItem(player: Player): ItemStack? {
        if (!player.hasPermission("elitemobs.shareitem")) return null
        return player.inventory.itemInMainHand.takeIf {
            !it.type.isAir && it.itemMeta?.let { meta -> meta.hasDisplayName() && meta.hasLore() } == true
        }
    }

    fun gear(player: Player, feedback: Component? = null) {
        val view = data.gear(player)
        val body = mutableListOf<PaperDialogBody>()
        if (view == null) body += PaperDialogBody(loading(), DungeonAtlas.GRID) else {
            val summary = view.summary.filter { it.key in GEAR_OVERVIEW }
            if (summary.isNotEmpty()) body += DungeonAtlas.facts(summary.map {
                label(it.key, GEAR_LABELS[it.key] ?: it.key) to value(it.value)
            })
        }
        feedback?.let { body += PaperDialogBody(it, DungeonAtlas.GRID) }
        val held = shareableItem(player)?.clone()
        val buttons = view?.equipment.orEmpty().mapIndexed { index, item ->
            val slot = SLOT_LABELS[item.slot] ?: item.slot
            val button = button("equipment_$index", "equipment-label", "<#86dcf1><slot> ›",
                "Показать предмет, уровень и описание") { equipment(player, item.slot) }
                .copy(label = text("equipment-slot", "<#86dcf1><slot> ›", "slot" to label("slot-${item.slot}", slot)),
                    tooltip = text("equipment-name", "<#ffcf83><name><newline><#e8dfd2>Уровень <level> · открыть описание",
                        "name" to Component.text(clean(item.name)), "level" to Component.text(item.level)))
            DungeonAtlas.card(button, item.level.toString(), slot, 0x86dcf1)
        } + listOfNotNull(
            if (view == null) refresh { gear(player) } else button("combat", "combat-label", "<#86dcf1>Боевые параметры ›",
                "Все множители, защита и характеристики") { gearDetail(player, false) },
            if (view != null) button("perks", "perks-label", "<#c4abff>Перки ›", "Выбранные перки оружия и брони") { gearDetail(player, true) } else null,
            if (held != null) button("share", "share-label", "<white>Показать предмет в чате", "Отправить в чат предмет из основной руки") {
                if (shareableItem(player) == held) {
                    DungeonsMenus.closeDialog(player)
                    com.magmaguy.elitemobs.items.ShareItem.showOnChat(player)
                } else gear(player, text("share-changed", "<#e8dfd2>Предмет больше нельзя показать. Проверьте основную руку."))
            } else null,
        )
        show(player, PaperDialogScreen(id = "dungeon.gear", title = text("gear-title", "<#86dcf1>Снаряжение и бой"),
            body = body, buttons = buttons, exitButton = back { main(player) }, columns = 2)) { gear(player) }
    }

    private fun gearDetail(player: Player, perks: Boolean) {
        val view = data.gear(player) ?: run { gear(player); return }
        val body = if (perks) DungeonDialogStyle.framed(text("perks", "<#c4abff>Перки оружия<newline><#e8dfd2><weapon><newline><newline><#c4abff>Перки брони<newline><#e8dfd2><armor>",
            "weapon" to Component.text(view.weaponPerks.map(::clean).joinToString("\n").ifBlank { "Не выбраны" }),
            "armor" to Component.text(view.armorPerks.map(::clean).joinToString("\n").ifBlank { "Не выбраны" })), frame = DialogTables.Frame.EPIC)
        else DungeonAtlas.facts(view.summary.map { label(it.key, GEAR_LABELS[it.key] ?: it.key) to value(it.value) })
        show(player, PaperDialogScreen(id = if (perks) "dungeon.gear.perks" else "dungeon.gear.combat",
            title = text(if (perks) "perks-title" else "combat-title", if (perks) "<#c4abff>Перки оружия и брони" else "<#86dcf1>Боевые параметры"),
            body = listOf(body), buttons = listOf(refresh { gearDetail(player, perks) }), exitButton = back { gear(player) })) { gearDetail(player, perks) }
    }

    private fun equipment(player: Player, slot: String) {
        val item = data.gear(player)?.equipment?.firstOrNull { it.slot == slot } ?: run { gear(player); return }
        val lore = Component.empty().children(item.lore.flatMapIndexed { index, line ->
            val component = LegacyComponentSerializer.legacySection().deserialize(line)
            if (index == 0) listOf(component) else listOf(Component.newline(), component)
        }).decoration(TextDecoration.ITALIC, false)
        show(player, PaperDialogScreen(id = "dungeon.equipment", title = Component.text(clean(item.name)).color(net.kyori.adventure.text.format.TextColor.color(0x86dcf1)).decoration(TextDecoration.ITALIC, false),
            body = listOf(DungeonAtlas.facts(listOf(label("itemLevel", "Уровень предмета") to Component.text(item.level))),
                DungeonDialogStyle.framed(lore, frame = DialogTables.Frame.LEGENDARY)),
            buttons = emptyList(), exitButton = back { gear(player) })) { equipment(player, slot) }
    }

    fun bosses(player: Player, requestedPage: Int = 0, feedback: Component? = null) {
        val entries = data.bosses(player)
        val pages = ceil(entries.size.toDouble() / pageSize).toInt().coerceAtLeast(1)
        val page = requestedPage.coerceIn(0, pages - 1)
        val body = mutableListOf(PaperDialogBody(text("bosses-intro", "<#e8dfd2>Здесь только живые боссы. Нажмите на цель, чтобы включить указатель; повторное нажатие выключит его."), 468))
        if (entries.isEmpty()) body += PaperDialogBody(text("bosses-empty", "<#e8dfd2>Сейчас нет боссов для отслеживания."), 468)
        feedback?.let { body += PaperDialogBody(it, 468) }
        val contentButtons = entries.drop(page * pageSize).take(pageSize).mapIndexed { index, boss ->
            PaperDialogButton(PaperDialogActionId.of("boss_$index"), Component.text(clean(boss.name)).color(net.kyori.adventure.text.format.TextColor.color(0xffb277)),
                text("boss-tooltip", "<#e8dfd2>Уровень <level> · <world><newline><newline>Включить или выключить отслеживание этого босса",
                    "level" to Component.text(boss.level), "world" to Component.text(boss.world)), width = 230,
                onClick = { bosses(player, page, resultText(data.track(player, boss.id))) })
        }
        val buttons = if (pages > 1) paginatedButtons(
            contentButtons,
            refresh { bosses(player, page) },
            button("previous", "previous-label", "<#92bed8>‹ Предыдущая страница", "Предыдущие боссы") { bosses(player, (page - 1 + pages) % pages) },
            button("next", "next-label", "<#92bed8>Следующая страница ›", "Следующие боссы") { bosses(player, (page + 1) % pages) },
        ) else contentButtons + refresh { bosses(player, page) }
        show(player, PaperDialogScreen(id = "dungeon.bosses", title = text("bosses-title", "<#ffb277>Боссы мира"),
            body = body, buttons = buttons, exitButton = back { main(player) }, columns = 2)) { bosses(player, page) }
    }

    fun travel(player: Player, feedback: Component? = null) {
        val blocked = dungeon.insideInstance(player)
        val destination = dungeon.lastReturn(player)
        val body = mutableListOf(PaperDialogBody(text("travel-intro", "<#e8dfd2>Подготовка к походу, торговцы и возвращение к приключениям."), 468))
        if (blocked) body += PaperDialogBody(leaveFirst(), 468)
        feedback?.let { body += PaperDialogBody(it, 468) }
        fun command(id: String, key: String, fallback: String, hint: String,
            unavailable: () -> Component? = { null }, action: () -> Unit): PaperDialogButton {
            val reason = if (blocked) leaveFirst() else unavailable()
            return button(id, if (reason != null) "$key-disabled" else key,
                if (reason != null) "<white>[Недоступно] $fallback" else "<#92bed8>$fallback ›", hint, close = reason == null) {
                val currentReason = if (dungeon.insideInstance(player)) leaveFirst() else unavailable()
                if (currentReason != null) travel(player, currentReason) else action()
            }.let { if (reason == null) it else it.copy(tooltip = reason) }
        }
        val buttons = listOf(
            command("guild", "guild-label", "Гильдия", "Перейти к порталам и заданиям Гильдии") { dungeon.action(player, "tp") },
            command("shops", "shops-label", "Магазины", "Перейти к торговцам Гильдии") { dungeon.action(player, "shops") },
            command("spawn", "spawn-label", "Спавн", "Вернуться на спавн",
                unavailable = { dungeon.spawnTeleportBlockReason(player) }) { player.performCommand(OPEN_EXIT_COMMAND) },
            button("return", if (blocked || destination == null) "return-disabled" else "return-label", if (blocked || destination == null) "<white>[Недоступно] Вернуться в данж" else "<#92bed8>Вернуться в данж ›",
                "Личный портал к месту последнего выхода из обычного данжа", close = !blocked && destination != null) {
                if (blocked) travel(player, leaveFirst())
                else if (destination == null) travel(player, text("return-unavailable", "<#e8dfd2>Нет доступного места выхода. Сначала посетите обычный данж и выйдите из него."))
                else dungeon.returnToLast(player, destination)
            },
        )
        show(player, PaperDialogScreen(id = "dungeon.travel", title = text("travel-title", "<#92bed8>Телепорты приключений"),
            body = body, buttons = buttons, exitButton = back { main(player) }, columns = 2)) { travel(player) }
    }

    private fun catalogTooltip(entry: DungeonCatalogEntry): Component {
        var tooltip = typeLabel(entry)
        levelRange(entry)?.let {
            tooltip = tooltip.append(text("catalog-range", "<#e8dfd2> · ур. <level>", "level" to Component.text(it)))
        }
        if (entry.description.isNotEmpty()) {
            tooltip = tooltip.appendNewline().append(text("catalog-description", "<#e8dfd2><description>",
                "description" to Component.text(entry.description.map(::clean).joinToString("\n"))))
        }
        if (entry.difficulties.isNotEmpty()) {
            tooltip = tooltip.appendNewline().appendNewline()
            entry.difficulties.forEachIndexed { index, mode ->
                if (index > 0) tooltip = tooltip.append(Component.text("   "))
                tooltip = tooltip.append(DungeonDialogStyle.modeHint(mode))
            }
        }
        return tooltip
    }

    private fun typeLabel(entry: DungeonCatalogEntry): Component = text("type-${entry.type.lowercase(Locale.ROOT)}", when (entry.type) {
        "OPEN_DUNGEON" -> "<#92bed8>Открытый мир"
        "ARENA" -> "<#ffb277>Арена"
        else -> "<#c4abff>Инстанс"
    })
    private fun levelRange(entry: DungeonCatalogEntry): String? {
        val low = if (entry.dynamic) entry.availableLevels.firstOrNull() ?: return null else entry.lowestLevel
        val high = if (entry.dynamic) entry.availableLevels.last() else entry.highestLevel
        return when {
            low <= 0 || high < low -> entry.level.takeIf { it > 0 }?.toString()
            low == high -> low.toString()
            else -> "$low–$high"
        }
    }

    private fun resultText(result: DungeonAdventureActionResult): Component = when (result) {
        DungeonAdventureActionResult.REQUESTED -> text("action-requested", "<#9bd48d>✔ Запрос на вход отправлен")
        DungeonAdventureActionResult.SPECTATING -> text("action-spectating", "<#92bed8>Запрос на наблюдение отправлен")
        DungeonAdventureActionResult.TRACKED -> text("action-tracked", "<#9bd48d>✔ Отслеживание переключено")
        DungeonAdventureActionResult.UNTRACKED -> text("action-untracked", "<#e8dfd2>Отслеживание выключено")
        DungeonAdventureActionResult.PERK_ACTIVATED -> text("perk-activated", "<#9bd48d>✔ Перк включён")
        DungeonAdventureActionResult.PERK_DEACTIVATED -> text("perk-deactivated", "<#e8dfd2>Перк выключен")
        DungeonAdventureActionResult.LEVEL_REQUIRED -> text("perk-level-required", "<#e8dfd2>Ваш уровень навыка пока недостаточен для этого перка.")
        DungeonAdventureActionResult.PERK_LIMIT -> text("perk-limit", "<#e8dfd2>Достигнут лимит активных перков. Сначала выключите один из выбранных.")
        DungeonAdventureActionResult.INVALID_SELECTION -> text("invalid-selection", "<#e8dfd2>Выбранный уровень или сложность изменились. Выберите их заново.")
        DungeonAdventureActionResult.NO_PERMISSION -> noPermission()
        DungeonAdventureActionResult.IN_INSTANCE -> leaveFirst()
        DungeonAdventureActionResult.MISSING, DungeonAdventureActionResult.CHANGED -> changed()
        DungeonAdventureActionResult.FAILED -> text("action-failed", "<#e8dfd2>Действие не выполнено. Проверьте сообщение и попробуйте снова.")
    }
    private fun rootExit(player: Player) = PaperDialogButton(PaperDialogActionId.of(if (MenuEscapeBehavior.goesBack(player)) "back" else "close"),
        text(if (MenuEscapeBehavior.goesBack(player)) "back-label" else "close-label", if (MenuEscapeBehavior.goesBack(player)) "<white>‹ Назад" else "<white>Закрыть"), width = 200, closeDialogBeforeAction = !MenuEscapeBehavior.goesBack(player), onClick = {})
    private fun back(returnTo: () -> Unit) = PaperDialogButton(PaperDialogActionId.of("back"), text("back-label", "<white>‹ Назад"), width = 200, onClick = { returnTo() })
    private fun refresh(action: (PaperDialogClickContext) -> Unit) =
        button("refresh", "refresh-label", "<white>Обновить", "Получить текущие данные", action = action)

    private fun paginatedButtons(
        content: List<PaperDialogButton>,
        refresh: PaperDialogButton,
        previous: PaperDialogButton,
        next: PaperDialogButton,
    ): List<PaperDialogButton> = content + listOf(refresh, previous, next)

    private fun button(id: String, key: String, fallback: String, hint: String, close: Boolean = false, action: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), text(key, fallback), text("$key-tooltip", "<#e8dfd2>$hint"), width = 230, closeDialogBeforeAction = close, onClick = action)
    private fun label(key: String, fallback: String) = text("fields.$key", "<#e8dfd2>$fallback")
    private fun value(value: String?) = value?.let { Component.text(clean(it)).color(net.kyori.adventure.text.format.TextColor.color(0xe8dfd2)) } ?: unavailable()
    private fun clean(value: String) = plainDungeonQuestText(value)
    private fun loading() = text("loading", "<#e8dfd2>Данные героя ещё загружаются. Попробуйте обновить страницу.")
    private fun unavailable() = text("unavailable", "<#e8dfd2>Сейчас недоступно")
    private fun noLocalDungeons() = text("catalog-unavailable", "<#e8dfd2>На этом сервере нет доступных данжей. Перейдите в «Телепорты» → «Гильдия».")
    private fun noPermission() = text("no-permission", "<#e8dfd2>У вас нет доступа к этому действию.")
    private fun leaveFirst() = text("leave-first", "<#e8dfd2>Сначала завершите текущий поход или выйдите через панель данжа. Просматривать каталог можно прямо здесь.")
    private fun changed() = text("changed", "<#e8dfd2>Список изменился. Страница обновлена; выберите цель заново.")
    private fun text(key: String, fallback: String, vararg values: Pair<String, Component>) =
        dungeon.text("adventure.$key", fallback, *values).decoration(TextDecoration.ITALIC, false)

    companion object {
        private val ACCEPTED_ACTIONS = setOf(DungeonAdventureActionResult.REQUESTED, DungeonAdventureActionResult.SPECTATING,
            DungeonAdventureActionResult.TRACKED, DungeonAdventureActionResult.UNTRACKED)
        private val STAT_LABELS = mapOf("rank" to "Место в рейтинге", "score" to "Счёт приключений", "dungeons" to "Пройдено данжей",
            "combatLevel" to "Боевой уровень", "kills" to "Убито элит", "highestKill" to "Сильнейшая победа", "quests" to "Выполнено заданий",
            "deaths" to "Смерти", "activeQuests" to "Активные задания")
        private val GEAR_OVERVIEW = setOf("combatLevel", "weaponLevel", "armorLevel", "weaponFactor", "defenseMatch", "critChance", "health")
        private val GEAR_LABELS = mapOf("combatLevel" to "Боевой уровень", "referenceLevel" to "Уровень противника", "weaponLevel" to "Уровень оружия",
            "weaponSkill" to "Навык оружия", "weaponSkillLevel" to "Уровень навыка", "armorSkillLevel" to "Навык брони", "armorLevel" to "Защита брони",
            "weaponFactor" to "Множитель оружия", "critChance" to "Шанс крита", "enchantmentBonus" to "Бонус зачарований", "threatMultiplier" to "Множитель угрозы",
            "health" to "Здоровье", "maxHealth" to "Максимум здоровья", "defenseMatch" to "Защита от ударов")
        private val SLOT_LABELS = mapOf("helmet" to "Шлем", "chestplate" to "Нагрудник", "leggings" to "Поножи", "boots" to "Ботинки",
            "mainhand" to "Основная рука", "offhand" to "Вторая рука")
    }
}

package ru.arc.hooks.elitemobs

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.dungeons.menu.DungeonsMenus
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

internal enum class DungeonProgressionAvailability { READY, LOADING, DISABLED }

internal data class DungeonProgressionView(
    val availability: DungeonProgressionAvailability,
    val skills: List<DungeonProgressionSkill> = emptyList(),
    val books: List<DungeonProgressionBook> = emptyList(),
)

internal data class DungeonProgressionBook(
    val id: String,
    val name: String,
    val earnedAt: Long,
    val gains: List<DungeonProgressionBookGain>,
)

internal data class DungeonProgressionBookGain(
    val skillId: String,
    val name: String,
    val xp: Long,
    val levelBefore: Int,
    val levelAfter: Int,
)

internal enum class DungeonProgressionBookResult { APPLIED, LOADING, MISSING, PENDING, FAILED }

/** A render snapshot of native skill progress, never a second XP account. */
internal data class DungeonProgressionSkill(
    val skill: DungeonSkillInfo,
    val maxLevel: Int?,
    val gainDescription: String,
    val passive: DungeonProgressionPassive? = null,
    val nextUnlock: DungeonProgressionUnlock? = null,
)

/** Percent values are percentage points: 3.5 means +3.5%, not 350%. */
internal data class DungeonProgressionPassive(
    val label: String,
    val percent: Double,
    val nextLevel: Int? = null,
    val nextPercent: Double? = null,
)

internal data class DungeonProgressionUnlock(
    val name: String,
    val requiredLevel: Int,
    val description: String,
)

/** Native navigation and presentation; the supplied owner reads and changes native XP. */
internal class DungeonSkillProgressionMenus(
    private val dungeon: EMDungeonQol,
    private val read: (Player) -> DungeonProgressionView,
    private val preview: (Player, String) -> DungeonProgressionBook?,
    private val consume: (Player, String, (DungeonProgressionBookResult) -> Unit) -> Unit,
    private val openPerks: (Player, String, Int) -> Unit,
    private val returnTo: (Player) -> Unit,
    private val show: (Player, PaperDialogScreen, (() -> Unit)?) -> Unit,
    private val showConfirmation: (Player, PaperDialogScreen, (() -> Unit)?, () -> Unit) -> Unit = { player, screen, reopen, dismiss ->
        val close = PaperDialogButton(PaperDialogActionId.of("close"),
            dungeon.text("progression.close", "<white>Закрыть"), width = 200, closeDialogBeforeAction = true) { }
        DungeonsMenus.openDialog(player, screen, close, reopen, dismiss)
    },
) {
    private data class PendingBook(val bookId: String)
    private val pending = mutableMapOf<UUID, PendingBook>()

    fun open(player: Player, requestedPage: Int = 0, feedback: Component? = null) {
        val view = read(player)
        val pages = ((view.skills.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val page = requestedPage.coerceIn(0, pages - 1)
        val skills = view.skills.drop(page * PAGE_SIZE).take(PAGE_SIZE)
        val ready = view.availability == DungeonProgressionAvailability.READY
        val body = buildList {
            feedback?.let { add(body(it)) }
            when (view.availability) {
                DungeonProgressionAvailability.LOADING -> add(body(text("loading", "<#e8dfd2>Данные навыков загружаются. Обновите страницу через несколько секунд.")))
                DungeonProgressionAvailability.DISABLED -> add(body(text("disabled", "<#e8dfd2>Боевые навыки на этом сервере недоступны.")))
                DungeonProgressionAvailability.READY -> if (skills.isEmpty()) {
                    add(body(text("empty", "<#e8dfd2>Список навыков пока недоступен. Попробуйте обновить страницу.")))
                }
            }
        }
        val buttons = buildList {
            if (ready) {
                skills.forEach { entry ->
                    val skill = entry.skill
                    val progress = when {
                        capped(entry) -> "макс."
                        skill.nextXp <= 0 || !skill.progress.isFinite() -> "—"
                        else -> "${(skill.progress.coerceIn(0.0, 1.0) * 100).toInt()}%"
                    }
                    val tint = skillColor(skill.id)
                    val button = PaperDialogButton(
                        PaperDialogActionId.of("progression_${skill.id.lowercase(Locale.ROOT)}"),
                        skillName(entry),
                        skillTooltip(entry), width = DungeonAtlas.HALF,
                        onClick = { detail(player, skill.id, page) },
                    )
                    add(DungeonAtlas.metric(button, progress, skill.level, tint.value()))
                }
                val library = PaperDialogButton(PaperDialogActionId.of("books"),
                    text("library-short", "<#c4a7e7>Книги"),
                    text("library-tooltip", "<#e8dfd2>Личная библиотека: опыт за завершённые инстансы"), width = DungeonAtlas.HALF,
                    onClick = { books(player, overviewPage = page) })
                add(DungeonAtlas.metric(library, view.books.size.toString()))
            }
            if (ready && pages > 1) {
                add(action("previous", "previous", "<#92bed8>‹ Предыдущая страница", "Предыдущие навыки") {
                    open(player, (page - 1 + pages) % pages)
                })
                add(action("next", "next", "<#92bed8>Следующая страница ›", "Следующие навыки") {
                    open(player, (page + 1) % pages)
                })
            } else if (view.availability == DungeonProgressionAvailability.LOADING || (ready && skills.isEmpty())) {
                add(refresh { open(player, page) })
            }
        }
        show(player, PaperDialogScreen(
            id = "dungeon.progression", title = if (pages > 1) text("hero-title-page", "<#c4abff>Навыки героя · <page> / <pages>",
                "page" to literal(page + 1), "pages" to literal(pages)) else text("hero-title", "<#c4abff>Навыки героя"),
            body = body, buttons = buttons, exitButton = back { returnTo(player) }, columns = 2,
        )) { open(player, page) }
    }

    fun detail(player: Player, skillId: String, overviewPage: Int = 0, feedback: Component? = null) {
        val view = read(player)
        val entry = view.skills.firstOrNull { it.skill.id == skillId }
        if (view.availability != DungeonProgressionAvailability.READY || entry == null) {
            open(player, overviewPage, feedback ?: text("changed", "<#e8dfd2>Данные навыка изменились. Обзор обновлён."))
            return
        }
        val capped = capped(entry)
        val bookCount = view.books.count { book -> book.gains.any { it.skillId == skillId } }
        val stats = buildList {
            add(label("level", "Уровень").appendSpace().append(level(entry)))
            add(xp(entry))
            entry.passive?.let { passive ->
                add(literal(passive.label).color(BODY_COLOR))
                val value = text("passive-value", "<#c4abff>+<percent>% <#e8dfd2>только в данжах", "percent" to percent(passive.percent))
                val next = if (capped) null else nextPassive(passive)
                add(if (next == null) value else value.append(DungeonAtlas.text("   ·   ")).append(next))
            }
        }
        val body = buildList {
            feedback?.let { add(body(it)) }
            add(DungeonAtlas.plate(stats))
            val lines = buildList {
                add(literal(entry.gainDescription).color(BODY_COLOR))
                if (!capped) entry.nextUnlock?.let { unlock ->
                    add(unlockGoal(unlock).color(skillColor(entry.skill.id)))
                    if (unlock.description.isNotBlank()) add(literal(unlock.description).color(BODY_COLOR))
                }
                if (capped) add(text("capped", "<#e8dfd2>Максимальный уровень достигнут. Книги опыта для этого навыка не расходуются."))
                else if (bookCount == 0) add(text("no-books-short", "<#e8dfd2>Для этого навыка пока нет книг прохождений."))
                else add(text("book-count", "<#e8dfd2>Книг для навыка <#c4abff><count>", "count" to literal(bookCount)))
            }
            add(body(Component.join(JoinConfiguration.newlines(), lines)))
        }
        val buttons = buildList {
            if (!capped && bookCount > 0) add(action("books", "books", "<#c4a7e7>Применить книгу ›", "Посмотреть книги прохождений, содержащие опыт этого навыка") {
                books(player, skillId, overviewPage)
            })
            add(action("perks", "abilities", "<#c4abff>Способности ›", "Посмотреть, выбрать или выключить способности этого навыка") {
                openPerks(player, skillId, overviewPage)
            })
        }
        show(player, PaperDialogScreen(
            id = "dungeon.progression.${skillId.lowercase(Locale.ROOT)}",
            title = text("detail-title", "<#c4abff><name> · развитие", "name" to skillName(entry)),
            body = body, buttons = buttons, exitButton = back { open(player, overviewPage) }, columns = 2,
        )) { detail(player, skillId, overviewPage) }
    }

    fun books(player: Player, skillId: String? = null, overviewPage: Int = 0, requestedPage: Int = 0, feedback: Component? = null) {
        val view = read(player)
        if (view.availability != DungeonProgressionAvailability.READY) {
            open(player, overviewPage, feedback)
            return
        }
        val skill = view.skills.firstOrNull { it.skill.id == skillId }
        val available = view.books.filter { book -> skillId == null || book.gains.any { it.skillId == skillId } }
        val pages = ((available.size + BOOKS_PER_PAGE - 1) / BOOKS_PER_PAGE).coerceAtLeast(1)
        val page = requestedPage.coerceIn(0, pages - 1)
        val listed = available.drop(page * BOOKS_PER_PAGE).take(BOOKS_PER_PAGE)
        val body = mutableListOf<PaperDialogBody>()
        feedback?.let { body += body(it) }
        if (listed.isEmpty()) {
            body += body(text("library-empty", "<#e8dfd2>Книг пока нет. Завершите инстанс с боевым опытом, чтобы получить конспект с 10% заработанного опыта."))
        } else if (feedback == null) {
            body += DungeonAtlas.plate(listOf(
                text("library-share", "<#ffe6a5>В книге 10% опыта за инстанс"),
                if (pages > 1) text("library-page", "<#e8dfd2>Страница <page> из <pages>", "page" to literal(page + 1), "pages" to literal(pages))
                else text("library-store", "<#e8dfd2>Книги хранятся вне инвентаря"),
            ))
        }
        // A single page has room for full expedition names. Number paged runs consistently across both columns.
        val wide = pages == 1
        val buttons = buildList {
            listed.forEachIndexed { index, book ->
                val summary = text("book-summary", "<#c4abff>+<xp> опыта<newline><#e8dfd2>Навыков: <count> · <date>",
                    "xp" to number(book.gains.sumOf { it.xp }), "count" to literal(book.gains.size),
                    "date" to literal(DATE.format(Instant.ofEpochMilli(book.earnedAt))))
                val title = dungeonBookName(book.name)
                val tooltip = summary.appendNewline().appendNewline().append(gainsSummary(book))
                val button = PaperDialogButton(PaperDialogActionId.of("book_$index"),
                    text("book-label", "<#c4a7e7><name> ›", "name" to literal(title)), tooltip,
                    width = if (wide) DungeonAtlas.WIDE else DungeonAtlas.HALF,
                    onClick = { confirm(player, book.id, skillId, overviewPage, page) })
                val compact = shortDungeonBookName(title)
                add(if (wide) button else DungeonAtlas.card(button, (page * BOOKS_PER_PAGE + index + 1).toString(),
                    compact, 0xffe6a5, includeTitle = compact != title))
            }
            if (skillId != null) add(action("all_books", "all-books-short", "<#e5ba73>Все книги ›", "Показать книги для всех навыков") { books(player, overviewPage = overviewPage) })
            if (listed.isEmpty() || feedback != null) add(refresh { books(player, skillId, overviewPage, page) })
            if (pages > 1) {
                add(action("previous", "previous", "<#92bed8>‹ Предыдущая страница", "Предыдущие книги") { books(player, skillId, overviewPage, (page - 1 + pages) % pages) })
                add(action("next", "next", "<#92bed8>Следующая страница ›", "Следующие книги") { books(player, skillId, overviewPage, (page + 1) % pages) })
            }
        }.map { if (wide) it.copy(width = DungeonAtlas.WIDE) else it }
        show(player, PaperDialogScreen(
            id = "dungeon.progression.books${skillId?.let { ".${it.lowercase(Locale.ROOT)}" }.orEmpty()}",
            title = if (skill != null) text("library-filtered-title", "<#c4abff>Книги прохождений · <name>", "name" to literal(skill.skill.name))
                else text("library-title", "<#c4abff>Книги прохождений"), body = body, buttons = buttons,
            exitButton = back { if (skillId == null) open(player, overviewPage) else detail(player, skillId, overviewPage) }, columns = if (wide) 1 else 2,
        )) { books(player, skillId, overviewPage, page) }
    }

    private fun confirm(player: Player, bookId: String, skillId: String?, overviewPage: Int, bookPage: Int, feedback: Component? = null, requestedGainPage: Int = 0) {
        val book = preview(player, bookId) ?: run {
            unavailableBook(player, skillId, overviewPage, bookPage)
            return
        }
        val attempt = pending[player.uniqueId]?.takeIf { it.bookId == bookId }
        val pages = ((book.gains.size + GAINS_PER_PAGE - 1) / GAINS_PER_PAGE).coerceAtLeast(1)
        val page = requestedGainPage.coerceIn(0, pages - 1)
        val listed = book.gains.drop(page * GAINS_PER_PAGE).take(GAINS_PER_PAGE)
        val body = mutableListOf<PaperDialogBody>()
        feedback?.let { body += body(it) }
        body += DungeonAtlas.plate(listOf(
            literal(dungeonBookName(book.name)).color(TextColor.color(0xffe6a5)),
            text("confirm-spend", "<#e8dfd2>Конспект спишется один раз"),
        ))
        val gains = listed.map { gain ->
            text("gain-line", "<white><name>   <#c4abff>+<xp> опыта   <#e8dfd2><before> → <after>",
                "name" to literal(gain.name), "xp" to number(gain.xp), "before" to literal(gain.levelBefore), "after" to literal(gain.levelAfter))
        }
        val scope = if (pages > 1) text("gain-range", "<#ffe6a5><from>–<to> из <total> навыков. Применится вся книга.",
            "from" to literal(page * GAINS_PER_PAGE + 1), "to" to literal(page * GAINS_PER_PAGE + listed.size), "total" to literal(book.gains.size))
        else text("gain-all", "<#ffe6a5>Опыт получат все перечисленные навыки.")
        body += body(Component.join(JoinConfiguration.newlines(), gains + scope))
        if (attempt != null) body += body(text("applying", "<#e8dfd2>Применяем книгу. Дождитесь подтверждения начисления."))
        val apply = action("apply_book", "apply-short", "<#9bd48d>Применить книгу", "Начислить опыт по всем навыкам книги и израсходовать конспект") {
            if (pending.containsKey(player.uniqueId)) return@action
            val current = preview(player, bookId)
            if (current == null) unavailableBook(player, skillId, overviewPage, bookPage)
            else if (current != book) confirm(player, bookId, skillId, overviewPage, bookPage,
                text("preview-changed", "<#e8dfd2>Прогресс навыков изменился. Проверьте обновлённое начисление и подтвердите ещё раз."), page)
            else {
                val operation = PendingBook(bookId)
                pending[player.uniqueId] = operation
                confirm(player, bookId, skillId, overviewPage, bookPage, requestedGainPage = page)
                consume(player, bookId) { result ->
                    if (pending[player.uniqueId] !== operation) return@consume
                    pending.remove(player.uniqueId)
                    if (!player.isOnline) return@consume
                    val message = if (result == DungeonProgressionBookResult.APPLIED) text("applied", "<#9bd48d>Конспект применён: +<xp> опыта. Прогресс навыков обновлён.",
                        "xp" to number(book.gains.sumOf { it.xp })) else resultText(result)
                    if (result == DungeonProgressionBookResult.APPLIED && skillId != null) detail(player, skillId, overviewPage, message)
                    else books(player, skillId, overviewPage, bookPage, message)
                }
            }
        }
        val buttons = if (attempt != null) emptyList() else buildList {
            add(if (pages > 1) apply else apply.copy(width = DungeonAtlas.WIDE))
            if (pages > 1) {
                add(action("previous", "previous", "<#92bed8>‹ Предыдущая страница", "Предыдущие начисления") {
                    confirm(player, bookId, skillId, overviewPage, bookPage, requestedGainPage = (page - 1 + pages) % pages)
                })
                add(action("next", "next", "<#92bed8>Следующая страница ›", "Следующие начисления") {
                    confirm(player, bookId, skillId, overviewPage, bookPage, requestedGainPage = (page + 1) % pages)
                })
            }
        }
        showConfirmation(player, PaperDialogScreen(
            id = "dungeon.progression.book.confirm", title = text("confirm-title", "<#c4abff>Применение конспекта"),
            body = body, buttons = buttons, exitButton = back { books(player, skillId, overviewPage, bookPage) }, columns = if (pages > 1) 2 else 1,
        ), { confirm(player, bookId, skillId, overviewPage, bookPage, requestedGainPage = page) }, {
            if (attempt != null && pending[player.uniqueId] === attempt) pending.remove(player.uniqueId)
        })
    }

    private fun unavailableBook(player: Player, skillId: String?, overviewPage: Int, bookPage: Int) {
        if (read(player).availability == DungeonProgressionAvailability.READY)
            books(player, skillId, overviewPage, bookPage, resultText(DungeonProgressionBookResult.MISSING))
        else open(player, overviewPage)
    }

    private fun resultText(result: DungeonProgressionBookResult) = when (result) {
        DungeonProgressionBookResult.APPLIED -> text("applied-short", "<#9bd48d>Конспект применён. Прогресс навыков обновлён.")
        DungeonProgressionBookResult.LOADING -> text("book-loading", "<#e8dfd2>Данные героя ещё загружаются. Обновите библиотеку через несколько секунд.")
        DungeonProgressionBookResult.MISSING -> text("book-missing", "<#e8dfd2>Этой книги больше нет в библиотеке. Список обновлён.")
        DungeonProgressionBookResult.PENDING -> text("book-pending", "<#e8dfd2>Книга уже применяется. Дождитесь завершения операции.")
        DungeonProgressionBookResult.FAILED -> text("book-failed", "<#e8dfd2>Сохранение ещё не подтверждено. Повторно книга не списывается; обновите окно позже.")
    }

    private fun gainsSummary(book: DungeonProgressionBook) = book.gains.map { gain ->
        text("book-gain-summary", "<#e8dfd2><name>: <#c4abff>+<xp> опыта", "name" to literal(gain.name), "xp" to number(gain.xp))
    }.reduceOrNull { result, line -> result.append(Component.newline()).append(line) } ?: Component.empty()

    private fun skillTooltip(entry: DungeonProgressionSkill): Component {
        val blocks = buildList {
            add(skillName(entry).append(text("tip-level", "<#e8dfd2> · Ур. <level>", "level" to level(entry))))
            if (!capped(entry)) add(xp(entry))
            add(Component.empty())
            entry.passive?.let { passive ->
                val current = text("tooltip-passive", "<#e8dfd2>Только в данжах: <name> <#c4abff>+<percent>%",
                    "name" to literal(passive.label), "percent" to percent(passive.percent))
                val next = if (capped(entry)) null else nextPassive(passive)
                add(if (next == null) current else current.appendNewline().append(next))
            }
            when {
                capped(entry) -> add(text("goal-complete", "<#9bd48d>Максимальный уровень"))
                entry.nextUnlock != null -> add(unlockGoal(entry.nextUnlock))
                entry.passive?.nextLevel == null -> add(text("goal-none", "<#e8dfd2>Все ступени открыты"))
            }
        }
        return Component.newline().append(Component.join(JoinConfiguration.newlines(), blocks))
            .appendNewline().colorIfAbsent(BODY_COLOR).decoration(TextDecoration.ITALIC, false)
    }

    private fun nextPassive(passive: DungeonProgressionPassive): Component? {
        if (passive.nextLevel == null || passive.nextPercent == null) return null
        return text("next-passive-value", "<#e8dfd2>Ур. <level> · <#c4abff>+<percent>%",
            "level" to literal(passive.nextLevel), "percent" to percent(passive.nextPercent))
    }

    private fun unlockGoal(unlock: DungeonProgressionUnlock) =
        text("goal-unlock", "<#e8dfd2>Ур. <level> · <name>",
            "level" to literal(unlock.requiredLevel), "name" to literal(unlock.name))

    private fun capped(entry: DungeonProgressionSkill) = entry.maxLevel?.let { entry.skill.level >= it } == true
    private fun level(entry: DungeonProgressionSkill) = if (entry.maxLevel == null)
        text("level-open", "<#c4abff><level>", "level" to literal(entry.skill.level))
    else text("level-value", "<#c4abff><level> / <max>", "level" to literal(entry.skill.level), "max" to literal(entry.maxLevel))

    private fun xp(entry: DungeonProgressionSkill) = when {
        capped(entry) -> text("xp-complete", "<#9bd48d>Навык полностью развит")
        entry.skill.nextXp <= 0 -> text("xp-current", "<#e8dfd2><current> опыта", "current" to number(entry.skill.xp))
        else -> text("xp-progress", "<#e8dfd2><current> / <required> опыта",
            "current" to number(entry.skill.xp), "required" to number(entry.skill.nextXp))
    }

    private fun body(component: Component) = PaperDialogBody(
        component.colorIfAbsent(BODY_COLOR).decoration(TextDecoration.ITALIC, false), DungeonAtlas.GRID)
    private fun label(key: String, fallback: String) = text("fields.$key", "<#e8dfd2>$fallback")
    private fun skillName(entry: DungeonProgressionSkill) = literal(entry.skill.name).color(skillColor(entry.skill.id))
    private fun skillColor(skillId: String) = TextColor.color(when (skillId) {
        "SWORDS" -> 0xffb277
        "AXES" -> 0xff8f80
        "ARMOR" -> 0x86dcf1
        "BOWS" -> 0x9bd48d
        "CROSSBOWS" -> 0xc8dc88
        "TRIDENTS" -> 0x85dfc4
        "HOES" -> 0xb7a0eb
        "MACES" -> 0xe5ba73
        "SPEARS" -> 0x92bed8
        "STAVES" -> 0xf3a2c9
        "WANDS" -> 0xd8adff
        else -> 0xc4abff
    })
    private fun literal(value: Any) = Component.text(plainDungeonQuestText(value.toString())).decoration(TextDecoration.ITALIC, false)
    private fun number(value: Long) = literal(String.format(Locale.ROOT, "%,d", value).replace(',', ' '))
    private fun percent(value: Double) = literal(BigDecimal.valueOf(value).stripTrailingZeros().toPlainString().replace('.', ','))
    private fun text(key: String, fallback: String, vararg values: Pair<String, Component>) =
        dungeon.text("progression.$key", fallback, *values).colorIfAbsent(BODY_COLOR).decoration(TextDecoration.ITALIC, false)
    private fun back(action: () -> Unit) = PaperDialogButton(PaperDialogActionId.of("back"), text("back", "<white>‹ Назад"), width = 200, onClick = { action() })
    private fun refresh(onRefresh: () -> Unit) = action("refresh", "refresh", "<white>Обновить", "Получить текущие уровни и книги прохождений", onRefresh)
    private fun action(id: String, key: String, fallback: String, hint: String, action: () -> Unit) = PaperDialogButton(
        PaperDialogActionId.of(id), text(key, fallback), text("$key-tooltip", "<#e8dfd2>$hint"), width = DungeonAtlas.HALF, onClick = { action() },
    )

    companion object {
        private const val PAGE_SIZE = 8
        private const val BOOKS_PER_PAGE = 3
        private const val GAINS_PER_PAGE = 4
        private val BODY_COLOR = TextColor.color(0xe8dfd2)
        private val DATE = DateTimeFormatter.ofPattern("dd.MM").withZone(ZoneId.systemDefault())
    }
}

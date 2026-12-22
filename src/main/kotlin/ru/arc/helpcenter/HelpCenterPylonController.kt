package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

/** The catalogue and cards are rebuilt on every visit. Only the explicit priced action calls learn. */
internal class HelpCenterPylonController(
    settings: HelpCenterSettings,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val source: PylonResearchSource,
) {
    private val presentation = HelpCenterPresentation(settings)

    private enum class Filter { ALL, AVAILABLE, LEARNED }
    private data class Hit(val research: PylonResearch, val item: PylonItem? = null)

    fun open(player: Player, returnTo: (() -> Unit)? = null) {
        catalog(player, returnTo, Filter.ALL, "", 0)
    }

    private fun catalog(player: Player, returnTo: (() -> Unit)?, filter: Filter, query: String, requested: Int) {
        val snapshot = source.snapshot(player)
        if (snapshot == null || snapshot.researches.isEmpty()) {
            navigation.visit(player) { catalog(player, returnTo, filter, query, requested) }
            show(player, PaperDialogScreen(
                id = "help.pylon", title = text("Pylon · Первые исследования", MINT),
                body = listOf(PaperDialogBody(text("Исследования доступны на Survival."))) + instructions(),
                buttons = emptyList(), exitButton = back(returnTo),
            ))
            return
        }
        val hits = search(snapshot, filter, query)
        val pages = pages(hits.size)
        val page = requested.coerceIn(0, pages - 1)
        fun browse(index: Int) = catalog(player, returnTo, filter, query, index)
        val reopen = { browse(page) }
        navigation.visit(player, reopen)
        val body = buildList {
            add(presentation.highlights(listOf(
                text("Очки исследований") to text(snapshot.points.toString(), GOLD),
                text("Изучено") to text("${snapshot.researches.count { it.learned }} из ${snapshot.researches.size}", MINT),
                text("Страница") to text("${page + 1} из $pages", WHITE),
            ), WIDTH, 3))
            if (hits.isEmpty()) add(PaperDialogBody(text(when {
                query.isNotBlank() -> "Совпадений нет. Измените запрос или снимите фильтр."
                filter == Filter.LEARNED -> "Вы пока не изучили ни одной технологии."
                else -> "Сейчас нет новых технологий, на которые хватает очков."
            }), WIDTH))
        }
        val buttons = buildList {
            add(button("search", text("Найти", WHITE)) { context ->
                catalog(player, returnTo, filter, context.query(), 0)
            })
            add(guideButton(player, reopen))
            fun toggle(id: String, label: String, target: Filter, tip: String) {
                val selected = filter == target
                add(button(id, if (selected) text("✔ $label", GREEN) else text("○ $label", WHITE),
                    text(if (selected) "Снять фильтр" else tip)) { context ->
                    catalog(player, returnTo, if (selected) Filter.ALL else target, context.query(), 0)
                })
            }
            toggle("available", "Доступные", Filter.AVAILABLE, "Новые технологии, на которые хватает очков")
            toggle("learned", "Изученные", Filter.LEARNED, "Уже открытые технологии")
            hits.drop(page * PAGE_SIZE).take(PAGE_SIZE).forEachIndexed { index, hit ->
                val research = hit.research
                val item = hit.item
                val name = item?.name ?: research.name
                val original = item?.originalName ?: research.originalName
                val status = when {
                    research.learned -> "Изучено"
                    research.cost == null -> "Цена недоступна"
                    else -> points(research.cost)
                }
                val purpose = if (item == null) "Технология" else "Предмет · ${research.name}"
                val tooltip = text("\n$name" + (if (original != name) "\n$original" else "") + "\n\n$purpose · $status\n")
                add(button("result_$index", entryLabel(name, research), tooltip) {
                    details(player, research.id, reopen, itemId = item?.id, fromSearch = item != null)
                })
            }
        }
        val screen = PaperDialogScreen(
            id = "help.pylon", title = text("Pylon · Исследования", MINT),
            body = body, columns = 2, buttons = buttons, exitButton = back(returnTo),
            inputs = listOf(PaperDialogTextInput(SEARCH, text("Предмет или технология на русском или английском"),
                initial = query, width = 368, maxLength = MAX_QUERY)),
        )
        show(player, paged(screen, page, pages, ::browse))
    }

    private fun search(snapshot: PylonSnapshot, filter: Filter, query: String): List<Hit> = buildList {
        val needle = normalize(query)
        fun matches(name: String, original: String) = needle in normalize(name) || needle in normalize(original)
        for (research in snapshot.researches) {
            if (filter == Filter.AVAILABLE && !research.canLearn(snapshot.points)) continue
            if (filter == Filter.LEARNED && !research.learned) continue
            if (needle.isEmpty()) {
                add(Hit(research))
                continue
            }
            val items = research.items.filter { matches(it.name, it.originalName) }
            // A same-named item already shows the price and links to the whole research.
            if (matches(research.name, research.originalName) && items.none { it.name == research.name }) {
                add(Hit(research))
            }
            items.forEach { add(Hit(research, it)) }
        }
    }

    private fun PaperDialogClickContext.query() = text(SEARCH).orEmpty().trim().take(MAX_QUERY)
    private fun normalize(value: String) = value.lowercase().replace('ё', 'е')
    private fun PylonResearch.canLearn(points: Long) = !learned && cost != null && cost in 0..points && items.isNotEmpty()

    private fun entryLabel(name: String, research: PylonResearch): Component {
        val plain = text("$name ›", WHITE)
        val price = research.cost
        val label = when {
            research.learned -> text("✔ $name ›", GREEN)
            price != null -> text(name, WHITE).append(text(" · $price оч.", GOLD)).append(text(" ›", WHITE))
            else -> plain
        }
        return if ((DialogTextLayout.naturalWidth(label) ?: 0) <= BUTTON_WIDTH - 10) label else plain
    }

    private fun details(
        player: Player,
        researchId: String,
        backTo: () -> Unit,
        itemId: String? = null,
        fromSearch: Boolean = false,
        requested: Int = 0,
        result: PylonLearnResult? = null,
    ) {
        // A direct item result can itself open the full technology and then any sibling card.
        val screenId = when {
            fromSearch -> "help.pylon.match"
            itemId != null -> "help.pylon.item"
            else -> "help.pylon.research"
        }
        val snapshot = source.snapshot(player)
        val research = snapshot?.researches?.singleOrNull { it.id == researchId }
        val items = research?.items.orEmpty()
        val item = items.firstOrNull { it.id == itemId }
        val pages = pages(items.size)
        val page = requested.coerceIn(0, pages - 1)
        fun refresh(index: Int, notice: PylonLearnResult? = null) =
            details(player, researchId, backTo, itemId, fromSearch, index, notice)
        val reopen = { refresh(page) }
        val token = navigation.visit(player, reopen)
        if (snapshot == null || research == null || items.isEmpty() || (itemId != null && item == null)) {
            val reason = if (snapshot == null) "Не удалось загрузить исследования. Проверьте их на Survival."
                else "Состав технологий изменился. Вернитесь в каталог."
            show(player, PaperDialogScreen(
                id = screenId, title = text("Pylon · Исследования", MINT),
                body = listOf(presentation.panel(text(reason, RED), 360)),
                buttons = listOf(button("refresh", text("Обновить", WHITE)) { reopen() }), exitButton = back(backTo),
            ))
            return
        }
        val cost = research.cost
        val body = buildList {
            val original = item?.originalName ?: research.originalName
            val hover = item?.let { runCatching { source.icon(player, it.id)?.asHoverEvent() }.getOrNull() }
            if (hover != null || original != (item?.name ?: research.name)) {
                val caption = if (hover == null) text(original) else text(original, WHITE)
                    .append(text(" · Наведите для просмотра", MINT)).hoverEvent(hover)
                add(PaperDialogBody(caption, WIDTH))
            }
            item?.about?.takeIf { it.isNotBlank() }?.let {
                add(presentation.panel(text(it), 368, DialogTables.PanelSkin.EVERGREEN))
            }
            add(presentation.compactFacts(buildList {
                if (item != null) add(text("Технология") to text(research.name, MINT))
                add(text("У вас") to text(points(snapshot.points), GOLD))
                when {
                    research.learned -> add(text("Статус") to text("✔ Изучено", GREEN))
                    cost == null || cost < 0 -> add(text("Цена") to text("Недоступна", RED))
                    else -> {
                        add(text("Цена технологии") to text(points(cost), GOLD))
                        if (cost > snapshot.points) add(text("Не хватает") to text(points(cost - snapshot.points), GOLD))
                    }
                }
            }, 388, DialogTables.PanelSkin.NAVY))
            val feedback = when (result) {
                PylonLearnResult.LEARNED -> text("Вы изучили технологию «${research.name}».", GREEN)
                PylonLearnResult.ALREADY_LEARNED -> text("Технология уже изучена. Повторной оплаты нет.", GREEN)
                PylonLearnResult.INSUFFICIENT -> text("Недостаточно очков. Баланс обновлён.", RED)
                PylonLearnResult.CHANGED -> text("Цена или состав изменились. Проверьте новые условия.", RED)
                PylonLearnResult.UNAVAILABLE -> text("Не удалось подтвердить изучение. Проверьте статус технологии.", RED)
                null -> null
            }
            if (feedback != null) add(PaperDialogBody(feedback, WIDTH))
            val summary = when {
                research.learned -> "Открыто · ${items.size} ${itemUnit(items.size)}"
                items.size == 1 -> "Исследование откроет один предмет."
                else -> "Одна оплата откроет всю технологию · ${items.size} ${itemUnit(items.size)}"
            }
            val position = if (item == null && pages > 1) " · Страница ${page + 1} из $pages" else ""
            add(PaperDialogBody(text(summary + position), WIDTH))
        }
        val buttons = buildList {
            if (research.canLearn(snapshot.points) && cost != null) {
                add(button("learn", text("Изучить за ${points(cost)}", GREEN),
                    text("Изучить технологию «${research.name}» целиком")) {
                    if (navigation.isCurrent(player, token)) refresh(page, learn(player, research))
                })
            } else if (!research.learned && cost != null && cost > snapshot.points) {
                add(guideButton(player, reopen))
            }
            if (item == null) {
                items.drop(page * PAGE_SIZE).take(PAGE_SIZE).forEachIndexed { index, target ->
                    add(button("item_$index", text("${target.name} ›", WHITE), text(target.originalName)) {
                        details(player, researchId, reopen, itemId = target.id)
                    })
                }
            } else if (fromSearch && items.size > 1) {
                add(button("research", text("Все предметы технологии ›", MINT)) {
                    details(player, researchId, reopen)
                })
            }
        }
        val screen = PaperDialogScreen(
            id = screenId, title = text(item?.name ?: research.name, MINT), body = body, buttons = buttons,
            columns = if (item == null && buttons.size > 1) 2 else 1, exitButton = back(backTo),
        )
        show(player, if (item == null) paged(screen, page, pages) { refresh(it) } else screen)
    }

    /** Re-check the whole offer, including its unlocks. The provider checks the price again at commit. */
    private fun learn(player: Player, offer: PylonResearch): PylonLearnResult {
        val snapshot = source.snapshot(player) ?: return PylonLearnResult.UNAVAILABLE
        val current = snapshot.researches.singleOrNull { it.id == offer.id } ?: return PylonLearnResult.CHANGED
        if (current.learned) return PylonLearnResult.ALREADY_LEARNED
        val price = offer.cost ?: return PylonLearnResult.UNAVAILABLE
        if (current.cost != price || current.items.map { it.id }.toSet() != offer.items.map { it.id }.toSet()) {
            return PylonLearnResult.CHANGED
        }
        if (!current.canLearn(snapshot.points)) return PylonLearnResult.INSUFFICIENT
        return source.learn(player, offer.id, price)
    }

    private fun guideButton(player: Player, backTo: () -> Unit) =
        button("guide", text("Как получить очки ›", MINT)) { guide(player, backTo) }

    private fun guide(player: Player, backTo: () -> Unit) {
        navigation.visit(player) { guide(player, backTo) }
        val snapshot = source.snapshot(player)
        val caption = if (snapshot == null) "Исследования доступны на Survival." else "У вас ${points(snapshot.points)}."
        show(player, PaperDialogScreen(
            id = "help.pylon.guide", title = text("Pylon · Как получить очки", MINT),
            body = listOf(PaperDialogBody(text(caption))) + instructions(),
            buttons = emptyList(), exitButton = back(backTo),
        ))
    }

    private fun instructions() = listOf(
        presentation.panel(text("Сделайте лупу на верстаке", MINT)
            .append(text("\nВ центр положите ")).append(text("стеклянную панель", GOLD))
            .append(text(", а вокруг неё крестом — ")).append(text("4 медных слитка", GOLD)).append(text(".")),
            360, DialogTables.PanelSkin.EVERGREEN),
        presentation.panel(text("Возьмите лупу и удерживайте ").append(text("ПКМ 3 секунды", MINT))
            .append(text(", наведя её на обычный блок или выброшенный предмет.\n\n"))
            .append(text("Исследуемый блок или предмет расходуется. ", RED))
            .append(text("Исследуйте разные типы блоков и предметов, чтобы получать очки.")), 360),
    )

    private fun itemUnit(count: Int) = when {
        count % 100 in 11..14 -> "предметов"
        count % 10 == 1 -> "предмет"
        count % 10 in 2..4 -> "предмета"
        else -> "предметов"
    }

    private fun points(count: Long): String {
        val unit = when {
            count % 100 in 11L..14L -> "очков"
            count % 10 == 1L -> "очко"
            count % 10 in 2L..4L -> "очка"
            else -> "очков"
        }
        return "$count $unit"
    }

    private fun pages(size: Int) = ((size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)

    private fun paged(screen: PaperDialogScreen, page: Int, pages: Int, open: (Int) -> Unit): PaperDialogScreen {
        val previous = if (page > 0) button("previous", text("Предыдущая страница")) { open(page - 1) } else null
        val next = if (page + 1 < pages) button("next", text("Следующая страница")) { open(page + 1) } else null
        return PaperDialogNavigation.bottom(screen,
            previous?.let { PaperDialogNavigation.previous(it, it.label) },
            next?.let { PaperDialogNavigation.next(it, it.label) })
    }

    private fun back(returnTo: (() -> Unit)?) = returnTo?.let { action ->
        PaperDialogButton(PaperDialogActionId.of("back"), text("‹ Назад", WHITE), width = 200, onClick = { action() })
    }

    private fun button(id: String, label: Component, tooltip: Component = Component.empty(),
                       action: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, tooltip, width = BUTTON_WIDTH, onClick = action)

    private fun text(value: String, color: Int = PROSE): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private companion object {
        val SEARCH = PaperDialogInputId.of("pylon_search")
        const val MAX_QUERY = 64
        const val PAGE_SIZE = 8
        const val BUTTON_WIDTH = 250
        const val WIDTH = 502
        const val WHITE = 0xffffff
        const val PROSE = 0xe8dfd2
        const val MINT = 0x85dfc4
        const val GOLD = 0xf4d87a
        const val GREEN = 0x9bd48d
        const val RED = 0xff6b61
    }
}

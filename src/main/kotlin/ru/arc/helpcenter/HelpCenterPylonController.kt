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

/** A Spawn catalogue can arrive before Survival has published this player's progress. */
internal val PylonSnapshot.needsProfile: Boolean get() = remote && !initialized

/** The catalogue and cards are rebuilt on every visit. Only the explicit priced action calls learn. */
internal class HelpCenterPylonController(
    settings: HelpCenterSettings,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val source: PylonResearchSource,
) {
    private val presentation = HelpCenterPresentation(settings)

    fun open(player: Player, returnTo: (() -> Unit)? = null) {
        catalog(player, returnTo, PylonFilter.ALL, "", 0)
    }

    private fun catalog(
        player: Player, returnTo: (() -> Unit)?, requestedFilter: PylonFilter, query: String, requested: Int,
        fromChest: Boolean = false,
    ) {
        if (navigation.closed) return
        // A trip through an inventory closed the entire native history. In that case the
        // origin is a visible action, not the native footer (whose callback is history-owned).
        val origin = if (fromChest && returnTo != null) {
            button("origin", text("‹ К предыдущему меню", WHITE)) { if (!navigation.closed) returnTo() }
                .copy(closeDialogBeforeAction = true)
        } else null
        val exit = if (fromChest) null else back(returnTo)
        val snapshot = source.snapshot(player)
        if (snapshot == null || snapshot.researches.isEmpty()) {
            val reopen = { catalog(player, returnTo, requestedFilter, query, requested, fromChest) }
            navigation.visit(player, reopen)
            val reason = source.unavailableReason(player)
            show(player, PaperDialogScreen(
                id = "help.pylon", title = text(if (reason == null) "Pylon · Первые исследования" else "Pylon · Исследования", MINT),
                body = if (reason != null) listOf(presentation.panel(text(reason), WIDTH))
                    else listOf(PaperDialogBody(text("Исследования доступны на Survival."))) + instructions(),
                buttons = listOfNotNull(reason?.let { retry(reopen) }, origin), exitButton = exit,
            ))
            return
        }
        val filter = if (snapshot.needsProfile) PylonFilter.ALL else requestedFilter
        val hits = searchPylon(snapshot, filter, query)
        val pages = pages(hits.size)
        val page = requested.coerceIn(0, pages - 1)
        fun browse(index: Int) = catalog(player, returnTo, filter, query, index, fromChest)
        val reopen = { browse(page) }
        navigation.visit(player, reopen)
        val body = buildList {
            if (snapshot.needsProfile) {
                add(presentation.panel(text(FIRST_VISIT), WIDTH))
                if (pages > 1) add(PaperDialogBody(text("Страница ${page + 1} из $pages"), WIDTH))
            } else {
                add(presentation.highlights(listOf(
                    text(if (snapshot.remote) "Общие очки" else "Очки исследований") to text(snapshot.points.toString(), GOLD),
                    text("Изучено") to text("${snapshot.researches.count { it.learned }} из ${snapshot.researches.size}", MINT),
                    text("Страница") to text("${page + 1} из $pages", WHITE),
                ), WIDTH, 3))
            }
            if (hits.isEmpty()) add(PaperDialogBody(text(when {
                filter == PylonFilter.ALL -> "Совпадений нет. Измените запрос."
                query.isNotBlank() -> "Совпадений нет. Измените запрос или снимите фильтр."
                filter == PylonFilter.LEARNED -> "Вы пока не изучили ни одной технологии."
                else -> "Сейчас нет новых технологий, на которые хватает очков."
            }), WIDTH))
        }
        val buttons = buildList {
            add(button("search", text("Найти", WHITE)) { context ->
                catalog(player, returnTo, filter, context.query(), 0, fromChest)
            })
            add(guideButton(player, reopen, shared = snapshot.remote && !snapshot.needsProfile))
            fun toggle(id: String, label: String, target: PylonFilter, tip: String) {
                val selected = filter == target
                add(button(id, if (selected) text("✔ $label", GREEN) else text("○ $label", WHITE),
                    text(if (selected) "Снять фильтр" else tip)) { context ->
                    catalog(player, returnTo, if (selected) PylonFilter.ALL else target, context.query(), 0, fromChest)
                })
            }
            if (!snapshot.needsProfile) {
                toggle("available", "Доступные", PylonFilter.AVAILABLE, "Новые технологии, на которые хватает очков")
                toggle("learned", "Изученные", PylonFilter.LEARNED, "Уже открытые технологии")
            }
            hits.drop(page * PAGE_SIZE).take(PAGE_SIZE).forEachIndexed { index, hit ->
                val research = hit.research
                val item = hit.item
                val name = item?.name ?: research.name
                val original = item?.originalName ?: research.originalName
                val learned = !snapshot.needsProfile && research.learned
                val status = when {
                    learned -> "Изучено"
                    research.cost == null -> "Цена недоступна"
                    else -> pylonPoints(research.cost)
                }
                val purpose = if (item == null) "Технология" else "Предмет · ${research.name}"
                val tooltip = text("\n$name" + (if (original != name) "\n$original" else "") + "\n\n$purpose · $status\n")
                add(button("result_$index", entryLabel(name, research.cost, learned), tooltip) {
                    details(player, research.id, reopen, itemId = item?.id, fromSearch = item != null)
                })
            }
            add(button("chest", text("Открыть в сундуке ›", MINT),
                text("Те же исследования и очки в меню с предметами")) { context ->
                val entered = context.query()
                val chest = PylonChestMenu(
                    player, source, navigation,
                    dialog = { state -> catalog(player, returnTo, state.filter, state.query, state.offset / PAGE_SIZE, fromChest = true) },
                    guide = { resume -> guide(player, resume, fromChest = true) },
                    search = { state, resume -> chestSearch(player, state, resume) },
                    inspect = { research, item, resume ->
                        details(player, research.id, resume, itemId = item.id, fromChest = true)
                    },
                    study = { offer, remote ->
                        val result = learn(player, offer)
                        // Only the local Rebar instance announces successful research.
                        if (remote || result != PylonLearnResult.LEARNED) {
                            feedback(result, offer)?.let { player.sendMessage(it) }
                        }
                    },
                )
                chest.catalog(PylonBrowse(filter, entered, if (entered == query) page * PAGE_SIZE else 0))
            }.copy(closeDialogBeforeAction = true))
            if (origin != null) add(origin)
        }
        val screen = PaperDialogScreen(
            id = "help.pylon", title = text("Pylon · Исследования", MINT),
            body = body, columns = 2, buttons = buttons, exitButton = exit,
            inputs = listOf(PaperDialogTextInput(SEARCH, text("Предмет или технология на русском или английском"),
                initial = query, width = 368, maxLength = MAX_QUERY)),
        )
        show(player, paged(screen, page, pages, ::browse))
    }

    private fun PaperDialogClickContext.query() = text(SEARCH).orEmpty().trim().take(MAX_QUERY)
    private fun entryLabel(name: String, price: Long?, learned: Boolean): Component {
        val plain = text("$name ›", WHITE)
        val label = when {
            learned -> text("✔ $name ›", GREEN)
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
        fromChest: Boolean = false,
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
            details(player, researchId, backTo, itemId, fromSearch, index, notice, fromChest)
        val reopen = { refresh(page) }
        val token = navigation.visit(player, reopen)
        if (snapshot == null || research == null || items.isEmpty() || (itemId != null && item == null)) {
            val unavailable = if (snapshot == null) source.unavailableReason(player) else null
            val reason = unavailable ?: if (snapshot == null) "Не удалось загрузить исследования. Проверьте их на Survival."
                else "Состав технологий изменился. Вернитесь в каталог."
            show(player, PaperDialogScreen(
                id = screenId, title = text("Pylon · Исследования", MINT),
                body = listOf(presentation.panel(text(reason, RED), if (unavailable == null) 360 else WIDTH)),
                buttons = buildList {
                    if (unavailable != null) add(retry(reopen))
                    else if (!fromChest) add(button("refresh", text("Обновить", WHITE)) { reopen() })
                    if (fromChest) add(returnToChest(backTo))
                },
                exitButton = if (fromChest) null else back(backTo),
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
                if (!snapshot.needsProfile) {
                    add(text(if (snapshot.remote) "Общий баланс" else "У вас") to text(pylonPoints(snapshot.points), GOLD))
                }
                when {
                    !snapshot.needsProfile && research.learned -> add(text("Статус") to text("✔ Изучено", GREEN))
                    cost == null || cost < 0 -> add(text("Цена") to text("Недоступна", RED))
                    else -> {
                        add(text("Цена технологии") to text(pylonPoints(cost), GOLD))
                        if (!snapshot.needsProfile && cost > snapshot.points) add(text("Нужно ещё") to text(pylonPoints(cost - snapshot.points), GOLD))
                    }
                }
            }, 388, DialogTables.PanelSkin.NAVY))
            if (!snapshot.needsProfile) feedback(result, research)?.let { add(PaperDialogBody(it, WIDTH)) }
            val summary = when {
                snapshot.needsProfile -> "В технологии · ${items.size} ${pylonItemUnit(items.size)}"
                research.learned -> "Открыто · ${items.size} ${pylonItemUnit(items.size)}"
                items.size == 1 -> "Исследование откроет один предмет."
                else -> "Одна оплата откроет всю технологию · ${items.size} ${pylonItemUnit(items.size)}"
            }
            val position = if (item == null && pages > 1) " · Страница ${page + 1} из $pages" else ""
            val caption = text(summary + position)
            add(PaperDialogBody(when {
                snapshot.needsProfile -> caption.append(text("\n$FIRST_VISIT", MINT))
                snapshot.remote -> caption.append(text("\n$SURVIVAL_TOOLS", MINT))
                else -> caption
            }, WIDTH))
        }
        val buttons = buildList {
            if (fromChest) {
                add(returnToChest(backTo))
            } else if (!snapshot.needsProfile && research.canLearn(snapshot.points) && cost != null) {
                add(button("learn", text("Изучить за ${pylonPoints(cost)}", GREEN),
                    text("Изучить технологию «${research.name}» целиком")) {
                    if (navigation.isCurrent(player, token)) refresh(page, learn(player, research))
                })
            } else if (!snapshot.needsProfile && !research.learned && cost != null && cost > snapshot.points) {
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
            columns = if (item == null && buttons.size > 1) 2 else 1,
            exitButton = if (fromChest) null else back(backTo),
        )
        show(player, if (item == null) paged(screen, page, pages) { refresh(it) } else screen)
    }

    /** Re-check the whole offer, including its unlocks. The provider checks the price again at commit. */
    private fun learn(player: Player, offer: PylonResearch): PylonLearnResult {
        val snapshot = source.snapshot(player) ?: return PylonLearnResult.UNAVAILABLE
        if (snapshot.needsProfile) return PylonLearnResult.UNAVAILABLE
        val current = snapshot.researches.singleOrNull { it.id == offer.id } ?: return PylonLearnResult.CHANGED
        if (current.learned) return PylonLearnResult.ALREADY_LEARNED
        val price = offer.cost ?: return PylonLearnResult.UNAVAILABLE
        if (current.cost != price || current.items.map { it.id }.toSet() != offer.items.map { it.id }.toSet()) {
            return PylonLearnResult.CHANGED
        }
        if (!current.canLearn(snapshot.points)) return PylonLearnResult.INSUFFICIENT
        return source.learn(player, offer.id, price)
    }

    private fun feedback(result: PylonLearnResult?, research: PylonResearch) = when (result) {
        PylonLearnResult.LEARNED -> text("Вы изучили технологию «${research.name}».", GREEN)
        PylonLearnResult.ALREADY_LEARNED -> text("Технология уже изучена. Повторной оплаты нет.", GREEN)
        PylonLearnResult.INSUFFICIENT -> text("Недостаточно очков. Баланс обновлён.", RED)
        PylonLearnResult.CHANGED -> text("Цена или состав изменились. Проверьте новые условия.", RED)
        PylonLearnResult.UNAVAILABLE -> text("Не удалось подтвердить изучение. Проверьте статус технологии.", RED)
        null -> null
    }

    private fun chestSearch(player: Player, state: PylonBrowse, resume: (PylonBrowse) -> Unit) {
        navigation.visit(player) { chestSearch(player, state, resume) }
        show(player, PaperDialogScreen(
            id = "help.pylon.search", title = text("Pylon · Поиск", MINT),
            body = listOf(PaperDialogBody(text("Введите название предмета или технологии на русском или английском."), 368)),
            inputs = listOf(PaperDialogTextInput(SEARCH, text("Название"), initial = state.query, width = 368, maxLength = MAX_QUERY)),
            columns = 1, buttons = listOf(
                button("search", text("Найти", MINT)) { context ->
                    val entered = context.query()
                    resume(if (entered == state.query) state else state.copy(query = entered, offset = 0))
                }.copy(closeDialogBeforeAction = true),
                returnToChest { resume(state) },
            ),
        ))
    }

    // The native footer follows dialog history. A chest needs its own explicit handoff.
    private fun returnToChest(resume: () -> Unit) =
        button("chest", text("‹ Вернуться в сундук", WHITE)) { resume() }.copy(closeDialogBeforeAction = true)

    private fun retry(reopen: () -> Unit) = button("refresh", text("Повторить", WHITE)) { reopen() }

    private fun guideButton(player: Player, backTo: () -> Unit, shared: Boolean = false) =
        button("guide", text(if (shared) "Лупа и рецепты /rb на Survival ›" else "Как получить очки ›", MINT)) {
            guide(player, backTo)
        }

    private fun guide(player: Player, backTo: () -> Unit, fromChest: Boolean = false) {
        val reopen = { guide(player, backTo, fromChest) }
        navigation.visit(player, reopen)
        val snapshot = source.snapshot(player)
        val reason = if (snapshot == null) source.unavailableReason(player) else null
        val caption = when {
            snapshot == null -> reason ?: "Исследования доступны на Survival."
            snapshot.needsProfile -> "Сначала зайдите на Survival. Там доступны лупа и справочник рецептов /rb."
            snapshot.remote -> "У вас ${pylonPoints(snapshot.points)}. $SURVIVAL_TOOLS"
            else -> "У вас ${pylonPoints(snapshot.points)}."
        }
        show(player, PaperDialogScreen(
            id = "help.pylon.guide", title = text("Pylon · Как получить очки", MINT),
            body = listOf(PaperDialogBody(text(caption), WIDTH)) + instructions(),
            buttons = buildList {
                if (reason != null) add(retry(reopen))
                if (fromChest) add(returnToChest(backTo))
            },
            exitButton = if (fromChest) null else back(backTo),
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
        const val FIRST_VISIT = "Чтобы видеть очки и изучать технологии, один раз зайдите на Survival."
        const val SURVIVAL_TOOLS = "Лупа и справочник рецептов /rb доступны только на Survival."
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

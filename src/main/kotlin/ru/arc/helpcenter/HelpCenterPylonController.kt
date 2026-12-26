package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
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
    private val presentation = HelpCenterPresentation("")
    private val configured = settings.decorationFont == "arc:dialog_ui"
    private fun illustrated(player: Player) = player.pylonArtwork(configured)
    private val recipes = PylonRecipeScreens(navigation, show, source, ::illustrated)
    private val atlas = PylonAtlas(recipes)

    fun open(player: Player, returnTo: (() -> Unit)? = null) {
        catalog(player, returnTo, PylonFilter.ALL, "", 0)
    }

    private fun catalog(
        player: Player, returnTo: (() -> Unit)?, requestedFilter: PylonFilter, query: String, offset: Int,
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
            val reopen = { catalog(player, returnTo, requestedFilter, query, offset, fromChest) }
            navigation.visit(player, reopen)
            val reason = source.unavailableReason(player)
            if (illustrated(player)) {
                val ui = atlas.ui
                val actions = buildList {
                    if (reason != null) add(ui.action("refresh", "Повторить", icon = "book") { reopen() })
                    if (fromChest && returnTo != null) add(ui.action("origin", "К предыдущему меню",
                        PylonArt.WOOD, "book", close = true) { returnTo() })
                }
                val back = returnTo.takeUnless { fromChest }
                show(player, if (reason != null) ui.message("help.pylon", text(reason), back, actions)
                    else ui.decorate(PaperDialogScreen(id = "help.pylon", title = text("Как начать"),
                        body = listOf(PylonArt.guide("Исследования доступны на Survival")), buttons = actions), back))
                return
            }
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
        val packed = illustrated(player)
        val size = catalogSize(packed, fromChest && returnTo != null)
        val basics = PylonRecipeBook.bundled.matchingArticles(filter, query)
        val pages = pages(hits.size + basics.size, size)
        // A pack change can alter the page size between two clicks. Keep the first item.
        val page = (offset / size).coerceIn(0, pages - 1)
        fun browse(index: Int) = catalog(player, returnTo, filter, query, index * size, fromChest)
        val reopen = { browse(page) }
        navigation.visit(player, reopen)
        val visible = hits.drop(page * size).take(size)
        val extra = basics.drop((page * size - hits.size).coerceAtLeast(0)).take(size - visible.size)
        val basicRows = recipes.basicRows(player, extra, reopen, paired = packed)
        if (packed) {
            val state = PylonBrowse(filter, query, page * size)
            fun openChest(hit: PylonHit?) {
                val chest = chest(player, returnTo)
                if (hit == null) chest.catalog(state)
                else chest.research(state.copy(offset = hits.indexOf(hit)), hit.research.id, hit.item?.id)
            }
            show(player, atlas.catalog(snapshot, state, visible, basicRows, page, pages,
                if (fromChest) null else returnTo, returnTo.takeIf { fromChest }, ::browse,
                search = { find(player, state, returnTo, reopen, fromChest) },
                guide = { guide(player, reopen) },
                reset = { catalog(player, returnTo, PylonFilter.ALL, "", 0, fromChest) },
                chest = ::openChest,
            ) { hit ->
                details(player, hit.research.id, reopen, itemId = hit.item?.id, fromSearch = hit.item != null,
                    group = { openChest(hit) })
            })
            return
        }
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
            if (hits.isEmpty() && basics.isEmpty()) add(PaperDialogBody(text(when {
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
            visible.forEachIndexed { index, hit ->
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
            addAll(basicRows)
            add(button("basics", text("Базовые предметы ›", MINT)) { recipes.basics(player, it.query(), reopen) })
            add(button("chest", text("Открыть в сундуке ›", MINT),
                text("Те же исследования и очки в меню с предметами")) { context ->
                val entered = context.query()
                chest(player, returnTo).catalog(PylonBrowse(filter, entered, if (entered == query) page * PAGE_SIZE else 0))
            }.copy(closeDialogBeforeAction = true))
            if (origin != null) add(origin)
        }
        val screen = PaperDialogScreen(
            id = "help.pylon", title = text("Pylon · Исследования", MINT),
            body = body, columns = 2, buttons = buttons, exitButton = exit,
            inputs = listOf(PaperDialogTextInput(SEARCH, text("Предмет или технология на русском или английском"),
                initial = query, width = WIDTH, maxLength = MAX_QUERY)),
        )
        show(player, paged(screen, page, pages, ::browse))
    }

    private fun catalogSize(packed: Boolean, origin: Boolean) = when {
        !packed -> PAGE_SIZE
        origin -> PylonAtlas.SIZE - 1
        else -> PylonAtlas.SIZE
    }

    private fun chest(player: Player, returnTo: (() -> Unit)?) = PylonChestMenu(
        player, source, navigation,
        dialog = { state ->
            catalog(player, returnTo, state.filter, state.query, state.offset, fromChest = true)
        },
        guide = { resume -> guide(player, resume, fromChest = true) },
        search = { state, resume -> chestSearch(player, state, resume) },
        inspect = { research, item, resume ->
            details(player, research.id, resume, itemId = item.id, fromChest = true)
        },
        inspectBasic = { item, resume -> recipes.basicItem(player, item, resume, fromChest = true) },
        study = { offer, remote ->
            val result = learn(player, offer)
            // Only the local Rebar instance announces successful research.
            if (remote || result != PylonLearnResult.LEARNED) {
                feedback(result, offer)?.let { player.sendMessage(it) }
            }
        },
    )

    private fun find(player: Player, state: PylonBrowse, returnTo: (() -> Unit)?, backTo: () -> Unit, fromChest: Boolean) {
        if (navigation.closed) return
        val snapshot = source.snapshot(player)
        if (snapshot == null || !illustrated(player)) return backTo()
        val reopen = { find(player, state, returnTo, backTo, fromChest) }
        navigation.visit(player, reopen)
        val ui = atlas.ui
        val filter = if (snapshot.needsProfile) PylonFilter.ALL else state.filter
        fun apply(query: String, requested: PylonFilter) = catalog(player, returnTo, requested, query, 0, fromChest)
        val buttons = buildList {
            add(ui.action("search", "Найти", PylonArt.GREEN, "loupe") { apply(it.query(), filter) })
            fun toggle(id: String, label: String, target: PylonFilter, hint: String) {
                val active = filter == target
                add(ui.action(id, if (active) "Снять фильтр · $label" else label,
                    if (active) PylonArt.GOLD else PylonArt.BLUE, "funnel", text(hint)) {
                    apply(it.query(), if (active) PylonFilter.ALL else target)
                })
            }
            if (!snapshot.needsProfile) {
                toggle("available", "Доступные", PylonFilter.AVAILABLE, "Новые технологии, на которые хватает очков")
                toggle("learned", "Изученные", PylonFilter.LEARNED, "Уже открытые технологии")
            }
            add(ui.action("basics", "Базовые предметы", PylonArt.BLUE, "hammer",
                text("Инструменты и материалы без исследований")) { recipes.basics(player, it.query(), reopen) })
            if (state.query.isNotBlank() || filter != PylonFilter.ALL) {
                add(ui.action("clear", "Сбросить поиск и фильтр", PylonArt.WOOD, "book") { apply("", PylonFilter.ALL) })
            }
            add(ui.action("chest", "Открыть в сундуке", PylonArt.WOOD, "chest", close = true) {
                val query = it.query()
                chest(player, returnTo).catalog(PylonBrowse(filter, query, if (query == state.query) state.offset else 0))
            })
        }
        show(player, ui.decorate(PaperDialogScreen(id = "help.pylon.find", title = text("Поиск Pylon"),
            buttons = buttons, inputs = listOf(searchBox(state.query))), backTo))
    }

    private fun searchBox(query: String) = PaperDialogTextInput(SEARCH, text("Название на русском или английском"),
        initial = query, width = 250, maxLength = MAX_QUERY)

    private fun PaperDialogClickContext.query() = text(SEARCH).orEmpty().trim().take(MAX_QUERY)
    private fun entryLabel(name: String, price: Long?, learned: Boolean): Component {
        val plain = text("$name ›", WHITE)
        val label = when {
            learned -> text("✔ $name ›", GREEN)
            price != null -> text(name, WHITE).append(text(" · $price оч.", GOLD)).append(text(" ›", WHITE))
            else -> plain
        }
        return if ((DialogTextLayout.naturalWidth(label) ?: 0) <= (WIDTH - 2) / 2 - 8) label else plain
    }

    private fun details(
        player: Player,
        researchId: String,
        backTo: () -> Unit,
        itemId: String? = null,
        fromSearch: Boolean = false,
        offset: Int = 0,
        result: PylonLearnResult? = null,
        fromChest: Boolean = false,
        group: (() -> Unit)? = null,
    ) {
        if (navigation.closed) return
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
        val packed = illustrated(player)
        val size = if (packed) PylonAtlas.SIZE else PAGE_SIZE
        val pages = pages(items.size, size)
        val page = (offset / size).coerceIn(0, pages - 1)
        fun refresh(index: Int, notice: PylonLearnResult? = null) =
            details(player, researchId, backTo, itemId, fromSearch, index * size, notice, fromChest, group)
        val reopen = { refresh(page) }
        val token = navigation.visit(player, reopen)
        if (snapshot == null || research == null || items.isEmpty() || (itemId != null && item == null)) {
            val unavailable = if (snapshot == null) source.unavailableReason(player) else null
            val reason = unavailable ?: if (snapshot == null) "Не удалось загрузить исследования. Проверьте их на Survival."
                else "Состав технологий изменился. Вернитесь в каталог."
            if (packed) {
                val ui = atlas.ui
                val actions = buildList {
                    if (unavailable != null || !fromChest) add(ui.action("refresh", "Обновить", icon = "book") { reopen() })
                    if (fromChest) add(ui.action("chest", "Вернуться в сундук", PylonArt.WOOD, "chest", close = true) { backTo() })
                }
                show(player, ui.message(screenId, text(reason, RED), backTo.takeUnless { fromChest }, actions))
                return
            }
            show(player, PaperDialogScreen(
                id = screenId, title = text("Pylon · Исследования", MINT),
                body = listOf(presentation.panel(text(reason, RED), WIDTH)),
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
        val canPay = !snapshot.needsProfile && research.canLearn(snapshot.points) && cost != null
        val study = {
            if (navigation.isCurrent(player, token)) refresh(page, learn(player, research))
        }
        val hover = item?.let { runCatching { source.icon(player, it.id)?.asHoverEvent() }.getOrNull() }
        val notice = if (snapshot.needsProfile) null else feedback(result, research)
        if (packed) {
            val ui = atlas.ui
            if (notice != null && (result != PylonLearnResult.LEARNED || !research.learned)) {
                show(player, ui.message(screenId, notice, backTo,
                    listOf(ui.action("refresh", "Проверить технологию", icon = "book") { reopen() })))
                return
            }
            val guideLabel = when {
                snapshot.needsProfile -> if (item == null) "Как начать" else "Как начать на Survival"
                !research.learned && cost != null && cost > snapshot.points -> {
                    val left = pylonPoints(cost - snapshot.points)
                    if (item == null) "Ещё $left" else "Нужно ещё $left"
                }
                item == null -> "Лупа и очки"
                else -> "Как получить очки"
            }
            val primary = when {
                fromChest -> ui.action("chest", "Вернуться в сундук", PylonArt.WOOD, "chest", close = true) { backTo() }
                fromSearch -> ui.action("research", "Технология · ${research.name}", PylonArt.GREEN, "book",
                    text("Все предметы технологии «${research.name}»")) {
                    details(player, researchId, reopen, group = group)
                }
                canPay -> ui.action("learn",
                    if (item == null) {
                        val label = "Изучить ${pylonPoints(cost)}"
                        if (PylonArt.width(label) <= 82) label else "Изучить $cost оч."
                    } else "Изучить технологию · ${pylonPoints(cost)}",
                    PylonArt.GREEN, "points",
                    text("Открыть всю технологию «${research.name}»\n${items.size} ${pylonItemUnit(items.size)} за одну оплату"),
                    half = item == null) { study() }
                item == null || snapshot.needsProfile || !research.learned -> ui.action("guide",
                    guideLabel,
                    PylonArt.BOOK, if (item == null) "loupe" else null,
                    tip = text("Как получить очки исследований"), half = item == null) { guide(player, reopen) }
                else -> null
            }
            if (item != null) {
                show(player, atlas.item(player, screenId, item, research, snapshot, hover, backTo.takeUnless { fromChest },
                    reopen, primary))
            } else {
                val openGroup = group ?: {
                    chest(player, null).research(PylonBrowse(PylonFilter.ALL, "", snapshot.researches.indexOf(research)), researchId, null)
                }
                show(player, atlas.research(player, research, snapshot, page, pages, backTo, reopen,
                    requireNotNull(primary), openGroup, inspect = { target ->
                        details(player, researchId, reopen, itemId = target.id, group = group)
                    }, turn = { refresh(it) }))
            }
            return
        }
        val body = buildList {
            val original = item?.originalName ?: research.originalName
            if (hover != null || original != (item?.name ?: research.name)) {
                val caption = if (hover == null) text(original) else text(original, WHITE)
                    .append(text(" · Наведите для просмотра", MINT)).hoverEvent(hover)
                add(PaperDialogBody(caption, WIDTH))
            }
            item?.about?.takeIf { it.isNotBlank() }?.let {
                add(presentation.panel(text(it), WIDTH, DialogTables.PanelSkin.EVERGREEN))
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
            }, WIDTH, DialogTables.PanelSkin.NAVY))
            notice?.let { add(PaperDialogBody(it, WIDTH)) }
            if (item != null && !recipes.hasRecipe(item)) add(PaperDialogBody(text("В этой версии нет рецепта."), WIDTH))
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
            } else if (canPay) {
                add(button("learn", text("Изучить за ${pylonPoints(cost)}", GREEN),
                    text("Изучить технологию «${research.name}» целиком")) {
                    study()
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
            if (item != null) addAll(with(recipes) { PylonPage(false).tools(player, item, reopen) })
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
        if (illustrated(player)) {
            val ui = atlas.ui
            show(player, ui.decorate(PaperDialogScreen(id = "help.pylon.search", title = text("Поиск Pylon"), buttons = listOf(
                ui.action("search", "Найти", PylonArt.GREEN, "loupe", close = true) {
                    val entered = it.query()
                    resume(if (entered == state.query) state else state.copy(query = entered, offset = 0))
                },
                ui.action("chest", "Вернуться в сундук", PylonArt.WOOD, "chest", close = true) { resume(state) },
            ), inputs = listOf(searchBox(state.query))), null))
            return
        }
        show(player, PaperDialogScreen(
            id = "help.pylon.search", title = text("Pylon · Поиск", MINT),
            body = listOf(PaperDialogBody(text("Введите название предмета или технологии на русском или английском."), WIDTH)),
            inputs = listOf(PaperDialogTextInput(SEARCH, text("Название"), initial = state.query, width = WIDTH, maxLength = MAX_QUERY)),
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
        button("guide", text(if (shared) "Лупа и /rb на Survival ›" else "Как получить очки ›", MINT)) {
            guide(player, backTo)
        }

    private fun guide(player: Player, backTo: () -> Unit, fromChest: Boolean = false) {
        val reopen = { guide(player, backTo, fromChest) }
        navigation.visit(player, reopen)
        val snapshot = source.snapshot(player)
        val reason = if (snapshot == null) source.unavailableReason(player) else null
        if (snapshot == null && illustrated(player)) {
            val ui = atlas.ui
            val actions = buildList {
                if (reason != null) add(ui.action("refresh", "Повторить", icon = "book") { reopen() })
                if (fromChest) add(ui.action("chest", "Вернуться в сундук", PylonArt.WOOD, "chest", close = true) { backTo() })
            }
            show(player, ui.message("help.pylon.guide", text(reason ?: "Исследования доступны на Survival."),
                backTo.takeUnless { fromChest }, actions))
            return
        }
        if (snapshot != null && illustrated(player)) {
            val ui = atlas.ui
            val caption = when {
                snapshot.needsProfile -> "Сначала зайдите на Survival"
                snapshot.remote -> "Лупа и /rb доступны на Survival"
                else -> "Выберите технологию и жмите «Изучить»"
            }
            val buttons = buildList {
                add(ui.action("recipe", "Как сделать лупу", PylonArt.BLUE, "blueprint") { recipes.loupe(player, reopen) })
                add(ui.action("basics", "Базовые предметы", PylonArt.WOOD, "hammer") { recipes.basics(player, "", reopen) })
                if (fromChest) add(ui.action("chest", "Вернуться в сундук", PylonArt.WOOD, "chest", close = true) { backTo() })
                else add(ui.action("fluids", "Жидкости", PylonArt.GREEN, "water") { recipes.basics(player, "", reopen, fluids = true) })
            }
            show(player, ui.decorate(PaperDialogScreen(id = "help.pylon.guide", title = text("Как получить очки"),
                body = listOf(PylonArt.guide(caption)), buttons = buttons), backTo.takeUnless { fromChest }))
            return
        }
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
                if (snapshot != null) {
                    add(button("recipe", text("Как сделать лупу ›", MINT)) { recipes.loupe(player, reopen) })
                    add(button("fluids", text("Жидкости ›", MINT)) { recipes.basics(player, "", reopen, fluids = true) })
                }
                if (fromChest) add(returnToChest(backTo))
            },
            exitButton = if (fromChest) null else back(backTo),
        ))
    }

    private fun instructions() = listOf(
        presentation.panel(text("Сделайте лупу на верстаке", MINT)
            .append(text("\nВ центр положите ")).append(text("стеклянную панель", GOLD))
            .append(text(", а вокруг неё крестом — ")).append(text("4 медных слитка", GOLD)).append(text(".")),
            WIDTH, DialogTables.PanelSkin.EVERGREEN),
        presentation.panel(text("Возьмите лупу и удерживайте ").append(text("ПКМ 3 секунды", MINT))
            .append(text(", наведя её на обычный блок или выброшенный предмет в пределах 5 блоков.\n"))
            .append(text("Попробуйте камень, песок или палку на земле. Не уводите прицел.\n\n"))
            .append(text("Исследуемый блок или предмет расходуется. ", RED))
            .append(text("Изучайте разные типы материалов. Выберите технологию и нажмите «Изучить».")), WIDTH),
    )

    private fun pages(size: Int, limit: Int) = ((size + limit - 1) / limit).coerceAtLeast(1)

    private fun paged(screen: PaperDialogScreen, page: Int, pages: Int, open: (Int) -> Unit): PaperDialogScreen {
        val previous = if (page > 0) button("previous", text("Предыдущая страница")) { open(page - 1) } else null
        val next = if (page + 1 < pages) button("next", text("Следующая страница")) { open(page + 1) } else null
        val pageWithControls = PaperDialogNavigation.bottom(screen,
            previous?.let { PaperDialogNavigation.previous(it, it.label) },
            next?.let { PaperDialogNavigation.next(it, it.label) })
        if (screen.columns == 1) return pageWithControls
        val column = (WIDTH - 2) / 2
        return pageWithControls.copy(buttons = pageWithControls.buttons.map { button ->
            if ((DialogTextLayout.naturalWidth(button.label) ?: Int.MAX_VALUE) <= column - 8) button.copy(width = column)
            else {
                val label = PlainTextComponentSerializer.plainText().serialize(button.label)
                button.copy(width = column, label = text(PylonArt.fit(label, column - 8), WHITE),
                    tooltip = if (button.tooltip == Component.empty()) button.label else button.tooltip)
            }
        })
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
        const val WIDTH = 294
        const val WHITE = 0xffffff
        const val PROSE = 0xe8dfd2
        const val MINT = 0x85dfc4
        const val GOLD = 0xf4d87a
        const val GREEN = 0x9bd48d
        const val RED = 0xff6b61
    }
}

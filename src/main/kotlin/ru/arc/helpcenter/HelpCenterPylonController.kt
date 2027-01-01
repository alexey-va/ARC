package ru.arc.helpcenter

import org.bukkit.entity.Player
import ru.arc.helpcenter.PylonArt.CORAL
import ru.arc.helpcenter.PylonArt.CYAN
import ru.arc.helpcenter.PylonArt.MINT
import ru.arc.helpcenter.PylonArt.text
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import ru.arc.ui.AtlasControls
import ru.arc.ui.ControlIcons

/** A Spawn catalogue can arrive before Survival has published this player's progress. */
internal val PylonSnapshot.needsProfile: Boolean get() = remote && !initialized

/** Re-read Rebar on every visit. Only the explicit, priced button calls learn. */
internal class HelpCenterPylonController(
    settings: HelpCenterSettings,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val source: PylonResearchSource,
) {
    private val configured = settings.decorationFont == "arc:dialog_ui"
    private fun illustrated(player: Player) = player.pylonArtwork(configured)
    private val recipes = PylonRecipeScreens(navigation, show, source, ::illustrated)
    private val atlas = PylonAtlas(recipes)

    fun open(player: Player, returnTo: (() -> Unit)? = null) {
        if (navigation.closed) return
        val reopen = { open(player, returnTo) }
        navigation.visit(player, reopen)
        val ui = PylonPage(illustrated(player))
        val snapshot = source.snapshot(player)
        if (snapshot == null || snapshot.researches.isEmpty()) {
            val reason = source.unavailableReason(player)
            if (reason != null) return retry(player, "help.pylon", reason, returnTo, reopen)
            show(player, ui.decorate(PaperDialogScreen(id = "help.pylon", title = text("Как начать"), buttons = emptyList(),
                body = instructions(ui, "Исследования доступны на Выживании (Survival)")), returnTo))
            return
        }
        show(player, atlas.home(ui, snapshot, returnTo,
            select = { catalog(player, reopen, group = it) },
            search = { find(player, reopen) },
            guide = { guide(player, reopen) },
            basics = { recipes.basics(player, "", reopen) },
        ))
    }

    private fun catalog(
        player: Player, back: () -> Unit, group: PylonGroup? = null,
        requestedFilter: PylonFilter = PylonFilter.ALL, query: String = "", requested: Int = 0,
        fromSearch: Boolean = false,
    ) {
        if (navigation.closed) return
        val snapshot = source.snapshot(player)
        val filter = if (snapshot?.needsProfile == true) PylonFilter.ALL else requestedFilter
        val edit = { find(player, back, filter, query) }
        val parent = if (fromSearch) edit else back
        if (snapshot == null) {
            val reopen = { catalog(player, back, group, requestedFilter, query, requested, fromSearch) }
            navigation.visit(player, reopen)
            return retry(player, "help.pylon.catalog", source.unavailableReason(player), parent, reopen)
        }
        val hits = if (group == null) searchPylon(snapshot, filter, query)
            else PylonGuide.groups(snapshot.researches)[group].orEmpty().map { PylonHit(it) }
        val basics = PylonRecipeBook.bundled.matchingArticles(filter, query)
        val size = if (filter != PylonFilter.ALL || query.isNotBlank()) AtlasControls.PAGE_WITH_ACTIONS else PylonAtlas.SIZE
        val pages = pages(hits.size + basics.size, size)
        val page = requested.coerceIn(0, pages - 1)
        fun turn(index: Int) = catalog(player, back, group, filter, query, index, fromSearch)
        val reopen = { turn(page) }
        navigation.visit(player, reopen)
        val visible = hits.drop(page * size).take(size)
        val extra = basics.drop((page * size - hits.size).coerceAtLeast(0)).take(size - visible.size)
        show(player, atlas.catalog(PylonPage(illustrated(player)), snapshot, group, filter, query, visible,
            recipes.basicRows(player, extra, reopen), page, pages, parent, ::turn,
            search = edit,
            guide = { guide(player, reopen) },
        ) { hit ->
            details(player, hit.research.id, reopen, itemId = hit.item?.id, fromSearch = hit.item != null)
        })
    }

    private fun find(
        player: Player, back: () -> Unit, requested: PylonFilter = PylonFilter.ALL, query: String = "",
    ) {
        if (navigation.closed) return
        val snapshot = source.snapshot(player)
        var filter = if (snapshot?.needsProfile == true) PylonFilter.ALL else requested
        var entered = query
        val reopen = { find(player, back, filter, entered) }
        navigation.visit(player, reopen)
        if (snapshot == null) return retry(player, "help.pylon.find", source.unavailableReason(player), back, reopen)
        val ui = PylonPage(illustrated(player))
        fun apply(context: PaperDialogClickContext, selection: PylonFilter) {
            entered = context.text(SEARCH).orEmpty().trim().take(MAX_QUERY)
            filter = selection
            catalog(player, back, requestedFilter = filter, query = entered, fromSearch = true)
        }
        val buttons = buildList {
            add(ui.action("search", "Найти", PylonArt.GREEN, "loupe") { apply(it, filter) })
            fun toggle(id: String, label: String, target: PylonFilter, hint: String) {
                val active = filter == target
                add(ui.action(id, if (active) "Снять фильтр · $label" else label,
                    if (active) PylonArt.GOLD else PylonArt.BLUE, "funnel", text(hint)) {
                    apply(it, if (active) PylonFilter.ALL else target)
                })
            }
            if (!snapshot.needsProfile) {
                toggle("available", "Доступные", PylonFilter.AVAILABLE, "Технологии, на которые хватает очков")
                toggle("learned", "Изученные", PylonFilter.LEARNED, "Уже открытые технологии")
            }
            add(ui.action("basics", "Базовые предметы", PylonArt.BLUE, "hammer",
                text("Инструменты и материалы без исследований")) {
                entered = it.text(SEARCH).orEmpty().trim().take(MAX_QUERY)
                recipes.basics(player, entered, reopen)
            })
            if (query.isNotBlank() || filter != PylonFilter.ALL) {
                add(ui.action("clear", "Сбросить поиск и фильтр", PylonArt.WOOD, "book") { find(player, back) })
            }
        }
        val field = PaperDialogTextInput(SEARCH, text("Название на русском или английском"),
            initial = query, width = 250, maxLength = MAX_QUERY)
        show(player, ui.decorate(PaperDialogScreen(id = "help.pylon.find", title = text("Поиск Pylon"),
            buttons = buttons, inputs = listOf(field)), back))
    }

    private fun details(
        player: Player, researchId: String, backTo: () -> Unit,
        itemId: String? = null, fromSearch: Boolean = false, requested: Int = 0, result: PylonLearnResult? = null,
    ) {
        if (navigation.closed) return
        val screenId = when {
            fromSearch -> "help.pylon.match"
            itemId != null -> "help.pylon.item"
            else -> "help.pylon.research"
        }
        val snapshot = source.snapshot(player)
        val research = snapshot?.researches?.singleOrNull { it.id == researchId }
        val items = research?.items.orEmpty()
        val item = items.firstOrNull { it.id == itemId }
        val pages = pages(items.size, PylonAtlas.ITEMS)
        val page = requested.coerceIn(0, pages - 1)
        fun refresh(index: Int, notice: PylonLearnResult? = null) =
            details(player, researchId, backTo, itemId, fromSearch, index, notice)
        val reopen = { refresh(page) }
        val token = navigation.visit(player, reopen)
        if (snapshot == null || research == null || items.isEmpty() || (itemId != null && item == null)) {
            val reason = if (snapshot == null) source.unavailableReason(player)
                else "Состав технологий изменился. Вернитесь в каталог."
            return retry(player, screenId, reason, backTo, reopen)
        }
        if (result != null && !snapshot.needsProfile && (result != PylonLearnResult.LEARNED || !research.learned)) {
            val notice = when (result) {
                PylonLearnResult.ALREADY_LEARNED -> "Вы уже изучили эту технологию. Повторного списания нет."
                PylonLearnResult.INSUFFICIENT -> "Не хватает очков. Проверьте баланс."
                PylonLearnResult.CHANGED -> "Цена или состав изменились. Проверьте новые условия."
                else -> "Не удалось подтвердить изучение. Проверьте статус технологии."
            }
            return retry(player, screenId, notice, backTo, reopen)
        }
        val ui = PylonPage(illustrated(player))
        val cost = research.cost
        val primary = when {
            fromSearch -> {
                val tip = text("Что открывает «${research.name}»", PylonArt.CREAM)
                val hint = if (!research.learned && !snapshot.needsProfile && cost != null && cost > snapshot.points) {
                    tip.append(text("\nНужно ещё ")).append(PylonArt.points(cost - snapshot.points, ui.illustrated))
                        .appendNewline().append(atlas.loupeTip("Открыть технологию"))
                } else tip
                val label = "Технология · ${research.name}".takeIf { PylonArt.width(it) <= 183 }
                    ?: "К технологии ›"
                ui.action("research", label, PylonArt.GREEN, "book", hint) {
                    details(player, researchId, reopen)
                }
            }
            snapshot.needsProfile -> ui.action("guide", "Как начать", icon = "loupe", tip = atlas.loupeTip(),
                half = item == null) { guide(player, reopen) }
            research.learned -> null
            cost != null && research.canLearn(snapshot.points) -> {
                val tip = text("Изучить «${research.name}»", PylonArt.CREAM)
                    .append(text("\nОткроются все предметы технологии.\nСпишется "))
                    .append(PylonArt.points(cost, ui.illustrated)).append(text(" из "))
                    .append(PylonArt.points(snapshot.points, ui.illustrated))
                ui.action("learn", if (item == null) "Изучить за" else "Изучить технологию за",
                    PylonArt.GREEN, "book", tip, half = item == null, points = cost) {
                    if (navigation.isCurrent(player, token)) refresh(page, learn(player, research))
                }
            }
            cost != null && cost >= 0 && cost > snapshot.points ->
                ui.action("guide", "Нужно ещё", PylonArt.BLUE, "loupe",
                    atlas.loupeTip(), half = item == null, points = cost - snapshot.points) { guide(player, reopen) }
            else -> null
        }
        if (item == null) {
            show(player, atlas.research(ui, research, snapshot, page, pages, backTo, primary,
                inspect = { target -> details(player, researchId, reopen, itemId = target.id) },
                turn = { refresh(it) }))
        } else {
            val hover = try {
                source.icon(player, item.id)?.asHoverEvent()
            } catch (_: Exception) { null }
            show(player, atlas.item(ui, player, screenId, item, research, snapshot, hover, backTo, reopen, primary))
        }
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

    private fun retry(player: Player, id: String, reason: String?, back: (() -> Unit)?, reopen: () -> Unit) {
        val ui = PylonPage(illustrated(player))
        show(player, ui.message(id, text(reason ?: "Не удалось загрузить исследования. Попробуйте ещё раз.", CORAL),
            back, listOf(ui.action("refresh", "Обновить", icon = "book") { reopen() })))
    }

    private fun guide(player: Player, backTo: () -> Unit) {
        if (navigation.closed) return
        val reopen = { guide(player, backTo) }
        navigation.visit(player, reopen)
        val snapshot = source.snapshot(player)
            ?: return retry(player, "help.pylon.guide", source.unavailableReason(player), backTo, reopen)
        val ui = PylonPage(illustrated(player))
        val caption = when {
            snapshot.needsProfile -> "Сначала зайдите на Выживание"
            snapshot.remote -> "Лупа работает на Выживании"
            else -> "В технологии нажмите «Изучить»"
        }
        show(player, ui.decorate(PaperDialogScreen(id = "help.pylon.guide", title = text("Как получить очки"),
            body = instructions(ui, caption), buttons = listOf(
                ui.action("recipe", "Как сделать лупу", PylonArt.BLUE, "blueprint") { recipes.loupe(player, reopen) },
                ui.action("basics", "Базовые предметы", PylonArt.WOOD, "hammer") { recipes.basics(player, "", reopen) },
                ui.action("fluids", "Жидкости", PylonArt.GREEN, "water") { recipes.basics(player, "", reopen, fluids = true) },
            )), backTo))
    }

    private fun instructions(ui: PylonPage, caption: String): List<PaperDialogBody> {
        if (ui.illustrated) return listOf(PylonArt.guide(caption))
        return listOf(PaperDialogBody(text(caption, CYAN)
            .append(text("\nСделайте лупу на верстаке.", MINT))
            .append(text(" Положите стеклянную панель в центр, а вокруг неё крестом — 4 медных слитка.\n"))
            .append(text("Наведите лупу на обычный блок или выброшенный предмет в пределах 5 блоков. "))
            .append(ControlIcons.render(text("Удерживайте ПКМ 3 секунды.", MINT)))
            .append(text("\nБлок или предмет расходуется. ", CORAL))
            .append(text("Изучайте разные типы материалов, чтобы получать очки.")), 282))
    }

    private fun pages(size: Int, limit: Int) = ((size + limit - 1) / limit).coerceAtLeast(1)

    private companion object {
        val SEARCH = PaperDialogInputId.of("pylon_search")
        const val MAX_QUERY = 64
    }
}

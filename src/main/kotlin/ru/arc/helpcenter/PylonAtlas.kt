package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.entity.Player
import ru.arc.helpcenter.PylonArt.text
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

/** Compact pages use the same list, tab and paging geometry as the fishing journal. */
internal class PylonAtlas(private val recipes: PylonRecipeScreens) {
    val ui = PylonPage(true)

    fun catalog(
        snapshot: PylonSnapshot, state: PylonBrowse, hits: List<PylonHit>, basics: List<PaperDialogButton>, page: Int, pages: Int,
        back: (() -> Unit)?, origin: (() -> Unit)?, turn: (Int) -> Unit, search: () -> Unit,
        guide: () -> Unit, reset: () -> Unit, chest: (PylonHit?) -> Unit,
        inspect: (PylonHit) -> Unit,
    ): PaperDialogScreen {
        val filter = state.filter
        val title = when (filter) {
            PylonFilter.ALL -> if (state.query.isBlank()) "Атлас Pylon" else "Поиск Pylon"
            PylonFilter.AVAILABLE -> "Доступные"
            PylonFilter.LEARNED -> "Изученные"
        }
        val query = state.query
        val section = if (query.isBlank()) "ТЕХНОЛОГИЯ" else "ПОИСК"
        val body = buildList {
            add(PylonArt.header(snapshot, section, hasBasics = basics.isNotEmpty(), hasResearch = hits.isNotEmpty()))
            if (hits.isEmpty() && basics.isEmpty()) add(PaperDialogBody(text(when {
                query.isNotBlank() -> "Совпадений нет. Измените запрос."
                filter == PylonFilter.LEARNED -> "Пока ничего не изучено."
                else -> "Пока не хватает очков на новые технологии."
            }), 284))
        }
        val buttons = buildList {
            hits.forEachIndexed { index, hit ->
                val research = hit.research
                val item = hit.item
                val learned = !snapshot.needsProfile && research.learned
                val name = item?.name ?: research.name
                val original = item?.originalName ?: research.originalName
                val status = when {
                    learned -> "Изучено"
                    research.cost == null || research.cost < 0 -> "—"
                    else -> "${research.cost} оч."
                }
                val tip = Component.join(JoinConfiguration.newlines(), buildList {
                    add(text(name, PylonArt.CREAM))
                    if (name != original) add(text(original, PylonArt.CYAN))
                    if (item != null) add(text(research.name))
                    else addAll(research.items.take(4).map { text(it.name) })
                    if (item == null && research.items.size > 4) add(text("Ещё ${research.items.size - 4}"))
                })
                add(ui.row("result_$index", item?.id ?: "tech/${research.id}", name, status, tip, learned) { inspect(hit) })
                val n = research.items.size
                add(ui.tab("chest_$index", "chest", "Открыть в сундуке · $n ${pylonItemUnit(n)}", n, close = true) { chest(hit) })
            }
            addAll(basics)
            val label = when {
                query.isNotBlank() -> "Поиск · $query"
                snapshot.needsProfile -> "Поиск по названию"
                else -> "Поиск и фильтры"
            }
            add(ui.action("search", label, PylonArt.GREEN, "loupe", text("Искать по русскому или английскому названию")) { search() })
            if (pages > 1) add(ui.turn(page, pages, true, turn))
            else if (filter != PylonFilter.ALL || query.isNotBlank()) {
                add(ui.tab("clear", "funnel", "Сбросить поиск и фильтр") { reset() })
            } else add(ui.tab("chest", "chest", "Весь каталог в сундуке", close = true) { chest(null) })
            add(ui.action("guide", if (snapshot.needsProfile) "Как начать на Survival" else "Как получить очки",
                PylonArt.BOOK) { guide() })
            if (pages > 1) add(ui.turn(page, pages, false, turn))
            else add(ui.tab("catalog_chest", "crate", "Открыть список в сундуке", close = true) { chest(null) })
            if (origin != null) add(ui.action("origin", "К предыдущему меню", PylonArt.WOOD, "book", close = true) { origin() })
        }
        return ui.decorate(PaperDialogScreen(id = "help.pylon", title = text(numbered(title, page, pages)),
            body = body, buttons = buttons, columns = 2), back)
    }

    fun research(
        player: Player, research: PylonResearch, snapshot: PylonSnapshot, page: Int, pages: Int,
        back: () -> Unit, reopen: () -> Unit, primary: PaperDialogButton,
        chest: () -> Unit, inspect: (PylonItem) -> Unit, turn: (Int) -> Unit,
    ): PaperDialogScreen {
        val items = research.items
        val body = listOf(PylonArt.header(snapshot, "ПРЕДМЕТ", research))
        val buttons = buildList {
            items.drop(page * SIZE).take(SIZE).forEachIndexed { index, item ->
                val tip = Component.join(JoinConfiguration.newlines(), listOf(text(item.name, PylonArt.CREAM),
                    text(item.originalName, PylonArt.CYAN)) + PylonArt.wrap(item.about.orEmpty(), 206).map { text(it) })
                add(ui.row("item_$index", item.id, item.name, "", tip) { inspect(item) })
                add(with(recipes) { ui.recipeButton(player, item, reopen, side = index) }
                    ?: ui.tab("about_$index", "book", "Рецепта нет. Открыть описание") { inspect(item) })
            }
            add(primary)
            if (pages > 1) {
                add(ui.turn(page, pages, true, turn))
                add(ui.action("chest", "Предметы в сундуке", PylonArt.WOOD, "chest", close = true) { chest() })
                add(ui.turn(page, pages, false, turn))
            } else add(ui.tab("chest", "chest", "Открыть предметы в сундуке", close = true) { chest() })
        }
        return ui.decorate(PaperDialogScreen(id = "help.pylon.research", title = text(numbered(research.name, page, pages)),
            body = body, buttons = buttons, columns = 2), back)
    }

    fun item(
        player: Player, id: String, item: PylonItem, research: PylonResearch, snapshot: PylonSnapshot,
        hover: HoverEvent<*>?, back: (() -> Unit)?, reopen: () -> Unit, primary: PaperDialogButton?,
    ): PaperDialogScreen {
        val cost = research.cost
        val status = when {
            !recipes.hasRecipe(item) -> "В этой версии нет рецепта"
            snapshot.needsProfile -> "Для изучения зайдите на Survival"
            research.learned -> "Изучено"
            cost == null || cost < 0 -> "Цена пока неизвестна"
            else -> "Технология · ${pylonPoints(cost)}     У вас ${pylonPoints(snapshot.points)}"
        }
        val body = listOf(PylonArt.card(item, research, status, hover))
        val buttons = with(recipes) { ui.tools(player, item, reopen) } + listOfNotNull(primary)
        val title = if (PylonArt.width(item.name) <= 170) item.name else "Предмет Pylon"
        return ui.decorate(PaperDialogScreen(id = id, title = text(title), body = body, buttons = buttons), back)
    }

    private fun numbered(title: String, page: Int, pages: Int): String {
        if (pages <= 1) return title
        val suffix = "   ${page + 1} / $pages"
        if (PylonArt.width(title + suffix) <= 170) return title + suffix
        val tight = " ${page + 1}/$pages"
        return PylonArt.fit(title, 170 - PylonArt.width(tight)) + tight
    }

    companion object { const val SIZE = 4 }
}

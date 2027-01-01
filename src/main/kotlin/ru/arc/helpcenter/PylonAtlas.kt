package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.entity.Player
import ru.arc.helpcenter.PylonArt.CORAL
import ru.arc.helpcenter.PylonArt.CREAM
import ru.arc.helpcenter.PylonArt.CYAN
import ru.arc.helpcenter.PylonArt.MINT
import ru.arc.helpcenter.PylonArt.text
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.ui.AtlasControls
import ru.arc.ui.ControlIcons

/** Each entry has one target. Inspecting it never buys the technology. */
internal class PylonAtlas(private val recipes: PylonRecipeScreens) {
    private fun lines(rows: List<Component>) = Component.join(JoinConfiguration.newlines(), rows)
    private fun paragraph(value: String, width: Int = 220) = PylonArt.wrap(value, width).map { text(it) }

    private fun PylonPage.progress(snapshot: PylonSnapshot): Component {
        if (snapshot.needsProfile) return text("Для изучения зайдите на Выживание.", CYAN)
        val count = snapshot.researches.count { it.learned }
        return text("Изучено $count из ${snapshot.researches.size}", MINT)
            .append(text("     ·     У вас ")).append(PylonArt.points(snapshot.points, illustrated))
    }

    private fun PylonPage.overview(instruction: String, snapshot: PylonSnapshot): PaperDialogBody {
        val intro = lines(listOf(text(instruction), progress(snapshot)))
        return if (illustrated) PylonArt.overview(instruction, snapshot, intro) else PaperDialogBody(intro, 296)
    }

    private fun PylonPage.cost(snapshot: PylonSnapshot, research: PylonResearch): Component {
        val price = research.cost?.takeIf { it >= 0 }
        val state = when {
            !snapshot.needsProfile && research.learned -> text("Изучено", MINT)
            price == null -> text("Цена неизвестна", CORAL)
            else -> text("Цена ").append(PylonArt.points(price, illustrated))
        }
        if (snapshot.needsProfile) return state.append(text(" · Для изучения зайдите на Выживание.", CYAN))
        return state.append(text("    ·    У вас ")).append(PylonArt.points(snapshot.points, illustrated))
    }

    private fun PylonPage.researchTip(hit: PylonHit, snapshot: PylonSnapshot): Component {
        val (research, item) = hit
        return lines(buildList {
            add(text(item?.name ?: research.name, CREAM))
            if (item != null) {
                addAll(paragraph(item.about.orEmpty()))
                add(text("Технология «${research.name}»", CYAN))
            } else {
                PylonGuide.purpose(research)?.let { addAll(paragraph(it)) }
                add(text(if (research.learned && !snapshot.needsProfile) "Уже доступно" else "После изучения", MINT))
                research.items.take(4).forEach { add(text("• ${it.name}")) }
                val more = research.items.size - 4
                if (more > 0) add(text("И ещё $more ${pylonItemUnit(more)}", CYAN))
            }
            add(cost(snapshot, research))
            add(text(if (item == null) "Посмотреть предметы и рецепты" else "Открыть карточку предмета", CYAN))
        })
    }

    private fun itemTip(item: PylonItem): Component = lines(buildList {
        add(text(item.name, CREAM))
        addAll(paragraph(item.about.orEmpty()))
        val recipe = PylonRecipeBook.bundled.recipes(item.id).firstOrNull()
        add(if (recipe == null) text("Способ получения пока неизвестен.", CORAL)
            else text("Рецепт · ${recipe.station}", CYAN))
    })

    fun loupeTip(action: String = "Открыть схему лупы и примеры"): Component = lines(listOf(
        text("Как получить очки исследований", CREAM),
        text("На Выживании возьмите лупу."),
        text("Наведите её на камень или предмет на земле."),
        ControlIcons.render(text("Удерживайте ПКМ 3 секунды.", MINT)),
        text("Блок или предмет израсходуется.", CORAL),
        text("Чередуйте разные материалы."),
        text("Затем в технологии нажмите «Изучить»."),
        text(action, CYAN),
    ))

    private fun PylonPage.utilities(snapshot: PylonSnapshot, search: () -> Unit, guide: () -> Unit) = listOf(
        action("search", if (snapshot.needsProfile) "Поиск" else "Поиск и фильтр", PylonArt.GREEN, "funnel",
            text("Найти технологию или предмет\nпо русскому или английскому названию"), half = true) { search() },
        action("guide", "Лупа и очки", PylonArt.BLUE, "loupe", loupeTip(), half = true) { guide() },
    )

    fun home(
        ui: PylonPage, snapshot: PylonSnapshot, back: (() -> Unit)?, select: (PylonGroup?) -> Unit,
        search: () -> Unit, guide: () -> Unit, basics: () -> Unit,
    ): PaperDialogScreen {
        val intro = ui.overview("Изучайте блоки лупой и копите очки.", snapshot)
        val buttons = buildList {
            addAll(ui.utilities(snapshot, search, guide))
            for ((group, entries) in PylonGuide.groups(snapshot.researches)) {
                val tip = lines(buildList {
                    add(text(group.name, CREAM))
                    entries.forEach { add(text(it.name)) }
                    if (!snapshot.needsProfile) add(text("Изучено ${entries.count { it.learned }} из ${entries.size}", MINT))
                })
                add(ui.entry("group_${group.id}", group.icon, group.name, tip) { select(group) })
            }
            ui.finishRow(this, "groups")
            add(ui.action("all", "Все технологии", PylonArt.WOOD, "book",
                text("Все технологии по стоимости изучения"), half = true) { select(null) })
            add(ui.action("basics", "Без изучения", PylonArt.WOOD, "hammer",
                text("Инструменты и материалы,\nкоторые можно сделать сразу"), half = true) { basics() })
        }
        return ui.decorate(PaperDialogScreen(id = "help.pylon", title = text("Завод"),
            body = listOf(intro), buttons = buttons, columns = 2), back)
    }

    fun catalog(
        ui: PylonPage, snapshot: PylonSnapshot, group: PylonGroup?, filter: PylonFilter, query: String,
        hits: List<PylonHit>, basics: List<PaperDialogButton>, page: Int, pages: Int,
        back: () -> Unit, turn: (Int) -> Unit, search: () -> Unit, guide: () -> Unit, inspect: (PylonHit) -> Unit,
    ): PaperDialogScreen {
        val filtered = filter != PylonFilter.ALL || query.isNotBlank()
        val title = when (filter) {
            PylonFilter.ALL -> group?.name ?: if (query.isBlank()) "Все технологии" else "Поиск Pylon"
            PylonFilter.AVAILABLE -> "Доступные"
            PylonFilter.LEARNED -> "Изученные"
        }
        val instruction = when {
            hits.isEmpty() && basics.isEmpty() -> when {
                query.isNotBlank() -> "Совпадений нет. Измените запрос."
                filter == PylonFilter.LEARNED -> "Пока нет изученных технологий."
                filter == PylonFilter.AVAILABLE -> "Пока нет доступных технологий."
                else -> "В этой группе пока нет технологий."
            }
            query.isNotBlank() -> PylonArt.fit("Результаты по запросу «$query»", 220)
            else -> "Выберите технологию и изучите рецепты."
        }
        val buttons = buildList {
            hits.forEachIndexed { index, hit ->
                val (research, item) = hit
                val learned = !snapshot.needsProfile && research.learned
                val price = research.cost?.takeIf { it >= 0 && !learned && item == null }
                add(ui.entry("result_$index", item?.id ?: "tech/${research.id}", item?.name ?: research.name,
                    ui.researchTip(hit, snapshot), learned, price) { inspect(hit) })
            }
            addAll(basics)
            ui.finishRow(this, "results")
            if (filtered) addAll(ui.utilities(snapshot, search, guide))
            ui.addTurns(this, page, pages, turn)
        }
        return ui.decorate(PaperDialogScreen(id = "help.pylon.catalog", title = text(numbered(title, page, pages)),
            body = listOf(ui.overview(instruction, snapshot)),
            buttons = buttons, columns = 2), back)
    }

    fun research(
        ui: PylonPage, research: PylonResearch, snapshot: PylonSnapshot, page: Int, pages: Int,
        back: () -> Unit, primary: PaperDialogButton?, inspect: (PylonItem) -> Unit, turn: (Int) -> Unit,
    ): PaperDialogScreen {
        val purpose = PylonGuide.purpose(research) ?: "Выберите предмет, чтобы узнать рецепт."
        val status = when {
            snapshot.needsProfile -> "Для изучения зайдите на Выживание"
            research.learned -> "Изучено · предметы доступны"
            research.cost == null || research.cost < 0 -> "Цена неизвестна"
            else -> "Изучите, чтобы создавать эти предметы"
        }
        val buttons = buildList {
            research.items.drop(page * ITEMS).take(ITEMS).forEachIndexed { index, item ->
                add(ui.entry("item_$index", item.id, item.name, itemTip(item)) { inspect(item) })
            }
            if (primary != null) {
                add(primary)
            }
            ui.finishRow(this, "study")
            ui.addTurns(this, page, pages, turn)
        }
        val intro = lines(buildList {
            add(text(purpose))
            if (pages == 1 && !snapshot.needsProfile && !research.learned && (research.cost ?: -1) >= 0) {
                add(text(status, MINT))
            }
            add(ui.cost(snapshot, research))
        })
        val body = if (ui.illustrated) PylonArt.research(research, snapshot, buttons.size / 2, purpose, status, intro)
            else PaperDialogBody(intro, 294)
        return ui.decorate(PaperDialogScreen(id = "help.pylon.research", title = text(numbered(research.name, page, pages)),
            body = listOf(body), buttons = buttons, columns = 2), back)
    }

    fun item(
        ui: PylonPage, player: Player, id: String, item: PylonItem, research: PylonResearch, snapshot: PylonSnapshot,
        hover: HoverEvent<*>?, back: () -> Unit, reopen: () -> Unit, primary: PaperDialogButton?,
    ): PaperDialogScreen {
        val status = when {
            !recipes.hasRecipe(item) -> "Способ получения пока неизвестен"
            snapshot.needsProfile -> "Для изучения зайдите на Выживание"
            research.learned -> "Изучено · предмет доступен"
            research.cost == null || research.cost < 0 -> "Цена пока неизвестна"
            else -> "Для создания изучите технологию"
        }
        val body = if (ui.illustrated) PylonArt.card(item, research, status, hover, snapshot) else {
            val info = lines(listOfNotNull(text("Технология «${research.name}»", CYAN),
                item.about?.let { text(it) }, text(status), ui.cost(snapshot, research)))
            PaperDialogBody(if (hover != null) info.hoverEvent(hover) else info, 286)
        }
        val buttons = with(recipes) { ui.tools(player, item, reopen) } + listOfNotNull(primary)
        val title = if (!ui.illustrated || PylonArt.width(item.name) <= 170) item.name
            else research.name.takeIf { PylonArt.width(it) <= 170 } ?: "Предмет"
        return ui.decorate(PaperDialogScreen(id = id, title = text(title), body = listOf(body), buttons = buttons), back)
    }

    private fun numbered(title: String, page: Int, pages: Int): String {
        if (pages <= 1) return title
        val suffix = "   ${page + 1} / $pages"
        return PylonArt.fit(title, 170 - PylonArt.width(suffix)) + suffix
    }

    companion object {
        const val SIZE = AtlasControls.PAGE_SIZE
        const val ITEMS = AtlasControls.PAGE_WITH_ACTIONS
    }
}

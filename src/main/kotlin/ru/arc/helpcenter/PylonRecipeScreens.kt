package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import org.bukkit.entity.Player
import ru.arc.helpcenter.PylonArt.text
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

/** Only navigation is available here, including when an item card was opened from a chest. */
internal class PylonRecipeScreens(
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val source: PylonResearchSource,
    private val artwork: (Player) -> Boolean,
    private val book: PylonRecipeBook = PylonRecipeBook.bundled,
) {
    fun PylonPage.recipeButton(player: Player, item: PylonItem, back: () -> Unit, side: Int? = null): PaperDialogButton? {
        val variants = book.recipes(item.id)
        if (variants.isEmpty()) return null
        val first = variants.first()
        val open = { recipe(player, first, back) }
        val label = when {
            variants.size > 1 -> "Как получить · ${variants.size} " + if (variants.size < 5) "способа" else "способов"
            first.type == "pylon:world_formation" -> "Как собрать"
            illustrated && PylonArt.width("Рецепт · ${first.station}") > 183 -> "Рецепт"
            else -> "Рецепт · ${first.station}"
        }
        val hint = listOf(text(item.name, PylonArt.CREAM)) + variants.map { it.station }.distinct().map { text(it) }
        if (side == null) return action("recipe", label, PylonArt.BLUE, "blueprint", lines(hint)) { open() }
        val station = when {
            variants.size > 1 -> "Рецепты · ${variants.size}"
            PylonArt.width(first.station) <= 82 -> first.station
            else -> "Рецепт"
        }
        return action("recipe_$side", station, PylonArt.BLUE, "blueprint", lines(hint), half = true) { open() }
    }

    fun PylonPage.usesButton(player: Player, item: PylonItem, back: () -> Unit): PaperDialogButton? {
        val matches = book.uses(item.id)
        if (matches.isEmpty()) return null
        val hint = matches.take(5).map { text(it.output) } + if (matches.size > 5) listOf(text("…")) else emptyList()
        return action("uses", "Где используется · ${matches.size}", PylonArt.WOOD, "gears", lines(hint)) {
            uses(player, item, back, 0)
        }
    }

    fun PylonPage.tools(player: Player, item: PylonItem, back: () -> Unit) =
        listOfNotNull(recipeButton(player, item, back), usesButton(player, item, back))

    private fun visit(player: Player, id: String, back: () -> Unit, fromChest: Boolean = false, reopen: () -> Unit): PylonPage? {
        if (navigation.closed || !player.isOnline) return null
        navigation.visit(player, reopen)
        val ui = PylonPage(artwork(player))
        if (source.snapshot(player) != null) return ui
        val reason = source.unavailableReason(player) ?: "Исследования сейчас недоступны."
        show(player, ui.message(id, text(reason), back.takeUnless { fromChest }, buildList {
            add(ui.action("refresh", "Повторить", icon = "book") { reopen() })
            if (fromChest) add(ui.toChest(back))
        }))
        return null
    }

    fun basicRows(player: Player, items: List<PylonItem>, back: () -> Unit, paired: Boolean): List<PaperDialogButton> {
        if (items.isEmpty()) return emptyList()
        val ui = PylonPage(artwork(player))
        return buildList {
            items.forEachIndexed { index, item ->
                val tip = lines(listOf(text(item.name, PylonArt.CREAM), text(item.originalName, PylonArt.CYAN),
                    text(if (item.isFluid) "Жидкость" else "Доступно без исследования")))
                val open = { basicItem(player, item, back) }
                add(if (paired) ui.entry("basic_$index", item.id, item.name, tip, click = open)
                    else ui.row("basic_$index", item.id, item.name, "", tip, click = open))
                if (paired) add(requireNotNull(ui.recipeButton(player, item, back, side = index)))
            }
        }
    }

    fun basics(player: Player, query: String, back: () -> Unit, requested: Int = 0, fluids: Boolean = false) {
        val id = if (fluids) "help.pylon.fluids" else "help.pylon.basics"
        val items = if (fluids) book.fluidItems(query) else book.basicItems(query)
        val pages = ((items.size + 4) / 5).coerceAtLeast(1)
        val page = requested.coerceIn(0, pages - 1)
        fun turn(next: Int) = basics(player, query, back, next, fluids)
        val reopen = { turn(page) }
        val ui = visit(player, id, back, reopen = reopen) ?: return
        val body = when {
            items.isEmpty() -> listOf(PaperDialogBody(text("Среди базовых предметов совпадений нет."), 266))
            ui.illustrated && fluids -> listOf(PylonArt.caption("Жидкости", "1 ведро · 1000 мВ"))
            ui.illustrated -> listOf(PylonArt.caption("Без исследования", "Инструменты и материалы"))
            else -> emptyList()
        }
        val paired = ui.illustrated && items.isNotEmpty()
        val buttons = buildList {
            addAll(basicRows(player, items.drop(page * 5).take(5), reopen, paired))
            if (paired) addAll(ui.turns(page, pages, ::turn))
            else if (pages > 1) add(ui.action("more", "Дальше", PylonArt.WOOD, "book") { turn((page + 1) % pages) })
            if (items.isEmpty()) add(ui.action("clear", "Все базовые предметы", PylonArt.GREEN, "book") {
                basics(player, "", back)
            })
        }
        val title = if (fluids) "Жидкости Pylon" else "Базовые предметы"
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(pageTitle(title, page, pages)),
            body = body, columns = if (paired) 2 else 1, buttons = buttons), back))
    }

    private fun PylonPage.toChest(back: () -> Unit) =
        action("chest", "Вернуться в сундук", PylonArt.WOOD, "chest", close = true) { back() }

    fun basicItem(player: Player, item: PylonItem, back: () -> Unit, fromChest: Boolean = false) {
        val id = "help.pylon.basic"
        val reopen = { basicItem(player, item, back, fromChest) }
        val ui = visit(player, id, back, fromChest, reopen) ?: return
        val status = if (item.isFluid) "1 ведро · 1000 мВ" else "Исследование не требуется"
        val body = if (ui.illustrated && item.id == "pylon:loupe") {
            PylonArt.guide(status)
        } else if (ui.illustrated) {
            val hover = if (item.isFluid) null else runCatching { source.icon(player, item.id)?.asHoverEvent() }.getOrNull()
            PylonArt.card(item, null, status, hover)
        } else PaperDialogBody(lines(listOf(text(item.originalName), text(item.about.orEmpty()), text(status))), 280)
        val title = if (ui.illustrated && PylonArt.width(item.name) > 170) "Предмет Pylon" else item.name
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title),
            body = listOf(body), buttons = ui.tools(player, item, reopen) +
                listOfNotNull(if (fromChest) ui.toChest(back) else null)), back.takeUnless { fromChest }))
    }

    private fun uses(player: Player, item: PylonItem, back: () -> Unit, requested: Int) {
        val targets = book.uses(item.id)
        val pages = (targets.size + 4) / 5
        val page = requested.coerceIn(0, pages - 1)
        fun turnTo(i: Int) = uses(player, item, back, i)
        val reopen = { turnTo(page) }
        val id = "help.pylon.uses"
        val ui = visit(player, id, back, reopen = reopen) ?: return
        val paired = ui.illustrated && pages > 1
        val buttons = buildList {
            targets.drop(page * 5).take(5).forEachIndexed { index, target ->
                val part = target.ingredients.firstOrNull { it.id == item.id }
                val tip = lines(listOfNotNull(text(target.output, PylonArt.CREAM), text(target.station), part?.let { text(it.label) }))
                val open = { recipe(player, target, reopen) }
                if (paired) {
                    add(ui.entry("use_$index", target.result, target.resultName, tip, click = open))
                    add(ui.action("yield_$index", target.amount, PylonArt.BLUE, "blueprint", tip, half = true) { open() })
                } else add(ui.row("use_$index", target.result, target.output, "", tip, click = open))
            }
            if (paired) addAll(ui.turns(page, pages, ::turnTo))
            else if (pages > 1) {
                add(ui.action("more", if (page + 1 == pages) "В начало" else "Дальше", PylonArt.WOOD, "book") {
                    turnTo((page + 1) % pages)
                })
            }
        }
        val title = pageTitle("Применение", page, pages)
        val body = if (ui.illustrated) PylonArt.caption(item.name, "Связанные рецепты")
            else PaperDialogBody(text(item.name), 288)
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title),
            body = listOf(body), columns = if (paired) 2 else 1, buttons = buttons), back))
    }

    fun hasRecipe(item: PylonItem) = book.recipes(item.id).isNotEmpty()

    fun loupe(player: Player, back: () -> Unit) = recipe(player, book.recipes("pylon:loupe").first(), back)

    private fun recipe(player: Player, entry: PylonRecipe, back: () -> Unit, trail: List<String> = emptyList()) {
        val id = "help.pylon.recipe.${trail.size}"
        val variants = book.recipes(entry.result)
        val index = variants.indexOf(entry)
        if (index < 0) return
        val reopen = { recipe(player, entry, back, trail) }
        val ui = visit(player, id, back, reopen = reopen) ?: return
        val view = if (ui.illustrated) PylonArt.recipe(entry, index, variants.size)
            else PaperDialogBody(PylonArt.recipeText(entry), 288)
        val nextTrail = trail + entry.result
        val links = entry.ingredients.mapNotNull { part ->
            materialSource(part.id, nextTrail)?.let { part to it }
        }
        val buttons = buildList {
            if (entry.notes.isNotEmpty()) {
                add(ui.action("method", "Порядок работы", PylonArt.GREEN, "book") {
                    method(player, entry, reopen, nextTrail)
                })
            }
            if (links.isNotEmpty()) {
                val tip = lines(links.map { (part, _) -> text(part.label) })
                add(ui.action("components", "Как получить материалы", PylonArt.BLUE, "gears", tip) {
                    materials(player, links, reopen, nextTrail)
                })
            }
            if (variants.size > 6) {
                add(ui.action("variant", "Выбрать сырьё · ${variants.size}", PylonArt.WOOD, "loupe") {
                    sources(player, entry, back, trail)
                })
            } else if (variants.size > 1) {
                val next = variants[(index + 1) % variants.size]
                add(ui.action("variant", "Другой способ · ${index + 1} / ${variants.size}", PylonArt.WOOD,
                    "blueprint", text(next.station)) { recipe(player, next, back, trail) })
            }
        }
        val title = if (ui.illustrated && PylonArt.width(entry.resultName) > 170) "Рецепт · ${entry.amount}" else entry.resultName
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title),
            body = listOf(view), buttons = buttons), back))
    }

    /** A press accepts dozens of crops. List the actual yield and let players filter by the material they have. */
    private fun sources(
        player: Player, current: PylonRecipe, back: () -> Unit, trail: List<String>, query: String = "", requested: Int = 0,
    ) {
        val id = "help.pylon.sources.${trail.size}"
        val input = PaperDialogInputId.of("pylon_search")
        val needle = normalizePylon(query)
        val variants = book.recipes(current.result).filter { row ->
            needle in normalizePylon(row.station) || row.ingredients.any { PylonNames.matches(it.id, it.name, needle) }
        }.sortedByDescending { it.count }
        val pages = ((variants.size + 3) / 4).coerceAtLeast(1)
        val page = requested.coerceIn(0, pages - 1)
        fun turn(next: Int) = sources(player, current, back, trail, query, next)
        val restore = { recipe(player, current, back, trail) }
        val ui = visit(player, id, restore) { turn(page) } ?: return
        val paired = ui.illustrated && pages > 1
        val buttons = buildList {
            variants.drop(page * 4).take(4).forEachIndexed { index, row ->
                val part = row.ingredients.first()
                val tip = lines(listOf(text(row.station, PylonArt.CREAM)) + row.ingredients.map { text(it.label) })
                val open = { recipe(player, row, back, trail) }
                if (paired) {
                    add(ui.entry("source_$index", part.id, part.name, tip, click = open))
                    val duplicate = variants.count { it.ingredients.first().id == part.id } > 1
                    val station = when (row.station) {
                        "Сетчатый фильтр" -> "Сетка"
                        "Контроллер плавильни" -> "Печь"
                        else -> row.station
                    }
                    val amount = if (duplicate) "$station · ${row.amount}" else row.amount
                    add(ui.action("yield_$index", amount, PylonArt.BLUE, "water", tip, half = true) { open() })
                } else add(ui.row("source_$index", part.id, part.name, row.amount, tip, click = open))
            }
            add(ui.action("search", "Найти сырьё", PylonArt.GREEN, "loupe", half = paired) {
                sources(player, current, back, trail, it.text(input).orEmpty().trim().take(48))
            })
            if (query.isNotBlank()) add(ui.action("clear", "Все варианты", PylonArt.WOOD, "book", half = paired) {
                sources(player, current, back, trail)
            }) else if (paired) add(ui.action("recipe", "К рецепту", PylonArt.WOOD, "blueprint", half = true) { restore() })
            if (paired) addAll(ui.turns(page, pages, ::turn))
            else if (pages > 1) add(ui.action("more", if (page + 1 == pages) "В начало" else "Дальше",
                PylonArt.WOOD, "book") { turn((page + 1) % pages) })
        }
        val title = pageTitle("Выбор сырья", page, pages)
        val body = if (variants.isEmpty()) listOf(PaperDialogBody(text("Совпадений нет."), 250)) else emptyList()
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title), body = body, buttons = buttons,
            columns = if (paired) 2 else 1,
            inputs = listOf(PaperDialogTextInput(input, text(current.resultName), initial = query, width = 250, maxLength = 48))),
            restore))
    }

    private fun materialSource(id: String, trail: List<String>): PylonRecipe? {
        if (id in trail) return null
        val sources = book.recipes(id)
        if (id.startsWith("pylon:") || id.startsWith("fluid:")) return sources.firstOrNull()
        // Link reversible vanilla intermediates only when another route can supply them
        // without using the product the player is trying to make.
        if (sources.none { row -> row.ingredients.any { it.id == trail.last() } }) return null
        return sources.firstOrNull { row -> row.ingredients.none { it.id in trail } }
    }

    private fun materials(player: Player, links: List<Pair<PylonIngredient, PylonRecipe>>, back: () -> Unit, trail: List<String>) {
        val id = "help.pylon.materials.${trail.size}"
        val ui = visit(player, id, back) { materials(player, links, back, trail) } ?: return
        val reopen = { materials(player, links, back, trail) }
        val buttons = links.mapIndexed { i, (part, to) ->
            ui.row("part_$i", part.id, part.name, part.quantity,
                lines(listOf(text(part.label, PylonArt.CREAM), text(to.station)))) {
                recipe(player, to, reopen, trail)
            }
        }
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text("Материалы"), buttons = buttons), back))
    }

    private fun method(player: Player, entry: PylonRecipe, back: () -> Unit, trail: List<String>, requested: Int = 0) {
        val id = "help.pylon.method.${trail.size}"
        val reopen = { method(player, entry, back, trail, requested) }
        val ui = visit(player, id, back, reopen = reopen) ?: return
        val pages = if (ui.illustrated) PylonArt.methods(entry) else listOf(
            PaperDialogBody(lines(listOf(text(entry.station, PylonArt.CREAM)) + entry.notes.map { text(it) }), 268)
        )
        val page = requested.coerceIn(pages.indices)
        val station = entry.stationId?.takeUnless { it in trail }?.let { book.recipes(it).firstOrNull() }
        val button = station?.let {
            val hint = if (ui.illustrated && PylonArt.width(it.resultName) > 153) "" else "Рецепт"
            ui.row("station", it.result, it.resultName, hint, text("Как сделать · ${it.resultName}")) {
                recipe(player, it, reopen, trail)
            }
        }
        val more = if (pages.size > 1) ui.action("more", if (page == pages.lastIndex) "В начало" else "Продолжение",
            PylonArt.GREEN, "book") { method(player, entry, back, trail, (page + 1) % pages.size) } else null
        val title = if (more == null) "Порядок работы" else "Порядок работы   ${page + 1} / ${pages.size}"
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title),
            body = listOf(pages[page]), buttons = listOfNotNull(more, button)), back))
    }

    private fun pageTitle(name: String, page: Int, pages: Int) =
        if (pages == 1) name else "$name   ${page + 1} / $pages"

    private fun lines(rows: List<Component>) = Component.join(JoinConfiguration.newlines(), rows)
}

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
import ru.arc.ui.AtlasControls

/** Browsing a recipe, its ingredients or its station never changes research progress. */
internal class PylonRecipeScreens(
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val source: PylonResearchSource,
    private val artwork: (Player) -> Boolean,
    private val book: PylonRecipeBook = PylonRecipeBook.bundled,
) {
    private fun PylonPage.recipeButton(player: Player, item: PylonItem, back: () -> Unit): PaperDialogButton? {
        val variants = book.recipes(item.id)
        val first = variants.firstOrNull() ?: return null
        val label = when {
            variants.size > 1 -> "Как получить · ${variants.size} " + if (variants.size < 5) "способа" else "способов"
            first.type == "pylon:world_formation" -> "Как собрать"
            illustrated && PylonArt.width("Рецепт · ${first.station}") > 183 -> "Рецепт"
            else -> "Рецепт · ${first.station}"
        }
        return action("recipe", label, PylonArt.BLUE, "blueprint", recipeTip(first)) {
            recipe(player, first, back)
        }
    }

    private fun PylonPage.usesButton(player: Player, item: PylonItem, back: () -> Unit): PaperDialogButton? {
        val matches = book.uses(item.id)
        if (matches.isEmpty()) return null
        val hint = matches.take(5).map { text(it.output) } + if (matches.size > 5) listOf(text("…")) else emptyList()
        return action("uses", "Где используется · ${matches.size}", PylonArt.WOOD, "gears", tooltip(lines(hint))) {
            uses(player, item, back, 0)
        }
    }

    fun PylonPage.tools(player: Player, item: PylonItem, back: () -> Unit) =
        listOfNotNull(recipeButton(player, item, back), usesButton(player, item, back))

    private fun visit(player: Player, id: String, back: () -> Unit, reopen: () -> Unit): PylonPage? {
        if (navigation.closed || !player.isOnline) return null
        navigation.visit(player, reopen)
        val ui = PylonPage(artwork(player))
        if (source.snapshot(player) != null) return ui
        val reason = source.unavailableReason(player) ?: "Исследования сейчас недоступны."
        show(player, ui.message(id, text(reason), back,
            listOf(ui.action("refresh", "Повторить", icon = "book") { reopen() })))
        return null
    }

    fun basicRows(player: Player, items: List<PylonItem>, back: () -> Unit): List<PaperDialogButton> {
        if (items.isEmpty()) return emptyList()
        val ui = PylonPage(artwork(player))
        return items.mapIndexed { index, item ->
            val tip = tooltip(lines(listOf(text(item.name, PylonArt.CREAM),
                text(if (item.isFluid) "Жидкость" else "Доступно без исследования", PylonArt.CYAN))),
                item.about?.let { text(it) })
            ui.entry("basic_$index", item.id, item.name, tip) {
                basicItem(player, item, back)
            }
        }
    }

    fun basics(player: Player, query: String, back: () -> Unit, requested: Int = 0, fluids: Boolean = false) {
        val id = if (fluids) "help.pylon.fluids" else "help.pylon.basics"
        val items = if (fluids) book.fluidItems(query) else book.basicItems(query)
        val pages = pageCount(items.size, LIST_SIZE)
        val page = requested.coerceIn(0, pages - 1)
        fun turn(next: Int) = basics(player, query, back, next, fluids)
        val reopen = { turn(page) }
        val ui = visit(player, id, back, reopen) ?: return
        val body = when {
            items.isEmpty() -> listOf(PaperDialogBody(text("Совпадений нет."), 266))
            ui.illustrated && fluids -> listOf(PylonArt.caption("Жидкости", "1 ведро · 1000 мВ"))
            ui.illustrated -> listOf(PylonArt.caption("Без исследования", "Инструменты и материалы"))
            else -> emptyList()
        }
        val buttons = buildList {
            addAll(basicRows(player, items.drop(page * LIST_SIZE).take(LIST_SIZE), reopen))
            if (items.isEmpty()) add(ui.action("clear", if (fluids) "Все жидкости" else "Все базовые предметы", PylonArt.GREEN, "book") {
                basics(player, "", back, fluids = fluids)
            })
            ui.addTurns(this, page, pages, ::turn)
        }
        val title = if (fluids) "Жидкости" else "Базовые предметы"
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(pageTitle(title, page, pages)),
            body = body, columns = if (items.isEmpty()) 1 else 2, buttons = buttons), back))
    }

    fun basicItem(player: Player, item: PylonItem, back: () -> Unit) {
        val id = "help.pylon.basic"
        val reopen = { basicItem(player, item, back) }
        val ui = visit(player, id, back, reopen) ?: return
        val status = if (item.isFluid) "1 ведро · 1000 мВ" else "Исследование не требуется"
        val body = if (ui.illustrated && item.id == "pylon:loupe") {
            PylonArt.guide(status)
        } else if (ui.illustrated) {
            val hover = if (item.isFluid) null else runCatching { source.icon(player, item.id)?.asHoverEvent() }.getOrNull()
            PylonArt.card(item, null, status, hover)
        } else PaperDialogBody(lines(listOfNotNull(item.about?.let { text(it) }, text(status, PylonArt.AMBER))), 280)
        val title = if (ui.illustrated && PylonArt.width(item.name) > 170) PylonArt.listName(item.id, item.name) else item.name
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title),
            body = listOf(body), buttons = ui.tools(player, item, reopen)), back))
    }

    private fun uses(player: Player, item: PylonItem, back: () -> Unit, requested: Int) {
        val targets = book.uses(item.id)
        val pages = pageCount(targets.size, LIST_SIZE)
        val page = requested.coerceIn(0, pages - 1)
        fun turnTo(i: Int) = uses(player, item, back, i)
        val reopen = { turnTo(page) }
        val id = "help.pylon.uses"
        val ui = visit(player, id, back, reopen) ?: return
        val buttons = buildList {
            targets.drop(page * LIST_SIZE).take(LIST_SIZE).forEachIndexed { index, target ->
                add(ui.entry("use_$index", target.result, target.resultName, recipeTip(target)) {
                    recipe(player, target, reopen)
                })
            }
            ui.addTurns(this, page, pages, ::turnTo)
        }
        val title = pageTitle("Применение", page, pages)
        val body = if (ui.illustrated) PylonArt.caption(item.name, "Связанные рецепты")
            else PaperDialogBody(text(item.name), 288)
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title),
            body = listOf(body), columns = 2, buttons = buttons), back))
    }

    fun hasRecipe(item: PylonItem) = book.recipes(item.id).isNotEmpty()

    fun loupe(player: Player, back: () -> Unit) = recipe(player, book.recipes("pylon:loupe").first(), back)

    private class Step(val entry: PylonRecipe, val reopen: () -> Unit)

    private fun recipe(player: Player, entry: PylonRecipe, back: () -> Unit, trail: List<Step> = emptyList()) {
        val id = "help.pylon.recipe.${trail.size}"
        val variants = book.recipes(entry.result)
        val index = variants.indexOf(entry)
        if (index < 0) return
        val reopen = { recipe(player, entry, back, trail) }
        val ui = visit(player, id, back, reopen) ?: return
        val view = if (ui.illustrated) PylonArt.recipe(entry)
            else PaperDialogBody(PylonArt.recipeText(entry), 288)
        val nextTrail = trail + Step(entry, reopen)
        val parts = entry.ingredients.withIndex().filter { it.value.hasGuide }
        val hasMethod = !entry.shapeless && entry.notes.isNotEmpty()
        val paired = parts.size > 1 || (parts.isNotEmpty() && (hasMethod || variants.size > 1))
        val links = parts.map { (i, part) ->
            fun link(tip: Component, click: () -> Unit) =
                if (paired) ui.entry("part_$i", part.id, part.name, tip, click = click)
                else ui.row("part_$i", part.id, part.name, "", tip, click = click)
            val guide = book.material(part.id)
            val earlier = nextTrail.firstOrNull { it.entry.result == part.id }
            when {
                guide != null -> link(materialText(part, guide)) {
                    material(player, part, guide, nextTrail, reopen)
                }
                // An inverse recipe takes the player back to the same variant instead of nesting it again.
                earlier != null -> link(
                    lines(listOf(recipeTip(earlier.entry, part), text("Вернуться к этому рецепту", PylonArt.CYAN))),
                    earlier.reopen)
                else -> {
                    val to = materialSource(part.id, nextTrail) ?: book.recipes(part.id).first()
                    link(recipeTip(to, part)) { recipe(player, to, reopen, nextTrail) }
                }
            }
        }
        val buttons = buildList {
            addAll(links)
            if (hasMethod && variants.size > 1) ui.finishRow(this, "parts")
            if (hasMethod) {
                add(ui.action("method", "Инструкция", PylonArt.GREEN, "book", text(entry.station), half = paired) {
                    method(player, entry, reopen, nextTrail)
                })
            }
            if (variants.size > 6) {
                add(ui.action("variant", "Выбрать сырьё", PylonArt.WOOD, "loupe", text(entry.output), half = paired) {
                    sources(player, entry, back, trail)
                })
            } else if (variants.size > 1) {
                val next = variants[(index + 1) % variants.size]
                add(ui.action("variant", "Другой способ", PylonArt.WOOD, "blueprint", recipeTip(next), half = paired) {
                    recipe(player, next, back, trail)
                })
            }
        }
        val full = pageTitle(entry.resultName, index, variants.size)
        val title = if (ui.illustrated && PylonArt.width(full) > 170)
            pageTitle(PylonArt.listName(entry.result, entry.resultName), index, variants.size) else full
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title),
            body = listOf(view), columns = if (paired) 2 else 1, buttons = buttons), back))
    }

    private fun materialText(part: PylonIngredient, source: PylonMaterial) = lines(buildList {
        add(text("Нужно · ${part.label}", PylonArt.AMBER))
        add(text(source.station, PylonArt.CYAN))
        PylonArt.wrap(source.steps, 224).forEach { add(text(it)) }
    })

    private fun material(player: Player, part: PylonIngredient, guide: PylonMaterial, trail: List<Step>, back: () -> Unit) {
        val id = "help.pylon.ingredient.${trail.size}"
        val reopen = { material(player, part, guide, trail, back) }
        val ui = visit(player, id, back, reopen) ?: return
        val body = if (ui.illustrated) PylonArt.material(part, guide) else PaperDialogBody(materialText(part, guide), 268)
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(part.name), body = listOf(body),
            buttons = emptyList()), back))
    }

    /** A press accepts dozens of crops. List the actual yield and let players filter by the material they have. */
    private fun sources(
        player: Player, current: PylonRecipe, back: () -> Unit, trail: List<Step>, query: String = "", requested: Int = 0,
    ) {
        val id = "help.pylon.sources.${trail.size}"
        val input = PaperDialogInputId.of("pylon_search")
        val needle = normalizePylon(query)
        val variants = book.recipes(current.result).filter { row ->
            needle in normalizePylon(row.station) || row.ingredients.any { PylonNames.matches(it.id, it.name, needle) } ||
                row.slurryName()?.let { needle in normalizePylon(it) } == true
        }.sortedByDescending { it.count }
        val pages = pageCount(variants.size, SOURCE_SIZE)
        val page = requested.coerceIn(0, pages - 1)
        fun turn(next: Int) = sources(player, current, back, trail, query, next)
        val restore = { recipe(player, current, back, trail) }
        val ui = visit(player, id, restore) { turn(page) } ?: return
        val buttons = buildList {
            variants.drop(page * SOURCE_SIZE).take(SOURCE_SIZE).forEachIndexed { index, row ->
                val part = row.ingredients.first()
                val name = if (part.id == "minecraft:wheat_seeds") "Семена пш."
                    else row.slurryName() ?: PylonArt.listName(part.id, part.name)
                val label = "$name ${row.amount}".takeIf { PylonArt.width(it) <= PylonArt.NAME_WIDTH } ?: name
                add(ui.entry("source_$index", part.id, label, recipeTip(row)) {
                    recipe(player, row, back, trail)
                })
            }
            if (query.isNotBlank()) ui.finishRow(this, "sources")
            add(ui.action("search", "Найти сырьё", PylonArt.GREEN, "loupe", half = true) {
                sources(player, current, back, trail, it.text(input).orEmpty().trim().take(48))
            })
            if (query.isNotBlank()) add(ui.action("clear", "Все варианты", PylonArt.WOOD, "book", half = true) {
                sources(player, current, back, trail)
            })
            ui.addTurns(this, page, pages, ::turn)
        }
        val title = pageTitle("Выбор сырья", page, pages)
        val prompt = if (current.result == "fluid:pylon:slurry") "Пульпа · вид и объём" else current.resultName
        val body = if (variants.isEmpty()) listOf(PaperDialogBody(text("Совпадений нет."), 250)) else emptyList()
        show(player, ui.decorate(PaperDialogScreen(id = id, title = text(title), body = body, buttons = buttons,
            columns = 2,
            inputs = listOf(PaperDialogTextInput(input, text(prompt), initial = query, width = 250, maxLength = 48))),
            restore))
    }

    // The filter and the smeltery return different volumes from the same slurry.
    // Keep room for the volume in both buttons. Other screens retain the complete material name.
    private fun PylonRecipe.slurryName(): String? {
        if (result != "fluid:pylon:slurry") return null
        return when (ingredients.first().id) {
            "fluid:pylon:slurry_coal" -> "Уголь"
            "fluid:pylon:slurry_raw_copper" -> "Медь"
            "fluid:pylon:slurry_raw_gold" -> "Золото"
            "fluid:pylon:slurry_raw_iron" -> "Железо"
            "fluid:pylon:slurry_raw_tin" -> "Олово"
            "fluid:pylon:slurry_redstone" -> "Редстоун"
            else -> null
        }
    }

    private fun materialSource(id: String, trail: List<Step>): PylonRecipe? {
        if (trail.any { it.entry.result == id }) return null
        // For example, cast a sulfur block instead of telling the player to use the powder they need.
        return book.recipes(id).firstOrNull { row ->
            row.ingredients.none { part -> trail.any { it.entry.result == part.id } }
        }
    }

    private fun method(player: Player, entry: PylonRecipe, back: () -> Unit, trail: List<Step>, requested: Int = 0) {
        val id = "help.pylon.method.${trail.size}"
        val reopen = { method(player, entry, back, trail, requested) }
        val ui = visit(player, id, back, reopen) ?: return
        val pages = if (ui.illustrated) PylonArt.methods(entry) else listOf(
            PaperDialogBody(lines(listOf(text(entry.station, PylonArt.CREAM)) + entry.notes.map { text(it) } +
                text(entry.output, PylonArt.MINT)), 268)
        )
        val page = requested.coerceIn(pages.indices)
        val station = entry.stationId?.let { materialSource(it, trail) }
        val button = station?.let {
            val hint = if (ui.illustrated && PylonArt.width(it.resultName) > 153) "" else "Рецепт"
            ui.row("station", it.result, it.resultName, hint, recipeTip(it)) {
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

    private fun pageCount(size: Int, perPage: Int) = ((size + perPage - 1) / perPage).coerceAtLeast(1)

    private fun recipeTip(entry: PylonRecipe, need: PylonIngredient? = null): Component {
        val liquid = entry.result.startsWith("fluid:") || entry.ingredients.any { it.id.startsWith("fluid:") }
        return tooltip(need?.let { text("Нужно · ${it.label}", PylonArt.AMBER) }, PylonArt.recipeText(entry, showExample = false),
            if (liquid) text("1 ведро · 1000 мВ", PylonArt.CYAN) else null)
    }

    private fun tooltip(vararg sections: Component?) = lines(buildList {
        for (section in sections.filterNotNull()) {
            add(Component.empty())
            add(section)
        }
        add(Component.empty())
    })

    private fun lines(rows: List<Component>) = Component.join(JoinConfiguration.newlines(), rows)

    private companion object {
        const val LIST_SIZE = AtlasControls.PAGE_SIZE
        // The source picker also has a text field and a row of filter actions.
        const val SOURCE_SIZE = LIST_SIZE - 4
    }
}

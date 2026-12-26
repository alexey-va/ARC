package ru.arc.helpcenter

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import ru.arc.gui.ArcMenuSchema.PYLON_CATALOG
import ru.arc.gui.ArcMenuSchema.PYLON_ITEMS
import ru.arc.gui.ArcMenuSchema.PYLON_RESEARCH
import ru.arc.gui.ArcMenus
import ru.arc.menu.MenuId
import ru.arc.menu.MenuTemplateId
import ru.arc.paper.menu.PaperMenuEntry
import ru.arc.paper.menu.PaperMenuItemFactory
import ru.arc.paper.menu.PaperMenuItemRenderContext

/** An item offset survives the switch between a dialog and a larger chest page. */
internal data class PylonBrowse(val filter: PylonFilter, val query: String, val offset: Int)

/** One invocation of the catalogue. It owns no inventory, payment or research state. */
internal class PylonChestMenu(
    private val player: Player,
    private val source: PylonResearchSource,
    private val navigation: HelpCenterNavigation,
    private val dialog: (PylonBrowse) -> Unit,
    private val guide: (() -> Unit) -> Unit,
    private val search: (PylonBrowse, (PylonBrowse) -> Unit) -> Unit,
    private val inspect: (PylonResearch, PylonItem, () -> Unit) -> Unit,
    private val inspectBasic: (PylonItem, () -> Unit) -> Unit,
    private val study: (PylonResearch, Boolean) -> Unit,
) {
    fun catalog(requested: PylonBrowse) {
        if (navigation.closed || !player.isOnline) return
        val snapshot = source.snapshot(player)
        if (snapshot == null || snapshot.researches.isEmpty()) {
            player.closeInventory()
            ArcMenus.beginDialogFlow(player)
            dialog(requested)
            return
        }
        val filter = if (snapshot.needsProfile) PylonFilter.ALL else requested.filter
        val hits = searchPylon(snapshot, filter, requested.query)
        val basics = PylonRecipeBook.bundled.matchingArticles(filter, requested.query)
        val count = hits.size + basics.size
        val state = requested.copy(filter = filter, offset = requested.offset.coerceIn(0, (count - 1).coerceAtLeast(0)))
        val page = Page(PYLON_CATALOG, count, state.offset)
        val following = when (state.filter) {
            PylonFilter.ALL -> PylonFilter.AVAILABLE
            PylonFilter.AVAILABLE -> PylonFilter.LEARNED
            PylonFilter.LEARNED -> PylonFilter.ALL
        }
        val controls = mapOf(
            "search" to page.action(page.button("search", "query" to queryLabel(state.query)), right = true) { click ->
                if (click == ClickType.RIGHT) catalog(state.copy(query = "", offset = 0))
                else openDialog { search(state, ::catalog) }
            },
            "filter" to if (snapshot.needsProfile) profileGate() else page.action(
                page.button("filter", "selection" to state.filter.label(), "following" to following.label())
            ) { catalog(state.copy(filter = following, offset = 0)) },
            "back" to page.action(page.button("back")) { openDialog { dialog(state) } },
        )
        val entries = (page.start until minOf(page.start + page.size, count)).map { index ->
            val selected = state.copy(offset = index)
            val hit = hits.getOrNull(index)
            if (hit != null) page.action(card(hit, snapshot)) {
                research(selected, hit.research.id, hit.item?.id)
            } else {
                val item = basics[index - hits.size]
                val lore = listOf(text(item.originalName, MUTED), text(if (item.isFluid) "Жидкость" else "Без исследования", GREEN),
                    Component.empty(), hint("Описание и рецепт"))
                page.action(preview(item, item.name, lore, false)) {
                    openDialog { inspectBasic(item) { catalog(selected) } }
                }
            }
        }
        page.open(snapshot, "Pylon · Исследования", "Найдено · $count", controls,
            entries.ifEmpty { listOf(emptyResult(state)) },
            resume = { catalog(state) }, turn = { catalog(state.copy(offset = it)) })
    }

    fun research(state: PylonBrowse, id: String, match: String?, offset: Int? = null) {
        if (navigation.closed || !player.isOnline) return
        val snapshot = source.snapshot(player)
        if (snapshot == null) {
            openDialog { dialog(state) }
            return
        }
        val offer = snapshot.researches.singleOrNull { it.id == id }
        if (offer == null || offer.items.isEmpty()) {
            player.sendMessage(text("Состав технологий изменился. Проверьте каталог.", CORAL))
            catalog(state)
            return
        }
        val items = offer.items
        val selected = items.indexOfFirst { it.id == match }.coerceAtLeast(0)
        val page = Page(PYLON_RESEARCH, items.size, offset ?: selected)
        val resume = { research(state, id, match, page.start) }
        val price = offer.cost
        val balance = pylonPoints(snapshot.points)
        val learn = when {
            snapshot.needsProfile -> profileGate()
            offer.learned -> inert(ArcMenus.item("pylon-done", values("technology" to offer.name)))
            price == null || price < 0 -> inert(ArcMenus.item("pylon-locked",
                values("reason" to "Изучение недоступно", "condition" to "Цена пока неизвестна.", "balance" to balance)))
            price > snapshot.points -> inert(ArcMenus.item("pylon-locked", values(
                "reason" to "Нужно ещё ${pylonPoints(price - snapshot.points)}",
                "condition" to "Цена · ${pylonPoints(price)}", "balance" to balance)))
            else -> page.action(page.button("learn", "technology" to offer.name,
                "price" to pylonPoints(price), "balance" to balance)) {
                study(offer, snapshot.remote)
                resume()
            }
        }
        val summary = "${items.size} ${pylonItemUnit(items.size)}"
        val controls = mapOf(
            "focus" to inert(page.button("focus", "technology" to offer.name,
                "original" to offer.originalName, "summary" to summary)),
            "learn" to learn,
            "back" to page.action(page.button("back")) { catalog(state) },
        )
        val entries = items.drop(page.start).take(page.size).map { item ->
            val lore = buildList {
                if (item.originalName != item.name) add(text(item.originalName, MUTED))
                item.about?.takeIf { it.isNotBlank() }?.let { addAll(description(it)) }
                if (item.id == match) add(text("Совпадение по запросу", GOLD))
                add(Component.empty())
                add(hint("Подробнее в диалоге"))
            }
            page.action(preview(item, item.name, lore, item.id == match)) {
                openDialog { inspect(offer, item, resume) }
            }
        }
        page.open(snapshot, "Pylon · Предметы", summary, controls, entries, resume,
            turn = { research(state, id, match, it) })
    }

    private fun openDialog(show: () -> Unit) {
        player.closeInventory()
        ArcMenus.beginDialogFlow(player)
        show()
    }

    private inner class Page(private val menu: MenuId, count: Int, offset: Int) {
        val size = ArcMenus.current().catalog.require(menu).region(PYLON_ITEMS).size
        private val pages = maxOf(1, (count + size - 1) / size)
        private val index = (offset / size).coerceIn(0, pages - 1)
        val start = index * size
        private val token = navigation.visit(player)

        fun button(id: String, vararg fields: Pair<String, String>) = ArcMenus.item(menu, id, values(*fields))

        fun action(stack: ItemStack, right: Boolean = false, run: (ClickType) -> Unit): PaperMenuEntry {
            val clicks = if (right) setOf(ClickType.LEFT, ClickType.RIGHT) else setOf(ClickType.LEFT)
            return ArcMenus.entryWithContext(stack, acceptedClicks = clicks) { context ->
                val click = context.event.click
                val session = context.session
                navigation.afterClick(player, token) {
                    if (session.isOpen) run(click)
                }
            }
        }

        private fun help(snapshot: PylonSnapshot): ItemStack {
            if (snapshot.needsProfile) return profileItems.create(
                ArcMenus.current().template(MenuTemplateId.of("pylon-help")),
                text("Как получить очки", MINT), listOf(hint("Посмотреть рецепт лупы")),
            )
            val learned = snapshot.researches.count { it.learned }
            val help = button("help", "balance" to pylonPoints(snapshot.points),
                "progress" to "$learned из ${snapshot.researches.size}")
            if (snapshot.remote) help.editMeta { meta ->
                meta.lore(listOf(
                    text("Очки общие для обоих серверов.", MINT),
                    text("Лупа и рецепты /rb — на Survival.", PROSE),
                    Component.empty(),
                ) + meta.lore().orEmpty())
            }
            return help
        }

        fun open(
            snapshot: PylonSnapshot, heading: String, summary: String, controls: Map<String, PaperMenuEntry>,
            entries: List<PaperMenuEntry>, resume: () -> Unit, turn: (Int) -> Unit,
        ) {
            fun arrow(id: String, target: Int) = if (target in 0 until pages) {
                action(button(id)) { turn(target * size) }
            } else inert(ArcMenus.item("pylon-$id-off"))
            val shared = mapOf(
                "help" to action(help(snapshot)) { openDialog { guide(resume) } },
                "previous" to arrow("previous", index - 1),
                "page" to inert(button("page", "page" to (index + 1).toString(),
                    "pages" to pages.toString(), "summary" to summary)),
                "next" to arrow("next", index + 1),
            )
            ArcMenus.open(player, menu, title(heading), controls + shared, mapOf(PYLON_ITEMS to entries))
        }
    }

    private fun profileGate() = inert(profileItems.create(
        ArcMenus.current().template(MenuTemplateId.of("pylon-locked")),
        text("Только просмотр", GOLD), listOf(
            text("Чтобы видеть очки и изучать", PROSE),
            text("технологии, зайдите на Survival.", PROSE),
        ),
    ))

    private fun card(hit: PylonHit, snapshot: PylonSnapshot): ItemStack {
        val research = hit.research
        val learned = !snapshot.needsProfile && research.learned
        val item = hit.item
        val name = item?.name ?: research.name
        val original = item?.originalName ?: research.originalName
        val price = research.cost
        val lore = buildList {
            if (original != name) add(text(original, MUTED))
            if (item != null) add(text("Технология · ${research.name}", MINT))
            val count = research.items.size
            add(text("$count ${pylonItemUnit(count)}", PROSE))
            when {
                learned -> add(text("✔ Изучено", GREEN))
                price == null || price < 0 -> add(text("Изучение недоступно", CORAL))
                else -> {
                    add(text("Цена · ${pylonPoints(price)}", GOLD))
                    if (!snapshot.needsProfile && price > snapshot.points) {
                        add(text("Нужно ещё ${pylonPoints(price - snapshot.points)}", CORAL))
                    }
                }
            }
            add(Component.empty())
            add(hint("Открыть технологию"))
        }
        return preview(item ?: research.items.firstOrNull(), name, lore, learned)
    }

    /** Only carry the visual model. Never put a functional Rebar stack, its PDC or its inventory in a GUI. */
    private fun preview(item: PylonItem?, name: String, lore: List<Component>, glint: Boolean): ItemStack {
        val icon = item?.takeUnless { it.isFluid }?.let { source.preview(player, it.id) }?.takeUnless { it.type.isAir }
        val original = icon?.itemMeta
        val material = icon?.type ?: if (item?.isFluid == true) Material.GLASS_BOTTLE else Material.BOOK
        return ItemStack.of(material).apply {
            editMeta { meta ->
                if (original?.hasItemModel() == true) meta.itemModel = original.itemModel
                if (original != null) meta.setCustomModelDataComponent(original.customModelDataComponent)
                meta.displayName(text(name, MINT))
                meta.lore(lore)
                meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES)
                meta.setEnchantmentGlintOverride(glint)
            }
        }
    }

    private fun emptyResult(state: PylonBrowse): PaperMenuEntry {
        val (reason, suggestion) = when {
            state.filter == PylonFilter.ALL -> "Ничего не найдено" to "Измените запрос."
            state.query.isNotEmpty() -> "Ничего не найдено" to "Измените запрос или фильтр."
            state.filter == PylonFilter.LEARNED -> "Пока ничего не изучено" to "Выберите все технологии."
            else -> "Нет доступных технологий" to "Проверьте очки или смените фильтр."
        }
        return inert(ArcMenus.item("pylon-empty", values("reason" to reason, "suggestion" to suggestion)))
    }

    private fun PylonFilter.label() = when (this) {
        PylonFilter.ALL -> "Все технологии"
        PylonFilter.AVAILABLE -> "Доступные"
        PylonFilter.LEARNED -> "Изученные"
    }

    private fun queryLabel(value: String) = when {
        value.isEmpty() -> "Без запроса"
        value.length <= 30 -> "«$value»"
        else -> "«${value.take(29)}…»"
    }

    private fun description(value: String): List<Component> = buildList {
        var line = ""
        for (word in value.split(' ')) {
            if (line.isNotEmpty() && line.length + word.length >= 36) {
                add(text(line, PROSE))
                line = ""
            }
            line = if (line.isEmpty()) word else "$line $word"
        }
        if (line.isNotEmpty()) add(text(line, PROSE))
    }

    private fun values(vararg fields: Pair<String, String>) =
        PaperMenuItemRenderContext(values = fields.associate { (key, value) -> key to Component.text(value) })

    private fun inert(stack: ItemStack) = ArcMenus.entry(stack, enabled = false)
    private fun hint(label: String) = text("ЛКМ ", 0x92bed8).append(text("· $label", MUTED))
    private fun text(value: String, color: Int): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun title(heading: String): Component {
        val plain = text(heading, 0x20252b)
        val themed = Component.empty().append(COVER).append(text(heading, 0xffdc90))
        return Component.translatable("arc.ui.research.panel", "%s", plain, themed)
    }

    private companion object {
        val profileItems = PaperMenuItemFactory()
        val COVER = Component.text("\uE6D0\uE6D1\uE6D2", NamedTextColor.WHITE)
            .font(Key.key("arc:research")).shadowColor(ShadowColor.none())
        const val MUTED = 0xababab
        const val PROSE = 0xe8dfd2
        const val MINT = 0x85dfc4
        const val GOLD = 0xf4d87a
        const val GREEN = 0x9bd48d
        const val CORAL = 0xff9885
    }
}

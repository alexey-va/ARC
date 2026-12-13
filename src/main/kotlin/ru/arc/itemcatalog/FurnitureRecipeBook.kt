package ru.arc.itemcatalog

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.inventory.ItemStack
import ru.arc.gui.ArcMenuSchema
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperMenuEntry
import ru.arc.paper.menu.PaperMenuItemRenderContext
import ru.arc.util.TextUtil
import ru.arc.weaving.LOOM_ID
import ru.arc.weaving.LoomType

/** Read-only even for operators. A book never shares the grant action of the admin catalog. */
internal class FurnitureRecipeBook(
    private val settings: ItemsCatalogSettings,
    private val snapshot: () -> ItemsCatalogSnapshot?,
    private val item: (String) -> ItemStack?,
    private val parent: (() -> Unit)? = null,
) {
    private enum class Tab(val key: String, val label: String) {
        HOME("home", "Дом"), GARDEN("garden", "Сад"), FABRIC("fabric", "Ткани и детали"),
    }

    fun open(player: Player) = browse(player, Tab.HOME, 0)

    private fun browse(player: Player, selected: Tab, page: Int) {
        val catalog = snapshot() ?: return unavailable(player, settings.loadingMessage)
        val tabs = catalog.furnitureRecipes.entries.asSequence()
            .filter { (_, recipe) -> recipe.allowed(player) }
            .groupBy({ (id, recipe) ->
                when {
                    recipe.machine != null -> Tab.FABRIC
                    id.substringBefore(':') == settings.gardenNamespace -> Tab.GARDEN
                    else -> Tab.HOME
                }
            }, { it.key })
        val tab = selected.takeIf(tabs::containsKey) ?: Tab.entries.firstOrNull(tabs::containsKey)
            ?: return unavailable(player, settings.unavailableMessage)
        val menu = ArcMenuSchema.FURNITURE_BOOK
        val region = ArcMenuSchema.CATALOG_ITEMS
        val capacity = ArcMenus.current().catalog.require(menu).regions.getValue(region).slots.size
        val model = catalogPage(tabs.getValue(tab), page, capacity)
        val controls = buildMap {
            for (choice in Tab.entries) {
                val count = tabs[choice]?.size ?: continue
                val icon = ArcMenus.item(menu, choice.key, values("count" to count))
                icon.editMeta { it.setEnchantmentGlintOverride(choice == tab) }
                put(choice.key, ArcMenus.entry(icon, enabled = choice != tab) { browse(it, choice, 0) })
            }
            if (parent != null) put("back", ArcMenus.entry(ArcMenus.item(menu, "back")) {
                it.closeInventory()
                parent.invoke()
            })
            if (model.page > 0) put("previous", ArcMenus.entry(ArcMenus.item(menu, "previous")) {
                browse(it, tab, model.page - 1)
            })
            if (model.page + 1 < model.pages) put("next", ArcMenus.entry(ArcMenus.item(menu, "next")) {
                browse(it, tab, model.page + 1)
            })
            if (model.pages > 1) put("page", ArcMenus.entry(ArcMenus.item(menu, "page",
                values("page" to model.page + 1, "pages" to model.pages, "shown" to model.entries.size, "total" to model.totalEntries)),
                enabled = false))
        }
        val cards = model.entries.map { id ->
            val stack = resolve(id) ?: return@map missing()
            val recipe = catalog.furnitureRecipes.getValue(id)
            preview(stack, recipe.hint()) { viewer ->
                detail(viewer, id) { browse(viewer, tab, model.page) }
            }
        }
        ArcMenus.open(player, menu, title("Рецепты мебели · " + tab.label), controls, mapOf(region to centered(tab, cards, capacity)))
    }

    private fun FurnitureRecipe.hint() = when (machine) {
        null -> "Посмотреть крафт"
        LOOM_ID -> "Как соткать"
        else -> "Как изготовить"
    }

    private fun centered(tab: Tab, cards: List<PaperMenuEntry>, capacity: Int): List<PaperMenuEntry> {
        if (tab != Tab.FABRIC || capacity != 28) return cards
        val cells = when (cards.size) {
            8 -> listOf(8, 9, 11, 12, 15, 16, 18, 19)
            10 -> listOf(7, 8, 10, 12, 13, 14, 15, 17, 19, 20)
            else -> return cards
        }
        val background = ArcMenus.background(ArcMenuSchema.FURNITURE_BOOK) ?: return cards
        val grid = MutableList(capacity) { ArcMenus.entry(background, enabled = false) }
        cells.forEachIndexed { index, slot -> grid[slot] = cards[index] }
        return grid
    }

    private fun detail(player: Player, id: String, loom: LoomType = LoomType.HOME, back: () -> Unit) {
        val recipes = snapshot()?.furnitureRecipes ?: return unavailable(player, settings.loadingMessage)
        val unit = recipes[id]?.takeIf { it.allowed(player) } ?: return back()
        val selectable = unit.machine == LOOM_ID
        val station = if (selectable) loom else LoomType.byId(unit.machine)
        val recipe = if (station == null) unit else station.forBatch(unit) ?: return back()
        val output = resolve(id) ?: return back()
        output.amount = recipe.amount
        val menu = ArcMenuSchema.FURNITURE_RECIPE
        val weaving = station != null
        if (!weaving && recipe.machine != null) return back()
        val regions = buildMap {
            if (selectable) {
                put(ArcMenuSchema.RECIPE_LOOMS, LoomType.textiles.map { type ->
                    loomChoice(type, type == loom, unit) { detail(it, id, type, back) }
                })
            }
            put(ArcMenuSchema.RECIPE_GRID, if (weaving) weavingGrid(recipe) else List(9) { slot ->
                val key = recipe.slots.getOrNull(slot)
                    ?: return@List ArcMenus.entry(ArcMenus.item("recipe-empty"), enabled = false)
                val stack = resolve(key) ?: return@List missing()
                val subRecipe = recipes[key]
                if (subRecipe?.machine != null && subRecipe.allowed(player)) {
                    preview(stack, subRecipe.hint()) { viewer -> detail(viewer, key) { detail(viewer, id, back = back) } }
                } else ArcMenus.entry(stack, enabled = false)
            })
        }
        val controls = mapOf(
            "back" to ArcMenus.entry(ArcMenus.item(menu, "back")) { back() },
            "station" to ArcMenus.entry(when {
                station == null -> ArcMenus.item("recipe-table")
                selectable -> ArcMenus.item("recipe-loom")
                else -> ArcMenus.item("recipe-workshop", PaperMenuItemRenderContext(values = mapOf(
                    "machine" to Component.text(station.title),
                    "game" to Component.text(station.gameTitle),
                )))
            }, enabled = false),
            "arrow" to ArcMenus.entry(ArcMenus.item(menu, "arrow"), enabled = false),
            "result" to ArcMenus.entry(output, enabled = false),
        )
        ArcMenus.open(player, menu, title(station?.title ?: "Верстак"), controls, regions)
    }

    private fun loomChoice(type: LoomType, selected: Boolean, unit: FurnitureRecipe, action: (Player) -> Unit): PaperMenuEntry {
        val icon = resolve(type.id) ?: return missing()
        val batch = type.forBatch(unit) ?: return missing()
        val text = ArcMenus.item("recipe-loom-choice", PaperMenuItemRenderContext(values = mapOf(
            "machine" to Component.text(type.title),
            "size" to Component.text("${type.width} × ${type.depth} × ${type.height}"),
            "hits" to Component.text(type.goal.toString()), // Compatibility with older operator templates.
            "game" to Component.text(type.gameTitle),
            "amount" to Component.text(batch.amount.toString()),
            "action" to Component.text(if (selected) "Выбран" else "ЛКМ · Показать рецепт"),
        ))).itemMeta
        icon.editMeta {
            it.displayName(text.displayName())
            it.lore(text.lore())
            it.setEnchantmentGlintOverride(selected)
        }
        return ArcMenus.entry(icon, enabled = !selected, acceptedClicks = setOf(ClickType.LEFT), action = action)
    }

    /** Put each material in its own column. A 72-thread batch is shown as 64 + 8. */
    private fun weavingGrid(recipe: FurnitureRecipe): List<PaperMenuEntry> {
        val background = ArcMenus.background(ArcMenuSchema.FURNITURE_RECIPE) ?: ArcMenus.item("recipe-empty")
        val grid = MutableList(9) { ArcMenus.entry(background, enabled = false) }
        for ((index, column) in listOf(0, 2).withIndex()) {
            val key = recipe.slots.getOrNull(index)
            val item = key?.let(::resolve)
            val needed = recipe.costs.getOrNull(index)
            if (item == null || needed == null || needed !in 1..(3 * item.maxStackSize)) {
                grid[column + 3] = missing()
                continue
            }
            var left = needed
            for (row in listOf(1, 0, 2)) {
                val stack = item.clone()
                stack.amount = minOf(left, item.maxStackSize)
                stack.editMeta { meta ->
                    meta.lore(listOf(Component.text("Всего нужно · $needed", TextColor.color(0x92BED8))
                        .decoration(TextDecoration.ITALIC, false)))
                }
                grid[column + 3 * row] = ArcMenus.entry(stack, enabled = false)
                left -= stack.amount
                if (left == 0) break
            }
        }
        return grid
    }

    private fun resolve(id: String): ItemStack? =
        if (':' in id) runCatching { item(id)?.clone() }.getOrNull()
        else Material.matchMaterial(id)?.takeIf { it.isItem && !it.isAir }?.let { ItemStack(it) }

    private fun preview(stack: ItemStack, hint: String, action: (Player) -> Unit): PaperMenuEntry {
        stack.editMeta { meta ->
            val name = meta.displayName() ?: if (meta.hasItemName()) meta.itemName()
                else Component.translatable(stack.type.translationKey())
            meta.displayName(name.decoration(TextDecoration.ITALIC, false))
            meta.lore(listOf(Component.empty(), Component.text("ЛКМ · " + hint, TextColor.color(0x92BED8))
                .decoration(TextDecoration.ITALIC, false)))
        }
        return ArcMenus.entry(stack, acceptedClicks = setOf(ClickType.LEFT), action = action)
    }

    private fun FurnitureRecipe.allowed(player: Player) = permission == null || player.hasPermission(permission)
    private fun title(value: String) = Component.text(value, TextColor.color(0x20252B))
    private fun missing() = ArcMenus.entry(ArcMenus.item("recipe-missing"), enabled = false)
    private fun values(vararg entries: Pair<String, Int>) =
        PaperMenuItemRenderContext(values = entries.associate { (key, value) -> key to Component.text(value.toString()) })

    private fun unavailable(player: Player, message: String) {
        player.sendMessage(TextUtil.mm(message, true))
        parent?.invoke()
    }
}

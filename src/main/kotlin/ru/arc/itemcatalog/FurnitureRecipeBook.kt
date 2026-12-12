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

/** Read-only even for operators. A book never shares the grant action of the admin catalog. */
internal class FurnitureRecipeBook(
    private val settings: ItemsCatalogSettings,
    private val snapshot: () -> ItemsCatalogSnapshot?,
    private val item: (String) -> ItemStack?,
    private val parent: (() -> Unit)? = null,
) {
    private enum class Tab(val key: String, val label: String) {
        HOME("home", "Дом"), GARDEN("garden", "Сад"), FABRIC("fabric", "Ткани"),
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
            preview(stack, if (recipe.machine == null) "Посмотреть крафт" else "Как соткать") { viewer ->
                detail(viewer, id) { browse(viewer, tab, model.page) }
            }
        }
        ArcMenus.open(player, menu, title("Рецепты мебели · " + tab.label), controls, mapOf(region to centered(tab, cards, capacity)))
    }

    private fun centered(tab: Tab, cards: List<PaperMenuEntry>, capacity: Int): List<PaperMenuEntry> {
        if (tab != Tab.FABRIC || cards.size != 8 || capacity != 28) return cards
        val background = ArcMenus.background(ArcMenuSchema.FURNITURE_BOOK) ?: return cards
        val grid = MutableList(capacity) { ArcMenus.entry(background, enabled = false) }
        listOf(8, 9, 11, 12, 15, 16, 18, 19).forEachIndexed { index, slot -> grid[slot] = cards[index] }
        return grid
    }

    private fun detail(player: Player, id: String, back: () -> Unit) {
        val recipes = snapshot()?.furnitureRecipes ?: return unavailable(player, settings.loadingMessage)
        val recipe = recipes[id]?.takeIf { it.allowed(player) } ?: return back()
        val output = resolve(id) ?: return back()
        output.amount = recipe.amount
        val menu = ArcMenuSchema.FURNITURE_RECIPE
        val weaving = recipe.machine != null
        val contents = List(9) { slot ->
            // Weaving is a two-input exchange. Show two counted stacks, never a crafting pattern.
            val index = if (!weaving) slot else when (slot) { 3 -> 0; 5 -> 1; else -> -1 }
            val key = recipe.slots.getOrNull(index) ?: run {
                val filler = if (weaving) ArcMenus.background(menu) else null
                return@List ArcMenus.entry(filler ?: ArcMenus.item("recipe-empty"), enabled = false)
            }
            val stack = resolve(key) ?: return@List missing()
            if (weaving) {
                stack.amount = recipe.costs[index]
                stack.editMeta { meta ->
                    meta.lore(listOf(Component.text("Нужно · " + stack.amount, TextColor.color(0x92BED8))
                        .decoration(TextDecoration.ITALIC, false)))
                }
            }
            if (!weaving && recipes[key]?.machine != null) {
                preview(stack, "Как соткать") { viewer -> detail(viewer, key) { detail(viewer, id, back) } }
            } else ArcMenus.entry(stack, enabled = false)
        }
        val controls = mapOf(
            "back" to ArcMenus.entry(ArcMenus.item(menu, "back")) { back() },
            "station" to ArcMenus.entry(ArcMenus.item(if (weaving) "recipe-loom" else "recipe-table"), enabled = false),
            "arrow" to ArcMenus.entry(ArcMenus.item(menu, "arrow"), enabled = false),
            "result" to ArcMenus.entry(output, enabled = false),
        )
        ArcMenus.open(player, menu, title(if (weaving) "Ткацкий станок" else "Верстак"), controls,
            mapOf(ArcMenuSchema.RECIPE_GRID to contents))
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

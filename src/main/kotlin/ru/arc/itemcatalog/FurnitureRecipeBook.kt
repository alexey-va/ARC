package ru.arc.itemcatalog

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Player
import ru.arc.commands.arc.subcommands.FurnitureSubCommand
import org.bukkit.event.inventory.ClickType
import org.bukkit.inventory.ItemStack
import ru.arc.gui.ArcMenuSchema
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperMenuEntry
import ru.arc.paper.menu.PaperMenuItemRenderContext
import ru.arc.util.TextUtil
import ru.arc.weaving.ASSEMBLY_ID
import ru.arc.weaving.AssemblyPattern
import ru.arc.weaving.Cabinet
import ru.arc.weaving.FurnitureSkill
import ru.arc.weaving.FurnitureSkills
import ru.arc.weaving.LOOM_ID
import ru.arc.weaving.LoomPattern
import ru.arc.weaving.LoomType
import ru.arc.weaving.WorkshopMaterial
import ru.arc.weaving.WorkshopProduct

/** The physical bench owns assembly, the catalog owns issue rights and the forum only presents models. */
internal interface FurnitureDiscussion {
    fun reviews(player: Player, id: String, sample: ItemStack, back: () -> Unit)
    fun ideas(player: Player, back: () -> Unit)
}

internal class FurnitureRecipeBook private constructor(
    private val settings: ItemsCatalogSettings,
    private val snapshot: () -> ItemsCatalogSnapshot?,
    private val item: (String) -> ItemStack?,
    private val start: ((Player, String, FurnitureRecipe) -> Unit)?,
    private val take: ((Player, String) -> Unit)?,
    private val parent: (() -> Unit)?,
    private val discussion: FurnitureDiscussion?,
    private val remote: Boolean,
) {
    constructor(
        settings: ItemsCatalogSettings,
        snapshot: () -> ItemsCatalogSnapshot?,
        item: (String) -> ItemStack?,
        parent: (() -> Unit)? = null,
    ) : this(settings, snapshot, item, null, null, parent, null, false)

    constructor(
        settings: ItemsCatalogSettings,
        snapshot: () -> ItemsCatalogSnapshot?,
        item: (String) -> ItemStack?,
        parent: (() -> Unit)? = null,
        discussion: FurnitureDiscussion?,
    ) : this(settings, snapshot, item, null, null, parent, discussion, false)

    fun openWorkbench(player: Player, take: (Player, String) -> Unit) {
        if (!player.hasPermission(FurnitureSubCommand.ADMIN_PERMISSION)) return
        FurnitureRecipeBook(settings, snapshot, item, null, take, null, discussion, true).open(player)
    }

    fun openAssembly(
        player: Player,
        take: ((Player, String) -> Unit)? = null,
        start: (Player, String, FurnitureRecipe) -> Unit,
    ) = FurnitureRecipeBook(settings, snapshot, item, start, take, null, discussion, false).open(player)

    fun openRecipe(player: Player, id: String) {
        val catalog = snapshot() ?: return unavailable(player, settings.loadingMessage)
        val recipe = catalog.furnitureRecipes[id]?.takeIf { it.allowed(player) } ?: return returnToParent(player)
        val tab = tabFor(id, recipe)
        if (tab == Tab.FABRIC) detail(player, id) { returnToParent(player) }
        else browse(player, tab, 0, focus = id)
    }

    private fun returnToParent(player: Player) {
        if (parent == null) open(player) else {
            player.closeInventory()
            parent.invoke()
        }
    }

    private enum class Tab(val key: String, val label: String) {
        HOME("home", "Дом"), GARDEN("garden", "Сад"), FABRIC("fabric", "Ткани и детали"),
    }

    fun open(player: Player) = browse(player, Tab.HOME, 0)

    private fun tabFor(id: String, recipe: FurnitureRecipe) = when {
        recipe.machine != null && recipe.machine != ASSEMBLY_ID -> Tab.FABRIC
        id.substringBefore(':') == settings.gardenNamespace -> Tab.GARDEN
        else -> Tab.HOME
    }

    private fun browse(player: Player, selected: Tab, page: Int, focus: String? = null) {
        val catalog = snapshot() ?: return unavailable(player, settings.loadingMessage)
        if (remote && !player.hasPermission(FurnitureSubCommand.ADMIN_PERMISSION)) return player.closeInventory()
        val skill = FurnitureSkills.read(player) ?: return loadingSkill(player)
        val tabs = catalog.furnitureRecipes.entries.asSequence()
            .filter { (_, recipe) -> recipe.allowed(player) }
            .groupBy({ (id, recipe) -> tabFor(id, recipe) }, { it.key })
        val tab = selected.takeIf(tabs::containsKey) ?: Tab.entries.firstOrNull(tabs::containsKey)
            ?: return unavailable(player, settings.unavailableMessage)
        val menu = ArcMenuSchema.FURNITURE_BOOK
        val region = ArcMenuSchema.CATALOG_ITEMS
        val capacity = ArcMenus.current().catalog.require(menu).regions.getValue(region).slots.size
        // Preserve the catalog order within each level, including the fixed textile and parts grid.
        val ids = tabs.getValue(tab).sortedBy { FurnitureSkill.requiredLevel(it) }
        val target = focus?.let(ids::indexOf)?.takeIf { it >= 0 }?.div(capacity)
        val model = catalogPage(ids, target ?: page, capacity)
        val creative = player.gameMode == GameMode.CREATIVE
        val controls = buildMap {
            for (choice in Tab.entries) {
                val count = tabs[choice]?.size ?: continue
                val icon = ArcMenus.item(menu, choice.key, values("count" to count))
                icon.editMeta {
                    it.setEnchantmentGlintOverride(choice == tab)
                    if (choice == tab) it.lore(it.lore().orEmpty() + skillLore(skill, tabs, creative))
                }
                put(choice.key, ArcMenus.entry(icon, enabled = choice != tab) { browse(it, choice, 0) })
            }
            if (parent != null) put("back", ArcMenus.entry(ArcMenus.item(menu, "back"), action = ::returnToParent))
            if (discussion != null) {
                put("ideas", ArcMenus.entry(ArcMenus.item(menu, "ideas"), acceptedClicks = setOf(ClickType.LEFT)) {
                    if (remote && !it.hasPermission(FurnitureSubCommand.ADMIN_PERMISSION)) it.closeInventory()
                    else discussion.ideas(it) { browse(it, tab, model.page, focus) }
                })
            }
            if (model.pages > 1) {
                val turn = ArcMenus.item(menu, "next", values("page" to model.page + 1, "pages" to model.pages))
                put("next", ArcMenus.entryWithContext(turn, acceptedClicks = setOf(ClickType.LEFT, ClickType.RIGHT)) { click ->
                    val step = if (click.event.isRightClick) -1 else 1
                    browse(click.player, tab, (model.page + step).mod(model.pages))
                })
            }
        }
        val materials = if (tab == Tab.FABRIC) null else Materials(player, skill, catalog.registryItemIds)
        val cards = model.entries.map { id ->
            val stack = resolve(id) ?: return@map missing()
            val recipe = catalog.furnitureRecipes.getValue(id)
            if (materials != null) {
                materials.card(id, recipe, stack, id == focus) { browse(it, tab, model.page, focus) }
            } else preview(stack, if (recipe.machine == LOOM_ID) "Как соткать" else "Как изготовить") { viewer ->
                detail(viewer, id) { browse(viewer, tab, model.page) }
            }
        }
        val heading = when {
            tab == Tab.FABRIC -> tab.label
            remote -> "Верстак · ${tab.label}"
            start != null -> "Сборка · ${tab.label}"
            else -> "Рецепты мебели · ${tab.label}"
        }
        ArcMenus.open(player, menu, WorkshopBookTitle.render(heading, skill.level, creative), controls,
            mapOf(region to centered(tab, cards, capacity)))
    }

    private fun skillLore(skill: FurnitureSkill, tabs: Map<Tab, List<String>>, creative: Boolean): List<Component> = buildList {
        if (creative) {
            add(Component.empty())
            add(line("Все чертежи открыты", 0xF4CB83))
            add(line("Материалы не нужны", 0x9DDCDF))
            return@buildList
        }
        val next = skill.nextXp
        val xp = if (next == null) "${skill.xp} XP" else "${skill.xp} / $next XP"
        add(Component.empty())
        add(line("Мебельное дело · Ур. ${skill.level}", 0xF4CB83))
        add(line("Опыт · ", 0xB4C4D0).append(line(xp, 0xE2E7EE)))
        add(line("Выход тканей и деталей · ", 0xB4C4D0).append(line("+${skill.bonusPercent}%", 0xA6DC98)))
        add(Component.empty())
        if (next == null) {
            add(line("Максимальный уровень", 0x9DDCDF))
        } else {
            val following = FurnitureSkill(next)
            val unlocked = tabs.entries.sumOf { (tab, ids) ->
                if (tab == Tab.FABRIC) 0 else ids.count { FurnitureSkill.requiredLevel(it) == following.level }
            }
            add(line("До ур. ${following.level} · ещё ${next - skill.xp} XP", 0x9DDCDF))
            if (unlocked > 0) add(line("Новых чертежей · ", 0xB4C4D0).append(line("$unlocked", 0xE2E7EE)))
            add(line("Следующий бонус · ", 0xB4C4D0).append(line("+${following.bonusPercent}%", 0xA6DC98)))
        }
    }

    /** One stock snapshot per page. Shared ingredients are resolved and counted just once. */
    private inner class Materials(
        player: Player, private val skill: FurnitureSkill, private val registry: List<String>,
    ) {
        private val storage = player.inventory.storageContents
        private val creative = player.gameMode == GameMode.CREATIVE
        private val admin = creative && take != null && player.hasPermission(settings.givePermission)
        private val samples = mutableMapOf<String, ItemStack?>()
        private val counts = mutableMapOf<String, Int>()

        fun card(
            id: String, unit: FurnitureRecipe, output: ItemStack, focused: Boolean, refresh: (Player) -> Unit,
        ): PaperMenuEntry {
            val recipe = if (unit.machine == null) unit.copy(machine = ASSEMBLY_ID) else unit
            val pattern = AssemblyPattern.create(id, recipe) { key -> samples.getOrPut(key) { resolve(key) } }
            val amount = pattern?.quantity(skill) ?: 1
            val lines = mutableListOf<Component>(Component.empty())
            Cabinet.byId(id)?.let {
                lines += it.description()
                lines += Component.empty()
            }
            var shortage = false
            if (pattern != null) {
                if (creative) lines += line("Материалы не нужны", 0x9DDCDF)
                if (!creative || start == null && !remote) {
                    val label = if (creative) "В выживании" else "Материалы"
                    lines += line(if (amount > 1) "$label на $amount шт." else label, 0xF4CB83)
                    for (part in pattern.materials) {
                        val have = if (creative) part.need else counts.getOrPut(part.key) { part.count(storage) }
                        val missing = (part.need - have).coerceAtLeast(0)
                        shortage = shortage || missing > 0
                        lines += materialLine(part, missing)
                    }
                }
                lines += Component.empty()
            }
            val locked = !skill.canAssemble(id, creative)
            val guide = start == null || unit.machine == null
            val footer = when {
                pattern == null -> line("Рецепт недоступен", 0xFFA397)
                locked -> line("Мебельное дело · нужен ур. ${FurnitureSkill.requiredLevel(id)}", 0xFFA397)
                guide && (!remote || !creative) -> null
                shortage -> line("Не хватает материалов", 0xFFA397)
                pattern.exchange(storage, output, creative, skill) !is LoomPattern.Exchange.Ready ->
                    line("Нет места в инвентаре", 0xFFA397)
                else -> null
            }
            val canBuild = !guide && footer == null
            val canTake = admin && id in registry && unit.machine == ASSEMBLY_ID && footer == null
            val examine = when {
                discussion == null -> null
                !canBuild -> ClickType.LEFT
                canTake -> ClickType.SHIFT_LEFT
                else -> ClickType.RIGHT
            }
            if (footer != null) lines += footer
            if (guide && !canTake) lines += line("Сборочный верстак · у Макара на спавне", 0x9DDCDF)
            if (canBuild) lines += line("ЛКМ · Начать сборку", 0xA6DC98)
            if (canTake) lines += line("ПКМ · Получить сразу", 0xF4CB83)
            if (examine != null) {
                val key = when (examine) {
                    ClickType.SHIFT_LEFT -> "Shift + ЛКМ"
                    ClickType.RIGHT -> "ПКМ"
                    else -> "ЛКМ"
                }
                lines += line("$key · Осмотр и отзывы", 0xC4A7E7)
            }
            output.amount = amount
            output.editMeta { meta ->
                meta.displayName(displayName(output))
                meta.lore(lines)
                if (focused) meta.setEnchantmentGlintOverride(true)
            }
            val clicks = buildSet {
                if (canBuild) add(ClickType.LEFT)
                if (canTake) add(ClickType.RIGHT)
                if (examine != null) add(examine)
            }
            if (clicks.isEmpty()) return ArcMenus.entry(output, enabled = false)
            return ArcMenus.entryWithContext(output, acceptedClicks = clicks) { click ->
                val viewer = click.player
                if (remote && !viewer.hasPermission(FurnitureSubCommand.ADMIN_PERMISSION)) return@entryWithContext viewer.closeInventory()
                if (snapshot()?.furnitureRecipes?.get(id) != unit || !unit.allowed(viewer)) return@entryWithContext refresh(viewer)
                val result = resolve(id) ?: return@entryWithContext refresh(viewer)
                if (click.event.click == examine && discussion != null) {
                    discussion.reviews(viewer, id, result) { refresh(viewer) }
                    return@entryWithContext
                }
                val current = FurnitureSkills.read(viewer) ?: return@entryWithContext loadingSkill(viewer)
                val bypass = viewer.gameMode == GameMode.CREATIVE
                if (pattern == null || bypass != creative || !current.canAssemble(id, bypass) ||
                    pattern.exchange(viewer.inventory.storageContents, result, bypass, current) !is LoomPattern.Exchange.Ready
                ) return@entryWithContext refresh(viewer)
                if (click.event.click == ClickType.LEFT && canBuild) start(viewer, id, unit)
                else if (click.event.click == ClickType.RIGHT && canTake && viewer.hasPermission(settings.givePermission)) take?.invoke(viewer, id)
                else refresh(viewer)
            }
        }

        private fun materialLine(part: WorkshopMaterial, missing: Int): Component {
            val product = WorkshopProduct.entries.find { it.id == part.key }
            val name = if (product != null) line(product.label, product.tint)
                else displayName(part.sample).colorIfAbsent(TextColor.color(0xE2E7EE))
            val cost = line("${part.need} × ", 0xB4C4D0).append(name)
            return if (missing > 0) cost.append(line("  ·  не хватает $missing", 0xFFA397)) else cost
        }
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
        val skill = FurnitureSkills.read(player) ?: return loadingSkill(player)
        val output = resolve(id) ?: return back()
        val selectable = unit.machine == LOOM_ID
        val station = if (selectable) loom else LoomType.byId(unit.machine) ?: return back()
        val recipe = station.forBatch(unit) ?: return back()
        output.amount = skill.output(id, recipe.amount)
        output.editMeta { it.lore(it.lore().orEmpty() + line("Выход · ${output.amount} шт.", 0xA6DC98)) }
        val menu = ArcMenuSchema.FURNITURE_RECIPE
        val regions = buildMap {
            if (selectable) {
                put(ArcMenuSchema.RECIPE_LOOMS, LoomType.textiles.map { type ->
                    loomChoice(type, type == loom, id, unit, skill) { detail(it, id, type, back) }
                })
            }
            put(ArcMenuSchema.RECIPE_GRID, weavingGrid(recipe))
        }
        val controls = mapOf(
            "back" to ArcMenus.entry(ArcMenus.item(menu, "back")) { back() },
            "station" to ArcMenus.entry(
                if (selectable) ArcMenus.item("recipe-loom")
                else ArcMenus.item("recipe-workshop", PaperMenuItemRenderContext(values = mapOf(
                    "machine" to Component.text(station.title),
                    "game" to Component.text(station.gameTitle),
                ))), enabled = false,
            ),
            "result" to ArcMenus.entry(output, enabled = false),
        )
        ArcMenus.open(player, menu, title(station.title), controls, regions)
    }

    private fun loomChoice(
        type: LoomType, selected: Boolean, id: String, unit: FurnitureRecipe, skill: FurnitureSkill, action: (Player) -> Unit,
    ): PaperMenuEntry {
        val icon = resolve(type.id) ?: return missing()
        val batch = type.forBatch(unit) ?: return missing()
        val text = ArcMenus.item("recipe-loom-choice", PaperMenuItemRenderContext(values = mapOf(
            "machine" to Component.text(type.title),
            "size" to Component.text("${type.width} × ${type.depth} × ${type.height}"),
            "hits" to Component.text(type.goal.toString()), // Compatibility with older operator templates.
            "game" to Component.text(type.gameTitle),
            "amount" to Component.text(skill.output(id, batch.amount).toString()),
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
        if (':' in id) Cabinet.byId(id)?.item() ?: runCatching { item(id)?.clone() }.getOrNull()
        else Material.matchMaterial(id)?.takeIf { it.isItem && !it.isAir }?.let { ItemStack(it) }

    private fun line(text: String, color: Int) =
        Component.text(text, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun displayName(stack: ItemStack): Component {
        val meta = stack.itemMeta
        val name = meta.displayName() ?: if (meta.hasItemName()) meta.itemName()
            else Component.translatable(stack.type.translationKey())
        return name.decoration(TextDecoration.ITALIC, false)
    }

    private fun preview(stack: ItemStack, hint: String, action: (Player) -> Unit): PaperMenuEntry {
        stack.editMeta { meta ->
            meta.displayName(displayName(stack))
            meta.lore(listOf(Component.empty(), line("ЛКМ · $hint", 0x92BED8)))
        }
        return ArcMenus.entry(stack, acceptedClicks = setOf(ClickType.LEFT), action = action)
    }

    private fun title(value: String) = Component.text(value, TextColor.color(0x20252B))
    private fun missing() = ArcMenus.entry(ArcMenus.item("recipe-missing"), enabled = false)
    private fun values(vararg entries: Pair<String, Int>) =
        PaperMenuItemRenderContext(values = entries.associate { (key, value) -> key to Component.text(value.toString()) })

    private fun loadingSkill(player: Player) =
        unavailable(player, "Мебельное дело загружается. Открой книгу ещё раз.")

    private fun unavailable(player: Player, message: String) {
        player.sendMessage(TextUtil.mm(message, true))
        parent?.invoke()
    }
}

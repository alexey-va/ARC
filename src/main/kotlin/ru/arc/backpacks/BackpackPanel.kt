package ru.arc.backpacks

import dev.lone.itemsadder.api.CustomStack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.gui.GuiDefaults
import ru.arc.menu.MenuPageState
import ru.arc.ui.ControlIcons
import ru.arc.util.customModelDataOrNull
import ru.arc.util.withCustomModelData

internal object BackpackPanel {
    const val MAX_CHEST = 54
    const val SETTINGS_SIZE = 27
    private const val PAGE_SIZE = MAX_CHEST - 9
    const val PREVIOUS = PAGE_SIZE
    const val NUMBER = PREVIOUS + 4
    const val NEXT = MAX_CHEST - 1
    val charmSlots = listOf(2, 4, 6)
    val moduleSlots = listOf(1, 3, 5, 7)
    const val RECIPES = 20
    const val STATUS = 22
    const val FILTER = 24
    const val BACK = 18
    const val CHARM_STATUS = 24
    val modes = mapOf(
        20 to BackpackFilterMode.ALLOW,
        22 to BackpackFilterMode.DENY,
        24 to BackpackFilterMode.MATCH_CONTENTS,
    )
    private const val MINT = 0x85dfc4
    private const val GOLD = 0xf4bd6a
    private const val MUTED = 0xb8b8b8
    private val marker = NamespacedKey("arc", "backpack_control")
    private val gap = line("")

    fun isControl(item: ItemStack?) = item != null && !item.isEmpty && item.persistentDataContainer.has(marker)

    fun firstPage(size: Int) = MenuPageState.of(size, if (size <= MAX_CHEST) size else PAGE_SIZE)

    /** One slot map owns rendering, native input checks and the exact range written back on close. */
    fun inputs(kind: BackpackView, page: MenuPageState): List<Int> = when (kind) {
        BackpackView.CARGO -> (0 until minOf(page.pageSize, page.totalItems - page.pageIndex * page.pageSize)).toList()
        BackpackView.CHARMS -> charmSlots
        BackpackView.MODULES -> moduleSlots
        BackpackView.FILTER -> emptyList()
    }

    /** The caller installs real items, including empty slots, after replacing all inactive cells. */
    fun drawCargo(chest: Inventory, page: MenuPageState, cells: Int) {
        if (page.pageCount == 1) return
        val filler = background()
        for (slot in cells until chest.size) chest.setItem(slot, filler)
        chest.setItem(PREVIOUS, arrow(page.displayPage - 1, previous = true, enabled = page.hasPrevious))
        chest.setItem(NUMBER, pageNumber(page))
        chest.setItem(NEXT, arrow(page.displayPage + 1, previous = false, enabled = page.hasNext))
    }

    fun drawCharms(chest: Inventory, worn: Boolean, equipped: Int) {
        frame(chest, charmSlots)
        chest.setItem(RECIPES, control(Material.KNOWLEDGE_BOOK, line("Рецепты чармов", GOLD), charmRecipes))
        val status = when {
            !worn -> line("Наденьте рюкзак для бонусов.", GOLD)
            equipped == 0 -> line("Рюкзак надет. Чармов пока нет.")
            else -> line("Бонусы чармов действуют.", MINT)
        }
        chest.setItem(CHARM_STATUS, control(
            Material.AMETHYST_SHARD, line("Чармы · $equipped/${BackpackCharm.SLOTS}", GOLD),
            listOf(status, gap, line("Положите разные чармы в верхний ряд.")),
        ))
    }

    fun drawModules(chest: Inventory, equipped: Int, mode: BackpackFilterMode, sampleCount: Int) {
        frame(chest, moduleSlots)
        chest.setItem(RECIPES, control(Material.KNOWLEDGE_BOOK, line("Рецепты улучшений", GOLD), moduleRecipes))
        chest.setItem(STATUS, control(
            Material.NETHER_STAR, line("Улучшения · $equipped/${BackpackModuleType.SLOTS}", GOLD),
            listOf(line("Положите модули в верхний ряд."), line("Каждый вид можно установить один раз.")),
        ))
        chest.setItem(FILTER, control(
            Material.SPYGLASS, line("Фильтр автосбора", MINT),
            buildList {
                add(line(mode.label, GOLD))
                if (mode == BackpackFilterMode.ALLOW && sampleCount == 0) {
                    add(line("Список пуст. Автосбор ничего не берёт."))
                }
                add(gap)
                add(action("настроить фильтр"))
            },
        ))
    }

    fun drawFilter(chest: Inventory, mode: BackpackFilterMode, samples: Array<ItemStack?>) {
        frame(chest, emptyList())
        val placeholder = control(
            Material.CYAN_STAINED_GLASS_PANE, line("Место для образца", GOLD),
            listOf(line("Предмет останется у вас."), gap, action("выбрать предмет в инвентаре")),
        )
        samples.forEachIndexed { index, item -> chest.setItem(index, item?.let(::sampleIcon) ?: placeholder) }
        val model = GuiDefaults.BackButton.modelData
        chest.setItem(BACK, control(
            if (model == 0) Material.ARROW else GuiDefaults.BackButton.material,
            line("К улучшениям", MINT), listOf(action("вернуться к модулям")), model,
        ))
        for ((slot, option) in modes) {
            val (icon, description) = when (option) {
                BackpackFilterMode.ALLOW -> Material.LIME_DYE to "Собирать только предметы из списка."
                BackpackFilterMode.DENY -> Material.RED_DYE to "Пропускать предметы из списка."
                BackpackFilterMode.MATCH_CONTENTS -> Material.CHEST to "Собирать то, что уже есть в рюкзаке."
            }
            val selected = option == mode
            val lore = buildList {
                add(line(description))
                if (option == BackpackFilterMode.MATCH_CONTENTS) add(line("Список образцов не используется."))
                else if (samples.all { it == null }) {
                    add(line(if (option == BackpackFilterMode.ALLOW) "Список пуст. Ничего не соберётся."
                        else "Список пуст. Соберётся всё."))
                }
                add(gap)
                add(if (selected) line("Выбрано", MINT) else action("выбрать режим"))
            }
            chest.setItem(slot, control(icon, line(option.label, if (selected) MINT else GOLD), lore, selected = selected))
        }
    }

    // A real item (especially a bundle) must never be exposed in a virtual sample slot.
    private fun sampleIcon(sample: ItemStack): ItemStack {
        val source = sample.itemMeta
        val title = source.displayName() ?: if (source.hasItemName()) source.itemName()
            else Component.translatable(sample.type.translationKey())
        val icon = control(
            Material.PAPER, title.decoration(TextDecoration.ITALIC, false),
            listOf(action("убрать образец")), source.customModelDataOrNull ?: 0,
        )
        check(icon.editMeta { it.itemModel = source.itemModel ?: sample.type.key })
        return icon
    }

    private fun background() = control(GuiDefaults.Background.material, model = GuiDefaults.Background.modelData)

    private fun frame(chest: Inventory, inputs: List<Int>) {
        val filler = background()
        for (slot in 0 until chest.size) if (slot !in inputs) chest.setItem(slot, filler)
    }

    private fun pageNumber(page: MenuPageState): ItemStack {
        // The pack assigns the digits' model IDs. Copy the model only, never the source item's identity.
        val model = if (Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) {
            CustomStack.getInstance("mccomputericons:key_${page.displayPage}")?.itemStack
                ?.takeIf { it.type == Material.PAPER }?.customModelDataOrNull
        } else null
        return control(Material.PAPER, line("Страница ${page.displayPage} из ${page.pageCount}", GOLD), model = model ?: 0)
    }

    private fun arrow(target: Int, previous: Boolean, enabled: Boolean): ItemStack {
        val model = if (previous) GuiDefaults.PrevButton.modelData else GuiDefaults.NextButton.modelData
        val material = when {
            model == 0 -> Material.ARROW
            previous -> GuiDefaults.PrevButton.material
            else -> GuiDefaults.NextButton.material
        }
        val name = if (previous) "Предыдущая страница" else "Следующая страница"
        val hint = when {
            enabled -> action("открыть страницу $target")
            previous -> line("Вы на первой странице.")
            else -> line("Вы на последней странице.")
        }
        return control(material, line(name, if (enabled) MINT else MUTED), listOf(hint), model)
    }

    private val charmRecipes by lazy {
        buildList {
            add(line("Верх и низ — осколки аметиста"))
            add(line("По бокам — золотые слитки"))
            add(line("В центре — предмет из списка"))
            for (charm in BackpackCharm.entries) {
                add(gap)
                add(line(charm.ingredientName, GOLD).append(line(" → ")).append(line(charm.label, MINT)))
                add(line(charm.effect, 0xe8dfd2))
            }
        }
    }

    private val moduleRecipes by lazy {
        buildList {
            add(line("По углам — железные слитки"))
            add(line("Сверху и снизу — редстоун"))
            add(line("По бокам — кожа"))
            add(line("В центре — предмет из списка"))
            for (module in BackpackModuleType.entries) {
                add(gap)
                add(line(module.ingredientName, GOLD).append(line(" → ")).append(line(module.label, MINT)))
                add(line(module.effect, 0xe8dfd2))
            }
        }
    }

    private fun line(text: String, color: Int = MUTED) =
        Component.text(text, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun action(text: String) = ControlIcons.render(backpackGesture("ЛКМ", "— $text"))

    private fun control(
        icon: Material,
        name: Component? = null,
        lore: List<Component> = emptyList(),
        model: Int = 0,
        selected: Boolean = false,
    ): ItemStack {
        val item = ItemStack(icon)
        if (model != 0) item.withCustomModelData(model)
        check(item.editMeta { meta ->
            meta.setMaxStackSize(1)
            meta.persistentDataContainer.set(marker, PersistentDataType.BYTE, 1)
            if (name == null) meta.isHideTooltip = true else meta.displayName(name)
            if (selected) meta.setEnchantmentGlintOverride(true)
            if (lore.isNotEmpty()) meta.lore(listOf(gap) + lore)
        })
        return item
    }
}

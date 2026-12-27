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
    const val PREVIOUS = 0
    const val CARGO = 3
    const val CHARMS = 5
    const val NEXT = 8
    private const val CENTER = 4
    private const val MINT = 0x85dfc4
    private const val GOLD = 0xf4bd6a
    private const val MUTED = 0xb8b8b8
    private val marker = NamespacedKey("arc", "backpack_control")
    private val gap = line("")

    fun isControl(item: ItemStack?) = item != null && !item.isEmpty && item.persistentDataContainer.has(marker)

    fun charmSlots(chest: Inventory): List<Int> {
        val row = (chest.size / 9 - 2) / 2
        return List(BackpackCharm.SLOTS) { row * 9 + 2 + it * 2 }
    }

    /** The session owns the native cargo and charm cells, including their empty state. */
    fun draw(chest: Inventory, page: MenuPageState, charms: Boolean, worn: Boolean, equipped: Int) {
        val bar = chest.size - 9
        val background = control(GuiDefaults.Background.material, model = GuiDefaults.Background.modelData)
        if (charms) {
            val sockets = charmSlots(chest)
            for (slot in 0 until bar) if (slot !in sockets) chest.setItem(slot, background)
        }
        for (column in 0..8) {
            val item = when (column) {
                PREVIOUS -> if (!charms && page.hasPrevious) arrow(page.displayPage - 1, previous = true) else background
                NEXT -> if (!charms && page.hasNext) arrow(page.displayPage + 1, previous = false) else background
                CARGO -> control(
                    Material.BUNDLE, line("Вещи · ${page.displayPage}/${page.pageCount}", GOLD),
                    if (charms) listOf(action("вернуться к вещам")) else emptyList(), selected = !charms,
                )
                CHARMS -> control(
                    Material.AMETHYST_SHARD, line("Чармы · $equipped/${BackpackCharm.SLOTS}", GOLD),
                    charmLore(charms, worn, equipped), selected = charms,
                )
                CENTER -> when {
                    charms -> control(Material.KNOWLEDGE_BOOK, line("Рецепты чармов на верстаке", GOLD), recipes)
                    page.pageCount > 1 -> pageNumber(page)
                    else -> background
                }
                else -> background
            }
            chest.setItem(bar + column, item)
        }
    }

    private fun pageNumber(page: MenuPageState): ItemStack {
        // The pack assigns the digits' model IDs. Copy the model only, never the source item's identity.
        val model = if (Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) {
            CustomStack.getInstance("mccomputericons:key_${page.displayPage}")?.itemStack
                ?.takeIf { it.type == Material.PAPER }?.customModelDataOrNull
        } else null
        return control(Material.PAPER, line("Страница ${page.displayPage} из ${page.pageCount}", GOLD), model = model ?: 0)
    }

    private fun arrow(target: Int, previous: Boolean): ItemStack {
        val model = if (previous) GuiDefaults.PrevButton.modelData else GuiDefaults.NextButton.modelData
        val material = when {
            model == 0 -> Material.ARROW
            previous -> GuiDefaults.PrevButton.material
            else -> GuiDefaults.NextButton.material
        }
        val name = if (previous) "Предыдущая страница" else "Следующая страница"
        return control(material, line(name, MINT), listOf(action("открыть страницу $target")), model)
    }

    private fun charmLore(charms: Boolean, worn: Boolean, equipped: Int) = buildList {
        add(when {
            !worn -> line("Наденьте рюкзак для бонусов.", GOLD)
            equipped == 0 -> line("Рюкзак надет. Чармов пока нет.")
            else -> line("Бонусы чармов действуют.", MINT)
        })
        add(gap)
        if (charms) {
            add(line("Чармы не должны повторяться."))
            add(line("Рецепты есть в книге."))
        } else add(action("открыть чармы и рецепты"))
    }

    private val recipes by lazy {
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
        // A real bundle would add a capacity tooltip and accept native bundle interactions.
        val item = ItemStack(if (icon == Material.BUNDLE) Material.PAPER else icon)
        if (model != 0) item.withCustomModelData(model)
        check(item.editMeta { meta ->
            if (icon == Material.BUNDLE) meta.itemModel = icon.key
            meta.setMaxStackSize(1)
            meta.persistentDataContainer.set(marker, PersistentDataType.BYTE, 1)
            if (name == null) meta.isHideTooltip = true else meta.displayName(name)
            if (selected) meta.setEnchantmentGlintOverride(true)
            if (lore.isNotEmpty()) meta.lore(listOf(gap) + lore)
        })
        return item
    }
}

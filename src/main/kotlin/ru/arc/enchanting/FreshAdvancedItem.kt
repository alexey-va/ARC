package ru.arc.enchanting

import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.inventory.ItemStack
import ru.arc.ui.ControlIcons

/** Format the provider's just-created item once, retaining its exact roll and native wording. */
internal fun presentFreshAdvancedItem(source: ItemStack, group: String?): ItemStack {
    val result = source.clone()
    result.editMeta { meta ->
        meta.displayName()?.let { meta.displayName(it.decoration(TextDecoration.ITALIC, false)) }
        meta.lore()?.let { rows ->
            meta.lore(rows.map { ControlIcons.bindMouseHint(it).decoration(TextDecoration.ITALIC, false) })
        }
    }
    advancedTooltip(group, source.getData(DataComponentTypes.TOOLTIP_STYLE))?.let {
        result.setData(DataComponentTypes.TOOLTIP_STYLE, it)
    }
    return result
}

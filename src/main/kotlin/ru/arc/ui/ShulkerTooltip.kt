package ru.arc.ui

import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.ItemLore
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/** Only used for a detached outbound stack. Slot contents and click handling stay native. */
internal object ShulkerTooltip {
    val marker = NamespacedKey("arc", "shulker_preview")
    private val label = TextColor.color(0xb8b8b8)
    private val value = TextColor.color(0x66e0e5)

    fun line(occupied: Int): Component = Component.text("Занято ", label)
        .decoration(TextDecoration.ITALIC, false)
        .append(Component.text("$occupied из 27", value))
        .append(Component.text(" ячеек", label))

    fun project(source: ItemStack, occupied: Int): ItemStack? {
        if (occupied == 0 || !source.type.name.endsWith("SHULKER_BOX")) return null
        val copy = source.clone()
        copy.resetData(DataComponentTypes.CONTAINER)
        copy.editPersistentDataContainer { it.set(marker, PersistentDataType.BYTE, 1.toByte()) }
        val display = source.getData(DataComponentTypes.TOOLTIP_DISPLAY)
        if (display?.hideTooltip() == true || display?.hiddenComponents()?.contains(DataComponentTypes.CONTAINER) == true) {
            return copy
        }
        val lore = source.getData(DataComponentTypes.LORE)?.lines().orEmpty()
        if (lore.size <= 254 && display?.hiddenComponents()?.contains(DataComponentTypes.LORE) != true) {
            copy.setData(DataComponentTypes.LORE, ItemLore.lore(lore + Component.empty().decoration(TextDecoration.ITALIC, false) + line(occupied)))
        }
        return copy
    }
}

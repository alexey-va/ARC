package ru.arc.garden

import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.CompoundBinaryTag
import net.kyori.adventure.nbt.IntBinaryTag
import net.kyori.adventure.nbt.TagStringIO
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.text.LocalizedMiniMessage
import java.io.IOException

internal enum class GardenWaterCan(val id: String, val capacity: Int, val width: Int, val length: Int) {
    COPPER("watering_can_1", 3, 1, 1),
    STEEL("watering_can_2", 4, 1, 3),
    GOLD("watering_can_3", 5, 2, 2),
    IRIDIUM("watering_can_4", 3, 3, 2);

    /** The clicked cell is the near end. For an even width, the side follows the player's aim. */
    fun neighbours(yaw: Float, visit: (dx: Int, dz: Int) -> Unit) {
        val sector = ((yaw + 180f) / 45f).toInt()
        val (forwardX, forwardZ) = when (sector) {
            0, 7 -> 0 to -1
            1, 2 -> 1 to 0
            3, 4 -> 0 to 1
            5, 6 -> -1 to 0
            else -> return
        }
        val side = if (sector % 2 == 0) 1 else -1
        repeat(width) { column ->
            val across = (column - (width - 1) / 2) * side
            repeat(length) { along ->
                if (along != 0 || across != 0) {
                    visit(forwardX * along - forwardZ * across, forwardZ * along + forwardX * across)
                }
            }
        }
    }

    /** An explicit zero takes precedence over the old tag, including after an inventory round trip. */
    fun read(stack: ItemStack): Int? {
        val meta = stack.itemMeta
        val data = meta.persistentDataContainer
        if (data.has(WATER)) {
            if (!data.has(WATER, PersistentDataType.INTEGER)) return null
            return data.get(WATER, PersistentDataType.INTEGER)?.takeIf { it in 0..capacity }
        }
        return if (stack.hasItemMeta()) legacyWater(meta.asString) else 0
    }

    // Paper exposes custom_data in the component patch but not through the PDC view.
    // Read it once on first use. Never infer a balance from user-editable names or lore.
    internal fun legacyWater(components: String): Int? {
        if ("CustomCrops" !in components) return 0
        val patch = try {
            PATCH_READER.asCompound(components)
        } catch (_: IOException) {
            return null
        }
        val group = patch.getCompound("minecraft:custom_data")["CustomCrops"] ?: return 0
        if (group !is CompoundBinaryTag) return null
        val old = group["water"] ?: return 0
        return (old as? IntBinaryTag)?.value()?.takeIf { it in 0..capacity }
    }

    fun update(stack: ItemStack, water: Int, messages: LocalizedMiniMessage): ItemStack {
        require(water in 0..capacity)
        val area = messages.render("water-area", values = mapOf("area" to Component.text("${width}×${length}")))
        val refill = messages.render("water-refill", values = mapOf("rmb" to RMB))
        val lore = listOf(Component.empty(), area, bar(water, capacity), Component.empty(), refill)
        return stack.clone().apply {
            val meta = itemMeta
            meta.persistentDataContainer.set(WATER, PersistentDataType.INTEGER, water)
            meta.lore(lore.map { it.decoration(TextDecoration.ITALIC, false) })
            itemMeta = meta
        }
    }

    companion object {
        private val WATER = NamespacedKey("arcgarden", "water")
        private val PATCH_READER = TagStringIO.builder().acceptHeterogeneousLists(true).build()
        val RMB = Component.translatable("arc.ui.control.rmb", "ПКМ", Component.text('\uE53C', NamedTextColor.WHITE)
            .font(Style.DEFAULT_FONT).decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false))

        fun find(itemId: String?): GardenWaterCan? {
            val id = itemId?.removePrefix("customcrops:") ?: return null
            return entries.firstOrNull { it.id == id }
        }

        fun glyph(value: String) = Component.text(value, NamedTextColor.WHITE)
            .font(Key.key("customcrops:default"))
            .decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false)

        fun bar(water: Int, capacity: Int): Component = glyph(buildString {
            append('\uB002')
            repeat(capacity) { append('\uB001').append(if (it < water) '\uB003' else '\uB004') }
            append("\uB001\uB005")
        })
    }
}

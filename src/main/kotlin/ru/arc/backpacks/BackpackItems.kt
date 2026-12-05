package ru.arc.backpacks

import dev.lone.itemsadder.api.CustomStack
import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

internal enum class BackpackDesign(val id: String, val item: String, val label: String) {
    BEAR("bear", "bear_set:backpack", "Медвежонок"),
    CAT("cat", "littlecatset:littlecat_backpack", "Котёнок"),
    PUMPKIN("pumpkin", "halloween23:pumpkin_warlock_backpack", "Тыква со сладостями"),
    GOTHIC("gothic", "halloween23:undertaker_backpack", "Готический"),
}

internal enum class BackpackTier(val label: String, val size: Int, val leather: Int, val iron: Int) {
    ONE("I", 9, 0, 0),
    TWO("II", 18, 8, 4),
    THREE("III", 27, 16, 8),
    ;

    fun next() = entries.getOrNull(ordinal + 1)
}

internal data class BackpackKind(val design: BackpackDesign, val tier: BackpackTier)

/** Only the functional copy has these tags. A model or cosmetic with the same ItemsAdder ID stays cosmetic. */
internal class BackpackItems(
    private val resolveModel: (String) -> ItemStack? = { CustomStack.getInstance(it)?.itemStack },
) {
    fun model(design: BackpackDesign): ItemStack? = resolveModel(design.item)?.clone()

    fun isBackpack(item: ItemStack?): Boolean = item?.persistentDataContainer?.has(DESIGN) == true

    fun kind(item: ItemStack?): BackpackKind? {
        if (item == null || item.amount != 1 || item.type != Material.PAPER) return null
        val data = item.persistentDataContainer
        val style = data.get(DESIGN, PersistentDataType.STRING) ?: return null
        val design = BackpackDesign.entries.firstOrNull { it.id == style } ?: return null
        val tier = BackpackTier.entries.getOrNull(data.get(TIER, PersistentDataType.INTEGER) ?: return null) ?: return null
        return BackpackKind(design, tier)
    }

    fun create(kind: BackpackKind, contents: Array<ItemStack?> = arrayOfNulls(kind.tier.size)): ItemStack? {
        val item = model(kind.design)?.takeIf { it.type == Material.PAPER } ?: return null
        item.amount = 1
        check(item.editMeta { meta ->
            meta.setMaxStackSize(1)
            meta.displayName(name(kind))
            meta.lore(listOf(
                Component.empty().decoration(TextDecoration.ITALIC, false),
                Component.text("Вместимость ", NamedTextColor.GRAY)
                    .append(Component.text("${kind.tier.size} ячеек", NamedTextColor.AQUA))
                    .decoration(TextDecoration.ITALIC, false),
                Component.empty().decoration(TextDecoration.ITALIC, false),
                Component.text("ПКМ в воздухе — снаряжение", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Shift + ПКМ по земле — поставить", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
            ))
        })
        check(item.editPersistentDataContainer { data ->
            data.set(DESIGN, PersistentDataType.STRING, kind.design.id)
            data.set(TIER, PersistentDataType.INTEGER, kind.tier.ordinal)
        })
        return withContents(item, contents)
    }

    fun name(kind: BackpackKind): Component =
        Component.text("Рюкзак ${kind.tier.label} · ${kind.design.label}", NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false)

    fun contents(item: ItemStack, kind: BackpackKind): Array<ItemStack?> {
        val data = item.persistentDataContainer
        if (!data.has(CONTENTS)) return arrayOfNulls(kind.tier.size)
        val serialized = checkNotNull(data.get(CONTENTS, PersistentDataType.BYTE_ARRAY)) { "Invalid backpack data tag" }
        validateBackpackItemFrame(serialized, kind.tier.size, MAX_CONTENT_BYTES)
        val items = ItemStack.deserializeItemsFromBytes(serialized)
        require(items.size == kind.tier.size) { "Backpack capacity mismatch" }
        return Array(items.size) { slot -> items[slot].takeUnless(ItemStack::isEmpty) }
    }

    fun withContents(item: ItemStack, contents: Array<ItemStack?>): ItemStack {
        require(contents.size == kind(item)?.tier?.size) { "Backpack capacity mismatch" }
        val serialized = if (contents.any { it != null && !it.isEmpty }) {
            ItemStack.serializeItemsAsBytes(contents).also { require(it.size <= MAX_CONTENT_BYTES) }
        } else null
        return item.clone().also { copy ->
            check(copy.editPersistentDataContainer { data ->
                if (serialized == null) data.remove(CONTENTS)
                else data.set(CONTENTS, PersistentDataType.BYTE_ARRAY, serialized)
            })
        }
    }

    fun canDeposit(item: ItemStack): Boolean {
        if (item.isEmpty || item.amount !in 1..item.maxStackSize || isBackpack(item)) return false
        if (item.type.name.endsWith("SHULKER_BOX") || item.type.name.endsWith("BUNDLE")) return false
        if (item.hasData(DataComponentTypes.CONTAINER) || item.hasData(DataComponentTypes.BUNDLE_CONTENTS)) return false
        return runCatching { item.serializeAsBytes().size <= MAX_ITEM_BYTES }.getOrDefault(false)
    }

    companion object {
        private val DESIGN = NamespacedKey("arc", "wearable_backpack_design")
        private val TIER = NamespacedKey("arc", "wearable_backpack_tier")
        private val CONTENTS = NamespacedKey("arc", "wearable_backpack_contents_v1")
        private const val MAX_ITEM_BYTES = 12 * 1024
        const val MAX_CONTENT_BYTES = 512 * 1024
    }
}

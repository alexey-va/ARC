package ru.arc.backpacks

import dev.lone.itemsadder.api.CustomStack
import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataType
import ru.arc.graves.NativeGraveRecord
import ru.arc.ui.ControlIcons
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class BackpackDesign(val id: String, val item: String, val label: String, val rollsUpright: Boolean = false) {
    BEAR("bear", "bear_set:backpack", "Медвежонок"),
    CAT("cat", "littlecatset:littlecat_backpack", "Котёнок"),
    PUMPKIN("pumpkin", "halloween23:pumpkin_warlock_backpack", "Тыква со сладостями"),
    GOTHIC("gothic", "halloween23:undertaker_backpack", "Готический"),
    LEATHER("leather", "arc:leather_rucksack", "Кожаный"),
    HIKER("hiker", "arc:hiker_backpack", "Походный"),
    EXPRESS("express", "arc:express_backpack", "Курьер"),
    PIZZA("pizza", "arc:pizza_backpack", "Доставка пиццы"),
    MIMIC("mimic", "arc:mimic_backpack", "Мимик", rollsUpright = true),
    AQUARIUM("aquarium", "arc:aquarium_backpack", "Аквариум", rollsUpright = true),
    SNAIL("snail", "arc:snail_backpack", "Улитка", rollsUpright = true),
    MINECART("minecart", "arc:minecart_backpack", "Вагонетка", rollsUpright = true),
    PORTAL("portal", "arc:portal_backpack", "Карманный портал"),
    COTTAGE("cottage", "arc:cottage_backpack", "Мини-домик"),
    SCHOOL("school", "arc:school_backpack", "Школьный"),
    TACTICAL("tactical", "arc:tactical_backpack", "Тактический"),
    SUITCASE("suitcase", "arc:suitcase_backpack", "Чемодан", rollsUpright = true),
    COSMOS("cosmos", "arc:cosmos_backpack", "Космический"),
    GROCERIES("groceries", "arc:groceries_backpack", "Пакет с продуктами", rollsUpright = true),
    CARRIER("carrier", "arc:carrier_backpack", "Переноска с котом", rollsUpright = true),
    LUMBER("lumber", "arc:lumber_backpack", "Лесоруб"),
    HARVEST("harvest", "arc:harvest_backpack", "Фермер"),
    ENCHANTER("enchanter", "arc:enchanter_backpack", "Зачарователь"),
    OUTBREAK("outbreak", "arc:outbreak_backpack", "Апокалипсис"),
    WAYSTONE("waystone", "arc:waystone_backpack", "Путевой камень"),
    HIVE("hive", "arc:hive_backpack", "Улей"),
    SAMOKAT("samokat", "arc:samokat_backpack", "Самокат"),
    WILDBERRIES("wildberries", "arc:wildberries_backpack", "Wildberries"),
    OZON("ozon", "arc:ozon_backpack", "Ozon"),
    CDEK("cdek", "arc:cdek_backpack", "СДЭК"),
    TAXI("taxi", "arc:taxi_backpack", "Такси"),
    MEDIC("medic", "arc:medic_backpack", "Скорая помощь"),
    IKEA("ikea", "arc:ikea_backpack", "IKEA", rollsUpright = true),
    SHUTTLE("shuttle", "arc:shuttle_backpack", "Челнок", rollsUpright = true),
    PARCEL("parcel", "arc:parcel_backpack", "Посылка", rollsUpright = true),
    ADIDAS("adidas", "arc:adidas_backpack", "Adidas"),
    DODO("dodo", "arc:dodo_backpack", "Додо"),
    POSTMAN("postman", "arc:postman_backpack", "Почтальон"),
    ENDER_DELIVERY("ender_delivery", "arc:ender_delivery_backpack", "Эндер Доставка"),
    CREEPER_MARKET("creeper_market", "arc:creeper_market_backpack", "Крипер Маркет"),
    END_POST("end_post", "arc:end_post_backpack", "Почта Края"),
}

internal enum class BackpackTier(val label: String, val size: Int, val leather: Int, val iron: Int) {
    ONE("I", 9, 0, 0),
    TWO("II", 18, 8, 4),
    THREE("III", 27, 16, 8),
    FOUR("IV", 54, 32, 16),
    FIVE("V", 81, 48, 24),
    SIX("VI", 108, 64, 32),
    ;

    fun next() = entries.getOrNull(ordinal + 1)
    val capacity: String get() = backpackCapacity(size)
    val upgradeTarget: String get() = if (size % 10 == 1 && size % 100 != 11) "до $size ячейки" else "до $size ячеек"
}

internal fun backpackCapacity(size: Int) = when (size % 100) {
    in 11..14 -> "$size ячеек"
    else -> when (size % 10) {
        1 -> "$size ячейка"
        2, 3, 4 -> "$size ячейки"
        else -> "$size ячеек"
    }
}

internal class BackpackLoadout(
    val cargo: Array<ItemStack?>,
    val charms: Array<ItemStack?> = arrayOfNulls(BackpackCharm.SLOTS),
    val modules: Array<ItemStack?> = arrayOfNulls(BackpackModuleType.SLOTS),
    val samples: Array<ItemStack?> = arrayOfNulls(BackpackFilterMode.SAMPLES),
    val mode: BackpackFilterMode = BackpackFilterMode.ALLOW,
    val envelopeBytes: Long = 0,
)

internal data class BackpackKind(val design: BackpackDesign, val tier: BackpackTier)

internal fun backpackGesture(keys: String, action: String): Component =
    Component.text(keys, TextColor.color(0x85dfc4)).append(Component.text(" $action", TextColor.color(0xe8dfd2)))
        .decoration(TextDecoration.ITALIC, false)

/** Only the functional copy has these tags. A model or cosmetic with the same ItemsAdder ID stays cosmetic. */
internal class BackpackItems(
    private val resolveModel: (String) -> ItemStack? = { CustomStack.getInstance(it)?.itemStack },
) {
    fun available(design: BackpackDesign): Boolean = resolveModel(design.item)?.type == Material.PAPER

    fun model(design: BackpackDesign): ItemStack? = resolveModel(design.item)?.clone()

    fun wornModel(design: BackpackDesign, position: BackpackPosition): ItemStack? =
        displayModel(design, position, false)

    // A display copy carries no inventory. The real pack never receives a temporary model key.
    fun displayModel(design: BackpackDesign, position: BackpackPosition, open: Boolean): ItemStack? = model(design)?.apply {
        val showJaw = open && design == BackpackDesign.MIMIC
        val id = if (showJaw) "mimic_open" else design.id
        val folder = when (position) {
            BackpackPosition.TRAIL -> if (design.rollsUpright) "trail/" else "head/"
            BackpackPosition.HEAD -> "head/"
            else -> if (showJaw) "" else return@apply
        }
        setData(DataComponentTypes.ITEM_MODEL, Key.key("arc", "backpacks/$folder$id"))
    }

    fun isBackpack(item: ItemStack?): Boolean = hasBackpackTag(item)

    fun starter(
        contents: List<ItemStack> = emptyList(),
        preview: Boolean = false,
        design: BackpackDesign = BackpackDesign.BEAR,
    ): ItemStack? {
        val kind = BackpackKind(design, BackpackTier.ONE)
        if (contents.size > kind.tier.size || !contents.all(::canDeposit)) return null
        if (preview) return model(kind.design)?.takeIf { it.type == Material.PAPER && !isBackpack(it) }
        return create(kind, Array(kind.tier.size) { contents.getOrNull(it) })
    }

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
                    .append(Component.text(kind.tier.capacity, NamedTextColor.AQUA))
                    .decoration(TextDecoration.ITALIC, false),
                Component.empty().decoration(TextDecoration.ITALIC, false),
                MENU_HELD,
                OPEN_HELD,
                PLACE_HELD,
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

    /** Replace only the old stock placement line, keeping custom lore and the original item. */
    fun refreshPlacementHint(item: ItemStack) {
        val lore = item.itemMeta.lore()?.toMutableList() ?: return
        val index = lore.indexOf(LEGACY_PLACE_HELD)
        if (index < 0) return
        lore[index] = PLACE_HELD
        check(item.editMeta { it.lore(lore) })
    }

    fun inventoryTitle(kind: BackpackKind): Component =
        Component.text("Рюкзак ${kind.tier.label} · ${kind.tier.capacity}", TextColor.color(0x20252b))

    /** Recheck the exact copy after the modal choice. A changed hotbar or payload invalidates the action. */
    fun redesignHeld(inventory: PlayerInventory, slot: Int, expected: ItemStack, design: BackpackDesign): Boolean {
        if (inventory.heldItemSlot != slot) return false
        val stack = inventory.getItem(slot)?.takeIf { it == expected } ?: return false
        val kind = kind(stack) ?: return false
        val updated = remodel(stack, kind.copy(design = design)) ?: return false
        inventory.setItem(slot, updated)
        return true
    }

    /** Rebuild the model without dropping sockets or the checked-out ground position. */
    fun remodel(item: ItemStack, target: BackpackKind): ItemStack? {
        val source = requireNotNull(kind(item))
        require(target.tier.size >= source.tier.size)
        val cargo = contents(item, source).copyOf(target.tier.size)
        val updated = create(target, cargo) ?: return null
        saveCharms(updated, charms(item))
        saveModules(updated, modules(item))
        saveFilter(updated, filterMode(item), samples(item))
        BackpackPlacement.copyMark(item, updated)
        return updated
    }

    fun loadout(item: ItemStack, kind: BackpackKind): BackpackLoadout {
        val cargo = contents(item, kind)
        val charms = charms(item)
        val modules = modules(item)
        val samples = samples(item)
        val mode = filterMode(item)
        val data = item.persistentDataContainer
        val compartmentBytes = PAYLOAD_TAGS.sumOf { data.get(it, PersistentDataType.BYTE_ARRAY)?.size ?: 0 }
        val envelopeBytes = (uncompressedSize(item.serializeAsBytes()) - compartmentBytes).coerceAtLeast(0)
        return BackpackLoadout(cargo, charms, modules, samples, mode, envelopeBytes)
    }

    fun modules(item: ItemStack): Array<ItemStack?> =
        readSlots(item, MODULES, BackpackModuleType.SLOTS, MAX_MODULE_BYTES).also(::validateModules)

    fun samples(item: ItemStack): Array<ItemStack?> =
        readSlots(item, SAMPLES, BackpackFilterMode.SAMPLES, MAX_SAMPLE_BYTES).also(::validateSamples)

    fun filterMode(item: ItemStack): BackpackFilterMode {
        val data = item.persistentDataContainer
        if (!data.has(FILTER_MODE)) return BackpackFilterMode.ALLOW
        return BackpackFilterMode.valueOf(checkNotNull(data.get(FILTER_MODE, PersistentDataType.STRING)))
    }

    private fun validateModules(modules: Array<ItemStack?>) {
        require(modules.size == BackpackModuleType.SLOTS)
        val installed = mutableSetOf<BackpackModuleType>()
        for (stack in modules) {
            if (stack == null || stack.isEmpty) continue
            require(installed.add(requireNotNull(BackpackModuleType.of(stack)))) { "Duplicate backpack module" }
        }
    }

    private fun validateSamples(samples: Array<ItemStack?>) {
        require(samples.size == BackpackFilterMode.SAMPLES)
        for (stack in samples) {
            if (stack == null || stack.isEmpty) continue
            require(stack.amount == 1 && !isBackpack(stack) && !BackpackPanel.isControl(stack) && canDeposit(stack)) {
                "Invalid backpack filter sample"
            }
        }
    }

    fun saveModules(item: ItemStack, modules: Array<ItemStack?>) {
        validateModules(modules)
        saveSlots(item, MODULES, modules, MAX_MODULE_BYTES)
    }

    fun saveFilter(item: ItemStack, mode: BackpackFilterMode, samples: Array<ItemStack?>) {
        validateSamples(samples)
        saveSlots(item, SAMPLES, samples, MAX_SAMPLE_BYTES)
        check(item.editPersistentDataContainer { data ->
            if (mode == BackpackFilterMode.ALLOW) data.remove(FILTER_MODE)
            else data.set(FILTER_MODE, PersistentDataType.STRING, mode.name)
        })
    }

    fun contents(item: ItemStack, kind: BackpackKind): Array<ItemStack?> =
        readSlots(item, CONTENTS, kind.tier.size, MAX_CONTENT_BYTES)

    fun charms(item: ItemStack): Array<ItemStack?> =
        readSlots(item, CHARMS, BackpackCharm.SLOTS, MAX_CHARM_BYTES).also(::validateCharms)

    private fun readSlots(item: ItemStack, key: NamespacedKey, size: Int, limit: Int): Array<ItemStack?> {
        val data = item.persistentDataContainer
        if (!data.has(key)) return arrayOfNulls(size)
        val serialized = checkNotNull(data.get(key, PersistentDataType.BYTE_ARRAY)) { "Invalid backpack data tag" }
        validateBackpackItemFrame(serialized, size, limit)
        val items = ItemStack.deserializeItemsFromBytes(serialized)
        require(items.size == size) { "Backpack capacity mismatch" }
        return Array(size) { slot -> items[slot].takeUnless(ItemStack::isEmpty) }
    }

    private fun validateCharms(charms: Array<ItemStack?>) {
        require(charms.size == BackpackCharm.SLOTS)
        val seen = mutableSetOf<BackpackCharm>()
        for (stack in charms) if (stack != null && !stack.isEmpty) {
            require(seen.add(requireNotNull(BackpackCharm.of(stack)) { "Invalid backpack charm" })) { "Duplicate backpack charm" }
        }
    }

    fun withContents(item: ItemStack, contents: Array<ItemStack?>): ItemStack =
        item.clone().also { saveContents(it, contents) }

    fun saveContents(item: ItemStack, contents: Array<ItemStack?>) {
        require(contents.size == kind(item)?.tier?.size) { "Backpack capacity mismatch" }
        saveSlots(item, CONTENTS, contents, MAX_CONTENT_BYTES)
    }

    fun saveCharms(item: ItemStack, charms: Array<ItemStack?>) {
        validateCharms(charms)
        saveSlots(item, CHARMS, charms, MAX_CHARM_BYTES)
    }

    private fun saveSlots(item: ItemStack, key: NamespacedKey, slots: Array<ItemStack?>, limit: Int) {
        val serialized = if (slots.any { it != null && !it.isEmpty }) {
            ItemStack.serializeItemsAsBytes(slots).also { require(it.size <= limit) }
        } else null
        check(item.editPersistentDataContainer { data ->
            if (serialized == null) data.remove(key)
            else data.set(key, PersistentDataType.BYTE_ARRAY, serialized)
        })
    }

    fun canDeposit(item: ItemStack): Boolean {
        if (item.isEmpty || item.amount !in 1..item.maxStackSize || item.type.name.endsWith("SHULKER_BOX")) return false
        return runCatching { item.serializeAsBytes().size <= MAX_ITEM_BYTES }.getOrDefault(false)
    }

    companion object {
        private val MENU_HELD = ControlIcons.render(backpackGesture("ПКМ", "в воздухе — меню рюкзака"))
        private val OPEN_HELD = ControlIcons.render(backpackGesture("Shift + ПКМ", "в воздухе — открыть"))
        private val LEGACY_PLACE_HELD = ControlIcons.render(backpackGesture("ПКМ", "по верху блока — поставить"))
        private val PLACE_HELD = ControlIcons.render(backpackGesture("Shift + ПКМ", "по верху блока — поставить"))
        private val DESIGN = NamespacedKey("arc", "wearable_backpack_design")
        private val TIER = NamespacedKey("arc", "wearable_backpack_tier")
        private val CONTENTS = NamespacedKey("arc", "wearable_backpack_contents_v1")
        private val CHARMS = NamespacedKey("arc", "wearable_backpack_charms_v1")
        private val MODULES = NamespacedKey("arc", "wearable_backpack_modules_v1")
        private val SAMPLES = NamespacedKey("arc", "wearable_backpack_samples_v1")
        private val FILTER_MODE = NamespacedKey("arc", "wearable_backpack_filter_mode_v1")
        private val PAYLOAD_TAGS = listOf(CONTENTS, CHARMS, MODULES, SAMPLES)
        // Leave space for NBT field names, native stack count changes and the outer gzip stream.
        private const val PAYLOAD_BUDGET = NativeGraveRecord.MAX_ITEM_BYTES - 4096

        fun fitsPayload(item: ItemStack): Boolean = runCatching {
            val encoded = item.serializeAsBytes()
            permitsPayloadBytes(uncompressedSize(encoded)) && encoded.size <= NativeGraveRecord.MAX_ITEM_BYTES
        }.getOrDefault(false)

        fun permitsPayloadBytes(bytes: Long): Boolean = bytes <= PAYLOAD_BUDGET

        fun compartmentSize(slots: Array<out ItemStack?>): Int =
            if (slots.any { it != null && !it.isEmpty }) ItemStack.serializeItemsAsBytes(slots).size else 0

        // Paper stores compressed NBT. The gzip footer gives its original byte count without inflation.
        private fun uncompressedSize(bytes: ByteArray): Long {
            if (bytes.size < 18 || bytes[0] != 0x1f.toByte() || bytes[1] != 0x8b.toByte()) return bytes.size.toLong()
            return ByteBuffer.wrap(bytes, bytes.size - Int.SIZE_BYTES, Int.SIZE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN).int.toUInt().toLong()
        }

        fun hasBackpackTag(item: ItemStack?): Boolean = item?.persistentDataContainer?.has(DESIGN) == true
        fun hasModules(item: ItemStack?): Boolean = item?.persistentDataContainer?.has(MODULES) == true
        const val MAX_ITEM_BYTES = 12 * 1024
        private const val MAX_CHARM_BYTES = 5 + BackpackCharm.SLOTS * (4 + MAX_ITEM_BYTES)
        private const val MAX_MODULE_BYTES = 5 + BackpackModuleType.SLOTS * (4 + MAX_ITEM_BYTES)
        private const val MAX_SAMPLE_BYTES = 5 + BackpackFilterMode.SAMPLES * (4 + MAX_ITEM_BYTES)
        const val MAX_CONTENT_BYTES = 512 * 1024
    }
}

package ru.arc.drawers

import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapelessRecipe
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.text.LocaleCatalog
import ru.arc.text.LocalizedMiniMessage

internal enum class DrawerItem(val id: String, val material: Material) {
    ONE("drawer_1", Material.BARREL),
    TWO("drawer_2", Material.BARREL),
    FOUR("drawer_4", Material.BARREL),
    CONTROLLER("controller", Material.BLAST_FURNACE),
    RACK("disk_rack", Material.DROPPER),
    DISK("storage_disk", Material.MUSIC_DISC_OTHERSIDE),
    LOCK("lock_key", Material.TRIPWIRE_HOOK),
    COUNTS("count_key", Material.TRIPWIRE_HOOK),
    DOUBLE("capacity_2", Material.IRON_INGOT),
    QUADRUPLE("capacity_4", Material.GOLD_INGOT),
    OCTUPLE("capacity_8", Material.DIAMOND),
    VOID("void_upgrade", Material.BLAZE_POWDER);

    val layout get() = when (this) {
        ONE -> DrawerLayout.ONE
        TWO -> DrawerLayout.TWO
        FOUR -> DrawerLayout.FOUR
        else -> null
    }
    val capacity get() = when (this) {
        DOUBLE -> Capacity.DOUBLE
        QUADRUPLE -> Capacity.QUADRUPLE
        OCTUPLE -> Capacity.OCTUPLE
        else -> null
    }

    companion object {
        val byId = entries.associateBy(DrawerItem::id)
        fun identify(stack: ItemStack?, marker: NamespacedKey): DrawerItem? {
            if (stack == null || stack.isEmpty) return null
            val data = stack.persistentDataContainer
            if (!data.has(marker, PersistentDataType.STRING)) return null
            return byId[data.get(marker, PersistentDataType.STRING)]?.takeIf { it.material == stack.type }
        }
        fun forLayout(layout: DrawerLayout) = entries.first { it.layout == layout }
        fun forCapacity(capacity: Capacity) = entries.first { it.capacity == capacity }
    }
}

internal class DrawerItems(private val plugin: Plugin) : Listener, AutoCloseable {
    private val marker = NamespacedKey(plugin, "item")
    private val registered = mutableListOf<NamespacedKey>()

    @EventHandler
    fun joined(event: PlayerJoinEvent) = discoverFor(event.player)

    fun discoverFor(player: Player) {
        player.discoverRecipes(registered)
    }

    fun identify(stack: ItemStack?): DrawerItem? = DrawerItem.identify(stack, marker)

    fun create(type: DrawerItem, amount: Int = 1): ItemStack = ItemStack(type.material, amount).apply {
        editMeta {
            it.itemName(DrawerText.message(type.id))
            val hint = DrawerText.message("${type.id}.hint").decoration(TextDecoration.ITALIC, false)
            if (type == DrawerItem.DISK) {
                it.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP)
                it.persistentDataContainer.set(NamespacedKey(plugin, "disk_header"), PersistentDataType.BYTE_ARRAY,
                    DrawerHeader.encode(Drawer(DrawerLayout.DISK)))
                it.lore(diskLore(0, 0))
            } else if (type == DrawerItem.RACK) {
                val gap = Component.empty().decoration(TextDecoration.ITALIC, false)
                it.lore(listOf(gap, hint, gap, DrawerText.message("disk_rack.use")))
            } else if (type == DrawerItem.CONTROLLER) {
                val gap = Component.empty().decoration(TextDecoration.ITALIC, false)
                val use = DrawerText.message("controller.use").decoration(TextDecoration.ITALIC, false)
                val quick = DrawerText.message("controller.quick").decoration(TextDecoration.ITALIC, false)
                it.lore(listOf(gap, hint, gap, use, quick))
            } else {
                it.lore(listOf(hint))
            }
            it.persistentDataContainer.set(marker, PersistentDataType.STRING, type.id)
        }
        if (type == DrawerItem.DISK) unsetData(DataComponentTypes.JUKEBOX_PLAYABLE)
    }

    fun register() {
        val frame = arrayOf(Material.IRON_INGOT, Material.IRON_INGOT, Material.COPPER_BLOCK, Material.REDSTONE, Material.REDSTONE)
        add(DrawerItem.ONE, Material.BARREL, *frame)
        add(DrawerItem.TWO, Material.BARREL, Material.BARREL, *frame)
        add(DrawerItem.FOUR, Material.BARREL, Material.BARREL, Material.BARREL, Material.BARREL, *frame)
        add(DrawerItem.CONTROLLER, Material.BLAST_FURNACE, Material.COMPARATOR, Material.COPPER_BLOCK, Material.COPPER_BLOCK,
            Material.GOLD_INGOT, Material.GOLD_INGOT, Material.REDSTONE, Material.REDSTONE, Material.DIAMOND)
        add(DrawerItem.RACK, Material.DROPPER, Material.COMPARATOR, Material.IRON_INGOT, Material.IRON_INGOT)
        add(DrawerItem.DISK, Material.DIAMOND, Material.AMETHYST_SHARD, Material.REDSTONE, Material.QUARTZ)
        add(DrawerItem.LOCK, Material.TRIPWIRE_HOOK, Material.COPPER_INGOT)
        add(DrawerItem.COUNTS, Material.TRIPWIRE_HOOK, Material.REDSTONE)
        add(DrawerItem.DOUBLE, Material.CHEST, Material.IRON_INGOT, Material.IRON_INGOT, Material.IRON_INGOT, Material.IRON_INGOT)
        add(DrawerItem.QUADRUPLE, Material.GOLD_INGOT, Material.GOLD_INGOT, Material.GOLD_INGOT, Material.GOLD_INGOT, previous = DrawerItem.DOUBLE)
        add(DrawerItem.OCTUPLE, Material.DIAMOND, Material.DIAMOND, previous = DrawerItem.QUADRUPLE)
        add(DrawerItem.VOID, Material.LAVA_BUCKET, Material.OBSIDIAN, Material.OBSIDIAN, Material.BLAZE_POWDER)
    }

    private fun add(type: DrawerItem, vararg materials: Material, previous: DrawerItem? = null) {
        val key = NamespacedKey(plugin, type.id)
        val recipe = ShapelessRecipe(key, create(type))
        recipe.group = "arcdrawers"
        // A placed drawer, controller or capacity upgrade can share a vanilla material.
        materials.forEach { recipe.addIngredient(RecipeChoice.ExactChoice(ItemStack(it))) }
        previous?.let { recipe.addIngredient(RecipeChoice.ExactChoice(create(it))) }
        check(plugin.server.addRecipe(recipe)) { "Cannot register recipe $key" }
        registered += key
    }

    override fun close() {
        registered.forEach { plugin.server.removeRecipe(it) }
        registered.clear()
    }
}

internal fun diskLore(used: Int, count: Int) = listOf(
    Component.empty().decoration(TextDecoration.ITALIC, false),
    DrawerText.message("storage_disk.cells", "used" to Component.text(used)),
    DrawerText.message("storage_disk.stock", "count" to Component.text(count)),
    Component.empty().decoration(TextDecoration.ITALIC, false),
    DrawerText.message("storage_disk.hint"),
)

internal object DrawerText {
    private val values = mapOf(
        "prefix" to "",
        "drawer_1" to "<white>Бочка на 1 отделение",
        "drawer_2" to "<white>Бочка на 2 отделения",
        "drawer_4" to "<white>Бочка на 4 отделения",
        "drawer_1.hint" to "<gray>32 стопки в отделении",
        "drawer_2.hint" to "<gray>16 стопок в каждом отделении",
        "drawer_4.hint" to "<gray>8 стопок в каждом отделении",
        "controller" to "<italic:false><white>Контроллер ящиков",
        "controller.hint" to "<#b8b8b8>Поставьте вплотную к бочке или дисковой стойке.",
        "controller.use" to "<#92bed8>ПКМ по фасаду <#b8b8b8>— открыть общий склад.",
        "controller.quick" to "<#92bed8>Shift + ПКМ <#b8b8b8>— положить стопку из руки.",
        "disk_rack" to "<italic:false><white>Дисковая стойка",
        "disk_rack.hint" to "<#b8b8b8>Поставьте рядом с контроллером или бочкой.",
        "disk_rack.use" to "<italic:false><#92bed8>ПКМ <#b8b8b8>— открыть 9 гнёзд для дисков.",
        "stock.search.title" to "<#85dfc4>Поиск по складу",
        "stock.search.label" to "<#e8dfd2>Название предмета",
        "stock.search.submit" to "<#9bd48d>Найти",
        "stock.search.cancel" to "<white>Отмена",
        "storage_disk" to "<italic:false><white>Диск хранения",
        "storage_disk.hint" to "<italic:false><#b8b8b8>Вставьте диск в стойку. Вещи останутся на диске.",
        "storage_disk.cells" to "<italic:false><#b8b8b8>Занято ячеек  <#92bed8><used>/16 <#b8b8b8>· по 64 стопки",
        "storage_disk.stock" to "<italic:false><#b8b8b8>Предметов  <#92bed8><count>",
        "rack_empty_first" to "<yellow>Сначала выньте диски из стойки",
        "rack_only_disks" to "<yellow>Вставьте диск хранения в свободное гнездо",
        "rack_damaged" to "<red>Не удалось прочитать диск. Выньте его из стойки",
        "lock_key" to "<gold>Ключ фиксации",
        "lock_key.hint" to "<gray>ПКМ по бочке закрепляет образцы",
        "count_key" to "<gold>Ключ индикации",
        "count_key.hint" to "<gray>ПКМ по бочке скрывает или показывает числа",
        "capacity_2" to "<white>Улучшение вместимости ×2",
        "capacity_4" to "<yellow>Улучшение вместимости ×4",
        "capacity_8" to "<aqua>Улучшение вместимости ×8",
        "capacity_2.hint" to "<gray>ПКМ по бочке увеличивает вместимость",
        "capacity_4.hint" to "<gray>ПКМ по бочке увеличивает вместимость",
        "capacity_8.hint" to "<gray>ПКМ по бочке увеличивает вместимость",
        "void_upgrade" to "<light_purple>Улучшение утилизации",
        "void_upgrade.hint" to "<gray>Уничтожает лишние предметы, совпадающие с образцом",
        "locked" to "<green>Образцы закреплены",
        "unlocked" to "<gray>Фиксация снята",
        "counts_on" to "<gray>Количество показано",
        "counts_off" to "<gray>Количество скрыто",
        "full" to "<yellow>Отделение заполнено",
        "different" to "<yellow>Положите предмет, совпадающий с образцом",
        "museum_try" to "<#9de2d2> <white>Положить из руки. Взять может каждый.",
        "museum_shared" to "<#9de2d2>Общий шкаф. <white>Вещи может забрать каждый.",
        "museum_claim" to "<#9de2d2> +  <white>по шкафу пустой рукой — вернуть своё.",
        "museum_claim_more" to "<#9de2d2> +  <white>пустой рукой — забрать ещё.",
        "museum_claimed" to "<green>Вы забрали все личные вещи.",
        "museum_no_personal" to "<yellow>В старом личном шкафу ничего нет.",
        "museum_full" to "<yellow>Освободите место. Вещи остались в шкафу.",
        "museum_busy" to "<yellow>Инвентарь ещё загружается. Попробуйте чуть позже.",
        "museum_large" to "<yellow>Этот предмет не помещается в шкаф.",
        "museum_unavailable" to "<yellow>Склад недоступен. Попробуйте чуть позже.",
        "museum_storage_full" to "<yellow>На общих дисках нет места.",
        "museum_incompatible" to "<yellow>Этот предмет нельзя положить на диск.",
        "take_drop_blocked" to "<yellow>Здесь нельзя выбросить предметы. Освободите место в инвентаре",
        "place_sneak" to "<yellow>Поставьте бочку с зажатым Shift",
        "empty_first" to "<yellow>Сначала освободите все отделения",
        "break_drop_blocked" to "<yellow>Здесь предметы из бочки не могут выпасть",
        "damaged" to "<red>Бочку не удалось прочитать",
        "higher" to "<yellow>Уже установлено улучшение этой или большей вместимости",
        "expanded" to "<green>Вместимость увеличена до <stacks> стопок на отделение",
        "void_on" to "<yellow>Лишние предметы теперь утилизируются",
        "void_present" to "<gray>Улучшение утилизации уже установлено",
        "discarded" to "<yellow>Утилизировано <count>",
        "controller_inventory_full" to "<yellow>Освободите место в инвентаре",
        "controller_full" to "<yellow>Нет места. Добавьте бочку или диск в стойку",
        "disk_incompatible" to "<yellow>Этот предмет не поместится на диск. Подключите свободную бочку",
        "controller_changed" to "<yellow>Предмета больше нет на складе",
        "controller_empty" to "<yellow>Приставьте к контроллеру бочку или стойку с диском",
        "controller_overview" to "<#e8dfd2>Бочек <#9de2d2><barrels></#9de2d2>\nЗанято <#9de2d2><occupied>/<slots>",
        "controller_network" to "<#e8dfd2>Бочек <#9de2d2><barrels></#9de2d2> · Дисков <#9de2d2><disks></#9de2d2>\nЗанято <#9de2d2><occupied>/<slots>",
        "controller_no_disk" to "<#e5ba73>Вставьте диск",
        "controller_disconnected" to "<#e5ba73>Нет хранилищ",
        "controller_no_match" to "<yellow>Нет подходящего отделения со свободным местом",
        "controller_moved" to "<green>На склад добавлено <count> шт.",
        "too_many" to "<yellow>Освободите место, чтобы снять улучшение вместимости",
        "removed" to "<gray>Улучшения сняты",
        "status" to "<white><name> <gray>· <count>/<limit> <flags>",
        "empty" to "Пусто",
        "flag_locked" to "<gray>· образцы закреплены",
        "flag_void" to "<yellow>· утилизация",
        "focus_guide" to """
            <#f3f5ef><#9de2d2>ПКМ</#9de2d2> · положить стопку
            <#9de2d2>Двойной ПКМ</#9de2d2> · сложить все такие
            <#9de2d2>ЛКМ</#9de2d2> · взять 1, в присяде — стопку
            <#9de2d2>СКМ</#9de2d2> · выбрать предмет или бочку
        """.trimIndent(),
        "help" to """
            <white>Бочки для хранения</white>
            <gray>ПКМ по отделению — положить стопку.
            Двойной ПКМ — сложить все такие предметы.
            ЛКМ — взять один предмет, в присяде — стопку.
            Если инвентарь заполнен, остаток выпадет рядом.
            Удерживайте ЛКМ, чтобы разобрать бочку. В креативе хватит одного нажатия.
            Оставшееся содержимое выпадет на пол.
            СКМ по иконке — выбрать предмет.
            СКМ по корпусу — выбрать бочку того же размера.
            В креативе СКМ создаст экземпляр, если его нет.
            ПКМ с бочкой в руке — поставить её на бочку или контроллер.
            Снять улучшения — присядьте и нажмите ПКМ
              пустой рукой по боку бочки.
            <white>Контроллер ящиков</white>
            <#92bed8>ПКМ по фасаду печи</#92bed8> — открыть общий склад.
            <#92bed8>Shift + ПКМ</#92bed8> — положить стопку из руки.
            ЛКМ — взять стопку, ПКМ — половину.
            С предметом на курсоре нажмите в верхней части окна.
            ЛКМ — положить всё, ПКМ — один предмет.
            Shift + клик — быстро перенести стопку.
            Кнопка поиска — ЛКМ для ввода, ПКМ для сброса.
            «Сложить похожее» — по образцам, без хотбара.
            Воронка загружает вещи по образцам.
            Поставьте дисковую стойку рядом с печью или бочкой.
            ПКМ по стойке — открыть 9 гнёзд для дисков.
            На диске 16 ячеек по 64 стопки. Вещи остаются на диске.
            Рецепты доступны в книге верстака.</gray>
        """.trimIndent(),
        "denied" to "<#e58a88>Нет доступа к этой команде.",
        "admin.ready" to "<#9de2d2>Хранение доступно<gray> · Открыто терминалов <white><count>",
        "admin.unavailable" to "<#e5ba73>Хранение недоступно<gray> · Открыто терминалов <white><count>",
        "admin.give" to "<#92bed8>/arcdrawers give Ник drawer_1<gray> — выдать бочку",
        "gave" to "<gray>Выдано: <item> ×<count>",
    )
    private val catalog = object : LocaleCatalog {
        override fun scalar(path: String) = values[path]
        override fun lines(path: String): List<String>? = null
    }
    private val text = LocalizedMiniMessage(mapOf("ru" to catalog), { "ru" })
    fun message(key: String, vararg values: Pair<String, Component>): Component = text.render(key, values = mapOf(*values))
}

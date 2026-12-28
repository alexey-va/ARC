package ru.arc.hooks.zauction

import dev.lone.itemsadder.api.CustomStack
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import org.bukkit.persistence.PersistentDataType
import ru.arc.weaving.Cabinet
import kotlin.random.Random

internal enum class Specialty(val group: SupplyGroup) {
    GUN(SupplyGroup.COMBAT), RELIC(SupplyGroup.COMBAT), CABINET(SupplyGroup.DECOR),
    DRAWER(SupplyGroup.WORKSHOP), ANCHORS(SupplyGroup.TRAVEL), PYLON(SupplyGroup.SUPPLIES),
    TOOL_BOOK(SupplyGroup.TOOLS), ARMOR_BOOK(SupplyGroup.COMBAT), COMBAT_BOOK(SupplyGroup.COMBAT),
    AE_BOOK(SupplyGroup.WORKSHOP), AE_SUPPLY(SupplyGroup.SUPPLIES),
    BOX(SupplyGroup.EXPEDITION), MAGIC_BOX(SupplyGroup.WORKSHOP),
    SEAT(SupplyGroup.DECOR), FURNITURE(SupplyGroup.DECOR), OUTDOOR(SupplyGroup.DECOR),
    ELITE_BOOK(SupplyGroup.COMBAT), ELITE_ITEM(SupplyGroup.COMBAT),
}

/** The ID selects a native product, never a renamed copy of its base material. */
internal enum class SpecialOffer(
    val kind: Specialty,
    val key: String,
    val material: Material,
    val count: Int,
    val price: Int,
    val title: String,
) {
    GOLD_FIVE_SEVEN(Specialty.GUN, "gold_guns:gold_five_seven", Material.PAPER, 1, 4500, "FN Five-seveN · кобальт"),
    GOLD_G36(Specialty.GUN, "gold_guns:gold_g36", Material.PAPER, 1, 6000, "G36 · фарфор и оранжевая эмаль"),
    GOLD_VSS_VINTOREZ(Specialty.GUN, "gold_guns:gold_vss_vintorez", Material.PAPER, 1, 9000, "ВСС «Винторез» · индиго"),
    GOLD_MCMILLAN_NEW(Specialty.GUN, "gold_guns:gold_mcmillan_new", Material.PAPER, 1, 12000, "McMillan · аметист"),
    STORM_BOW(Specialty.RELIC, "lootbox_weapons:storm_bow", Material.BOW, 1, 3000, "Лук «Громоглас»"),
    DAWN_BLADE(Specialty.RELIC, "lootbox_weapons:dawn_blade", Material.DIAMOND_SWORD, 1, 4200, "Меч «Заререз»"),
    EMBER_AXE(Specialty.RELIC, "lootbox_weapons:ember_axe", Material.DIAMOND_AXE, 1, 4800, "Топор «Пепельный приговор»"),
    ECLIPSE_BLADE(Specialty.RELIC, "lootbox_weapons:eclipse_blade", Material.NETHERITE_SWORD, 1, 15000, "Меч «Чёрное солнце»"),
    LIBRARY_CABINET(Specialty.CABINET, "arc:library_cabinet", Material.BARREL, 1, 1900, "Книжный шкаф с витражом"),
    TEA_CABINET(Specialty.CABINET, "arc:tea_cabinet", Material.BARREL, 1, 900, "Чайный комод"),
    HERBALIST_CABINET(Specialty.CABINET, "arc:herbalist_cabinet", Material.BARREL, 1, 1450, "Шкаф травника"),
    RELIQUARY_CABINET(Specialty.CABINET, "arc:reliquary_cabinet", Material.BARREL, 1, 3200, "Шкаф-реликварий"),
    GRAMOPHONE_CABINET(Specialty.CABINET, "arc:gramophone_cabinet", Material.BARREL, 1, 2400, "Тумба с патефоном"),
    CLOCK_CABINET(Specialty.CABINET, "arc:clock_cabinet", Material.BARREL, 1, 2600, "Астрономические часы"),
    DRAWER_4(Specialty.DRAWER, "arcdrawers:drawer_4", Material.BARREL, 1, 56, "Бочка на 4 отделения"),
    DRAWER_2(Specialty.DRAWER, "arcdrawers:drawer_2", Material.BARREL, 1, 32, "Бочка на 2 отделения"),
    DRAWER_1(Specialty.DRAWER, "arcdrawers:drawer_1", Material.BARREL, 1, 20, "Бочка на 1 отделение"),
    CONTROLLER(Specialty.DRAWER, "arcdrawers:controller", Material.BLAST_FURNACE, 1, 120, "Контроллер ящиков"),
    TRAVEL_ANCHOR(Specialty.ANCHORS, "arc:travel_anchor", Material.LODESTONE, 2, 2400, "Путевые якоря"),
    IRON_SHEET(Specialty.PYLON, "pylon:iron_sheet", Material.PAPER, 4, 44, "Железный лист"),
    COPPER_SHEET(Specialty.PYLON, "pylon:copper_sheet", Material.PAPER, 8, 40, "Медный лист"),
    FIBER(Specialty.PYLON, "pylon:fiber", Material.CLAY_BALL, 12, 36, "Волокно"),
    COAL_DUST(Specialty.PYLON, "pylon:coal_dust", Material.CLAY_BALL, 8, 56, "Угольная пыль"),
    COPPER_DUST(Specialty.PYLON, "pylon:copper_dust", Material.CLAY_BALL, 8, 40, "Медная пыль"),

    BOOK_FORTUNE_3(Specialty.TOOL_BOOK, "book:fortune_3", Material.ENCHANTED_BOOK, 1, 1000, "Книга «Удача III»"),
    BOOK_EFFICIENCY_5(Specialty.TOOL_BOOK, "book:efficiency_5", Material.ENCHANTED_BOOK, 1, 1300, "Книга «Эффективность V»"),
    BOOK_SILK_TOUCH_1(Specialty.TOOL_BOOK, "book:silk_touch_1",
        Material.ENCHANTED_BOOK, 1, 400, "Книга «Шёлковое касание I»"),
    BOOK_UNBREAKING_3(Specialty.TOOL_BOOK, "book:unbreaking_3", Material.ENCHANTED_BOOK, 1, 620, "Книга «Прочность III»"),
    BOOK_LUCK_OF_THE_SEA_3(Specialty.TOOL_BOOK, "book:luck_of_the_sea_3",
        Material.ENCHANTED_BOOK, 1, 1000, "Книга «Везучий рыбак III»"),
    BOOK_LURE_3(Specialty.TOOL_BOOK, "book:lure_3", Material.ENCHANTED_BOOK, 1, 1000, "Книга «Приманка III»"),

    BOOK_FEATHER_FALLING_4(Specialty.ARMOR_BOOK, "book:feather_falling_4",
        Material.ENCHANTED_BOOK, 1, 1270, "Книга «Невесомость IV»"),
    BOOK_PROTECTION_4(Specialty.ARMOR_BOOK, "book:protection_4", Material.ENCHANTED_BOOK, 1, 640, "Книга «Защита IV»"),
    BOOK_DEPTH_STRIDER_3(Specialty.ARMOR_BOOK, "book:depth_strider_3",
        Material.ENCHANTED_BOOK, 1, 1000, "Книга «Подводная ходьба III»"),
    BOOK_RESPIRATION_3(Specialty.ARMOR_BOOK, "book:respiration_3",
        Material.ENCHANTED_BOOK, 1, 1000, "Книга «Подводное дыхание III»"),
    BOOK_AQUA_AFFINITY_1(Specialty.ARMOR_BOOK, "book:aqua_affinity_1",
        Material.ENCHANTED_BOOK, 1, 320, "Книга «Подводник I»"),
    BOOK_SWIFT_SNEAK_3(Specialty.ARMOR_BOOK, "book:swift_sneak_3",
        Material.ENCHANTED_BOOK, 1, 390, "Книга «Проворство III»"),
    BOOK_FROST_WALKER_2(Specialty.ARMOR_BOOK, "book:frost_walker_2", Material.ENCHANTED_BOOK, 1, 490, "Книга «Ледоход II»"),
    BOOK_SOUL_SPEED_3(Specialty.ARMOR_BOOK, "book:soul_speed_3",
        Material.ENCHANTED_BOOK, 1, 1560, "Книга «Скорость души III»"),

    BOOK_LOOTING_3(Specialty.COMBAT_BOOK, "book:looting_3", Material.ENCHANTED_BOOK, 1, 1000, "Книга «Добыча III»"),
    BOOK_SHARPNESS_5(Specialty.COMBAT_BOOK, "book:sharpness_5", Material.ENCHANTED_BOOK, 1, 1300, "Книга «Острота V»"),
    BOOK_POWER_5(Specialty.COMBAT_BOOK, "book:power_5", Material.ENCHANTED_BOOK, 1, 1300, "Книга «Сила V»"),
    BOOK_INFINITY_1(Specialty.COMBAT_BOOK, "book:infinity_1", Material.ENCHANTED_BOOK, 1, 400, "Книга «Бесконечность I»"),
    BOOK_FIRE_ASPECT_2(Specialty.COMBAT_BOOK, "book:fire_aspect_2",
        Material.ENCHANTED_BOOK, 1, 490, "Книга «Заговор огня II»"),
    BOOK_LOYALTY_3(Specialty.COMBAT_BOOK, "book:loyalty_3", Material.ENCHANTED_BOOK, 1, 620, "Книга «Верность III»"),
    BOOK_RIPTIDE_3(Specialty.COMBAT_BOOK, "book:riptide_3", Material.ENCHANTED_BOOK, 1, 1000, "Книга «Тягун III»"),
    BOOK_MULTISHOT_1(Specialty.COMBAT_BOOK, "book:multishot_1",
        Material.ENCHANTED_BOOK, 1, 320, "Книга «Тройной выстрел I»"),
    BOOK_QUICK_CHARGE_3(Specialty.COMBAT_BOOK, "book:quick_charge_3",
        Material.ENCHANTED_BOOK, 1, 620, "Книга «Быстрая перезарядка III»"),
    BOOK_SWEEPING_EDGE_3(Specialty.COMBAT_BOOK, "book:sweeping_edge_3",
        Material.ENCHANTED_BOOK, 1, 1000, "Книга «Разящий клинок III»"),

    AE_BOOK_AQUATIC_1(Specialty.AE_BOOK, "ae:book_aquatic_1",
        Material.ENCHANTED_BOOK, 1, 3000, "Книга «Подводное дыхание I»"),
    AE_BOOK_GLOWING_1(Specialty.AE_BOOK, "ae:book_glowing_1", Material.ENCHANTED_BOOK, 1, 3000, "Книга «Свечение I»"),
    AE_BOOK_SMELTING_2(Specialty.AE_BOOK, "ae:book_smelting_2", Material.ENCHANTED_BOOK, 1, 6000, "Книга «Выплавка II»"),
    AE_BOOK_HASTEN_2(Specialty.AE_BOOK, "ae:book_hasten_2", Material.ENCHANTED_BOOK, 1, 6000, "Книга «Ускорение II»"),
    AE_BOOK_REPLANTER_1(Specialty.AE_BOOK, "ae:book_replanter_1", Material.ENCHANTED_BOOK, 1, 6000, "Книга «Сеятель I»"),
    AE_BOOK_REFLECT_2(Specialty.AE_BOOK, "ae:book_reflect_2", Material.ENCHANTED_BOOK, 1, 12000, "Книга «Отражение II»"),
    AE_BOOK_HUNTER_2(Specialty.AE_BOOK, "ae:book_hunter_2", Material.ENCHANTED_BOOK, 1, 12000, "Книга «Охотник II»"),
    AE_BOOK_VEINMINER_1(Specialty.AE_BOOK, "ae:book_veinminer_1",
        Material.ENCHANTED_BOOK, 1, 18750, "Книга «Добыча жилы I»"),
    AE_BOOK_SPRINGS_1(Specialty.AE_BOOK, "ae:book_springs_1", Material.ENCHANTED_BOOK, 1, 18750, "Книга «Пружины I»"),
    AE_BOOK_VAMPIRE_1(Specialty.AE_BOOK, "ae:book_vampire_1", Material.ENCHANTED_BOOK, 1, 18750, "Книга «Вампиризм I»"),
    AE_BOOK_SNAP_1(Specialty.AE_BOOK, "ae:book_snap_1", Material.ENCHANTED_BOOK, 1, 18750, "Книга «Хватка I»"),
    AE_BOOK_TIMBER_1(Specialty.AE_BOOK, "ae:book_timber_1", Material.ENCHANTED_BOOK, 1, 37500, "Книга «Лесоруб I»"),
    AE_BOOK_OBSIDIANSHIELD_1(Specialty.AE_BOOK, "ae:book_obsidianshield_1",
        Material.ENCHANTED_BOOK, 1, 37500, "Книга «Обсидиановый щит I»"),
    AE_BOOK_GEARS_1(Specialty.AE_BOOK, "ae:book_gears_1", Material.ENCHANTED_BOOK, 1, 60000, "Книга «Скороход I»"),

    AE_WHITE_SCROLL(Specialty.AE_SUPPLY, "ae:white_scroll", Material.IRON_INGOT, 1, 1500, "Белый свиток"),
    AE_BLACK_SCROLL_60(Specialty.AE_SUPPLY, "ae:black_scroll_60", Material.IRON_INGOT, 1, 3000, "Чёрный свиток 60%"),
    AE_DUST_ELITE_5(Specialty.AE_SUPPLY, "ae:dust_elite_5", Material.IRON_INGOT, 1, 1875, "Редкая магическая пыль +5%"),
    AE_DUST_ULTIMATE_5(Specialty.AE_SUPPLY, "ae:dust_ultimate_5",
        Material.IRON_INGOT, 1, 3750, "Эпическая магическая пыль +5%"),

    POUCH_LOOTBOX_ARMORY(Specialty.BOX, "pouch:lootbox_armory", Material.IRON_INGOT, 1, 4500, "Арсенал охотника"),
    POUCH_LOOTBOX_GUARDIAN(Specialty.BOX, "pouch:lootbox_guardian", Material.IRON_INGOT, 1, 4200, "Сундук несокрушимых"),
    POUCH_LOOTBOX_EXPLORER(Specialty.BOX, "pouch:lootbox_explorer", Material.IRON_INGOT, 1, 3600, "Тайник странника"),
    POUCH_LOOTBOX_MASTER(Specialty.BOX, "pouch:lootbox_master", Material.IRON_INGOT, 1, 11000, "Сокровищница героев"),

    PRESET_ENCHANT_SUPPLY(Specialty.MAGIC_BOX, "preset:enchant_supply", Material.IRON_INGOT, 1, 500, "Припасы чародея"),
    PRESET_AE_LOOTBOX(Specialty.MAGIC_BOX, "preset:ae_lootbox", Material.IRON_INGOT, 1, 2000, "Таинственная шкатулка чар"),
    PRESET_AE_LOOTBOX_ENCHANTED(Specialty.MAGIC_BOX, "preset:ae_lootbox_enchanted",
        Material.IRON_INGOT, 1, 15250, "Зачарованная шкатулка AE"),
    PRESET_AE_LOOTBOX_MASTER(Specialty.MAGIC_BOX, "preset:ae_lootbox_master",
        Material.IRON_INGOT, 1, 21350, "Мастерская шкатулка AE"),

    IA_JF3_SOFA_RED_CORNER(Specialty.SEAT, "elitecreatures:jf3_sofa_red_corner",
        Material.PAPER, 1, 600, "Угловой красный японский диван"),
    IA_BLACKSMITH_CHAIR_DOUBLE(Specialty.SEAT, "elitecreatures:blacksmith_chair_double",
        Material.PAPER, 1, 350, "Двухместная скамья кузнеца"),
    IA_CHINESE_CHAIR_SINGLE(Specialty.SEAT, "elitecreatures:chinese_chair_single",
        Material.PAPER, 1, 200, "Китайское резное кресло"),
    IA_JF3_BED_WHITE(Specialty.SEAT, "elitecreatures:jf3_bed_white", Material.PAPER, 1, 600, "Белая японская кровать"),
    IA_CASINO_DECORATION_V1_CHAIR_BAR_BROWN(Specialty.SEAT, "elitecreatures:casino_decoration_v1_chair_bar_brown",
        Material.PAPER, 1, 150, "Коричневый барный стул"),
    IA_CLASSROOM_FURNITURE_V1_CHAIR_02(Specialty.SEAT, "elitecreatures:classroom_furniture_v1_chair_02",
        Material.PAPER, 1, 200, "Школьный стул с письменной полкой"),

    IA_CASINO_DECORATION_V1_TABLE_BILLIARDS(Specialty.FURNITURE, "elitecreatures:casino_decoration_v1_table_billiards",
        Material.PAPER, 1, 600, "Бильярдный стол"),
    IA_CLASSROOM_FURNITURE_V1_TABLE_TEACHER(Specialty.FURNITURE, "elitecreatures:classroom_furniture_v1_table_teacher",
        Material.PAPER, 1, 350, "Стол учителя с тумбой"),
    IA_CHINESE_LAMP_CHANDELIER(Specialty.FURNITURE, "elitecreatures:chinese_lamp_chandelier",
        Material.PAPER, 1, 200, "Китайская люстра с подвесками"),
    IA_RESTAURANT_BAR(Specialty.FURNITURE, "elitecreatures:restaurant_bar",
        Material.PAPER, 1, 1000, "Барная стойка ресторана"),
    IA_CHINESE_PARTITION(Specialty.FURNITURE, "elitecreatures:chinese_partition", Material.PAPER, 1, 100, "Китайская ширма"),
    IA_CHINESE_TEA_SET(Specialty.FURNITURE, "elitecreatures:chinese_tea_set",
        Material.PAPER, 1, 50, "Китайский чайный сервиз"),
    IA_BLACKSMITH_WEAPONSHELF(Specialty.FURNITURE, "elitecreatures:blacksmith_weaponshelf",
        Material.PAPER, 1, 600, "Кузнечная стойка с оружием"),
    IA_RESTAURANT_TABLE_CART(Specialty.FURNITURE, "elitecreatures:restaurant_table_cart",
        Material.PAPER, 1, 350, "Сервировочная тележка"),

    IA_FOREST_TENT(Specialty.OUTDOOR, "elitecreatures:forest_tent", Material.PAPER, 1, 1000, "Палатка лесного лагеря"),
    IA_FOREST_CAMP_POT(Specialty.OUTDOOR, "elitecreatures:forest_camp_pot",
        Material.PAPER, 1, 600, "Походный котелок над очагом"),
    IA_SWING(Specialty.OUTDOOR, "park_plus:swing", Material.PAPER, 1, 1000, "Парковые качели"),
    IA_JF1_LAMP_6(Specialty.OUTDOOR, "elitecreatures:jf1_lamp_6",
        Material.PAPER, 1, 200, "Японский каменный фонарь «Тихий сад»"),
    IA_CHINESE_PLANT_POT_02(Specialty.OUTDOOR, "elitecreatures:chinese_plant_pot_02",
        Material.PAPER, 1, 200, "Цветущее деревце в китайском горшке"),
    IA_JF1_BIRD_HOUSE(Specialty.OUTDOOR, "elitecreatures:jf1_bird_house",
        Material.PAPER, 1, 600, "Высокий японский скворечник"),

    EM_BOOK_PROTECTION_ENVIRONMENTAL(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_protection_environmental",
        Material.ENCHANTED_BOOK, 1, 900, "Книга EliteMobs «Защита I»"),
    EM_BOOK_DAMAGE_ALL(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_damage_all",
        Material.ENCHANTED_BOOK, 1, 1200, "Книга EliteMobs «Острота I»"),
    EM_BOOK_ARROW_DAMAGE(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_arrow_damage",
        Material.ENCHANTED_BOOK, 1, 1200, "Книга EliteMobs «Сила I»"),
    EM_BOOK_DURABILITY(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_durability",
        Material.ENCHANTED_BOOK, 1, 1400, "Книга EliteMobs «Прочность I»"),
    EM_BOOK_PROTECTION_FALL(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_protection_fall",
        Material.ENCHANTED_BOOK, 1, 1400, "Книга EliteMobs «Невесомость I»"),
    EM_BOOK_ARROW_FIRE(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_arrow_fire",
        Material.ENCHANTED_BOOK, 1, 1800, "Книга EliteMobs «Воспламенение I»"),
    EM_BOOK_PIERCING(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_piercing",
        Material.ENCHANTED_BOOK, 1, 1800, "Книга EliteMobs «Пронзающая стрела I»"),
    EM_BOOK_LOYALTY(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_loyalty",
        Material.ENCHANTED_BOOK, 1, 1800, "Книга EliteMobs «Верность I»"),
    EM_BOOK_QUICK_CHARGE(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_quick_charge",
        Material.ENCHANTED_BOOK, 1, 2100, "Книга EliteMobs «Быстрая перезарядка I»"),
    EM_BOOK_THORNS(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_thorns",
        Material.ENCHANTED_BOOK, 1, 2100, "Книга EliteMobs «Шипы I»"),
    EM_BOOK_HUNTER(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_hunter",
        Material.ENCHANTED_BOOK, 1, 2600, "Книга EliteMobs «Охотник I»"),
    EM_BOOK_ICE_BREAKER(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_ice_breaker",
        Material.ENCHANTED_BOOK, 1, 3000, "Книга EliteMobs «Ледокол I»"),
    EM_BOOK_EARTHQUAKE(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_earthquake",
        Material.ENCHANTED_BOOK, 1, 3600, "Книга EliteMobs «Землетрясение I»"),
    EM_BOOK_CRITICAL_STRIKES(Specialty.ELITE_BOOK, "elitemobs:enchanted_book_critical_strikes",
        Material.ENCHANTED_BOOK, 1, 4500, "Книга EliteMobs «Критические удары I»"),

    EM_INVADERS_SPEAR(Specialty.ELITE_ITEM, "elitemobs:primis_invaders_drop_spear",
        Material.IRON_SPEAR, 1, 2600, "Пика рейдера · ур. 6"),
    EM_PONTIS_MINES_GOBLIN_MACE(Specialty.ELITE_ITEM, "elitemobs:primis_pontis_mines_goblin_drop_mace",
        Material.MACE, 1, 4500, "Боевая дубина гоблина · ур. 7"),
    EM_ICE_VILLAGE_MOBS_SPEAR(Specialty.ELITE_ITEM, "elitemobs:primis_ice_village_mobs_drop_spear",
        Material.IRON_SPEAR, 1, 3500, "Копьё из осколка льда · ур. 9"),
    EM_ICE_VILLAGE_MOBS_MACE(Specialty.ELITE_ITEM, "elitemobs:primis_ice_village_mobs_drop_mace",
        Material.MACE, 1, 5500, "Обмороженный молот · ур. 9"),
    EM_GLADIUS_ARENA_SPEAR(Specialty.ELITE_ITEM, "elitemobs:primis_gladius_arena_drop_spear",
        Material.DIAMOND_SPEAR, 1, 4900, "Копьё гладиатора · ур. 10"),
    EM_CATACOMB_MOBS_SCYTHE(Specialty.ELITE_ITEM, "elitemobs:primis_catacomb_mobs_drop_scythe",
        Material.IRON_HOE, 1, 4200, "Орудие жатвы Смерти · ур. 11"),
    EM_CATACOMB_NECROMANCER_MACE(Specialty.ELITE_ITEM, "elitemobs:primis_catacomb_necromancer_drop_mace",
        Material.MACE, 1, 6900, "Костолом · ур. 11");

    fun lot() = SupplyLot(material, count, price, kind.group, false, this)

    fun create(): ItemStack? {
        if (!Bukkit.isPrimaryThread()) return null
        val stack = when (kind) {
            Specialty.TOOL_BOOK, Specialty.ARMOR_BOOK, Specialty.COMBAT_BOOK -> storedBook()
            Specialty.AE_BOOK, Specialty.AE_SUPPLY -> AdvancedAuctionItems.create(key)
            Specialty.ELITE_BOOK, Specialty.ELITE_ITEM -> EliteAuctionItems.create(key)
            Specialty.BOX, Specialty.MAGIC_BOX -> BoxAuctionItems.create(key)
            Specialty.SEAT, Specialty.FURNITURE, Specialty.OUTDOOR -> AuctionStockItems.furniture(this)
            Specialty.PYLON -> pylonStack()
            Specialty.GUN, Specialty.RELIC, Specialty.CABINET, Specialty.DRAWER, Specialty.ANCHORS ->
                AuctionStockItems.create(key)
        }
        return stack?.takeIf {
            it.type == material && it.amount == count && AuctionStockItems.isTransferable(it) && identify(it) == this
        }
    }

    private fun storedBook(): ItemStack? {
        val id = NamespacedKey.minecraft(key.substringAfter(':').substringBeforeLast('_'))
        val level = key.substringAfterLast('_').toInt()
        val enchant = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(id) ?: return null
        val stack = ItemStack(Material.ENCHANTED_BOOK)
        val meta = stack.itemMeta as? EnchantmentStorageMeta ?: return null
        if (level !in 1..enchant.maxLevel || !meta.addStoredEnchant(enchant, level, false)) return null
        stack.itemMeta = meta
        return stack
    }

    private fun pylonStack(): ItemStack? {
        val template = pylon.getItemStack(key.substringAfter(':'))?.clone() ?: return null
        val data = template.persistentDataContainer
        if (data.keys != setOf(rebarKey) || data.get(rebarKey, PersistentDataType.STRING) != key ||
            template.amount != 1 || template.maxStackSize < count
        ) return null
        return template.apply { amount = count }
    }

    companion object {
        private val byKey = entries.associateBy { it.key }
        private val byKind = entries.groupBy { it.kind }
        private val weaponModels = mapOf(10027 to STORM_BOW, 12019 to DAWN_BLADE, 12030 to EMBER_AXE, 10070 to ECLIPSE_BLADE)
        private val rebarKey = NamespacedKey("rebar", "rebar_item_key")
        private val drawerKey = NamespacedKey("arcdrawers", "item")
        private val anchorKey = NamespacedKey("arc", "travel_anchor_item")
        // Raw factory samples verified on both live Rebar/Pylon pairs. Spawn has no Rebar registry.
        private val pylon by lazy {
            val stream = requireNotNull(SpecialOffer::class.java.getResourceAsStream("/auction/pylon.yml"))
            stream.bufferedReader().use { YamlConfiguration.loadConfiguration(it) }
        }

        fun identify(stack: ItemStack): SpecialOffer? {
            if (!stack.hasItemMeta()) return null
            val tags = stack.persistentDataContainer
            if (tags.has(rebarKey, PersistentDataType.STRING)) return byKey[tags.get(rebarKey, PersistentDataType.STRING)]
            if (tags.has(drawerKey, PersistentDataType.STRING)) return byKey["arcdrawers:" + tags.get(drawerKey, PersistentDataType.STRING)]
            if (tags.has(anchorKey, PersistentDataType.BYTE)) return TRAVEL_ANCHOR
            if (stack.type == Material.BARREL) return byKey[Cabinet.from(stack)?.id]
            EliteAuctionItems.identify(stack)?.let { return byKey[it] }
            if (stack.type == Material.ENCHANTED_BOOK) {
                AdvancedAuctionItems.identify(stack)?.let { return byKey[it] }
                if (!tags.isEmpty) return null
                val book = stack.itemMeta as? EnchantmentStorageMeta ?: return null
                val (enchant, level) = book.storedEnchants.entries.singleOrNull() ?: return null
                if (enchant.key.namespace != NamespacedKey.MINECRAFT) return null
                return byKey["book:${enchant.key.key}_$level"]
            }
            if (stack.type == Material.IRON_INGOT) {
                return byKey[AdvancedAuctionItems.identify(stack) ?: BoxAuctionItems.identify(stack)]
            }
            if (stack.type == Material.PAPER && Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) {
                return byKey[CustomStack.byItemStack(stack)?.namespacedID]
            }
            if (byKind.getValue(Specialty.RELIC).none { it.material == stack.type }) return null
            val model = stack.itemMeta.customModelDataComponent.floats.firstOrNull() ?: return null
            return weaponModels[model.toInt()]?.takeIf { it.material == stack.type }
        }

        fun select(stock: MarketStock, locked: Set<Specialty>, random: Random, allowed: (SupplyLot) -> Boolean): SupplyLot? {
            if (stock.listings >= STOCK_TARGET) return null
            for (kind in Specialty.entries.shuffled(random)) {
                if (kind in locked || kind in stock.specialties) continue
                for (offer in byKind.getValue(kind).shuffled(random)) {
                    val lot = offer.lot()
                    if (allowed(lot)) return lot
                }
            }
            return null
        }
    }
}

/** One-off replacement receipt. The seller, original time, exact plain stack and price must still match. */
internal data class StockExchange(val id: Int, val createdAt: Long, val original: SupplyLot, val offer: SpecialOffer) {
    companion object {
        fun read(lines: List<String>): List<StockExchange> {
            require(lines.size <= Specialty.entries.size)
            val requested = lines.map { line ->
                val fields = line.trim().split(' ')
                require(fields.size == 4)
                StockExchange(
                    fields[0].toInt().also { require(it > 0) },
                    fields[1].toLong().also { require(it > 0) },
                    AuctionSupplies.catalog.single { it.type.name == fields[2] },
                    SpecialOffer.valueOf(fields[3]),
                )
            }
            require(requested.distinctBy { it.id }.size == requested.size)
            require(requested.distinctBy { it.offer.kind }.size == requested.size)
            return requested
        }
    }
}

internal fun pylonAuctionTitle(id: String): String? =
    SpecialOffer.entries.firstOrNull { it.kind == Specialty.PYLON && it.key == id }?.title

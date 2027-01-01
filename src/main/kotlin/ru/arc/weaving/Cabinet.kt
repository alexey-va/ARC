package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.ui.ControlIcons

/** A kit carries only its design. The person placing it owns the new, empty barrel. */
internal enum class Cabinet(
    val id: String, val title: String, val level: Int, private val icon: Material,
    private val accent: Int, vararg ingredients: String, val exhibit: ExhibitPlan? = null,
) {
    TEA("arc:tea_cabinet", "Чайный комод", 2, Material.FLOWER_POT, 0xFFCB83,
        PANEL, PANEL, HINGE, "BARREL", "COPPER_INGOT", "COPPER_INGOT", "FLOWER_POT", "furnituresplus:redfabric"),
    HERBALIST("arc:herbalist_cabinet", "Шкаф травника", 5, Material.BREWING_STAND, 0xA7E4B3,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BREWING_STAND", "GLASS_BOTTLE", "GLASS_BOTTLE"),
    GRAMOPHONE("arc:gramophone_cabinet", "Тумба с патефоном", 8, Material.JUKEBOX, 0xFFBA89,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "JUKEBOX", "GOLD_INGOT", "GOLD_INGOT"),
    ARCHIVE("arc:archive_cabinet", "Архивариум", 6, Material.LECTERN, 0x7FE7C1,
        PANEL, PANEL, HINGE, HINGE, "BARREL", "REDSTONE_LAMP", "COMPARATOR", "BOOK", "COPPER_INGOT"),
    RELIQUARY("arc:reliquary_cabinet", "Шкаф-реликварий", 9, Material.AMETHYST_CLUSTER, 0xD6B0FF,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "furnituresplus:amethystfabric", "GOLD_BLOCK", "END_ROD"),
    THRONE("arc:throne_cabinet", "Трон регента", 10, Material.RED_BANNER, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, "BARREL", "furnituresplus:redfabric", "furnituresplus:redfabric",
        "GOLD_BLOCK", "NETHERITE_INGOT"),
    LIBRARY("arc:library_cabinet", "Книжный шкаф с витражом", 7, Material.BOOKSHELF, 0xF5CE8B,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BOOKSHELF", "BOOKSHELF", "LIGHT_BLUE_STAINED_GLASS"),
    CLOCK("arc:clock_cabinet", "Астрономические часы", 8, Material.CLOCK, 0x93E9F1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "CLOCK", "LAPIS_BLOCK", "GOLD_BLOCK"),
    ORGAN("arc:organ_cabinet", "Концертный орган", 9, Material.NOTE_BLOCK, 0xFFC17A,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "NOTE_BLOCK", "COPPER_BLOCK", "GOLD_BLOCK"),
    DIORAMA("arc:diorama_cabinet", "Макет твоей базы", 6, Material.FILLED_MAP, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "CARTOGRAPHY_TABLE", "SPYGLASS", "MAP",
        exhibit = ExhibitPlan(1, 3, 3, "Уложи рельеф", "Закрепи подъёмник крыши")),
    RAILWAY("arc:railway_cabinet", "Железная дорога под потолком", 8, Material.MINECART, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "POWERED_RAIL", "MINECART", "COPPER_BLOCK",
        exhibit = ExhibitPlan(2, 5, 4, "Поставь опоры путей", "Запусти локомотив")),
    OCEANARIUM("arc:oceanarium_cabinet", "Океанариум во всю стену", 8, Material.TROPICAL_FISH_BUCKET, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "PRISMARINE", "SEA_LANTERN", "GLASS",
        exhibit = ExhibitPlan(3, 5, 4, "Уложи морское дно", "Вставь панорамное стекло")),
    PLANETARIUM("arc:planetarium_cabinet", "Домашний планетарий", 9, Material.SPYGLASS, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "SPYGLASS", "GLOWSTONE", "LAPIS_BLOCK",
        exhibit = ExhibitPlan(4, 5, 5, "Установи ось небосвода", "Закрепи созвездия")),
    TEMPEST("arc:tempest_cabinet", "Шторм в бутылке", 7, Material.SPRUCE_BOAT, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "SPRUCE_BOAT", "GLASS", "HEART_OF_THE_SEA",
        exhibit = ExhibitPlan(5, 5, 4, "Поставь корабль на волну", "Запечатай бутыль")),
    CONSERVATORY("arc:conservatory_cabinet", "Оранжерея под куполом", 5, Material.FLOWERING_AZALEA, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "FLOWERING_AZALEA", "GLASS", "DAYLIGHT_DETECTOR",
        exhibit = ExhibitPlan(6, 5, 4, "Расставь кашпо", "Закрой купол")),
    FOSSIL("arc:fossil_cabinet", "Скелет древнего дракона", 10, Material.DRAGON_HEAD, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BONE_BLOCK", "DRAGON_HEAD", "END_ROD",
        exhibit = ExhibitPlan(7, 7, 5, "Собери позвоночник", "Закрепи подвесы")),
    SKYWHALE("arc:skywhale_cabinet", "Люстра «Небесный кит»", 9, Material.SEA_LANTERN, 0xFFCA7D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "DARK_OAK_LOG", "COPPER_BLOCK", "SEA_LANTERN",
        exhibit = ExhibitPlan(8, 5, 5, "Уложи киль", "Подвесь плавники и фонари")),
    WARDROBE("arc:wardrobe_cabinet", "Поворотный гардероб", 5, Material.ARMOR_STAND, 0x9ADCD3,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "ARMOR_STAND", "PISTON", "furnituresplus:bluefabric",
        exhibit = ExhibitPlan(9, 3, 3, "Поставь вращающуюся стойку", "Закрепи плечики")),
    SHULKER_RACK("arc:shulker_rack_cabinet", "Стеллаж для шалкеров", 7, Material.SHULKER_SHELL, 0x9ADCD3,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "SHULKER_SHELL", "COMPARATOR", "PURPUR_BLOCK",
        exhibit = ExhibitPlan(10, 5, 4, "Собери ячейки", "Вставь индикаторы")),
    SECRET_PASSAGE("arc:secret_passage_cabinet", "Книжный шкаф с тайным ходом", 8, Material.CHISELED_BOOKSHELF, 0x9ADCD3,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "CHISELED_BOOKSHELF", "STICKY_PISTON", "TRIPWIRE_HOOK",
        exhibit = ExhibitPlan(11, 5, 4, "Настрой поворотную створку", "Вставь книги")),
    SIDEBOARD("arc:sideboard_cabinet", "Сервант с гостевой полкой", 2, Material.BOWL, 0x9ADCD3,
        PANEL, PANEL, HINGE, "BARREL", "BOWL", "GLASS", "furnituresplus:yellowfabric",
        exhibit = ExhibitPlan(12, 3, 3, "Выдвини поднос", "Вставь дверцы")),
    POST_OWL("arc:post_owl_cabinet", "Почтовая сова", 3, Material.FEATHER, 0x9ADCD3,
        PANEL, PANEL, HINGE, "BARREL", "FEATHER", "COPPER_INGOT", "WRITABLE_BOOK",
        exhibit = ExhibitPlan(13, 1, 3, "Собери ящик для писем", "Закрепи крылья совы")),
    DUMBWAITER("arc:dumbwaiter_cabinet", "Кухонный подъёмник", 5, Material.PISTON, 0x9ADCD3,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "PISTON", "IRON_CHAIN", "BELL",
        exhibit = ExhibitPlan(14, 3, 3, "Вставь кабину", "Натяни цепь")),
    FISHING_PRIZE("arc:fishing_prize_cabinet", "Витрина рыболова", 3, Material.FISHING_ROD, 0x9ADCD3,
        PANEL, PANEL, HINGE, "BARREL", "FISHING_ROD", "GLASS", "OAK_SIGN",
        exhibit = ExhibitPlan(15, 3, 3, "Поставь ложемент", "Подпиши табличку")),
    FITTING_MIRROR("arc:fitting_mirror_cabinet", "Зеркало примерочной", 6, Material.TINTED_GLASS, 0x9ADCD3,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "TINTED_GLASS", "ARMOR_STAND", "AMETHYST_SHARD",
        exhibit = ExhibitPlan(16, 3, 4, "Установи стойку", "Вставь зеркало")),
    BILLIARDS("arc:billiards_cabinet", "Бильярдный стол", 4, Material.SLIME_BALL, 0xF6B7A1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "furnituresplus:greenfabric", "SLIME_BALL", "QUARTZ",
        exhibit = ExhibitPlan(17, 5, 2, "Натяни сукно", "Установи борта и счёты")),
    BEETLE_RACE("arc:beetle_race_cabinet", "Гонки заводных жуков", 4, Material.CLOCK, 0xF6B7A1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "CLOCK", "REDSTONE", "OXIDIZED_COPPER",
        exhibit = ExhibitPlan(18, 5, 3, "Замкни дорожку", "Заведи жуков")),
    PUPPET_STAGE("arc:puppet_stage_cabinet", "Кукольный театр", 6, Material.RED_BANNER, 0xF6B7A1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "furnituresplus:redfabric", "STRING", "ARMOR_STAND",
        exhibit = ExhibitPlan(19, 5, 4, "Расставь кукол", "Подвесь занавес")),
    BANQUET("arc:banquet_cabinet", "Пиршественный стол", 3, Material.CAKE, 0xF6B7A1,
        PANEL, PANEL, HINGE, "BARREL", "CAKE", "BOWL", "furnituresplus:redfabric",
        exhibit = ExhibitPlan(20, 5, 3, "Поставь поворотный круг", "Разложи угощение")),
    PHOTO_BOOTH("arc:photo_booth_cabinet", "Фотобудка «На память»", 7, Material.SPYGLASS, 0xF6B7A1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "SPYGLASS", "DAYLIGHT_DETECTOR", "furnituresplus:blackfabric",
        exhibit = ExhibitPlan(21, 3, 4, "Поставь камеру", "Натяни шторки")),
    DUET("arc:duet_cabinet", "Рояль на двоих", 8, Material.MUSIC_DISC_CAT, 0xF6B7A1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "NOTE_BLOCK", "QUARTZ_BLOCK", "furnituresplus:blackfabric",
        exhibit = ExhibitPlan(22, 3, 3, "Установи клавиатуру", "Подними крышку рояля")),
    LABYRINTH("arc:labyrinth_cabinet", "Лабиринт под стеклом", 5, Material.ENDER_PEARL, 0xF6B7A1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "ENDER_PEARL", "GLASS", "SLIME_BALL",
        exhibit = ExhibitPlan(23, 3, 3, "Вставь наклонное поле", "Накрой стеклом")),
    BUILD_GAME("arc:build_game_cabinet", "Угадай постройку", 5, Material.BRICKS, 0xF6B7A1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BRICKS", "WRITABLE_BOOK", "CLOCK",
        exhibit = ExhibitPlan(24, 3, 4, "Разметь игровое поле", "Закрепи табло")),
    SUN_WINDOW("arc:sun_window_cabinet", "Витраж «Золотые крылья»", 9, Material.YELLOW_STAINED_GLASS, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "GOLD_BLOCK", "YELLOW_STAINED_GLASS", "DAYLIGHT_DETECTOR",
        exhibit = ExhibitPlan(25, 5, 5, "Вставь цветные стёкла", "Сведи стрельчатые арки")),
    STASIS("arc:stasis_cabinet", "Саркофаг стазиса", 8, Material.END_CRYSTAL, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "CRYING_OBSIDIAN", "END_ROD", "IRON_BLOCK",
        exhibit = ExhibitPlan(26, 3, 4, "Уложи ложе", "Установи печати")),
    STAR_COUNCIL("arc:star_council_cabinet", "Стол звёздного совета", 9, Material.ENDER_EYE, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "ENDER_EYE", "LAPIS_BLOCK", "furnituresplus:amethystfabric",
        exhibit = ExhibitPlan(27, 5, 4, "Разложи карту", "Закрепи планеты")),
    CHRONICLER("arc:chronicler_cabinet", "Сервочереп-летописец", 7, Material.SKELETON_SKULL, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "SKELETON_SKULL", "REDSTONE_BLOCK", "WRITABLE_BOOK",
        exhibit = ExhibitPlan(28, 3, 3, "Подключи привод", "Вставь рубиновую линзу")),
    BELFRY("arc:belfry_cabinet", "Колокольня на цепях", 8, Material.BELL, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BELL", "IRON_CHAIN", "GOLD_INGOT",
        exhibit = ExhibitPlan(29, 3, 5, "Продень цепи", "Подвесь колокола")),
    ORBITAL_DOCK("arc:orbital_dock_cabinet", "Орбитальный док", 10, Material.END_ROD, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "NETHERITE_INGOT", "END_ROD", "DEEPSLATE_TILES",
        exhibit = ExhibitPlan(30, 5, 5, "Установи зажимы", "Подвесь корабль")),
    OATHS("arc:oaths_cabinet", "Стена клятв", 6, Material.RED_CANDLE, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "RED_CANDLE", "PAPER", "furnituresplus:redfabric",
        exhibit = ExhibitPlan(31, 5, 4, "Поставь печать", "Подвесь ленты")),
    SENTINELS("arc:sentinels_cabinet", "Стражи парадного зала", 10, Material.BLACK_BANNER, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "NETHERITE_INGOT", "GOLD_BLOCK", "furnituresplus:blackfabric",
        exhibit = ExhibitPlan(32, 7, 5, "Собери фигуры стражей", "Разверни знамёна")),
    POTTERY("arc:pottery_cabinet", "Гончарный круг", 2, Material.DECORATED_POT, 0xBCD9FC,
        PANEL, PANEL, HINGE, "BARREL", "CLAY", "TERRACOTTA", "STONE_SLAB",
        exhibit = ExhibitPlan(33, 3, 3, "Подключи педаль", "Уложи глину на круг")),
    GLASSWORKS("arc:glassworks_cabinet", "Стеклодувная печь", 4, Material.LANTERN, 0xBCD9FC,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BLAST_FURNACE", "GLASS", "COPPER_INGOT",
        exhibit = ExhibitPlan(34, 3, 3, "Выложи топку", "Установи трубку")),
    LATHE("arc:lathe_cabinet", "Токарный станок", 4, Material.OAK_LOG, 0xBCD9FC,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "OAK_LOG", "IRON_INGOT", "REDSTONE",
        exhibit = ExhibitPlan(35, 3, 3, "Установи шпиндель", "Закрепи заготовку")),
    MARQUETRY("arc:marquetry_cabinet", "Стол для инкрустации", 5, Material.MANGROVE_PLANKS, 0xBCD9FC,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BIRCH_LOG", "MANGROVE_LOG", "DARK_OAK_LOG",
        exhibit = ExhibitPlan(36, 3, 3, "Закрепи шаблон", "Разложи шпон")),
    TAPESTRY("arc:tapestry_cabinet", "Рама для гобеленов", 6, Material.LOOM, 0xBCD9FC,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "LOOM", "STRING", "furnituresplus:cyansummerfabric",
        exhibit = ExhibitPlan(37, 3, 5, "Натяни основу", "Подними раму")),
    UPHOLSTERY("arc:upholstery_cabinet", "Верстак обивщика", 3, Material.RED_WOOL, 0xBCD9FC,
        PANEL, PANEL, HINGE, "BARREL", "furnituresplus:redfabric", "STRING", "GOLD_NUGGET",
        exhibit = ExhibitPlan(38, 3, 3, "Закрепи раму кресла", "Натяни ткань")),
    AUTOMATA("arc:automata_cabinet", "Мастерская автоматонов", 7, Material.COPPER_BULB, 0xBCD9FC,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "COPPER_BLOCK", "CLOCK", "REPEATER",
        exhibit = ExhibitPlan(39, 3, 4, "Установи барабан", "Подключи тяги")),
    DRAFTING("arc:drafting_cabinet", "Стол мебельного конструктора", 9, Material.CARTOGRAPHY_TABLE, 0xBCD9FC,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "CARTOGRAPHY_TABLE", "GOLD_INGOT", "furnituresplus:amethystfabric",
        exhibit = ExhibitPlan(40, 5, 4, "Собери рабочее поле", "Установи стойку образцов")),
    SPEAR_GUARD("arc:spear_guard_cabinet", "Копейщик у ворот", 3, Material.SHIELD, 0xFFA68D,
        PANEL, PANEL, HINGE, "BARREL", "SHIELD", "STICK", "IRON_INGOT", "furnituresplus:redfabric",
        exhibit = ExhibitPlan(41, 1, 3, "Закрепи вымпел", "Установи наконечник копья")),
    FOREST_ARCHER("arc:forest_archer_cabinet", "Лесной лучник", 4, Material.BOW, 0xAADF8E,
        PANEL, PANEL, HINGE, "BARREL", "BOW", "ARROW", "furnituresplus:greenfabric",
        exhibit = ExhibitPlan(42, 1, 3, "Вставь стрелы в колчан", "Надень капюшон")),
    NIGHT_WATCH("arc:night_watch_cabinet", "Ночной дозорный", 2, Material.LANTERN, 0xA7CBFF,
        PANEL, PANEL, HINGE, "BARREL", "LANTERN", "IRON_NUGGET", "furnituresplus:bluefabric",
        exhibit = ExhibitPlan(43, 1, 3, "Закрепи воротник", "Надень фуражку")),
    COPPER_WARDEN("arc:copper_warden_cabinet", "Медный часовой", 6, Material.COPPER_BULB, 0x78E5D2,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "COPPER_BLOCK", "REDSTONE", "SEA_LANTERN",
        exhibit = ExhibitPlan(44, 1, 3, "Собери поворотный механизм", "Вставь светящуюся линзу")),
    DESERT_GUARD("arc:desert_guard_cabinet", "Страж пустыни", 5, Material.GOLDEN_SWORD, 0xFFD58D,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "GOLDEN_SWORD", "SMOOTH_SANDSTONE", "furnituresplus:yellowfabric",
        exhibit = ExhibitPlan(45, 1, 3, "Закрепи маску", "Повяжи тюрбан"));

    val number get() = exhibit?.number ?: 0
    val prototype by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { exhibit?.create() }
    val openFrame get() = exhibit != null && when (this) {
        WARDROBE, SHULKER_RACK, SECRET_PASSAGE, SIDEBOARD -> false
        else -> true
    }
    val makesProducts get() = number == 21 || number in 33..40

    val height get() = when (this) {
        THRONE, LIBRARY, CLOCK, ORGAN -> 4
        RELIQUARY -> 3
        else -> exhibit?.height ?: 2
    }
    val radius get() = when (this) {
        ORGAN, LIBRARY -> 2
        CLOCK, THRONE -> 1
        else -> (exhibit?.width ?: 1) / 2
    }
    fun isVessel(product: ExhibitProduct?) = this == POTTERY && product != null
    fun space(product: ExhibitProduct?) = if (isVessel(product)) "1 × 1 · высота 1 блок"
        else "${radius * 2 + 1} × 1 · высота $height " + if (height == 5) "блоков" else "блока"
    val secondaryAction get() = when (this) {
        LIBRARY -> "Читать"
        CLOCK -> "Точное время"
        ORGAN -> "Играть или остановить"
        GRAMOPHONE -> "Музыка"
        else -> null
    }

    val recipe = FurnitureRecipe(List(9) { ingredients.getOrNull(it) }, 1, null, ASSEMBLY_ID)

    fun description(): List<Component> = buildList {
        prototype?.let { model ->
            add(instruction(model.hint, accent))
            add(instruction("Shift + ПКМ · Личный ящик на 27 мест", 0x9DDCDF))
            if (model.publicUse) add(line("Гости могут пользоваться", 0xB8B8B8))
            return@buildList
        }
        add(line("Личное хранилище · 27 мест", 0x9DDCDF))
        when (this@Cabinet) {
            THRONE -> {
                add(line("Император-скелет уступит тебе место", 0xF5D99A))
                add(line("Сесть · ПКМ по императору пустой рукой", 0xF5D99A))
            }
            LIBRARY -> add(line("Открывает первую подписанную книгу в ящике", 0xF5D99A))
            CLOCK -> add(line("Стрелки показывают время мира", 0xF5D99A))
            ORGAN -> add(line("Играет короткую мелодию для гостей", 0xF5D99A))
            GRAMOPHONE -> add(line("Проигрывает первую пластинку из ящика", 0xF5D99A))
            else -> Unit
        }
        secondaryAction?.let { add(line("Shift + ПКМ пустой рукой · $it", 0xA6DC98)) }
    }

    fun item(product: ExhibitProduct? = null) = ItemStack(Material.BARREL).apply {
        editMeta { meta ->
            meta.itemName(line(product?.title ?: title, accent))
            product?.mark(meta.persistentDataContainer)
            meta.itemModel = icon.key
            meta.persistentDataContainer.set(kitKey, PersistentDataType.STRING, id)
            meta.lore(buildList {
                val vessel = isVessel(product)
                val gap = if (vessel) Component.empty().decoration(TextDecoration.ITALIC, false) else Component.empty()
                add(gap)
                if (product == null) addAll(description())
                else {
                    add(line("Работа мастера · $title", 0x9DDCDF))
                    if (this@Cabinet == POTTERY) PotteryDesign.decode(product.blueprint)?.let { design ->
                        add(line("${design.value(PotteryField.GLAZE)} · ${design.value(PotteryField.PATTERN)}", 0xF5D99A))
                        add(line("Детали · ${design.value(PotteryField.ACCENT)}", 0xB8B8B8))
                    }
                }
                add(gap)
                add(line("На полу · ${space(product)}", 0xB8B8B8))
                if (product == null) add(line("Перед переносом забери вещи", 0xB8B8B8))
                add(gap)
                val control = when {
                    vessel -> "Shift + ЛКМ по сосуду · Снять"
                    openFrame -> "Shift + ЛКМ внизу по центру · Снять"
                    exhibit != null -> "Shift + ЛКМ по основанию · Снять"
                    else -> "ПКМ по основанию · Открыть ящик"
                }
                add(instruction(control, 0xA6DC98))
            })
        }
    }

    // Retain the exact lore of older kits so they still stack with previously issued items.
    private fun instruction(text: String, rgb: Int): Component {
        val label = line(text, rgb)
        return if (prototype is Watchman) ControlIcons.render(label) else label
    }

    private fun line(text: String, rgb: Int) = Component.text(text, TextColor.color(rgb))
        .decoration(TextDecoration.ITALIC, false)

    companion object {
        private val kitKey = NamespacedKey("arc", "cabinet")
        private val designs = entries.associateBy { it.id }

        fun byId(id: String?) = designs[id]

        fun from(item: ItemStack?): Cabinet? {
            if (item?.type != Material.BARREL) return null
            return byId(item.persistentDataContainer.get(kitKey, PersistentDataType.STRING))
        }
    }
}

private const val PANEL = "furnituresplus:furniture_panel"
private const val HINGE = "furnituresplus:furniture_hinge"

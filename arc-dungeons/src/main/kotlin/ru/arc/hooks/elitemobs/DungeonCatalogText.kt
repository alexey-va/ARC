package ru.arc.hooks.elitemobs

/** Authored recommendations exclude utility entities, equipment caps and legacy level prefixes. */
internal data class DungeonCard(
    val name: String,
    val goal: String,
    val levels: IntRange? = null,
    val short: String = name,
    val nativeTitle: String? = null,
)

private val cards = mapOf(
    "primis_adventure" to DungeonCard("Примис", "Начните с задания у места кораблекрушения.", 1..20),
    "oasis_adventure" to DungeonCard("Оазис", "Помогите жителям пустыни и отыщите вход в пирамиду.", 20..55),
    "iron_league_arena" to DungeonCard("Арена Железной лиги", "Поговорите с мастером арены и выдержите 50 волн Железной лиги.", 50..100, short = "Железная лига"),
    "diamond_league_arena" to DungeonCard("Арена Алмазной лиги", "Поговорите с мастером арены и выдержите 50 волн Алмазной лиги.", 100..150, short = "Алмазная лига"),
    "spn_skeleton_casttle" to DungeonCard("Замок скелетов", "Пройдите мимо лучников и одолейте стража замка.", 5..10),
    "spn_pillagers_base" to DungeonCard("База разбойников", "Пробейтесь к капитану разбойников.", 15..25, short = "Разбойники"),
    "spn_end_incursion" to DungeonCard("Вторжение в Энд", "Пройдите по мосту и одолейте Стража зверя.", 45..55),
    "spn_the_sakura_invaders" to DungeonCard("Захватчики Сакуры", "Остановите захватчиков и победите Эмбер.", 75..85, short = "Битва за Сакуру"),
    "spn_the_end_rescue" to DungeonCard("Спасение в Энде", "Сразитесь с Эндер-големом и Повелителем Края.", 80..100),
    "spn_ruined_fortress" to DungeonCard("Разрушенная крепость", "Найдите капитана Кирпича среди руин.", 110..125, short = "Руины крепости"),
    "spn_the_jungle" to DungeonCard("Джунгли", "Пройдите через храм и победите Вулканического короля.", 125..150),
    "spn_the_one_piece" to DungeonCard("One Piece", "Сразитесь с Луффи и его командой.", 130..140),
    "spn_the_cave_remastered" to DungeonCard("Обновлённая пещера", "Отыщите в пещере Лисрикс, мать пауков.", 160..175, short = "Пещера пауков"),
    "spn_underground_dungeon" to DungeonCard("Подземелье", "Пробейтесь через нежить к Павшему королю.", 160..175),
    "spn_corrupted_crystal" to DungeonCard("Осквернённый кристалл", "Уничтожьте Искажённый аметист.", 165..165, short = "Кристалл"),
    "spn_pirate_bay" to DungeonCard("Пиратская бухта", "Пройдите мимо пиратской стражи и победите Чёрную Бороду.", 170..180, short = "Бухта пиратов"),
    "shadow_of_the_binder_of_worlds_lair" to DungeonCard("Тень Скрепляющего миры", "Одолейте тень Скрепляющего миры.", 200..200, short = "Тень"),

    "goblin_kingdom" to DungeonCard("Королевство гоблинов", "Победите трёх вожаков гоблинов.", short = "Гоблины", nativeTitle = "The Goblin Kingdom"),
    // The four boss phases are level 100. The package's contentLevel is 50.
    "binder_of_worlds_sanctum" to DungeonCard("Скрепляющий миры", "Одолейте Скрепляющего миры во всех четырёх фазах.", 100..100, short = "Скрепляющий", nativeTitle = "The Binder Of Worlds"),
    "spn_legends_of_the_guild" to DungeonCard("Легенды гильдии", "Пройдите испытание гильдии и победите последнего противника."),
    "spn_the_hell_ring" to DungeonCard("Адское кольцо", "Победите Падшего ангела."),

    "the_climb_dungeon" to DungeonCard("Восхождение", "Одолейте трёх стражей и Повелителя нежити.", nativeTitle = "The Climb Dungeon"),
    "invasion_minidungeon" to DungeonCard("Вторжение", "Найдите Зелёного человека на космическом корабле.", nativeTitle = "The Invasion"),
    "hallosseum_lair" to DungeonCard("Галлоссеум", "Победите Даллахана.", nativeTitle = "The Hallosseum"),
    "the_deep_mines_dungeon" to DungeonCard("Глубокие шахты", "Взорвите динамит и победите демона Нижнего мира.", nativeTitle = "The Deep Mines Dungeon"),
    "the_city_dungeon" to DungeonCard("Город", "Одолейте городских стражей и королевскую охрану.", nativeTitle = "The City Dungeon"),
    "the_palace_sanctum" to DungeonCard("Дворцовое святилище", "Победите Старого каменного короля.", short = "Святилище", nativeTitle = "The Palace Sanctum"),
    "the_airship" to DungeonCard("Дирижабль", "Найдите на борту капитана Дейви и одолейте его.", nativeTitle = "The Airship"),
    "knights_castle_lair" to DungeonCard("Замок рыцаря", "Победите Карла Великого.", nativeTitle = "The Knight's Castle"),
    "yggdrasil_realm" to DungeonCard("Иггдрасиль", "Доберитесь до Локи и победите его.", nativeTitle = "Yggdrasil"),
    "the_quarry_dungeon" to DungeonCard("Каменоломня", "Одолейте кузнеца, заклинателя и мастера лифта.", nativeTitle = "The Quarry Dungeon"),
    "sewers_minidungeon" to DungeonCard("Канализация", "Найдите и одолейте Утонувшего короля.", nativeTitle = "The Sewers"),
    "catacombs_lair" to DungeonCard("Катакомбы", "Выследите Гремучника в катакомбах.", nativeTitle = "The Catacombs"),
    "the_colosseum_lair" to DungeonCard("Колизей", "Победите Лорда арены.", nativeTitle = "The Colosseum"),
    "bone_monastery_dungeon" to DungeonCard("Костяной монастырь", "Победите святого Химико.", short = "Монастырь", nativeTitle = "The Bone Monastery"),
    "craftenmines_lab_sanctum" to DungeonCard("Лаборатория Крафтенмайна", "Остановите доктора Крафтенмайна.", short = "Лаборатория", nativeTitle = "Craftenmines Sanctum"),
    "frost_palace_sanctum" to DungeonCard("Ледяной дворец", "Одолейте Королеву мороза.", nativeTitle = "The Frost Palace"),
    "the_hallowed_haunt_dynamic_dungeon" to DungeonCard("Освящённое обиталище", "Победите слизь, фантома и Очажного демона.", short = "Обиталище", nativeTitle = "The Hallowed Haunt Dungeon"),
    "steamworks_lair" to DungeonCard("Паровые мастерские", "Остановите механизм CLK-WRx702.", short = "Мастерские", nativeTitle = "The Steamworks"),
    "pirate_ship_minidungeon" to DungeonCard("Пиратский корабль", "Победите капитана Чёрную Бороду.", short = "Корабль пиратов", nativeTitle = "The Pirate Ship"),
    "under_grove_lair" to DungeonCard("Подземная роща", "Победите Гнилостную дриаду.", nativeTitle = "The Under Grove"),
    "vampire_manor_lair" to DungeonCard("Поместье вампиров", "Победите Короля вампиров.", short = "Вампиры", nativeTitle = "The Vampire Manor"),
    "the_nether_wastes_dungeon" to DungeonCard("Пустоши Незера", "Пробейтесь сквозь Обсидиановую пелену.", nativeTitle = "The Nether Wastes Dungeon"),
    "the_ruins" to DungeonCard("Руины", "Отыщите в руинах Тора и победите его.", nativeTitle = "The Ruins"),
    "beasts_sanctuary_lair" to DungeonCard("Святилище Зверя", "Победите Зверя.", short = "Логово Зверя", nativeTitle = "The Beast's Sanctuary"),
    "the_bridge_sanctum" to DungeonCard("Святилище моста", "Одолейте Древнего стража.", short = "Мост стража", nativeTitle = "The Bridge Sanctum"),
    "the_nether_bell_sanctum" to DungeonCard("Колокол Незера", "Заглушите Звон Пустоты.", nativeTitle = "The Nether Bell Sanctum"),
    "the_cave_sanctum" to DungeonCard("Святилище пещеры", "Уничтожьте Котёл.", short = "Пещера с котлом", nativeTitle = "The Cave Sanctum"),
    "north_pole_minidungeon" to DungeonCard("Северный полюс", "Победите Санта-Клауса.", nativeTitle = "The North Pole"),
    "dark_cathedral_lair" to DungeonCard("Тёмный собор", "Остановите культиста Ктулху.", nativeTitle = "The Dark Cathedral"),
    "the_dark_spire" to DungeonCard("Тёмный шпиль", "Победите Арзага Разрушителя.", nativeTitle = "The Dark Spire"),
    "fireworks_lair" to DungeonCard("Фейерверки", "Победите Спарки.", nativeTitle = "The Fireworks"),
    "the_mines_dungeon" to DungeonCard("Шахты", "Одолейте четырёх стражей и Плетельщицу душ Дайне.", nativeTitle = "The Mines Dungeon"),
)

// Story instances keep their native entry conditions. The journal only names them after discovery.
private data class Chapter(val nativeTitle: String, val name: String, val short: String = name)

private val chapters = mapOf(
    "primis_air_temple" to Chapter("Primis - Air Temple", "Храм воздуха"),
    "primis_blood_temple_sanctum" to Chapter("Primis - Blood Temple", "Храм крови"),
    "primis_counselor_quarters" to Chapter("Primis - Counselor's Quarters", "Покои советника"),
    "primis_gladius_invasion_dungeon" to Chapter("Primis - Gladius Invasion", "Штурм Гладиуса"),
    "primis_gladius_statue" to Chapter("Primis - Gladius Statue", "Статуя Гладиуса"),
    "primis_ice_elemental" to Chapter("Primis - Ice Elemental Lair", "Ледяной элементаль", "Элементаль"),
    "primis_lighthouse_keeper" to Chapter("Primis - Lighthouse Keeper", "Смотритель маяка", "Маяк Примиса"),
    "primis_rat_cellar" to Chapter("Primis - Rat Cellar", "Крысиный подвал"),
    "primis_sea_monster_lair" to Chapter("Primis - Sea Monster Lair", "Морское чудовище", "Морской зверь"),
    "primis_sewers" to Chapter("Primis - The Sewers", "Стоки Примиса"),
    "primis_storm_temple" to Chapter("Primis - Storm Temple", "Храм бури"),
    "primis_terravilla_maze" to Chapter("Primis - Terravilla Maze", "Лабиринт Терравиллы", "Лабиринт"),
    "primis_trial_of_ice" to Chapter("Primis - Trial of Ice", "Испытание льдом"),
    "primis_wolf_den" to Chapter("Primis - Wolf Den", "Волчье логово"),
    "oasis_pyramid_sanctum" to Chapter("The Oasis Pyramid", "Пирамида Оазиса"),
)

// Older books store a coloured package title, with no package id. Never rewrite a saved book.
private val bookTitles = buildMap {
    for (card in cards.values) card.nativeTitle?.let { put(it, card.name) }
    for (chapter in chapters.values) put(chapter.nativeTitle, chapter.name)
}

internal fun dungeonBookName(title: String): String {
    val clean = dungeonName(null, title)
    return bookTitles[clean.trimEnd('\'')] ?: clean
}

private val shortBookTitles = cards.values.associate { it.name to it.short } + chapters.values.associate { it.name to it.short }

internal fun shortDungeonBookName(name: String): String = shortBookTitles[name] ?: name

internal fun dungeonCard(id: String?): DungeonCard? = cards[id?.removeSuffix(".yml")]

private val packagePrefix = Regex("""^(?:⚔\s*)?(?:\[(?:dynamic|динами\p{L}*|(?:ур\.?|lvl)\s+[^\]]*)]\s*)+""", RegexOption.IGNORE_CASE)

internal fun plainDungeonText(value: String): String = plainDungeonQuestText(value.replace('§', '&'))

internal fun dungeonName(id: String?, nativeName: String?): String {
    // Unlisted legacy worlds can still have visitors. Only their title is shared with the new instance.
    val titleId = when (id?.removeSuffix(".yml")) {
        "colosseum_lair" -> "the_colosseum_lair"
        "dark_spire_minidungeon" -> "the_dark_spire"
        else -> id
    }
    return dungeonCard(titleId)?.name ?: chapters[titleId?.removeSuffix(".yml")]?.name
        ?: plainDungeonText(nativeName.orEmpty()).replace(packagePrefix, "").trim()
        .takeUnless { it.isBlank() || it.endsWith(".yml", ignoreCase = true) } ?: "Данж"
}

/** Numeric slots are local to a package. In particular slot 0 may mean Easy or Normal. */
internal fun dungeonDifficultyLabel(contentId: String?, id: String?, nativeName: String): String {
    val key = id?.lowercase()
    when (contentId?.removeSuffix(".yml")) {
        "goblin_kingdom" -> when (key) {
            "easy", "0" -> return "Лёгкая"
            "medium", "1" -> return "Средняя"
            "hard", "2" -> return "Сложная"
        }
        "spn_legends_of_the_guild" -> when (key) {
            "0" -> return "Лёгкая"
            "1" -> return "Обычная"
            "2" -> return "Легендарная"
        }
        "spn_the_hell_ring" -> when (key) {
            "0" -> return "Обычная"
            "1" -> return "Сложная"
            "2" -> return "Истребление"
        }
    }
    val name = plainDungeonText(nativeName)
    return when (name.lowercase()) {
        "easy", "лёгкий", "легкий", "легкая" -> "Лёгкая"
        "medium", "средний" -> "Средняя"
        "normal", "обычный" -> "Обычная"
        "hard", "сложный", "тяжёлый", "тяжелый" -> "Сложная"
        "mythic", "мифический" -> "Мифическая"
        "legend", "легендарный" -> "Легендарная"
        "extermination" -> "Истребление"
        else -> name
    }
}

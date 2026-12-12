package ru.arc.hooks.elitemobs

/** Authored recommendations exclude utility entities, equipment caps and legacy level prefixes. */
internal data class DungeonCard(val name: String, val goal: String, val levels: IntRange? = null)

private val cards = mapOf(
    "primis_adventure" to DungeonCard("Примис", "Начните с задания у места кораблекрушения.", 1..20),
    "oasis_adventure" to DungeonCard("Оазис", "Помогите жителям пустыни и отыщите вход в пирамиду.", 20..55),
    "iron_league_arena" to DungeonCard("Арена Железной лиги", "Выдержите 50 волн Железной лиги.", 50..100),
    "diamond_league_arena" to DungeonCard("Арена Алмазной лиги", "Выдержите 50 волн Алмазной лиги.", 100..150),
    "spn_skeleton_casttle" to DungeonCard("Замок скелетов", "Пройдите мимо лучников и одолейте стража замка.", 5..10),
    "spn_pillagers_base" to DungeonCard("База разбойников", "Пробейтесь к капитану разбойников.", 15..25),
    "spn_end_incursion" to DungeonCard("Вторжение в Энд", "Пройдите по мосту и одолейте Стража зверя.", 45..55),
    "spn_the_sakura_invaders" to DungeonCard("Захватчики Сакуры", "Остановите захватчиков и победите Эмбер.", 75..85),
    "spn_the_end_rescue" to DungeonCard("Спасение в Энде", "Сразитесь с Эндер-големом и Повелителем Края.", 80..100),
    "spn_ruined_fortress" to DungeonCard("Разрушенная крепость", "Найдите капитана Кирпича среди руин.", 110..125),
    "spn_the_jungle" to DungeonCard("Джунгли", "Пройдите через храм и победите Вулканического короля.", 125..150),
    "spn_the_one_piece" to DungeonCard("One Piece", "Сразитесь с Луффи и его командой.", 130..140),
    "spn_the_cave_remastered" to DungeonCard("Обновлённая пещера", "Отыщите в пещере Лисрикс, мать пауков.", 160..175),
    "spn_underground_dungeon" to DungeonCard("Подземелье", "Пробейтесь через нежить к Павшему королю.", 160..175),
    "spn_corrupted_crystal" to DungeonCard("Осквернённый кристалл", "Уничтожьте Искажённый аметист.", 165..165),
    "spn_pirate_bay" to DungeonCard("Пиратская бухта", "Пройдите мимо пиратской стражи и победите Чёрную Бороду.", 170..180),
    "shadow_of_the_binder_of_worlds_lair" to DungeonCard("Тень Скрепляющего миры", "Одолейте тень Скрепляющего миры.", 200..200),

    "goblin_kingdom" to DungeonCard("Королевство гоблинов", "Победите трёх вожаков гоблинов."),
    // The four boss phases are level 100. The package's contentLevel is 50.
    "binder_of_worlds_sanctum" to DungeonCard("Скрепляющий миры", "Одолейте Скрепляющего миры во всех четырёх фазах.", 100..100),
    "spn_legends_of_the_guild" to DungeonCard("Легенды гильдии", "Пройдите испытание гильдии и победите последнего противника."),
    "spn_the_hell_ring" to DungeonCard("Адское кольцо", "Победите Падшего ангела."),

    "the_climb_dungeon" to DungeonCard("Восхождение", "Одолейте трёх стражей и Повелителя нежити."),
    "invasion_minidungeon" to DungeonCard("Вторжение", "Найдите Зелёного человека на космическом корабле."),
    "hallosseum_lair" to DungeonCard("Галлоссеум", "Победите Даллахана."),
    "the_deep_mines_dungeon" to DungeonCard("Глубокие шахты", "Взорвите динамит и победите демона Нижнего мира."),
    "the_city_dungeon" to DungeonCard("Город", "Одолейте городских стражей и королевскую охрану."),
    "the_palace_sanctum" to DungeonCard("Дворцовое святилище", "Победите Старого каменного короля."),
    "the_airship" to DungeonCard("Дирижабль", "Найдите на борту капитана Дейви и одолейте его."),
    "knights_castle_lair" to DungeonCard("Замок рыцаря", "Победите Карла Великого."),
    "yggdrasil_realm" to DungeonCard("Иггдрасиль", "Доберитесь до Локи и победите его."),
    "the_quarry_dungeon" to DungeonCard("Каменоломня", "Одолейте кузнеца, заклинателя и мастера лифта."),
    "sewers_minidungeon" to DungeonCard("Канализация", "Найдите и одолейте Утонувшего короля."),
    "catacombs_lair" to DungeonCard("Катакомбы", "Выследите Гремучника в катакомбах."),
    "the_colosseum_lair" to DungeonCard("Колизей", "Победите Лорда арены."),
    "bone_monastery_dungeon" to DungeonCard("Костяной монастырь", "Победите святого Химико."),
    "craftenmines_lab_sanctum" to DungeonCard("Лаборатория Крафтенмайна", "Остановите доктора Крафтенмайна."),
    "frost_palace_sanctum" to DungeonCard("Ледяной дворец", "Одолейте Королеву мороза."),
    "the_hallowed_haunt_dynamic_dungeon" to DungeonCard("Освящённое обиталище", "Победите слизь, фантома и Очажного демона."),
    "steamworks_lair" to DungeonCard("Паровые мастерские", "Остановите механизм CLK-WRx702."),
    "pirate_ship_minidungeon" to DungeonCard("Пиратский корабль", "Победите капитана Чёрную Бороду."),
    "under_grove_lair" to DungeonCard("Подземная роща", "Победите Гнилостную дриаду."),
    "vampire_manor_lair" to DungeonCard("Поместье вампиров", "Победите Короля вампиров."),
    "the_nether_wastes_dungeon" to DungeonCard("Пустоши Незера", "Пробейтесь сквозь Обсидиановую пелену."),
    "the_ruins" to DungeonCard("Руины", "Отыщите в руинах Тора и победите его."),
    "beasts_sanctuary_lair" to DungeonCard("Святилище Зверя", "Победите Зверя."),
    "the_bridge_sanctum" to DungeonCard("Святилище моста", "Одолейте Древнего стража."),
    "the_nether_bell_sanctum" to DungeonCard("Колокол Незера", "Заглушите Звон Пустоты."),
    "the_cave_sanctum" to DungeonCard("Святилище пещеры", "Уничтожьте Котёл."),
    "north_pole_minidungeon" to DungeonCard("Северный полюс", "Победите Санта-Клауса."),
    "dark_cathedral_lair" to DungeonCard("Тёмный собор", "Остановите культиста Ктулху."),
    "the_dark_spire" to DungeonCard("Тёмный шпиль", "Победите Арзага Разрушителя."),
    "fireworks_lair" to DungeonCard("Фейерверки", "Победите Спарки."),
    "the_mines_dungeon" to DungeonCard("Шахты", "Одолейте четырёх стражей и Плетельщицу душ Дайне."),
)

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
    return dungeonCard(titleId)?.name ?: plainDungeonText(nativeName.orEmpty()).replace(packagePrefix, "").trim()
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

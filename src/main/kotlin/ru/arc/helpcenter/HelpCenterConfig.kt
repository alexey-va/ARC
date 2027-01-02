package ru.arc.helpcenter

import net.kyori.adventure.key.Key
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import java.nio.file.Path
import java.util.UUID

data class HelpCenterCommandText(
    val label: String,
    val description: String,
    val keywords: String,
)

data class HelpCenterIntentText(
    val label: String,
    val description: String,
    val keywords: String,
)

data class HelpCenterSettings(
    val enabled: Boolean,
    val maxHomes: Int,
    val maxSearchResults: Int,
    val loadTimeoutSeconds: Long,
    private val text: Map<String, String>,
    private val actions: Map<String, String>,
    private val commands: Map<String, HelpCenterCommandText>,
    private val intents: Map<String, HelpCenterIntentText>,
    val decorationFont: String = "",
    val searchAi: HelpCenterSearchOptions = HelpCenterSearchOptions(),
    private val guides: Map<String, HelpCenterGuideText> = HelpCenterGuideCatalog.topics.associate { it.id to it.defaults },
    val personalHotkeysEnabled: Boolean = true,
) {
    fun text(key: String): String = text.getValue(key)

    fun action(id: String): String = actions.getValue(id)

    fun command(id: String): HelpCenterCommandText = commands.getValue(id)

    fun intent(id: String): HelpCenterIntentText = intents.getValue(id)

    fun guide(id: String): HelpCenterGuideText = guides.getValue(id)
}

class HelpCenterConfig(private val config: Config) {
    fun snapshot(): HelpCenterSettings {
        val maxHomes = config.integer("limits.max-homes", 12)
        val maxSearchResults = config.integer("limits.max-search-results", 8)
        val loadTimeoutSeconds = config.long("limits.load-timeout-seconds", 3)
        require(maxHomes in 1..32) { "Help center max-homes must be in 1..32" }
        require(maxSearchResults in 1..32) { "Help center max-search-results must be in 1..32" }
        require(loadTimeoutSeconds in 1..10) { "Help center load-timeout-seconds must be in 1..10" }
        val decorationFont = config.string("presentation.font", "").trim()
        require(decorationFont.isEmpty() || Key.parseable(decorationFont)) { "Help center presentation.font must be a namespaced font key or empty" }
        return HelpCenterSettings(
            enabled = config.bool("enabled", true),
            personalHotkeysEnabled = config.bool("hotkeys.enabled", true),
            maxHomes = maxHomes,
            maxSearchResults = maxSearchResults,
            loadTimeoutSeconds = loadTimeoutSeconds,
            decorationFont = decorationFont,
            searchAi = HelpCenterSearchOptions(
                enabled = config.bool("search.ai.enabled", false),
                model = config.string("search.ai.model", "google/gemini-2.5-flash-lite").trim(),
                maxOutputTokens = config.integer("search.ai.max-output-tokens", 128),
                enabledPlayerUuids = config.stringList("search.ai.enabled-player-uuids", emptyList()).map { value ->
                    val raw = value.trim()
                    val uuid = runCatching { UUID.fromString(raw) }.getOrElse { failure ->
                        throw IllegalArgumentException("Help center search.ai.enabled-player-uuids must contain canonical UUIDs", failure)
                    }
                    require(uuid.toString().equals(raw, ignoreCase = true)) {
                        "Help center search.ai.enabled-player-uuids must contain canonical UUIDs"
                    }
                    uuid
                }.toSet(),
            ),
            text = DEFAULT_TEXT.mapValues { (key, fallback) -> required("text.$key", fallback) },
            actions = DEFAULT_ACTIONS.mapValues { (id, fallback) -> required("actions.$id", fallback) },
            commands = COMMANDS.mapValues { (id, fallback) ->
                HelpCenterCommandText(
                    label = required("commands.$id.label", fallback.label),
                    description = required("commands.$id.description", fallback.description),
                    keywords = required("commands.$id.keywords", fallback.keywords),
                )
            },
            intents = INTENTS.mapValues { (id, fallback) ->
                HelpCenterIntentText(
                    label = required("intents.$id.label", fallback.label),
                    description = required("intents.$id.description", fallback.description),
                    keywords = required("intents.$id.keywords", fallback.keywords),
                )
            },
            guides = HelpCenterGuideCatalog.topics.associate { topic ->
                val fallback = topic.defaults
                topic.id to HelpCenterGuideText(
                    title = required("guides.${topic.id}.title", fallback.title),
                    description = required("guides.${topic.id}.description", fallback.description),
                    body = required("guides.${topic.id}.body", fallback.body),
                    keywords = required("guides.${topic.id}.keywords", fallback.keywords),
                )
            },
        )
    }

    private fun required(path: String, fallback: String): String = config.string(path, fallback).also { value ->
        require(value.isNotBlank()) { "Help center value '$path' cannot be blank" }
        require(value.length <= 2_000) { "Help center value '$path' is too long" }
    }

    companion object {
        private const val RESOURCE = "help-center.yml"

        private val DEFAULT_ACTIONS = linkedMapOf(
            "rtp-vanilla" to "arc rtp vanilla",
            "rtp-mining" to "arc rtp mining",
            "rtp-biomes" to "arc rtp survival",
            "quest-display" to "rank quest-display",
        )

        fun load(dataPath: Path): HelpCenterConfig {
            val source = ConfigManager.ofModule(dataPath, RESOURCE)
            source.mergeMissingFromBundled("modules/$RESOURCE")
            refreshGuideDefaults(source)
            return HelpCenterConfig(source)
        }

        private fun refreshGuideDefaults(config: Config) {
            val defaults = HelpCenterGuideCatalog.byId.getValue("backpack").defaults
            var changed = HelpCenterCopyUpgrade.guides(config, DEFAULT_TEXT)
            fun replaceDefault(path: String, replacement: String, vararg previous: String) {
                if (config.string(path) !in previous) return
                config.setString(path, replacement)
                changed = true
            }
            val casino = HelpCenterGuideCatalog.byId.getValue("casino").defaults
            replaceDefault("guides.casino.description", casino.description, "Найти физический стол и посмотреть правила игры.")
            replaceDefault("guides.casino.keywords", casino.keywords,
                "казино карты дурак боулинг рулетка блекджек блэкджек покер слоты автоматы ставка игры")
            replaceDefault("guides.casino.body", casino.body,
                """
                <color:#f4bd6a>Перед ставкой</color>
                Команда /казино перенесёт вас к игровым столам. Выберите стол или автомат. Перед подтверждением прочитайте правила и проверьте ставку.

                <color:#f4bd6a>Игра с друзьями</color>
                Пригласите друзей за стол через меню игры. Выигрыш не гарантирован.
                """.trimIndent(),
            )
            replaceDefault("guides.graves.body", HelpCenterGuideCatalog.byId.getValue("graves").defaults.body,
                """
                <color:#f4bd6a>Где искать</color>
                После смерти проверьте свои могилы. Когда есть активная могила, главное меню показывает отдельную кнопку для неё. Откройте список и проверьте место и доступные действия.

                <color:#f4bd6a>Что можно вернуть</color>
                Возврат на прежнее место и могила — разные возможности. Не рассчитывайте на восстановление предметов, которых нет в могиле или другом хранилище.
                """.trimIndent(),
            )
            val warps = HelpCenterGuideCatalog.byId.getValue("player-warps").defaults
            replaceDefault("guides.player-warps.description", warps.description, "Найти место на сервере или посетить постройку игрока.")
            replaceDefault("guides.player-warps.keywords", warps.keywords, "варпы варп warp warps warby pw точки посетить магазин телепорт энд край end")
            replaceDefault("guides.player-warps.body", warps.body,
                """
                <color:#f4bd6a>Варпы сервера</color>
                Введите /варпы и выберите место. В Энд можно попасть и по команде <color:#85dfc4>/warp end</color>. Если появился портал, войдите в него.

                <color:#f4bd6a>Варпы игроков</color>
                Разверните «Варпы игроков» и выберите место. В карточке проверьте владельца, мир и цену. Для перехода нажмите «Телепортироваться».
                """.trimIndent(),
            )
            replaceDefault("guides.shops.body", HelpCenterGuideCatalog.byId.getValue("shops").defaults.body,
                """
                <color:#f4bd6a>Перед покупкой</color>
                В <color:#9bd48d>«Магазинах»</color> введите название или ник владельца. В карточке проверьте цену перехода. На месте сверьте товар, количество и цену покупки.

                <color:#f4bd6a>Покупка по коду</color>
                Для точной покупки по известному пути товара существует /buy <путь> <количество>. Путь берётся из конкретного каталога; он не является названием предмета наугад.
                """.trimIndent(),
            )
            // Spawn and Survival intentionally omit the separate /buy instructions.
            replaceDefault("guides.shops.body",
                """
                В <color:#9bd48d>«Магазинах»</color> введите название или ник владельца.
                В карточке магазина откройте <color:#c4a7e7>«Отзывы»</color>. На месте сверьте товар, количество и цену покупки.
                """.trimIndent(),
                """
                В <color:#9bd48d>«Магазинах»</color> введите название или ник владельца.
                В карточке проверьте цену перехода. На месте сверьте товар, количество и цену покупки.
                """.trimIndent(),
            )
            replaceDefault("text.shops-hint", DEFAULT_TEXT.getValue("shops-hint"),
                "<#e8dfd2>В карточке магазина указана <#f4d87a>цена перехода<#e8dfd2>.",
                "<color:#e8dfd2>В карточке магазина указана <color:#f4d87a>цена перехода<color:#e8dfd2>.")
            replaceDefault("text.warp-teleport-tooltip", DEFAULT_TEXT.getValue("warp-teleport-tooltip"),
                "<#e8dfd2>Перейти к этому варпу с обычными условиями сервера.",
                "<color:#e8dfd2>Перейти к этому варпу с обычными условиями сервера.")
            val oldInterfaceBody = "<italic:false><#e8dfd2>Выберите панели и подсказки, которые хотите видеть.<newline>Ресурспак применяется при следующем входе."
            val oldInterfaceTip = "<italic:false><#e8dfd2>Панель, Tab, информация о блоках и предпросмотр контейнеров.<newline>Посохи, частицы, ресурспак и полоса автототема."
            replaceDefault("text.settings-interface-body", DEFAULT_TEXT.getValue("settings-interface-body"),
                oldInterfaceBody, oldInterfaceBody.replace("<#", "<color:#"))
            replaceDefault("text.settings-interface-tooltip", DEFAULT_TEXT.getValue("settings-interface-tooltip"),
                oldInterfaceTip, oldInterfaceTip.replace("<#", "<color:#"))
            replaceDefault("guides.interface.body", HelpCenterGuideCatalog.byId.getValue("interface").defaults.body,
                """
                <color:#f4bd6a>Что видно на экране</color>
                Откройте настройки интерфейса. Здесь собраны боковая панель, список игроков, отображение квестов, подсказки о блоках, посохи и предпросмотр контейнеров.

                <color:#f4bd6a>Дополнительные настройки</color>
                Доступные переключатели частиц, автототема и ресурспака находятся там же. Меняйте нужный элемент и проверяйте результат в игре.
                """.trimIndent(),
            )
            val previousAnnouncements = "<#e6fff3>Системные объявления RusCrafting в чате.<newline><#e8dfd2>Отключите их, если хотите меньше<newline>информационных сообщений от сервера.<newline>Это отдельная настройка от режима чата.<newline><newline><#d7b486>Нажмите, чтобы включить или выключить."
            replaceDefault("text.legacy-settings-notifications-tooltip", DEFAULT_TEXT.getValue("legacy-settings-notifications-tooltip"),
                previousAnnouncements, previousAnnouncements.replace("<#", "<color:#"),
                "<color:#e8dfd2>Переключить системные объявления RusCrafting.")
            replaceDefault("text.main-cosmetics-label", DEFAULT_TEXT.getValue("main-cosmetics-label"),
                "<#f3a2c9>Косметика", "<color:#f3a2c9>Косметика")
            replaceDefault("text.cosmetics-title", DEFAULT_TEXT.getValue("cosmetics-title"),
                "<#f3a2c9>Косметика", "<color:#f3a2c9>Косметика")
            replaceDefault("text.cosmetics-tooltip", DEFAULT_TEXT.getValue("cosmetics-tooltip"),
                "<#e8dfd2>Головные уборы, вещи на спину, воздушные шары и эффекты частиц.", "<color:#e8dfd2>Головные уборы, вещи на спину, воздушные шары и эффекты частиц.")
            replaceDefault("commands.particles.description", COMMANDS.getValue("particles").description,
                "Включить или выключить личные частицы")
            val wardrobe = HelpCenterGuideCatalog.byId.getValue("particles").defaults
            replaceDefault("guides.particles.title", wardrobe.title,
                "Личные частицы")
            replaceDefault("guides.particles.description", wardrobe.description,
                "Настроить отображение личных эффектов.")
            replaceDefault("guides.particles.body", wardrobe.body,
                wardrobe.body.substringAfter("\n\n"),
                "Откройте настройки интерфейса и найдите личные частицы. Доступный переключатель включает или выключает ваш эффект.\n\nЭто не управление всеми эффектами мира: боевые способности, события и эффекты других игровых механик имеют собственные правила.")
            replaceDefault("guides.particles.keywords", wardrobe.keywords,
                "гардероб косметика образ образы шапки крылья спутники шары модель рюкзака частицы эффекты партиклы скрыть отключить",
                "частицы эффекты партиклы pp playerparticles косметика отключить")
            val messages = HelpCenterGuideCatalog.byId.getValue("messages").defaults
            val basicChat = HelpCenterGuideCatalog.basicChat
            replaceDefault("guides.messages.description", messages.description, basicChat.description)
            replaceDefault("guides.messages.body", messages.body, basicChat.body,
                """
                В <color:#f4bd6a>локальном чате</color> вы пишете игрокам рядом, в <color:#f4bd6a>глобальном</color> — всей сети.
                Канал можно сменить в настройках.
                Чтобы написать лично, выберите собеседника в разделе «Игроки».

                Откройте <color:#f4bd6a>Настройки → Общение → Игнор</color> и выберите игрока.
                Отдельно можно скрыть его сообщения, ник в TAB и самого игрока в мире.
                Игрок по-прежнему видит вас. Игнор не защищает от урона.

                <color:#85dfc4>/ignore Ник</color> скроет всё сразу. Повторите команду, чтобы снять игнор.
                <color:#85dfc4>/ignorelist</color> покажет, чьи сообщения вы скрыли.
                """.trimIndent(),
            )
            replaceDefault("guides.messages.keywords", messages.keywords, basicChat.keywords)
            val fishing = HelpCenterGuideCatalog.byId.getValue("fishing").defaults
            replaceDefault("guides.fishing.description", fishing.description, "Возьмите обычную удочку. Оставьте место для улова.")
            replaceDefault("guides.fishing.body", fishing.body,
                """
                <color:#85dfc4>/fish</color> — атлас с рисунками. <color:#85dfc4>/fish text</color> — список рыб.
                На спавне ловля по атласу уже включена.
                На Выживании включите её в атласе или командой <color:#85dfc4>/fish on</color>.
                Команда <color:#85dfc4>/fish off</color> вернёт обычную рыбалку на Выживании.

                Забросьте удочку. При сигнале <color:#f4d87a>«Клюёт!»</color> нажмите <color:#85dfc4>ПКМ</color>.
                Дальше нажимайте <color:#85dfc4>ЛКМ или ПКМ</color>. Для отмены смените слот.
                <color:#86dcf1>Подсечка</color> · Нажмите, когда ● войдёт в <color:#9bd48d>зелёную зону</color>.
                <color:#86dcf1>Натяжение</color> · Держите ● в зоне до 100%. При рывке сделайте паузу.
                <color:#86dcf1>Погоня</color> · Следуйте за рыбой. Клик двигает ● вправо, пауза — влево.

                Улов с Выживания — для коллекции и <color:#86dcf1>витрины рыболова</color>.
                Слышите хрюканье? Закиньте тесто к тростнику.
                <color:#f3a2c9>Рыба-свинья</color> — трофей в обоих мирах. Матео её не принимает.

                В баре <color:#f4bd6a>Матео</color> принимает только 16 видов по заказу <color:#f4d87a>«Улов со спавна»</color>.
                Нажмите <color:#85dfc4>ПКМ по Матео</color>. Выберите «Сдать продукты».
                Положите улов в ячейки справа. Проверьте цену и недельный лимит.
                Нажмите <color:#9bd48d>«Продать»</color>.
                """.trimIndent(),
            )
            val skills = HelpCenterGuideCatalog.byId.getValue("skills").defaults
            replaceDefault("guides.skills.description", skills.description,
                "Развивать способности обычными игровыми действиями.",
                "У каждого навыка свои знания. Запас силы общий.",
                "Очки навыков общие. У каждого навыка свои знания.",
            )
            replaceDefault("guides.skills.body", skills.body,
                """
                Выполняйте действия из описания навыка. Например, добывайте руду киркой.
                За каждый новый уровень вы получаете <color:#c4abff>знания</color> этого навыка.

                Развивая навыки, вы повышаете <color:#c4abff>общий уровень</color>. С ним растёт запас <color:#c4abff>силы</color>.
                Каждый уровень способности занимает часть силы.

                В <color:#c4abff>/skills</color> выберите навык. Откройте нужную способность.
                Проверьте, хватает ли знаний и свободной силы.
                Нажмите <color:#9bd48d>«Изучить способность»</color>.
                """.trimIndent(),
                """
                Занятия указаны в описании навыка. Бег и прыжки развивают <color:#c4abff>Ловкость</color>.
                Опыт начисляется сам с небольшой задержкой. В креативе его нет.

                Новый уровень навыка даёт <color:#f4d87a>знания этого навыка</color> и <color:#c4abff>опыт персонажа</color>.
                Этот опыт повышает <color:#c4abff>уровень персонажа</color> и даёт <color:#f4d87a>очки навыков</color>.

                В <color:#c4abff>/skills</color> выберите навык. Откройте нужную способность.
                На каждый её уровень уходит <color:#f4d87a>1 очко</color> и указанное число знаний.
                Нажмите <color:#9bd48d>«Изучить способность»</color>.
                """.trimIndent(),
                "Откройте навыки и выберите интересующий. Меню показывает уровень, прогресс и связанные способности. " +
                    "Выполняйте действия этого навыка, чтобы продвигаться дальше.\n\n" +
                    "Навык, профессия и ранг развиваются отдельно. Их условия и эффекты смотрите в соответствующих разделах.",
            )
            replaceDefault("guides.skills.keywords", skills.keywords,
                "навыки auraskills skills способности умения прокачка опыт уровень",
                "навыки способности умения знания свободная сила прокачка опыт общий уровень изучить улучшить skills stats adapt",
                "навыки способности умения знания свободная сила прокачка опыт общий уровень изучить улучшить skills stats adapt очки навыков знания навыка уровень персонажа опыт персонажа ловкость бег прыжки auraskills",
            )
            replaceDefault("commands.skills.description", COMMANDS.getValue("skills").description, "Навыки и их развитие")
            replaceDefault("commands.skills.keywords", COMMANDS.getValue("skills").keywords, "auraskills способности развитие")
            replaceDefault("text.my-skills-tooltip", DEFAULT_TEXT.getValue("my-skills-tooltip"), "<color:#e6fff3>Открыть навыки и их развитие.")
            // Config expands MiniMessage hex shorthand when reading an existing YAML file.
            replaceDefault("text.highlights-drawers-label", DEFAULT_TEXT.getValue("highlights-drawers-label"),
                "<color:#f4d87a>Шкафы для хранения ›")
            replaceDefault("text.highlights-furniture-label", DEFAULT_TEXT.getValue("highlights-furniture-label"),
                "<color:#ffb277>Мебель и ткани ›")
            replaceDefault("text.highlights-pylon-label", DEFAULT_TEXT.getValue("highlights-pylon-label"),
                "<color:#85dfc4>Исследования Pylon ›")
            replaceDefault("guides.drawers.title", HelpCenterGuideCatalog.byId.getValue("drawers").defaults.title,
                "Шкафы для хранения")
            replaceDefault("guides.furniture.title", HelpCenterGuideCatalog.byId.getValue("furniture").defaults.title,
                "Мебель и ткани")
            replaceDefault("intents.pylon.label", INTENTS.getValue("pylon").label, "Исследования Pylon")
            replaceDefault("text.highlights-tooltip", DEFAULT_TEXT.getValue("highlights-tooltip"),
                "<color:#e8dfd2>Путевые якоря, рюкзаки и шкафы.<newline>Зачарования, маунты и рабочие смены.<newline>Мебель, огород и рыбалка.",
                "<color:#e8dfd2>Путевые якоря, рюкзаки и шкафы.<newline>Зачарования, маунты и рабочие смены.<newline>Мебель, огород, рыбалка и Pylon.",
            )
            replaceDefault("intents.pylon.description", INTENTS.getValue("pylon").description,
                "Как собрать лупу, получить очки и открыть предметы на Survival.",
                "Как сделать лупу, заработать очки и открыть предметы на Survival.",
            )
            replaceDefault("intents.highlights.description", INTENTS.getValue("highlights").description,
                "Путевые якоря, рюкзаки, шкафы, зачарования, маунты, рабочие смены, мебель, огород и рыбалка.",
                "Путевые якоря, рюкзаки, шкафы, зачарования, маунты, рабочие смены, мебель, огород, рыбалка и Pylon.",
            )
            replaceDefault("text.ignore-player-body", DEFAULT_TEXT.getValue("ignore-player-body"),
                "<color:#ffffff>○ Видно    <color:#9bd48d>✔ Скрыто для вас<newline><color:#e8dfd2>Чат включает сообщения о входе и выходе.<newline>Игнор не скрывает вас и не защищает от урона.",
            )
            replaceDefault("text.ignore-all-body", DEFAULT_TEXT.getValue("ignore-all-body"),
                "<color:#f4bd6a>Сейчас вы игнорируете всех игроков.<newline><color:#e8dfd2>Отключите общий игнор, чтобы снова действовали<newline>настройки для отдельных игроков.",
            )
            replaceDefault("guides.backpack.description", defaults.description,
                "Расширьте рюкзак с 9 до 108 ячеек. На последнем уровне четыре страницы по 27.",
                "Надеть рюкзак и открыть его содержимое.", "В рюкзаке 9 ячеек. С улучшениями их станет 18 или 27.",
            )
            val singleShiftBackpack = """
                Сделайте рюкзак <color:#f4bd6a>I уровня</color> на верстаке.
                <color:#85dfc4>/backpack</color> — надеть и улучшить рюкзак.
                Там же можно бесплатно сменить облик и узнать мир и координаты рюкзака.

                <color:#f4bd6a>В воздухе</color>
                <color:#85dfc4>ПКМ</color> — меню рюкзака в руке.
                <color:#85dfc4>Shift + ПКМ</color> — открыть рюкзак в руке.
                <color:#85dfc4>Shift + ЛКМ</color> — пустой рукой открыть надетый.
                <color:#b6cddd>Смена клавиш в «Настройках» → «Управление».</color>

                <color:#f4bd6a>На земле</color>
                <color:#85dfc4>Shift + ПКМ</color> — поставить на блок сверху.
                <color:#b6cddd>Пустой рукой поставите надетый рюкзак.</color>
                <color:#85dfc4>ПКМ</color> — открыть вещи.
                <color:#85dfc4>ЛКМ</color> — открыть настройки.
                <color:#85dfc4>Shift + ПКМ</color> — надеть рюкзак с земли.
            """.trimIndent()
            replaceDefault("guides.backpack.body", defaults.body,
                singleShiftBackpack, singleShiftBackpack.replace("надеть рюкзак с земли", "забрать рюкзак с земли"),
                """
                <color:#f4bd6a>На верстаке</color>
                Положите <color:#f4bd6a>сундук</color> в центр, <color:#f4bd6a>нить</color> над ним, а в остальные ячейки — по куску <color:#f4bd6a>кожи</color>.
                Наденьте рюкзак в <color:#85dfc4>/arc backpack</color>. Там же его можно улучшить и бесплатно сменить внешний вид.

                <color:#f4bd6a>Как открыть</color>
                <color:#85dfc4>ПКМ в воздухе</color> — меню рюкзака в руке.
                <color:#85dfc4>Shift + ПКМ в воздухе</color> — открыть вещи в рюкзаке в руке.
                <color:#85dfc4>Shift + ЛКМ в воздухе</color> — открыть вещи в надетом рюкзаке пустой рукой.
                Выбор сочетания — «Настройки» → «Управление».

                <color:#f4bd6a>На земле</color>
                <color:#85dfc4>Shift + ПКМ по верху блока</color> — поставить рюкзак из руки. С пустой рукой поставите надетый.
                <color:#85dfc4>Shift + ПКМ по рюкзаку</color> — забрать в инвентарь.
                <color:#85dfc4>ПКМ</color> — открыть вещи.
                <color:#85dfc4>ЛКМ</color> — настройки.
                Мир и координаты рюкзака видны в <color:#85dfc4>/arc backpack</color>.

                <color:#f4bd6a>Чармы</color>
                Откройте вещи и выберите <color:#85dfc4>«Чармы»</color> в нижнем ряду. Там есть рецепты и три ячейки для разных чармов.
                Бонусы действуют, пока рюкзак надет.
                """.trimIndent(),
                """
                <color:#f4bd6a>На верстаке</color>
                Положите <color:#f4bd6a>сундук</color> в центр, <color:#f4bd6a>нить</color> над ним, а в остальные ячейки — по куску <color:#f4bd6a>кожи</color>.
                Готовый рюкзак можно выиграть в кейсах на спавне. <color:#85dfc4>Облик меняется бесплатно.</color>

                <color:#f4bd6a>В руке</color>
                <color:#85dfc4>ПКМ в воздухе</color> — меню рюкзака. <color:#85dfc4>Shift + ПКМ в воздухе</color> — открыть вещи.
                <color:#85dfc4>ПКМ по верху блока</color> — поставить рюкзак.

                <color:#f4bd6a>За спиной · пустая рука</color>
                <color:#85dfc4>Shift + ЛКМ в воздухе</color> — открыть вещи.
                <color:#85dfc4>Shift + ПКМ по верху блока</color> — поставить рюкзак.

                <color:#f4bd6a>На земле</color>
                <color:#85dfc4>ПКМ</color> — открыть вещи. <color:#85dfc4>ЛКМ</color> — настройки. Там можно надеть рюкзак или сменить внешний вид.
                <color:#85dfc4>Shift + ЛКМ</color> — забрать в инвентарь.
                Выбор сочетания — /arc backpack → «Настройки» → «Управление».
                """.trimIndent(),
                """
                На верстаке положите сундук в центр, нить над ним и семь кож в остальные ячейки. Возьмите рюкзак в основную руку и нажмите ПКМ в воздухе, чтобы открыть меню снаряжения. Оно также доступно по /arc backpack.

                Shift + ЛКМ в воздухе открывает сначала рюкзак в основной руке, а если там его нет — надетый. С рюкзаком в руке работает и Shift + ПКМ.

                Чтобы поставить рюкзак, нажмите Shift + ПКМ по верхней грани блока. С рюкзаком в руке поставится он, с пустой рукой — надетый.
                ПКМ по рюкзаку откроет его содержимое. Shift + ПКМ наденет его, если слот свободен. Shift + ЛКМ откроет настройки, где можно забрать рюкзак в инвентарь.

                В /arc backpack можно сменить внешний вид, положение и увеличить вместимость с 9 до 18 или 27 ячеек. Для надетого рюкзака можно назначить сочетание в «Горячих клавишах».
                """.trimIndent(),
                "Откройте «Мой профиль» → «Рюкзак» или введите /arc backpack. Здесь можно надеть или снять рюкзак.\n\n" +
                    "Чтобы открывать надетый рюкзак прямо во время игры, назначьте ему сочетание в разделе «Горячие клавиши».",
                "На верстаке положите сундук в центр, нить над ним и семь кож в остальные ячейки. " +
                    "Возьмите рюкзак в руку и откройте «Мой профиль» → «Рюкзак» или введите /arc backpack.\n\n" +
                    "Чтобы поставить надетый рюкзак, нажмите Shift + ПКМ пустой основной рукой по верхней стороне блока. " +
                    "В меню рюкзака откройте «Положение рюкзака», чтобы выбрать способ носки. " +
                    "Для открытия можно назначить сочетание в разделе «Горячие клавиши».",
            )
            replaceDefault("guides.backpack.keywords", defaults.keywords,
                "рюкзак рюкзаки сумка рецепт крафт скрафтить сделать надеть снять открыть поставить забрать вещи вместимость улучшить облик скин рюкзака кейсы горячие клавиши arc backpack страницы координаты найти потерял чарм чармы талисман амулет высокий шаг мягкая посадка пловец тихий ход baubles",
                "рюкзак рюкзаки сумка рецепт крафт скрафтить сделать надеть снять открыть поставить забрать вещи вместимость улучшить облик скин рюкзака кейсы горячие клавиши arc backpack",
                "рюкзак сумка надеть снять открыть вещи вместимость backpack",
                "рюкзак сумка рецепт крафт надеть снять открыть поставить вещи вместимость backpack",
            )
            replaceDefault("guides.drawers.body", HelpCenterGuideCatalog.byId.getValue("drawers").defaults.body,
                """
                <color:#85dfc4>ПКМ</color> — положить стопку из руки. <color:#85dfc4>Двойной ПКМ</color> — все такие предметы.
                <color:#85dfc4>ПКМ пустой рукой</color> — узнать количество и вместимость.
                <color:#85dfc4>ЛКМ</color> — взять один предмет, <color:#85dfc4>в присяде</color> — стопку. Остаток выпадет у ног, если места мало.
                <color:#85dfc4>СКМ</color> по значку выбирает предмет из инвентаря, по корпусу — такую же бочку.

                <color:#85dfc4>ПКМ бочкой</color> по грани бочки или контроллера ставит её вплотную.
                В выживании держите <color:#85dfc4>ЛКМ</color>, чтобы сломать бочку. Первый удар по фасаду берёт предмет, при поломке остальное выпадает. В творческом ломайте сбоку.
                """.trimIndent(),
                """
                <color:#f4bd6a>На верстаке</color>
                <color:#f4bd6a>Кусочек железа</color> + <color:#f4bd6a>1, 2 или 4 обычные бочки</color>. Сколько бочек возьмёте, столько отделений и получите.

                <color:#f4bd6a>Как пользоваться</color>
                <color:#85dfc4>ПКМ</color> — положить стопку. <color:#85dfc4>Двойной ПКМ</color> — все такие предметы. <color:#85dfc4>ПКМ пустой рукой</color> покажет остаток и вместимость.
                <color:#85dfc4>ЛКМ</color> — взять предмет, <color:#85dfc4>Shift + ЛКМ</color> — стопку. Лишнее выпадет у ног.
                <color:#85dfc4>СКМ</color> по значку выбирает предмет из инвентаря, по корпусу — такую же бочку.

                <color:#f4bd6a>Как собрать и разобрать шкаф</color>
                Поставьте бочки вплотную к контроллеру или друг к другу. Разложите по ячейкам образцы и дважды нажмите <color:#85dfc4>ПКМ по контроллеру</color>, чтобы рассортировать вещи.
                Чтобы снять бочку, удерживайте <color:#85dfc4>ЛКМ</color>. Содержимое выпадет. В творческом <color:#85dfc4>ЛКМ</color> ломает бочку с любой грани, даже по ячейке.
                """.trimIndent(),
            )
            replaceDefault("guides.drawer-recipes.description", HelpCenterGuideCatalog.byId.getValue("drawer-recipes").defaults.description,
                "Все 10 рецептов есть в книге верстака. Раскладка любая.",
            )
            val controller = HelpCenterGuideCatalog.byId.getValue("drawer-controller").defaults
            replaceDefault("guides.drawer-controller.description", controller.description,
                "Один блок распределяет предметы по бочкам.",
                "Общий склад объединяет доступные вам бочки.",
            )
            replaceDefault("guides.drawer-controller.keywords", controller.keywords,
                "контроллер ящиков шкаф ящик бочка сеть склад сортировка автосортировка разложить воронка загрузка выгрузка автоматизация крафт рецепт компаратор arcdrawers",
                "контроллер ящиков шкаф ящик бочка сеть общий склад сложить похожее печь фасад сортировка автосортировка разложить воронка загрузка выгрузка автоматизация крафт рецепт компаратор arcdrawers",
            )
            replaceDefault("guides.drawer-controller.body", controller.body,
                """
                Рецепт — <color:#f4bd6a>плавильная печь + редстоуновый компаратор + медный слиток</color>.
                Соедините контроллер и бочки грань к грани. Радиус — <color:#f4bd6a>12 шагов</color> по цепочке в загруженных чанках.

                Положите в отделения образцы для сортировки.
                <color:#85dfc4>ПКМ</color> по фасаду — разложить стопку из руки.
                <color:#85dfc4>Двойной ПКМ</color> — разложить всё подходящее из инвентаря.
                Для загрузки направьте воронку в контроллер, для выгрузки поставьте её под бочкой.
                """.trimIndent(),
                """
                Рецепт — <color:#f4bd6a>плавильная печь + редстоуновый компаратор + медный слиток</color>.
                Соедините контроллер и бочки грань к грани. Радиус — <color:#f4bd6a>12 шагов</color> по цепочке в загруженных чанках.
                При наведении только вы видите контур бочек и сводку на лицевой панели контроллера. В сводке видно, сколько бочек подключено и сколько ячеек занято.

                Положите по одному предмету в нужные ячейки, чтобы контроллер знал, куда складывать такие же.
                <color:#85dfc4>ПКМ</color> по фасаду — разложить стопку из руки.
                <color:#85dfc4>Двойной ПКМ</color> — разложить всё подходящее из инвентаря.
                Для загрузки направьте воронку в контроллер, для выгрузки поставьте её под бочкой.
                """.trimIndent(),
                """
                <color:#85dfc4>ПКМ по фасаду печи</color> — открыть склад. <color:#85dfc4>Shift + ПКМ</color> — положить стопку из руки.
                Если держите бочку с отделениями, <color:#85dfc4>ПКМ</color> поставит её вплотную к печи.

                У каждого вида свой значок. Точный запас виден при наведении.
                <color:#f4bd6a>Сверху</color> <color:#85dfc4>ЛКМ</color> — взять стопку, <color:#85dfc4>ПКМ</color> — один предмет.
                <color:#f4bd6a>Снизу</color> <color:#85dfc4>ЛКМ</color> или <color:#85dfc4>Shift + ЛКМ</color> — положить стопку, <color:#85dfc4>ПКМ</color> — один предмет.
                Сначала заполняются ячейки с тем же образцом, затем пустые без фиксации.

                <color:#85dfc4>«Сложить похожее»</color> раскладывает вещи из 27 ячеек инвентаря только по имеющимся образцам. Панель быстрого доступа не затрагивается.
                В меню и при переносе из руки излишки остаются у вас даже с утилизацией.

                Рецепт — <color:#f4bd6a>плавильная печь + редстоуновый компаратор + медный слиток</color>.
                Соедините контроллер и бочки грань к грани. Радиус — <color:#f4bd6a>12 шагов</color> по цепочке в загруженных чанках.
                При наведении только вы видите контур бочек и сводку на лицевой панели контроллера. В ней указано, сколько бочек подключено и сколько ячеек занято.
                Направьте воронку в контроллер для загрузки по образцам. Для выгрузки поставьте воронку под бочкой.
                """.trimIndent(),
            )
            replaceDefault("guides.drawer-upgrades.title", HelpCenterGuideCatalog.byId.getValue("drawer-upgrades").defaults.title,
                "Улучшения бочек и утилизация")
            replaceDefault("guides.drawer-upgrades.body", HelpCenterGuideCatalog.byId.getValue("drawer-upgrades").defaults.body,
                """
                <color:#f4bd6a>×2</color> — сундук + <color:#f4bd6a>4 железных слитка</color>.
                <color:#f4bd6a>×4</color> — расширение ×2 + <color:#f4bd6a>4 золотых слитка</color>.
                <color:#f4bd6a>×8</color> — расширение ×4 + <color:#f4bd6a>2 алмаза</color>.
                Утилизация — <color:#f4bd6a>ведро лавы + 2 блока обсидиана + огненный порошок</color>.
                <color:#ff6b61>Уничтожает излишки</color> своего вида, когда ячейка заполнена.

                <color:#85dfc4>ПКМ улучшением</color> по фасаду — установить. Более мощное расширение вернёт прежнее.
                <color:#85dfc4>ПКМ пустой рукой в присяде</color> по боку — снять улучшения. Расширение снимается, если всё вмещается без него.
                """.trimIndent(),
            )
            if (changed) config.saveStrict()
        }

        private val DEFAULT_TEXT = linkedMapOf(
            "hotkeys-title" to "<#f3a2c9>Горячие клавиши",
            "hotkeys-label" to "<#ffffff>Горячие клавиши ›",
            "hotkeys-tooltip" to "<#e8dfd2>Назначьте действия сочетаниям смены рук и выбора ячейки. Выбор сохраняется между серверами.",
            "hotkeys-body" to "<#e8dfd2>Выберите сочетание и назначьте действие. Ячейки панели можно выбирать клавишей или колесом мыши. Срабатывает только переход на другую ячейку.",
            "hotkeys-server-off" to "<#f4bd6a>На этом сервере личные сочетания выключены. Здесь можно изменить назначения для других серверов.",
            "hotkeys-paused" to "<#f4bd6a>Ваши сочетания приостановлены. Все назначения сохранены.",
            "hotkeys-pause" to "<#ffffff>Приостановить",
            "hotkeys-resume" to "<#9bd48d>Возобновить",
            "hotkeys-toggle-tooltip" to "<#e8dfd2>Назначения сохранятся. Управление в данжах и специальные действия предметов останутся доступны.",
            "hotkey-sneak-swap" to "Shift+F",
            "hotkey-jump-swap" to "Пробел+F",
            "hotkey-sprint-swap" to "Ctrl+F",
            "hotkey-slot" to "Shift+<slot>",
            "hotkey-free" to "<#ffffff><gesture> <#e8dfd2>Свободно",
            "hotkey-bound" to "<#ffffff><gesture> <#9bd48d><action>",
            "hotkey-travel-summary" to "путешествия",
            "hotkey-sneak-swap-help" to "<#e8dfd2>Зажмите приседание (<key:key.sneak>) и нажмите смену рук (<key:key.swapOffhand>). В данжах, с блоком привата, с огнестрельным оружием или в редакторе действует их собственное управление.",
            "hotkey-jump-swap-help" to "<#e8dfd2>Удерживайте прыжок (<key:key.jump>) и нажмите смену рук (<key:key.swapOffhand>). Клавиши бега и приседания должны быть отпущены.",
            "hotkey-sprint-swap-help" to "<#e8dfd2>Удерживайте клавишу бега (<key:key.sprint>) и нажмите смену рук (<key:key.swapOffhand>). Клавиши прыжка и приседания должны быть отпущены.",
            "hotkey-slot-help" to "<#e8dfd2>Зажмите приседание (<key:key.sneak>) и выберите ячейку <slot> клавишей <slotkey> или колесом. Если она уже выбрана, сочетание не сработает. При назначенном действии предмет в руке не меняется.",
            "my-backpack-label" to "<#ffffff>Рюкзак ›",
            "hotkey-action-main" to "<#ffffff>Открыть главное меню",
            "hotkey-action-mount" to "<#ffffff>Призвать любимого маунта",
            "hotkey-action-backpack" to "<#ffffff>Открыть надетый рюкзак",
            "backpack-hotkey-assign" to "<#e8dfd2>Назначить это сочетание рюкзаку.",
            "backpack-hotkey-remove" to "<#e8dfd2>Освободить это сочетание.",
            "backpack-hotkey-replace" to "<#e8dfd2>Заменить действие «<action>» на открытие рюкзака.",
            "backpack-hotkey-local" to "<#e8dfd2>Это сочетание открывает рюкзак. Оно меняется в разделе «Управление» в настройках рюкзака.",
            "hotkey-action-travel" to "<#ffffff>Открыть телепортацию и дома",
            "hotkey-action-profile" to "<#ffffff>Открыть мой профиль",
            "hotkey-action-players" to "<#ffffff>Найти игрока",
            "hotkey-action-requests" to "<#ffffff>Посмотреть входящие запросы",
            "hotkey-action-activities" to "<#ffffff>Открыть занятия",
            "hotkey-action-search" to "<#ffffff>Открыть поиск по серверу",
            "hotkey-action-guide" to "<#ffffff>Открыть справочник",
            "hotkey-action-settings" to "<#ffffff>Открыть настройки",
            "hotkey-action-disabled" to "<#ffffff>Оставить обычное управление",
            "shortcut-state-backpack" to "рюкзак",
            "shortcut-state-profile" to "мой профиль",
            "shortcut-state-players" to "поиск игрока",
            "shortcut-state-requests" to "запросы",
            "shortcut-state-activities" to "занятия",
            "shortcut-state-search" to "поиск",
            "shortcut-state-guide" to "справочник",
            "search-guide-label" to "<#f4bd6a><label> · справка",
            "guide-catalog-label" to "<#f4bd6a>Справочник ›",
            "guide-catalog-tooltip" to "<#e8dfd2>Что есть на сервере, как начать и где найти нужные действия.",
            "guide-catalog-body" to "<#e8dfd2>Выберите раздел. В справочнике <#f4bd6a><count> <#e8dfd2>тем.<newline>В темах есть подсказки и быстрые действия.",
            "guide-category-tooltip" to "<#e8dfd2><topics>",
            "guide-category-body" to "<#e8dfd2>Тем в разделе: <#ffffff><count><#e8dfd2> · страница <page>/<pages><newline>Выберите возможность, чтобы узнать, как ей пользоваться.",
            "guide-topic-label" to "<#f4bd6a><label>",
            "guide-topic-title" to "<#f4bd6a><title>",
            "guide-topic-body" to "<#ffffff><description><newline><newline><#e8dfd2><body>",
            "guide-previous-label" to "<#ffffff>‹ Предыдущая страница",
            "guide-next-label" to "<#ffffff>Следующая страница ›",
            "guide-farming-shop-label" to "<#9bd48d>Фермерство ›",
            "guide-farming-shop-tooltip" to "<#e8dfd2>На второй странице — грядки, семена, саженцы, инструменты и удочки.",
            "guide-garden-book-label" to "<#9bd48d>Садовая книга ›",
            "guide-garden-book-tooltip" to "<#e8dfd2>Открытые виды и подсказки по селекции.<newline><#85dfc4>/огород <#e8dfd2>или <#85dfc4>/garden",
            "guide-fishing-atlas-label" to "<#86dcf1>Атлас рыбака ›",
            "guide-fishing-atlas-tooltip" to "<#e8dfd2>Места ловли, наживки и личные рекорды.<newline><#85dfc4>/fish",
            "guide-mateo-orders-label" to "<#f4d87a>Заказы Матео ›",
            "guide-mateo-orders-tooltip" to "<#e8dfd2>Проверьте цены и лимиты. Продать товар можно у Матео в баре на спавне.",
            "guide-furniture-recipes-label" to "<#85dfc4>Рецепты мебели ›",
            "action-open-label" to "<italic:false><#ffffff>Открыть ›",
            "settings-toggle-off" to "<italic:false><#d3cbbb>○ <label>",
            "settings-toggle-on" to "<italic:false><#9bd48d>✔ <label>",
            "settings-chat-global-label" to "<italic:false><#ffffff>Глобальный чат",
            "settings-chat-local-label" to "<italic:false><#ffffff>Локальный чат",
            "settings-chat-body" to "<italic:false><#e5ba73>Локальный чат <#e8dfd2>— для игроков рядом.<newline><#e5ba73>Глобальный чат <#e8dfd2>— для всей сети.<newline><newline>Выбор определяет, куда отправляются ваши обычные сообщения.",
            "settings-chat-tooltip" to "<italic:false><#e8dfd2>Выберите, кто будет получать ваши сообщения.",
            "settings-chat-title" to "<italic:false><#e5ba73>Канал чата",
            "settings-escape-label" to "<italic:false><#f3a2c9>Escape",
            "settings-shortcut-label" to "<italic:false><#f3a2c9>Shift + F",
            "search-all-query" to "все действия",
            "search-lexical-notice" to "<italic:false><#e8dfd2>Сейчас доступен поиск по названиям и описаниям.",
            "rules-body" to "<italic:false><#86dcf1><bold>Честная игра</bold><newline><#e8dfd2>Не используйте читы и не злоупотребляйте багами.<newline><newline><#86dcf1><bold>Общение</bold><newline><#e8dfd2>Без спама, чрезмерного мата и оскорблений игроков или их близких.<newline><newline><#86dcf1><bold>Обращения к администрации</bold><newline><#e8dfd2>Опишите проблему сразу. Не просите выдать предметы.<newline><newline><#86dcf1><bold>PvP и защита</bold><newline><#e8dfd2>В поселениях соблюдайте установленный режим PvP. Защиту территории и клана нельзя обходить.<newline><newline><#e8dfd2>Незнание правил не освобождает от ответственности.",
            "rules-title" to "<italic:false><#86dcf1>Правила сервера",
            "rules-tooltip" to "<italic:false><#e8dfd2>Прочитать правила, не выходя из меню.",
            "search-catalog-title" to "<italic:false><#86dcf1>Справочник",
            "search-catalog-tooltip" to "<italic:false><#e8dfd2>Просмотреть игровые возможности и руководства по темам.",
            "search-catalog-label" to "<italic:false><#ffffff>Справочник ›",
            "search-main-label" to "<italic:false><#ffffff>Главное меню ›",
            "search-main-tooltip" to "<italic:false><#e8dfd2>Открыть профиль и разделы сервера, как по команде <#85dfc4>/меню<#e8dfd2>.",
            "root-player-heading" to "<italic:false><#f4d87a>Персонаж",
            "root-world-heading" to "<italic:false><#86dcf1>Мир и владения",
            "main-highlights-label" to "<#f4d87a>Особенности сервера ›",
            "main-help-label" to "<#e6fff3>Помощь",
            "main-help-tooltip" to "<#e8dfd2>Справочник, правила и помощь с игровыми ситуациями.",
            "highlights-title" to "<italic:false><#f4d87a>Особенности сервера",
            "highlights-tooltip" to "<#e8dfd2>Путевые якоря, рюкзаки и шкафы.<newline>Зачарования, маунты и рабочие смены.<newline>Мебель, огород, рыбалка и завод.",
            "highlights-anchors-label" to "<#86dcf1>Путевые якоря ›",
            "highlights-backpack-label" to "<#85dfc4>Рюкзаки ›",
            "highlights-drawers-label" to "<#f4d87a>Шкафы ›",
            "highlights-furniture-label" to "<#ffb277>Мебель ›",
            "highlights-crops-label" to "<#9bd48d>Огород ›",
            "highlights-fishing-label" to "<#86dcf1>Рыбалка ›",
            "highlights-pylon-label" to "<#85dfc4>Завод ›",
            "highlights-farms-label" to "<#9bd48d>Рабочие смены ›",
            "root-sections-heading" to "<italic:false><#86dcf1>Разделы сервера",
            "my-resources-heading" to "<italic:false><#e6fff3>Ресурсы и территория",
            "my-wallet-heading" to "<italic:false><#f4d87a>Кошелёк",
            "my-territory-heading" to "<italic:false><#e8dfd2>Территория",
            "my-location-heading" to "<italic:false><#86dcf1>Место и общение",
            "main-graves-label" to "<#c4a7e7><bold>Мои могилы: <#ffffff><count> <#c4a7e7>›</bold>",
            "graves-tooltip" to "<#e8dfd2>Открыть список активных могил и вернуть вещи.",
            "graves-unavailable" to "<#f4bd6a>Могилы сейчас недоступны. Попробуйте открыть список позже.",
            "main-placed-backpack-label" to "<#85dfc4><bold>Рюкзак на земле ›</bold>",
            "placed-backpack-tooltip" to "<#e8dfd2>Сервер <#ffffff><server><newline><#e8dfd2>Мир <#ffffff><world><newline><#e8dfd2>Координаты <#ffffff><x>, <y>, <z>",
            "main-now-label" to "<#86dcf1>Мой профиль",
            "main-teams-label" to "<#f3a2c9>Кланы",
            "main-travel-label" to "<#91c4ff>Дома и телепорты",
            "main-privat-label" to "<#a3de92>Приваты",
            "main-activities-label" to "<#ffb277>Активности",
            "main-dungeons-label" to "<#ffb277>Данжи",
            "main-rank-label" to "<#c4abff>Ранги",
            "main-jobs-label" to "<#c4abff>Работы",
            "main-skills-label" to "<#c4abff>Навыки",
            "main-quests-label" to "<#c4abff>Квесты",
            "main-trade-label" to "<#f4d87a>Торговля",
            "main-contracts-label" to "<#f4d87a>Что я могу продать?",
            "main-cosmetics-label" to "<#f3a2c9>Гардероб",
            "cosmetics-tooltip" to "<#e8dfd2>Соберите образ, смените облик рюкзака или выберите эффект.",
            "cosmetics-title" to "<#f3a2c9>Гардероб",
            "cosmetics-category-hat" to "<#e8dfd2>Головной убор",
            "cosmetics-category-body" to "<#e8dfd2>На спине",
            "cosmetics-category-balloon" to "<#e8dfd2>Воздушные шары",
            "cosmetics-category-hat-label" to "<#ffffff>Головные уборы ›",
            "cosmetics-category-body-label" to "<#ffffff>На спину ›",
            "cosmetics-category-balloon-label" to "<#ffffff>Воздушные шары ›",
            "cosmetics-value" to "<#ffffff><value>",
            "cosmetics-nothing-equipped" to "<#e8dfd2>Ничего не надето",
            "cosmetics-equipped-label" to "<#c4a7e7>Сейчас надето ›",
            "cosmetics-equipped-title" to "<#f3a2c9>Сейчас надето",
            "cosmetics-effects-label" to "<#c4a7e7>Эффекты ›",
            "cosmetics-refresh" to "<#ffffff>Обновить",
            "cosmetics-back" to "<#ffffff>‹ Назад",
            "cosmetics-previous" to "Предыдущая",
            "cosmetics-next" to "Следующая",
            "cosmetics-page" to "<#e8dfd2>Страница <page> из <pages>",
            "cosmetics-entry" to "<#ffffff><name> ›",
            "cosmetics-entry-equipped" to "<#9bd48d>✔ <name> ›",
            "cosmetics-entry-locked" to "<#ffffff>[Недоступно] <name> ›",
            "cosmetics-item-title" to "<#f3a2c9><name>",
            "cosmetics-type" to "<#e8dfd2>Категория",
            "cosmetics-state" to "<#e8dfd2>Состояние",
            "cosmetics-state-equipped" to "<#9bd48d>Надето",
            "cosmetics-state-removed" to "<#e8dfd2>Не надето",
            "cosmetics-state-unknown" to "<#e8dfd2>Не удалось проверить",
            "cosmetics-equip" to "<#9bd48d>Надеть",
            "cosmetics-remove" to "<#c4a7e7>Снять",
            "cosmetics-slots" to "<#e8dfd2>Занято слотов: <#ffffff><used> из <limit>",
            "cosmetics-wing-replace" to "<#e8dfd2>Эти крылья заменят: <#ffffff><names><#e8dfd2>.<newline>Остальная косметика останется надетой.",
            "cosmetics-empty-wardrobe" to "<#e8dfd2>Пока нет доступных предметов гардероба. Полученные косметические предметы появятся здесь.",
            "cosmetics-empty-category" to "<#e8dfd2>В этом разделе пока ничего нет.",
            "cosmetics-unavailable" to "<#f4bd6a>Не удалось прочитать гардероб. Обновите меню чуть позже.",
            "cosmetics-not-owned" to "<#e8dfd2>Эта косметика ещё недоступна. Надеть её можно после получения соответствующего предмета или права.",
            "cosmetics-limit" to "<#f4bd6a>Все слоты этой категории заняты. Сначала снимите один из надетых предметов.",
            "cosmetics-world" to "<#f4bd6a>В этом мире надевание косметики отключено. Уже выбранные предметы можно снять.",
            "cosmetics-changed" to "<#f4bd6a>Состояние изменилось. Проверьте обновлённые данные и повторите действие.",
            "cosmetics-unconfirmed" to "<#f4bd6a>Изменение не подтверждено плагином. Показано текущее состояние; попробуйте ещё раз чуть позже.",
            "cosmetics-applied-equip" to "<#9bd48d>Предмет надет.",
            "cosmetics-applied-remove" to "<#9bd48d>Предмет снят.",
            "cosmetics-effects-title" to "<#c4a7e7>Эффекты",
            "cosmetics-effects-current" to "<#e8dfd2>Активных эффектов",
            "cosmetics-effects-visibility" to "<#e8dfd2>Видеть частицы",
            "cosmetics-yes" to "<#9bd48d>Да",
            "cosmetics-no" to "<#e8dfd2>Нет",
            "cosmetics-effects-empty" to "<#e8dfd2>У вас пока нет доступных эффектов.",
            "cosmetics-effects-unavailable" to "<#f4bd6a>Эффекты сейчас недоступны. Обновите меню чуть позже.",
            "cosmetics-effects-reset" to "<#c4a7e7>Снять все эффекты ›",
            "cosmetics-effects-reset-title" to "<#f3a2c9>Снять эффект",
            "cosmetics-effects-reset-body" to "<#e8dfd2>Снять эффект «<effect>»?<newline>Сохранённые образы останутся доступны.",
            "cosmetics-effects-reset-confirm" to "<#ff6b61>Снять эффект",
            "cosmetics-effects-hide" to "<#ffffff>Не видеть частицы",
            "cosmetics-effects-show" to "<#9bd48d>Видеть частицы",
            "cosmetics-effects-active" to "<#9bd48d>Этот эффект уже выбран.",
            "cosmetics-effects-shadowed" to "<#f4bd6a>Набор недоступен: у личного и серверного наборов совпадает имя. Выберите другой набор.",
            "cosmetics-effects-legacy-replace" to "<#f4bd6a>После замены прежний эффект нельзя выбрать снова.",
            "cosmetics-effects-legacy-reset" to "<#f4bd6a>После снятия прежний эффект нельзя выбрать снова.",
            "cosmetics-effects-replace" to "<#e8dfd2>Новый эффект заменит текущий.",
            "cosmetics-effects-add" to "<#e8dfd2>Эффекты набора добавятся к текущим. Видимость частиц настраивается отдельно.",
            "cosmetics-effects-apply" to "<#9bd48d>Применить набор",
            "cosmetics-effects-loading" to "<#e8dfd2>Проверяю результат…",
            "cosmetics-effects-applied" to "<#9bd48d>Настройки эффектов сохранены.",
            "cosmetics-effects-unconfirmed" to "<#f4bd6a>Не удалось подтвердить изменение. Проверьте текущий эффект.",
            "main-search-label" to "<#f3a2c9>Поиск",
            "main-settings-label" to "<#86dcf1>Настройки",
            "places-title" to "<#86dcf1>Варпы сервера",
            "places-label" to "<#86dcf1>Варпы ›",
            "warps-menu-title" to "<#86dcf1>Варпы",
            "warps-collapse" to "<white>Свернуть",
            "warps-expand" to "<white>Развернуть",
            "warps-page-previous-label" to "<#92bed8>‹ Предыдущая",
            "warps-page-next-label" to "<#92bed8>Следующая ›",
            "warps-page" to "<#e8dfd2><page>/<pages>",
            "warps-none" to "<#e8dfd2>Нет варпов",
            "warps-load-failed" to "<#ff6b61>Сбой загрузки",
            "places-unavailable" to "<#e8dfd2>Отсюда пока нельзя перейти к местам сервера.",
            "place-failed" to "<#ff6b61>Не удалось открыть портал. Попробуйте ещё раз.",
            "place-farm-label" to "<#ffffff>Ферма",
            "place-farm-tooltip" to "<#e8dfd2>К фермеру и полям с урожаем.",
            "place-dungeons-label" to "<#ffffff>Данжи",
            "place-dungeons-tooltip" to "<#e8dfd2>К порталам в Гильдии приключений.",
            "place-forge-label" to "<#ffffff>Кузница",
            "place-forge-tooltip" to "<#e8dfd2>К наковальне и кузнечному горну.",
            "place-workshop-label" to "<#ffffff>Мастерская",
            "place-workshop-tooltip" to "<#ffffff>Мастерская мебели<newline><#e8dfd2>К верстакам для изготовления мебели.",
            "place-restaurant-label" to "<#ffffff>Ресторан",
            "place-restaurant-tooltip" to "<#e8dfd2>В зал, где можно работать официантом.",
            "place-stables-label" to "<#ffffff>Конюшня",
            "place-stables-tooltip" to "<#e8dfd2>Во двор, где ухаживают за лошадьми.",
            "place-auction-label" to "<#ffffff>Аукцион",
            "place-auction-tooltip" to "<#e8dfd2>К витринам с товарами игроков.",
            "place-bank-label" to "<#ffffff>Банк",
            "place-bank-tooltip" to "<#e8dfd2>К входу в банк на спавне.",
            "place-museum-label" to "<#ffffff>Музей",
            "place-museum-tooltip" to "<#ffffff>Музей механик<newline><#e8dfd2>К экспонатам, которые можно испытать самому.",
            "place-guild-label" to "<#ffffff>Гильдия",
            "place-guild-tooltip" to "<#ffffff>Гильдия работ<newline><#e8dfd2>За заданиями и контрактами.",
            "place-casino-label" to "<#ffffff>Казино",
            "place-casino-tooltip" to "<#e8dfd2>К игровым столам казино.",
            "place-end-label" to "<#ffffff>Энд",
            "place-end-tooltip" to "<#e8dfd2>На главный остров Энда.<newline><#85dfc4>/warp end",
            "shops-title" to "<#f4d87a>Магазины игроков",
            "shops-hint" to "<#e8dfd2>В карточке магазина можно прочитать <#f4d87a>отзывы<#e8dfd2>.",
            "shops-input" to "<#e8dfd2>Название или ник владельца",
            "shops-empty" to "<#e8dfd2>Сейчас нет доступных магазинов.",
            "shops-no-results" to "<#e8dfd2>Магазины не найдены. Измените запрос.",
            "shops-error" to "<#ff6b61>Не удалось загрузить магазины.",
            "catalog-highlights-label" to "<#86dcf1>Особенности ›",
            "command-blokbank-label" to "<#f4d87a>БлокБанк ›",
            "command-board-label" to "<#ffb277>Объявления ›",
            "command-board-deals-label" to "<#86dcf1>Мои договоры ›",
            "command-resource-contracts-label" to "<#9bd48d>Книга заказов ›",
            "command-contracts-hand-label" to "<#85dfc4>По предмету ›",
            "command-civs-label" to "<#f4d87a>Поселения ›",
            "legacy-state-unknown-short" to "<italic:false><#e8dfd2>н/д",
            "hotkey-short-main" to "Меню",
            "hotkey-short-mount" to "Маунт",
            "hotkey-short-backpack" to "Рюкзак",
            "hotkey-short-travel" to "Переходы",
            "hotkey-short-profile" to "Профиль",
            "hotkey-short-players" to "Игроки",
            "hotkey-short-requests" to "Запросы",
            "hotkey-short-activities" to "Занятия",
            "hotkey-short-search" to "Поиск",
            "hotkey-short-guide" to "Справка",
            "hotkey-short-settings" to "Настройки",
            "hotkey-short-disabled" to "Свободно",
            "warps-title" to "<#92bed8>Варпы игроков",
            "warps-empty" to "<#e8dfd2>Сейчас нет доступных вам варпов. Закрытые точки в этом списке не показываются.",
            "warps-error" to "<#ff6b61>Не удалось загрузить варпы.<newline><#e8dfd2>Попробуйте ещё раз или вернитесь к другим телепортациям.",
            "warps-retry-label" to "<#92bed8>Обновить",
            "warps-refresh-label" to "<#92bed8>Вернуться к списку ›",
            "warp-label" to "<#92bed8><warp> ›",
            "warp-tooltip" to "<#e8dfd2>Владелец: <#ffffff><owner><newline><#e8dfd2>Мир: <#ffffff><world>",
            "warp-title" to "<#92bed8><warp>",
            "warp-owner-label" to "<#c4a7e7>Владелец",
            "warp-world-label" to "<#9bd48d>Мир",
            "warp-value" to "<#ffffff><value>",
            "warp-description" to "<#e8dfd2><description>",
            "warp-changed" to "<#ff6b61>Варп или условия доступа изменились. Обновите список и выберите точку заново.",
            "warp-teleport-label" to "<#92bed8>Телепортироваться",
            "warp-teleport-tooltip" to "<#e8dfd2>Не двигайтесь до конца отсчёта.",
            "warp-reviews-label" to "<white>Отзывы ›",
            "warp-reviews-title" to "<#92bed8>Отзывы · <white><warp>",
            "warp-reviews-empty" to "<#e8dfd2>Отзывов пока нет.",
            "warp-reviews-error" to "<#ff6b61>Не удалось загрузить отзывы.",
            "warp-reviews-summary" to "<#f4d87a>★ <rating> из 5<#e8dfd2>   ·   Отзывов <white><count>",
            "warp-review-author" to "<#85dfc4><author>",
            "warp-review-me" to "<#9bd48d>Вы",
            "warp-review-stars" to "<#f4d87a><filled><#8c929e><empty>",
            "warp-review-comment" to "<#e8dfd2><comment>",
            "warp-review-write" to "<#c4a7e7>Оставить отзыв ›",
            "warp-review-edit" to "<#c4a7e7>Изменить отзыв ›",
            "warp-review-title" to "<#c4a7e7>Отзыв · <white><warp>",
            "warp-review-input" to "<#e8dfd2>Отзыв · до <limit> знаков",
            "warp-review-rating" to "<#f4d87a>★ Оценка",
            "warp-review-submit" to "<#9bd48d>Отправить отзыв",
            "warp-review-invalid-comment" to "<#ff6b61>Напишите отзыв от 1 до <limit> знаков в одну строку.",
            "warp-review-invalid-rating" to "<#ff6b61>Выберите оценку от 1 до 5.",
            "warp-review-rejected" to "<#ff6b61>Отзыв отклонён. Проверьте доступ к варпу и отзывам.",
            "warp-review-failed" to "<#ff6b61>Не удалось отправить отзыв. Проверьте список отзывов.",
            "warp-review-unconfirmed" to "<#f4d87a>Публикация пока не подтверждена. Проверьте ответ в чате.",
            "table-item-label" to "Предмет",
            "table-amount-label" to "Количество",
            "table-item-kind-label" to "Тип",
            "table-land-label" to "Приват",
            "table-held-item-label" to "В руке",
            "table-player-help" to "<#e8dfd2>Выберите действие.",
            "table-flight-charge-label" to "Запас заряда",
            "table-flight-level-label" to "Заполнено",
            "table-flight-state-label" to "Полёт",
            "table-flight-level-value" to "<#9bd48d><filled><#e8dfd2><empty> <#e8dfd2><percent>%",
            "table-label-heading" to "Параметр",
            "table-value-heading" to "Значение",
            "table-player-label" to "Игрок",
            "table-online-label" to "В сети",
            "table-warps-label" to "Личные варпы",
            "table-owner-label" to "Владелец",
            "table-location-label" to "Сейчас",
            "table-location-value" to "<#86dcf1><server> <#e8dfd2>· <#e6fff3><world>",
            "table-rank-label" to "Ранг",
            "table-balance-label" to "Баланс",
            "table-tokens-label" to "Жетоны",
            "table-homes-label" to "Дома",
            "table-lands-label" to "Приваты",
            "table-world-label" to "Мир",
            "table-coordinates-label" to "Координаты",
            "table-home-visibility-label" to "Доступ",
            "table-chat-label" to "Чат",
            "table-server-label" to "Сервер",
            "table-chat-global" to "глобальный",
            "table-chat-local" to "локальный",
            "table-rank-value" to "<#c4abff><value>",
            "table-currency-amount-value" to "<#f4bd6a><value>",
            "table-coins-value" to "<#f4bd6a><value><white>💰</white>",
            "table-tokens-value" to "<#f4bd6a><value><white></white>",
            "table-slots-value" to "<used> / <maximum>",
            "table-lands-value" to "<count> (<chunks> чанков)",
            "dungeons-title" to "<#86dcf1>Данжи",
            "dungeons-body" to "<#e8dfd2>В данжах вас ждут элитные противники, боссы, задания и особое снаряжение.<newline><newline><#9bd48d>Порталы <#e8dfd2>— перейти в Гильдию искателей приключений.<newline><#f4bd6a>Гайд <#e8dfd2>— разобраться в подготовке и прохождении.<newline><#86dcf1>Меню данжей <#e8dfd2>— снаряжение, навыки, задания и походы.",
            "dungeons-portals-label" to "<#9bd48d>Порталы ›",
            "dungeons-portals-tooltip" to "<#9bd48d>Куда попадёте<newline><#e8dfd2>В Гильдию искателей приключений: к порталам и специалистам по снаряжению.<newline><newline><#f4bd6a>Что сделать там<newline><#e8dfd2>Выберите данж по уровню, прочитайте условия и подготовьтесь к бою.<newline><#e8dfd2>Если рядом появился портал — войдите в него; в режиме прямой телепортации перенос начнётся автоматически.",
            "dungeons-guide-label" to "<#f4bd6a>Гайд",
            "dungeons-guide-tooltip" to "<#e6fff3>Подробно о входе, группах, навыках, наградах и управлении походом.<newline><#e8dfd2>Начните с раздела «С чего начать».",
            "dungeons-menu-label" to "<#86dcf1>Меню данжей ›",
            "dungeons-menu-tooltip" to "<#86dcf1>Данжи и приключения<newline><#e8dfd2>Личное снаряжение, навыки и задания доступны на любом сервере. Действия похода открываются внутри данжа.<newline><newline><#e8dfd2>Общий вход: /mm → «Данжи». Внутри данжа быстрые действия открывает Shift + F.",
            "dungeons-guide-title" to "<#f4bd6a>Гайд по данжам",
            "dungeons-guide-body" to "<#e8dfd2>В первый поход? Откройте <#f4d87a>«С чего начать»<#e8dfd2>.<newline>Для игры с друзьями выберите <#85dfc4>«Группа»<#e8dfd2>.",
            "dungeons-guide-start-label" to "<#d7b486>С чего начать",
            "dungeons-guide-start-tooltip" to "<#e6fff3>Первые шаги для входа в данж.",
            "dungeons-guide-start-intro" to "<#f4bd6a>Первый поход<newline><#e8dfd2>Нажмите <#85dfc4>«Порталы»<#e8dfd2>. Войдите в появившийся портал или дождитесь переноса в Гильдию.<newline>Выберите вход по уровню и размеру группы. Для первого раза подойдёт обычная сложность.",
            "dungeons-guide-start-mechanics" to "<#f4bd6a>Перед входом<newline><#e8dfd2>Возьмите броню, оружие, еду и лечение. Оставьте место для добычи.<newline>Если вход закрыт, проверьте уровень, доступ к данжу и готовность группы.",
            "dungeons-guide-start-commands" to "<#f4bd6a>Как начать и выйти<newline><#e8dfd2>В лобби дождитесь группы и нажмите <#85dfc4>«Начать поход»<#e8dfd2>. В открытом данже запуск не нужен.<newline><#9bd48d>Shift + F<#e8dfd2> открывает меню внутри данжа. Для выхода выберите <#85dfc4>«Выйти из данжа»<#e8dfd2>.",
            "dungeons-guide-equipment-label" to "<#d7b486>Снаряжение",
            "dungeons-guide-equipment-tooltip" to "<#e6fff3>Как подготовить экипировку.",
            "dungeons-guide-equipment-intro" to "<#f4bd6a>Перед походом<newline><#e8dfd2>Возьмите оружие, комплект брони, еду и лечение. Проверьте запас стрел и оставьте место для добычи.<newline>В <#85dfc4>«Меню данжей»<#e8dfd2> откройте <#85dfc4>«Снаряжение»<#e8dfd2>. Сравните уровень, свойства и прочность вещей.",
            "dungeons-guide-equipment-mechanics" to "<#f4bd6a>Требования к навыку<newline><#e8dfd2>Для вещей выше <#f4d87a>20-го уровня<#e8dfd2> нужен навык брони или соответствующего оружия. Если навыка не хватает, отложите находку.",
            "dungeons-guide-equipment-commands" to "<#f4bd6a>Привязка к владельцу<newline><#e8dfd2>Чужой игрок не сможет подобрать и использовать привязанную вещь. Перед обменом проверьте имя владельца.<newline>Ремонт сохраняет привязку. Чтобы снять её, найдите мастера в Гильдии через <#85dfc4>«Телепорты»<#e8dfd2>.",
            "dungeons-guide-combat-label" to "<#d7b486>Бой",
            "dungeons-guide-combat-tooltip" to "<#e6fff3>Как работает бой с элитным мобом.",
            "dungeons-guide-combat-intro" to "<#f4bd6a>Бой с боссом<newline><#e8dfd2>Проверьте уровень противника. Следите за метками на земле и снарядами, выходите из зоны удара.<newline>Заранее решите, кто отвлекает босса, а кто бьёт его помощников. Оставьте путь для отхода и держите лечение под рукой.",
            "dungeons-guide-combat-mechanics" to "<#f4bd6a>Если вы погибли<newline><#e8dfd2>Число попыток зависит от данжа. Когда они закончатся, вы можете стать наблюдателем. Следите за сообщениями о продолжении боя.",
            "dungeons-guide-combat-commands" to "<#f4bd6a>Как выйти<newline><#e8dfd2><#9bd48d>Shift + F<#e8dfd2> → <#85dfc4>«Выйти из данжа»<#e8dfd2>.<newline>Пополните запасы и нажмите <#85dfc4>«Порталы»<#e8dfd2>, чтобы вернуться в Гильдию.",
            "dungeons-guide-dungeons-label" to "<#d7b486>Типы данжей",
            "dungeons-guide-dungeons-tooltip" to "<#e6fff3>Чем отличаются форматы данжей.",
            "dungeons-guide-dungeons-intro" to "<#f4bd6a>С кем вы играете<newline><#e8dfd2>В открытом данже можно встретить других игроков. Побеждённые мобы появляются снова.<newline>В отдельном прохождении локация только для вашей группы. В динамическом можно выбрать уровень или сложность.",
            "dungeons-guide-dungeons-mechanics" to "<#f4bd6a>Что вас ждёт<newline><#e8dfd2>Логово и святилище — обычно бой с боссом.<newline>Подземелье — маршрут с несколькими боями.<newline>Приключение — исследование и цепочка заданий.<newline>Арена — волны противников.",
            "dungeons-guide-dungeons-commands" to "<#f4bd6a>Куда идти<newline><#e8dfd2><#85dfc4>«Меню данжей»<#e8dfd2> → <#85dfc4>«Каталог данжей»<#e8dfd2>.<newline>Выберите маршрут, проверьте уровень и условия входа. Основные походы доступны на спавне.",
            "dungeons-guide-rewards-label" to "<#d7b486>Награды и валюта",
            "dungeons-guide-rewards-tooltip" to "<#e6fff3>Что делать с добычей.",
            "dungeons-guide-rewards-intro" to "<#f4bd6a>После боя<newline><#e8dfd2>Сравните уровень, свойства, прочность и привязку находок со своим снаряжением. Лишнее продайте или разберите на материалы для ремонта.<newline>Если победа закрыла цель задания, вернитесь за наградой к указанному персонажу.",
            "dungeons-guide-rewards-mechanics" to "<#f4bd6a>Кристаллы<newline><#e8dfd2>Баланс виден в <#85dfc4>«Меню данжей»<#e8dfd2>. Кристаллами платят за товары и услуги Гильдии.<newline>Перед покупкой и снятием привязки проверьте цену. При переводе игроку взимается налог.",
            "dungeons-guide-rewards-commands" to "<#f4bd6a>Где найти торговцев<newline><#e8dfd2>Завершите отдельное прохождение. Откройте <#85dfc4>«Меню данжей»<#e8dfd2> → <#85dfc4>«Телепорты»<#e8dfd2> → <#85dfc4>«Магазины»<#e8dfd2>.",
            "dungeons-guide-guild-label" to "<#d7b486>Гильдия и навыки",
            "dungeons-guide-guild-tooltip" to "<#e6fff3>Что есть в гильдейском хабе.",
            "dungeons-guide-guild-intro" to "<#f4bd6a>Как попасть в Гильдию<newline><#e8dfd2><#85dfc4>«Меню данжей»<#e8dfd2> → <#85dfc4>«Телепорты»<#e8dfd2> → <#85dfc4>«Гильдия»<#e8dfd2>.<newline>Здесь есть порталы, задания, магазины и мастера. Разборщик даёт материалы, Ремонтник чинит вещи. У других мастеров можно применить свиток или снять привязку.",
            "dungeons-guide-guild-mechanics" to "<#f4bd6a>Как развить навык<newline><#e8dfd2>Побеждайте элитных мобов нужным оружием. Навык брони растёт медленнее.<newline>Виды оружия — мечи, топоры, луки, арбалеты, трезубцы, мотыги, булавы и копья.",
            "dungeons-guide-guild-commands" to "<#f4bd6a>Как выбрать бонусы<newline><#e8dfd2>В <#85dfc4>«Меню данжей»<#e8dfd2> откройте <#85dfc4>«Развитие навыков»<#e8dfd2>.<newline>Новые бонусы открываются на уровнях <#f4d87a>10, 25, 50 и 75<#e8dfd2>. Выберите до трёх на навык.",
            "dungeons-guide-crafting-label" to "<#d7b486>Крафт и заточка",
            "dungeons-guide-crafting-tooltip" to "<#e6fff3>Как обслуживать добычу.",
            "dungeons-guide-crafting-intro" to "<#f4bd6a>Разбор и ремонт<newline><#e8dfd2>Разборщик заберёт элитную вещь. При успехе вы получите материалы для Ремонтника.<newline>Ремонт вернёт прочность. Уровень, чары и привязка сохранятся.",
            "dungeons-guide-crafting-mechanics" to "<#f4bd6a>Как применить книгу<newline><#e8dfd2>Книгу EliteMobs перетащите на подходящую элитную вещь в инвентаре. Попытка бесплатная и сработает сразу. Проверьте оба шанса на книге.<newline>При неудаче книга исчезнет. Риск потерять и вещь — <#f4d87a>до 1%<#e8dfd2> от неудачных попыток.",
            "dungeons-guide-crafting-commands" to "<#f4bd6a>Свитки и привязка<newline><#e8dfd2><#85dfc4>«Меню данжей»<#e8dfd2> → <#85dfc4>«Телепорты»<#e8dfd2> → <#85dfc4>«Гильдия»<#e8dfd2>.<newline>У мастера свитков можно дать обычной вещи элитный уровень. Снятие привязки — отдельная услуга. Перед оплатой проверьте цену.",
            "dungeons-guide-quests-label" to "<#d7b486>Квесты",
            "dungeons-guide-quests-tooltip" to "<#e6fff3>Как брать и отслеживать квесты.",
            "dungeons-guide-quests-intro" to "<#f4bd6a>Как получить награду<newline><#e8dfd2>Возьмите задание у персонажа. Цель появится сама. Выполните её и заберите награду.",
            "dungeons-guide-quests-mechanics" to "<#f4bd6a>Если задание недоступно<newline><#e8dfd2>Можно вести до <#f4d87a>10 заданий<#e8dfd2>. В <#85dfc4>«Меню данжей»<#e8dfd2> → <#85dfc4>«Задания»<#e8dfd2> смените цель или отмените задание.<newline>Обратитесь к нужному персонажу. Иногда нужно пройти прошлый этап или дождаться повтора.",
            "dungeons-guide-quests-commands" to "<#f4bd6a>Компас<newline><#e8dfd2>Сначала цель задания. Радиус — <#f4d87a>64 блока<#e8dfd2>.<newline><#f4d87a>☠<#e8dfd2> босс · <#f4d87a>⚔<#e8dfd2> элита/арена · <#f4d87a>□<#e8dfd2> доступный сундук<newline><#f4d87a>!<#e8dfd2> есть задание · <#f4d87a>?<#e8dfd2> нет доступных заданий<newline><#f4d87a>⚑<#e8dfd2> Гильдия · <#f4d87a>▲<#e8dfd2> тренер · <#f4d87a>¤<#e8dfd2> торговец · <#f4d87a>↔<#e8dfd2> переход<newline><#f4d87a>+<#e8dfd2> ремонт · <#f4d87a>×<#e8dfd2> разбор · <#f4d87a>★<#e8dfd2> зачарование<newline><#f4d87a>÷<#e8dfd2> отвязка · <#f4d87a>≡<#e8dfd2> свитки · <#f4d87a>●<#e8dfd2> другая услуга",
            "dungeons-guide-groups-label" to "<#d7b486>Группа",
            "dungeons-guide-groups-tooltip" to "<#e6fff3>Как пройти вместе.",
            "dungeons-guide-groups-intro" to "<#f4bd6a>Как собрать группу<newline><#e8dfd2>На спавне перейдите к порталам. Откройте <#85dfc4>«Меню данжей»<#e8dfd2> → <#85dfc4>«Группа»<#e8dfd2>.<newline>Лидер создаёт группу и приглашает игроков по нику. Участники принимают приглашение. Проверьте состав и подготовьте снаряжение.",
            "dungeons-guide-groups-mechanics" to "<#f4bd6a>Как войти вместе<newline><#e8dfd2>Лидер выбирает данж. Каждый участник отдельно подтверждает тот же маршрут и сложность.<newline>Если кто-то отказался, опоздал или вышел, проверьте состав и выберите маршрут ещё раз.",
            "dungeons-guide-groups-commands" to "<#f4bd6a>Во время похода<newline><#e8dfd2>Держитесь рядом для общего прогресса заданий. Через <#85dfc4>«Группу»<#e8dfd2> можно выйти из команды. У начатого похода свои условия возврата.",
            "dungeons-guide-commands-label" to "<#d7b486>Управление",
            "dungeons-guide-commands-tooltip" to "<#e6fff3>Короткая памятка.<newline><#e8dfd2>Как открыть меню, начать поход и пользоваться сохранениями.",
            "dungeons-guide-commands-intro" to "<#f4bd6a>Меню внутри данжа<newline><#e8dfd2><#9bd48d>Shift + F<#e8dfd2> открывает меню группы, припасов и выхода.<newline>В лобби нажмите <#85dfc4>«Начать поход»<#e8dfd2>. В открытом данже запуск не нужен. Для выхода раньше срока выберите <#85dfc4>«Выйти из данжа»<#e8dfd2>.",
            "dungeons-guide-commands-mechanics" to "<#f4bd6a>Как вернуться<newline><#e8dfd2>Червоточина ведёт к обычной точке появления.<newline><#9bd48d>Shift + F<#e8dfd2> → <#85dfc4>«Продолжить с места выхода»<#e8dfd2>. Войдите в личный портал. Кнопка <#85dfc4>«К началу данжа»<#e8dfd2> ведёт ко входу.",
            "dungeons-guide-commands-commands" to "<#f4bd6a>Сохранения<newline><#e8dfd2>В <#85dfc4>«Сохранениях»<#e8dfd2> выберите точку или запомните текущую. Доступно <#f4d87a>5 ручных точек<#e8dfd2> и <#f4d87a>3 автосохранения<#e8dfd2>. Интервал можно менять.<newline>Смерть сохраняет точки. Предметы, монстры и награды не откатываются. После завершения или смены копии данжа точки недоступны.",
            "menu-close-label" to "<#ffffff>Закрыть меню",
            "settings-flight-back-label" to "<#ffffff>‹ Назад",
            "settings-flight-auto-off-help" to "<#e8dfd2>Отключение сохранит накопленный заряд.<newline><#e8dfd2>Режим полёта включается на предыдущем экране.",
            "settings-flight-auto-current" to "<#e8dfd2>Настройки / Полёт / Автопополнение<newline><#e8dfd2>Выбран способ: <state>",
            "settings-flight-auto-label" to "<#d7b486>Авто: <state><#d7b486> ›",
            "settings-flight-unavailable" to "<#e8dfd2>Запас заряда и состояние полёта недоступны.<newline>Откройте раздел позже, чтобы обновить данные.",
            "settings-flight-status" to "<#e4b878>Запас заряда<newline><#9bd48d><filled><#e8dfd2><empty>  <#e8dfd2><percent>%<newline><#e8dfd2><charge> / <maximum><#e8dfd2>    Полёт: <state>",
            "settings-flight-unavailable-label" to "<#ffffff>Полёт: неизвестно",
            "settings-flight-disable-label" to "<#d7b486>Выключить полёт",
            "settings-flight-enable-label" to "<italic:false><#9bd48d>Включить полёт",
            "settings-flight-how" to "<italic:false><#e8dfd2>Заряд расходуется при движении в воздухе и зависании.<newline>Для взлёта включите полёт и дважды нажмите прыжок.<newline><#e8dfd2>Нужны доступ к полёту и оставшийся заряд.",
            "settings-flight-breadcrumb" to "<italic:false><#e8dfd2>Настройки / Мир и перемещение / Полёт",
            "settings-flight-title" to "<italic:false><#f4bd6a>Полёт и подзарядка",
            "settings-staff-hud-title" to "<#86dcf1>Посохи",
            "settings-staff-hud-body" to "<#e8dfd2>Режим интерфейса посоха: <mode>.<newline>Для голограммы выберите положение: <placement>.<newline><#e8dfd2>Настройки сохраняются отдельно для вашего игрока.",
            "settings-staff-hud-mode-hologram" to "<#d7b486>Голограмма",
            "settings-staff-hud-mode-hologram-tooltip" to "<#e8dfd2>Показывать способности посоха в виде голограммы.",
            "settings-staff-hud-mode-bossbar" to "<#d7b486>Боссбар",
            "settings-staff-hud-mode-bossbar-tooltip" to "<#e8dfd2>Показывать способности посоха в боссбаре у верхнего края экрана.",
            "settings-staff-hud-mode-off" to "<#e8dfd2>Выключить",
            "settings-staff-hud-mode-off-tooltip" to "<#e8dfd2>Скрыть интерфейс способностей посоха.",
            "settings-staff-hud-placement-top" to "<#d7b486>Вверху экрана",
            "settings-staff-hud-placement-top-tooltip" to "<#e8dfd2>Размещать голограмму в верхней части поля зрения.",
            "settings-staff-hud-placement-bottom" to "<#d7b486>Внизу экрана",
            "settings-staff-hud-placement-bottom-tooltip" to "<#e8dfd2>Размещать голограмму в нижней части поля зрения.",
            "settings-portal-style-option-tooltip" to "<#e8dfd2>Оформление: <state><newline><newline><#d7b486>Нажмите, чтобы выбрать этот вид портала.",
            "settings-options-flight-body" to "<#e8dfd2>Выберите ресурс для автоматической покупки заряда.",
            "settings-options-flight-title" to "<#f4bd6a>Автопополнение заряда",
            "settings-options-portal-style-body" to "<#e8dfd2>Выберите оформление создаваемого портала.<newline>Галочка отмечает текущий стиль.",
            "settings-options-portal-style-title" to "<#86dcf1>Вид портала",
            "settings-options-lands-body" to "<#e8dfd2>Покажите границы территории рядом с собой<newline>или отключите их подсветку.",
            "settings-options-lands-title" to "<#9bd48d>Границы земель",
            "settings-options-tablist-body" to "<#e8dfd2>Выберите разделы над и под таблицей игроков.<newline>Выбор сохраняется, даже когда дополнительные строки отключены.",
            "settings-options-tablist-capacity-body" to "<#e8dfd2>Выбрано секций: <sections>. Занято строк: <used>/<maximum>; свободно: <available>.<newline>Резервируем место для данных, которые появятся позже. Выбор проверяется до включения раздела.",
            "settings-options-tablist-overflow-body" to "<#f4bd6a>Выбрано секций: <sections>. Занято строк: <used>/<maximum> — текущий выбор превышает вместимость.<newline><#e8dfd2>В расчёте зарезервированы будущие данные. Отключите ненужные разделы; выключение доступно.",
            "settings-tablist-capacity-available-tooltip" to "<#e8dfd2>В этом выборе занято строк: <used>/<maximum>; свободно: <available>.",
            "settings-tablist-capacity-denied-tooltip" to "<#f4bd6a>При включении будет занято <used>/<maximum> строк. Раздел не поместится; отключите другой раздел.",
            "settings-tablist-capacity-overflow-tooltip" to "<#f4bd6a>Сейчас занято <used>/<maximum> строк — превышена вместимость. Этот раздел можно выключить.",
            "settings-tablist-capacity-rejected" to "<#f4bd6a>Не хватает места (<used>/<maximum> строк). Отключите другой раздел.",
            "settings-options-tablist-title" to "<#86dcf1>Список игроков",
            "settings-scoreboard-rewards-label" to "Итог наград",
            "settings-scoreboard-rewards-tooltip" to "<#e8dfd2>Итог под квестами: получено сегодня / всего.<newline>Показывается вместе с секцией квестов.",
            "settings-options-scoreboard-body" to "<#e8dfd2>Выберите, что показывать справа. Лимит — <#f4d87a>15 строк<#e8dfd2>.<newline>Первыми скрываются онлайн, итог наград, навыки и профессии.",
            "settings-scoreboard-selected" to "<italic:false><#9bd48d>✔ <label>",
            "settings-scoreboard-unselected" to "<italic:false><#ffffff><label>",
            "settings-scoreboard-visible-label" to "<#d7b486>Боковая панель",
            "settings-scoreboard-visible-tooltip" to "<#e8dfd2>Показывать основную панель справа.<newline>Выбор секций сохраняется и при отключённой панели.<newline>Панели активных занятий управляются отдельно.",
            "settings-scoreboard-rank-label" to "Ранг и профиль",
            "settings-scoreboard-rank-tooltip" to "<#e8dfd2>Ваш текущий ранг и переход к его прогрессу.",
            "settings-scoreboard-balance-label" to "Баланс",
            "settings-scoreboard-balance-tooltip" to "<#e8dfd2>Монеты и премиум-валюта.",
            "settings-scoreboard-location-label" to "Место",
            "settings-scoreboard-location-tooltip" to "<#e8dfd2>Мир и земля на Выживании.",
            "settings-scoreboard-quests-label" to "Квесты",
            "settings-scoreboard-quests-tooltip" to "<#e8dfd2>Текущие задания и их прогресс.<newline>Если заданий нет, секция скрывается.<newline>Отключение также скрывает итог наград.",
            "settings-scoreboard-footer-label" to "Онлайн и пинг",
            "settings-scoreboard-footer-tooltip" to "<#e8dfd2>Нижняя строка: число игроков и задержка соединения.",
            "settings-scoreboard-rank-progress-label" to "Прогресс ранга",
            "settings-scoreboard-rank-progress-tooltip" to "<#e8dfd2>Следующий ранг, активные минуты и выполненные пути.<newline>На верхнем ранге секция скрывается.",
            "settings-scoreboard-coordinates-label" to "Координаты",
            "settings-scoreboard-coordinates-tooltip" to "<#e8dfd2>Координаты X/Y/Z и направление взгляда.",
            "settings-scoreboard-profession-label" to "Профессии",
            "settings-scoreboard-profession-tooltip" to "<#e8dfd2>До двух ваших работ: уровень и прогресс до следующего.<newline>Если работ нет, секция скрывается.",
            "settings-scoreboard-skills-label" to "Навыки",
            "settings-scoreboard-skills-tooltip" to "<#e8dfd2>До двух выбранных навыков: уровень и прогресс.<newline>Без выбора — два наиболее развитых навыка.",
            "settings-scoreboard-activity-label" to "Текущее занятие",
            "settings-scoreboard-activity-tooltip" to "<#e8dfd2>Встраивает текущую игровую панель в основную.<newline>Если отдельной панели нет — показывает охоту в вашем мире.<newline>При отключении игровые панели работают как раньше.",
            "settings-scoreboard-skills-choose-label" to "Выбрать навыки",
            "settings-scoreboard-skills-choose-tooltip" to "<#e8dfd2>Выберите до двух навыков для панели.",
            "settings-scoreboard-skills-choose-body" to "<#e8dfd2>Выберите до двух навыков.<newline>Третий выбор заменит первый. Повторное нажатие снимает выбор.<newline>Без выбора показываются два наиболее развитых навыка.",
            "settings-scoreboard-skills-unavailable" to "<#e8dfd2>В этом режиме навыки недоступны.",
            "settings-scoreboard-skills-auto-label" to "<#d7b486>Два лучших навыка",
            "settings-scoreboard-skills-back-label" to "<#ffffff>‹ Назад",
            "settings-tablist-visible-label" to "<#d7b486>Строки TAB",
            "settings-tablist-visible-tooltip" to "<#e8dfd2>Показывать дополнительные строки над и под таблицей игроков.<newline>Выбор разделов и навыков сохраняется.",
            "settings-tablist-profile-label" to "Профиль",
            "settings-tablist-profile-tooltip" to "<#e8dfd2>Имя игрока и текущий ранг.",
            "settings-tablist-balance-label" to "Баланс",
            "settings-tablist-balance-tooltip" to "<#e8dfd2>Монеты и премиальные токены.",
            "settings-tablist-location-label" to "Мир и место",
            "settings-tablist-location-tooltip" to "<#e8dfd2>Текущий мир и место в нём.",
            "settings-tablist-coordinates-label" to "Координаты",
            "settings-tablist-coordinates-tooltip" to "<#e8dfd2>Позиция и направление взгляда.",
            "settings-tablist-rank-progress-label" to "Прогресс ранга",
            "settings-tablist-rank-progress-tooltip" to "<#e8dfd2>Следующий ранг и продвижение к нему.",
            "settings-tablist-quests-label" to "Квесты",
            "settings-tablist-quests-tooltip" to "<#e8dfd2>Активные задания и их прогресс. Без заданий раздел скрывается.",
            "settings-tablist-activity-label" to "Текущее занятие",
            "settings-tablist-activity-tooltip" to "<#e8dfd2>Строки текущей игровой активности, если они доступны.",
            "settings-tablist-profession-label" to "Профессии",
            "settings-tablist-profession-tooltip" to "<#e8dfd2>Уровень и прогресс ваших профессий.",
            "settings-tablist-skills-label" to "Навыки",
            "settings-tablist-skills-tooltip" to "<#e8dfd2>До двух выбранных навыков; без выбора показываются два лучших.",
            "settings-tablist-online-label" to "Онлайн",
            "settings-tablist-online-tooltip" to "<#e8dfd2>Общий онлайн и число игроков на текущем сервере.",
            "settings-tablist-technical-label" to "Пинг и TPS",
            "settings-tablist-technical-tooltip" to "<#e8dfd2>Задержка соединения и число тиков сервера в секунду.",
            "settings-tablist-skills-title" to "<#86dcf1>Навыки в списке игроков",
            "settings-tablist-skills-choose-label" to "Выбрать навыки",
            "settings-tablist-skills-choose-tooltip" to "<#e8dfd2>Выберите до двух навыков для списка игроков.",
            "settings-tablist-skills-choose-body" to "<#e8dfd2>Выберите до двух навыков.<newline>Третий выбор заменит первый; повторное нажатие снимает выбор.<newline>Без выбора показываются два наиболее развитых навыка.",
            "settings-tablist-skills-unavailable" to "<#e8dfd2>Сейчас нет доступных навыков для выбора.",
            "settings-tablist-skills-auto-label" to "<#d7b486>Два лучших навыка",
            "settings-tablist-skills-back-label" to "<#ffffff>‹ Назад",
            "settings-options-scoreboard-title" to "<#86dcf1>Информационная панель",
            "settings-options-item-info-body" to "<#e8dfd2>Показывать название блока или мебели ItemsAdder, на которые вы смотрите.<newline>Технический ID можно включить отдельно. Обычные блоки Minecraft не отображаются.",
            "settings-options-item-info-title" to "<#86dcf1>Информация о блоке",
            "settings-item-info-id-label" to "<#d7b486>ID: <state>",
            "settings-item-info-id-tooltip" to "<#e8dfd2>Добавлять внутренний ID второй строкой.<newline>По умолчанию показывается только название.",
            "settings-item-info-layout-label" to "<#d7b486>Голограмма ›",
            "settings-item-info-layout-tooltip" to "<#e8dfd2>Точно изменить размер и положение подсказки на экране.",
            "settings-item-info-layout-title" to "<#86dcf1>Положение голограммы",
            "settings-item-info-layout-body" to "<#e8dfd2>Настройте размер и смещение относительно удобного положения Lands.<newline>Положительное значение двигает подсказку вверх или вправо, отрицательное — вниз или влево.",
            "settings-item-info-scale-label" to "<#d7b486>Размер",
            "settings-item-info-vertical-label" to "<#d7b486>Смещение вверх",
            "settings-item-info-horizontal-label" to "<#d7b486>Смещение вправо",
            "settings-item-info-layout-apply" to "<#9bd48d>Применить",
            "settings-item-info-layout-reset" to "<#e8dfd2>Как у Lands",
            "settings-item-info-layout-reset-tooltip" to "<#e8dfd2>Размер 0.90, высота +0.50, по горизонтали 0.00.",
            "legacy-settings-container-preview" to "<italic:false><#86dcf1>Контейнеры ›",
            "legacy-settings-container-preview-tooltip" to "<#e6fff3>Личный предпросмотр содержимого сундуков и других контейнеров.<newline><#e8dfd2>Размер, раскладку и вид можно настроить отдельно.",
            "settings-container-preview-title" to "<#86dcf1>Предпросмотр контейнера",
            "settings-container-preview-body" to "<#e8dfd2>Сейчас: <state>.<newline>Источник параметров: <source>.<newline>Эта настройка независима от режима «Информация о блоке».",
            "settings-container-preview-source-server" to "<#e8dfd2>настройки сервера",
            "settings-container-preview-source-personal" to "<#e8dfd2>личные настройки (часть значений наследуется)",
            "settings-container-preview-permission-granted" to "<#9bd48d>У вас есть право arc.chest-preview; предпросмотр доступен.",
            "settings-container-preview-permission-missing" to "<#e8dfd2>Для предпросмотра требуется право arc.chest-preview. Сейчас его нет; настройки сохранятся и начнут действовать после выдачи права.",
            "settings-container-preview-enabled-label" to "<#d7b486>Предпросмотр: <state>",
            "settings-container-preview-enabled-tooltip" to "<#e8dfd2>Включает или выключает контейнерный предпросмотр только у вас.<newline>Работает независимо от «Информации о блоке».",
            "settings-container-preview-layout-label" to "<#d7b486>Раскладка ›",
            "settings-container-preview-layout-tooltip" to "<#e8dfd2>Масштаб, число предметов, столбцы и расстояния.",
            "settings-container-preview-layout-title" to "<#86dcf1>Раскладка контейнера",
            "settings-container-preview-layout-body" to "<#e8dfd2>До 54 групп предметов в 9 столбцах. Панель закреплена у контейнера.<newline>После сброса страница снова следует настройкам сервера.",
            "settings-container-preview-scale-label" to "<#d7b486>Масштаб панели",
            "settings-container-preview-max-items-label" to "<#d7b486>Число предметов",
            "settings-container-preview-columns-label" to "<#d7b486>Столбцы",
            "settings-container-preview-cell-spacing-label" to "<#d7b486>Промежуток ячеек",
            "settings-container-preview-max-distance-label" to "<#d7b486>Дистанция показа",
            "settings-container-preview-vertical-gap-label" to "<#d7b486>Высота над контейнером",
            "settings-container-preview-appearance-label" to "<#d7b486>Внешний вид ›",
            "settings-container-preview-appearance-tooltip" to "<#e8dfd2>Размер и поза предметов, количество и яркость.",
            "settings-container-preview-appearance-title" to "<#86dcf1>Внешний вид предметов",
            "settings-container-preview-appearance-body" to "<#e8dfd2>Объём иконок: 0.05 — почти плоско, 1.0 — полный 3D-объём.<newline>Наклон и поворот меняют обычные блоки в режиме GUI.",
            "settings-container-preview-icon-scale-label" to "<#d7b486>Размер иконок",
            "settings-container-preview-depth-scale-label" to "<#d7b486>Объём иконок",
            "settings-container-preview-block-pitch-label" to "<#d7b486>Наклон блоков",
            "settings-container-preview-block-yaw-label" to "<#d7b486>Поворот блоков",
            "settings-container-preview-show-counts-label" to "<#d7b486>Счётчик: <state>",
            "settings-container-preview-show-counts-tooltip" to "<#e8dfd2>Включить или скрыть общее количество одинаковых предметов в контейнере.",
            "settings-container-preview-count-scale-label" to "<#d7b486>Размер количества",
            "settings-container-preview-count-offset-y-label" to "<#d7b486>Высота количества",
            "settings-container-preview-brightness-label" to "<#d7b486>Яркость предметов",
            "settings-container-preview-background-opacity-label" to "<#d7b486>Непрозрачность фона",
            "settings-container-preview-item-transform-label" to "<#d7b486>Поза модели: <state>",
            "settings-container-preview-item-transform-tooltip" to "<#e8dfd2>Нажмите, чтобы переключить GUI → FIXED → NONE.",
            "settings-container-preview-transform-gui" to "для интерфейса",
            "settings-container-preview-transform-fixed" to "фиксированная",
            "settings-container-preview-transform-none" to "без поворота",
            "settings-container-preview-apply" to "<#9bd48d>Применить",
            "settings-container-preview-reset-page" to "<#e8dfd2>Как на сервере",
            "settings-container-preview-reset-page-tooltip" to "<#e8dfd2>Сбросить личные значения на этой странице.",
            "settings-container-preview-reset-all" to "<#e8dfd2>Сбросить всё",
            "settings-container-preview-reset-all-tooltip" to "<#e8dfd2>Все значения снова будут следовать настройкам сервера.",
            "settings-options-escape-body" to "<#e8dfd2>Назад — к предыдущему экрану; без него — выход. Закрыть — выйти из меню.<newline>Кнопка «Назад» или «Закрыть», заданная меню, определяет и действие Escape. Настройка применяется только в меню без своей кнопки выхода.",
            "settings-options-escape-title" to "<#f3a2c9>Поведение Escape",
            "settings-options-shortcut-body" to "<#e8dfd2>Выберите действие для сочетания Shift + F.<newline>Обычная клавиша F продолжит менять предметы в руках.",
            "settings-options-shortcut-title" to "<#f3a2c9>Горячая клавиша Shift + F",
            "settings-options-body" to "<#e8dfd2>Сейчас: <#e8dfd2><state>",
            "settings-selected-option" to "<italic:false><#9bd48d>✔ <label>",
            "settings-trails-unavailable-tooltip" to "<#e8dfd2>Состояние тропинок на этом сервере недоступно.<newline><#e8dfd2>Кнопка не меняет настройки.<newline>Попробуйте открыть раздел позже или на другом сервере.",
            "settings-unavailable-state" to "<#e8dfd2>недоступно",
            "settings-grave-label" to "<#c4a7e7>Моя могила ›",
            "settings-grave-tooltip" to "<#e8dfd2>Выберите модель могилы и надпись для следующих смертей.",
            "settings-grave-title" to "<#c4a7e7>Моя могила",
            "settings-grave-model-field" to "<#e8dfd2>Модель",
            "settings-grave-text-field" to "<#e8dfd2>Надпись",
            "settings-grave-value" to "<#ffffff><value>",
            "settings-grave-future" to "<#e8dfd2>Настройки действуют только на будущие могилы. Уже появившиеся сохранят свой вид и надпись.",
            "settings-grave-models-label" to "<#ffffff>Модель могилы ›",
            "settings-grave-models-tooltip" to "<#e8dfd2>Случайная модель или один из десяти постоянных вариантов.",
            "settings-grave-models-title" to "<#c4a7e7>Модель могилы",
            "settings-grave-models-body" to "<#e8dfd2>Обычные модели компактные. Варианты с изображением — высокие памятники.<newline><newline>Если изображения недоступны, появится соответствующая компактная модель.",
            "settings-grave-text-label" to "<#ffffff>Надпись на могиле ›",
            "settings-grave-text-tooltip" to "<#e8dfd2>Случайная эпитафия по причине смерти, своя фраза или могила без надписи.",
            "settings-grave-text-title" to "<#c4a7e7>Надпись на могиле",
            "settings-grave-text-body" to "<#e8dfd2>Выберите режим надписи. Свою фразу можно проверить в предпросмотре перед сохранением.",
            "settings-grave-mode-auto" to "По причине смерти",
            "settings-grave-mode-auto-description" to "<#e8dfd2>Для каждой могилы выбирается короткая случайная эпитафия по причине смерти.",
            "settings-grave-mode-custom" to "Своя надпись",
            "settings-grave-mode-custom-description" to "<#e8dfd2>Одна личная фраза на будущих могилах. Откройте редактор, чтобы написать или изменить её.",
            "settings-grave-mode-none" to "Без надписи",
            "settings-grave-mode-none-description" to "<#e8dfd2>Могила будет без эпитафии. Сохранённая личная фраза останется в редакторе.",
            "settings-grave-choice" to "<#ffffff><label>",
            "settings-grave-choice-selected" to "<#9bd48d>✔ <label>",
            "settings-grave-editor-title" to "<#c4a7e7>Своя надпись",
            "settings-grave-editor-body" to "<#e8dfd2>Одна строка до 80 символов, без цветов и разметки. Пробелы по краям убираются. Сначала проверьте надпись в предпросмотре.",
            "settings-grave-input-label" to "<#ffffff>Текст надписи",
            "settings-grave-preview-label" to "<#c4a7e7>Предпросмотр ›",
            "settings-grave-preview-title" to "<#c4a7e7>Предпросмотр надписи",
            "settings-grave-preview-body" to "<#e8dfd2>Эта фраза появится на будущих могилах. Переносы на самом памятнике зависят от его формы.",
            "settings-grave-save-label" to "<#9bd48d>Сохранить надпись",
            "settings-grave-edit-label" to "<#c4a7e7>Изменить текст ›",
            "settings-grave-invalid-text" to "<#ff6b61>Введите непустую строку до 80 символов без разметки, переносов и скрытых знаков. Используйте буквы и символы, которые поддерживает шрифт.",
            "settings-grave-saving" to "<#e8dfd2>Сохраняем настройку… Можно вернуться назад; результат не откроет меню заново.",
            "settings-grave-saved" to "<#9bd48d>Сохранено. Настройка применится к будущим могилам.",
            "settings-grave-save-failed" to "<#ff6b61>Сохранение не подтверждено. Повторите попытку.",
            "settings-grave-back" to "<#ffffff>‹ Назад",
            "settings-grave-style-random" to "Случайная модель",
            "settings-grave-style-random-description" to "<#e8dfd2>Модель выбирается заново для каждой могилы. Варианты с изображением участвуют, когда они доступны.",
            "settings-grave-style-slate" to "Сланцевая плита",
            "settings-grave-style-slate-description" to "<#e8dfd2>Тёмная ступенчатая плита, мох и красный цветок.",
            "settings-grave-style-obelisk" to "Кварцевый обелиск",
            "settings-grave-style-obelisk-description" to "<#e8dfd2>Светлый кварц, узкая вершина и золотистая полоса у основания.",
            "settings-grave-style-cairn" to "Каменное надгробие",
            "settings-grave-style-cairn-description" to "<#e8dfd2>Низкое каменное надгробие со мхом. Надпись расположена на верхней плите.",
            "settings-grave-style-timber" to "Деревянный крест",
            "settings-grave-style-timber-description" to "<#e8dfd2>Еловый крест, небольшие камни и сухой куст у основания.",
            "settings-grave-style-broken" to "Расколотая плита",
            "settings-grave-style-broken-description" to "<#e8dfd2>Чёрный камень с неровным верхом и окисленной медной отделкой.",
            "settings-grave-style-engraved_slate" to "Сланец с изображением",
            "settings-grave-style-engraved_slate-description" to "<#e8dfd2>Высокий памятник с изображением в тёмной сланцевой раме.<newline>Без изображений — компактная сланцевая плита.",
            "settings-grave-style-engraved_obelisk" to "Кварц с изображением",
            "settings-grave-style-engraved_obelisk-description" to "<#e8dfd2>Высокий памятник со светлой кварцевой рамой и золотистой отделкой.<newline>Без изображений — компактный кварцевый обелиск.",
            "settings-grave-style-engraved_cairn" to "Камень с изображением",
            "settings-grave-style-engraved_cairn-description" to "<#e8dfd2>Высокий памятник в каменной раме со мхом.<newline>Без изображений — низкое каменное надгробие.",
            "settings-grave-style-engraved_timber" to "Песчаник с изображением",
            "settings-grave-style-engraved_timber-description" to "<#e8dfd2>Высокий памятник в тёплой раме из песчаника.<newline>Без изображений — компактный деревянный крест.",
            "settings-grave-style-engraved_broken" to "Чёрный камень с изображением",
            "settings-grave-style-engraved_broken-description" to "<#e8dfd2>Высокий памятник в чёрной каменной раме с медной отделкой.<newline>Без изображений — компактная расколотая плита.",
            "settings-back-label" to "<#ffffff>‹ Назад",
            "settings-hub-body" to "<#e8dfd2>Настройте игру под себя.<newline><#e8dfd2>Shift + F: <#e8dfd2><shortcut><#e8dfd2>    Escape: <#e8dfd2><escape>",
            "ignore-label" to "<#c4a7e7>Игнор ›",
            "ignore-tooltip" to "<#e8dfd2>Выберите, что скрыть у себя для каждого игрока.",
            "ignore-list-title" to "<#e5ba73>Игнор",
            "ignore-list-body" to "<#c4a7e7>В вашем списке · <configured>    <#e8dfd2>Страница <page> из <pages><newline>Сначала игроки из вашего списка, затем остальные в сети.",
            "ignore-list-empty" to "<#e8dfd2>Ваш список пуст. В сети пока нет других игроков.",
            "ignore-search-empty" to "<#f4bd6a>Никого не нашли. Проверьте ник или сбросьте поиск.",
            "ignore-saved-player" to "<#c4a7e7><player> ›",
            "ignore-new-player" to "<#ffffff><player> ›",
            "ignore-online" to "<#e8dfd2>В сети",
            "ignore-offline" to "<#e8dfd2>Сейчас не в сети",
            "ignore-player-title" to "<#e5ba73>Игнор · <player>",
            "ignore-player-body" to "<color:#ffffff>○ Видно    <color:#9bd48d>✔ Скрыто для вас<newline><color:#e8dfd2>Чат включает сообщения о входе и выходе.<newline>Игрок по-прежнему видит вас.<newline>Скрытие игрока в мире <color:#f4bd6a>отключает PvP в обе стороны.<newline><color:#e8dfd2>Чат и TAB на PvP не влияют.",
            "ignore-chat" to "Чат и личные сообщения",
            "ignore-tab" to "Список игроков (TAB)",
            "ignore-world" to "Игрок в мире",
            "ignore-on" to "<#9bd48d>✔ <label>",
            "ignore-off" to "<#ffffff>○ <label>",
            "ignore-hide-all" to "<#ffffff>Скрыть всё",
            "ignore-reset" to "<#ff6b61>Сбросить настройки",
            "ignore-all-title" to "<#e5ba73>Игнор · Все игроки",
            "ignore-all-body" to "<color:#f4bd6a>Сейчас вы игнорируете всех игроков.<newline><color:#e8dfd2>Они по-прежнему видят вас.<newline><color:#f4bd6a>PvP со всеми выключено в обе стороны.<newline><color:#e8dfd2>Отключите общий игнор, чтобы снова действовали<newline>настройки для отдельных игроков.",
            "ignore-unblock-all" to "<#ffffff>Отключить общий игнор",
            "ignore-failed" to "<#ff6b61>Не удалось сохранить настройки. Попробуйте ещё раз.",
            "settings-join-messages-label" to "<#c4a7e7>Фразы входа ›",
            "settings-join-messages-tooltip" to "<#e8dfd2>Выберите приветственные фразы или отредактируйте свою целиком.<newline><#e8dfd2>Внутри также доступны сообщения при выходе.<newline>Доступ зависит от вашей привилегии.",
            "settings-quest-display-label" to "<#c4abff>Трекер квестов ›",
            "settings-quest-display-tooltip" to "<#e8dfd2>Выберите способ отображения прогресса квестов.",
            "settings-world-tooltip" to "<italic:false><#e8dfd2>Тропинки, границы земель и полёт.<newline>Доступ к порталам и их оформление.",
            "settings-world-label" to "<italic:false><#9bd48d>Мир и перемещение ›",
            "settings-social-tooltip" to "<italic:false><#e8dfd2>Канал чата, уведомления, запросы телепортации и фразы входа.",
            "settings-social-label" to "<italic:false><#e5ba73>Общение ›",
            "settings-interface-tooltip" to "<italic:false><#e8dfd2>Панели, квесты, подсказки, предпросмотр контейнеров и эффекты.",
            "settings-interface-label" to "<italic:false><#86dcf1>Интерфейс ›",
            "settings-controls-tooltip" to "<italic:false><#e8dfd2>Горячая клавиша и поведение Escape.<newline>Редактирование табличек и посадка на ступеньки.",
            "settings-controls-label" to "<italic:false><#f3a2c9>Управление ›",
            "settings-world-back-label" to "<#ffffff>‹ Назад",
            "settings-world-body" to "<italic:false><#e8dfd2>Границы, тропинки и ваши порталы.<newline>Полёт и способ пополнения заряда настраиваются отдельно.",
            "settings-world-title" to "<italic:false><#9bd48d>Мир и перемещение",
            "settings-social-back-label" to "<#ffffff>‹ Назад",
            "settings-social-body" to "<italic:false><#e8dfd2>Канал чата, объявления и входящие запросы.<newline>Фразы входа и выхода выбираются отдельно.",
            "settings-social-title" to "<italic:false><#e5ba73>Общение",
            "settings-interface-back-label" to "<#ffffff>‹ Назад",
            "settings-interface-body" to "<italic:false><#e8dfd2>Выберите панели и подсказки, которые хотите видеть.",
            "settings-interface-title" to "<italic:false><#86dcf1>Интерфейс",
            "settings-controls-back-label" to "<#ffffff>‹ Назад",
            "settings-controls-body" to "<italic:false><#e8dfd2>Горячая клавиша открывает выбранное меню.<newline>Escape возвращает назад или закрывает всю цепочку.",
            "settings-controls-title" to "<italic:false><#f3a2c9>Управление",
            "legacy-action-flight-recharge-tooltip" to "<#e6fff3>Меню ручного пополнения запаса полёта.<newline><#e8dfd2>В нём можно выбрать опыт или игровые деньги<newline>и посмотреть стоимость доступного количества.<newline>Покупка заряда выполняется в этом меню.<newline><newline><#d7b486>Нажмите, чтобы открыть пополнение.",
            "legacy-action-flight-toggle-tooltip" to "<#e6fff3>Включить или выключить режим полёта за заряд.<newline><#e8dfd2>Для взлёта дважды нажмите прыжок.<newline>Нужны доступ к полёту и оставшийся заряд.<newline>Эта кнопка не выбирает способ подзарядки.<newline><newline><#d7b486>Нажмите, чтобы переключить режим полёта.",
            "legacy-action-flight-off-tooltip" to "<#e6fff3>Отключить автоматическую покупку заряда.<newline><#e8dfd2>Опыт и деньги перестанут тратиться<newline>на автопополнение. Накопленный заряд сохранится,<newline>и его можно будет использовать для полёта.<newline><newline><#d7b486>Нажмите, чтобы выключить автоподзарядку.",
            "legacy-action-flight-money-tooltip" to "<#e6fff3>Автоматически пополнять заряд за игровые деньги.<newline><#e8dfd2>Когда запас снизится, деньги будут списываться<newline>с вашего баланса без отдельного нажатия.<newline>Автопополнение за опыт будет выключено.<newline><newline><#d7b486>Нажмите, чтобы выбрать оплату деньгами.",
            "legacy-action-flight-exp-tooltip" to "<#e6fff3>Автоматически пополнять заряд за очки опыта.<newline><#e8dfd2>Когда запас снизится, опыт будет списываться<newline>без отдельного нажатия. Это очки, а не уровни.<newline>Автопополнение за деньги будет выключено.<newline><newline><#d7b486>Нажмите, чтобы выбрать оплату опытом.",
            "flight-body-start" to "<#f4bd6a>Как взлететь<newline><#e6fff3>Включите режим кнопкой «Переключить полёт», затем дважды нажмите прыжок. Нужны доступ к полёту и запас заряда. Настройка подзарядки сама по себе их не выдаёт.",
            "flight-body-recharge" to "<#f4bd6a>Автоподзарядка<newline><#e6fff3>При низком запасе заряд пополняется за выбранный ресурс: очки опыта или игровые деньги. Ресурс списывается автоматически. Режим «выкл» отключает только автопополнение.",
            "flight-body-how" to "<#f4bd6a>Как работает полёт<newline><#e6fff3>Это полёт с запасом заряда: он расходуется, пока вы летите или зависаете в воздухе. Остаток показывает полоса вверху экрана.",
            "setting-trails-off-tooltip" to "<#e6fff3>Ваши шаги участвуют в создании тропинок.<newline><#e8dfd2>Повторные проходы меняют подходящую землю<newline>и постепенно прокладывают маршрут.<newline>Выключение не убирает уже созданные тропы.<newline><newline><#d7b486>Нажмите, чтобы больше не протаптывать землю.",
            "setting-trails-on-tooltip" to "<#e6fff3>Повторные проходы постепенно протаптывают землю.<newline><#e8dfd2>Подходящие блоки меняются по стадиям,<newline>и на часто используемом маршруте появляется тропа.<newline><newline><#d7b486>Нажмите, чтобы ваши шаги создавали тропинки.",
            "setting-particles-tooltip" to "<#e6fff3>Эффекты гардероба.<newline><#e8dfd2>Отключите их, если частицы отвлекают,<newline>или включите, чтобы снова видеть эффекты.<newline>Настройка меняет их отображение для вас.<newline><newline><#d7b486>Нажмите, чтобы показать или скрыть частицы.",
            "setting-chat-local-tooltip" to "<#e6fff3>Локальный чат для общения поблизости.<newline><#e8dfd2>Ваши сообщения увидят игроки рядом.<newline>Подходит для разговора в одном месте.<newline><newline><#d7b486>Нажмите, чтобы писать в локальный чат.",
            "setting-chat-global-tooltip" to "<#e6fff3>Глобальный чат для общего общения.<newline><#e8dfd2>Сообщения отправляются в общий канал,<newline>даже если собеседник далеко от вас.<newline><newline><#d7b486>Нажмите, чтобы писать в глобальный чат.",
            "legacy-settings-portal-for-other-tooltip" to "<#e6fff3>Доступ других игроков к вашим порталам.<newline><#e8dfd2>Включено — разрешаете гостям использовать<newline>ваши порталы. Выключено — закрываете доступ.<newline>У гостя также должны быть включены чужие порталы.<newline><newline><#d7b486>Нажмите, чтобы переключить разрешение.",
            "legacy-settings-portal-by-other-tooltip" to "<#e6fff3>Использование порталов других игроков.<newline><#e8dfd2>Включено — вы разрешаете перемещать себя<newline>через чужие порталы, если владелец их открыл.<newline>Выключено — такие переходы запрещены.<newline><newline><#d7b486>Нажмите, чтобы переключить разрешение.",
            "legacy-settings-shortcut" to "<#d7b486>Shift + F ›",
            "legacy-settings-shortcut-tooltip" to "<#e6fff3>Выберите действие для Shift + F.<newline><#e8dfd2>Если вы сменили клавиши управления: приседание + смена рук.<newline>Выбор сохраняется между серверами. Обычная F не меняется.",
            "legacy-settings-escape" to "<#d7b486>Escape ›",
            "legacy-settings-escape-tooltip" to "<#e6fff3>Закрыть все меню или вернуться на предыдущий экран.<newline><#e8dfd2>По умолчанию — предыдущий открытый экран. Если его не было, меню закрывается.",
            "setting-selected" to "<#9cdb67>✔ ",
            "shortcut-unavailable" to "<#ff6b61>Назначенное действие сейчас недоступно. Выберите другое в настройках меню.",
            "escape-state-close" to "закрыть всё",
            "escape-state-back" to "назад",
            "legacy-action-escape-close" to "<#d7b486>Закрыть все меню",
            "legacy-action-escape-close-tooltip" to "<#e6fff3>Escape сразу возвращает в игру.<newline><#e8dfd2>Выберите этот режим, чтобы пропускать историю меню.",
            "legacy-action-escape-back" to "<#d7b486>Вернуться назад",
            "legacy-action-escape-back-tooltip" to "<#e6fff3>Escape возвращает на предыдущий открытый экран.<newline><#e8dfd2>После прямой команды — закрывает меню. Это режим по умолчанию.",
            "shortcut-state-main" to "главное меню",
            "legacy-action-shortcut-main" to "<#d7b486>Главное меню",
            "legacy-action-shortcut-main-tooltip" to "<#e6fff3>Открыть главное меню сервера. Назначение по умолчанию.",
            "shortcut-state-mount" to "любимый маунт",
            "legacy-action-shortcut-mount" to "<#d7b486>Любимый маунт",
            "legacy-action-shortcut-mount-tooltip" to "<#e6fff3>Призвать выбранного любимого маунта. Выберите его заранее в /mount.",
            "shortcut-state-travel" to "телепортация и дома",
            "legacy-action-shortcut-travel" to "<#d7b486>Телепортация и дома",
            "legacy-action-shortcut-travel-tooltip" to "<#e6fff3>Открыть дома и доступные точки путешествий.",
            "shortcut-state-favorites" to "избранное",
            "legacy-action-shortcut-favorites" to "<#d7b486>Избранное",
            "legacy-action-shortcut-favorites-tooltip" to "<#e6fff3>Открыть закреплённые и недавно использованные действия.",
            "shortcut-state-settings" to "настройки",
            "legacy-action-shortcut-settings" to "<#d7b486>Настройки",
            "legacy-action-shortcut-settings-tooltip" to "<#e6fff3>Открыть личные настройки сервера.",
            "shortcut-state-disabled" to "не использовать",
            "legacy-action-shortcut-disabled" to "<#d7b486>Не использовать",
            "legacy-action-shortcut-disabled-tooltip" to "<#e6fff3>Shift + F выполняет обычную смену предметов между руками.",
            "diagnostic-title" to "<#f4bd6a><problem>",
            "category-empty" to "<#e8dfd2>В этом разделе пока нет доступных действий.<newline>Попробуйте поиск или другой раздел.",
            "diagnostic-command-failed-help" to "<#e6fff3>Найдите действие через поиск — там есть описание и точная команда.<newline>Проверьте последнее сообщение чата: в нём может быть причина отказа.<newline><#e8dfd2>Недоступный на этом сервере раздел может отсутствовать в каталоге.",
            "diagnostic-lost-item-help" to "<#e6fff3>Возьмите предмет в основную руку и откройте его карточку.<newline>Для дополнительных предметов доступен рецепт, если его предоставляет каталог.<newline><#e8dfd2>Переход в магазин или на аукцион сам по себе ничего не продаёт.",
            "diagnostic-cannot-find-player-help" to "<#e6fff3>Откройте «Игроки», выберите всю сеть и сбросьте поиск.<newline>Попробуйте часть ника, затем обновите список.<newline><#e8dfd2>В списке показаны только игроки онлайн.",
            "diagnostic-cannot-claim-help" to "<#e6fff3>Откройте /privat или «Приваты» в /mm и выберите своё поселение.<newline>Проверьте лимит чанков, доступный баланс и права на расширение.<newline><#e8dfd2>Чужую территорию занять нельзя. Причина отказа появится в сообщении.",
            "diagnostic-cannot-teleport-help" to "<#e6fff3>Не двигайтесь во время отсчёта телепортации.<newline>Проверьте сохранённые дома или отправьте другу новый запрос.<newline><#e8dfd2>Если команда отказала, причина будет в последнем сообщении чата.",
            "goal-together-body" to "<#e6fff3>Найдите друга в сети: можно написать, позвать к себе или пригласить в приват.<newline><#e8dfd2>События и дуэли помогут выбрать совместное занятие.",
            "goal-develop-body" to "<#e6fff3>Откройте ранг, чтобы увидеть условия следующего повышения.<newline><#e8dfd2>Работы, задания и навыки дают отдельные цели для развития.",
            "goal-fight-body" to "<#e6fff3>Дуэли — для боя с игроком, данжи — для приключений с противниками.<newline><#e8dfd2>Условия участия и награды показаны внутри выбранной активности.",
            "goal-explore-body" to "<#e6fff3>Выберите мир или готовую точку для путешествия.<newline><#e8dfd2>Перед дальней дорогой сохраните точку в разделе «Мои дома».",
            "goal-build-body" to "<#e6fff3>Сначала защитите место для базы, затем выбирайте материалы и инструменты.<newline><#e8dfd2>В каталоге можно найти дополнительные предметы для строительства.",
            "goal-earn-limited-body" to "<#e8dfd2>На этом сервере книга заказов недоступна.<newline><#f4bd6a>Подработки у жителей <#e8dfd2>подскажут, где взять смену на спавне.",
            "goal-earn-body" to "<#f4d87a>«Что я могу продать?» <#e8dfd2>покажет заказы на вещи из инвентаря.<newline>Отнесите товары заказчику на спавне.<newline><#85dfc4>Работы <#e8dfd2>— выбор профессии. <#f4bd6a>Подработки <#e8dfd2>— смены у жителей.",
            "favorites-picker-body" to "<#e6fff3>Выберите раздел, затем нужное действие.<newline><#e8dfd2>В его карточке нажмите «Добавить в избранное».",
            "favorites-picker-title" to "<#f4bd6a>Добавить в избранное",
            "favorites-full" to "<#e6fff3>Все четыре места заняты.<newline><#e6fff3>Уберите ненужное действие в избранном, чтобы закрепить новое.",
            "action-unavailable" to "<#ff6b61>Действие сейчас недоступно. Откройте раздел заново.",
            "page-next-label" to "<#92bed8>Следующая страница ›",
            "page-previous-label" to "<#92bed8>‹ Предыдущая страница",
            "refresh-tooltip" to "<#e6fff3>Загрузить актуальный список, сохранив фильтр.",
            "refresh-label" to "<#d7b486>Обновить",
            "players-clear-label" to "<#d7b486>Сбросить поиск",
            "players-local-label" to "<#d7b486>Только мой сервер",
            "players-network-label" to "<#d7b486>Вся сеть",
            "players-all-servers" to "вся сеть",
            "root-title" to "<italic:false><#86dcf1>Главное меню",
            "root-body" to "<italic:false><#86dcf1>RusCrafting <#e8dfd2>— спокойное выживание, строительство и приключения в одной сети.<newline><#e8dfd2>Ниже — ваша короткая сводка; кнопки ведут к игровым разделам без запоминания команд.",
            "root-state-loading" to "<#e8dfd2>Обновляю состояние игрока…",
            "teams-label" to "<#f3a2c9>Кланы ›",
            "now-label" to "<italic:false><#86dcf1>Мой профиль ›",
            "now-tooltip" to "<#e6fff3>Ваше состояние и полезные следующие шаги.",
            "players-label" to "<italic:false><#f3a2c9>Игроки ›",
            "players-tooltip" to "<#e6fff3>Телепорт, сообщение, перевод, дуэль или приглашение.",
            "my-label" to "<#d7b486>Про меня",
            "my-tooltip" to "<#e6fff3>Ваш профиль, дома, поселения и прогресс.",
            "guide-label" to "<#f4bd6a>Первые шаги ›",
            "guide-tooltip" to "<#e6fff3>Первые шаги без лишних команд.",
            "commands-label" to "<italic:false><#f3a2c9>Поиск ›",
            "commands-tooltip" to "<#e6fff3>Найти действие обычной фразой.",
            "travel-label" to "<#91c4ff>Дома и телепорты ›",
            "travel-tooltip" to "<#e8dfd2>Свои и публичные дома, миры, варпы и возврат.",
            "privat-label" to "<italic:false><#a3de92>Приваты ›",
            "privat-tooltip" to "<#e6fff3>Создание, территория, участники и подробный гайд.",
            "main-menu-label" to "<#ffffff>Главное меню",
            "main-menu-tooltip" to "<#e6fff3>Открыть остальные игровые разделы сервера.",
            "back-label" to "<#ffffff>‹ Назад",
            "root-label" to "<#ffffff>‹ Назад",
            "not-available" to "—",
            "help-title" to "<italic:false><#86dcf1>Помощь",
            "help-body" to "<#e8dfd2>Впервые здесь? Откройте <#9bd48d>«Первые шаги»<#e8dfd2>.<newline><#e8dfd2>В <#f4bd6a>справочнике <#e8dfd2>выберите тему или найдите её через <#86dcf1>поиск<#e8dfd2>.",
            "help-guide-label" to "<#f4bd6a>Первые шаги ›",
            "help-goals-label" to "<#ffb277>Чем заняться ›",
            "help-recovery-label" to "<#ff8b82>Решить проблему ›",
            "help-commands-label" to "<#f3a2c9>Найти действие ›",
            "help-now-label" to "<#86dcf1>Моё состояние ›",
            "help-context-label" to "<#85dfc4>Что вокруг меня ›",
            "help-players-label" to "<#f3a2c9>Игроки онлайн ›",
            "help-requests-label" to "<#c4abff>Запросы ›",
            "help-menu-label" to "<#9bd48d>Главное меню ›",
            "now-title" to "<#86dcf1>Мой профиль",
            "world-alias-vanilla" to "Ванильный мир",
            "world-alias-biomes" to "Мир с новыми биомами",
            "world-alias-mining" to "Ресурсный мир",
            "world-alias-lobby" to "Лобби",
            "world-alias-adventure-guild" to "Гильдия приключений",
            "world-alias-nether" to "Нижний мир",
            "world-alias-end" to "Край",
            "world-alias-other" to "Другой мир",
            "world-alias-spawn" to "Спавн",
            "world-alias-dungeon" to "Мир данжа",
            "world-alias-parkour" to "Паркур",
            "now-identity" to "<#e6fff3><player>",
            "now-progress" to "<#e8dfd2>Ранг: <#c4abff><rank><newline><#e8dfd2>Баланс: <#f4bd6a><balance><white>💰</white><newline><#e8dfd2>Жетоны: <#f4bd6a><tokens><white></white><newline><newline><#e8dfd2>Дома: <#91c4ff><homes>/<max_homes> <#e8dfd2>· Приваты: <#a3de92><lands> (<claimed_chunks> чанков)",
            "now-location" to "<#e8dfd2>Мир: <#e6fff3><world><newline><#e8dfd2>Координаты: <#e6fff3><x>, <y>, <z><newline><#e8dfd2>Чат: <#e6fff3><chat>",
            "rec-home-label" to "<#91c4ff>Поставить первый дом ›",
            "rec-land-label" to "<#a3de92>Защитить территорию ›",
            "rec-rank-label" to "<#c4abff>Следующая цель ранга ›",
            "rec-events-label" to "<#ffb277>Текущие события ›",
            "favorites-short-label" to "<#c4abff>Избранное и недавнее ›",
            "favorites-tooltip" to "<#e6fff3>Закреплённые и последние действия.",
            "favorites-title" to "<#f4bd6a>Избранное и недавнее",
            "personalization-loading" to "<#e6fff3>Загружаю ваши действия…",
            "personalization-unavailable" to "<#e6fff3>Избранное сейчас недоступно, но остальные разделы работают.",
            "favorites-body" to "<#e6fff3>Избранное: <#e6fff3><favorites>/4<newline><#e8dfd2>★ — закреплено · ↻ — недавно использовано<newline>Выберите действие, чтобы открыть его или убрать из избранного.",
            "favorite-command-label" to "<#d7b486><label>",
            "recent-command-label" to "<#d7b486><label>",
            "favorite-find-label" to "<#d7b486>Выбрать из каталога",
            "action-title" to "<#f4bd6a><action>",
            "action-body" to "<italic:false><#e8dfd2><description>",
            "action-run-label" to "<#2bba43>Выполнить",
            "favorite-add-label" to "<#2bba43>Добавить в избранное",
            "favorite-remove-label" to "<#ffffff>Убрать из избранного",
            "goals-short-label" to "<#d7b486>Чем заняться",
            "goals-tooltip" to "<#e6fff3>Подобрать игровые действия под вашу цель.",
            "goals-title" to "<#f4bd6a>Чем заняться",
            "goals-body" to "<#e6fff3>Выберите, чего хочется сейчас.<newline><#e8dfd2>Покажу несколько подходящих возможностей без лишнего списка.",
            "goal-earn-label" to "<#d7b486>Заработать",
            "goal-build-label" to "<#d7b486>Строить",
            "goal-explore-label" to "<#d7b486>Исследовать",
            "goal-fight-label" to "<#d7b486>Сражаться",
            "goal-develop-label" to "<#d7b486>Развиваться",
            "goal-together-label" to "<#d7b486>Играть вместе",
            "goal-title" to "<#f4bd6a><goal>",
            "goal-body" to "<#e6fff3>Вот короткий набор подходящих действий.",
            "context-short-label" to "<#85dfc4>Что рядом со мной ›",
            "context-tooltip" to "<#e6fff3>Мир, приват, предмет в руке и полезные действия.",
            "context-title" to "<#f4bd6a>Что рядом со мной",
            "context-body" to "<#e6fff3>◆ <#e8dfd2>Мир  <#e6fff3><world><newline><#e6fff3>◆ <#e8dfd2>Сервер  <#e6fff3><server><newline><#e6fff3>◆ <#e8dfd2>Координаты  <#e6fff3><coordinates><newline><#e6fff3>◆ <#e8dfd2>Приват  <#e6fff3><land><newline><#e6fff3>◆ <#e8dfd2>В руке  <#e6fff3><item>",
            "context-item-label" to "<#d7b486>Предмет в руке",
            "item-tooltip" to "<#e6fff3>Рецепт, каталог, торговля и улучшения предмета.",
            "item-title" to "<#f4bd6a>Предмет в руке",
            "item-empty" to "<#e6fff3>Возьмите предмет в основную руку и откройте этот экран снова.",
            "item-body" to "<#e6fff3><item><newline><#e8dfd2>Количество: <#e6fff3><amount><newline><#e8dfd2>Тип: <#e6fff3><kind>",
            "item-recipe-label" to "<#d7b486>Показать рецепт",
            "item-kind-vanilla" to "обычный",
            "item-kind-custom" to "дополнительный",
            "world-kind-vanilla" to "обычный мир",
            "world-kind-mining" to "мир добычи",
            "world-kind-biomes" to "мир новых биомов",
            "context-outside-privat" to "вне привата",
            "context-empty-hand" to "пустая рука",
            "requests-short-label" to "<#f4d87a>Дела и запросы ›",
            "requests-tooltip" to "<#e6fff3>Входящие запросы, задания и награды.",
            "requests-title" to "<#f4bd6a>Дела и запросы",
            "requests-body" to "<#e6fff3>Здесь можно ответить на приглашение или запрос на телепортацию.",
            "requests-unavailable" to "<#e8dfd2>Не удалось проверить входящие запросы.<newline>Откройте этот раздел ещё раз.",
            "check-command-label" to "<#d7b486>Проверить: <label>",
            "check-quests-label" to "<#d7b486>Проверить задания",
            "check-vote-label" to "<#d7b486>Проверить голосование",
            "check-events-label" to "<#d7b486>Открыть события",
            "check-duels-label" to "<#d7b486>Открыть дуэли",
            "check-privat-label" to "<#d7b486>Проверить приваты",
            "request-tpa-accept-label" to "<#2bba43>Принять телепорт",
            "request-tpa-deny-label" to "<#ff6b61>Отклонить телепорт",
            "request-duel-accept-label" to "<#2bba43>Принять дуэль",
            "request-duel-deny-label" to "<#ff6b61>Отклонить дуэль",
            "search-loading" to "<italic:false><#e8dfd2>Ищем подходящие разделы и действия…",
            "problem-cannot-teleport-label" to "<#d7b486>Не телепортирует",
            "problem-cannot-claim-label" to "<#d7b486>Не получается заприватить",
            "problem-cannot-find-player-label" to "<#d7b486>Не вижу игрока",
            "problem-lost-item-label" to "<#d7b486>Не понимаю предмет",
            "problem-command-failed-label" to "<#d7b486>Команда не работает",
            "diagnostic-body" to "<#e6fff3>Что удалось проверить:<newline><#e8dfd2><facts><newline><newline><#e6fff3>Выберите ближайший безопасный путь.",
            "fact-homes-ready-yes" to "список домов доступен",
            "fact-homes-ready-no" to "список домов ещё не проверен",
            "fact-husk-ready-yes" to "система телепортации доступна",
            "fact-husk-ready-no" to "система телепортации недоступна",
            "fact-known-world-yes" to "тип текущего мира определён",
            "fact-known-world-no" to "это особый мир",
            "fact-lands-ready-yes" to "система приватов доступна",
            "fact-lands-ready-no" to "система приватов недоступна",
            "fact-outside-land-yes" to "вы сейчас вне чужого привата",
            "fact-outside-land-no" to "вы уже на территории привата",
            "fact-land-owner-yes" to "вы владелец текущего привата",
            "fact-land-owner-no" to "вы не владелец текущего привата",
            "fact-network-list-ready-yes" to "поиск проверяет всю сеть серверов",
            "fact-network-list-ready-no" to "список игроков сети недоступен",
            "fact-held-item-yes" to "предмет находится в основной руке",
            "fact-held-item-no" to "основная рука пустая",
            "fact-server-known-yes" to "текущий сервер определён",
            "fact-server-known-no" to "текущий сервер не определён",
            "my-title" to "<#f4bd6a>Про меня",
            "my-loading" to "<#e6fff3>Собираю ваш профиль…",
            "my-identity" to "<#e6fff3><player><newline><#e8dfd2>Ранг: <#86dcf1><rank>",
            "my-summary" to "<#e8dfd2>Баланс: <#f4bd6a><balance><white>💰</white><newline><#e8dfd2>Жетоны: <#f4bd6a><tokens><white></white><newline><#e8dfd2>Дома: <#9bd48d><homes>/<max_homes><newline><#e8dfd2>Поселения: <#9bd48d><lands> (<claimed_chunks> чанков)",
            "my-location" to "<#e8dfd2>Мир: <#d7b486><world><newline><#e8dfd2>Координаты: <#e6fff3><x>, <y>, <z>",
            "my-error" to "<#e6fff3>Часть профиля сейчас недоступна. Быстрые разделы всё равно работают.",
            "my-homes-label" to "<#91c4ff>Мои дома ›",
            "my-homes-tooltip" to "<#e8dfd2>Вернуться домой, сохранить точку или открыть её для гостей.",
            "my-lands-label" to "<#a3de92>Мои приваты ›",
            "my-lands-tooltip" to "<#e6fff3>Территория, участники и настройки.",
            "my-rank-label" to "<#c4abff>Мой ранг ›",
            "my-rank-tooltip" to "<#e6fff3>Текущий ранг и следующие цели.",
            "my-jobs-label" to "<#ffb277>Мои работы ›",
            "my-jobs-tooltip" to "<#e6fff3>Профессии, уровни и заработок.",
            "my-quests-label" to "<#f4d87a>Мои задания ›",
            "my-quests-tooltip" to "<#e6fff3>Активные задания и награды.",
            "my-skills-label" to "<#85dfc4>Мои навыки ›",
            "my-skills-tooltip" to "<#e6fff3>Проверить уровень навыка и изучить способность.",
            "guide-title" to "<#f4bd6a>Первые шаги",
            "guide-body" to "<italic:false><#86dcf1><bold>1. Подготовьтесь</bold><newline><#e8dfd2>Заберите стартовый набор и найдите место в выживании.<newline><newline><#9bd48d><bold>2. Сохраните место</bold><newline><#e8dfd2>Создайте дом для возвращения и приват для защиты чанков.<newline><newline><#c4abff><bold>3. Выберите занятие</bold><newline><#e8dfd2>Работы, строительство, данжи и торговля доступны в главном меню.",
            "kit-label" to "<#d7b486>Получить набор",
            "vanilla-label" to "<#d7b486>Выживание",
            "mining-label" to "<#d7b486>Мир добычи",
            "biomes-label" to "<#d7b486>Мир новых биомов",
            "jobs-label" to "<#d7b486>Выбрать работу",
            "rules-label" to "<italic:false><#ffffff>Правила сервера ›",
            "commands-title" to "<#f3a2c9>Команды и поиск",
            "commands-body" to """
                <color:#85dfc4>/меню</color> <color:#e8dfd2>— основное меню</color>
                <color:#85dfc4>/начало</color> <color:#e8dfd2>— первые шаги</color>
                <color:#85dfc4>/спавн</color> <color:#e8dfd2>— вернуться на спавн</color>
                <color:#85dfc4>/варпы</color> <color:#e8dfd2>— места сервера</color>
                <color:#85dfc4>/ртп</color> <color:#e8dfd2>— телепорт в случайное место</color>
                <color:#85dfc4>/дома</color> <color:#e8dfd2>— список ваших домов</color>
                <color:#85dfc4>/приват</color> <color:#e8dfd2>— защита территории</color>
                <color:#85dfc4>/игроки</color> <color:#e8dfd2>— кто сейчас в сети</color>
                <color:#85dfc4>/настройки</color> <color:#e8dfd2>— чат и интерфейс</color>
            """.trimIndent(),
            "search-input" to "<#e8dfd2>Введите вопрос, например <#ffffff>«Как защитить дом?»",
            "search-label" to "<italic:false><#9bd48d>Найти",
            "search-tooltip" to "<italic:false><#e8dfd2>Найти подходящие разделы и действия.",
            "search-title" to "<#f4bd6a>Результаты поиска",
            "search-body" to "<italic:false><#e8dfd2>Ваш запрос: <#ffffff><query><newline><#86dcf1>Подходящих действий: <#ffffff><count>",
            "search-empty" to "<italic:false><#e8dfd2>Подходящих действий не нашлось.<newline>Уточните задачу или откройте справочник.",
            "search-result-tooltip" to "<#fff0d8><description><newline><#8d7768>Открыть нужный раздел",
            "category-start-label" to "<#d7b486>Начало игры ›",
            "category-travel-label" to "<#d7b486>Телепортация ›",
            "category-protection-label" to "<#d7b486>Защита ›",
            "category-trade-label" to "<italic:false><#f4d87a>Торговля ›",
            "category-progress-label" to "<italic:false><#c4abff>Развитие ›",
            "category-social-label" to "<#d7b486>Общение и сервер ›",
            "category-activities-label" to "<italic:false><#ffb277>Активности ›",
            "category-technology-label" to "<italic:false><#85dfc4>Технологии ›",
            "category-settings-label" to "<#86dcf1>Настройки ›",
            "category-activities-tooltip" to "<#e6fff3>События, дуэли, данжи и фермы.",
            "category-technology-tooltip" to "<#e6fff3>Зачарования, инструменты строителя и маунты.",
            "category-settings-tooltip" to "<#e6fff3>Личные настройки игры и интерфейса.<newline><#e8dfd2>Чат, тропинки, полёт, порталы и управление.<newline>В названии кнопки — текущий режим,<newline>в подсказке — его назначение.",
            "category-trade-board-tooltip" to "<#e6fff3>Объявления игроков, договоры, магазины и аукцион.",
            "category-trade-board-body" to "<#f4d87a>Объявления <#e8dfd2>помогут найти товар или заказ.<newline><#86dcf1>Мои договоры <#e8dfd2>— сроки, приёмка и оплата.<newline>Перед оплатой проверьте <#9bd48d>итоговую сумму<#e8dfd2>.",
            "category-trade-tooltip" to "<#e6fff3>Заказы на ресурсы, магазины и аукцион.",
            "category-progress-tooltip" to "<#e6fff3>Ранг, работы, задания и навыки.",
            "category-social-tooltip" to "<#e6fff3>Голосование и выбор режима чата.",
            "category-start-title" to "<#f4bd6a>Начало игры",
            "category-travel-title" to "<#f4bd6a>Телепортация",
            "category-protection-title" to "<#f4bd6a>Защита",
            "category-trade-title" to "<#f4bd6a>Торговля",
            "category-progress-title" to "<#f4bd6a>Развитие",
            "category-social-title" to "<#f4bd6a>Общение и сервер",
            "category-activities-title" to "<#f4bd6a>Активности",
            "category-technology-title" to "<#f4bd6a>Технологии",
            "category-trade-body" to "<#9bd48d>Книга заказов <#e8dfd2>покажет, какие ресурсы нужны.<newline><#e8dfd2>Взяли предмет в руку? Нажмите <#85dfc4>«По предмету»<#e8dfd2>.<newline>Сверьте товар, количество и <#f4d87a>итоговую сумму<#e8dfd2>.",
            "category-progress-body" to "<#c4abff>Развивайте персонажа в удобном темпе.<newline><#e8dfd2>Ранг показывает общий путь, задания дают короткие цели, работы и навыки растут от привычных действий.",
            "category-activities-body" to "<#e8dfd2>На один раунд — <#ffb277>события <#e8dfd2>или <#ff8b82>дуэли<#e8dfd2>.<newline><#e8dfd2>Для похода с друзьями выберите <#c4abff>данжи<#e8dfd2>.",
            "category-technology-body" to "<#85dfc4>Технологии расширяют возможности базы и персонажа.<newline><#e8dfd2>Улучшайте снаряжение, стройте быстрее специальными инструментами и открывайте маунтов.",
            "command-events-label" to "<#ffb277>События ›",
            "command-duels-label" to "<#ff8b82>Дуэли ›",
            "command-giveaways-label" to "<#f4d87a>Розыгрыши ›",
            "command-dungeons-label" to "<#c4abff>Данжи ›",
            "command-farms-label" to "<#9bd48d>Рабочие смены ›",
            "command-parkour-label" to "<#85dfc4>Паркур ›",
            "command-shops-label" to "<#9bd48d>Магазины ›",
            "command-loot-label" to "<#f4d87a>Потерянный лут ›",
            "command-auction-label" to "<#c4abff>Аукцион ›",
            "command-enchants-label" to "<#c4abff>Зачарования ›",
            "command-enchanter-label" to "<color:#f4d87a>Случайная книга ›",
            "command-builder-label" to "<#9bd48d>Инструменты строителя ›",
            "command-mounts-label" to "<#86dcf1>Маунты ›",
            "category-settings-title" to "<italic:false><#f4bd6a>Настройки",
            "setting-chat-current" to "<italic:false><#e5ba73>Чат: <state> ›",
            "setting-particles-current" to "<#d7b486>Частицы: <state>",
            "setting-trails-current" to "<#d7b486>Тропинки: <state>",
            "chat-global-state" to "глобальный",
            "chat-local-state" to "локальный",
            "legacy-settings-scoreboard" to "<italic:false><#86dcf1>Боковая панель ›",
            "legacy-settings-scoreboard-tooltip" to "<#e8dfd2>Настройте секции панели справа на экране:<newline>ранг, баланс, место, квесты и онлайн.<newline>Каждую секцию можно скрыть отдельно.",
            "legacy-settings-tablist" to "<italic:false><#86dcf1>Список игроков ›",
            "legacy-settings-tablist-tooltip" to "<#e6fff3>Личное оформление списка игроков по клавише Tab.<newline><#e8dfd2>Настройте разделы информации и выбор навыков.<newline>Они сохраняются, даже когда оформление выключено.<newline><newline><#d7b486>Нажмите, чтобы включить или выключить оформление<newline>и открыть настройки разделов.",
            "legacy-settings-staff-hud" to "<#d7b486>Посохи ›",
            "legacy-settings-staff-hud-tooltip" to "<#e6fff3>Интерфейс способностей боевого посоха.<newline><#e8dfd2>Выберите голограмму, боссбар<newline>или выключите отображение.<newline>Для голограммы можно выбрать положение.<newline><newline><#d7b486>Настройки сохраняются для вашего игрока.",
            "legacy-settings-item-info" to "<italic:false><#86dcf1>О блоках ›",
            "legacy-settings-item-info-tooltip" to "<#e6fff3>Название блока или мебели ItemsAdder,<newline><#e8dfd2>на которые вы смотрите. Обычные блоки не показываются.<newline><newline><#d7b486>Выберите место отображения, показ ID<newline>и точное положение голограммы.",
            "legacy-settings-lands" to "<#d7b486>Границы земель ›",
            "legacy-settings-lands-tooltip" to "<#e6fff3>Подсветка границ территории Lands.<newline><#e8dfd2>Помогает понять, где заканчивается участок<newline>и какие блоки входят в поселение.<newline><newline><#d7b486>Нажмите, чтобы показать границы рядом<newline>или убрать их отображение.",
            "legacy-settings-portal-by-other" to "<#d7b486>Чужие порталы: <state>",
            "legacy-settings-portal-for-other" to "<#d7b486>Вход гостям: <state>",
            "legacy-settings-portal-tooltip" to "<#e8dfd2>Разрешить телепортацию через порталы игроков.",
            "legacy-settings-notifications" to "<italic:false><#e5ba73>Анонсы: <state>",
            "legacy-settings-notifications-tooltip" to "<#e6fff3>Объявления сервера в чате и сообщения<newline>с доски вверху экрана (боссбар).<newline><#e8dfd2>Отключаются вместе.",
            "legacy-settings-flight" to "<#d7b486>Полёт ›",
            "legacy-settings-flight-tooltip" to "<#e6fff3>Полёт с расходуемым запасом заряда.<newline><#e8dfd2>Заряд тратится при перемещении и зависании.<newline>Его можно пополнять за опыт или игровые деньги.<newline><newline><#d7b486>Нажмите, чтобы узнать правила расхода,<newline>выбрать автопополнение и управлять полётом.",
            "legacy-settings-shift-edit" to "<#d7b486>Таблички: <state>",
            "legacy-settings-shift-tooltip" to "<#e6fff3>Редактирование текста уже поставленных табличек.<newline><#e8dfd2>Нажмите ПКМ по доступной для правки табличке;<newline>при необходимости удерживайте Shift.<newline>Защита территории продолжает действовать.<newline><newline><#d7b486>Нажмите, чтобы переключить редактирование.",
            "legacy-settings-totem" to "<#d7b486>Шкала тотема: <state>",
            "legacy-settings-totem-tooltip" to "<#e6fff3>Полоса состояния автототема вверху экрана.<newline><#e8dfd2>Показывает его перезарядку, когда работает<newline>механика автоматического использования тотема.<newline>Настройка управляет отображением полосы.<newline><newline><#d7b486>Нажмите, чтобы показать или скрыть её.",
            "legacy-settings-stairs-sit" to "<#d7b486>На ступеньках: <state>",
            "legacy-settings-stairs-tooltip" to "<#e6fff3>Посадка на ступеньки по правой кнопке мыши.<newline><#e8dfd2>Включите, чтобы использовать их как сиденье.<newline>Отключите, если случайно садитесь при стройке.<newline><newline><#d7b486>Нажмите, чтобы включить или выключить.",
            "legacy-settings-tpa" to "<italic:false><#e5ba73>Запросы ТП: <state>",
            "legacy-settings-tpa-tooltip" to "<#e6fff3>Входящие запросы на телепортацию от игроков.<newline><#e8dfd2>Включено — вы можете получать запросы /tpa.<newline>Выключено — запросы будут игнорироваться.<newline>Разрешение запроса не означает его принятие.<newline><newline><#d7b486>Нажмите, чтобы переключить приём запросов.",
            "legacy-settings-portal-style" to "<#d7b486>Стиль портала ›",
            "legacy-settings-portal-style-tooltip" to "<#e8dfd2>Внешний вид создаваемого вами портала.<newline><#e8dfd2>Можно выбрать классическое, обычное, астральное<newline>или пустотное оформление. Текущий вид указан на кнопке.<newline><newline><#d7b486>Нажмите, чтобы открыть выбор оформления.",
            "legacy-settings-admin" to "<italic:false><#c4a7e7>Админ-меню ›",
            "legacy-settings-admin-tooltip" to "<#e6fff3>Личные служебные режимы администратора.<newline><#e8dfd2>Откроется отдельное меню со Spy, CSpy<newline>и другими доступными настройками.<newline><newline><#d7b486>Нажмите, чтобы открыть меню.",
            "legacy-state-on" to "<italic:false><#9bd48d>вкл.",
            "legacy-state-off" to "<italic:false><#ffffff>выкл.",
            "legacy-state-hologram" to "голограмма",
            "legacy-state-bossbar" to "сверху экрана",
            "legacy-state-exp" to "за опыт",
            "legacy-state-money" to "за деньги",
            "legacy-state-unknown" to "<italic:false><#e8dfd2>нет данных",
            "legacy-state-available" to "доступно",
            "legacy-state-locked" to "недоступно",
            "legacy-state-style" to "вид",
            "legacy-state-origin" to "Обычный Origin",
            "legacy-state-legacy" to "Классический ARC",
            "legacy-state-astral" to "Астральный",
            "legacy-state-void" to "Пустота",
            "legacy-options-body" to "<#e8dfd2>Выберите параметр. Текущий режим указан в заголовке.",
            "legacy-mode-label" to "<#d7b486>Вид <number>",
            "legacy-action-scoreboard-off" to "<#e8dfd2>Выключить панель",
            "legacy-action-tablist-off" to "<#e8dfd2>Выключить список",
            "legacy-action-item-info-hologram" to "<#d7b486>Голограмма",
            "legacy-action-item-info-bossbar" to "<#d7b486>Сверху экрана",
            "legacy-action-item-info-off" to "<#e8dfd2>Выключить",
            "legacy-action-lands-show" to "<#d7b486>Показать границы",
            "legacy-action-lands-hide" to "<#e8dfd2>Скрыть границы",
            "legacy-action-flight-exp" to "<#d7b486>За очки опыта",
            "legacy-action-flight-money" to "<#d7b486>За монеты",
            "legacy-action-flight-off" to "<#e8dfd2>Отключить",
            "legacy-action-flight-recharge" to "<italic:false><#d7b486>Пополнить заряд ›",
            "legacy-action-flight-toggle" to "<#d7b486>Переключить полёт",
            "legacy-settings-tablist-mode-1" to "<#d7b486>Дефолт",
            "legacy-settings-tablist-mode-2" to "<#d7b486>Мини",
            "legacy-settings-tablist-mode-3" to "<#d7b486>Импульс",
            "legacy-settings-tablist-mode-4" to "<#d7b486>Профиль",
            "legacy-settings-tablist-mode-5" to "<#d7b486>Кошелёк",
            "legacy-settings-tablist-mode-6" to "<#d7b486>Место",
            "legacy-settings-tablist-mode-7" to "<#d7b486>Координаты",
            "legacy-settings-tablist-mode-8" to "<#d7b486>Сервер",
            "legacy-settings-tablist-mode-9" to "<#d7b486>Закат",
            "legacy-settings-tablist-mode-10" to "<#d7b486>Прогресс",
            "legacy-settings-tablist-mode-11" to "<#d7b486>Профессии",
            "legacy-settings-tablist-mode-12" to "<#d7b486>Навыки",
            "legacy-settings-tablist-mode-13" to "<#d7b486>Сеть",
            "legacy-settings-tablist-mode-14" to "<#d7b486>Навигация",
            "legacy-settings-tablist-mode-15" to "<#d7b486>Сессия",
            "legacy-settings-tablist-mode-16" to "<#d7b486>Спектр",
            "legacy-settings-tablist-mode-17" to "<#d7b486>Сводка",
            "legacy-settings-tablist-mode-18" to "<#d7b486>Связь",
            "legacy-settings-tablist-mode-19" to "<#d7b486>Лайт",
            "legacy-settings-tablist-mode-20" to "<#d7b486>Админ",
            "settings-body" to "<#e8dfd2>Чат: <#e6fff3><chat><newline><#e8dfd2>Тропинки: <#e6fff3><trails><newline><newline><#e8dfd2>Текущий режим — в названии кнопки.<newline>Наведите на неё, чтобы узнать подробности.",
            "state-on" to "включено",
            "state-off" to "выключено",
            "state-unknown" to "выберите состояние",
            "players-title" to "<#f4bd6a>Игроки",
            "players-body" to "<#e6fff3>Игроки: <#e6fff3><total><newline><#e8dfd2>Где ищем: <#e6fff3><scope><newline><#e8dfd2>Страница <page>/<pages> · на экране <count>",
            "players-empty" to "<#e8dfd2>Игроков по этому фильтру нет.<newline>Измените ник или переключитесь на всю сеть.",
            "players-input" to "<#e6fff3>Ник игрока",
            "players-search-label" to "<#d7b486>Найти игрока",
            "players-search-tooltip" to "<#e8dfd2>Применить фильтр",
            "player-label" to "<#d7b486><player>",
            "player-tooltip" to "<#e8dfd2>Сервер: <#d7b486><server>",
            "player-server-unknown" to "неизвестен",
            "player-title" to "<#f4bd6a><player>",
            "player-body" to "<#e6fff3><player><newline><#e8dfd2>Сейчас на сервере <#e6fff3><server><#e8dfd2>.<newline><newline><#e6fff3>Выберите действие.",
            "player-tpa-label" to "<#d7b486>Телепортироваться к нему",
            "player-tpahere-label" to "<#d7b486>Позвать к себе",
            "player-message-label" to "<#d7b486>Написать сообщение",
            "player-pay-label" to "<#d7b486>Перевести деньги",
            "player-duel-label" to "<#d7b486>Вызвать на дуэль",
            "player-invite-label" to "<#d7b486>Пригласить в поселение",
            "message-title" to "<#f4bd6a>Сообщение · <player>",
            "message-body" to "<#e6fff3>Напишите короткое личное сообщение для <#e6fff3><player><#e6fff3>.",
            "message-input" to "<#e6fff3>Текст сообщения",
            "message-send-label" to "<#2bba43>Отправить",
            "invalid-message" to "<#ff6b61>Сообщение должно занимать от 1 до 128 символов и быть в одну строку.",
            "pay-title" to "<#f4bd6a>Перевод · <player>",
            "pay-body" to "<#e6fff3>Укажите сумму. Перед переводом будет подтверждение.",
            "pay-input" to "<#e6fff3>Сумма",
            "pay-continue-label" to "<#d7b486>Проверить перевод",
            "pay-confirm-title" to "<#f4bd6a>Подтверждение перевода",
            "pay-confirm-body" to "<#e6fff3>Перевести <#e6fff3><amount> <#e6fff3>игроку <#e6fff3><player><#e6fff3>?",
            "pay-confirm-label" to "<#2bba43>Подтвердить перевод",
            "invalid-amount" to "<#ff6b61>Введите положительную сумму, не больше двух знаков после запятой.",
            "recovery-label" to "<#d7b486>Что случилось?",
            "recovery-tooltip" to "<#e6fff3>Быстрые выходы, если вы застряли или потерялись.",
            "recovery-title" to "<#f4bd6a>Что случилось?",
            "recovery-body" to "<#e6fff3>Выберите самое похожее действие.<newline><#e8dfd2>Если не помогло — откройте поиск и опишите проблему своими словами.",
            "category-body" to "<italic:false><#e8dfd2>Наведите на действие, чтобы прочитать подробности.",
            "command-label" to "<#d7b486><label>",
            "command-vote-label" to "<#86dcf1>Голосование ›",
            "command-chat-global-label" to "<#d7b486>Глобальный чат",
            "command-chat-local-label" to "<#d7b486>Локальный чат",
            "command-lands-borders-label" to "<#d7b486>Границы привата",
            "command-trails-on-label" to "<#d7b486>Протаптывать тропинки",
            "command-trails-off-label" to "<#d7b486>Не протаптывать тропинки",
            "command-particles-label" to "<#d7b486>Частицы",
            "command-tpa-ignore-label" to "<#d7b486>Запросы телепорта",
            "command-tooltip" to "<italic:false><#e8dfd2><description>",
            "homes-title" to "<#f4bd6a>Мои дома",
            "homes-saved" to "<#e8dfd2>Сохранено",
            "homes-public" to "<#e8dfd2>Публичных",
            "homes-count" to "<#ffffff><used> <#92bed8>из <maximum>",
            "homes-none-here" to "<#e8dfd2>Домов пока нет. Сохраните первую точку в Выживании.",
            "homes-none" to "<#e8dfd2>Нет сохранённых домов.",
            "homes-no-match" to "<#e8dfd2>Совпадений нет.",
            "homes-retry" to "<#92bed8>Обновить",
            "homes-search" to "<#92bed8>Найти",
            "homes-reset" to "<#92bed8>Сбросить",
            "homes-next" to "<#92bed8>Дальше",
            "homes-previous" to "<#92bed8>Раньше",
            "homes-page" to "<#92bed8><page>/<pages>",
            "homes-query" to "<#e8dfd2>Название дома или ник",
            "homes-players" to "<#f4bd6a>Дома игроков ›",
            "homes-players-tooltip" to "<#e8dfd2>Управление домами всех игроков.<newline><#a5e3b4>Сначала онлайн<#e8dfd2>, затем по активности за 7 дней.",
            "homes-players-title" to "<#f4bd6a>Дома игроков",
            "homes-player-query" to "<#e8dfd2>Ник игрока   <#a5e3b4>● В сети   <#92bed8>Справа — число домов",
            "homes-players-loading" to "<#e8dfd2>Загружаю игроков…",
            "homes-players-error" to "<#ffad93>Не удалось загрузить список игроков.",
            "homes-all" to "<#92bed8>Все игроки",
            "homes-owners" to "<#92bed8>Только с домами",
            "homes-member" to "<#ffffff><name>  <#92bed8>· <count>",
            "homes-activity" to "<#e8dfd2>Учтено за 7 дней  <#ffffff><time>",
            "homes-activity-unknown" to "<#e8dfd2>Нет данных за 7 дней",
            "homes-online" to "<#a5e3b4>В сети",
            "homes-offline" to "<#aeb9c4>Не в сети",
            "homes-owner-title" to "<#f4bd6a>Дома · <owner>",
            "home-owner" to "Владелец",
            "home-rename" to "<#92bed8>Переименовать",
            "home-description" to "<#92bed8>Описание",
            "home-description-input" to "<#e8dfd2>Описание дома",
            "home-save" to "<#a5e3b4>Сохранить",
            "home-name-rules" to "<#e8dfd2>От 1 до 16 символов. Буквы, цифры, дефис или подчёркивание.",
            "home-description-rules" to "<#e8dfd2>До 256 символов. У публичного дома это увидят гости.",
            "home-invalid-description" to "<#ffad93>Введите описание в одну строку, до 256 символов.",
            "home-exists" to "<#ffad93>Такой дом уже есть. Выберите другое имя.",
            "home-stale" to "<#ffad93>Дом изменился или больше недоступен. Обновите список.",
            "home-moved" to "<#ffad93>Вы сменили место. Проверьте новую точку ещё раз.",
            "home-new-point" to "Куда",
            "home-old-point" to "Откуда",
            "home-share-title" to "<#f4bd6a>Открыть «<home>»?",
            "home-hide-title" to "<#f4bd6a>Закрыть «<home>»?",
            "home-checking" to "<#e8dfd2>Проверяю точку…",
            "homes-find-public" to "<#92bed8>Найти по названию или нику ›",
            "home-point" to "Точка",
            "home-locations" to "<#92bed8><world>  <#e8dfd2>·  <#ffffff><coordinates>",
            "homes-owner-tag" to "<#92bed8><owner>",
            "homes-query-title" to "<#f4bd6a>Поиск дома",
            "home-location-long" to "<#92bed8><world><newline><#ffffff><coordinates>",
            "home-name-rejected" to "<#ffad93>Это имя здесь недоступно. Попробуйте латинские буквы и цифры.",
            "homes-member-count" to "<#e8dfd2>Домов  <#92bed8><count>",
            "travel-title" to "<#f4bd6a>Дома и телепорты",
            "travel-loading" to "<#e8dfd2>Загружаю дома…",
            "travel-body" to "<#91c4ff>Дома <#e8dfd2>возвращают в ваши личные точки, <#86dcf1>варпы <#e8dfd2>ведут к местам игроков, а случайная телепортация помогает начать исследование выбранного мира.<newline><#e8dfd2>Телепортация может иметь короткую задержку — не двигайтесь до её завершения.",
            "travel-empty" to "<#e8dfd2>Сохраните эту точку, чтобы вернуться сюда.",
            "travel-error" to "<#ffad93>Не удалось загрузить дома.",
            "home-label" to "<#ffffff><home>",
            "home-tooltip" to "<#92bed8><world>  <#e8dfd2>·  <#ffffff><coordinates>",
            "create-home-label" to "<#a5e3b4>Создать дом здесь ›",
            "create-home-tooltip" to "<#e8dfd2>Сохранить текущую точку как личный дом.",
            "home-create-title" to "<#f4bd6a>Новый дом",
            "home-create-body" to "<#e8dfd2>Дом сохранится здесь. Сначала он будет личным.",
            "home-name-input" to "<#fff0d8>Название дома",
            "home-create-submit" to "<#a5e3b4>Создать дом",
            "home-title" to "<#f4bd6a><home>",
            "home-visibility-private" to "<#c4abff>Личный",
            "home-visibility-public" to "<#a5e3b4>Публичный",
            "home-visibility-private-body" to "<#e8dfd2>Игроки увидят дом и его координаты в общем списке и смогут сюда телепортироваться.",
            "home-visibility-public-body" to "<#e8dfd2>Дом исчезнет из общего списка. Гости больше не смогут телепортироваться через него.",
            "home-public-label" to "<#a5e3b4>Сделать публичным",
            "home-public-tooltip" to "<#e8dfd2>Показать дом в списке и разрешить визиты.",
            "home-private-label" to "<#c4abff>Сделать личным",
            "home-private-tooltip" to "<#e8dfd2>Убрать дом из списка и закрыть доступ для гостей.",
            "home-teleport-label" to "<#ffffff>Телепортироваться",
            "home-teleport-tooltip" to "<#e8dfd2>Переместиться к дому. Не двигайтесь до прибытия.",
            "home-relocate-label" to "<#f4d87a>Перенести сюда",
            "home-relocate-tooltip" to "<#e8dfd2>Заменить точку вашим текущим положением.",
            "home-delete-label" to "<#ff8b82>Удалить дом",
            "home-delete-tooltip" to "<#e8dfd2>Удалить сохранённую точку после подтверждения.",
            "home-relocate-title" to "<#f4bd6a>Перенести «<home>»?",
            "home-relocate-body" to "<#e8dfd2>Дом будет вести на новое место.",
            "home-relocate-confirm" to "<#f4d87a>Перенести сюда",
            "home-delete-title" to "<#ff8b82>Удалить «<home>»?",
            "home-delete-body" to "<#e8dfd2>Точка исчезнет навсегда. Постройки останутся.",
            "home-delete-confirm" to "<#ff6b61>Удалить навсегда",
            "warps-label" to "<#86dcf1>Варпы игроков ›",
            "spawn-label" to "<#f4d87a>На спавн",
            "rtp-label" to "<#92bed8>Выбрать мир ›",
            "rtp-tooltip" to "<#e8dfd2>Выберите мир для дома или добычи ресурсов.",
            "back-command-label" to "<#c4abff>На прежнее место",
            "stuck-label" to "<#d7b486>Выбраться на спавн",
            "public-homes-label" to "<#a5e3b4>Публичные дома ›",
            "public-homes-tooltip" to "<#e8dfd2>Найти дом по названию или нику и побывать в гостях.",
            "public-homes-title" to "<#a5e3b4>Публичные дома",
            "public-homes-loading" to "<#e8dfd2>Ищу открытые дома…",
            "public-homes-empty" to "<#e8dfd2>Пока никто не открыл дом для гостей.",
            "public-homes-error" to "<#ffad93>Не удалось загрузить публичные дома.",
            "public-home-label" to "<#ffffff><home>  <#8aa29e>·  <#92bed8><owner>",
            "public-home-title" to "<#a5e3b4><home>",
            "public-home-description" to "<#e8dfd2><description>",
            "public-home-teleport-label" to "<#ffffff>Телепортироваться",
            "public-home-teleport-tooltip" to "<#e8dfd2>Посетить этот дом. Не двигайтесь до прибытия.",
            "rtp-title" to "<#ffeda8>Куда пойдём?",
            "rtp-vanilla-summary" to "<#b4ecaa>Стройте дом и ферму<newline><#f4ecdf>Защитите участок",
            "rtp-mining-summary" to "<#ffdc87>Собирайте ресурсы<newline><#f4ecdf>Постройки временные",
            "rtp-body" to "<#e8dfd2>Выберите мир, затем решите, куда отправиться.<newline><#9bd48d>Выживание <#e8dfd2>подходит для дома. В <#f4d87a>мире добычи <#e8dfd2>можно пополнить запасы, а в <#86dcf1>новых биомах <#e8dfd2>найти необычные ландшафты.",
            "rtp-vanilla-label" to "<#9bd48d>Выживание",
            "rtp-vanilla-tooltip" to "<#e8dfd2>Постройте дом и защитите участок.",
            "rtp-mining-label" to "<#f4d87a>Мир добычи",
            "rtp-mining-tooltip" to "<#e8dfd2>Здесь можно добывать руду и древесину.<newline><#ffdc87>При обновлении мира постройки исчезнут.",
            "rtp-biomes-label" to "<#86dcf1>Мир новых биомов",
            "rtp-biomes-tooltip" to "<#e8dfd2>Постоянный мир с необычными ландшафтами.",
            "rtp-mode-body" to "<#e8dfd2>Можно вернуться туда, где вы остановились,<newline>или найти новое <#b4ecaa>безопасное место<#e8dfd2>.",
            "rtp-current-body" to "<#e8dfd2>Вы уже в этом мире.<newline>Найдём новое <#b4ecaa>безопасное место<#e8dfd2>.",
            "rtp-return-label" to "<#b4ecaa>На прежнее место",
            "rtp-new-label" to "<white>В случайное место",
            "rtp-vanilla-start-body" to "<#e8dfd2>Найдём <#b4ecaa>безопасное место<#e8dfd2> для вашего дома.<newline>Точку выберем случайно.",
            "rtp-mining-start-body" to "<#e8dfd2>Вы появитесь в случайном безопасном месте.<newline><#ffdc87>Этот мир периодически обновляется.",
            "rtp-biomes-start-body" to "<#e8dfd2>Вы появитесь в случайном безопасном месте.",
            "rtp-loading-body" to "<#e8dfd2>Проверяем, где вы остановились…",
            "rtp-vanilla-start-label" to "<#b4ecaa>Начать выживание",
            "rtp-mining-start-label" to "<#ffdc87>В мир добычи",
            "rtp-biomes-start-label" to "<white>Исследовать биомы",
            "rtp-guide-body" to "При первом переходе вы попадёте в случайное безопасное место. Если сохранилась прежняя точка, можно вернуться к ней или выбрать новое место.",
            "builder-projects-label" to "<#c4a7e7>Моя стройка ›",
            "builder-projects-tooltip" to "<#e8dfd2>Открыть список строек и проверить материалы.",
            "builder-title" to "<#9bd48d>Инструменты строителя",
            "builder-body" to "<#9bd48d>Селектор <#e8dfd2>отмечает две точки будущей области: сначала левый угол, затем противоположный.<newline><#e8dfd2>После выбора используйте команды ArcBuilder для заполнения, замены, копирования или разборки. Всегда проверяйте размер выделения перед крупной операцией.<newline><#86dcf1>Кнопка ниже <#e8dfd2>выдаст новый селектор, если старый потерян.",
            "builder-wand-label" to "<#9bd48d>Получить селектор",
            "builder-wand-tooltip" to "<#e8dfd2>Выдать инструмент выбора области командой /builder wand.",
            "builder-help-label" to "<#86dcf1>Справка ArcBuilder",
            "builder-help-tooltip" to "<#e8dfd2>Показать доступные команды ArcBuilder в чате.",
            "invalid-home" to "<#ff6b61>Проверьте имя дома.<newline><#e8dfd2>Введите от 1 до 16 символов без пробелов. Подойдут русские и латинские буквы, цифры, дефис и подчёркивание.",
            "action-failed" to "<#c42323>Команда не выполнилась. Попробуйте ещё раз или сообщите администрации.",
        )

        internal val COMMANDS = linkedMapOf(
            "board" to HelpCenterCommandText("Объявления игроков", "Найти предложения и услуги на доске", "объявления игроков доска услуги arc board"),
            "blokbank" to HelpCenterCommandText("БлокБанк", "Вклады, крипта и кредиты на Спавне", "банк банкир блокбанк касса вклад вклады проценты выписка снять открыть отрасли инвестиции крипта криптовалюта кредит долг звонок проверка аукцион 115 bank"),
            "board-deals" to HelpCenterCommandText("Мои договоры", "Договориться о работе, проверить результат или забрать монеты", "мои договоры игроки работа оплата спор arc board deals"),
            "board-mine" to HelpCenterCommandText("Мои объявления", "Открыть свои объявления на доске", "мои объявления arc board mine"),
            "board-new" to HelpCenterCommandText("Создать объявление", "Выбрать шаблон и проверить цену перед публикацией", "создать объявление опубликовать arc board new"),
            "contracts-inventory" to HelpCenterCommandText("Что я могу продать?", "Узнать, кто на спавне купит вещи из вашего инвентаря", "продать вещи из инвентаря что можно сдать ресурсы покупатель заказчик закупки где продать inventory"),
            "resource-contracts" to HelpCenterCommandText("Книга заказов", "Посмотреть, какие ресурсы нужны жителям и куда их принести", "ресурсные контракты закупки заказы сдать ресурсы заработать заработок деньги продать быстрая продажа sell автопродажа autosell"),
            "contracts-hand" to HelpCenterCommandText("Заказы по предмету", "Проверить заказы на предмет в основной руке", "предмет в руке заказы по предмету сдать продать ресурс рука hand"),
            "parkour" to HelpCenterCommandText("Паркур", "Выбрать трассу и начать прохождение", "прыжки трассы карты parkour pa pkr"),
            "teams" to HelpCenterCommandText("Кланы", "Создать клан, пригласить друзей и открыть управление", "команда клан гильдия друзья party teams team clans arcjustteams играть вместе вступить участники"),
            "menu" to HelpCenterCommandText("Главное меню", "Все игровые разделы", "разделы сервер mm"),
            "kit" to HelpCenterCommandText("Набор новичка", "Получить стартовые предметы", "старт начало вещи новичок инструменты снаряжение набор"),
            "rules" to HelpCenterCommandText("Правила", "Правила игрового сервера", "правила поведение запрещено разрешено можно нельзя pvp"),
            "places" to HelpCenterCommandText("Варпы сервера", "Ферма, данжи, музей, Энд и другие места", "варпы warps warby телепорт локации спавн ферма данжи кузница ресторан конюшня музей аукцион гильдия работы казино мастерская мебели энд край warp end"),
            "warps" to HelpCenterCommandText("Варпы игроков", "Публичные точки игроков", "телепорт точки"),
            "spawn" to HelpCenterCommandText("Спавн", "Вернуться на спавн", "телепорт начало"),
            "rtp" to HelpCenterCommandText("Случайное место", "Телепорт в случайную безопасную точку", "рандом ресурсы"),
            "back" to HelpCenterCommandText("Вернуться назад", "Вернуться к прошлой позиции", "телепорт смерть умер"),
            "stuck" to HelpCenterCommandText("Выбраться на спавн", "Аварийный возврат со сложного места", "застрял помощь"),
            "vanilla" to HelpCenterCommandText("Выживание", "Перейти в обычный мир выживания", "ванильный стандартный мир ресурсы база"),
            "mining" to HelpCenterCommandText("Мир добычи", "Перейти в обновляемый ресурсный мир", "шахта ресурсы"),
            "minelift" to HelpCenterCommandText("Шахтный лифт", "Вызвать кабину и выбрать этаж у шахтного лифта на спавне", "шахта лифт этажи подъемник подъёмник minelift"),
            "biomes" to HelpCenterCommandText("Мир новых биомов", "Перейти в мир выживания с новыми биомами", "новые биомы необычный мир база"),
            "privat" to HelpCenterCommandText("Приват", "Создание и защита территории", "земля поселение lands приват защита защитить дом участок чужие ломают ломали постройку гриферы"),
            "events" to HelpCenterCommandText("События", "Активные серверные события", "ивенты события награды"),
            "duels" to HelpCenterCommandText("Дуэли", "Сразиться с другим игроком", "пвп бой поединок"),
            "giveaways" to HelpCenterCommandText("Розыгрыши", "Активные розыгрыши сервера", "giveaway конкурс приз"),
            "dungeons" to HelpCenterCommandText("Данжи", "Порталы, подробный гайд и журнал EliteMobs", "данж подземелье боссы элитные мобы"),
            "farms" to HelpCenterCommandText("Ферма, шахта и лесопилка", "Выбрать площадку и проверить печати общего наряда", "ферма фермы урожай шахта руда добыча лесопилка кедровый двор бревно доски общий наряд печати общие заказы"),
            "civs" to HelpCenterCommandText("Города с жителями", "Основать город, строить здания и назначать жителей", "город жители поселение строительство рабочие civs city"),
            "shops" to HelpCenterCommandText("Магазины", "Поиск магазина по названию или нику владельца", "рынок купить продать"),
            "loot" to HelpCenterCommandText("Потерянная добыча", "Забрать сохранённые вещи и продать ненужное", "добыча лут потерял сундук продать"),
            "auction" to HelpCenterCommandText("Аукцион", "Торговля предметами между игроками", "ah рынок купить продать"),
            "rank" to HelpCenterCommandText("Ранги", "Текущий ранг и следующие цели", "уровень развитие"),
            "rankup" to HelpCenterCommandText("Повысить ранг", "Проверить требования повышения", "уровень развитие"),
            "jobs" to HelpCenterCommandText("Работы", "Профессии, прогресс и заработок за игровые действия", "деньги заработок заработать работа работы профессия профессии jobs arcjobs ecojobs"),
            "quests" to HelpCenterCommandText("Журнал квестов", "Ваши задания, прогресс и награды", "квест квесты журнал развитие ежедневные недельные задания дейлики цели контракты"),
            "skills" to HelpCenterCommandText("Навыки", "Уровни навыков и изучение способностей", "skills stats adapt способности знания сила развитие"),
            "items" to HelpCenterCommandText("Новые предметы", "Каталог дополнительных предметов", "itemsadder предметы рецепты"),
            "enchants" to HelpCenterCommandText("Зачарования", "Зачарования по снаряжению, особые предметы и способы получения", "энчанты чары магия улучшить броню меч инструмент"),
            "enchanter" to HelpCenterCommandText("Случайная книга", "Выбрать редкость и купить закрытую книгу на спавне", "зачарователь купить чары энчанты случайная книга"),
            "builder" to HelpCenterCommandText("Инструменты строителя", "Справка по инструментам и строительным книгам", "стройка билдер блоки"),
            "mounts" to HelpCenterCommandText("Маунты", "Коллекция ездовых существ", "маунты транспорт питомцы"),
            "backpack" to HelpCenterCommandText("Рюкзак", "Надеть, открыть или снять рюкзак", "рюкзак рюкзаки сумка снаряжение надеть вещи backpack"),
            "lands-borders" to HelpCenterCommandText("Границы поселения", "Показать границы участка", "чанки границы приват"),
            "trails-on" to HelpCenterCommandText("Протаптывать тропинки", "Создавать тропинки частой ходьбой по земле", "trails тропа тропинки дорожки земля ходьба"),
            "trails-off" to HelpCenterCommandText("Не протаптывать тропинки", "Отключить создание тропинок от своих шагов", "trails тропа тропинки дорожки земля ходьба"),
            "particles" to HelpCenterCommandText("Частицы", "Выбрать эффект или скрыть частицы в гардеробе", "эффекты партиклы"),
            "tpa-ignore" to HelpCenterCommandText("Запросы телепорта", "Включить или выключить входящие запросы", "tpa запросы игнор"),
            "vote" to HelpCenterCommandText(
                "Голосование",
                "Открыть ссылки для голосования за сервер",
                "vote votes голос голосование рейтинг награда мониторинг",
            ),
            "chat-global" to HelpCenterCommandText(
                "Глобальный чат",
                "Переключить режим на глобальный чат",
                "чат глобальный общий g всем писать",
            ),
            "chat-local" to HelpCenterCommandText(
                "Локальный чат",
                "Переключить режим на локальный чат рядом",
                "чат локальный рядом l местный писать",
            ),
        )

        internal val INTENTS = linkedMapOf(
            "context" to HelpCenterIntentText("Что рядом со мной", "Мир, координаты и текущий приват.", "рядом местоположение координаты текущий мир"),
            "requests" to HelpCenterIntentText("Входящие запросы", "Ответы на запросы и проверка наград.", "входящие запросы принять отклонить награды приглашения"),
            "pylon" to HelpCenterIntentText("Завод", "Как собрать лупу, получить очки и найти рецепт.", "пилон пейлон pylon rebar лупа loupe исследования технологии очки исследования исследовать предмет"),
            "highlights" to HelpCenterIntentText("Особенности сервера", "Путевые якоря, рюкзаки, шкафы, зачарования, маунты, рабочие смены, мебель, огород, рыбалка и завод.", "особенности сервера фишки сервера уникальные механики"),
            "held-item" to HelpCenterIntentText("Предмет в руке", "Рецепт, каталог и торговля.", "предмет в руке рецепт что это назначение"),
            "goals" to HelpCenterIntentText("Чем заняться", "Подбор занятий по вашей цели.", "чем заняться скучно заработать строить исследовать играть вместе"),
            "favorites" to HelpCenterIntentText("Избранное", "Закреплённые и последние действия.", "избранное недавнее закрепить быстрый доступ любимое"),
            "hotkeys" to HelpCenterIntentText("Горячие клавиши", "Назначить или отключить сочетания во время игры", "горячие клавиши сочетания управление клавиатура shift f колесо hotkeys"),
            "my" to HelpCenterIntentText(
                "Про меня",
                "Открыть личный профиль, дома, земли и прогресс",
                "мой профиль баланс деньги координаты где я мои данные",
            ),
            "player-find" to HelpCenterIntentText(
                "Найти игрока",
                "Открыть действия с игроками онлайн на всей сети",
                "игрок друг написать другу личка лс msg телепорт сообщение перевод дуэль пригласить",
            ),
            "recovery" to HelpCenterIntentText(
                "Что случилось?",
                "Быстрые действия, если вы застряли или потерялись",
                "застрял потерялся умер не работает проблема помощь",
            ),
            "home-create" to HelpCenterIntentText("Создать дом", "Сохранить текущую точку как новый дом", "поставить дом создать хом sethome сохранить точку запомнить место возвращаться домой"),
            "home-move" to HelpCenterIntentText(
                "Перенести дом",
                "Выбрать дом и заменить его сохранённую точку",
                "передвинуть переместить перенести точку дома edithome",
            ),
            "home-delete" to HelpCenterIntentText(
                "Удалить дом",
                "Выбрать сохранённый дом для удаления",
                "удалить стереть снести дом хом delhome",
            ),
            "land-create" to HelpCenterIntentText(
                "Создать поселение",
                "Открыть приват и создать новое поселение",
                "создать основать сделать поселение землю приват",
            ),
            "land-delete" to HelpCenterIntentText(
                "Удалить поселение",
                "Открыть приват и выбрать поселение для удаления",
                "как удалить распустить закрыть снести поселение землю приват lands",
            ),
            "land-invite" to HelpCenterIntentText("Добавить игрока в поселение", "Выбрать поселение и пригласить участника", "пригласить добавить друга игрока доверить разрешить строить доступ приват поселение"),
            "land-remove" to HelpCenterIntentText(
                "Исключить игрока из поселения",
                "Выбрать поселение и убрать участника",
                "удалить выгнать исключить убрать игрока участника untrust",
            ),
            "land-main-block" to HelpCenterIntentText(
                "Перенести блок поселения",
                "Открыть управление главным блоком поселения",
                "перенести передвинуть переместить блок колокол костер mainblock",
            ),
            "land-claim" to HelpCenterIntentText(
                "Расширить территорию",
                "Открыть приват и управление участками",
                "заприватить занять добавить чанк участок территорию claim",
            ),
        )
    }
}

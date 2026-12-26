package ru.arc.helpcenter

/** Authored player documentation. Actions only reference typed, separately authorized routes. */
data class HelpCenterGuideText(
    val title: String,
    val description: String,
    val body: String,
    val keywords: String,
)

internal sealed interface HelpCenterGuideAction {
    data class Command(val id: String) : HelpCenterGuideAction
    data class Page(val page: HelpCenterPage, val labelKey: String) : HelpCenterGuideAction
    data class Topic(val id: String) : HelpCenterGuideAction
    data object GardenBook : HelpCenterGuideAction
    data object FishingAtlas : HelpCenterGuideAction
    data object FarmingShop : HelpCenterGuideAction
    data object MateoOrders : HelpCenterGuideAction
    data object FurnitureRecipes : HelpCenterGuideAction
    data object IslandsMenu : HelpCenterGuideAction
    data object IgnoreSettings : HelpCenterGuideAction
}

internal data class HelpCenterGuideTopic(
    val id: String,
    val category: HelpCenterCategory,
    val defaults: HelpCenterGuideText,
    val actions: List<HelpCenterGuideAction>,
    val coveredCommands: Set<String> = emptySet(),
)

internal object HelpCenterGuideCatalog {
    val topics: List<HelpCenterGuideTopic> = listOf(
        HelpCenterGuideTopic(
            "first-steps", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Первые шаги",
                "Набор новичка, своё место и первое занятие.",
                "Получите стартовый набор и выберите мир для выживания. Мир добычи предназначен для ресурсов; постоянную базу стройте в мире выживания.\n\nСохраните дом для возвращения и создайте приват для защиты постройки. Затем выберите профессию, задание или другое занятие в меню.",
                "новичок начало старт как начать обучение набор вещи kit menu",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.GUIDE, "guide-label"), HelpCenterGuideAction.Page(HelpCenterPage.TRAVEL, "travel-label"), HelpCenterGuideAction.Page(HelpCenterPage.PRIVAT, "privat-label")),
            setOf("menu", "kit"),
        ),
        HelpCenterGuideTopic(
            "rules", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Правила и честная игра",
                "Общение, честная игра и правила PvP.",
                "Прочитайте правила перед игрой и общением. Запреты на бой в привате и внутри клана действуют вместе с общими правилами сервера.\n\nЕсли возникла спорная ситуация, сохраните обстоятельства и обратитесь к администрации. Кнопка ниже открывает действующие правила.",
                "правила можно нельзя запрещено грифер жалоба чит pvp",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.RULES, "rules-label")),
            setOf("rules"),
        ),
        HelpCenterGuideTopic(
            "profile", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Профиль и баланс",
                "Монеты, жетоны, ранг, дома и текущий мир.",
                "В профиле собраны ваш ранг, отдельные балансы монет и жетонов, дома, приваты и координаты. Это удобная проверка перед покупкой, путешествием или расширением территории.\n\nДом сохраняет точку телепортации, а приват защищает территорию: одно не заменяет другое.",
                "мой профиль про меня баланс деньги жетоны координаты где я",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.MY, "now-label"), HelpCenterGuideAction.Topic("money")),
        ),
        HelpCenterGuideTopic(
            "backpack", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Рюкзак",
                "В рюкзаке 9 ячеек. С улучшениями их станет 18 или 27.",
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
                "рюкзак рюкзаки сумка рецепт крафт скрафтить сделать надеть снять открыть поставить забрать вещи вместимость улучшить облик скин рюкзака кейсы горячие клавиши arc backpack",
            ),
            listOf(HelpCenterGuideAction.Command("backpack")),
            setOf("backpack"),
        ),
        HelpCenterGuideTopic(
            "recovery", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Если что-то не работает",
                "Проверить телепортацию, приват, игрока или пропавшие вещи.",
                "Откройте «Что случилось?» и выберите проблему. Подсказки учитывают доступные действия, текущий мир и ограничения.\n\nЕсли вы застряли, используйте возврат на спавн. После смерти сначала проверьте могилы; потерянная добыча из данжей хранится отдельно.",
                "помощь проблема застрял потерялся не работает ошибка умер смерть вещи",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.RECOVERY, "recovery-label"), HelpCenterGuideAction.Topic("graves"), HelpCenterGuideAction.Topic("lost-loot")),
            setOf("stuck", "back"),
        ),
        HelpCenterGuideTopic(
            "graves", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Могилы и вещи после смерти",
                "Найти свою могилу и забрать сохранённые вещи.",
                "После смерти проверьте свои могилы. Когда есть активная могила, главное меню показывает отдельную кнопку для неё. Откройте список и проверьте место и доступные действия.\n\nВозврат на прежнее место и могила — разные возможности. Не рассчитывайте на восстановление предметов, которых нет в могиле или другом хранилище.",
                "могила могилы смерть умер вещи инвентарь graves вернуть после смерти",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.ROOT, "main-menu-label"), HelpCenterGuideAction.Page(HelpCenterPage.RECOVERY, "recovery-label")),
        ),
        HelpCenterGuideTopic(
            "lost-loot", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Потерянная добыча",
                "Забрать сохранённую добычу из данжей.",
                "Этот раздел хранит подходящую добычу элитных мобов, которую сервер успел сохранить за вами. Откройте хранилище, заберите нужное и проверьте доступную продажу ненужного.\n\nЭто не общий архив инвентаря: обычные выброшенные вещи и содержимое могил ищутся другими способами. Добыча и расчёты в данжах используют свою валюту — кристаллы.",
                "потерянная добыча лут loot elitemobs вещи пропали кристаллы",
            ),
            listOf(HelpCenterGuideAction.Command("loot"), HelpCenterGuideAction.Topic("graves")),
            setOf("loot"),
        ),
        HelpCenterGuideTopic(
            "worlds", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Миры и случайная телепортация",
                "Выбрать мир для базы, ресурсов или исследования.",
                "Откройте «Телепортация» и нажмите «Выбрать мир». Для дома подойдут обычный мир и мир новых биомов. Мир добычи обновляется.\n\n«Вернуться» ведёт на последнее место в выбранном мире, «Найти новое место» ищет случайную безопасную точку. При первом визите обе кнопки ищут новое место.",
                "миры обычный ванильный новые биомы добыча шахта ресурсы ртп rtp random случайное место",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.RTP, "rtp-label"), HelpCenterGuideAction.Page(HelpCenterPage.TRAVEL, "travel-label")),
            setOf("rtp", "spawn"),
        ),
        HelpCenterGuideTopic(
            "homes", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Дома",
                "Сохранить точку, вернуться домой или перенести дом.",
                "Встаньте на месте базы и создайте дом в разделе «Телепортация». В имени от 1 до 16 символов. Подойдут русские и латинские буквы, цифры, дефис и подчёркивание.\n\nВ карточке дома можно вернуться к нему, перенести точку или удалить её. Чтобы перенести дом в приват, встаньте на участке и нажмите «Перенести сюда».",
                "дом дома хом home sethome delhome edithome сохранить точку перенести удалить вернуться",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.TRAVEL, "travel-label"), HelpCenterGuideAction.Topic("lands")),
        ),
        HelpCenterGuideTopic(
            "public-homes", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Публичные дома",
                "Открыть свою точку для гостей и находить чужие дома.",
                "Выберите свой дом в меню телепортации и сделайте его публичным. После этого другие игроки смогут найти точку в списке публичных домов и телепортироваться к ней.\n\nЧтобы закрыть посещение через этот список, снова сделайте дом личным. Публичный дом сам по себе не даёт гостям права строить в привате.",
                "публичный дом личный открытый гости посетить public privacy",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.TRAVEL, "travel-label"), HelpCenterGuideAction.Topic("land-members")),
        ),
        HelpCenterGuideTopic(
            "player-warps", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Варпы игроков",
                "Найти магазин, постройку или открытую точку игрока.",
                "Откройте варпы и выберите интересующее место. Перед переходом проверьте владельца, мир, описание и указанную стоимость телепортации.\n\nВарп отличается от личного дома: это публичная точка для посетителей. Правила и цены владельца смотрите в карточке самой точки.",
                "варпы варп warp warps pw точки посетить магазин телепорт",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.WARPS, "warps-label")),
            setOf("warps"),
        ),
        HelpCenterGuideTopic(
            "player-teleport", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Телепортация к игроку",
                "Отправить запрос другу и ответить на входящий запрос.",
                "Найдите игрока в сетевом списке и откройте его карточку. Выберите телепортацию и дождитесь согласия получателя.\n\nВходящие запросы доступны отдельно. Если запросы отключены в личных настройках, проверьте переключатель; ограничения мира или привата тоже могут влиять на переход.",
                "телепорт к другу tpa tpahere принять отклонить запрос игрок",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"), HelpCenterGuideAction.Page(HelpCenterPage.REQUESTS, "requests-short-label"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "anchors", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Путевые якоря",
                "Перемещайтесь между двумя точками в одном мире.",
                """
                <color:#f4bd6a>Где взять</color>
                На спавне из кейсов «Ежедневный тайник», «Недельная реликвия» и «Кейс Мастера» может выпасть талисман. Возьмите его в руку и нажмите <color:#85dfc4>ПКМ</color>, чтобы получить два якоря.

                <color:#f4bd6a>Как перейти</color>
                Поставьте якоря в одном мире на расстоянии до 1024 блоков друг от друга. Встаньте на первый и наведите прицел на второй. Когда он подсветится, нажмите <color:#85dfc4>Shift</color>.
                <color:#85dfc4>ПКМ по якорю</color> открывает настройки сети и доступа.

                <color:#f4bd6a>Лифт</color>
                Поставьте якоря друг над другом и отведите прицел в сторону. <color:#85dfc4>Прыгните</color>, чтобы подняться, или нажмите <color:#85dfc4>Shift</color>, чтобы спуститься.
                """.trimIndent(),
                "путевой путевые якорь якоря маяк маяки перемещения путевые камни путевой камень телепорт переход лифт сеть доступ талисман anchors waystones",
            ),
            listOf(HelpCenterGuideAction.Command("spawn")),
        ),
        HelpCenterGuideTopic(
            "origin-portals", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Порталы на спавне",
                "Переходить между игровыми направлениями через порталы.",
                "Вернитесь на спавн, выберите портал по вывеске и войдите в него. На поля ведёт портал «Ферма».",
                "портал порталы спавн сервер сеть переход ферма",
            ),
            listOf(HelpCenterGuideAction.Command("spawn")),
        ),
        HelpCenterGuideTopic(
            "lands", HelpCenterCategory.PROTECTION,
            HelpCenterGuideText(
                "Приваты и защита построек",
                "Создать поселение и защитить свою территорию.",
                "Выберите постоянное место и откройте «Приваты». Создайте поселение, затем добавьте нужные чанки. До подтверждения проверьте стоимость и доступные лимиты.\n\nУправление участниками, ролями и территорией находится в том же разделе. Сохранённый дом не является приватом.",
                "приват приваты земля lands поселение защита дом гриферы создать claim",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PRIVAT, "privat-label")),
            setOf("privat"),
        ),
        HelpCenterGuideTopic(
            "land-members", HelpCenterCategory.PROTECTION,
            HelpCenterGuideText(
                "Участники и права привата",
                "Пригласить друга и определить, что ему разрешено.",
                "Откройте нужное поселение и его участников. Пригласите игрока, затем назначьте подходящую роль и проверьте права этой роли.\n\nЕсли доступ больше не нужен, исключите участника. Членство в клане и право строить в конкретном привате — разные настройки.",
                "добавить пригласить друга участник доступ доверить trust untrust исключить права роли",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PRIVAT, "privat-label"), HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label")),
        ),
        HelpCenterGuideTopic(
            "land-growth", HelpCenterCategory.PROTECTION,
            HelpCenterGuideText(
                "Территория и границы",
                "Расширить приват, увидеть чанки и управлять его областями.",
                "В управлении поселением выберите добавление или освобождение территории. Проверяйте, к какому поселению относится выбранный участок, сколько чанков доступно и что стоит действие.\n\nГраницы помогают увидеть занятые чанки. Главный блок и отдельные области настраиваются внутри выбранного поселения.",
                "границы чанки расширить занять освободить участок область главный блок колокол костер",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PRIVAT, "privat-label"), HelpCenterGuideAction.Command("lands-borders")),
            setOf("lands-borders"),
        ),
        HelpCenterGuideTopic(
            "pvp", HelpCenterCategory.PROTECTION,
            HelpCenterGuideText(
                "PvP, клан и территория",
                "Разобраться, почему бой разрешён или запрещён.",
                "На возможность боя влияют правила территории и отношения внутри клана. Проверьте оба условия, если урон не проходит там, где вы его ожидали.\n\nНастройки привата меняются в его управлении, клана — в меню клана. Для согласованного поединка используйте дуэли и заранее прочитайте их условия.",
                "пвп pvp бой урон не проходит клан территория друзья сражение",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PRIVAT, "privat-label"), HelpCenterGuideAction.Command("teams"), HelpCenterGuideAction.Topic("duels")),
        ),
        HelpCenterGuideTopic(
            "earning", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Как заработать",
                "Выберите заказ, профессию или смену у жителя.",
                "<color:#f4d87a>Есть ресурсы?</color> Возьмите предмет в основную руку и проверьте заказы. В карточке указаны объём, срок и место сдачи на спавне.\n\n<color:#85dfc4>Работы</color> дают доход за действия по выбранной профессии. Для разовой <color:#f4bd6a>подработки</color> возьмите смену у жителя на спавне.",
                "заработок заработать зарабатывать деньги доход монеты работа подработка профессия продажа",
            ),
            listOf(
                HelpCenterGuideAction.Command("resource-contracts"), HelpCenterGuideAction.Command("contracts-hand"),
                HelpCenterGuideAction.Topic("jobs"), HelpCenterGuideAction.Topic("odd-jobs"),
            ),
        ),
        HelpCenterGuideTopic(
            "money", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Деньги и переводы",
                "Проверить баланс, перевести монеты и различать валюты.",
                "Монеты, премиальные жетоны и кристаллы данжей — разные валюты. Их балансы и назначения не складываются в одну сумму. Монеты и жетоны видны в профиле.\n\nДля перевода монет найдите игрока, укажите сумму и проверьте получателя на экране подтверждения.",
                "деньги монеты баланс валюта жетоны токены кристаллы перевод заплатить pay",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.MY, "now-label"), HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"), HelpCenterGuideAction.Topic("earning")),
        ),
        HelpCenterGuideTopic(
            "jobs", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Работы и профессии",
                "Получать прогресс за подходящие действия выбранной профессии.",
                "Откройте работы, выберите профессию и изучите действия, которые она учитывает. Следите за активной профессией и её прогрессом; условия начисления показаны в её меню.\n\nЭто длительное развитие профессии. Разовая смена у жителя на спавне относится к подработкам и запускается у самого жителя.",
                "работа работы профессия профессии зарплата заработок деньги ecojobs arcjobs jobs",
            ),
            listOf(HelpCenterGuideAction.Command("jobs"), HelpCenterGuideAction.Topic("odd-jobs")),
            setOf("jobs"),
        ),
        HelpCenterGuideTopic(
            "odd-jobs", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Подработки у жителей",
                "Выйдите на смену в конюшне, кузнице или баре на спавне.",
                "<color:#85dfc4>ПКМ по мастеру</color> → «Выйти на смену». Первое поручение придёт сразу.\n\n<color:#f4bd6a>Гильдия работ · Крис</color>\nЗа столом выберите два товара из списка и нажмите на печать.\n<color:#f4bd6a>Палата чар · Ирис</color>\nСправа зачаруйте три вещи. Выберите книгу, нажмите на лазурит и на готовую вещь. Слева напишите три книги. Нажмите на перо, на обе страницы по очереди и на закрытую книгу. Затем вернитесь к зачарованию.\nНажимайте ЛКМ или ПКМ по подсвеченным деталям. Следующий заказ придёт сам. Нажмите <color:#85dfc4>F</color> для расчёта. После дневного лимита можно тренироваться бесплатно.\n\n<color:#f4bd6a>Официант · Реми или Матео</color>\nЛКМ или ПКМ по гостю, блюду или мойке. Следите за подсветкой. У Матео есть и отдельная кнопка «Сдать продукты».\n<color:#f4bd6a>Кузница и конюшня</color>\nПодойдите к Эдгару или Сене. В кузнице бейте по меткам. К лошади подходите шагом.\n<color:#f4bd6a>Мебельный завод · Эван</color>\nВыберите чертёж на свободном верстаке. Соберите мебель, нажимая ЛКМ или ПКМ по подсвеченным деталям.",
                "подработка подработки подзаработать смена сеня конюшня эдгар кузня матео реми бар официант npc работа у жителей ресторан мебель завод эван чертёж палата чар ирис чары зачарование перо переписчик чернильница гильдия работ крис посылки комплектовщик",
            ),
            listOf(HelpCenterGuideAction.Command("spawn"), HelpCenterGuideAction.Topic("jobs")),
        ),
        HelpCenterGuideTopic(
            "resource-contracts", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Как сдать ресурсы",
                "Найдите заказ и принесите партию жителю на спавне.",
                """
                <color:#f4d87a>Книга заказов</color> покажет спрос, срок и место сдачи.
                Возьмите предмет в основную руку и откройте <color:#85dfc4>«Заказы по предмету»</color>.
                При проверке вещи останутся у вас.

                На спавне нажмите <color:#85dfc4>ПКМ</color> по жителю из карточки заказа.
                Положите товары справа. Проверьте цену и лимит, затем нажмите <color:#9bd48d>«Продать»</color>.

                Для обычных заказов нужны предметы без переименования.
                В баре <color:#f4bd6a>Матео</color> принимает и особые товары по двум заказам.
                <color:#9bd48d>«Урожай с грядок»</color> — плоды с вашего огорода любого качества.
                Яблоки сдавайте отдельно по заказу <color:#f4d87a>«Свежие яблоки»</color>.
                <color:#86dcf1>«Улов со спавна»</color> — рыба, пойманная в мини-игре на спавне.
                """.trimIndent(),
                "контракт контракты ресурсы закупка заказ заказы матео свежие яблоки сдать сдача бюджет ресурсные деньги заработок продать быстрая продажа sell автопродажа autosell выкуп скупка",
            ),
            listOf(
                HelpCenterGuideAction.Command("resource-contracts"), HelpCenterGuideAction.Command("contracts-hand"),
                HelpCenterGuideAction.Command("spawn"), HelpCenterGuideAction.Topic("auction"),
                HelpCenterGuideAction.Topic("crops"), HelpCenterGuideAction.Topic("fishing"),
            ),
            setOf("resource-contracts", "contracts-hand"),
        ),
        HelpCenterGuideTopic(
            "shops", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Магазины и покупка",
                "Выбрать товар и проверить стоимость перед покупкой.",
                "Откройте магазины и выберите нужный раздел. Проверьте предмет, количество и итоговую цену перед подтверждением. У торговых жителей и магазинов игроков ассортимент может отличаться.\n\nДля точной покупки по известному пути товара существует /buy <путь> <количество>. Путь берётся из конкретного каталога; он не является названием предмета наугад.",
                "магазин магазины купить покупка buy shop shops товар точное количество",
            ),
            listOf(HelpCenterGuideAction.Command("shops"), HelpCenterGuideAction.Topic("player-shops")),
            setOf("shops"),
        ),
        HelpCenterGuideTopic(
            "auction", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Аукцион",
                "Покупать и выставлять предметы для других игроков.",
                "Откройте аукцион, найдите предмет и проверьте свойства лота, количество и цену. Для своей продажи используйте управление лотами.\n\nДо выставления прочитайте комиссию и срок. Размещение лота ещё не означает продажу: предмет должен купить другой игрок. Следите за завершёнными и истёкшими лотами.",
                "аукцион ah лот выставить продать купить торговать игроки комиссия",
            ),
            listOf(HelpCenterGuideAction.Command("auction"), HelpCenterGuideAction.Topic("player-shops")),
            setOf("auction"),
        ),
        HelpCenterGuideTopic(
            "player-shops", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Магазины игроков",
                "Торговать через магазины с сундуками.",
                "Найдите магазин игрока и взаимодействуйте с его торговой табличкой или витриной. Проверьте, продаёт он предметы вам или покупает их у вас, а также цену и количество.\n\nПри создании своего магазина следуйте подсказкам у сундука. Доступ к сундуку, запас товара и права на территории влияют на работу магазина.",
                "магазины игроков сундук табличка quickshop покупка продажа свой магазин chestshop",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.WARPS, "warps-label"), HelpCenterGuideAction.Topic("auction")),
        ),
        HelpCenterGuideTopic(
            "ranks", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Ранги",
                "Проверить текущий ранг и условия следующего повышения.",
                "Откройте ранги: меню показывает ваше положение и следующую цель. Изучите требования, выполните их и подтвердите повышение, когда оно станет доступно.\n\nПути развития, задания, контракты, усиления и награды находятся в связанных разделах ранга. Условия конкретного уровня проверяйте в его карточке.",
                "ранг ранги rank rankup повысить повышение развитие уровень требования",
            ),
            listOf(HelpCenterGuideAction.Command("rank"), HelpCenterGuideAction.Topic("rank-paths"), HelpCenterGuideAction.Topic("daily-quests")),
            setOf("rank", "rankup"),
        ),
        HelpCenterGuideTopic(
            "rank-paths", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Пути развития",
                "Следить за отдельными направлениями прогресса ранга.",
                "В меню ранга откройте пути и выберите направление. Карточка показывает текущий прогресс, следующую цель и подходящие действия.\n\nРазвивайте нужные направления в обычной игре. Не путайте прогресс пути с балансом монет или опытом отдельного навыка.",
                "пути путь мастерство специализация развитие прогресс направление",
            ),
            listOf(HelpCenterGuideAction.Command("rank")),
        ),
        HelpCenterGuideTopic(
            "rank-contracts", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Контракты ранга",
                "Выполнять личные цели и забирать награды.",
                "Откройте контракты в меню ранга. Прочитайте личную цель, прогресс, доступную награду и оставшееся время. После выполнения заберите награду через этот раздел.\n\nКонтракты ранга отличаются от ресурсных закупок: у них собственные условия и порядок получения наград. Актуальные ограничения видны в карточке.",
                "контракты ранга недельный контракт задание награда личная цель",
            ),
            listOf(HelpCenterGuideAction.Command("rank"), HelpCenterGuideAction.Topic("resource-contracts")),
        ),
        HelpCenterGuideTopic(
            "daily-quests", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Задания и квесты",
                "Выполнять персональные цели и следить за прогрессом.",
                "Откройте квесты, выберите цель и проверьте подходящие действия, награду и оставшееся время. У ежедневных и недельных заданий разные окна выполнения.\n\nПосле выполнения проверьте получение награды в самом задании. Отображение активных целей на экране настраивается отдельно в интерфейсе.",
                "квест квесты задания дейлики ежедневные недельные цели награды quests",
            ),
            listOf(HelpCenterGuideAction.Command("quests"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
            setOf("quests"),
        ),
        HelpCenterGuideTopic(
            "rank-rewards", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Награды и наборы ранга",
                "Проверить доступные награды и возможность повторного получения.",
                "В меню ранга откройте награды или наборы. Проверьте, что доступно вашему рангу и сколько осталось ждать до следующего получения.\n\nПолучайте награду через её кнопку и проверяйте результат. Награды за задания, контракты и голосования открываются в своих разделах.",
                "награда награды набор кит еженедельный weekly kit бонус получить забрать",
            ),
            listOf(HelpCenterGuideAction.Command("rank"), HelpCenterGuideAction.Page(HelpCenterPage.REQUESTS, "requests-short-label")),
        ),
        HelpCenterGuideTopic(
            "boosts", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Усиления",
                "Посмотреть действующие усиления и условия активации.",
                "Откройте усиления в меню ранга. Перед покупкой или активацией проверьте эффект, срок, стоимость и используемую валюту.\n\nРазные усиления меняют разные действия. Их длительность и совместимость смотрите в текущем меню; усиление не означает выплату за любое действие.",
                "усиления бусты boost множитель опыт профессия деньги эффект",
            ),
            listOf(HelpCenterGuideAction.Command("rank"), HelpCenterGuideAction.Topic("jobs")),
        ),
        HelpCenterGuideTopic(
            "skills", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Навыки",
                "Как открывать способности и зарабатывать очки.",
                """
                В <color:#c4abff>/skills</color> зелёный <color:#9bd48d>+</color> у навыка отмечает доступное улучшение.
                Для «Автосбора» нужны <color:#c4abff>5-й уровень «Топоров»</color> и <color:#f4d87a>1 очко</color>.
                Откройте карточку «Автосбора» и нажмите <color:#9bd48d>«Изучить»</color>.

                Каждый уровень способности стоит <color:#f4d87a>1 очко</color>.
                Повышение любого навыка даёт опыт персонажа.
                По мере роста персонажа вы получаете <color:#f4d87a>общие очки</color>.
                Возьмите задание у Селин на спавне. Прогресс сохраняется при смене сервера. За выполнение — одно очко раз в 24 часа.

                Как получить опыт навыка, видно в его карточке.
                Бег и прыжки развивают <color:#c4abff>Ловкость</color>.
                Опыт начисляется с небольшой задержкой. В креативе его нет.
                """.trimIndent(),
                "Селин навыки способности умения знания свободная сила прокачка опыт общий уровень изучить улучшить skills stats adapt очки навыков знания навыка уровень персонажа опыт персонажа ловкость бег прыжки auraskills уровень навыка топоры автосбор",
            ),
            listOf(HelpCenterGuideAction.Command("skills"), HelpCenterGuideAction.Topic("jobs")),
            setOf("skills"),
        ),
        HelpCenterGuideTopic(
            "players", HelpCenterCategory.SOCIAL,
            HelpCenterGuideText(
                "Игроки сети",
                "Найти друга, открыть его действия и пригласить в игру.",
                "Откройте список игроков и введите ник или часть ника. Список позволяет искать на всей сети или только на текущем сервере.\n\nВ карточке игрока доступны подходящие действия: сообщение, запрос телепортации, перевод монет, дуэль и приглашение в поселение. Перед переводом проверьте получателя и сумму.",
                "игрок игроки друг друзья онлайн найти ник пригласить",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"), HelpCenterGuideAction.Topic("money")),
        ),
        HelpCenterGuideTopic(
            "messages", HelpCenterCategory.SOCIAL,
            HelpCenterGuideText(
                "Чат и личные сообщения",
                "Как выбрать канал, написать лично и добавить игрока в игнор.",
                """
                В <color:#f4bd6a>локальном чате</color> вы пишете игрокам рядом, в <color:#f4bd6a>глобальном</color> — всей сети.
                Канал можно сменить в настройках.
                Чтобы написать лично, выберите собеседника в разделе «Игроки».

                Откройте <color:#f4bd6a>Настройки → Общение → Игнор</color> и выберите игрока.
                Отдельно можно скрыть его сообщения, ник в TAB и самого игрока в мире.
                Игрок по-прежнему видит вас.
                Если один из вас скрыл другого в мире, <color:#f4bd6a>PvP выключено в обе стороны.</color>
                Скрытие чата и ника в TAB на PvP не влияет.

                <color:#85dfc4>/ignore Ник</color> скроет всё сразу. Повторите команду, чтобы снять игнор.
                <color:#85dfc4>/ignore all</color> скроет всех игроков и отключит PvP со всеми.
                <color:#85dfc4>/ignorelist</color> покажет, чьи сообщения вы скрыли.
                """.trimIndent(),
                "чат локальный глобальный общий лс личка написать сообщение msg g l игнор игнорировать скрыть игрока список игнора таб tab ignore ignorelist",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"), HelpCenterGuideAction.IgnoreSettings,
                HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
            setOf("chat-global", "chat-local"),
        ),
        HelpCenterGuideTopic(
            "clans", HelpCenterCategory.SOCIAL,
            HelpCenterGuideText(
                "Кланы",
                "Играть вместе и управлять составом своего клана.",
                "Откройте кланы, создайте свой или примите приглашение. В меню доступны участники и действия, разрешённые вашей роли.\n\nДля совместной стройки отдельно выдайте права на нужный приват. Настройки клана и территории могут влиять на PvP между участниками.",
                "клан кланы гильдия команда teams clans guild участники друзья вступить",
            ),
            listOf(HelpCenterGuideAction.Command("teams"), HelpCenterGuideAction.Topic("land-members")),
            setOf("teams"),
        ),
        HelpCenterGuideTopic(
            "requests", HelpCenterCategory.SOCIAL,
            HelpCenterGuideText(
                "Входящие запросы",
                "Отвечать на запросы и проверять доступные награды.",
                "Откройте входящие запросы и выберите нужный. Перед принятием проверьте отправителя и действие, на которое вы соглашаетесь.\n\nЗдесь же собраны переходы к доступным наградам и заданиям. Если ожидаемый запрос не появляется, проверьте личные настройки и состояние соответствующего раздела.",
                "входящие запросы приглашения принять отклонить tpa награды",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.REQUESTS, "requests-short-label"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "dungeons", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Данжи и элитные мобы",
                "Подготовиться к походу, собрать группу и получить добычу.",
                "Откройте данжи, изучите гайд и выберите портал. В подробном руководстве описаны подготовка, снаряжение, бой, группа, навыки и награды.\n\nПоходы начинаются через предусмотренные порталы. С выживания сначала перейдите к ним на спавн; потерянную сохранённую добычу можно проверить отдельно.",
                "данж данжи подземелье боссы elite elitemobs мобы кристаллы группа поход",
            ),
            listOf(HelpCenterGuideAction.Command("dungeons"), HelpCenterGuideAction.Page(HelpCenterPage.DUNGEONS_GUIDE, "dungeons-guide-label"), HelpCenterGuideAction.Topic("lost-loot")),
            setOf("dungeons"),
        ),
        HelpCenterGuideTopic(
            "events", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "События",
                "Участвовать в доступных серверных событиях.",
                "Откройте события и выберите доступное. Перед входом прочитайте правила, состояние и условия участия.\n\nСостав событий меняется: отсутствие активного события означает, что сейчас вход не открыт. Результаты и награды проверяйте в самом событии.",
                "событие события ивент event minigame миниигра участвовать",
            ),
            listOf(HelpCenterGuideAction.Command("events")),
            setOf("events"),
        ),
        HelpCenterGuideTopic(
            "duels", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Дуэли",
                "Вызвать игрока на согласованный поединок.",
                "Откройте дуэли или карточку игрока и отправьте вызов. Согласуйте доступные условия и дождитесь принятия.\n\nПеред началом прочитайте правила выбранного режима. Дуэль и обычный бой в мире могут иметь разные ограничения.",
                "дуэль дуэли поединок pvp пвп сразиться арена бой",
            ),
            listOf(HelpCenterGuideAction.Command("duels"), HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label")),
            setOf("duels"),
        ),
        HelpCenterGuideTopic(
            "parkour", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Паркур",
                "Выбрать трассу и проходить её через контрольные точки.",
                "Откройте паркур и выберите доступную трассу. Следуйте её маршруту и правилам; контрольные точки и результат принадлежат выбранной трассе.\n\nПеред стартом проверьте условия завершения и награды. Для возвращения используйте штатный выход из прохождения.",
                "паркур parkour pa pkr прыжки трасса контрольные точки рекорд",
            ),
            listOf(HelpCenterGuideAction.Command("parkour")),
            setOf("parkour"),
        ),
        HelpCenterGuideTopic(
            "crops", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Огород",
                "На Выживании сажайте в обычном мире или в мире новых биомов.",
                """
                В <color:#85dfc4>/shop</color> откройте «Фермерство». На <color:#f4bd6a>второй странице</color> купите грядку.
                Там же есть семена томата и клубники, саженцы, лейки и инструменты.
                В кейсах на спавне можно выиграть <color:#9bd48d>набор садовода</color> с грядками, семенами и лейкой.
                Поставьте грядку. Нажмите <color:#85dfc4>ПКМ</color> с лейкой или ведром воды, затем с семенами или саженцем.

                <color:#9bd48d>Клубника, голубика и вишня</color> откроются в Садовой книге после посадки.
                <color:#85dfc4>ПКМ пустой рукой</color> по спелому растению даст один плод. Растение отрастёт.
                <color:#ff6b61>ЛКМ</color> даст плод и обычные семена или саженец, но <color:#ff6b61>удалит растение</color>.

                <color:#9bd48d>Свой сорт</color> можно вывести только у этих трёх культур.
                <color:#85dfc4>ПКМ кисточкой</color> по двум цветущим или спелым растениям перенесёт пыльцу.
                Когда второе созреет, <color:#85dfc4>ПКМ секатором</color> даст семя или саженец вместо плода.
                Семена и саженцы своего сорта можно продать игрокам на <color:#f4d87a>аукционе</color>.

                В баре на спавне нажмите <color:#85dfc4>ПКМ по Матео</color>, выберите «Сдать продукты» и положите плоды в ячейки справа.
                Плоды идут в <color:#f4d87a>«Урожай с грядок»</color>, яблоки — в <color:#f4d87a>«Свежие яблоки»</color>.
                Проверьте цену и недельный лимит, затем нажмите <color:#9bd48d>«Продать»</color>.
                """.trimIndent(),
                "огород грядка грядки набор садовода земледелие фермерство огородничество семена томата помидоры урожай с грядок куда продать урожай собрать плоды посадить выращивать вырастить полив полить ведро воды лейка разбрызгиватель удобрения индикатор почвы сезон яблоня капуста пекинская капуста кукуруза баклажан чеснок виноград хмель перец ананас питайя золотой томат customcrops садоводство сад садовая книга садовый секатор кисточка для опыления кисть пыльца опылить опыление посадка саженцы саженец селекция сорт сорта сортовые семена сортовое семя скрещивание цветение клубника семена клубники голубика куст голубики вишня вишни ягоды garden",
            ),
            listOf(
                HelpCenterGuideAction.GardenBook, HelpCenterGuideAction.FarmingShop,
                HelpCenterGuideAction.Page(HelpCenterPage.RTP, "rtp-label"),
                HelpCenterGuideAction.Command("spawn"), HelpCenterGuideAction.MateoOrders,
            ),
        ),
        HelpCenterGuideTopic(
            "fishing", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Рыбалка",
                "Возьмите обычную удочку. Оставьте место для улова.",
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
                "рыбалка рыболовство рыболов рыба рыбу ловить поймать как ловить рыбу удочка поклёвка клюёт поплавок бегунок зелёная зона мини-игра улов со спавна куда продать рыбу сдать улов карп щука осётр рыба-луна customfishing атлас рыбака fish arcfishing рыбалка на выживании обычная рыбалка наживка тесто камыши тростник хрюканье рыба-свинья подсечка натяжение погоня витрина рыболова",
            ),
            listOf(
                HelpCenterGuideAction.FishingAtlas, HelpCenterGuideAction.Command("spawn"),
                HelpCenterGuideAction.FarmingShop, HelpCenterGuideAction.MateoOrders,
            ),
        ),
        HelpCenterGuideTopic(
            "farms", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Ферма, шахта и лесопилка",
                "На спавне открыт портал «Ферма».",
                "<color:#9bd48d>Ферма.</color> Подготовьте поле, посадите семена и соберите урожай.\n<color:#86dcf1>Шахта.</color> Вызовите лифт, выберите этаж и следуйте подсказкам по добыче и погрузке руды.\n<color:#f4bd6a>Лесопилка «Кедровый двор».</color> Срубите отмеченное дерево и обрубите три ветки. Нажмите ПКМ по стволу, доведите бревно до приёмки и дважды запустите пилу рычагом.\n\nЗавершённая смена на лесопилке даёт печать для общего наряда.",
                "ферма фермы урожай шахта рудник руда добыча лесопилка кедровый двор кедр бревно дерево доски пила общий наряд печати общие заказы minelift лифт этаж кабина arcfarms lumber",
            ),
            listOf(HelpCenterGuideAction.Command("farms"), HelpCenterGuideAction.Command("spawn")),
            setOf("farms"),
        ),
        HelpCenterGuideTopic(
            "civs", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Города с жителями",
                "Строить город, снабжать здания и назначать жителей.",
                "Откройте города с жителями и изучите встроенный гайд. Основав город, выбирайте здания, привозите материалы на стройку и следите за очередью работ.\n\nЖителям нужны назначение и снабжение; запасы, склады и перенос ресурсов проверяются в управлении города. Территория города и защитный приват требуют отдельных настроек.",
                "город города жители поселение civs city здание ратуша склад рабочие снабжение",
            ),
            listOf(HelpCenterGuideAction.Command("civs"), HelpCenterGuideAction.Topic("lands")),
            setOf("civs"),
        ),
        HelpCenterGuideTopic(
            "casino", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Игры в казино",
                "Найти физический стол и посмотреть правила игры.",
                "На спавне посетите казино и взаимодействуйте с игровым столом или автоматом. Прочитайте правила, выберите доступное место и проверьте ставку до подтверждения.\n\nРезультат игры не гарантирует выигрыш. Для игры с друзьями используйте приглашения самого стола; административная команда казино для участия не нужна.",
                "казино карты дурак боулинг рулетка блекджек блэкджек покер слоты автоматы ставка игры",
            ),
            listOf(HelpCenterGuideAction.Command("spawn")),
        ),
        HelpCenterGuideTopic(
            "votes", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Голосование за сервер",
                "Открыть доступные площадки и проверить награду за голос.",
                "Откройте голосование и выберите площадку. Перейдите по её ссылке, выполните условия и дождитесь подтверждения голоса.\n\nДоступность следующего голосования и получение награды проверяйте в этом разделе. Разные площадки могут принимать голоса в разное время.",
                "голос голосовать голосование vote votes рейтинг мониторинг награда",
            ),
            listOf(HelpCenterGuideAction.Command("vote")),
            setOf("vote"),
        ),
        HelpCenterGuideTopic(
            "giveaways", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Розыгрыши",
                "Посмотреть текущие розыгрыши и условия участия.",
                "Откройте розыгрыши и выберите действующий. Проверьте приз, срок и требования, затем выполните доступное действие участия.\n\nУчастие не гарантирует победу. После завершения проверьте результат и способ получения приза в самом розыгрыше.",
                "розыгрыш розыгрыши giveaway конкурс приз участие",
            ),
            listOf(HelpCenterGuideAction.Command("giveaways")),
            setOf("giveaways"),
        ),
        HelpCenterGuideTopic(
            "skyblock", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Острова",
                "Создать остров и управлять его развитием.",
                "Введите /skyblock. В меню можно создать остров или открыть управление своим островом.\n\nЗдесь же можно пригласить участников, настроить доступ для гостей и вернуться домой.",
                "skyblock sky block скайблок скай блок остров острова island sb",
            ),
            listOf(HelpCenterGuideAction.IslandsMenu, HelpCenterGuideAction.Command("spawn")),
        ),
        HelpCenterGuideTopic(
            "furniture", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Мебель и ткани",
                "На сборочном верстаке 220 чертежей. Осмотр, отзывы и доска идей.",
                """
                Купить — ПКМ по <c:#f4bd6a>Макару</c> в мастерской на спавне. Ставьте, где можно строить.
                Сплошной пол 3×2 и 3 блока воздуха. ПКМ сверху по центру ближнего ряда.
                <c:#85dfc4>ПКМ по основанию</c> → книга. Наведите на изделие. ЛКМ — начать.
                ЛКМ или ПКМ по золотой метке. Бегунок в скобках → зажим. Shift + ПКМ — отмена.
                Клик по мебели → в руку. Сырьё за 1 предмет. Креатив без затрат.
                <c:#c4abff>Мебельное дело — 10 уровней</c>. Прогресс — на активной вкладке книги.
                За отрез, щит или петлю +1 опыта, за мебель +2. Отмена и бонусы — 0.
                Бонус к материалам · Ур. 2 +10%, 3 +15%, 10 +50%. Доли копятся отдельно.
                <c:#85dfc4>Вкладка «Дом»</c> · Ур. 2 — Чайный комод, 5 — Шкаф травника, 6 — Архивариум.
                Ур. 7 — Книжный шкаф с витражом. Ур. 8 — Патефон и астрономические часы.
                Ур. 9 — Шкаф-реликварий и концертный орган. Ур. 10 — Трон регента.
                Ставьте на пол. Трон и часы — 3×1×4. Книжный шкаф и орган — 5×1×4.
                <c:#85dfc4>ПКМ по основанию</c> — личный ящик на 27 слотов. У трона ящик спереди.
                Трон · <c:#85dfc4>ПКМ пустой рукой</c> по императору — сесть. Shift — встать.
                <c:#85dfc4>Shift + ПКМ пустой рукой по основанию</c>
                Шкаф — читать первую подписанную книгу из ящика. Часы — время мира.
                Орган — мелодия. Патефон — первая пластинка из ящика. Ещё раз — стоп.
                Для переноса заберите вещи и сломайте основание.
                <c:#f4bd6a>Ткань</c> · ПКМ по станку → цвет → «Начать ткачество». Смена — ЛКМ в рецепте.
                Отрез — <c:#f4bd6a>24 нити и 2 красителя</c> в цвет. Для аметистовой — <c:#f4bd6a>2 осколка аметиста</c>.
                <c:#f4bd6a>Настольный</c> — нить со штырьков на вал. <c:#f4bd6a>Ткацкий</c> — челнок, затем планка.
                <c:#f4bd6a>Широкий</c> — педали по очереди и шнур. <c:#f4bd6a>Жаккардовый</c> — перфокарта и колесо.
                <c:#f4bd6a>Столярный</c> — зажмите доску, ведите рубанок. Щит — 16 дубовых досок, 2 палки.
                <c:#f4bd6a>Винтовой пресс</c> — крутите маховик. Петля — 4 железных и 2 медных слитка.
                """.trimIndent(),
                "мебель отзывы оценка звёзды идеи доска идей осмотр мебели комментарии рецепты мебели мебельное дело опыт мебельного дела уровень мебельного дела прокачка мебели чертежи мебели чайный комод шкаф травника архивариум тумба с патефоном шкаф-реликварий шкаф реликварий трон регента император скелет витраж концертный орган клавиши книжный шкаф читать книги астрономические часы время мира патефон пластинка музыка как сесть на трон личный ящик дворцовый набор бонус к материалам сборочный верстак сборка мебели собрать мебель как сделать мебель обычный верстак мастерская мебели сборочный стол сборка assembly bench ткацкий станок настольный станок широкий станок жаккардовый станок столярный станок винтовой пресс мебельный щит мебельная петля дворцовая мебель основа штырьки челнок бердо педали шнур перфокарта колесо рубанок строгание штамповка маховик игры станки макара ткачество ткань ткани красная ткань аметистовая ткань соткать обивка нити нитки краситель аметист кресло диван мастерская торговец станками макар как поставить станок установка станка furniture loom",
            ),
            listOf(HelpCenterGuideAction.FurnitureRecipes, HelpCenterGuideAction.Topic("furniture-workshop"),
                HelpCenterGuideAction.Command("spawn")),
        ),
        HelpCenterGuideTopic(
            "furniture-workshop", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Интерактивная мебель",
                "40 моделей для дома, игр с друзьями и собственной мастерской.",
                """
                <c:#85dfc4>Сборочный верстак → Дом</c>. Наведите на предмет.
                <c:#c4abff>Осмотр и отзывы</c> · В подсказке видна кнопка карточки.
                ЛКМ или ПКМ по метке. Бегунок между скобками → затяните зажим справа. Клик по мебели над верстаком → в руку.
                «Осмотреть в 3D» · личный просмотр. Shift вернёт к отзывам. Поставьте от 1 до 5 звёзд или напишите комментарий.
                <c:#f4bd6a>Доска идей</c> · Нажмите на книгу с пером справа внизу. Предлагайте мебель и отвечайте другим игрокам.
                Креатив · всё открыто без сырья. ПКМ выдаёт комплект при наличии прав.
                <c:#85dfc4>Установка</c> · Нужен ровный пол. Ширина и высота указаны на комплекте.
                Нажимайте прямо на детали. Shift + ПКМ — личный ящик на 27 мест. Для переноса опустошите ящик и сломайте основание с Shift. Мелодии и макеты сохранятся на комплекте. Тайный код нужно задать заново.

                <c:#f4bd6a>Для дома</c> · ЛКМ поворачивает гардероб, ПКМ пустой рукой меняет комплект брони.
                В шкафу с тайным ходом задайте порядок книг через ЛКМ. Три верных нажатия ПКМ откроют проход слева.
                На гостевой полке оставляйте еду через ПКМ. В сову опускайте свою подписанную книгу.
                <c:#f4bd6a>Большой декор</c> · Нажмите палкой на макет, отметьте два угла своей постройки. В океанариум положите вёдра с рыбами через Shift + ПКМ.

                <c:#f4bd6a>Для компании</c> · Для удара в бильярде зажмите и отпустите ПКМ. За роялем сыграйте вдвоём и запишите мелодию.
                <c:#f4bd6a>Имперская готика</c> · Орлу у витража нужен пол 5×2. В саркофаг положите трофей и поверните обе печати.

                <c:#f4bd6a>Своя мастерская</c> · Восемь станков для стекла, глины, дерева и ткани.
                <c:#f4bd6a>Гончарная</c> · Гильдия работ, X 49, Y 72, Z 32. Форма и глазурь → «Лепить». ЛКМ или ПКМ по шести золотым меткам. «Обжиг» → «Обжечь». Через 10 с — «Забрать» за 8 комков глины. В креативе бесплатно.
                На столе конструктора подберите детали по бокам, затем сохраните чертёж по центру.
                Изделия сохраняют форму и рисунок. Ящика нет.
                """.trimIndent(),
                "гончарная гончар глина обжиг ваза керамика интерактивная мебель макет дома планетарий железная дорога паровоз аквариум океанариум шторм бутылка оранжерея скелет дракона небесный кит гардероб стеллаж шалкер книжный шкаф тайный ход сервант гостевая полка почтовая сова подъёмник рыбалка зеркало бильярд гонки жуков кукольный театр пиршественный стол фотобудка рояль лабиринт угадай постройку витраж золотые крылья саркофаг звёздный совет сервочереп колокольня док стена клятв стражи гончарный круг стеклодувная печь токарный станок инкрустация гобелен обивщик мастерская автоматонов мебельный конструктор ваза",
            ),
            listOf(HelpCenterGuideAction.FurnitureRecipes, HelpCenterGuideAction.Topic("furniture")),
        ),
        HelpCenterGuideTopic(
            "drawers", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Шкафы для хранения",
                "Соберите шкаф из бочек. Каждое отделение хранит один вид предметов.",
                """
                <color:#f4bd6a>На верстаке</color>
                <color:#f4bd6a>Кусочек железа</color> + <color:#f4bd6a>1, 2 или 4 обычные бочки</color>. Сколько бочек возьмёте, столько отделений и получите.

                <color:#f4bd6a>Как пользоваться</color>
                <color:#85dfc4>ПКМ</color> — положить стопку. <color:#85dfc4>Двойной ПКМ</color> — все такие предметы. <color:#85dfc4>ПКМ пустой рукой</color> покажет остаток и вместимость.
                <color:#85dfc4>ЛКМ</color> — взять предмет, <color:#85dfc4>Shift + ЛКМ</color> — стопку. Лишнее выпадет у ног.
                <color:#85dfc4>СКМ</color> по значку выбирает предмет из инвентаря, по корпусу — такую же бочку.

                <color:#f4bd6a>Как собрать и разобрать шкаф</color>
                Поставьте бочки вплотную к контроллеру или друг к другу.
                <color:#85dfc4>ПКМ по фасаду контроллера</color> откроет общий склад. <color:#85dfc4>Shift + ПКМ</color> положит стопку.
                Чтобы снять бочку, удерживайте <color:#85dfc4>ЛКМ</color>. Содержимое выпадет. В творческом <color:#85dfc4>ЛКМ</color> ломает бочку с любой грани, даже по ячейке.
                """.trimIndent(),
                "шкаф шкафы ящик ящики бочка бочки отделение ячейка хранилище склад хранение положить забрать взять стопка выбрать предмет поставить сломать лкм пкм скм arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawer-recipes"), HelpCenterGuideAction.Topic("drawer-controller"), HelpCenterGuideAction.Topic("drawer-disks"), HelpCenterGuideAction.Topic("drawer-upgrades")),
        ),
        HelpCenterGuideTopic(
            "drawer-recipes", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Крафт бочек и ключей",
                "Рецепты есть в книге верстака. Раскладка любая.",
                """
                На каждый вариант нужен <color:#f4bd6a>1 кусочек железа</color>. Добавьте обычные бочки.
                <color:#f4bd6a>1 бочка</color> → 1 отделение на <color:#f4bd6a>32 стопки</color>.
                <color:#f4bd6a>2 бочки</color> → 2 отделения по <color:#f4bd6a>16 стопок</color>.
                <color:#f4bd6a>4 бочки</color> → 4 отделения по <color:#f4bd6a>8 стопок</color>.

                Ключ фиксации — <color:#f4bd6a>крюк + медный слиток</color>. Сохраняет образец пустой ячейки.
                Ключ индикации — <color:#f4bd6a>крюк + редстоуновая пыль</color>. Показывает или скрывает счётчики.
                <color:#85dfc4>ПКМ ключом</color> по фасаду переключает режим.
                """.trimIndent(),
                "крафт скрафтить сделать рецепт рецепты бочка бочки шкаф ящик верстак книга кусочек железа ключ фиксации индикации образец счётчик вместимость arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawers"), HelpCenterGuideAction.Topic("drawer-controller"), HelpCenterGuideAction.Topic("drawer-disks"), HelpCenterGuideAction.Topic("drawer-upgrades")),
        ),
        HelpCenterGuideTopic(
            "drawer-controller", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Контроллер ящиков",
                "Общий склад показывает вещи из доступных бочек и дисков.",
                """
                <color:#85dfc4>ПКМ по фасаду печи</color> — открыть склад. <color:#85dfc4>Shift + ПКМ</color> — положить стопку из руки.
                <color:#85dfc4>ПКМ с бочкой или стойкой</color> — поставить её вплотную к печи.

                На значке — размер стопки. При наведении виден весь запас.
                <color:#85dfc4>ЛКМ по значку</color> берёт стопку на курсор. <color:#85dfc4>ПКМ</color> — половину (из 5 возьмёте 3).
                С предметами на курсоре нажмите вверху. <color:#85dfc4>ЛКМ</color> положит всё, <color:#85dfc4>ПКМ</color> — один предмет.
                <color:#85dfc4>Shift + ЛКМ</color> или <color:#85dfc4>Shift + ПКМ</color> — быстро перенести стопку в любую сторону.
                Внизу всё как в сундуке. Вещи можно перетащить в пустые ячейки сверху.
                До <color:#f4bd6a>45 видов</color> на странице. Пока склад открыт, значки остаются на своих местах.
                При повторном открытии значки идут подряд по убыванию запаса.

                Сначала заполняются ячейки с тем же образцом, затем свободные.
                <color:#85dfc4>«Сложить похожее»</color> перенесёт вещи из 27 ячеек только по образцам склада.
                Быстрая панель не изменится. Лишнее останется у вас даже с утилизацией.

                Рецепт — <color:#f4bd6a>плавильная печь + редстоуновый компаратор + медный слиток</color>.
                Соедините бочки и стойки грань к грани.
                От печи — до <color:#f4bd6a>12 шагов</color> по цепочке в загруженных чанках.
                При наведении на печь только вы видите контур сети.
                Сводка на лицевой панели контроллера покажет, сколько ячеек занято.
                Для загрузки по образцам направьте воронку в контроллер.
                Для выгрузки поставьте её под бочкой.
                """.trimIndent(),
                "контроллер ящиков шкаф ящик бочка сеть общий склад сложить похожее печь фасад сортировка автосортировка разложить воронка загрузка выгрузка автоматизация крафт рецепт компаратор взять половину перенести стопку курсор перетащить shift лкм пкм arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawers"), HelpCenterGuideAction.Topic("drawer-disks"), HelpCenterGuideAction.Topic("drawer-upgrades")),
        ),
        HelpCenterGuideTopic(
            "drawer-disks", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Дисковая стойка",
                "Диск хранения можно перенести вместе с вещами.",
                """
                <color:#85dfc4>Стойка</color> — <color:#f4bd6a>выбрасыватель + редстоуновый компаратор + 2 железных слитка</color>.
                <color:#85dfc4>Диск</color> — <color:#f4bd6a>алмаз + осколок аметиста + редстоуновая пыль + незерский кварц</color>.
                Оба рецепта есть в книге верстака. Раскладка любая.
                Готовый комплект со стойкой, диском и контроллером можно выиграть в кейсах на спавне.

                Поставьте стойку вплотную к контроллеру, бочке или другой стойке.
                <color:#85dfc4>ПКМ по стойке</color> откроет <color:#f4bd6a>9 гнёзд</color> только для дисков хранения.
                Вставьте диск. Кладите и забирайте вещи через <color:#85dfc4>контроллер</color>.

                На диске <color:#f4bd6a>16 ячеек</color> по <color:#f4bd6a>64 стопки</color>. Один вид может занять несколько ячеек.
                На диск не поместятся другие диски, шалкеровые ящики и мешки с вещами.
                Перед разборкой стойки выньте все диски. Вещи останутся на дисках.
                """.trimIndent(),
                "дисковая стойка стойки диск хранения диски хранилище склад подключить перенести вещи ячейки вместимость крафт рецепт скрафтить сделать выбрасыватель компаратор аметист кварц arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawer-controller"), HelpCenterGuideAction.Topic("drawer-recipes")),
        ),
        HelpCenterGuideTopic(
            "drawer-upgrades", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Улучшения бочек и утилизация",
                "Расширения увеличивают вместимость, утилизация удаляет излишки.",
                """
                <color:#f4bd6a>×2</color> — сундук + <color:#f4bd6a>4 железных слитка</color>.
                <color:#f4bd6a>×4</color> — расширение ×2 + <color:#f4bd6a>4 золотых слитка</color>.
                <color:#f4bd6a>×8</color> — расширение ×4 + <color:#f4bd6a>2 алмаза</color>.
                Утилизация — <color:#f4bd6a>ведро лавы + 2 блока обсидиана + огненный порошок</color>.
                <color:#ff6b61>Уничтожает излишки</color> своего вида, когда ячейка заполнена. При загрузке через меню склада или по <color:#85dfc4>Shift + ПКМ</color> на контроллере лишнее останется у вас.

                <color:#85dfc4>ПКМ улучшением</color> по фасаду — установить. Более мощное расширение вернёт прежнее.
                <color:#85dfc4>ПКМ пустой рукой в присяде</color> по боку — снять улучшения. Расширение снимается, если всё вмещается без него.
                """.trimIndent(),
                "бочка шкаф ящик улучшения улучшить расширение вместимость объём утилизация излишки переполнение крафт рецепты железо золото алмаз обсидиан arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawers"), HelpCenterGuideAction.Topic("drawer-recipes")),
        ),
        HelpCenterGuideTopic(
            "items", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Предмет в руке и рецепты",
                "Узнать назначение предмета и найти связанные действия.",
                "Возьмите предмет в основную руку и откройте его раздел. Доступные рецепты, каталог и торговые действия зависят от самого предмета и установленных возможностей.\n\nОписание предмета подсказывает назначение и условия использования. Особые предметы, зачарования и механизмы могут иметь собственные руководства.",
                "предмет предметы рецепт рецепты крафт itemsadder ia что это назначение в руке",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.ITEM, "context-item-label"), HelpCenterGuideAction.Topic("enchants")),
            setOf("items"),
        ),
        HelpCenterGuideTopic(
            "enchants", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Зачарования",
                "Подобрать улучшение для оружия, брони или инструмента.",
                "Откройте зачарования и выберите тип снаряжения. Карточка объясняет эффект, подходящие предметы, уровни и способы получения.\n\nПеред применением проверьте совместимость и условия самой книги или услуги. Особые предметы и полезные расходники представлены в том же справочнике.",
                "зачарование зачарования чары энчанты enchants ae advancedenchantments меч броня копье копьё",
            ),
            listOf(HelpCenterGuideAction.Command("enchants"), HelpCenterGuideAction.Command("enchanter")),
            setOf("enchants", "enchanter"),
        ),
        HelpCenterGuideTopic(
            "builder", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Инструменты строителя",
                "Выбирать область и выполнять доступные строительные операции.",
                "Откройте инструменты строителя и получите селектор. Отметьте две точки области, затем выберите доступную операцию заполнения, замены, копирования или разборки.\n\nДо подтверждения проверяйте размер области, материалы и права на территории. Строительные книги — отдельный способ перенести подготовленный проект.",
                "строитель builder arcbuild селектор wand выделение заполнить заменить копировать разборка",
            ),
            listOf(HelpCenterGuideAction.Command("builder"), HelpCenterGuideAction.Topic("build-books")),
            setOf("builder"),
        ),
        HelpCenterGuideTopic(
            "build-books", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Строительные книги",
                "Использовать готовый проект постройки.",
                "Нажмите ПКМ книгой по земле на своём участке. Проверьте расположение постройки и материалы, затем начните стройку.\n\nОткройте /builder projects. ЛКМ по проекту перенесёт вас к стройке, ПКМ откроет управление и список материалов. После отмены поставленные блоки останутся, а для новой стройки понадобится другая книга.",
                "строительная книга книга проекта чертеж чертёж схема schematic buildbook постройка",
            ),
            listOf(HelpCenterGuideAction.Command("builder"), HelpCenterGuideAction.Topic("lands")),
        ),
        HelpCenterGuideTopic(
            "mounts", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Маунты",
                "Выбирать ездовых существ и управлять коллекцией.",
                "Откройте маунтов, выберите существо и прочитайте его свойства. В карточке видны доступность, уровень и действия управления.\n\nПеред открытием или улучшением проверьте цену и валюту. Способности маунта и ограничения использования зависят от его вида и текущего места.",
                "маунт маунты mount mounts транспорт ездовые существа питомец конь летать коллекция",
            ),
            listOf(HelpCenterGuideAction.Command("mounts")),
            setOf("mounts"),
        ),
        HelpCenterGuideTopic(
            "controls", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Управление меню",
                "Назначить горячие клавиши и настроить Escape.",
                "Откройте «Настройки» → «Горячие клавиши». Выберите сочетание и назначьте действие. По умолчанию приседание и смена рук (Shift + F) открывают главное меню. Свободные сочетания сохраняют обычное управление.\n\nВ разделе «Управление» можно изменить поведение Escape, редактирование табличек и посадку на ступеньки.",
                "настройки управление shift f escape esc горячая клавиша закрыть назад таблички сидеть ступеньки",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.HOTKEYS, "hotkeys-label"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "interface", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Интерфейс и ресурспак",
                "Настроить панели, подсказки и видимость игровых элементов.",
                "Откройте настройки интерфейса. Здесь собраны боковая панель, список игроков, отображение квестов, подсказки о блоках, посохи и предпросмотр контейнеров.\n\nДоступные переключатели частиц, автототема и ресурспака находятся там же. Меняйте нужный элемент и проверяйте результат в игре.",
                "интерфейс ресурспак ресурс пак текстуры sidebar scoreboard tab таб панель hud hologram подсказки посохи контейнер автототем",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "chat-settings", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Личные настройки общения",
                "Выбрать канал, уведомления и входящие запросы.",
                "В группе общения выберите локальный или глобальный чат, настройте объявления и входящие запросы телепортации. Фразы входа и выхода меняются в отдельном пункте.\n\nЕсли друг не может прислать запрос, сначала проверьте этот переключатель. Список игроков позволяет открыть личное сообщение отдельно от общего чата.",
                "настройки чат сообщения объявления уведомления вход выход фразы tpignore запросы игнор",
            ),
            listOf(
                HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label"),
                HelpCenterGuideAction.Topic("join-messages"),
                HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"),
            ),
            setOf("tpa-ignore"),
        ),
        HelpCenterGuideTopic(
            "join-messages", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Сообщения при входе",
                "Готовые фразы доступны с ранга «Граф», свои фразы — с ранга «Князь».",
                """
                    Откройте /mm → «Настройки» → «Общение» → «Сообщения при входе» или введите /arc joinmessage. Для выхода выберите «Сообщения при выходе» или введите /arc quitmessage.

                    Нажмите на готовую фразу, чтобы включить или выключить её. Галочка отмечает включённую фразу. Из включённых фраз игра выбирает одну случайно.

                    Чтобы написать свою, откройте «Мои фразы» → «Добавить свою фразу». Вставьте %player_name% один раз на месте ника. Например, «%player_name% снова в деле!» Нажмите «Предпросмотр» → «Сохранить и включить».
                """.trimIndent(),
                "сообщение при входе сообщение о входе сообщения при выходе сообщение при выходе приветствие в чате фраза при заходе фразы входа и выхода свой текст при входе настроить приветствие прощание joinmessage quitmessage",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "world-settings", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Мир, тропинки и порталы",
                "Настроить следы ходьбы, границы и поведение порталов.",
                "В группе мира и перемещения находятся тропинки, границы земель и настройки порталов. Можно изменить вид портала и доступ к своим или чужим порталам, если эта возможность доступна.\n\nПереключатель тропинок управляет их созданием от ваших шагов. Настройки интерфейса не изменяют права на чужую территорию.",
                "тропинки тропы trails границы порталы внешний вид земля ходьба мир настройки",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
            setOf("trails-on", "trails-off"),
        ),
        HelpCenterGuideTopic(
            "flight", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Полёт и заряд",
                "Управлять доступным полётом и его пополнением.",
                "Откройте настройки мира и перемещения, затем полёт. Проверьте доступность, текущий заряд и выбранный режим.\n\nРучное пополнение открывает окно покупки; автоматическая оплата настраивается отдельно. Перед подтверждением проверьте источник оплаты и цену. Ограничения мира и права продолжают действовать.",
                "полёт полет летать fly flight charge заряд пополнить автопокупка",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "particles", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Гардероб и частицы",
                "Собрать образ и настроить видимость.",
                "Откройте «Гардероб» → «Образы». Выберите готовый образ или сохраните свой в одной из трёх ячеек. Чтобы сменить модель рюкзака, сначала наденьте его. Вещи останутся внутри.\n\nВ «Видимости» можно скрыть свой рюкзак, чужие рюкзаки или частицы. Выбранный эффект сохранится. Чтобы снять его для всех, откройте «Эффекты» и нажмите «Снять все эффекты».",
                "гардероб косметика образ образы шапки крылья спутники шары модель рюкзака частицы эффекты партиклы pp playerparticles скрыть отключить",
            ),
            listOf(
                HelpCenterGuideAction.Page(HelpCenterPage.WARDROBE, "main-cosmetics-label"),
                HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label"),
            ),
            setOf("particles"),
        ),
    )
    val byId: Map<String, HelpCenterGuideTopic> = topics.associateBy { it.id }
    val homesFromSpawn = byId.getValue("homes").defaults.copy(
        description = "Как вернуться домой со спавна.",
        body = "В разделе <color:#91c4ff>«Телепортация»</color> выберите дом и нажмите «Телепортироваться». " +
            "В карточке дома можно изменить доступ или удалить точку.\n\n" +
            "Чтобы создать дом или перенести его в другое место, сначала перейдите в <color:#9bd48d>выживание</color>.",
        keywords = "дом дома хом home delhome вернуться удалить доступ",
    )
    val basicChat = byId.getValue("messages").defaults.copy(
        description = "Выбрать канал общения или написать конкретному игроку.",
        body = "Локальный чат предназначен для общения рядом, глобальный — для общего общения сети. Текущий канал можно выбрать в настройках.\n\n" +
            "Для личного сообщения найдите игрока и откройте его карточку. Соблюдайте правила общения; сообщения в публичном канале видит не только выбранный собеседник.",
        keywords = "чат локальный глобальный общий лс личка написать сообщение msg g l",
    )

    fun searchEntries(settings: HelpCenterSettings): List<HelpCenterSearchEntry> = topics.map { topic ->
        val text = settings.guide(topic.id)
        HelpCenterSearchEntry(
            id = "guide-${topic.id}",
            label = text.title,
            description = text.description,
            keywords = text.keywords,
            action = HelpCenterSearchAction.OpenGuide(topic.id),
        )
    }
}

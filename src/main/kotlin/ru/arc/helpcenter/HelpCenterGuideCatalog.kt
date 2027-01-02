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
    data class Place(val warp: ServerWarp) : HelpCenterGuideAction
    data class Page(val page: HelpCenterPage, val labelKey: String) : HelpCenterGuideAction
    data class Topic(val id: String) : HelpCenterGuideAction
    data object GardenBook : HelpCenterGuideAction
    data object FishingAtlas : HelpCenterGuideAction
    data object FarmingShop : HelpCenterGuideAction
    data object MateoOrders : HelpCenterGuideAction
    data object FurnitureRecipes : HelpCenterGuideAction
    data object IgnoreSettings : HelpCenterGuideAction
}

internal data class HelpCenterGuideTopic(
    val id: String,
    val category: HelpCenterCategory,
    val defaults: HelpCenterGuideText,
    val actions: List<HelpCenterGuideAction>,
    val coveredCommands: Set<String> = emptySet(),
    val requiredCommand: String? = null,
)

internal object HelpCenterGuideCatalog {
    val topics: List<HelpCenterGuideTopic> = listOf(
        HelpCenterGuideTopic(
            "first-steps", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Первые шаги",
                "Набор новичка, своё место и первое занятие.",
                """
                <color:#f4bd6a>Где начать</color>
                Получите стартовый набор и выберите мир для выживания. Мир добычи предназначен для ресурсов; постоянную базу стройте в мире выживания.

                <color:#f4bd6a>Как защитить дом</color>
                Сохраните дом для возвращения и создайте приват для защиты постройки. Затем выберите профессию, задание или другое занятие в меню.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Перед игрой</color>
                Прочитайте правила перед игрой и общением. Запреты на бой в привате и внутри клана действуют вместе с общими правилами сервера.

                <color:#f4bd6a>Если возник спор</color>
                Если возникла спорная ситуация, сохраните обстоятельства и обратитесь к администрации. Кнопка ниже открывает действующие правила.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Что в профиле</color>
                В профиле собраны ваш ранг, отдельные балансы монет и жетонов, дома, приваты и координаты. Это удобная проверка перед покупкой, путешествием или расширением территории.

                <color:#f4bd6a>Дом и приват</color>
                Дом сохраняет точку телепортации, а приват защищает территорию: одно не заменяет другое.
                """.trimIndent(),
                "мой профиль про меня баланс деньги жетоны координаты где я",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.MY, "now-label"), HelpCenterGuideAction.Topic("money")),
        ),
        HelpCenterGuideTopic(
            "backpack", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Рюкзак",
                "От 9 до 108 ячеек. После 54 листайте стрелками.",
                """
                Сделайте рюкзак <color:#f4bd6a>I уровня</color> на верстаке.
                <color:#85dfc4>/backpack</color> — надеть и улучшить рюкзак.
                Там же можно бесплатно сменить облик и узнать мир и координаты рюкзака.

                <color:#f4bd6a>В воздухе</color>
                <color:#85dfc4>ПКМ</color> — меню рюкзака в руке.
                <color:#85dfc4>Shift + ПКМ</color> — открыть рюкзак в руке.
                <color:#85dfc4>Shift ×2 → ЛКМ</color> — открыть надетый рюкзак.
                <color:#b6cddd>Смена клавиш в «Настройках» → «Управление».</color>

                <color:#f4bd6a>На земле</color>
                <color:#85dfc4>Shift + ПКМ</color> — поставить на блок сверху.
                <color:#b6cddd>Пустой рукой поставите надетый рюкзак.</color>
                <color:#85dfc4>ПКМ</color> — открыть вещи.
                <color:#85dfc4>ЛКМ</color> — открыть настройки.
                <color:#85dfc4>Shift + ПКМ</color> — надеть рюкзак с земли.
                """.trimIndent(),
                "рюкзак рюкзаки сумка рецепт крафт скрафтить сделать верстак кожа сундук золотой слиток железные слитки железный блок надеть снять открыть поставить забрать вещи вместимость улучшить расширить уровни облик скин рюкзака кейсы горячие клавиши arc backpack страницы координаты найти потерял дополнительные модули для рюкзака",
            ),
            listOf(HelpCenterGuideAction.Command("backpack"), HelpCenterGuideAction.Topic("backpack-modules")),
            setOf("backpack"),
        ),
        HelpCenterGuideTopic(
            "recovery", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Если что-то не работает",
                "Проверить телепортацию, приват, игрока или пропавшие вещи.",
                """
                <color:#f4bd6a>Проверить причину</color>
                Откройте «Что случилось?» и выберите проблему. Подсказки учитывают доступные действия, текущий мир и ограничения.

                <color:#f4bd6a>Если застряли или погибли</color>
                Если вы застряли, используйте возврат на спавн. После смерти сначала проверьте могилы; потерянная добыча из данжей хранится отдельно.
                """.trimIndent(),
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
                """
                В главном меню откройте <color:#85dfc4>«Мои могилы»</color>. Выберите могилу, чтобы узнать координаты.

                <color:#f4bd6a>Как забрать вещи и опыт</color>
                <color:#85dfc4>ЛКМ</color> — разбить свою могилу одним ударом.
                <color:#85dfc4>Shift + ЛКМ</color> или <color:#85dfc4>Shift + ПКМ</color> — забрать сразу.
                <color:#85dfc4>ПКМ</color> — посмотреть вещи.
                В окне можно нажать <color:#85dfc4>«Забрать всё»</color>.

                Что не поместится, останется в могиле.
                """.trimIndent(),
                "могила могилы смерть умер вещи инвентарь graves вернуть после смерти",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.ROOT, "main-menu-label"), HelpCenterGuideAction.Page(HelpCenterPage.RECOVERY, "recovery-label")),
        ),
        HelpCenterGuideTopic(
            "lost-loot", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Потерянная добыча",
                "Забрать сохранённую добычу из данжей.",
                """
                <color:#f4bd6a>Как забрать добычу</color>
                Этот раздел хранит подходящую добычу элитных мобов, которую сервер успел сохранить за вами. Откройте хранилище, заберите нужное и проверьте доступную продажу ненужного.

                <color:#f4bd6a>Какие вещи сохраняются</color>
                Это не общий архив инвентаря: обычные выброшенные вещи и содержимое могил ищутся другими способами. Добыча и расчёты в данжах используют свою валюту — кристаллы.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Куда отправиться</color>
                Откройте «Дома и телепорты» и нажмите «Выбрать мир». Для дома подойдут «Выживание» и мир новых биомов. Мир добычи обновляется.

                <color:#f4bd6a>Возврат и поиск места</color>
                При первом переходе вы попадёте в случайное безопасное место. Если сохранилась прежняя точка, можно вернуться к ней или выбрать новое место.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Как сохранить дом</color>
                Встаньте на месте базы. Откройте «Мои дома» и нажмите «Создать дом здесь». В имени от 1 до 16 символов. Подойдут русские и латинские буквы, цифры, дефис и подчёркивание.

                <color:#f4bd6a>Как перенести точку</color>
                В карточке дома можно вернуться к нему, перенести точку или удалить её. Чтобы перенести дом в приват, встаньте на участке и нажмите «Перенести сюда».
                """.trimIndent(),
                "дом дома хом home sethome delhome edithome сохранить точку перенести удалить вернуться",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.HOMES, "my-homes-label"), HelpCenterGuideAction.Topic("public-homes"), HelpCenterGuideAction.Topic("lands")),
        ),
        HelpCenterGuideTopic(
            "public-homes", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Публичные дома",
                "Открыть свою точку для гостей и находить чужие дома.",
                """
                <color:#f4bd6a>Открыть для гостей</color>
                В разделе «Мои дома» выберите точку, нажмите «Сделать публичным» и подтвердите. Теперь гости смогут найти её в «Публичных домах» по названию или нику.

                <color:#f4bd6a>Закрыть доступ</color>
                Чтобы закрыть посещение через этот список, снова сделайте дом личным. Публичный дом сам по себе не даёт гостям права строить в привате.
                """.trimIndent(),
                "публичный дом личный открытый гости посетить public privacy",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PUBLIC_HOMES, "public-homes-label"), HelpCenterGuideAction.Page(HelpCenterPage.HOMES, "my-homes-label"), HelpCenterGuideAction.Topic("land-members")),
        ),
        HelpCenterGuideTopic(
            "player-warps", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Варпы сервера и игроков",
                "Найти место, прочитать отзывы и оставить свой.",
                """
                <color:#f4bd6a>Варпы сервера</color>
                Введите <color:#85dfc4>/warp</color> или <color:#85dfc4>/варпы</color> и выберите место. Для перехода в Энд есть команда <color:#85dfc4>/warp end</color>. Если появился портал, войдите в него.

                <color:#f4bd6a>Варпы игроков</color>
                В разделе «Варпы игроков» выберите место. Переход бесплатный. Откройте <color:#c4a7e7>«Отзывы»</color>, чтобы узнать мнение игроков или поставить оценку с комментарием.
                """.trimIndent(),
                "варпы варп warp warps warby pw точки посетить магазин телепорт энд край end отзыв отзывы оценка рейтинг звёзды",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.WARPS, "places-label"), HelpCenterGuideAction.Command("warps")),
            setOf("places", "warps"),
        ),
        HelpCenterGuideTopic(
            "player-teleport", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Телепортация к игроку",
                "Отправить запрос другу и ответить на входящий запрос.",
                """
                <color:#f4bd6a>Как отправить запрос</color>
                Найдите игрока в сетевом списке и откройте его карточку. Выберите телепортацию и дождитесь согласия получателя.

                <color:#f4bd6a>Если запрос не пришёл</color>
                Входящие запросы доступны отдельно. Если запросы отключены в личных настройках, проверьте переключатель; ограничения мира или привата тоже могут влиять на переход.
                """.trimIndent(),
                "телепорт к другу tpa tpahere принять отклонить запрос игрок",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"), HelpCenterGuideAction.Page(HelpCenterPage.REQUESTS, "requests-short-label"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "anchors", HelpCenterCategory.TRAVEL,
            HelpCenterGuideText(
                "Путевые якоря",
                "Свяжите дом и шахту или точки в разных мирах.",
                """
                <color:#f4bd6a>Где взять</color>
                На спавне в кейсах «Ежедневный тайник», «Недельная реликвия» и «Кейс Мастера» бывает талисман. <color:#85dfc4>ПКМ</color> с ним даст два якоря.

                <color:#f4bd6a>Как перейти</color>
                На якоре наведитесь на метку и нажмите <color:#85dfc4>Shift</color>. Дальние точки и Энд — сверху, Незер — снизу.
                <color:#85dfc4>ПКМ</color> → «Направления» → «По списку» — выбор точек.
                «Игроки» → «Только этот якорь» — доступ по нику.

                <color:#f4bd6a>Лифт</color>
                Оставьте список направлений пустым. Поставьте якоря друг над другом. Прыжок — вверх, <color:#85dfc4>Shift</color> без цели — вниз.
                """.trimIndent(),
                "путевой путевые якорь якоря маяк маяки перемещения путевые камни путевой камень телепорт переход лифт сеть доступ талисман направления белый список anchors waystones",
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
                """
                <color:#f4bd6a>Создать поселение</color>
                Выберите постоянное место и откройте «Приваты». Создайте поселение, затем добавьте нужные чанки. До подтверждения проверьте стоимость и доступные лимиты.

                <color:#f4bd6a>Кому можно строить</color>
                Управление участниками, ролями и территорией находится в том же разделе. Сохранённый дом не является приватом.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Приглашение и роли</color>
                Откройте нужное поселение и его участников. Пригласите игрока, затем назначьте подходящую роль и проверьте права этой роли.

                <color:#f4bd6a>Как забрать доступ</color>
                Если доступ больше не нужен, исключите участника. Членство в клане и право строить в конкретном привате — разные настройки.
                """.trimIndent(),
                "добавить пригласить друга участник доступ доверить trust untrust исключить права роли",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PRIVAT, "privat-label"), HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label")),
        ),
        HelpCenterGuideTopic(
            "land-growth", HelpCenterCategory.PROTECTION,
            HelpCenterGuideText(
                "Территория и границы",
                "Расширить приват, увидеть чанки и управлять его областями.",
                """
                <color:#f4bd6a>Изменить территорию</color>
                В управлении поселением выберите добавление или освобождение территории. Проверяйте, к какому поселению относится выбранный участок, сколько чанков доступно и что стоит действие.

                <color:#f4bd6a>Проверить границы</color>
                Границы помогают увидеть занятые чанки. Главный блок и отдельные области настраиваются внутри выбранного поселения.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Почему нет урона</color>
                На возможность боя влияют правила территории и отношения внутри клана. Проверьте оба условия, если урон не проходит там, где вы его ожидали.

                <color:#f4bd6a>Где менять правила</color>
                Настройки привата меняются в его управлении, клана — в меню клана. Для согласованного поединка используйте дуэли и заранее прочитайте их условия.
                """.trimIndent(),
                "пвп pvp бой урон не проходит клан территория друзья сражение",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PRIVAT, "privat-label"), HelpCenterGuideAction.Command("teams"), HelpCenterGuideAction.Topic("duels")),
        ),
        HelpCenterGuideTopic(
            "earning", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Как заработать",
                "Выберите заказ, профессию или смену у жителя.",
                """
                <color:#f4bd6a>Заказы на ресурсы</color>
                <color:#85dfc4>«Что я могу продать?»</color> проверит весь инвентарь. Выберите жителя и отнесите ему вещи на спавне. В <color:#f4d87a>Книге заказов</color> видны и заказы на другие ресурсы.

                <color:#f4bd6a>Профессии и смены</color>
                <color:#85dfc4>Работы</color> дают доход за действия по выбранной профессии. Для разовой <color:#f4bd6a>подработки</color> возьмите смену у жителя на спавне.
                """.trimIndent(),
                "заработок заработать зарабатывать деньги доход монеты работа подработка профессия продажа",
            ),
            listOf(
                HelpCenterGuideAction.Command("contracts-inventory"), HelpCenterGuideAction.Command("resource-contracts"),
                HelpCenterGuideAction.Topic("jobs"), HelpCenterGuideAction.Topic("odd-jobs"),
            ),
        ),
        HelpCenterGuideTopic(
            "money", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Деньги и переводы",
                "Проверить баланс, перевести монеты и различать валюты.",
                """
                <color:#f4bd6a>Где смотреть баланс</color>
                Монеты, премиальные жетоны и кристаллы данжей — разные валюты. Их балансы и назначения не складываются в одну сумму. Монеты и жетоны видны в профиле.

                <color:#f4bd6a>Как перевести монеты</color>
                Для перевода монет найдите игрока, укажите сумму и проверьте получателя на экране подтверждения.
                """.trimIndent(),
                "деньги монеты баланс валюта жетоны токены кристаллы перевод заплатить pay",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.MY, "now-label"), HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"), HelpCenterGuideAction.Topic("earning")),
        ),
        HelpCenterGuideTopic(
            "blokbank", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "БлокБанк",
                "Вклады, риск, условия кредита и проверка по телефону.",
                """
                <color:#f4bd6a>Вклады</color>
                Спавн, второй этаж аукциона или <color:#85dfc4>/bank</color>. До шести вкладов от 100, всего до 5 000 000. Крипта даёт до ±40% за сутки, до ±80% за весь срок.
                <color:#f4bd6a>Кредит</color>
                С ранга «Мастер» до 10 000 на семь суток. Переплата 5%.
                <color:#f4bd6a>Звонок по 115-ФЗ</color>
                Банк звонит и без вклада. В игре напоминает каждые 5 минут. Нажмите «Ответить» в чате. На пять вопросов — 48 часов с первого звонка. Подходят 3 ответа из 4. При ошибке вопрос повторится. Ответить можно и после блокировки.
                """.trimIndent(),
                "банк блокбанк вклад вклады отрасли инвестиции монеты ставка проценты кассир нина аукцион рынок риск крипта кредит долг проверка звонок 115 bank",
            ),
            listOf(HelpCenterGuideAction.Command("blokbank")),
            setOf("blokbank"), requiredCommand = "blokbank",
        ),
        HelpCenterGuideTopic(
            "jobs", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Работы и профессии",
                "Получать прогресс за подходящие действия выбранной профессии.",
                """
                <color:#f4bd6a>Как выбрать профессию</color>
                Откройте работы, выберите профессию и изучите действия, которые она учитывает. Следите за активной профессией и её прогрессом; условия начисления показаны в её меню.

                <color:#f4bd6a>Разовая работа</color>
                Это длительное развитие профессии. Разовая смена у жителя на спавне относится к подработкам и запускается у самого жителя.
                """.trimIndent(),
                "работа работы профессия профессии зарплата заработок деньги ecojobs arcjobs jobs",
            ),
            listOf(HelpCenterGuideAction.Command("jobs"), HelpCenterGuideAction.Topic("odd-jobs")),
            setOf("jobs"),
        ),
        HelpCenterGuideTopic(
            "odd-jobs", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Подработки у жителей",
                "На спавне ПКМ по мастеру → «Выйти на смену».",
                """
                <color:#f4bd6a>Гильдия работ</color>
                Крис · У полок соберите три товара.
                Выберите ленту. Поставьте печать.
                Стелла · Выберите клеймо у окна.
                Два удара в золотой зоне → знак.

                <color:#f4bd6a>Ирис · Палата чар</color>
                Справа · Книга → лазурит → вещь.
                Слева · Перо → страницы → книга.

                <color:#f4bd6a>Другие мастера</color>
                К Эдгару — в кузницу. К Сене — в конюшню.
                У Реми и Матео обслужите гостей.
                У Эвана соберите мебель.

                <color:#85dfc4>ПКМ</color> по детали · <color:#85dfc4>F</color> для расчёта.
                """.trimIndent(),
                "подработка подработки стелла чеканщик чеканка знак клеймо подзаработать смена сеня конюшня эдгар кузня матео реми бар официант npc работа у жителей ресторан мебель завод эван чертёж палата чар ирис чары зачарование перо переписчик чернильница гильдия работ крис посылки комплектовщик",
            ),
            listOf(HelpCenterGuideAction.Command("spawn"), HelpCenterGuideAction.Topic("jobs")),
        ),
        HelpCenterGuideTopic(
            "board", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Объявления игроков",
                "Найдите покупателя или исполнителя на доске.",
                """
                <color:#f4bd6a>Как разместить объявление</color>
                Публикация с ранга <color:#c4abff>«<rank>»</color> — <price> на <lifetime>
                Выберите шаблон и напишите текст.
                Монеты спишутся после подтверждения.

                <color:#f4bd6a>Где найти своё объявление</color>
                Откройте <color:#85dfc4>«Мои объявления»</color> на доске.
                Для заказа работы откройте «Мои договоры».
                """.trimIndent(),
                "доска объявлений объявление объявления игроки купить продать услуги ищу разместить опубликовать публикация мои объявления arc board new mine",
            ),
            listOf(
                HelpCenterGuideAction.Command("board"), HelpCenterGuideAction.Command("board-mine"),
                HelpCenterGuideAction.Command("board-new"), HelpCenterGuideAction.Command("board-deals"),
            ),
            setOf("board", "board-mine", "board-new"), requiredCommand = "board",
        ),
        HelpCenterGuideTopic(
            "board-deals", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Мои договоры",
                "Договор с игроком доступен с любого ранга.",
                """
                <color:#f4bd6a>Как договориться</color>
                Нажмите «Создать договор».
                Укажите работу, срок, оплату и неустойку.
                Для подписи пером положите пергамент
                на стол или полку. Можно подписать в меню.
                Подпись заказчика резервирует монеты.
                Срок идёт с подписи исполнителя.

                <color:#f4bd6a>Как сдать работу</color>
                Исполнитель нажимает <color:#85dfc4>«Сдать работу»</color>.
                При опоздании неустойка уменьшает оплату.
                Заказчик принимает работу или открывает спор.
                При споре монеты заморожены. Судья может
                разделить их или отдать одной стороне.

                <color:#f4bd6a>Как забрать монеты</color>
                <color:#85dfc4>«К получению»</color> → договор → <color:#9bd48d>«В кошелёк»</color>.
                """.trimIndent(),
                "договор договоры личные частные игрок заказчик исполнитель работа создать подписать подпись перо пером пергамент срок оплата неустойка опоздание сдать приёмка спор резерв забрать монеты кошелёк arc board deals",
            ),
            listOf(HelpCenterGuideAction.Command("board-deals"), HelpCenterGuideAction.Command("board")),
            setOf("board-deals"), requiredCommand = "board-deals",
        ),
        HelpCenterGuideTopic(
            "resource-contracts", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Как сдать ресурсы",
                "У аукциона — доска «Сдать ресурсы».",
                """
                <color:#85dfc4>«Что я могу продать?»</color> — цены и покупатели.
                С Выживания — <color:#85dfc4>«На спавн»</color> → <color:#85dfc4>«Показать путь»</color>.

                <color:#85dfc4>ПКМ</color> по жителю. У Матео — <color:#85dfc4>«Сдать продукты»</color>,
                у Макара — <color:#85dfc4>«Сдать материалы»</color>,
                у Григория — <color:#85dfc4>«Продать ресурсы»</color>.
                Слитки принимает Мила в кузнице.
                В баре — <color:#9bd48d>«Урожай с грядок»</color>, <color:#f4d87a>«Свежие яблоки»</color>
                и <color:#85dfc4>«Улов со спавна»</color>.

                <color:#85dfc4>Shift + ЛКМ</color> — положить стопку справа.
                Или нажмите <color:#85dfc4>«Положить всё подходящее»</color>.
                Золотую еду и незерит положите сами.
                Проверьте выручку. <color:#f4d87a>При закрытии окна
                продадутся только вещи справа.</color>
                Отмена — <color:#85dfc4>«Забрать всё»</color>.
                """.trimIndent(),
                "контракт контракты ресурсы закупка заказ заказы матео свежие яблоки сдать сдача бюджет ресурсные деньги заработок продать быстрая продажа sell автопродажа autosell выкуп скупка мила макар кузница металл слитки приёмка руда незерит железо медь золото мастерская мебель дерево доски брёвна нити нитки кожа шерсть продукты еда блюда готовая еда хлеб",
            ),
            listOf(
                HelpCenterGuideAction.Command("contracts-inventory"),
                HelpCenterGuideAction.Command("resource-contracts"), HelpCenterGuideAction.Command("contracts-hand"),
                HelpCenterGuideAction.Command("spawn"), HelpCenterGuideAction.Topic("auction"),
                HelpCenterGuideAction.Topic("crops"), HelpCenterGuideAction.Topic("fishing"),
            ),
            setOf("contracts-inventory", "resource-contracts", "contracts-hand"),
        ),
        HelpCenterGuideTopic(
            "shops", HelpCenterCategory.TRADE,
            HelpCenterGuideText(
                "Магазины и покупка",
                "Выбрать товар и проверить стоимость перед покупкой.",
                """
                <color:#f4bd6a>Перед покупкой</color>
                В <color:#9bd48d>«Магазинах»</color> введите название или ник владельца. В карточке магазина откройте <color:#c4a7e7>«Отзывы»</color>. На месте сверьте товар, количество и цену покупки.

                <color:#f4bd6a>Покупка по коду</color>
                Для точной покупки по известному пути товара существует /buy <путь> <количество>. Путь берётся из конкретного каталога; он не является названием предмета наугад.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Выбрать лот</color>
                Откройте аукцион, найдите предмет и проверьте свойства лота, количество и цену. Для своей продажи используйте управление лотами.

                <color:#f4bd6a>Выставить на продажу</color>
                До выставления прочитайте комиссию и срок. Размещение лота ещё не означает продажу: предмет должен купить другой игрок. Следите за завершёнными и истёкшими лотами.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Чужой магазин</color>
                Найдите магазин игрока и взаимодействуйте с его торговой табличкой или витриной. Проверьте, продаёт он предметы вам или покупает их у вас, а также цену и количество.

                <color:#f4bd6a>Свой магазин</color>
                При создании своего магазина следуйте подсказкам у сундука. Доступ к сундуку, запас товара и права на территории влияют на работу магазина.
                """.trimIndent(),
                "магазины игроков сундук табличка quickshop покупка продажа свой магазин chestshop",
            ),
            listOf(HelpCenterGuideAction.Command("warps"), HelpCenterGuideAction.Topic("auction")),
        ),
        HelpCenterGuideTopic(
            "ranks", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Ранги",
                "Проверить текущий ранг и условия следующего повышения.",
                """
                <color:#f4bd6a>Как повысить ранг</color>
                Откройте ранги: меню показывает ваше положение и следующую цель. Изучите требования, выполните их и подтвердите повышение, когда оно станет доступно.

                <color:#f4bd6a>Что доступно</color>
                Пути развития, задания, контракты, усиления и награды находятся в связанных разделах ранга. Условия конкретного уровня проверяйте в его карточке.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Как выбрать путь</color>
                В меню ранга откройте пути и выберите направление. Карточка показывает текущий прогресс, следующую цель и подходящие действия.

                <color:#f4bd6a>Как продвигаться</color>
                Развивайте нужные направления в обычной игре. Не путайте прогресс пути с балансом монет или опытом отдельного навыка.
                """.trimIndent(),
                "пути путь мастерство специализация развитие прогресс направление",
            ),
            listOf(HelpCenterGuideAction.Command("rank")),
        ),
        HelpCenterGuideTopic(
            "rank-contracts", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Недельные задания",
                "Посмотреть свою цель, срок и награду за неделю.",
                """
                <color:#f4bd6a>Условия задания</color>
                В /quests выберите задание под полосой «На неделю». В карточке видны цели, прогресс, срок и награда.

                <color:#f4bd6a>Досрочное повышение</color>
                Некоторые достижения для досрочного повышения учитывают выполненные недельные задания. Условия для следующего ранга перечислены в /rank.
                """.trimIndent(),
                "недельные задания личная цель контракт квест награда quests",
            ),
            listOf(HelpCenterGuideAction.Command("quests"), HelpCenterGuideAction.Command("rank")),
        ),
        HelpCenterGuideTopic(
            "daily-quests", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Журнал квестов",
                "Выбрать задание и узнать, как получить награду.",
                """
                <color:#f4bd6a>Как выбрать задание</color>
                В /quests нажмите на строку задания, чтобы увидеть условия и награду. Нажмите на полосу «На день» или «На неделю», чтобы свернуть или раскрыть список.

                <color:#f4bd6a>Квесты у наставников</color>
                Подойдите к подсвеченному наставнику на Спавне. Нажмите на него правой кнопкой мыши и возьмите задание в диалоге.

                <color:#f4bd6a>Награда и достижения</color>
                Личные квесты приносят монеты. Некоторые из них также помогают выполнить достижение из /rank и повысить ранг раньше.
                """.trimIndent(),
                "квест квесты задания дейлики ежедневные недельные цели награды монеты quests",
            ),
            listOf(HelpCenterGuideAction.Command("quests"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
            setOf("quests"),
        ),
        HelpCenterGuideTopic(
            "rank-rewards", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Награды и наборы ранга",
                "Проверить доступные награды и возможность повторного получения.",
                """
                <color:#f4bd6a>Что можно забрать</color>
                В меню ранга откройте награды или наборы. Проверьте, что доступно вашему рангу и сколько осталось ждать до следующего получения.

                <color:#f4bd6a>Как получить награду</color>
                Получайте награду через её кнопку и проверяйте результат. Награды за задания, контракты и голосования открываются в своих разделах.
                """.trimIndent(),
                "награда награды набор кит еженедельный weekly kit бонус получить забрать",
            ),
            listOf(HelpCenterGuideAction.Command("rank"), HelpCenterGuideAction.Page(HelpCenterPage.REQUESTS, "requests-short-label")),
        ),
        HelpCenterGuideTopic(
            "boosts", HelpCenterCategory.PROGRESS,
            HelpCenterGuideText(
                "Усиления",
                "Посмотреть действующие усиления и условия активации.",
                """
                <color:#f4bd6a>Перед активацией</color>
                Откройте усиления в меню ранга. Перед покупкой или активацией проверьте эффект, срок, стоимость и используемую валюту.

                <color:#f4bd6a>Срок и совместимость</color>
                Разные усиления меняют разные действия. Их длительность и совместимость смотрите в текущем меню; усиление не означает выплату за любое действие.
                """.trimIndent(),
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
                <color:#f4bd6a>Где открыть</color>
                В <color:#c4abff>/skills</color> зелёный <color:#9bd48d>+</color> у навыка означает, что есть улучшение.
                Для «Автосбора» нужны <color:#c4abff>5-й уровень «Топоров»</color> и <color:#f4bd6a>1 очко</color>. Откройте «Автосбор» → <color:#9bd48d>«Изучить»</color>.
                Каждый уровень способности стоит <color:#f4bd6a>1 очко</color>.

                <color:#f4bd6a>Опыт и очки</color>
                Повышение любого навыка даёт опыт персонажа.
                С ростом уровня вы получаете общие очки.
                За задание Селин на спавне можно получить <color:#f4bd6a>одно очко раз в 24 часа</color>. Прогресс хранится при смене сервера.

                В карточке навыка видно, за что дают опыт.
                Бег и прыжки развивают <color:#c4abff>Ловкость</color>.
                Опыт приходит с небольшой задержкой. В креативе его нет.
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
                """
                <color:#f4bd6a>Как найти игрока</color>
                Откройте список игроков и введите ник или часть ника. Список позволяет искать на всей сети или только на текущем сервере.

                <color:#f4bd6a>Что есть в карточке</color>
                В карточке игрока доступны подходящие действия: сообщение, запрос телепортации, перевод монет, дуэль и приглашение в поселение. Перед переводом проверьте получателя и сумму.
                """.trimIndent(),
                "игрок игроки друг друзья онлайн найти ник пригласить",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.PLAYERS, "players-label"), HelpCenterGuideAction.Topic("money")),
        ),
        HelpCenterGuideTopic(
            "messages", HelpCenterCategory.SOCIAL,
            HelpCenterGuideText(
                "Чат и личные сообщения",
                "Кому писать и как скрыть игрока.",
                """
                <color:#f4bd6a>Каналы чата</color>
                <color:#f4bd6a>Локальный</color> — игрокам рядом, <color:#f4bd6a>глобальный</color> — всей сети. Сменить канал можно в настройках.
                Для личного сообщения откройте «Игроки».

                <color:#f4bd6a>Кого видно в игре</color>
                Откройте <color:#f4bd6a>Настройки → Общение → Игнор</color>.
                Выберите игрока. Отдельно можно скрыть его сообщения, ник в TAB и самого игрока в мире.
                Игрок по-прежнему видит вас.
                Если один из вас скрыл другого в мире, <color:#f4bd6a>PvP выключено в обе стороны</color>.
                Скрытие чата и ника в TAB на PvP не влияет.

                <color:#85dfc4>/ignore Ник</color> скроет всё. Повторите команду, чтобы снять игнор.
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
                """
                <color:#f4bd6a>Как вступить</color>
                Откройте кланы, создайте свой или примите приглашение. В меню доступны участники и действия, разрешённые вашей роли.

                <color:#f4bd6a>Игра с соклановцами</color>
                Для совместной стройки отдельно выдайте права на нужный приват. Настройки клана и территории могут влиять на PvP между участниками.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Перед подтверждением</color>
                Откройте входящие запросы и выберите нужный. Перед принятием проверьте отправителя и действие, на которое вы соглашаетесь.

                <color:#f4bd6a>Если запроса нет</color>
                Здесь же собраны переходы к доступным наградам и заданиям. Если ожидаемый запрос не появляется, проверьте личные настройки и состояние соответствующего раздела.
                """.trimIndent(),
                "входящие запросы приглашения принять отклонить tpa награды",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.REQUESTS, "requests-short-label"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "dungeons", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Данжи и элитные мобы",
                "Подготовиться к походу, собрать группу и получить добычу.",
                """
                <color:#f4bd6a>Перед походом</color>
                Откройте данжи, изучите гайд и выберите портал. В подробном руководстве описаны подготовка, снаряжение, бой, группа, навыки и награды.

                <color:#f4bd6a>Где вход</color>
                Походы начинаются через предусмотренные порталы. С выживания сначала перейдите к ним на спавн; потерянную сохранённую добычу можно проверить отдельно.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Как попасть</color>
                Откройте события и выберите доступное. Перед входом прочитайте правила, состояние и условия участия.

                <color:#f4bd6a>Когда доступ открыт</color>
                Состав событий меняется: отсутствие активного события означает, что сейчас вход не открыт. Результаты и награды проверяйте в самом событии.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Как вызвать игрока</color>
                Откройте дуэли или карточку игрока и отправьте вызов. Согласуйте доступные условия и дождитесь принятия.

                <color:#f4bd6a>Правила боя</color>
                Перед началом прочитайте правила выбранного режима. Дуэль и обычный бой в мире могут иметь разные ограничения.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Выбор трассы</color>
                Откройте паркур и выберите доступную трассу. Следуйте её маршруту и правилам; контрольные точки и результат принадлежат выбранной трассе.

                <color:#f4bd6a>Финиш и выход</color>
                Перед стартом проверьте условия завершения и награды. Для возвращения используйте штатный выход из прохождения.
                """.trimIndent(),
                "паркур parkour pa pkr прыжки трасса контрольные точки рекорд",
            ),
            listOf(HelpCenterGuideAction.Command("parkour")),
            setOf("parkour"),
        ),
        HelpCenterGuideTopic(
            "crops", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Огород",
                "Для огорода подойдут оба мира Выживания.",
                """
                <color:#f4bd6a>Посадка и полив</color>
                <color:#85dfc4>/shop</color> → «Фермерство», вторая страница.
                Купите грядку, семена томата и лейку.
                В кейсах на спавне — <color:#9bd48d>набор садовода</color>.
                <color:#85dfc4>ПКМ</color> — полить грядку лейкой или ведром воды.
                <color:#85dfc4>ПКМ</color> — посадить сверху семена или саженец.

                <color:#f4bd6a>Сбор урожая</color>
                <color:#85dfc4>ПКМ</color> — пустой рукой сорвать плод. Отрастёт.
                <color:#85dfc4>ЛКМ</color> — <color:#ff6b61>удалить</color>. Плод и семена или саженец.
                <color:#85dfc4>ПКМ</color> — Матео на спавне → «Сдать продукты».
                <color:#9bd48d>«Урожай с грядок»</color> и <color:#f4d87a>«Свежие яблоки»</color>.
                Закройте окно, чтобы продать плоды справа.
                Для отмены нажмите <color:#85dfc4>«Забрать всё»</color>.
                """.trimIndent(),
                "огород грядка грядки набор садовода земледелие фермерство огородничество семена томата помидоры урожай с грядок куда продать урожай собрать плоды посадить выращивать вырастить полив полить ведро воды лейка разбрызгиватель удобрения индикатор почвы сезон яблоня капуста пекинская капуста кукуруза баклажан чеснок виноград хмель перец ананас питайя золотой томат customcrops садоводство сад садовая книга посадка саженцы саженец клубника семена клубники голубика куст голубики вишня вишни ягоды garden",
            ),
            listOf(
                HelpCenterGuideAction.GardenBook, HelpCenterGuideAction.FarmingShop,
                HelpCenterGuideAction.Page(HelpCenterPage.RTP, "rtp-label"),
                HelpCenterGuideAction.Command("spawn"), HelpCenterGuideAction.MateoOrders,
                HelpCenterGuideAction.Topic("crop-breeding"),
            ),
        ),
        HelpCenterGuideTopic(
            "fishing", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Рыбалка",
                "Атлас рыбака — места ловли, наживки и личные рекорды.",
                "<color:#f4bd6a>Сейчас атлас недоступен.</color> Попробуйте открыть его на спавне или на Выживании.",
                "рыбалка рыболовство рыболов рыба рыбу ловить поймать как ловить рыбу удочка поклёвка клюёт поплавок бегунок зелёная зона мини-игра улов со спавна куда продать рыбу сдать улов карп щука осётр рыба-луна атлас рыбака fish arcfishing рыбалка на выживании обычная рыбалка наживка тесто камыши тростник хрюканье рыба-свинья подсечка натяжение погоня витрина рыболова",
            ),
            listOf(HelpCenterGuideAction.FishingAtlas, HelpCenterGuideAction.Command("spawn")),
        ),
        HelpCenterGuideTopic(
            "farms", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Ферма, шахта и лесопилка",
                "На спавне открыт портал «Ферма».",
                """
                <color:#f4bd6a>Ферма</color>
                Подготовьте поле, посадите семена и соберите урожай.

                <color:#f4bd6a>Шахта</color>
                Вызовите лифт и выберите этаж. Следуйте подсказкам по добыче и погрузке руды.

                <color:#f4bd6a>Лесопилка «Кедровый двор»</color>
                Срубите отмеченное дерево и обрубите три ветки. Нажмите <color:#85dfc4>ПКМ</color> по стволу и доведите бревно до приёмки. Дважды запустите пилу рычагом.
                За завершённую смену на лесопилке вы получите <color:#f4bd6a>печать для общего наряда</color>.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Первые здания</color>
                Откройте города с жителями и изучите встроенный гайд. Основав город, выбирайте здания, привозите материалы на стройку и следите за очередью работ.

                <color:#f4bd6a>Жители и запасы</color>
                Жителям нужны назначение и снабжение; запасы, склады и перенос ресурсов проверяются в управлении города. Территория города и защитный приват требуют отдельных настроек.
                """.trimIndent(),
                "город города жители поселение civs city здание ратуша склад рабочие снабжение",
            ),
            listOf(HelpCenterGuideAction.Command("civs"), HelpCenterGuideAction.Topic("lands")),
            setOf("civs"),
        ),
        HelpCenterGuideTopic(
            "casino", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Игры в казино",
                "Найти столы, автоматы и дорожки для боулинга.",
                """
                <color:#f4bd6a>Где играть</color>
                Команда /казино перенесёт вас в главный зал. На первом этаже слева от входа — слоты, справа — бильярд. К дорожкам для боулинга пройдите через правую галерею. Покерные столы — на втором этаже слева.

                <color:#f4bd6a>Перед ставкой</color>
                Выберите стол или автомат. Перед подтверждением прочитайте правила и проверьте ставку.

                <color:#f4bd6a>Игра с друзьями</color>
                Пригласите друзей за стол через меню игры. Выигрыш не гарантирован.
                """.trimIndent(),
                "казино карты дурак боулинг бильярд рулетка блекджек блэкджек покер слоты автоматы ставка игры",
            ),
            listOf(HelpCenterGuideAction.Place(ServerWarp.CASINO)),
        ),
        HelpCenterGuideTopic(
            "votes", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Голосование за сервер",
                "Открыть доступные площадки и проверить награду за голос.",
                """
                <color:#f4bd6a>Как проголосовать</color>
                Откройте голосование и выберите площадку. Перейдите по её ссылке, выполните условия и дождитесь подтверждения голоса.

                <color:#f4bd6a>Награда и сроки</color>
                Доступность следующего голосования и получение награды проверяйте в этом разделе. Разные площадки могут принимать голоса в разное время.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Как участвовать</color>
                Откройте розыгрыши и выберите действующий. Проверьте приз, срок и требования, затем выполните доступное действие участия.

                <color:#f4bd6a>Как узнать результат</color>
                Участие не гарантирует победу. После завершения проверьте результат и способ получения приза в самом розыгрыше.
                """.trimIndent(),
                "розыгрыш розыгрыши giveaway конкурс приз участие",
            ),
            listOf(HelpCenterGuideAction.Command("giveaways")),
            setOf("giveaways"),
        ),
        HelpCenterGuideTopic(
            "furniture", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Мебель",
                "220 чертежей. В творческом режиме без сырья.",
                """
                <color:#f4bd6a>Верстак</color>
                <color:#85dfc4>ПКМ по Макару</color> в мастерской на спавне. Купите сборочный верстак. Ставьте, где можно строить.
                Нужен сплошной пол <color:#f4bd6a>3×2</color> и три блока воздуха.
                <color:#85dfc4>ПКМ</color> сверху по центру ближнего ряда.

                <color:#f4bd6a>Первая сборка</color>
                <color:#85dfc4>ПКМ</color> — открыть книгу на основании.
                «Сад» → <color:#f4bd6a>«Бамбук в дубовом кашпо»</color> → <color:#85dfc4>ЛКМ</color>.
                Нужно 5 дубовых досок, блок земли и бамбук.
                <color:#85dfc4>ЛКМ</color> или <color:#85dfc4>ПКМ</color> по золотой метке.
                Когда бегунок между скобками, затяните зажим.
                <color:#85dfc4>Shift + ПКМ</color> — отменить сборку.
                Нажмите на мебель, чтобы забрать её.
                """.trimIndent(),
                "мебель отзывы оценка звёзды идеи доска идей осмотр мебели комментарии рецепты мебели мебельное дело опыт мебельного дела уровень мебельного дела прокачка мебели чертежи мебели чайный комод шкаф травника архивариум тумба с патефоном шкаф-реликварий шкаф реликварий трон регента император скелет витраж концертный орган клавиши книжный шкаф читать книги астрономические часы время мира патефон пластинка музыка как сесть на трон личный ящик дворцовый набор бонус к материалам сборочный верстак сборка мебели собрать мебель как сделать мебель обычный верстак мастерская мебели сборочный стол сборка assembly bench ткацкий станок настольный станок широкий станок жаккардовый станок столярный станок винтовой пресс мебельный щит мебельная петля дворцовая мебель основа штырьки челнок бердо педали шнур перфокарта колесо рубанок строгание штамповка маховик игры станки макара ткачество ткань ткани красная ткань аметистовая ткань соткать обивка нити нитки краситель аметист кресло диван мастерская торговец станками макар как поставить станок установка станка furniture loom",
            ),
            listOf(
                HelpCenterGuideAction.FurnitureRecipes,
                HelpCenterGuideAction.Topic("furniture-workshop"),
                HelpCenterGuideAction.Topic("furniture-levels"),
                HelpCenterGuideAction.Topic("furniture-home"),
                HelpCenterGuideAction.Topic("furniture-parts"),
                HelpCenterGuideAction.Command("spawn"),
            ),
        ),
        HelpCenterGuideTopic(
            "furniture-workshop", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Интерактивная мебель",
                "40 моделей для дома, игр и своей мастерской.",
                """
                <color:#f4bd6a>Осмотр и отзывы</color>
                В книге на сборочном верстаке откройте <color:#85dfc4>«Дом»</color>.
                Наведите на мебель для подсказки об отзывах.
                <color:#c4abff>«Осмотреть в 3D»</color>. Shift вернёт к отзывам.
                Поставьте 1–5 звёзд или напишите комментарий.
                Книга с пером справа внизу — <color:#f4bd6a>доска идей</color>. Предлагайте мебель и обсуждайте её с другими.

                <color:#f4bd6a>Установка и перенос</color>
                Поставьте комплект на ровный пол. Размеры указаны на комплекте. Нажимайте на детали.
                <color:#85dfc4>Shift + ПКМ</color> — личный ящик на 27 мест.
                Опустошите ящик, зажмите <color:#85dfc4>Shift</color> и сломайте основание. Мелодии и макеты сохранятся. Код задайте заново.
                В творческом режиме материалы не нужны. При наличии прав <color:#85dfc4>ПКМ</color> выдаст комплект.
                """.trimIndent(),
                "гончарная гончар глина обжиг ваза керамика интерактивная мебель макет дома планетарий железная дорога паровоз аквариум океанариум шторм бутылка оранжерея скелет дракона небесный кит гардероб стеллаж шалкер книжный шкаф тайный ход сервант гостевая полка почтовая сова подъёмник рыбалка зеркало бильярд гонки жуков кукольный театр пиршественный стол фотобудка рояль лабиринт угадай постройку витраж золотые крылья саркофаг звёздный совет сервочереп колокольня док стена клятв стражи гончарный круг стеклодувная печь токарный станок инкрустация гобелен обивщик мастерская автоматонов мебельный конструктор ваза",
            ),
            listOf(
                HelpCenterGuideAction.FurnitureRecipes,
                HelpCenterGuideAction.Topic("furniture"),
                HelpCenterGuideAction.Topic("furniture-play"),
                HelpCenterGuideAction.Topic("furniture-studio"),
            ),
        ),
        HelpCenterGuideTopic(
            "furniture-levels", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Мебельное дело",
                "Прогресс виден на активной вкладке книги.",
                """
                <color:#f4bd6a>Опыт</color>
                <color:#f4bd6a>10 уровней</color>. За отрез ткани, деревянный щит или петлю — <color:#9bd48d>1 очко опыта</color>, за мебель — <color:#9bd48d>2</color>.
                Отмена и бонусные изделия опыта не дают.

                <color:#f4bd6a>Бонус к материалам</color>
                <color:#f4bd6a>Уровень 2</color> — +10%. <color:#f4bd6a>Уровень 3</color> — +15%.
                На 10-м — <color:#9bd48d>+50%</color>. Доли копятся отдельно.

                <color:#f4bd6a>Вкладка «Дом»</color>
                <color:#f4bd6a>2</color>  Чайный комод
                <color:#f4bd6a>5</color>  Шкаф травника
                <color:#f4bd6a>6</color>  Архивариум
                <color:#f4bd6a>7</color>  Книжный шкаф с витражом
                <color:#f4bd6a>8</color>  Патефон и астрономические часы
                <color:#f4bd6a>9</color>  Шкаф-реликварий и концертный орган
                <color:#f4bd6a>10</color>  Трон регента
                """.trimIndent(),
                "мебельное дело опыт уровни мастерство бонус материалы чертежи прогресс",
            ),
            listOf(HelpCenterGuideAction.FurnitureRecipes),
        ),
        HelpCenterGuideTopic(
            "furniture-home", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Мебель для дома",
                "Ставьте мебель на ровный пол.",
                """
                <color:#f4bd6a>Место и хранение</color>
                Трон и часы — <color:#f4bd6a>3×1×4</color>, шкаф и орган — <color:#f4bd6a>5×1×4</color>.
                У трона ящик спереди. У других — в основании.
                <color:#85dfc4>ПКМ</color> — открыть личный ящик на 27 мест.

                <color:#f4bd6a>Пустой рукой</color>
                <color:#85dfc4>ПКМ</color> — по императору, чтобы сесть.
                <color:#85dfc4>Shift</color> — встать.
                <color:#85dfc4>Shift + ПКМ</color> — нажать на основание.
                <color:#f4bd6a>Шкаф</color> откроет первую подписанную книгу из ящика. <color:#f4bd6a>Часы</color> покажут время мира.
                <color:#f4bd6a>Орган</color> сыграет мелодию, <color:#f4bd6a>патефон</color> — первую пластинку из ящика. Ещё одно нажатие остановит музыку.

                <color:#f4bd6a>Перенос</color>
                Заберите вещи из ящика и сломайте основание.
                """.trimIndent(),
                "трон регента книжный шкаф витраж патефон часы орган комод перенос ящик пластинка",
            ),
            listOf(HelpCenterGuideAction.FurnitureRecipes),
        ),
        HelpCenterGuideTopic(
            "furniture-parts", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Станки и детали",
                "Ткань, щиты и петли нужны для сборки мебели.",
                """
                <color:#f4bd6a>Ткань</color>
                <color:#85dfc4>ПКМ</color> — станок → цвет → <color:#9bd48d>«Начать ткачество»</color>.
                <color:#85dfc4>ЛКМ</color> — сменить станок в рецепте.
                На отрез — <color:#f4bd6a>24 нити</color> и <color:#f4bd6a>2 красителя</color> одного цвета.
                Для аметистовой ткани — <color:#f4bd6a>2 осколка аметиста</color>.

                <color:#f4bd6a>Движения</color>
                <color:#f4bd6a>Настольный</color> — ведите нить со штырьков на вал.
                <color:#f4bd6a>Ткацкий</color> — сначала челнок, затем планка.
                <color:#f4bd6a>Широкий</color> — педали по очереди, затем шнур.
                <color:#f4bd6a>Жаккардовый</color> — перфокарта и колесо.

                <color:#f4bd6a>Щит и петля</color>
                На столярном станке зажмите доску и ведите рубанок. <color:#f4bd6a>Щит</color> — 16 дубовых досок и 2 палки.
                На винтовом прессе вращайте маховик. <color:#f4bd6a>Петля</color> — 4 железных и 2 медных слитка.
                """.trimIndent(),
                "ткачество сырьё ткань отрез аметистовая ткань детали станки щит петля маховик",
            ),
            listOf(HelpCenterGuideAction.FurnitureRecipes),
        ),
        HelpCenterGuideTopic(
            "furniture-play", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Декор и игры",
                "Нажимайте на детали мебели.",
                """
                <color:#f4bd6a>В доме</color>
                <color:#85dfc4>ЛКМ</color> — повернуть гардероб.
                <color:#85dfc4>ПКМ</color> — пустой рукой сменить броню.
                <color:#85dfc4>ЛКМ</color> — задать порядок книг в шкафу.
                <color:#85dfc4>ПКМ ×3</color> — повторить. Слева тайный проход.
                <color:#85dfc4>ПКМ</color> — оставить еду на гостевой полке.
                В сову опускайте свою подписанную книгу.

                <color:#f4bd6a>С друзьями</color>
                В бильярде зажмите <color:#85dfc4>ПКМ</color>, задайте силу и направление, отпустите. Рояль — дуэт и запись.

                <color:#f4bd6a>Декор</color>
                Палкой укажите макет и два угла постройки.
                <color:#85dfc4>Shift + ПКМ</color> с ведром рыбы по океанариуму.
                <color:#f4bd6a>5×2</color> перед витражом → золотой орёл в полдень.
                В саркофаг — трофей. Поверните обе печати.
                """.trimIndent(),
                "гардероб шкаф с тайным ходом бильярд рояль макет океанариум сова витраж саркофаг",
            ),
            listOf(HelpCenterGuideAction.FurnitureRecipes),
        ),
        HelpCenterGuideTopic(
            "furniture-studio", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Своя мастерская",
                "В мастерской восемь станков для стекла, глины, дерева и ткани.",
                """
                <color:#f4bd6a>Гончарная</color>
                На спавне в <color:#f4bd6a>Гильдии работ</color> найдите гончарную.
                Координаты — <color:#85dfc4>49, 72, 32</color>.
                Выберите форму и глазурь, затем <color:#9bd48d>«Лепить»</color>.
                <color:#85dfc4>ЛКМ</color> или <color:#85dfc4>ПКМ</color> по шести золотым меткам.
                Выберите узор, затем «Обжиг» → «Обжечь».
                Через <color:#f4bd6a>10 секунд</color> нажмите «Забрать».
                Спишется <color:#f4bd6a>8 комков глины</color>. В творческом режиме бесплатно.
                Дома поставьте вазу на пол.
                <color:#85dfc4>Shift + ЛКМ</color> по вазе — забрать её в режиме выживания.

                <color:#f4bd6a>Конструктор</color>
                На столе выберите детали по бокам и сохраните чертёж по центру. Готовое изделие сохранит форму и рисунок. Ящика в нём нет.
                """.trimIndent(),
                "гончарная гончарный круг обжиг ваза глина стекло мастерская конструктор мебели узор глазурь",
            ),
            listOf(HelpCenterGuideAction.FurnitureRecipes),
        ),
        HelpCenterGuideTopic(
            "backpack-modules", HelpCenterCategory.START,
            HelpCenterGuideText(
                "Чармы и модули",
                "Бонусы работают, пока рюкзак надет.",
                """
                <color:#85dfc4>/backpack</color> → «Настройки» → <color:#85dfc4>«Чармы»</color> или <color:#85dfc4>«Улучшения»</color>. На земле — <color:#85dfc4>ЛКМ</color> по рюкзаку.
                Значки вверху открывают рецепты.
                Ставьте предметы в <color:#f4bd6a>средний ряд</color>.
                Лимит — <color:#f4bd6a>3 разных чарма</color> и <color:#f4bd6a>4 разных модуля</color>.

                <color:#f4bd6a>Автосбор</color> переносит добычу в рюкзак.
                Настройте фильтр через подзорную трубу. Если в инвентаре нет места даже в стопках, добыча останется на земле.
                <color:#f4bd6a>Уплотнитель</color> собирает ресурсы в блоки.
                <color:#f4bd6a>Строитель</color> пополняет стопку блоков в руке.
                <color:#f4bd6a>Разгрузчик</color> переносит в сундук похожие вещи.
                Нажмите <color:#85dfc4>Shift + ПКМ</color> по ячейке сундука.
                """.trimIndent(),
                "чармы и модули рюкзака как поставить чарм рецепт крафт модуля улучшения рюкзака алмазный блок алмазы незерит незеритовый слиток древние обломки морковь перо ламинария кожа фильтр автосбор рюкзака образцы добыча уплотнитель строитель разгрузчик амулет талисман высокий шаг мягкая посадка пловец тихий ход baubles",
            ),
            listOf(HelpCenterGuideAction.Command("backpack")),
        ),
        HelpCenterGuideTopic(
            "drawer-network", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Сеть и воронки",
                "Соедините бочки и стойки грань к грани.",
                """
                <color:#85dfc4>ПКМ</color> по контроллеру — приставить к нему бочку или стойку из руки.
                От контроллера — до <color:#f4bd6a>12 шагов</color> по цепочке в загруженных чанках.
                Наведитесь на контроллер. Только вы увидите контур сети. На лицевой панели видно, сколько ячеек занято.

                <color:#f4bd6a>Сортировка и воронки</color>
                Сначала заполняются ячейки с подходящим образцом, затем свободные.
                Направьте воронку в контроллер. Она загрузит только вещи по образцам.
                Для выгрузки поставьте воронку под бочкой.
                """.trimIndent(),
                "как собрать сеть подключение воронок бочки диски радиус загрузка выгрузка печь контроллер контур стойка воронка сеть сортировка автосортировка разложить автоматизация",
            ),
            listOf(HelpCenterGuideAction.Topic("drawer-recipes")),
        ),
        HelpCenterGuideTopic(
            "crop-breeding", HelpCenterCategory.ACTIVITIES,
            HelpCenterGuideText(
                "Как вывести сорт",
                "Вывести свой сорт можно у трёх культур.",
                """
                <color:#f4bd6a>Перенести пыльцу</color>
                <color:#9bd48d>Клубника, голубика и вишня</color> откроются в Садовой книге после посадки.
                Выберите два цветущих или спелых растения.
                Нажмите <color:#85dfc4>ПКМ кисточкой</color> по первому, а затем по второму.

                <color:#f4bd6a>Получить свой сорт</color>
                Дождитесь, пока второе растение созреет.
                <color:#85dfc4>ПКМ секатором</color> даст семя или саженец вместо плода. Его можно посадить или продать другим игрокам на <color:#f4bd6a>аукционе</color>.
                """.trimIndent(),
                "как вывести сорт опылить цветы пыльца опыление сорта скрещивание свой сорт ягод селекция садовый секатор кисточка для опыления кисть сортовые семена сортовое семя цветение",
            ),
            listOf(HelpCenterGuideAction.GardenBook),
        ),
        HelpCenterGuideTopic(
            "drawers", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Шкафы",
                "В каждом отделении — один вид предметов.",
                """
                В <color:#85dfc4>«Рецептах»</color> — бочки на <color:#f4bd6a>1, 2 и 4 отделения</color>.

                <color:#f4bd6a>На фасаде бочки</color>
                <color:#85dfc4>ПКМ</color> — положить стопку.
                <color:#85dfc4>ПКМ ×2</color> — положить все такие вещи.
                <color:#85dfc4>ПКМ</color> — пустой рукой узнать запас и лимит.
                <color:#85dfc4>ЛКМ</color> — взять предмет.
                <color:#85dfc4>Shift + ЛКМ</color> — взять стопку. Лишнее у ног.
                <color:#85dfc4>СКМ</color> — по значку выбрать предмет.
                <color:#85dfc4>СКМ</color> — по корпусу выбрать бочку.

                Удерживайте <color:#85dfc4>ЛКМ</color>, чтобы разобрать бочку.
                В креативе достаточно одного нажатия.
                <color:#ff6b61>При разборке вещи выпадут.</color>
                """.trimIndent(),
                "шкаф шкафы ящик ящики бочка бочки отделение ячейка хранилище склад хранение положить забрать взять стопка выбрать предмет поставить сломать лкм пкм скм arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawer-recipes"), HelpCenterGuideAction.Topic("drawer-controller"), HelpCenterGuideAction.Topic("drawer-disks"), HelpCenterGuideAction.Topic("drawer-upgrades")),
        ),
        HelpCenterGuideTopic(
            "drawer-recipes", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Крафт бочек и ключей",
                "Положите материалы в любые ячейки верстака.",
                """
                <color:#f4bd6a>1 бочка</color> → 1 отделение на <color:#f4bd6a>32 стопки</color>.
                <color:#f4bd6a>2 бочки</color> → 2 отделения по <color:#f4bd6a>16 стопок</color>.
                <color:#f4bd6a>4 бочки</color> → 4 отделения по <color:#f4bd6a>8 стопок</color>.

                <color:#f4bd6a>Ключ фиксации</color> сохраняет образец, даже когда отделение пусто.
                <color:#f4bd6a>Ключ индикации</color> скрывает счётчики. Примените ключ ещё раз, чтобы вернуть их.
                <color:#85dfc4>ПКМ</color> по фасаду — применить ключ.
                """.trimIndent(),
                "крафт скрафтить сделать рецепт рецепты бочка бочки шкаф ящик верстак книга железные слитки медный блок красная пыль редстоун редстоуновая пыль крюк медный слиток ключ фиксации индикации образец счётчик вместимость arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawers"), HelpCenterGuideAction.Topic("drawer-controller"), HelpCenterGuideAction.Topic("drawer-disks"), HelpCenterGuideAction.Topic("drawer-upgrades")),
        ),
        HelpCenterGuideTopic(
            "drawer-controller", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Контроллер ящиков",
                "Весь запас бочек и дисков в одном окне.",
                """
                Приставьте бочку или стойку с диском к контроллеру.
                <color:#85dfc4>ПКМ</color> — открыть склад с фасада печи.
                <color:#85dfc4>Shift + ПКМ</color> — положить стопку из руки.

                <color:#85dfc4>ЛКМ</color> — взять или положить стопку.
                <color:#85dfc4>ПКМ</color> — взять половину или положить 1 предмет.
                <color:#85dfc4>Shift + ЛКМ / ПКМ</color> — перенести стопку.
                Вещи можно перетащить в пустые ячейки сверху.
                <color:#85dfc4>«Сложить похожее»</color> перенесёт вещи из 27 ячеек только по образцам склада.
                <color:#b6cddd>Быстрая панель не изменится.</color>

                На странице до <color:#f4bd6a>45 видов</color>. Наведите на предмет, чтобы узнать запас.
                На кнопке <color:#85dfc4>«Поиск по складу»</color> нажмите <color:#85dfc4>ЛКМ</color> для ввода или <color:#85dfc4>ПКМ</color> для сброса.
                """.trimIndent(),
                "контроллер ящиков шкаф ящик бочка общий склад сложить похожее крафт рецепт плавильная печь компаратор медные блоки золотые слитки красная пыль редстоун редстоуновая пыль алмаз фасад взять половину перенести стопку курсор перетащить shift лкм пкм arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawers"), HelpCenterGuideAction.Topic("drawer-disks"), HelpCenterGuideAction.Topic("drawer-upgrades"), HelpCenterGuideAction.Topic("drawer-network")),
        ),
        HelpCenterGuideTopic(
            "drawer-disks", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Дисковая стойка",
                "Диск можно переносить вместе с вещами.",
                """
                Поставьте стойку вплотную к контроллеру, бочке или другой стойке.
                <color:#85dfc4>ПКМ</color> — открыть стойку.
                Вставьте диск в одно из <color:#f4bd6a>9 гнёзд</color>. Вещи кладите через контроллер.

                На диске 16 ячеек по <color:#f4bd6a>64 стопки</color>. Один вид может занять несколько ячеек. Другие диски, шалкеры и мешки с вещами не поместятся.

                Перед разборкой выньте все диски. Вещи останутся на дисках.
                <color:#b6cddd>Набор с контроллером — приз в кейсах спавна.</color>
                """.trimIndent(),
                "дисковая стойка стойки диск хранения диски хранилище склад подключить перенести вещи ячейки вместимость крафт рецепт скрафтить сделать выбрасыватель компаратор железные слитки алмаз аметист красная пыль редстоун редстоуновая пыль кварц arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawer-controller"), HelpCenterGuideAction.Topic("drawer-recipes")),
        ),
        HelpCenterGuideTopic(
            "drawer-upgrades", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Улучшения бочек",
                "Улучшения действуют на всю бочку.",
                """
                <color:#f4bd6a>Расширение</color> увеличивает вместимость в <color:#f4bd6a>2, 4 или 8 раз</color>. При замене на более мощное вы получите прежнее обратно.
                <color:#85dfc4>ПКМ</color> — поставить улучшение на фасад.
                <color:#85dfc4>Shift + ПКМ</color> — снять сбоку пустой рукой.
                Снять расширение можно, если все вещи поместятся без него.

                <color:#f4bd6a>Утилизация</color>
                <color:#ff6b61>Уничтожает излишки</color> того же вида в полном отделении. Через меню склада или <color:#85dfc4>Shift + ПКМ</color> по контроллеру излишки останутся у вас.
                """.trimIndent(),
                "бочка шкаф ящик улучшения улучшить расширение вместимость объём утилизация излишки переполнение крафт рецепты железо золото алмаз сундук ведро лавы обсидиан огненный порошок arcdrawers",
            ),
            listOf(HelpCenterGuideAction.Topic("drawers"), HelpCenterGuideAction.Topic("drawer-recipes")),
        ),
        HelpCenterGuideTopic(
            "items", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Предмет в руке и рецепты",
                "Узнать назначение предмета и найти связанные действия.",
                """
                <color:#f4bd6a>Где найти рецепт</color>
                Возьмите предмет в основную руку и откройте его раздел. Доступные рецепты, каталог и торговые действия зависят от самого предмета и установленных возможностей.

                <color:#f4bd6a>Как использовать</color>
                Описание предмета подсказывает назначение и условия использования. Особые предметы, зачарования и механизмы могут иметь собственные руководства.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Как подобрать чары</color>
                Откройте «Поиск чар». Введите название или эффект. Чтобы оставить только нужные предметы, нажмите «По снаряжению».

                <color:#f4bd6a>Перед применением</color>
                Сверьте предмет, шанс успеха и риск разрушения на книге. Перетащите её на подходящую вещь.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Выделить область</color>
                Откройте инструменты строителя и получите селектор. Отметьте две точки области, затем выберите доступную операцию заполнения, замены, копирования или разборки.

                <color:#f4bd6a>Перед подтверждением</color>
                До подтверждения проверяйте размер области, материалы и права на территории. Строительные книги — отдельный способ перенести подготовленный проект.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Начать стройку</color>
                Нажмите ПКМ книгой по земле на своём участке. Проверьте расположение постройки и материалы, затем начните стройку.

                <color:#f4bd6a>Управлять проектом</color>
                Выберите проект в <color:#85dfc4>/builder projects</color>.
                <color:#85dfc4>ЛКМ</color> — перейти к стройке.
                <color:#85dfc4>ПКМ</color> — управление и список материалов.
                После отмены поставленные блоки останутся. Для новой стройки понадобится другая книга.
                """.trimIndent(),
                "строительная книга книга проекта чертеж чертёж схема schematic buildbook постройка",
            ),
            listOf(HelpCenterGuideAction.Command("builder"), HelpCenterGuideAction.Topic("lands")),
        ),
        HelpCenterGuideTopic(
            "mounts", HelpCenterCategory.TECHNOLOGY,
            HelpCenterGuideText(
                "Маунты",
                "Выбирать ездовых существ и управлять коллекцией.",
                """
                <color:#f4bd6a>Как выбрать маунта</color>
                Откройте маунтов, выберите существо и прочитайте его свойства. В карточке видны доступность, уровень и действия управления.

                <color:#f4bd6a>Улучшения</color>
                Перед открытием или улучшением проверьте цену и валюту. Способности маунта и ограничения использования зависят от его вида и текущего места.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Клавиши и выход</color>
                Откройте «Настройки» → «Горячие клавиши». Выберите сочетание и назначьте действие. По умолчанию приседание и смена рук (Shift + F) открывают главное меню. Свободные сочетания сохраняют обычное управление.

                <color:#f4bd6a>Другие действия</color>
                В разделе «Управление» можно изменить поведение Escape, редактирование табличек и посадку на ступеньки.
                """.trimIndent(),
                "настройки управление shift f escape esc горячая клавиша закрыть назад таблички сидеть ступеньки",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.HOTKEYS, "hotkeys-label"), HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "interface", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Интерфейс и ресурспак",
                "Настроить панели, подсказки и видимость игровых элементов.",
                """
                <color:#f4bd6a>Что видно на экране</color>
                Откройте настройки интерфейса. Здесь собраны боковая панель, список игроков, отображение квестов, подсказки о блоках, посохи и предпросмотр контейнеров. Здесь же можно настроить частицы и полосу автототема.

                <color:#f4bd6a>Ресурспак Classic</color>
                Для игры нужен серверный ресурспак. В списке серверов выберите RusCrafting и нажмите «Настроить». Выберите «Наборы ресурсов: Включены», нажмите «Готово» и зайдите снова.
                """.trimIndent(),
                "интерфейс ресурспак ресурс пак текстуры sidebar scoreboard tab таб панель hud hologram подсказки посохи контейнер автототем",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "chat-settings", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Личные настройки общения",
                "Выбрать канал, уведомления и входящие запросы.",
                """
                <color:#f4bd6a>Чаты и запросы</color>
                В группе общения выберите локальный или глобальный чат, настройте объявления и входящие запросы телепортации. Фразы входа и выхода меняются в отдельном пункте.

                <color:#f4bd6a>Если нет запроса</color>
                Если друг не может прислать запрос, сначала проверьте этот переключатель. Список игроков позволяет открыть личное сообщение отдельно от общего чата.
                """.trimIndent(),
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
                "«Граф» выбирает готовые фразы, «Князь» может написать свои.",
                """
                <color:#f4bd6a>Где настроить</color>
                В <color:#85dfc4>/mm</color> откройте «Настройки» → «Общение» → «Фразы входа».
                «Сообщения при входе» — <color:#85dfc4>/arc joinmessage</color>.
                «Сообщения при выходе» — <color:#85dfc4>/arc quitmessage</color>.
                Нажмите на фразу, чтобы поставить или снять галочку. Из отмеченных игра выберет одну случайно.

                <color:#f4bd6a>Своя фраза</color>
                «Мои фразы» → «Добавить свою фразу».
                Вместо ника один раз вставьте <color:#f4bd6a>%player_name%</color>.
                Например, «%player_name% снова в деле!»
                Откройте «Предпросмотр» и нажмите <color:#9bd48d>«Сохранить и включить»</color>.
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
                """
                <color:#f4bd6a>Порталы и границы</color>
                В группе мира и перемещения находятся тропинки, границы земель и настройки порталов. Можно изменить вид портала и доступ к своим или чужим порталам, если эта возможность доступна.

                <color:#f4bd6a>Тропинки</color>
                Переключатель тропинок управляет их созданием от ваших шагов. Настройки интерфейса не изменяют права на чужую территорию.
                """.trimIndent(),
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
                """
                <color:#f4bd6a>Где включить</color>
                Откройте настройки мира и перемещения, затем полёт. Проверьте доступность, текущий заряд и выбранный режим.

                <color:#f4bd6a>Как пополнить заряд</color>
                Ручное пополнение открывает окно покупки; автоматическая оплата настраивается отдельно. Перед подтверждением проверьте источник оплаты и цену. Ограничения мира и права продолжают действовать.
                """.trimIndent(),
                "полёт полет летать fly flight charge заряд пополнить автопокупка",
            ),
            listOf(HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label")),
        ),
        HelpCenterGuideTopic(
            "particles", HelpCenterCategory.SETTINGS,
            HelpCenterGuideText(
                "Гардероб и частицы",
                "Собрать образ и настроить видимость.",
                """
                <color:#f4bd6a>Скины</color>
                В «Гардеробе» откройте «Скины» или введите /skin. Выберите готовый скин, укажите ник или загрузите свой PNG.

                <color:#f4bd6a>Смена образа</color>
                Откройте «Гардероб» → «Образы». Выберите готовый образ или сохраните свой в одной из трёх ячеек. Чтобы сменить модель рюкзака, сначала наденьте его. Вещи останутся внутри.

                <color:#f4bd6a>Видимость</color>
                В «Видимости» можно скрыть свой рюкзак, чужие рюкзаки или частицы. Выбор сохранится. Снять эффект для всех можно в разделе «Эффекты».
                """.trimIndent(),
                "гардероб скин скины skin skins png ник косметика образ образы шапки крылья спутники шары модель рюкзака частицы эффекты партиклы скрыть отключить",
            ),
            listOf(
                HelpCenterGuideAction.Page(HelpCenterPage.WARDROBE, "main-cosmetics-label"),
                HelpCenterGuideAction.Page(HelpCenterPage.SETTINGS, "category-settings-label"),
            ),
            setOf("particles"),
        ),
    )
    val byId: Map<String, HelpCenterGuideTopic> = topics.associateBy { it.id }
    val wardrobeWithoutAccessories = byId.getValue("particles").defaults.copy(
        description = "Сменить скин, выбрать эффект и настроить рюкзак.",
        body = """
            <color:#f4bd6a>Скины</color>
            В «Гардеробе» откройте «Скины» или введите /skin. Выберите готовый скин, укажите ник или загрузите свой PNG.

            <color:#f4bd6a>Готовые образы</color>
            В «Образах» выберите эффект с подходящей моделью рюкзака. Если рюкзак не надет, изменится только эффект. Вещи останутся внутри.

            <color:#f4bd6a>Видимость</color>
            В «Видимости» можно скрыть свой рюкзак, чужие рюкзаки или частицы. Выбор сохранится. Снять эффект для всех можно в разделе «Эффекты».
        """.trimIndent(),
        keywords = "гардероб скин скины skin skins png ник образ образы модель рюкзака частицы эффекты партиклы скрыть отключить",
    )
    val homesFromSpawn = byId.getValue("homes").defaults.copy(
        description = "Как вернуться домой со спавна.",
        body = """
            <color:#f4bd6a>Вернуться домой</color>
            Откройте <color:#91c4ff>«Мои дома»</color>, выберите точку и нажмите «Телепортироваться».
            Здесь же можно изменить доступ или удалить точку.

            <color:#f4bd6a>Создать или перенести дом</color>
            Сначала перейдите на сервер <color:#9bd48d>«Выживание»</color>.
        """.trimIndent(),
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

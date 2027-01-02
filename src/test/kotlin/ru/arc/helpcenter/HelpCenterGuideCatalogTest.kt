package ru.arc.helpcenter

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import ru.arc.config.ConfigManager
import java.nio.file.Files

class HelpCenterGuideCatalogTest : StringSpec({
    "casino directions upgrade stock fields and keep local guide edits" {
        val root = Files.createTempDirectory("arc-help-casino")
        try {
            val previous = """
                <color:#f4bd6a>Перед ставкой</color>
                Команда /казино перенесёт вас к игровым столам. Выберите стол или автомат. Перед подтверждением прочитайте правила и проверьте ставку.

                <color:#f4bd6a>Игра с друзьями</color>
                Пригласите друзей за стол через меню игры. Выигрыш не гарантирован.
            """.trimIndent()
            val defaults = HelpCenterGuideCatalog.byId.getValue("casino").defaults
            val local = "$previous\nМестные правила."
            for ((before, after) in listOf(previous to defaults.body, local to local)) {
                ConfigManager.clear()
                val config = ConfigManager.ofModule(root, "help-center.yml")
                config.setString("guides.casino.title", "Наше казино")
                config.setString("guides.casino.description", "Найти физический стол и посмотреть правила игры.")
                config.setString("guides.casino.keywords", "казино карты дурак боулинг рулетка блекджек блэкджек покер слоты автоматы ставка игры")
                config.setString("guides.casino.body", before)
                config.saveStrict()
                ConfigManager.clear()
                HelpCenterConfig.load(root).snapshot().guide("casino") shouldBe defaults.copy(title = "Наше казино", body = after)
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "only the stock grave article upgrades to the new pickup controls" {
        val root = Files.createTempDirectory("arc-help-graves")
        try {
            val previous = """
                <color:#f4bd6a>Где искать</color>
                После смерти проверьте свои могилы. Когда есть активная могила, главное меню показывает отдельную кнопку для неё. Откройте список и проверьте место и доступные действия.

                <color:#f4bd6a>Что можно вернуть</color>
                Возврат на прежнее место и могила — разные возможности. Не рассчитывайте на восстановление предметов, которых нет в могиле или другом хранилище.
            """.trimIndent()
            val topic = HelpCenterGuideCatalog.byId.getValue("graves")
            val defaults = topic.defaults
            topic.actions.first() shouldBe HelpCenterGuideAction.Page(HelpCenterPage.ROOT, "main-menu-label")
            val local = "$previous\nОсвободите место в инвентаре."
            for ((before, after) in listOf(previous to defaults.body, local to local)) {
                ConfigManager.clear()
                val config = ConfigManager.ofModule(root, "help-center.yml")
                config.setString("guides.graves.title", "Мои вещи")
                config.setString("guides.graves.body", before)
                config.saveStrict()
                ConfigManager.clear()
                HelpCenterConfig.load(root).snapshot().guide("graves") shouldBe defaults.copy(title = "Мои вещи", body = after)
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "mandatory pack guide upgrades stock settings while preserving custom labels" {
        val root = Files.createTempDirectory("arc-help-pack")
        try {
            ConfigManager.clear()
            val config = ConfigManager.ofModule(root, "help-center.yml")
            config.setString("guides.interface.title", "Оформление игры")
            config.setString("guides.interface.body", """
                <color:#f4bd6a>Что видно на экране</color>
                Откройте настройки интерфейса. Здесь собраны боковая панель, список игроков, отображение квестов, подсказки о блоках, посохи и предпросмотр контейнеров.

                <color:#f4bd6a>Дополнительные настройки</color>
                Доступные переключатели частиц, автототема и ресурспака находятся там же. Меняйте нужный элемент и проверяйте результат в игре.
            """.trimIndent())
            config.setString("text.settings-interface-body", "<italic:false><color:#e8dfd2>Выберите панели и подсказки, которые хотите видеть.<newline>Ресурспак применяется при следующем входе.")
            config.setString("text.settings-interface-tooltip", "<italic:false><color:#e8dfd2>Панель, Tab, информация о блоках и предпросмотр контейнеров.<newline>Посохи, частицы, ресурспак и полоса автототема.")
            config.saveStrict()
            repeat(2) {
                ConfigManager.clear()
                val settings = HelpCenterConfig.load(root).snapshot()
                settings.guide("interface").title shouldBe "Оформление игры"
                settings.guide("interface").body.contains("Наборы ресурсов: Включены") shouldBe true
                settings.text("settings-interface-body").contains("Ресурспак") shouldBe false
                settings.text("settings-interface-tooltip").contains("ресурспак") shouldBe false
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "1.4.700 stock paragraphs update independently of local fields and survive a second load" {
        val root = Files.createTempDirectory("arc-help-stock-copy")
        try {
            ConfigManager.clear()
            val config = ConfigManager.ofModule(root, "help-center.yml")
            config.setString("guides.homes.title", "Мои точки")
            config.setString("guides.homes.body", """
                Встаньте на месте базы и создайте дом в разделе «Телепортация». В имени от 1 до 16 символов. Подойдут русские и латинские буквы, цифры, дефис и подчёркивание.

                В карточке дома можно вернуться к нему, перенести точку или удалить её. Чтобы перенести дом в приват, встаньте на участке и нажмите «Перенести сюда».
            """.trimIndent())
            config.setString("guides.backpack.body", """
                <color:#f4bd6a>На верстаке</color>
                Положите <color:#f4bd6a>сундук</color> в центр, <color:#f4bd6a>нить</color> над ним, в остальные ячейки — по куску <color:#f4bd6a>кожи</color>.
                <color:#85dfc4>/arc backpack</color> — надеть или расширить рюкзак, бесплатно сменить внешний вид.

                <color:#f4bd6a>Как открыть</color>
                <color:#85dfc4>ПКМ в воздухе</color> — меню рюкзака в руке.
                <color:#85dfc4>Shift + ПКМ в воздухе</color> — открыть вещи в рюкзаке в руке.
                <color:#85dfc4>Shift + ЛКМ в воздухе</color> — открыть вещи в надетом рюкзаке пустой рукой.
                Выбор сочетания — «Настройки» → «Управление».

                <color:#f4bd6a>На земле</color>
                <color:#85dfc4>Shift + ПКМ по верху блока</color> — поставить рюкзак. Пустой рукой — надетый.
                <color:#85dfc4>Shift + ПКМ по рюкзаку</color> — забрать в инвентарь.
                <color:#85dfc4>ПКМ</color> — открыть вещи. <color:#85dfc4>ЛКМ</color> — настройки, «Чармы» и «Улучшения».
                Мир и координаты — в <color:#85dfc4>/arc backpack</color>.

                <color:#f4bd6a>Чармы и модули</color>
                <color:#85dfc4>/arc backpack → «Настройки» → «Чармы» или «Улучшения»</color>.
                Ставьте и снимайте чармы и модули в верхнем ряду. Рецепты — в книге.
                3 разных чарма и 4 разных модуля работают, только пока рюкзак надет.

                <color:#f4bd6a>Автосбор</color> переносит добычу по фильтру после разрешённого подбора.
                Нет места даже в стопках инвентаря — добыча останется на земле.
                Что не вошло в рюкзак, останется в инвентаре.

                <color:#f4bd6a>Уплотнитель</color> делает блоки из ресурсов. <color:#f4bd6a>Строитель</color> пополняет стопку в руке.
                <color:#f4bd6a>Разгрузчик</color> — <color:#85dfc4>Shift + ПКМ в открытом сундуке</color>. Переносит такие же вещи.
            """.trimIndent())
            config.setString("guides.backpack.description", "Расширьте рюкзак у мастера.")
            config.setString("guides.messages.body", """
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
            """.trimIndent())
            config.setString("guides.messages.description", "Как выбрать канал, написать лично и добавить игрока в игнор.")
            config.saveStrict()
            val enchants = ConfigManager.ofModule(root, "enchantments-guide.yml")
            enchants.setString("ui.special-body", "<#e8dfd2>Назначение, применение и действующие источники каждого предмета. Страница <page>/<pages>.")
            enchants.setString("ui.overview", "Особые чары на нашем сервере.")
            enchants.saveStrict()

            repeat(2) {
                ConfigManager.clear()
                val settings = HelpCenterConfig.load(root).snapshot()
                settings.guide("homes").title shouldBe "Мои точки"
                settings.guide("homes").body shouldBe HelpCenterGuideCatalog.byId.getValue("homes").defaults.body
                settings.guide("backpack").description shouldBe "Расширьте рюкзак у мастера."
                settings.guide("backpack").body shouldBe HelpCenterGuideCatalog.byId.getValue("backpack").defaults.body
                settings.guide("backpack-modules") shouldBe HelpCenterGuideCatalog.byId.getValue("backpack-modules").defaults
                settings.guide("messages") shouldBe HelpCenterGuideCatalog.byId.getValue("messages").defaults
                val guide = HelpCenterEnchantmentsGuideConfig.load(root).snapshot()
                guide.text("ui.overview") shouldBe "Особые чары на нашем сервере."
                guide.text("ui.special-body").substringAfter('>') shouldBe "Выберите предмет. Страница <page>/<pages>."
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "1.4.704 upgrades stock guide copy without overwriting an adjacent custom field" {
        val root = Files.createTempDirectory("arc-help-drawers-copy")
        try {
            ConfigManager.clear()
            val config = ConfigManager.ofModule(root, "help-center.yml")
            config.setString("guides.drawers.description", "Одно отделение — один вид предметов.")
            config.setString("guides.drawers.body", "Склад находится на втором этаже.")
            config.saveStrict()

            repeat(2) {
                ConfigManager.clear()
                val guide = HelpCenterConfig.load(root).snapshot().guide("drawers")
                guide.description shouldBe HelpCenterGuideCatalog.byId.getValue("drawers").defaults.description
                guide.body shouldBe "Склад находится на втором этаже."
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "both recurring quest guides lead to the journal while trade keeps its own contracts" {
        val guides = HelpCenterGuideCatalog.byId
        for (id in listOf("daily-quests", "rank-contracts")) {
            guides.getValue(id).actions.first() shouldBe HelpCenterGuideAction.Command("quests")
        }
        for (id in listOf("resource-contracts", "earning")) {
            guides.getValue(id).actions.take(2) shouldBe listOf(
                HelpCenterGuideAction.Command("contracts-inventory"), HelpCenterGuideAction.Command("resource-contracts"),
            )
        }
    }

    "old order guidance updates without overwriting local fields" {
        val root = Files.createTempDirectory("arc-help-orders")
        try {
            ConfigManager.clear()
            val config = ConfigManager.ofModule(root, "help-center.yml")
            config.setString("guides.resource-contracts.description", "В обычных заказах не меняйте имя товара.")
            config.setString("guides.resource-contracts.title", "Местные заказы")
            config.setString("guides.earning.body", "Осмотрите рынок")
            config.saveStrict()
            repeat(2) {
                ConfigManager.clear()
                val settings = HelpCenterConfig.load(root).snapshot()
                settings.guide("resource-contracts") shouldBe HelpCenterGuideCatalog.byId.getValue("resource-contracts")
                    .defaults.copy(title = "Местные заказы")
                settings.guide("earning").body shouldBe "Осмотрите рынок"
                settings.command("contracts-inventory") shouldBe HelpCenterConfig.COMMANDS.getValue("contracts-inventory")
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "the bank guide is only visible when the local bank command is available" {
        val bank = HelpCenterGuideCatalog.byId.getValue("blokbank")
        bank.category shouldBe HelpCenterCategory.TRADE
        bank.requiredCommand shouldBe "blokbank"
        for (detail in listOf("5 000 000", "Крипта", "Мастер", "пять вопросов")) {
            bank.defaults.body.contains(detail) shouldBe true
        }
        bank.actions shouldBe listOf(HelpCenterGuideAction.Command("blokbank"))
    }

    "every current command and guide link belongs to an authored player topic" {
        val topics = HelpCenterGuideCatalog.topics
        topics.map { it.id }.toSet().size shouldBe topics.size
        topics.map { it.category }.toSet() shouldBe HelpCenterCategory.entries.toSet()
        topics.flatMap { it.coveredCommands }.toSet() shouldBe HelpCenterController.catalogCommandIds
        val root = Files.createTempDirectory("help-guide-catalog")
        try {
            ConfigManager.clear()
            val settings = HelpCenterConfig.load(root).snapshot()
            topics.forEach { topic ->
                // Bundled text and portable defaults describe the same public feature.
                settings.guide(topic.id) shouldBe topic.defaults
                topic.actions.forEach { action ->
                    when (action) {
                        is HelpCenterGuideAction.Command -> (action.id in HelpCenterController.catalogCommandIds) shouldBe true
                        is HelpCenterGuideAction.Topic -> (action.id in HelpCenterGuideCatalog.byId) shouldBe true
                        is HelpCenterGuideAction.Page -> settings.text(action.labelKey).isNotBlank() shouldBe true
                        is HelpCenterGuideAction.Place -> settings.text("place-${action.warp.id}-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.GardenBook -> settings.text("guide-garden-book-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.FishingAtlas -> settings.text("guide-fishing-atlas-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.FarmingShop -> settings.text("guide-farming-shop-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.MateoOrders -> settings.text("guide-mateo-orders-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.FurnitureRecipes -> settings.text("guide-furniture-recipes-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.IgnoreSettings -> settings.text("ignore-label").isNotBlank() shouldBe true
                    }
                }
            }
            val entries = HelpCenterGuideCatalog.searchEntries(settings)
            entries.map { it.action }.toSet() shouldBe topics.map { HelpCenterSearchAction.OpenGuide(it.id) }.toSet()
            entries.all { it.command == null } shouldBe true
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "existing fishing guides migrate to short fallback text while local wording survives reload" {
        val root = Files.createTempDirectory("help-fishing")
        try {
            ConfigManager.clear()
            val fresh = HelpCenterConfig.load(root).snapshot().guide("fishing")
            val previous = """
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
            """.trimIndent()
            for (custom in listOf(false, true)) {
                val saved = ConfigManager.ofModule(root, "help-center.yml")
                saved.setString("guides.fishing.description", "Возьмите обычную удочку. Оставьте место для улова.")
                saved.setString("guides.fishing.body", if (custom) "Наши места ловли." else previous)
                saved.saveStrict()
                ConfigManager.clear()
                HelpCenterConfig.load(root)
                ConfigManager.clear()
                val reloaded = HelpCenterConfig(ConfigManager.ofModule(root, "help-center.yml")).snapshot()
                reloaded.guide("fishing") shouldBe if (custom) fresh.copy(body = "Наши места ловли.") else fresh
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "persisted skills text is refreshed without replacing local explanations" {
        val root = Files.createTempDirectory("help-skills")
        try {
            ConfigManager.clear()
            val fresh = HelpCenterConfig.load(root).snapshot()
            val saved = ConfigManager.ofModule(root, "help-center.yml")
            saved.setString("commands.skills.description", "Навыки и их развитие")
            saved.setString("commands.skills.keywords", "auraskills способности развитие")
            saved.setString("text.my-skills-tooltip", "<#e6fff3>Открыть навыки и их развитие.")
            saved.setString("guides.skills.description", "Развивать способности обычными игровыми действиями.")
            saved.setString("guides.skills.body", "Откройте навыки и выберите интересующий. Меню показывает уровень, прогресс и связанные способности. " +
                "Выполняйте действия этого навыка, чтобы продвигаться дальше.\n\n" +
                "Навык, профессия и ранг развиваются отдельно. Их условия и эффекты смотрите в соответствующих разделах.")
            saved.setString("guides.skills.keywords", "навыки auraskills skills способности умения прокачка опыт уровень")
            saved.setString("guides.skills.title", "Мои навыки")
            saved.saveStrict()
            ConfigManager.clear()
            HelpCenterConfig.load(root)
            ConfigManager.clear()
            val updated = HelpCenterConfig(ConfigManager.ofModule(root, "help-center.yml")).snapshot()
            updated.command("skills") shouldBe fresh.command("skills")
            updated.text("my-skills-tooltip") shouldBe fresh.text("my-skills-tooltip")
            updated.guide("skills") shouldBe fresh.guide("skills").copy(title = "Мои навыки")
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "skills guide updates each old default independently and preserves local edits on disk" {
        val root = Files.createTempDirectory("help-skills-points")
        try {
            ConfigManager.clear()
            val fresh = HelpCenterConfig.load(root).snapshot().guide("skills")
            val previous = fresh.copy(
                description = "У каждого навыка свои знания. Запас силы общий.",
                body = """
                Выполняйте действия из описания навыка. Например, добывайте руду киркой.
                За каждый новый уровень вы получаете <color:#c4abff>знания</color> этого навыка.

                Развивая навыки, вы повышаете <color:#c4abff>общий уровень</color>. С ним растёт запас <color:#c4abff>силы</color>.
                Каждый уровень способности занимает часть силы.

                В <color:#c4abff>/skills</color> выберите навык. Откройте нужную способность.
                Проверьте, хватает ли знаний и свободной силы.
                Нажмите <color:#9bd48d>«Изучить способность»</color>.
                """.trimIndent(),
                keywords = "навыки способности умения знания свободная сила прокачка опыт общий уровень изучить улучшить skills stats adapt",
            )
            val released = previous.copy(
                description = "Очки навыков общие. У каждого навыка свои знания.",
                body = """
                Занятия указаны в описании навыка. Бег и прыжки развивают <color:#c4abff>Ловкость</color>.
                Опыт начисляется сам с небольшой задержкой. В креативе его нет.

                Новый уровень навыка даёт <color:#f4d87a>знания этого навыка</color> и <color:#c4abff>опыт персонажа</color>.
                Этот опыт повышает <color:#c4abff>уровень персонажа</color> и даёт <color:#f4d87a>очки навыков</color>.

                В <color:#c4abff>/skills</color> выберите навык. Откройте нужную способность.
                На каждый её уровень уходит <color:#f4d87a>1 очко</color> и указанное число знаний.
                Нажмите <color:#9bd48d>«Изучить способность»</color>.
                """.trimIndent(),
                keywords = "навыки способности умения знания свободная сила прокачка опыт общий уровень изучить улучшить skills stats adapt очки навыков знания навыка уровень персонажа опыт персонажа ловкость бег прыжки auraskills",
            )
            fun migrated(guide: HelpCenterGuideText): HelpCenterGuideText {
                val saved = ConfigManager.ofModule(root, "help-center.yml")
                saved.setString("guides.skills.description", guide.description)
                saved.setString("guides.skills.body", guide.body)
                saved.setString("guides.skills.keywords", guide.keywords)
                saved.saveStrict()
                ConfigManager.clear()
                HelpCenterConfig.load(root)
                ConfigManager.clear()
                return HelpCenterConfig(ConfigManager.ofModule(root, "help-center.yml")).snapshot().guide("skills")
            }

            for (old in listOf(previous, released)) {
                migrated(old) shouldBe fresh
                val localBody = old.body + "\n\nЛокальное пояснение."
                migrated(old.copy(body = localBody)) shouldBe fresh.copy(body = localBody)
                val local = old.copy(description = "Навыки нашего мира.", keywords = "обучение в городе")
                migrated(local) shouldBe local.copy(body = fresh.body)
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "only shipped ignore instructions migrate to the world visibility PvP rule" {
        val root = Files.createTempDirectory("help-ignore-pvp")
        try {
            ConfigManager.clear()
            val old = mapOf(
                "text.ignore-player-body" to "<#ffffff>○ Видно    <#9bd48d>✔ Скрыто для вас<newline><#e8dfd2>Чат включает сообщения о входе и выходе.<newline>Игнор не скрывает вас и не защищает от урона.",
                "text.ignore-all-body" to "<#f4bd6a>Сейчас вы игнорируете всех игроков.<newline><#e8dfd2>Отключите общий игнор, чтобы снова действовали<newline>настройки для отдельных игроков.",
                "guides.messages.body" to """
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
            fun savePrevious(suffix: String = "") {
                val source = ConfigManager.ofModule(root, "help-center.yml")
                old.forEach { (key, value) -> source.setString(key, value + suffix) }
                source.saveStrict()
                ConfigManager.clear()
            }

            val fresh = HelpCenterConfig.load(root).snapshot()
            savePrevious()
            val updated = HelpCenterConfig.load(root).snapshot()
            updated.text("ignore-player-body") shouldBe fresh.text("ignore-player-body")
            updated.text("ignore-all-body") shouldBe fresh.text("ignore-all-body")
            updated.guide("messages") shouldBe fresh.guide("messages")
            ConfigManager.clear()
            val saved = ConfigManager.ofModule(root, "help-center.yml")
            saved.string("text.ignore-player-body") shouldBe fresh.text("ignore-player-body")
            saved.string("text.ignore-all-body") shouldBe fresh.text("ignore-all-body")
            saved.string("guides.messages.body") shouldBe fresh.guide("messages").body

            val suffix = " Местная памятка."
            savePrevious(suffix)
            val authored = HelpCenterConfig(ConfigManager.ofModule(root, "help-center.yml")).snapshot()
            val custom = HelpCenterConfig.load(root).snapshot()
            custom.text("ignore-player-body") shouldBe authored.text("ignore-player-body")
            custom.text("ignore-all-body") shouldBe authored.text("ignore-all-body")
            custom.guide("messages").body shouldBe authored.guide("messages").body
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "persisted chat and backpack help gets the new controls while authored text survives" {
        val root = Files.createTempDirectory("help-backpack-guide-update")
        try {
            ConfigManager.clear()
            val file = root.resolve("help-center.yml")
            Files.writeString(file, """
                guides:
                  messages:
                    description: 'Выбрать канал общения или написать конкретному игроку.'
                    body: |-
                      Локальный чат предназначен для общения рядом, глобальный — для общего общения сети. Текущий канал можно выбрать в настройках.

                      Для личного сообщения найдите игрока и откройте его карточку. Соблюдайте правила общения; сообщения в публичном канале видит не только выбранный собеседник.
                    keywords: 'чат локальный глобальный общий лс личка написать сообщение msg g l'
                  backpack:
                    title: 'Походное снаряжение'
                    description: 'Надеть рюкзак и открыть его содержимое.'
                    body: |-
                      Откройте «Мой профиль» → «Рюкзак» или введите /arc backpack. Здесь можно надеть или снять рюкзак.

                      Чтобы открывать надетый рюкзак прямо во время игры, назначьте ему сочетание в разделе «Горячие клавиши».
                    keywords: 'рюкзак сумка надеть снять открыть вещи вместимость backpack'
            """.trimIndent())
            val defaults = HelpCenterGuideCatalog.byId.getValue("backpack").defaults
            val settings = HelpCenterConfig.load(root).snapshot()
            settings.guide("messages") shouldBe HelpCenterGuideCatalog.byId.getValue("messages").defaults
            settings.guide("backpack") shouldBe defaults.copy(title = "Походное снаряжение")

            ConfigManager.clear()
            val source = ConfigManager.ofModule(root, "help-center.yml")
            source.string("guides.backpack.body") shouldBe defaults.body
            source.setString("guides.messages.body", "Местная памятка о чате.")
            source.setString("guides.backpack.body", "Местная памятка о рюкзаках.")
            source.saveStrict()
            ConfigManager.clear()
            val edited = HelpCenterConfig.load(root).snapshot()
            edited.guide("messages").body shouldBe "Местная памятка о чате."
            edited.guide("backpack").body shouldBe "Местная памятка о рюкзаках."
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "backpack settings replace only unchanged guide fields on disk" {
        val root = Files.createTempDirectory("help-backpack-settings")
        try {
            ConfigManager.clear()
            val previous = HelpCenterGuideText(
                "Рюкзак",
                "Расширьте рюкзак с 9 до 108 ячеек. На последнем уровне четыре страницы по 27.",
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
                "рюкзак рюкзаки сумка рецепт крафт скрафтить сделать надеть снять открыть поставить забрать вещи вместимость улучшить облик скин рюкзака кейсы горячие клавиши arc backpack страницы координаты найти потерял чарм чармы талисман амулет высокий шаг мягкая посадка пловец тихий ход baubles",
            )
            val current = HelpCenterGuideCatalog.byId.getValue("backpack").defaults
            fun checkUpdate(input: HelpCenterGuideText, expected: HelpCenterGuideText) {
                val saved = ConfigManager.ofModule(root, "help-center.yml")
                saved.setString("guides.backpack.title", input.title)
                saved.setString("guides.backpack.description", input.description)
                saved.setString("guides.backpack.body", input.body)
                saved.setString("guides.backpack.keywords", input.keywords)
                saved.saveStrict()
                ConfigManager.clear()
                HelpCenterConfig.load(root).snapshot().guide("backpack") shouldBe expected
                ConfigManager.clear()
                HelpCenterConfig(ConfigManager.ofModule(root, "help-center.yml")).snapshot().guide("backpack") shouldBe expected
            }

            checkUpdate(previous, current)
            val singleShift = current.copy(body = """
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
            """.trimIndent())
            checkUpdate(singleShift, current)
            checkUpdate(singleShift.copy(body = singleShift.body.replace("надеть рюкзак с земли", "забрать рюкзак с земли")), current)
            val custom = singleShift.copy(body = singleShift.body + "\nМестная памятка.")
            checkUpdate(custom, custom)
            val localBody = previous.body + "\nМестная памятка."
            checkUpdate(previous.copy(body = localBody), current.copy(body = localBody))
            val local = previous.copy(
                title = "Походное снаряжение",
                description = previous.description + " Спросите у проводника.",
                keywords = previous.keywords + " поход",
            )
            checkUpdate(local, local.copy(body = current.body))
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "only shipped f4962743 guide bodies change for returning players" {
        val root = Files.createTempDirectory("help-storage-controls-migration")
        try {
            ConfigManager.clear()
            val old = mapOf(
                "backpack" to """
                На верстаке положите сундук в центр, нить над ним и семь кож в остальные ячейки. Возьмите рюкзак в основную руку и нажмите ПКМ в воздухе, чтобы открыть меню снаряжения. Оно также доступно по /arc backpack.

                Shift + ЛКМ в воздухе открывает сначала рюкзак в основной руке, а если там его нет — надетый. С рюкзаком в руке работает и Shift + ПКМ.

                Чтобы поставить рюкзак, нажмите Shift + ПКМ по верхней грани блока. С рюкзаком в руке поставится он, с пустой рукой — надетый.
                ПКМ по рюкзаку откроет его содержимое. Shift + ПКМ наденет его, если слот свободен. Shift + ЛКМ откроет настройки, где можно забрать рюкзак в инвентарь.

                В /arc backpack можно сменить внешний вид, положение и увеличить вместимость с 9 до 18 или 27 ячеек. Для надетого рюкзака можно назначить сочетание в «Горячих клавишах».
                """.trimIndent(),
                "drawers" to """
                <color:#85dfc4>ПКМ</color> — положить стопку из руки. <color:#85dfc4>Двойной ПКМ</color> — все такие предметы.
                <color:#85dfc4>ПКМ пустой рукой</color> — узнать количество и вместимость.
                <color:#85dfc4>ЛКМ</color> — взять один предмет, <color:#85dfc4>в присяде</color> — стопку. Остаток выпадет у ног, если места мало.
                <color:#85dfc4>СКМ</color> по значку выбирает предмет из инвентаря, по корпусу — такую же бочку.

                <color:#85dfc4>ПКМ бочкой</color> по грани бочки или контроллера ставит её вплотную.
                В выживании держите <color:#85dfc4>ЛКМ</color>, чтобы сломать бочку. Первый удар по фасаду берёт предмет, при поломке остальное выпадает. В творческом ломайте сбоку.
                """.trimIndent(),
                "drawer-controller" to """
                Рецепт — <color:#f4bd6a>плавильная печь + редстоуновый компаратор + медный слиток</color>.
                Соедините контроллер и бочки грань к грани. Радиус — <color:#f4bd6a>12 шагов</color> по цепочке в загруженных чанках.

                Положите в отделения образцы для сортировки.
                <color:#85dfc4>ПКМ</color> по фасаду — разложить стопку из руки.
                <color:#85dfc4>Двойной ПКМ</color> — разложить всё подходящее из инвентаря.
                Для загрузки направьте воронку в контроллер, для выгрузки поставьте её под бочкой.
                """.trimIndent(),
            )
            val source = ConfigManager.ofModule(root, "help-center.yml")
            old.forEach { (id, body) -> source.setString("guides.$id.body", body) }
            source.saveStrict()
            ConfigManager.clear()
            val updated = HelpCenterConfig.load(root).snapshot()
            old.keys.forEach { id -> updated.guide(id).body shouldBe HelpCenterGuideCatalog.byId.getValue(id).defaults.body }

            val overrides = ConfigManager.ofModule(root, "help-center.yml")
            old.forEach { (id, body) -> overrides.setString("guides.$id.body", "$body\nМестная памятка.") }
            overrides.saveStrict()
            ConfigManager.clear()
            val kept = HelpCenterConfig.load(root).snapshot()
            old.forEach { (id, body) -> kept.guide(id).body shouldBe "$body\nМестная памятка." }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "warehouse help replaces only unedited ArcDrawers 0.1.8 defaults on disk" {
        val previous = mapOf(
            "drawers.body" to """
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
            "drawer-controller.description" to "Один блок распределяет предметы по бочкам.",
            "drawer-controller.keywords" to "контроллер ящиков шкаф ящик бочка сеть склад сортировка автосортировка разложить воронка загрузка выгрузка автоматизация крафт рецепт компаратор arcdrawers",
            "drawer-controller.body" to """
            Рецепт — <color:#f4bd6a>плавильная печь + редстоуновый компаратор + медный слиток</color>.
            Соедините контроллер и бочки грань к грани. Радиус — <color:#f4bd6a>12 шагов</color> по цепочке в загруженных чанках.
            При наведении только вы видите контур бочек и сводку на лицевой панели контроллера. В сводке видно, сколько бочек подключено и сколько ячеек занято.

            Положите по одному предмету в нужные ячейки, чтобы контроллер знал, куда складывать такие же.
            <color:#85dfc4>ПКМ</color> по фасаду — разложить стопку из руки.
            <color:#85dfc4>Двойной ПКМ</color> — разложить всё подходящее из инвентаря.
            Для загрузки направьте воронку в контроллер, для выгрузки поставьте её под бочкой.
            """.trimIndent(),
            "drawer-upgrades.body" to """
            <color:#f4bd6a>×2</color> — сундук + <color:#f4bd6a>4 железных слитка</color>.
            <color:#f4bd6a>×4</color> — расширение ×2 + <color:#f4bd6a>4 золотых слитка</color>.
            <color:#f4bd6a>×8</color> — расширение ×4 + <color:#f4bd6a>2 алмаза</color>.
            Утилизация — <color:#f4bd6a>ведро лавы + 2 блока обсидиана + огненный порошок</color>.
            <color:#ff6b61>Уничтожает излишки</color> своего вида, когда ячейка заполнена.

            <color:#85dfc4>ПКМ улучшением</color> по фасаду — установить. Более мощное расширение вернёт прежнее.
            <color:#85dfc4>ПКМ пустой рукой в присяде</color> по боку — снять улучшения. Расширение снимается, если всё вмещается без него.
            """.trimIndent(),
        )
        checkDrawerGuideMigration(previous)
    }

    "disk storage help replaces only unedited warehouse defaults on disk" {
        checkDrawerGuideMigration(mapOf(
            "drawer-recipes.description" to "Все 10 рецептов есть в книге верстака. Раскладка любая.",
            "drawer-controller.description" to "Общий склад объединяет доступные вам бочки.",
            "drawer-controller.keywords" to "контроллер ящиков шкаф ящик бочка сеть общий склад сложить похожее печь фасад сортировка автосортировка разложить воронка загрузка выгрузка автоматизация крафт рецепт компаратор arcdrawers",
            "drawer-controller.body" to """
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
        ))
    }

    "feature explanations can be overridden without changing their action authority" {
        val root = Files.createTempDirectory("help-guide-override")
        try {
            ConfigManager.clear()
            Files.writeString(root.resolve("help-center.yml"), """
                guides:
                  auction:
                    title: 'Мои торги'
                    description: 'Посмотреть свои лоты'
                    body: 'Откройте аукцион и посмотрите, какие лоты ещё продаются.'
                    keywords: 'торги лот аукцион'
            """.trimIndent())
            val settings = HelpCenterConfig.load(root).snapshot()
            val entry = HelpCenterGuideCatalog.searchEntries(settings).single { it.id == "guide-auction" }
            entry.label shouldBe "Мои торги"
            entry.action shouldBe HelpCenterSearchAction.OpenGuide("auction")
            HelpCenterGuideCatalog.byId.getValue("auction").actions.first() shouldBe HelpCenterGuideAction.Command("auction")
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }
})

private fun checkDrawerGuideMigration(previous: Map<String, String>) {
    val root = Files.createTempDirectory("help-drawer-warehouse")
    try {
        ConfigManager.clear()
        fun reload(suffix: String): HelpCenterSettings {
            val config = ConfigManager.ofModule(root, "help-center.yml")
            previous.forEach { (key, value) -> config.setString("guides.$key", value + suffix) }
            config.saveStrict()
            ConfigManager.clear()
            return HelpCenterConfig.load(root).snapshot()
        }
        val updated = reload("")
        ConfigManager.clear()
        val source = ConfigManager.ofModule(root, "help-center.yml")
        source.string("guides.drawer-disks.body") shouldBe HelpCenterGuideCatalog.byId.getValue("drawer-disks").defaults.body
        val persisted = HelpCenterConfig(source).snapshot()
        for (id in previous.keys.map { it.substringBefore('.') }.toSet() + "drawer-disks") {
            updated.guide(id) shouldBe HelpCenterGuideCatalog.byId.getValue(id).defaults
            persisted.guide(id) shouldBe updated.guide(id)
        }

        val suffix = " Местная памятка."
        reload(suffix)
        val authored = ConfigManager.ofModule(root, "help-center.yml")
        previous.forEach { (key, value) -> authored.string("guides.$key") shouldBe value + suffix }
    } finally {
        ConfigManager.clear()
        root.toFile().deleteRecursively()
    }
}

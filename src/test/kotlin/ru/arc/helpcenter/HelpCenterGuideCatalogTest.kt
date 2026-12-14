package ru.arc.helpcenter

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import ru.arc.config.ConfigManager
import java.nio.file.Files

class HelpCenterGuideCatalogTest : StringSpec({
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
                        HelpCenterGuideAction.GardenBook -> settings.text("guide-garden-book-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.FarmingShop -> settings.text("guide-farming-shop-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.MateoOrders -> settings.text("guide-mateo-orders-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.FurnitureRecipes -> settings.text("guide-furniture-recipes-label").isNotBlank() shouldBe true
                        HelpCenterGuideAction.SlimefunMenu -> Unit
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

    "persisted bundled backpack help gets the new controls while authored text survives" {
        val root = Files.createTempDirectory("help-backpack-guide-update")
        try {
            ConfigManager.clear()
            val file = root.resolve("help-center.yml")
            Files.writeString(file, """
                guides:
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
            settings.guide("backpack") shouldBe defaults.copy(title = "Походное снаряжение")
            Files.readString(file).contains("по куску") shouldBe true

            val source = ConfigManager.ofModule(root, "help-center.yml")
            source.setString("guides.backpack.body", "Местная памятка о рюкзаках.")
            source.saveStrict()
            ConfigManager.clear()
            HelpCenterConfig.load(root).snapshot().guide("backpack").body shouldBe "Местная памятка о рюкзаках."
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

    "feature explanations can be overridden without changing their action authority" {
        val root = Files.createTempDirectory("help-guide-override")
        try {
            ConfigManager.clear()
            Files.writeString(root.resolve("help-center.yml"), """
                guides:
                  bank:
                    title: 'Личный счёт'
                    description: 'Проверить банковский баланс'
                    body: 'Откройте банк и выберите доступную операцию.'
                    keywords: 'счёт накопления банк'
            """.trimIndent())
            val settings = HelpCenterConfig.load(root).snapshot()
            val entry = HelpCenterGuideCatalog.searchEntries(settings).single { it.id == "guide-bank" }
            entry.label shouldBe "Личный счёт"
            entry.action shouldBe HelpCenterSearchAction.OpenGuide("bank")
            HelpCenterGuideCatalog.byId.getValue("bank").actions.first() shouldBe HelpCenterGuideAction.Command("bank")
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }
})

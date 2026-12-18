package ru.arc.helpcenter

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import ru.arc.config.ConfigManager
import java.nio.file.Files

class HelpCenterLocalSearchTest : StringSpec({
    "bundled player vocabulary stays available in LOCAL search without an AI call" {
        val directory = Files.createTempDirectory("help-local-search")
        try {
            ConfigManager.clear()
            val settings = HelpCenterConfig.load(directory).snapshot()
            val catalog = HelpCenterConfig.COMMANDS.keys.map { id ->
                val text = settings.command(id)
                HelpCenterSearchEntry(id, text.label, text.description, text.keywords, HelpCenterSearchAction.OpenPage(HelpCenterPage.ROOT))
            } + HelpCenterConfig.INTENTS.keys.map { id ->
                val text = settings.intent(id)
                HelpCenterSearchEntry(id, text.label, text.description, text.keywords, HelpCenterSearchAction.OpenPage(HelpCenterPage.ROOT))
            }
            settings.searchAi.enabled shouldBe false
            HelpCenterSearchService(settings.searchAi, complete = { _, _, _, _ -> error("LOCAL search must not call AI") }).use { service ->
                fun search(query: String): List<String> {
                    val result = service.search(catalog, query, 32).join()
                    result.mode shouldBe HelpCenterSearchMode.LOCAL
                    return result.entries.map { it.id }
                }

                search("кедровый двор").first() shouldBe "farms"
                search("лесопилка").first() shouldBe "farms"
                for (query in listOf("быстрая продажа", "/sell", "автопродажа", "autosell")) {
                    search(query).first() shouldBe "resource-contracts"
                }
                search("заказы по предмету").first() shouldBe "contracts-hand"
                search("заработок") shouldContainAll listOf("jobs")
                search("заработать") shouldContainAll listOf("jobs", "goals")
                search("деньги") shouldContainAll listOf("jobs", "my", "resource-contracts")
                search("подработки").contains("dungeons") shouldBe false
                search("/op") shouldBe emptyList()
            }

            val retired = Regex("банк|bank|слайм ?фан|slime ?fun|tangled ?maze", RegexOption.IGNORE_CASE)
            (catalog + HelpCenterGuideCatalog.searchEntries(settings)).none {
                retired.containsMatchIn("${it.id} ${it.label} ${it.description} ${it.keywords}")
            } shouldBe true
        } finally {
            ConfigManager.clear()
            directory.toFile().deleteRecursively()
        }
    }

    "a title phrase ranks above the same phrase in other entries' descriptions" {
        val mention = HelpCenterSearchEntry(
            "a-related", "Управление приватом", "Настройте сообщение при входе", "",
            HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT),
        )
        val guide = HelpCenterSearchEntry(
            "guide-join", "Сообщение при входе и выходе", "Выберите фразы", "",
            HelpCenterSearchAction.OpenGuide("join-messages"),
        )
        HelpCenterPlanner.search(listOf(mention, guide), "сообщение  при входе", 2)
            .shouldContainExactly(guide, mention)
    }

    "joined and split configured names outrank a partial matching word" {
        val generic = HelpCenterSearchEntry(
            "sky", "Небо Sky", "Открытое небо", "скай", HelpCenterSearchAction.OpenPage(HelpCenterPage.ROOT),
        )
        val islands = HelpCenterSearchEntry(
            "skyblock", "Острова", "Создать остров", "skyblock скайблок", HelpCenterSearchAction.OpenPage(HelpCenterPage.TECHNOLOGY),
        )
        val catalog = listOf(generic, islands)
        listOf("скай блок", "скайблок", "sky block", "skyblock", "хочу скай блок").forEach { query ->
            HelpCenterPlanner.search(catalog, query, 8).first().id shouldBe "skyblock"
        }
        val split = islands.copy(keywords = "sky block скай блок")
        HelpCenterPlanner.search(listOf(generic, split), "скайблок", 8).first().id shouldBe "skyblock"
    }

})

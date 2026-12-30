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
                search("что я могу продать?").first() shouldBe "contracts-inventory"
                search("вещи из инвентаря").first() shouldBe "contracts-inventory"
                search("книга заказов").first() shouldBe "resource-contracts"
                search("заказы по предмету").first() shouldBe "contracts-hand"
                search("заработок") shouldContainAll listOf("jobs")
                search("заработать") shouldContainAll listOf("jobs", "goals")
                search("деньги") shouldContainAll listOf("jobs", "my", "resource-contracts")
                search("подработки").contains("dungeons") shouldBe false
                for (query in listOf("банк", "БлокБанк", "/blokbank", "вклад", "крипта", "кредит")) {
                    search(query).first() shouldBe "blokbank"
                }
                search("/op") shouldBe emptyList()
            }

            val entries = catalog + HelpCenterGuideCatalog.searchEntries(settings)
            fun HelpCenterSearchEntry.matches(term: Regex) =
                term.containsMatchIn("$id $label $description $keywords")

            // Only the new bank owns this vocabulary. Keep the retired routes out of search.
            val bank = Regex("банк|bank", RegexOption.IGNORE_CASE)
            entries.filter { it.matches(bank) }.map { it.id } shouldContainExactly listOf("blokbank", "guide-blokbank")
            val retired = Regex("tangled ?maze", RegexOption.IGNORE_CASE)
            entries.none { it.matches(retired) } shouldBe true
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
            "auto", "Авто Auto", "Машина", "авто", HelpCenterSearchAction.OpenPage(HelpCenterPage.ROOT),
        )
        val autosell = HelpCenterSearchEntry(
            "autosell", "Торговля", "Продать предмет", "autosell автопродажа", HelpCenterSearchAction.OpenPage(HelpCenterPage.TECHNOLOGY),
        )
        val catalog = listOf(generic, autosell)
        listOf("авто продажа", "автопродажа", "auto sell", "autosell", "хочу авто продажа").forEach { query ->
            HelpCenterPlanner.search(catalog, query, 8).first().id shouldBe "autosell"
        }
        val split = autosell.copy(keywords = "auto sell авто продажа")
        HelpCenterPlanner.search(listOf(generic, split), "автопродажа", 8).first().id shouldBe "autosell"
    }

})

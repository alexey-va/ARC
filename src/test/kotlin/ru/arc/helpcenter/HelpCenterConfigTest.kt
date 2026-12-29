package ru.arc.helpcenter

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldNot
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.contain
import io.kotest.assertions.withClue
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.config.ConfigManager
import java.nio.file.Files
import java.util.UUID

class HelpCenterConfigTest : StringSpec({
    "feature names migrate together and leave a server's own titles intact" {
        val root = Files.createTempDirectory("arc-help-feature-names")
        try {
            val file = Files.createDirectories(root.resolve("modules")).resolve("help-center.yml")
            for (custom in listOf(false, true)) {
                fun source(value: String) = if (custom) "Название сервера" else value
                Files.writeString(file, """
                    text:
                      highlights-drawers-label: '${source("<#f4d87a>Шкафы для хранения ›")}'
                      highlights-furniture-label: '${source("<color:#ffb277>Мебель и ткани ›")}'
                      highlights-pylon-label: '${source("<color:#85dfc4>Исследования Pylon ›")}'
                      highlights-tooltip: '${source("<color:#e8dfd2>Путевые якоря, рюкзаки и шкафы.<newline>Зачарования, маунты и рабочие смены.<newline>Мебель, огород, рыбалка и Pylon.")}'
                    guides:
                      furniture:
                        title: '${source("Мебель и ткани")}'
                      drawers:
                        title: '${source("Шкафы для хранения")}'
                    intents:
                      pylon:
                        label: '${source("Исследования Pylon")}'
                      highlights:
                        description: '${source("Путевые якоря, рюкзаки, шкафы, зачарования, маунты, рабочие смены, мебель, огород, рыбалка и Pylon.")}'
                """.trimIndent())
                repeat(2) {
                    ConfigManager.clear()
                    val view = HelpCenterConfig.load(root).snapshot()
                    for ((id, title) in mapOf("drawers" to "Шкафы", "furniture" to "Мебель", "pylon" to "Завод")) {
                        view.text("highlights-$id-label").substringAfter('>') shouldBe source("$title ›")
                        (if (id == "pylon") view.intent(id).label else view.guide(id).title) shouldBe source(title)
                    }
                    view.text("highlights-tooltip").endsWith(source("рыбалка и завод.")) shouldBe true
                    view.intent("highlights").description.endsWith(source("рыбалка и завод.")) shouldBe true
                }
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "existing menus gain Pylon without replacing a server's own highlights" {
        val root = Files.createTempDirectory("arc-help-center-pylon")
        try {
            val modules = Files.createDirectories(root.resolve("modules"))
            val file = modules.resolve("help-center.yml")
            for (custom in listOf(false, true)) {
                val tooltip = if (custom) "Наши особенности" else
                    "<color:#e8dfd2>Путевые якоря, рюкзаки и шкафы.<newline>Зачарования, маунты и рабочие смены.<newline>Мебель, огород и рыбалка."
                val description = if (custom) "Описание сервера" else
                    "Путевые якоря, рюкзаки, шкафы, зачарования, маунты, рабочие смены, мебель, огород и рыбалка."
                val pylon = if (custom) "Наши исследования" else "Как сделать лупу, заработать очки и открыть предметы на Survival."
                Files.writeString(file, """
                    text:
                      highlights-tooltip: '$tooltip'
                    intents:
                      highlights:
                        description: '$description'
                      pylon:
                        description: '$pylon'
                """.trimIndent())
                repeat(2) {
                    ConfigManager.clear()
                    val settings = HelpCenterConfig.load(root).snapshot()
                    settings.text("highlights-pylon-label").contains("Завод") shouldBe true
                    settings.intent("pylon").keywords.contains("пилон") shouldBe true
                    if (custom) {
                        settings.text("highlights-tooltip") shouldBe tooltip
                        settings.intent("highlights").description shouldBe description
                        settings.intent("pylon").description shouldBe pylon
                    } else {
                        settings.text("highlights-tooltip").contains("завод") shouldBe true
                        settings.intent("highlights").description.contains("завод") shouldBe true
                        settings.intent("pylon").description shouldBe HelpCenterConfig.INTENTS.getValue("pylon").description
                    }
                }
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "bundled help center is enabled and keeps player-facing text in yaml" {
        val root = Files.createTempDirectory("arc-help-center-config")
        try {
            ConfigManager.clear()
            val settings = HelpCenterConfig.load(root).snapshot()

            settings.enabled shouldBe true
            settings.decorationFont shouldBe ""
            settings.maxHomes shouldBe 12
            settings.maxSearchResults shouldBe 8
            settings.searchAi.enabled shouldBe false
            settings.searchAi.model shouldBe "google/gemini-2.5-flash-lite"
            settings.searchAi.maxOutputTokens shouldBe 128
            settings.searchAi.enabledPlayerUuids shouldBe emptySet()
            settings.text("root-title").contains("Главное меню") shouldBe true
            settings.text("now-title").contains("Мой профиль") shouldBe true
            val aliases = settings::text
            resolveHelpCenterWorldLabel(HelpCenterWorldKind.VANILLA, "world", aliases) shouldBe "Ванильный мир"
            resolveHelpCenterWorldLabel(HelpCenterWorldKind.OTHER, "world_nether", aliases) shouldBe "Нижний мир"
            resolveHelpCenterWorldLabel(HelpCenterWorldKind.OTHER, "ag", aliases) shouldBe "Гильдия приключений"
            resolveHelpCenterWorldLabel(HelpCenterWorldKind.OTHER, "unknown_internal_name", aliases) shouldBe "Другой мир"
            val profileBodies = listOf(
                settings.text("now-identity"),
                settings.text("now-progress"),
                settings.text("now-location"),
            )
            profileBodies shouldHaveSize 3
            profileBodies.joinToString().contains("<balance>") shouldBe true
            val renderedProfile = renderedProfileLines(profileBodies)
            renderedProfile shouldBe listOf(
                "ArchitectureMax", "Ранг: Следопыт", "Баланс: 8 000 000💰", "Жетоны: 125",
                "Дома: 3/8 · Приваты: 2 (47 чанков)",
                "Мир: Ванильный мир",
                "Координаты: -1842, 71, 3260", "Чат: локальный",
            )
            renderedProfile.forEach { line ->
                line shouldNot contain(Regex(" {3,}"))
            }
            profileBodies.joinToString() shouldNot contain("#f0a9c6")
            listOf(
                "root-body",
                "my-label",
                "commands-label",
                "my-identity",
                "my-rank-label",
                "my-skills-label",
                "rules-label",
                "category-progress-label",
            ).map(settings::text).joinToString() shouldNot contain("#b68cff")
            profileBodies.forEach { source -> MiniMessage.miniMessage().deserialize(source).containsBold() shouldBe false }
            listOf(
                "my-label",
                "guide-label",
                "commands-label",
                "travel-label",
                "privat-label",
                "main-menu-label",
                "my-homes-label",
                "my-lands-label",
                "my-rank-label",
                "my-jobs-label",
                "my-quests-label",
                "my-skills-label",
                "now-title",
                "now-label",
                "players-label",
                "players-search-label",
                "player-label",
                "category-activities-label",
                "category-technology-label",
                "category-settings-label",
            ).forEach { key ->
                MiniMessage.miniMessage().deserialize(settings.text(key)).containsBold() shouldBe false
            }
            settings.text("travel-body").contains("случайная телепортация", ignoreCase = true) shouldBe true
            settings.text("commands-label").contains("✧") shouldBe false
            settings.text("category-settings-label").contains("☷") shouldBe false
            settings.text("category-trade-body").contains("итоговую сумму") shouldBe true
            settings.action("rtp-vanilla") shouldBe "arc rtp vanilla"
            settings.action("rtp-mining") shouldBe "arc rtp mining"
            settings.action("rtp-biomes") shouldBe "arc rtp survival"
            settings.action("quest-display") shouldBe "rank quest-display"
            PlainTextComponentSerializer.plainText().serialize(
                MiniMessage.miniMessage().deserialize(settings.text("settings-quest-display-label")),
            ) shouldBe "Отображение квестов ›"
            settings.text("travel-title").contains("Дома и телепорты") shouldBe true
            settings.text("guide-body").contains("Мир строительства") shouldBe false
            settings.command("privat").label.contains("Приват") shouldBe true
            settings.command("privat").keywords.contains("посел") shouldBe true
            settings.command("dungeons").label.contains("Данжи") shouldBe true
            settings.command("skills").label.contains("Навыки") shouldBe true
            settings.command("vanilla").label.contains("Выживание") shouldBe true
            settings.command("biomes").label.contains("новых биомов") shouldBe true
            settings.command("vote").description.contains("голос", ignoreCase = true) shouldBe true
            settings.command("chat-global").description.contains("глобаль", ignoreCase = true) shouldBe true
            settings.command("chat-local").description.contains("локаль", ignoreCase = true) shouldBe true
            runCatching { settings.command("notes") }.isFailure shouldBe true
            runCatching { settings.command("donate") }.isFailure shouldBe true
            runCatching { settings.command("build") }.isFailure shouldBe true
            settings.intent("land-delete").keywords.contains("удал") shouldBe true

            listOf(
                "kit-label",
                "search-label",
                "home-label",
                "create-home-label",
                "home-teleport-label",
                "home-relocate-label",
                "warps-label",
                "spawn-label",
                "rtp-label",
                "back-command-label",
                "stuck-label",
                "vanilla-label",
                "mining-label",
                "biomes-label",
                "public-homes-label",
                "command-vote-label",
                "command-chat-global-label",
                "command-chat-local-label",
            ).forEach { key ->
                MiniMessage.miniMessage().deserialize(settings.text(key)).containsBold() shouldBe false
            }
            // Section colors encode topic; utility actions remain together at the end.
            mapOf(
                "now-label" to 0x86dcf1,
                "players-label" to 0xf3a2c9,
                "travel-label" to 0x91c4ff,
                "privat-label" to 0xa3de92,
                "category-activities-label" to 0xffb277,
                "category-progress-label" to 0xc4abff,
                "category-trade-label" to 0xf4d87a,
                "category-technology-label" to 0x85dfc4,
                "commands-label" to 0xf3a2c9,
                "category-settings-label" to 0x86dcf1,
            ).forEach { (key, color) ->
                withClue(key) {
                    val component = MiniMessage.miniMessage().deserialize(settings.text(key))
                    val label = component
                    label.color()?.value() shouldBe color
                }
            }
            MiniMessage.miniMessage().deserialize(settings.text("root-title")).color()?.value() shouldBe 0x86dcf1
            MiniMessage.miniMessage().deserialize(settings.text("pay-confirm-label")).color()?.value() shouldBe 0x2bba43
            MiniMessage.miniMessage().deserialize(settings.text("home-delete-confirm")).color()?.value() shouldBe 0xff6b61
            MiniMessage.miniMessage().deserialize(settings.text("back-label")).color()?.value() shouldBe 0xffffff
            MiniMessage.miniMessage().deserialize(settings.text("setting-chat-current")).color()?.value() shouldBe 0xe5ba73
            settings.text("back-command-label").contains("прежнее место", ignoreCase = true) shouldBe true
            listOf(
                "requests-short-label",
                "context-short-label",
                "goals-short-label",
                "context-item-label",
                "action-run-label",
            ).forEach { key ->
                MiniMessage.miniMessage().deserialize(settings.text(key)).containsBold() shouldBe false
            }
            settings.text("requests-body") shouldNot contain("Iris")
            settings.text("requests-body") shouldNot contain("<hint>")
            settings.text("requests-body") shouldNot contain("Первый дом")
            settings.text("context-body") shouldNot contain("Iris")
            settings.text("help-body").contains("первые шаги", ignoreCase = true) shouldBe true
            settings.text("diagnostic-body").contains("<facts>") shouldBe true
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "parses typed player AI exceptions while keeping global AI disabled" {
        val root = Files.createTempDirectory("arc-help-center-ai-players")
        try {
            val modules = Files.createDirectories(root.resolve("modules"))
            Files.writeString(modules.resolve("help-center.yml"), """
                search:
                  ai:
                    enabled: false
                    enabled-player-uuids:
                      - ' 12345678-1234-1234-1234-123456789ABC '
                      - '00000000-0000-0000-0000-000000000002'
            """.trimIndent())
            ConfigManager.clear()
            val settings = HelpCenterConfig.load(root).snapshot()
            settings.searchAi.enabled shouldBe false
            settings.searchAi.enabledPlayerUuids shouldBe setOf(
                UUID.fromString("12345678-1234-1234-1234-123456789abc"),
                UUID.fromString("00000000-0000-0000-0000-000000000002"),
            )
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "rejects malformed or abbreviated player AI UUIDs" {
        listOf("not-a-uuid", "1-1-1-1-1", "").forEach { invalid ->
            val root = Files.createTempDirectory("arc-help-center-invalid-ai-player")
            try {
                val modules = Files.createDirectories(root.resolve("modules"))
                Files.writeString(modules.resolve("help-center.yml"), "search:\n  ai:\n    enabled-player-uuids: ['$invalid']\n")
                ConfigManager.clear()
                runCatching { HelpCenterConfig.load(root).snapshot() }.isFailure shouldBe true
            } finally {
                ConfigManager.clear()
                root.toFile().deleteRecursively()
            }
        }
    }

    "rejects unbounded dynamic lists" {
        val root = Files.createTempDirectory("arc-help-center-invalid")
        try {
            val modules = Files.createDirectories(root.resolve("modules"))
            Files.writeString(
                modules.resolve("help-center.yml"),
                "limits:\n  max-homes: 200\n  max-search-results: 200\n",
            )
            ConfigManager.clear()

            runCatching { HelpCenterConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }
})

private fun renderedProfileLines(source: List<String>): List<String> {
    val placeholders = TagResolver.resolver(
        mapOf(
            "player" to "ArchitectureMax",
            "server" to "survival",
            "rank" to "Следопыт",
            "balance" to "8 000 000",
            "tokens" to "125",
            "homes" to "3",
            "max_homes" to "8",
            "lands" to "2",
            "claimed_chunks" to "47",
            "world" to "Ванильный мир",
            "x" to "-1842",
            "y" to "71",
            "z" to "3260",
            "online" to "27",
            "chat" to "локальный",
        ).map { (key, value) -> Placeholder.unparsed(key, value) },
    )
    val plain = PlainTextComponentSerializer.plainText()
    return source
        .flatMap { plain.serialize(MiniMessage.miniMessage().deserialize(it, placeholders)).lines() }
        .filter(String::isNotBlank)
}

private fun Component.containsBold(): Boolean =
    decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE || children().any(Component::containsBold)

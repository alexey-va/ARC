package ru.arc.landsui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.assertions.withClue
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.config.ConfigManager
import java.nio.file.Files

class LandsUiConfigTest : StringSpec({
    "older map legends do not restore the double scale or overwrite a custom status" {
        val root = Files.createTempDirectory("arc-lands-ui-map")
        try {
            val modules = Files.createDirectories(root.resolve("modules"))
            Files.writeString(modules.resolve("lands-ui.yml"), """
                text:
                  territory-map-legend: 'Old vertical legend'
                  territory-map-legend-close: '2×2 = 1 чанк'
                  territory-map-border: '<you>  На границе'
            """.trimIndent())
            ConfigManager.clear()
            val settings = LandsUiConfig.load(root).snapshot()
            settings.text("territory-map-border") shouldBe "<you>  На границе"
            settings.text("territory-map-scale") shouldBe LandsUiConfig.defaults().text("territory-map-scale")
            settings.text("territory-map-key") shouldBe LandsUiConfig.defaults().text("territory-map-key")
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "bundled dialog is enabled and explains explicit settlement selection" {
        val root = Files.createTempDirectory("arc-lands-ui-config")
        try {
            ConfigManager.clear()
            val settings = LandsUiConfig.load(root).snapshot()

            settings.enabled shouldBe true
            settings.commandShortcutsEnabled shouldBe false
            settings.maxListedPlayers shouldBe 12
            fun plain(key: String) = PlainTextComponentSerializer.plainText()
                .serialize(MiniMessage.miniMessage().deserialize(settings.text(key)))
            plain("root-body").contains("Новый приват: на свободной земле нажми «Создать поселение».") shouldBe true
            plain("root-body").contains("Выбрать для расширения") shouldBe true
            plain("root-body").contains("/lands ") shouldBe false
            plain("table-settlements-label") shouldBe "Поселения"
            plain("table-protected-label") shouldBe "Под защитой"
            plain("root-title") shouldBe "Приваты"
            plain("panel-claim") shouldBe "Заприватить"
            plain("panel-members") shouldBe "Участники"
            plain("guide-expand-body").contains("«Заприватить»") shouldBe true
            settings.text("guide-commands-body").contains("«Участники»") shouldBe true
            settings.text("guide-commands-body").contains("/lands ") shouldBe false
            settings.text("guide-body").contains("Выбранное поселение", ignoreCase = true) shouldBe true
            settings.text("guide-body").contains("Открытие карточки сохраняет этот выбор") shouldBe true
            settings.text("page-value").contains("<page> из <pages>") shouldBe true
            settings.text("add-body").contains("ник") shouldBe true
            listOf("guide-body", "guide-expand-body", "region-select-land").forEach { key ->
                withClue(key) {
                    settings.text(key).contains("Выбрать для расширения") shouldBe true
                    settings.text(key).contains("/lands edit") shouldBe false
                }
            }
            mapOf(
                "rules-label" to "<#86dcf1>Разрешения ›",
                "roles-label" to "<#c4a7e7>Роли ›",
                "territory-label" to "<#9bd48d>Территория ›",
                "management-settings-label" to "<#f4d87a>Управление ›",
                "home-claim" to "<#9bd48d>Получить блок привата",
                "spawn-label" to "<#92bed8>ТП на спавн поселения ›",
            ).forEach { (key, label) ->
                withClue(key) {
                    MiniMessage.miniMessage().deserialize(settings.text(key)).compact() shouldBe
                        MiniMessage.miniMessage().deserialize(label).compact()
                }
            }
            settings.text("created-body").contains("первый чанк") shouldBe true
            listOf(
                "land-label",
                "land-selected-label",
                "create-label",
                "guide-label",
                "open-lands-label",
                "members-label",
                "territory-label",
                "rename-label",
                "created-claim-label",
                "created-details-label",
                "add-member-label",
                "member-label",
                "candidate-label",
                "claim-label",
                "unclaim-label",
                "setspawn-label",
                "spawn-label",
                "areas-label",
                "mainblock-label",
                "guide-create-label",
                "guide-expand-label",
                "guide-members-label",
                "guide-commands-label",
                "root-title",
                "details-title",
                "create-title",
                "created-title",
                "members-title",
                "territory-title",
                "mainblock-title",
            ).forEach { key ->
                MiniMessage.miniMessage().deserialize(settings.text(key)).containsBold() shouldBe false
            }
            withClue(settings.text("land-label")) {
                settings.text("land-label").contains("<white>○") shouldBe true
            }
            withClue(settings.text("land-selected-label")) {
                settings.text("land-selected-label").contains("#9bd48d>✔") shouldBe true
            }
            mapOf(
                "table-role-label" to "#9bd48d",
                "table-territory-label" to "#86dcf1",
                "table-members-label" to "#f3a2c9",
                "table-balance-label" to "#f4d87a",
                "table-coins-value" to "#f4bd6a",
            ).forEach { (key, color) ->
                withClue(key) { settings.text(key).contains(color) shouldBe true }
            }
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "enables command shortcuts only when explicitly configured" {
        val root = Files.createTempDirectory("arc-lands-ui-shortcuts")
        try {
            val modules = Files.createDirectories(root.resolve("modules"))
            Files.writeString(modules.resolve("lands-ui.yml"), "command-shortcuts:\n  enabled: true\n")
            ConfigManager.clear()

            LandsUiConfig.load(root).snapshot().commandShortcutsEnabled shouldBe true
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "rejects an unbounded online-player list" {
        val root = Files.createTempDirectory("arc-lands-ui-invalid")
        try {
            val modules = Files.createDirectories(root.resolve("modules"))
            Files.writeString(modules.resolve("lands-ui.yml"), "limits:\n  max-listed-players: 1000\n")
            ConfigManager.clear()

            runCatching { LandsUiConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }
})

private fun Component.containsBold(): Boolean =
    decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE || children().any(Component::containsBold)

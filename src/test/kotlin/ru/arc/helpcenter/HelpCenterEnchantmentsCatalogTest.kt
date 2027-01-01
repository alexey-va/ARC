package ru.arc.helpcenter

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.config.ConfigManager
import java.nio.file.Files

class HelpCenterEnchantmentsCatalogTest : StringSpec({
    "description stays available when AE display lore contains only the enchantment name" {
        val enchantment = HelpCenterEnchantmentsCatalog.fromApiData(
            id = "field_surgeon",
            displayLore = listOf("&aПолевой хирург"),
            description = "&7Сажает семена при обработке земли.",
            maxLevelDescription = "&7На максимальном уровне действие срабатывает чаще.",
            materials = setOf("minecraft:diamond_hoe"),
            group = "SIMPLE",
            maxLevel = 4,
        )

        enchantment.name shouldBe "Полевой хирург"
        enchantment.description shouldBe "Сажает семена при обработке земли."
        enchantment.maxLevelDescription shouldBe "На максимальном уровне действие срабатывает чаще."
        enchantment.maxLevel shouldBe 4
        enchantment.materials shouldBe setOf("DIAMOND_HOE")
    }

    "base AE display name takes precedence over max-level lore and removes group placeholder" {
        val enchantment = HelpCenterEnchantmentsCatalog.fromApiData(
            id = "damage_all",
            displayLore = listOf("Сила IV"),
            description = "Повышает урон.",
            maxLevelDescription = "Повышает урон на максимальном уровне.",
            materials = setOf("DIAMOND_SWORD"),
            group = "UNIQUE",
            maxLevel = 4,
            baseDisplayName = "&a%group-color%Сила",
        )

        enchantment.name shouldBe "Сила"
    }

    "equipment filters separate weapon and tool-specific enchantments" {
        val spearMaterials = listOf(
            "wooden_spear", "stone_spear", "copper_spear", "iron_spear",
            "golden_spear", "diamond_spear", "netherite_spear",
        )
        val entries = listOf(
            enchantment("sword_only", "DIAMOND_SWORD"),
            enchantment("axe_only", "DIAMOND_AXE"),
            enchantment("mace_only", "MACE"),
            enchantment("trident_only", "TRIDENT"),
            enchantment("crossbow_only", "CROSSBOW"),
            enchantment("fishing_only", "FISHING_ROD"),
            enchantment("hoe_only", "DIAMOND_HOE"),
        ) + spearMaterials.map { enchantment(it, "minecraft:$it") }
        val catalog = HelpCenterEnchantmentsCatalog(available = true, entries = entries)

        catalog.search("", HelpCenterEnchantmentsEquipment.SWORD).map { it.id } shouldBe listOf("sword_only")
        catalog.search("", HelpCenterEnchantmentsEquipment.AXE).map { it.id } shouldBe listOf("axe_only")
        catalog.search("", HelpCenterEnchantmentsEquipment.MACE).map { it.id } shouldBe listOf("mace_only")
        catalog.search("", HelpCenterEnchantmentsEquipment.TRIDENT).map { it.id } shouldBe listOf("trident_only")
        catalog.search("", HelpCenterEnchantmentsEquipment.SPEAR).map { it.id } shouldBe spearMaterials.sorted()
        catalog.search("", HelpCenterEnchantmentsEquipment.CROSSBOW).map { it.id } shouldBe listOf("crossbow_only")
        catalog.search("", HelpCenterEnchantmentsEquipment.FISHING_ROD).map { it.id } shouldBe listOf("fishing_only")
        catalog.search("seed", HelpCenterEnchantmentsEquipment.HOE).map { it.id } shouldBe listOf("hoe_only")
        catalog.search("", HelpCenterEnchantmentsEquipment.OTHER) shouldBe emptyList()
    }

    "stock discovery hints update on existing servers while custom copy survives reload" {
        val root = Files.createTempDirectory("arc-enchantments-find-copy")
        try {
            ConfigManager.clear()
            val config = ConfigManager.ofModule(root, "enchantments-guide.yml")
            config.setString("ui.source-world-cache", "<color:#e8dfd2>Ищите <color:#d6a5ff>тайники<color:#e8dfd2> на поверхности.")
            config.setString("ui.acquisition-activities", "<#e8dfd2>Копайте <#d6a5ff>руду<#e8dfd2> или собирайте <#d6a5ff>урожай<#e8dfd2>.<newline>Рядом может появиться шкатулка.<newline><newline>Убивайте <#d6a5ff>монстров<#e8dfd2>.<newline>Мобы из спавнеров не считаются.")
            config.saveStrict()

            ConfigManager.clear()
            val updated = HelpCenterEnchantmentsGuideConfig.load(root).snapshot()
            updated.text("ui.source-world-cache").contains("ПКМ") shouldBe true
            updated.text("ui.acquisition-activities").contains("Сломайте блок") shouldBe true
            val customized = ConfigManager.ofModule(root, "enchantments-guide.yml")
            customized.setString("ui.source-world-cache", "Ищите шкатулки на острове.")
            customized.saveStrict()

            ConfigManager.clear()
            val reloaded = HelpCenterEnchantmentsGuideConfig.load(root).snapshot()
            reloaded.text("ui.source-world-cache") shouldBe "Ищите шкатулки на острове."
            reloaded.text("ui.acquisition-activities").contains("Сломайте блок") shouldBe true
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "bundled guide explains special items and active enchantment routes" {
        val root = Files.createTempDirectory("arc-enchantments-guide")
        try {
            ConfigManager.clear()
            val guide = HelpCenterEnchantmentsGuideConfig.load(root).snapshot()
            val spearLabel = MiniMessage.miniMessage().deserialize(guide.text("ui.equipment-spear"))

            guide.text("ui.title").contains("Зачарования") shouldBe true
            PlainTextComponentSerializer.plainText().serialize(spearLabel) shouldBe "Копья"
            spearLabel.color()?.value() shouldBe 0xffb277
            guide.text("ui.special-black-body").contains("шансом успешного применения этой книги") shouldBe true
            guide.text("ui.special-black-body").contains("ЛКМ") shouldBe true
            guide.text("ui.special-soul-gem-body").contains("/withdrawsouls число") shouldBe true
            guide.text("ui.route-enchanter").contains("случайную книгу выбранной группы") shouldBe true
            HelpCenterEnchantmentGuideTopic.entries.forEach { topic ->
                guide.text(topic.labelKey).isNotBlank() shouldBe true
                guide.text(topic.summaryKey).isNotBlank() shouldBe true
                guide.text(topic.bodyKey).contains("Как использовать") shouldBe true
            }
            guide.text("ui.source-pool-item").contains("<per_roll>") shouldBe true
            guide.text("ui.source-natural-dust").contains("<kill>") shouldBe true
            guide.optionalText("ui.source-scope") shouldBe null
            guide.optionalText("ui.source-pool-source") shouldBe null
            PlainTextComponentSerializer.plainText().serialize(MiniMessage.miniMessage().deserialize(
                guide.text("ui.source-no-drop"),
            )) shouldBe "Способ получения пока не указан."
            PlainTextComponentSerializer.plainText().serialize(MiniMessage.miniMessage().deserialize(
                guide.text("ui.source-unavailable"),
            )) shouldBe "Способы получения пока не удалось загрузить."
            listOf("world-cache", "natural-books", "natural-dust", "denizen-monsters").forEach { source ->
                guide.text("ui.source-$source").contains("<world") shouldBe false
            }
            guide.text("ui.special-orb-tool-body").contains("Для топора нужна сфера оружия") shouldBe true
            guide.text("ui.special-soul-tracker-body").contains("Запас принадлежит предмету") shouldBe true
            guide.text("ui.acquisition-services").lowercase().contains("алхимик") shouldBe true
            listOf(
                guide.text("ui.acquisition-summary"),
                guide.text("ui.route-enchanter"),
                guide.text("ui.route-hunt"),
                guide.text("ui.route-fishing"),
                guide.text("ui.route-caches"),
                guide.text("ui.acquisition-services"),
            ).joinToString(" ").contains("/ecia") shouldBe false
            guide.text("ui.special-title").contains("AE") shouldBe false
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }
})

private fun enchantment(id: String, material: String) = HelpCenterEnchantmentsCatalog.fromApiData(
    id = id,
    displayLore = listOf(id),
    description = "Counts seed actions.",
    maxLevelDescription = "Counts seed actions.",
    materials = setOf(material),
    group = "SIMPLE",
    maxLevel = 1,
)

package ru.arc.itemcatalog

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files

class RewardCatalogModuleConfigTest : StringSpec({
    "case kits accept only supported native sets and cannot combine reward sources" {
        val root = Files.createTempDirectory("arc-case-kit")
        try {
            val document = """
                enabled: true
                categories:
                  case_daily:
                    rolls: 1
                    entries:
                      starter: {kit: gardener, weight: 700}
            """.trimIndent()
            for (kit in RewardCatalogSource.Kit.entries) {
                writeConfig(root, document.replace("gardener", kit.id))
                RewardCatalogModuleConfig.load(root).snapshot().caseEntry("case_daily", "starter")?.second?.source shouldBe kit
            }
            for (invalid in listOf("anything", "gardener, preset: other")) {
                writeConfig(root, document.replace("gardener", invalid))
                runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "drawer backpacks require exactly one explicit, bounded treasure reference" {
        val root = Files.createTempDirectory("arc-drawer-backpack")
        try {
            val document = """
                enabled: true
                categories:
                  case_weekly:
                    rolls: 1
                    entries:
                      arcdrawers_backpack:
                        drawer-backpack: {pool: lootbox_drawers, id: starter_pack}
                        weight: 210
                      other:
                        planned: other
                        weight: 9790
            """.trimIndent()
            writeConfig(root, document)
            val category = RewardCatalogModuleConfig.load(root).snapshot().categories.single()
            val kit = category.entries.first()
            kit.source shouldBe RewardCatalogSource.DrawerBackpack(RewardCatalogSource.Treasure("lootbox_drawers", "starter_pack"))
            category.chance(kit) shouldBe "2,1%"
            for (bad in listOf(document.replace(", id: starter_pack", ""), document.replace("starter_pack}", "starter_pack, amount: 2}"),
                document.replace("weight: 210", "preset: other\n        weight: 210"))) {
                writeConfig(root, bad)
                runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "native crate keys are explicit display outcomes restricted to cases" {
        val root = Files.createTempDirectory("arc-native-crate-key")
        try {
            val document = """
                enabled: true
                categories:
                  case_test:
                    rolls: 1
                    entries:
                      furniture_key:
                        native-crate-key: case_furniture
                        requires: [ExcellentCrates, ItemsAdder]
                        weight: 200
                      other:
                        planned: other
                        requires: [ExcellentCrates]
                        weight: 9800
            """.trimIndent()
            writeConfig(root, document)
            val category = RewardCatalogModuleConfig.load(root).snapshot().categories.single()
            val key = category.entries.first()
            key.source shouldBe RewardCatalogSource.NativeCrateKey("case_furniture")
            key.requires shouldBe listOf("ArcExcellentCrates", "ItemsAdder")
            category.entries.last().requires shouldBe listOf("ExcellentCrates")
            category.chance(key) shouldBe "2%"
            writeConfig(root, document.replace("rolls: 1", "").replace("weight: 200", "").replace("weight: 9800", ""))
            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "tooltip frames are optional and accept namespaced paths without changing the source" {
        val root = Files.createTempDirectory("arc-reward-tooltip")
        try {
            fun document(style: String) = """
                enabled: true
                categories:
                  supplies:
                    entries:
                      scroll:
                        preset: white_scroll
                        $style
            """.trimIndent()
            writeConfig(root, document("tooltip-style: lzblocks:tooltip/rare"))
            val entry = RewardCatalogModuleConfig.load(root).snapshot().categories.single().entries.single()
            entry.tooltipStyle shouldBe "lzblocks:tooltip/rare"
            entry.source shouldBe RewardCatalogSource.Preset("white_scroll")
            writeConfig(root, document(""))
            RewardCatalogModuleConfig.load(root).snapshot().categories.single().entries.single().tooltipStyle shouldBe null
            writeConfig(root, document("tooltip-style: 'broken frame'"))
            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "bundled reward catalogue stays disabled and parses its portable schema" {
        val root = Files.createTempDirectory("arc-reward-catalog-config")
        try {
            val settings = RewardCatalogModuleConfig.load(root).snapshot()
            settings.enabled shouldBe false
            settings.title shouldBe "<gold><bold>Сокровищница наград"
            settings.categories.size shouldBe settings.categories.distinctBy { it.id }.size
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "missing presentation keys use defaults without disabling the catalogue" {
        val root = Files.createTempDirectory("arc-reward-catalog-defaults")
        try {
            writeConfig(root, """
                enabled: true
                categories:
                  common:
                    entries:
                      reward:
                        preset: reward_preset
            """.trimIndent())

            val settings = RewardCatalogModuleConfig.load(root).snapshot()
            settings.enabled shouldBe true
            settings.title shouldBe "<gold><bold>Сокровищница наград"
            settings.categories.single().apply {
                name shouldBe "common"
                description shouldBe emptyList()
                icon shouldBe CatalogIconStyle("CHEST")
                entries.single().description shouldBe emptyList()
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "particle preset sources accept only the fixed grantable entitlements" {
        val root = Files.createTempDirectory("arc-reward-particle-presets")
        try {
            val entries = ParticlePresetEntitlements.IDS.joinToString("\n") { id ->
                "      $id:\n        particle-preset: $id\n        requires: [PlayerParticles, LuckPerms]"
            }
            writeConfig(root, """
                enabled: true
                categories:
                  cosmetics:
                    entries:
            """.trimIndent() + "\n" + entries)

            val configured = RewardCatalogModuleConfig.load(root).snapshot().categories.single().entries
                .associateBy { it.id }
            ParticlePresetEntitlements.IDS.forEach { id ->
                val entry = configured.getValue(id)
                entry.source shouldBe RewardCatalogSource.ParticlePreset(id)
                entry.requires shouldBe listOf("LuckPerms")
            }

            writeConfig(root, """
                enabled: true
                categories:
                  cosmetics:
                    entries:
                      arbitrary:
                        particle-preset: arc_anything
            """.trimIndent())
            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "legacy particle requirement is removed from the weighted rewards that contain a certificate" {
        val root = Files.createTempDirectory("arc-reward-particle-requirements")
        try {
            writeConfig(root, """
                categories:
                  prizes:
                    entries:
                      rainbow: {particle-preset: arc_rainbow}
                      anchors: {travel-anchors: 2}
                      gear: {dungeon-case: loot_case}
                      other: {travel-anchors: 3, requires: [PlayerParticles]}
                  weekly:
                    rolls: 1
                    entries:
                      gift:
                        weight: 420
                        requires: [EliteMobs, PlayerParticles, LuckPerms]
                        choice:
                          - {id: rainbow, category: prizes, entry: rainbow}
                          - {id: anchors, category: prizes, entry: anchors}
                          - {id: gear, category: prizes, entry: gear}
                      map:
                        weight: 200
                        requires: [playerparticles, LuckPerms]
                        personal-map:
                          reward: {category: prizes, entry: rainbow}
                          search: {server: survival, world: survival, radius: 96}
            """.trimIndent())
            val settings = RewardCatalogModuleConfig.load(root).snapshot()
            val weekly = settings.categories.single { it.id == "weekly" }.entries.associateBy { it.id }
            weekly.getValue("gift").requires shouldBe listOf("EliteMobs", "LuckPerms")
            weekly.getValue("gift").weight shouldBe 420
            weekly.getValue("map").requires shouldBe listOf("LuckPerms")
            weekly.getValue("map").weight shouldBe 200
            val other = settings.categories.single { it.id == "prizes" }.entries.single { it.id == "other" }
            other.requires shouldBe listOf("PlayerParticles")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "VeinMiner sources accept only fixed access days without arbitrary permission fields" {
        val root = Files.createTempDirectory("arc-reward-veinminer")
        try {
            fun document(value: String) = """
                enabled: true
                categories:
                  tools:
                    entries:
                      access:
                        veinminer-access: $value
            """.trimIndent()
            listOf(1, 3, 7).forEach { days ->
                writeConfig(root, document(days.toString()))
                RewardCatalogModuleConfig.load(root).snapshot().categories.single().entries.single().source shouldBe
                    RewardCatalogSource.VeinMinerAccess(days)
            }
            listOf("0", "-1", "2", "30", "1.5", "'1'", "{days: 1, permission: '*'}").forEach { value ->
                writeConfig(root, document(value))
                runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "choice source accepts 3..32 unique concrete references and rejects one-option or nested pools" {
        val root = Files.createTempDirectory("arc-reward-choice-config")
        try {
            fun document(optionCount: Int): String {
                val lines = mutableListOf("enabled: true", "categories:", "  prizes:", "    entries:")
                repeat(maxOf(3, optionCount)) { index ->
                    lines += "      reward_$index:"
                    lines += "        travel-anchors: 2"
                }
                lines += listOf(
                    "  weekly:",
                    "    rolls: 1",
                    "    entries:",
                    "      gift:",
                    "        weight: 1",
                    "        choice:",
                )
                repeat(optionCount) { index ->
                    lines += "          - {id: option_$index, category: prizes, entry: reward_$index}"
                }
                return lines.joinToString("\n")
            }

            writeConfig(root, document(12))
            val source = RewardCatalogModuleConfig.load(root).snapshot().categories
                .first { it.id == "weekly" }.entries.single().source as RewardCatalogSource.Choice
            source.options.size shouldBe 12
            source.options.first() shouldBe RewardCatalogChoiceRef("option_0", "prizes", "reward_0")

            writeConfig(root, document(32))
            val maxSource = RewardCatalogModuleConfig.load(root).snapshot().categories
                .first { it.id == "weekly" }.entries.single().source as RewardCatalogSource.Choice
            maxSource.options.size shouldBe 32

            writeConfig(root, document(1))
            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
            writeConfig(root, document(3).replace(
                "id: option_1, category: prizes, entry: reward_1",
                "id: option_1, category: prizes, entry: reward_0",
            ))
            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
            writeConfig(root, """
                enabled: true
                categories:
                  prizes:
                    entries:
                      reward_0: {travel-anchors: 2}
                      reward_1: {travel-anchors: 2}
                      reward_2: {travel-anchors: 2}
                      nested:
                        choice:
                          - {id: a, category: prizes, entry: reward_0}
                          - {id: b, category: prizes, entry: reward_1}
                          - {id: c, category: prizes, entry: reward_2}
                  weekly:
                    rolls: 1
                    entries:
                      gift:
                        weight: 1
                        choice:
                          - {id: a, category: prizes, entry: nested}
                          - {id: b, category: prizes, entry: reward_1}
                          - {id: c, category: prizes, entry: reward_2}
            """.trimIndent())
            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "parses reward sources with optional presentation fields and tolerant defaults" {
        val root = Files.createTempDirectory("arc-reward-catalog-sources")
        try {
            writeConfig(root, """
                enabled: true
                title: '<dark_gray><bold>Награды'
                root-icon: {material: CHEST, custom-model-data: 99}
                categories:
                  common:
                    name: 'Обычные'
                    description: ['Предметы из лутбоксов.']
                    icon: {material: CHEST, custom-model-data: 11}
                    entries:
                      command:
                        name: '<white>Команда'
                        description: ['Описание.']
                        requires: []
                        treasure: {pool: common, id: command}
                        icon: PAPER
                      native:
                        description: []
                        requires: [AdvancedEnchantments]
                        treasure: {pool: ae, id: item}
                      preset:
                        name: '<white>Пресет'
                        description: []
                        preset: reward_preset
                        preview-itemsadder: iageneric:coin
                        future-presentation-field: ignored
                      pouch:
                        name: '<white>Мешочек'
                        requires: []
                        pouch: reward_pouch
                      dungeon:
                        name: '<white>Кейс подземелий'
                        requires: [EliteMobs]
                        dungeon-case: loot_case
                      anchors:
                        name: '<white>Пара путевых якорей'
                        travel-anchors: 2
            """.trimIndent())

            val settings = RewardCatalogModuleConfig.load(root).snapshot()
            val category = settings.categories.single()
            category.entries.map { it.id } shouldBe listOf("command", "native", "preset", "pouch", "dungeon", "anchors")
            settings.rootIcon shouldBe CatalogIconStyle("CHEST", 99)
            category.icon shouldBe CatalogIconStyle("CHEST", 11)
            category.entries.single { it.id == "command" }.icon shouldBe CatalogIconStyle("PAPER")
            category.entries.single { it.id == "native" }.name shouldBe null
            category.entries.single { it.id == "native" }.requires shouldBe listOf("AdvancedEnchantments")
            category.entries.single { it.id == "preset" }.requires shouldBe emptyList()
            category.entries.single { it.id == "preset" }.source shouldBe RewardCatalogSource.Preset("reward_preset")
            category.entries.single { it.id == "preset" }.previewItemsAdder shouldBe "iageneric:coin"
            category.entries.single { it.id == "pouch" }.source shouldBe RewardCatalogSource.Pouch("reward_pouch")
            category.entries.single { it.id == "pouch" }.description shouldBe emptyList()
            category.entries.single { it.id == "pouch" }.previewItemsAdder shouldBe null
            category.entries.single { it.id == "dungeon" }.source shouldBe RewardCatalogSource.DungeonCase("loot_case")
            category.entries.single { it.id == "anchors" }.source shouldBe RewardCatalogSource.TravelAnchors(2)
            category.entries.single { it.id == "command" }.source shouldBe RewardCatalogSource.Treasure("common", "command")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "parses a namespaced ItemsAdder preview without making it a reward source" {
        val root = Files.createTempDirectory("arc-reward-catalog-preview")
        try {
            writeConfig(root, """
                enabled: true
                title: 'Награды'
                categories:
                  common:
                    name: 'Обычные'
                    description: []
                    icon: PAPER
                    entries:
                      coin:
                        description: []
                        treasure: {pool: common, id: coin}
                        preview-itemsadder: iageneric:coin
            """.trimIndent())

            val entry = RewardCatalogModuleConfig.load(root).snapshot().categories.single().entries.single()
            entry.source shouldBe RewardCatalogSource.Treasure("common", "coin")
            entry.previewItemsAdder shouldBe "iageneric:coin"
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "ignores an invalid optional ItemsAdder preview id" {
        val root = Files.createTempDirectory("arc-reward-catalog-preview-invalid")
        try {
            writeConfig(root, """
                enabled: true
                title: 'Награды'
                categories:
                  common:
                    name: 'Обычные'
                    description: []
                    icon: PAPER
                    entries:
                      coin:
                        description: []
                        treasure: {pool: common, id: coin}
                        preview-itemsadder: coin
            """.trimIndent())

            RewardCatalogModuleConfig.load(root).snapshot().categories.single().entries.single().previewItemsAdder shouldBe null
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "ignores extension fields but rejects multiple reward providers" {
        val root = Files.createTempDirectory("arc-reward-catalog-invalid")
        try {
            writeConfig(root, """
                enabled: true
                title: 'Награды'
                categories:
                  common:
                    name: 'Обычные'
                    description: []
                    icon: CHEST
                    entries:
                      bad:
                        name: 'Плохая награда'
                        description: []
                        requires: []
                        treasure: {pool: common, id: bad}
                        preset: bad
                        future-presentation-field: ignored
            """.trimIndent())

            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "uses the default model when an unknown presentation key is present" {
        val root = Files.createTempDirectory("arc-reward-catalog-icon-invalid")
        try {
            writeConfig(root, """
                enabled: true
                title: 'Награды'
                categories:
                  common:
                    name: 'Обычные'
                    description: []
                    icon: {material: CHEST, customModelData: 1}
                    entries: {}
            """.trimIndent())

            RewardCatalogModuleConfig.load(root).snapshot().categories.single().icon.customModelData shouldBe 0
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "rejects more than the bounded category entry limit" {
        val root = Files.createTempDirectory("arc-reward-catalog-bound")
        try {
            val entries = buildString {
                repeat(RewardCatalogModuleConfig.MAX_ENTRIES_PER_CATEGORY + 1) { index ->
                    appendLine("      e$index:")
                    appendLine("        name: 'Награда $index'")
                    appendLine("        description: []")
                    appendLine("        requires: []")
                    appendLine("        preset: reward_$index")
                }
            }
            writeConfig(root, """
                enabled: true
                title: 'Награды'
                categories:
                  common:
                    name: 'Обычные'
                    description: []
                    icon: CHEST
                    entries:
            """.trimIndent() + "\n" + entries)

            runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "nested case weights describe one outcome and seals reference an equipment collection" {
        val root = Files.createTempDirectory("arc-reward-cases")
        try {
            writeConfig(root, caseConfig())
            val settings = RewardCatalogModuleConfig.load(root).snapshot()
            settings.children(null).map { it.id } shouldBe listOf("cases", "set_sun")
            val case = settings.children("cases").single()
            case.rolls shouldBe 1
            case.entries.map(case::chance) shouldBe listOf("87,5%", "12,5%")
            case.entries.last().source shouldBe RewardCatalogSource.Seal("set_sun")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "full furniture packages are bounded and every grantable reward needs a case" {
        val root = Files.createTempDirectory("arc-reward-packages")
        try {
            val valid = """
                enabled: true
                title: 'Награды'
                require-case-coverage: true
                packages:
                  forge:
                    name: '<gold>Кузница'
                    items: ['forge:anvil', 'forge:table']
                    min-rolls: 9
                    max-rolls: 11
                    weights:
                      'forge:anvil': 4
                  uniform:
                    items: ['forge:chair']
                    compatibility_only: true
                categories:
                  furniture:
                    name: 'Мебель'
                    description: []
                    icon: CHEST
                    entries:
                      forge:
                        description: []
                        package: forge
                  case_furniture:
                    name: 'Кейс мебели'
                    description: []
                    icon: CHEST
                    rolls: 1
                    entries:
                      forge:
                        description: []
                        package: forge
                        weight: 10000
            """.trimIndent()
            writeConfig(root, valid)
            val loaded = RewardCatalogModuleConfig.load(root).snapshot()
            loaded.packages.getValue("forge").items shouldBe listOf("forge:anvil", "forge:table")
            loaded.packages.getValue("forge").minRolls shouldBe 9
            loaded.packages.getValue("forge").maxRolls shouldBe 11
            loaded.packages.getValue("forge").weightFor("forge:anvil") shouldBe 4
            loaded.packages.getValue("forge").weightFor("forge:table") shouldBe 1
            loaded.packages.getValue("uniform").minRolls shouldBe 8
            loaded.packages.getValue("uniform").maxRolls shouldBe 12
            loaded.packages.getValue("uniform").weights shouldBe emptyMap()
            loaded.uncoveredRewards() shouldBe emptyList()
            for (invalid in listOf(
                valid.replace("package: forge", "package: absent"),
                valid.replace("'forge:table'", "'forge:anvil'"),
                valid.replace("'forge:anvil': 4", "'forge:anvil': 0"),
                valid.replace("'forge:anvil': 4", "'forge:missing': 4"),
                valid.replace("min-rolls: 9", "min-rolls: 7"),
                valid.replace("max-rolls: 11", "max-rolls: 13"),
                valid.substringBefore("  case_furniture:"),
            )) {
                writeConfig(root, invalid)
                runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    "rejects broken case hierarchy and ambiguous odds before replacing the active catalogue" {
        val root = Files.createTempDirectory("arc-reward-case-invalid")
        try {
            val valid = caseConfig()
            writeConfig(root, valid)
            val positiveSettings = RewardCatalogModuleConfig.load(root).snapshot()
            val positiveCase = positiveSettings.categories.single { it.id == "summer" }
            positiveCase.selectableCaseEntries.map { it.id } shouldBe listOf("supply", "seal")
            positiveCase.chance(positiveCase.entries.first { it.id == "supply" }) shouldBe "87,5%"

            val withRetiredOutcome = valid.replace("weight: 7", "weight: 0")
            writeConfig(root, withRetiredOutcome)
            val retiredSettings = RewardCatalogModuleConfig.load(root).snapshot()
            val retiredCase = retiredSettings.categories.single { it.id == "summer" }
            retiredSettings.caseEntry("summer", "supply")?.second?.weight shouldBe 0
            retiredCase.selectableCaseEntries.map { it.id } shouldBe listOf("seal")

            listOf(
                valid.replace("parent: cases", "parent: missing"),
                valid.replace("parent: cases", "parent: summer"),
                valid.replace("rolls: 1", "rolls: 2"),
                valid.replace("weight: 7", "weight: -1"),
                valid.replace("weight: 7", "weight: 0").replace("weight: 1", "weight: 0"),
                valid.replace("weight: 7", "unused: 7"),
                valid.replace("rolls: 1", ""),
                valid.replace("seal: set_sun", "seal: missing"),
                valid.replace("treasure: {pool: sun, id: sword}", "preset: sword"),
                valid.replace("name: 'Кейсы'", "name: 'Кейсы'\n    rolls: 1"),
            ).forEach { invalid ->
                writeConfig(root, invalid)
                runCatching { RewardCatalogModuleConfig.load(root).snapshot() }.isFailure shouldBe true
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}) {
    companion object {
        private fun caseConfig() = """
            enabled: true
            title: 'Награды'
            categories:
              cases:
                name: 'Кейсы'
                description: []
                icon: CHEST
                entries: {}
              summer:
                parent: cases
                rolls: 1
                name: 'Летний кейс'
                description: ['Одна награда из списка.']
                icon: CHEST
                entries:
                  supply:
                    description: []
                    preset: summer_supply
                    weight: 7
                  seal:
                    description: []
                    seal: set_sun
                    weight: 1
              set_sun:
                name: 'Солнечный сет'
                description: []
                icon: DIAMOND_SWORD
                entries:
                  sword:
                    description: []
                    treasure: {pool: sun, id: sword}
        """.trimIndent()

        private fun writeConfig(root: java.nio.file.Path, contents: String) {
            val modules = Files.createDirectories(root.resolve("modules"))
            Files.writeString(modules.resolve("reward-catalog.yml"), contents)
            ru.arc.config.ConfigManager.ofModule(root, "reward-catalog.yml").load()
        }
    }
}

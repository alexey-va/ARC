package ru.arc.gui

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.PaperMenuItemRenderContext
import ru.arc.menu.MenuTemplateId
import ru.arc.menu.MenuElementId
import ru.arc.menu.MenuId
import ru.arc.paper.menu.PaperMenuItemFactory
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.config.Config
import java.nio.file.Files

class ArcMenuConfigurationTest : StringSpec({
    lateinit var paper: MockBukkitTestRuntime

    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "preparation saves missing defaults before filtering and rereads operator changes" {
        val root = Files.createTempDirectory("arc-menu-prepare")
        val file = root.resolve(ArcMenuConfiguration.RESOURCE)
        Files.createDirectories(file.parent)
        Files.writeString(file, """
            menus:
              layouts:
                elite-loot: {rows: 5}
                investigation-hub:
                  elements:
                    start: {slot: 15}
        """.trimIndent())
        val first = ArcMenuConfiguration.prepare(root)
        first.exists("menus.layouts.elite-loot") shouldBe false
        val saved = Files.readString(file)
        saved.contains("elite-loot") shouldBe true
        saved.contains("investigation-start") shouldBe true
        ArcMenuConfiguration.bind(first).catalog.require(ArcMenuSchema.INVESTIGATION_HUB).slot("start").index shouldBe 15
        ru.arc.config.Config(root, ArcMenuConfiguration.RESOURCE).apply {
            setInt("menus.layouts.investigation-hub.elements.start.slot", 13)
            save()
        }
        val second = ArcMenuConfiguration.prepare(root)
        ArcMenuConfiguration.bind(second).catalog.require(ArcMenuSchema.INVESTIGATION_HUB).slot("start").index shouldBe 13
        Files.readString(file).contains("elite-loot") shouldBe true
        val damaged = "menus: [unfinished"
        Files.writeString(file, damaged)
        shouldThrow<Exception> { ArcMenuConfiguration.prepare(root) }
        Files.readString(file) shouldBe damaged
    }

    "bundled menu catalog validates every declared semantic screen" {
        val configuration = ArcMenuConfiguration.loadResource(javaClass.classLoader)

        configuration.catalog.layouts.keys shouldContainExactly ArcMenuSchema.contracts.keys
        configuration.catalog.layouts.keys.any { it.value.startsWith("contracts-") } shouldBe false
        configuration.catalog.layouts.keys.any { it.value.startsWith("board") } shouldBe false
        configuration.templates.keys.any { it.startsWith("board-") } shouldBe false
        configuration.catalog.require(ArcMenuSchema.INVESTIGATION_HUB).slot("start").index shouldBe 13
        configuration.catalog.require(ArcMenuSchema.INVESTIGATION_CASE).region("witnesses")
            .map { it.index } shouldContainExactly listOf(18, 20, 22, 24, 26)
        configuration.templates.keys.containsAll(setOf("background", "menu-previous", "menu-next")) shouldBe true
        configuration.catalog.layouts.containsKey(MenuId.of("mount-list")) shouldBe false
        configuration.catalog.layouts.containsKey(MenuId.of("elite-loot")) shouldBe false
        configuration.catalog.layouts.containsKey(MenuId.of("lost-elite-loot")) shouldBe false
        configuration.catalog.layouts.containsKey(MenuId.of("elite-mobs-shop")) shouldBe false
        configuration.catalog.require(ArcMenuSchema.BALTOP).apply {
            elements.keys.map { it.value }.toSet() shouldBe setOf("back", "previous", "next")
            region(ArcMenuSchema.BALTOP_ENTRIES).size shouldBe 45
            slot("back").index shouldBe 45
            slot("previous").index shouldBe 48
            slot("next").index shouldBe 50
        }
        configuration.templates.containsKey("baltop-sort") shouldBe false
        ArcMenuSchema.PERSONAL_LOOT.forEach { (rows, menu) ->
            configuration.catalog.require(menu).apply {
                this.rows shouldBe rows
                region(ArcMenuSchema.PERSONAL_LOOT_ITEMS).size shouldBe rows * 9
            }
        }
        ArcMenuSchema.STORE.forEach { (rows, menu) ->
            configuration.catalog.require(menu).apply {
                this.rows shouldBe rows
                slot("back").index shouldBe (rows - 1) * 9
                region(ArcMenuSchema.STORE_ITEMS).size shouldBe (rows - 1) * 9
            }
        }
        configuration.catalog.require(ArcMenuSchema.GRAVE_CONTENTS).apply {
            rows shouldBe 6
            region(ArcMenuSchema.GRAVE_ITEMS).size shouldBe 45
            slot("claim").index shouldBe 49
            slot("summary").index shouldBe 45
            backgroundTemplate shouldBe null
        }
    }

    "loads the full legacy menu file repeatedly without validating child templates or rewriting host config" {
        val root = Files.createTempDirectory("arc-menu-legacy-config")
        val target = root.resolve(ArcMenuConfiguration.RESOURCE)
        Files.createDirectories(target.parent)
        javaClass.classLoader.getResourceAsStream("guis/menus-legacy.yml").use { source ->
            Files.copy(checkNotNull(source), target)
        }

        val hostConfig = Config(root, ArcMenuConfiguration.RESOURCE)
        hostConfig.setInt("menus.layouts.investigation-hub.elements.start.slot", 15)
        hostConfig.setString("menus.templates.operator-custom.material", "STONE")
        hostConfig.saveStrict()
        val beforeLoad = Files.readString(target)
        val legacy = Config(root, ArcMenuConfiguration.RESOURCE)
        legacy.exists("menus.templates.contract-desk-order") shouldBe true
        legacy.exists("menus.layouts.board") shouldBe true
        legacy.exists("menus.templates.board-contract-empty") shouldBe true
        legacy.exists("menus.templates.contracts-order") shouldBe true
        legacy.exists("menus.templates.elite-loot-previous") shouldBe true
        legacy.exists("menus.layouts.mount-list") shouldBe true
        legacy.exists("menus.layouts.grave-contents") shouldBe false
        legacy.exists("menus.layouts.pylon-catalog") shouldBe false
        legacy.exists("menus.layouts.baltop.elements.sort") shouldBe true
        legacy.exists("menus.templates.baltop-sort") shouldBe true

        val loaded = ArcMenuConfiguration.load(root)

        loaded.catalog.layouts.keys shouldContainExactly ArcMenuSchema.contracts.keys
        loaded.catalog.require(ArcMenuSchema.INVESTIGATION_HUB).slot("start").index shouldBe 15
        loaded.catalog.require(ArcMenuSchema.GRAVE_CONTENTS).region(ArcMenuSchema.GRAVE_ITEMS).size shouldBe 45
        loaded.catalog.require(ArcMenuSchema.GRAVE_CONTENTS).slot("claim").index shouldBe 49
        loaded.catalog.layouts.containsKey(MenuId.of("mount-list")) shouldBe false
        loaded.catalog.layouts.containsKey(MenuId.of("contracts-desk-3")) shouldBe false
        loaded.templates.containsKey("contract-desk-order") shouldBe false
        loaded.templates.containsKey("contracts-order") shouldBe false
        loaded.templates.containsKey("elite-loot-previous") shouldBe false
        loaded.templates.containsKey("em-shop-item") shouldBe false
        loaded.templates.containsKey("operator-custom") shouldBe true
        loaded.templates.keys.any { it.startsWith("board-") } shouldBe false
        for (menu in listOf(ArcMenuSchema.PYLON_CATALOG, ArcMenuSchema.PYLON_RESEARCH)) {
            val layout = loaded.catalog.require(menu)
            layout.rows shouldBe 6
            layout.region(ArcMenuSchema.PYLON_ITEMS).map { it.index } shouldContainExactly
                (1..4).flatMap { row -> (1..7).map { column -> 9 * row + column } }
            layout.slot("back").index shouldBe 45
        }
        loaded.templates.getValue("pylon-help").customModelData shouldBe null
        loaded.templates.keys.containsAll(setOf("pylon-next-off", "pylon-locked", "pylon-done")) shouldBe true
        loaded.catalog.require(ArcMenuSchema.BALTOP).elements.keys.map { it.value }.toSet() shouldBe
            setOf("back", "previous", "next")
        loaded.templates.containsKey("baltop-sort") shouldBe false
        val baltopItem = PaperMenuItemFactory().create(
            loaded.template(MenuTemplateId.of("baltop-entry")),
            PaperMenuItemRenderContext(values = mapOf(
                "player" to Component.text("Player"),
                "balance" to Component.text("120"),
            )),
        )
        val plain = PlainTextComponentSerializer.plainText()
        baltopItem.itemMeta.lore().orEmpty().map(plain::serialize) shouldContainExactly listOf("Баланс: 120💰")
        Files.readString(target) shouldBe beforeLoad

        val reloaded = ArcMenuConfiguration.load(root)
        reloaded.templates.containsKey("contracts-detail-confirm") shouldBe false
        reloaded.templates.containsKey("operator-custom") shouldBe true
        Files.readString(target) shouldBe beforeLoad

        val persisted = Config(root, ArcMenuConfiguration.RESOURCE)
        persisted.exists("menus.layouts.mount-list") shouldBe true
        persisted.exists("menus.layouts.grave-contents") shouldBe false
        persisted.exists("menus.templates.contract-desk-order") shouldBe true
        persisted.exists("menus.templates.contracts-detail-confirm") shouldBe true
        persisted.stringOrNull("menus.templates.operator-custom.material") shouldBe "STONE"
    }

    "the old furniture screen receives the loom row in memory and keeps operator choices" {
        val root = Files.createTempDirectory("arc-menu-loom-config")
        val target = root.resolve(ArcMenuConfiguration.RESOURCE)
        Files.createDirectories(target.parent)
        javaClass.classLoader.getResourceAsStream(ArcMenuConfiguration.RESOURCE).use { source ->
            Files.copy(checkNotNull(source), target)
        }
        Config(root, ArcMenuConfiguration.RESOURCE).apply {
            removeKey("menus.layouts.furniture-recipe.regions.recipe-looms")
            removeKey("menus.templates.recipe-loom-choice")
            removeKey("menus.layouts.furniture-book.elements.ideas")
            removeKey("menus.templates.recipe-ideas")
            setInt("menus.layouts.furniture-recipe.elements.back.slot", 46)
            saveStrict()
        }
        val before = Files.readString(target)
        val screens = ArcMenuConfiguration.load(root).catalog
        screens.require(ArcMenuSchema.FURNITURE_BOOK).slot("ideas").index shouldBe 53
        val menu = screens.require(ArcMenuSchema.FURNITURE_RECIPE)
        menu.region(ArcMenuSchema.RECIPE_LOOMS).map { it.index } shouldContainExactly listOf(37, 39, 41, 43)
        menu.slot("back").index shouldBe 46
        Files.readString(target) shouldBe before
    }

    "an explicitly invalid grave layout is rejected rather than replaced by bundled defaults" {
        val root = Files.createTempDirectory("arc-menu-invalid-graves")
        val target = root.resolve(ArcMenuConfiguration.RESOURCE)
        Files.createDirectories(target.parent)
        javaClass.classLoader.getResourceAsStream(ArcMenuConfiguration.RESOURCE).use { source ->
            Files.copy(checkNotNull(source), target)
        }
        Config(root, ArcMenuConfiguration.RESOURCE).apply {
            setInt("menus.layouts.grave-contents.rows", 7)
            saveStrict()
        }
        val beforeLoad = Files.readString(target)
        shouldThrow<IllegalArgumentException> { ArcMenuConfiguration.load(root) }
        Files.readString(target) shouldBe beforeLoad
    }

    "investigation menu backgrounds render the canonical filler model" {
        val configuration = ArcMenuConfiguration.loadResource(javaClass.classLoader)
        val factory = PaperMenuItemFactory()

        listOf(
            ArcMenuSchema.INVESTIGATION_HUB,
            ArcMenuSchema.INVESTIGATION_CASE,
            ArcMenuSchema.INVESTIGATION_VERDICT,
            ArcMenuSchema.INVESTIGATION_TESTIMONY,
        ).forEach { menu ->
            val templateId = requireNotNull(configuration.catalog.require(menu).backgroundTemplate)
            val item = factory.create(configuration.template(templateId), Component.empty(), emptyList())

            item.itemMeta.customModelData shouldBe 11000
        }
    }

    "unknown item tags reject a candidate before it can replace the active catalog" {
        val root = Files.createTempDirectory("arc-menu-invalid")
        val target = root.resolve("guis/menus.yml")
        Files.createDirectories(target.parent)
        val original = requireNotNull(javaClass.classLoader.getResource("guis/menus.yml")).readText()
        Files.writeString(target, original.replace("<action>", "<undeclared>"))

        shouldThrow<IllegalArgumentException> {
            ArcMenuConfiguration.load(root)
        }
    }

    "configured movement changes a semantic button without recompilation" {
        val root = Files.createTempDirectory("arc-menu-move")
        val target = root.resolve("guis/menus.yml")
        Files.createDirectories(target.parent)
        val original = requireNotNull(javaClass.classLoader.getResource("guis/menus.yml")).readText()
        Files.writeString(target, original.replace("start: { slot: 13", "start: { slot: 15"))

        val moved = ArcMenuConfiguration.load(root)

        moved.catalog.require(MenuId.of("investigation-hub"))
            .slot(MenuElementId.of("start")).index shouldBe 15
    }
})

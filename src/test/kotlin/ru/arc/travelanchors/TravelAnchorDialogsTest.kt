package ru.arc.travelanchors

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import ru.arc.config.Config
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.ui.MenuControls
import java.nio.file.Files
import java.nio.file.Path

class TravelAnchorDialogsTest : FunSpec({
    val config = Config(Path.of("src/main/resources"), "modules/teleport-anchors.yml")
    val dialogs = TravelAnchorDialogs(config, mapOf("world" to "&7Обычный мир", "mining" to "&eМир майнинга"))
    val anchor = TravelAnchorNetworkEntry("survival", "world", -129, 70, 248, "GrocerMC", "Дом у водопада")
    val materials = config.stringList("visual.allowed-block-materials").map(Material::valueOf)
    fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)
    fun settings(entry: TravelAnchorNetworkEntry, portals: Boolean? = true, count: Int? = null) = dialogs.settings(
        entry, Material.CRYING_OBSIDIAN, 3, portals, {}, {}, {}, {}, {}, {}, count, {},
    )

    test("shared anchors and unavailable portal effects expose no invalid destinations") {
        val root = settings(anchor.copy(name = "<red>%owner%"))
        plain(root.body.single().text) shouldContain "<red>%owner%"
        root.buttons.map { it.id.value } shouldBe listOf(
            "edit_name", "edit_material", "edit_access", "edit_public", "edit_portals", "view_network", "edit_routes", "fill_settings",
        )
        root.buttons.dropLast(1).all { !it.closeDialogBeforeAction && plain(it.label).endsWith(" ›") } shouldBe true
        plain(root.buttons[2].label) shouldBe "Игроки 3 ›"
        plain(root.buttons[2].tooltip) shouldContain "Кто может пользоваться"
        plain(root.buttons[6].tooltip) shouldContain "Куда можно перейти"
        root.exitButton!!.closeDialogBeforeAction shouldBe true
        settings(anchor, null).buttons.none { it.id.value == "edit_portals" } shouldBe true
        val shared = settings(anchor.copy(shared = true))
        shared.buttons.map { it.id.value } shouldBe listOf("edit_name", "edit_material", "edit_routes", "view_network")
        plain(shared.body.single().text) shouldContain "Для всех"
        plain(shared.body.single().text).contains(anchor.owner) shouldBe false
        for (entry in listOf(anchor, anchor.copy(shared = true))) {
            for (portals in listOf(null, false, true)) {
                val open = settings(entry, portals)
                val limited = settings(entry, portals, 0)
                val marker = open.buttons.indexOfFirst { it.id.value == "edit_routes" }
                limited.buttons[marker].id.value shouldBe "edit_routes"
                limited.buttons.none { it.id.value == "view_network" } shouldBe true
                plain(limited.body.single().text) shouldContain "Только лифт"
                limited.buttons.size % 2 shouldBe 0
            }
        }
    }

    test("selected material refreshes the same screen without writing and a different option commits once") {
        var refreshes = 0
        val writes = mutableListOf<Material>()
        lateinit var screen: PaperDialogScreen
        fun open() {
            screen = dialogs.material(Material.LODESTONE, materials, { refreshes++; open() }) { writes += it }
        }
        open()
        val click = mockk<PaperDialogClickContext>()
        screen.buttons.size shouldBe materials.size
        screen.buttons.single { plain(it.label) == "✔ Магнетит" }.onClick.handle(click)
        refreshes shouldBe 1
        writes.isEmpty() shouldBe true
        screen.buttons.single { plain(it.label) == "○ Аметист" }.onClick.handle(click)
        writes shouldBe listOf(Material.AMETHYST_BLOCK)
    }

    test("local and network drafts stay ordered and missing fields remain distinct from intentional removal") {
        val unicode = "🌊".repeat(32)
        dialogs.name(unicode, false) {}.inputs.single().initial shouldBe unicode
        val draft = "GrocerMC, bad-name"
        val answers = mutableListOf<Pair<String?, String?>>()
        val screen = dialogs.access("<red>Причал", draft, "Mila", true, true) { local, network -> answers += local to network }
        plain(screen.title) shouldBe "Игроки"
        screen.inputs.map { it.id.value } shouldBe listOf("anchor_guests", "anchor_access")
        screen.inputs.map { plain(it.label) } shouldBe listOf("Только этот якорь", "Все мои якоря")
        screen.inputs.map { it.initial } shouldBe listOf(draft, "Mila")
        val body = plain(screen.body.single().text)
        body shouldContain "<red>Причал"
        body shouldContain "Ники через запятую"
        body shouldContain "от 3 до 16"
        body shouldContain "Автодоступ открывает посетителям всю сеть"
        body shouldContain "Перед отзывом доступа отключите его"
        plain(screen.buttons.single().label) shouldBe "Сохранить"
        val click = mockk<PaperDialogClickContext>()
        val (local, network) = screen.inputs
        every { click.text(local.id) } returns "Fox"
        every { click.text(network.id) } returns null
        screen.buttons.single().onClick.handle(click)
        every { click.text(local.id) } returns null
        every { click.text(network.id) } returns "Mila"
        screen.buttons.single().onClick.handle(click)
        answers shouldBe listOf("Fox" to null, null to "Mila")
        every { click.text(local.id) } returns ""
        screen.buttons.single().onClick.handle(click)
        answers.last() shouldBe ("" to "Mila")
        normalizeTravelAnchorAccessNames(" , , ") shouldBe null
        normalizeTravelAnchorAccessNames("") shouldBe emptyList()
        dialogs.saving(screen).buttons.isEmpty() shouldBe true
    }

    test("an oversized list is preserved verbatim while the other can still be edited") {
        val large = "Alexey, ".repeat(150)
        val saved = mutableListOf<Pair<String?, String?>>()
        fun open(local: String, network: String) = dialogs.access(anchor.name, local, network, false, false) { a, b -> saved += a to b }
        val screen = open("Mila", large)
        val field = screen.inputs.single()
        field.id.value shouldBe "anchor_guests"
        plain(screen.body.single().text) shouldContain "«Все мои якоря» слишком длинный"
        plain(screen.body.single().text).contains("верхнее") shouldBe false
        plain(open("Mila", "Alexey").body.single().text) shouldContain "перенесите ник из нижнего поля в верхнее"
        val click = mockk<PaperDialogClickContext>()
        every { click.text(field.id) } returns "Fox"
        screen.buttons.single().onClick.handle(click)
        saved shouldBe listOf("Fox" to large)
        open(large, "").inputs.single().id.value shouldBe "anchor_access"
        open(large, large).buttons.isEmpty() shouldBe true
        open("", "a".repeat(MAX_ACCESS_INPUT_LENGTH)).inputs.size shouldBe 2
        for (enabled in listOf(false, true)) {
            val warning = plain(dialogs.sharing(enabled) {}.body.single().text)
            warning shouldContain "все ваши якоря"
            warning shouldContain "«Только этот якорь» сохранят прежний доступ"
        }
    }

    test("network keeps long names literal, places pagers last and only a destination closes the flow") {
        val entries = List(12) { anchor.copy(name = "<red>%world%", x = it) }
        var page = 0
        var target: TravelAnchorNetworkEntry? = null
        fun view() = dialogs.network(anchor.owner, entries, page, true, { page = it }, { target = it })
        val click = mockk<PaperDialogClickContext>()
        val first = view()
        first.buttons.last().id.value shouldBe "network_next"
        first.buttons.last().closeDialogBeforeAction shouldBe false
        first.buttons.last().onClick.handle(click)
        val second = view()
        second.buttons.map { it.id.value } shouldBe listOf("network_anchor_1_0", "network_anchor_1_1", "network_previous", "fill_network_next")
        second.exitButton!!.closeDialogBeforeAction shouldBe false
        plain(second.buttons.first().label) shouldContain "<red>%world%"
        plain(second.buttons.first().tooltip) shouldContain "10, 70, 248"
        second.buttons.first().closeDialogBeforeAction shouldBe true
        second.buttons.first().onClick.handle(click)
        target shouldBe entries[10]
        dialogs.network(anchor.owner, emptyList(), 0, false, {}, {}).exitButton!!.closeDialogBeforeAction shouldBe true
    }

    test("modes and entries dispatch independently and never teleport or close") {
        val targets = listOf(anchor.copy(name = "Шахта", x = 1), anchor.copy(name = "Берег", x = 2))
        val click = mockk<PaperDialogClickContext>()
        val turns = mutableListOf<Int>()
        var switches = 0
        val changes = mutableListOf<TravelAnchorNetworkEntry>()
        fun screen(selected: Set<TravelAnchorNetworkEntry>?) = dialogs.routes(anchor, targets, selected, 0,
            { turns += it }, { switches++ }, { changes += it })
        val all = screen(null)
        all.id shouldBe "travel-anchors.routes"
        all.buttons.map { it.id.value } shouldBe listOf(
            "anchor_filter_selected", "toggle_anchor_filter", "route_anchor_0_0", "route_anchor_0_1")
        all.buttons.all { !it.closeDialogBeforeAction } shouldBe true
        all.exitButton!!.closeDialogBeforeAction shouldBe false
        plain(all.buttons[2].tooltip) shouldContain "Оставить только этот якорь"
        all.buttons[0].onClick.handle(click)
        turns shouldBe listOf(0)
        switches shouldBe 0
        all.buttons[2].onClick.handle(click)
        changes shouldBe listOf(targets[0])
        all.buttons[1].onClick.handle(click)
        switches shouldBe 1
        val lift = screen(emptySet())
        plain(lift.body.single().text) shouldContain "Только лифт"
        plain(lift.buttons[2].label) shouldBe "○ Шахта"
        val chosen = screen(setOf(targets[0]))
        plain(chosen.buttons[2].label) shouldBe "✔ Шахта"
        plain(chosen.buttons[2].tooltip) shouldContain "Убрать из списка"
        plain(chosen.buttons[3].tooltip) shouldContain "Добавить в список"
        chosen.buttons[2].onClick.handle(click)
        chosen.buttons[3].onClick.handle(click)
        changes shouldBe listOf(targets[0], targets[0], targets[1])
        chosen.buttons[0].onClick.handle(click)
        switches shouldBe 2
    }

    test("a short last page keeps labels, literal details, empty slots and both page turns in their columns") {
        val targets = List(17) { anchor.copy(name = "<red>%world%" + "Ж".repeat(20), world = "mining", x = it) }
        val click = mockk<PaperDialogClickContext>()
        var page = -1
        val changes = mutableListOf<TravelAnchorNetworkEntry>()
        fun screen() = dialogs.routes(anchor, targets, emptySet(), page, { page = it }, {}, { changes += it })
        val first = screen()
        first.buttons.takeLast(2).map { it.id.value } shouldBe listOf("fill_routes_previous", "routes_next")
        first.buttons.last().onClick.handle(click)
        page shouldBe 1
        val middle = screen()
        middle.buttons.takeLast(2).map { it.id.value } shouldBe listOf("routes_previous", "routes_next")
        middle.buttons.last().onClick.handle(click)
        page shouldBe 2
        val last = screen()
        last.buttons.drop(2).map { it.id.value } shouldBe listOf(
            "route_anchor_2_0", "fill_routes", "routes_previous", "fill_routes_next")
        val item = last.buttons[2]
        plain(item.label) shouldContain "…"
        plain(item.tooltip) shouldContain targets.last().name
        plain(item.tooltip) shouldContain "Мир майнинга"
        plain(item.tooltip) shouldContain "16, 70, 248"
        for (filler in last.buttons.filter { it.id.value.startsWith("fill_") }) {
            filler.label shouldBe Component.empty()
            filler.tooltip shouldBe Component.empty()
            filler.onClick.handle(click)
        }
        page shouldBe 2
        changes.isEmpty() shouldBe true
        item.onClick.handle(click)
        changes shouldBe listOf(targets.last())
        last.buttons[4].onClick.handle(click)
        page shouldBe 1
        val empty = dialogs.routes(anchor, emptyList(), null, 999, {}, {}, {})
        empty.buttons.size shouldBe 2
        plain(empty.body.single().text) shouldContain "Других доступных якорей"
    }

    test("unavailable routes are counted and cleared together without disclosing their identity") {
        var clears = 0
        fun open(size: Int, selected: Set<TravelAnchorNetworkEntry>?, page: Int = 0) =
            dialogs.routes(anchor, List(size) { anchor.copy(x = it) }, selected, page, {}, {}, {},
                unavailable = 3, clearUnavailable = { clears++ })
        val disappeared = open(0, emptySet())
        plain(disappeared.body.single().text) shouldContain "3 из 3"
        plain(disappeared.body.single().text) shouldContain "Из них недоступно 3"
        plain(disappeared.body.single().text).contains("Только лифт") shouldBe false
        val clear = disappeared.buttons.single { it.id.value == "clear_unavailable" }
        plain(clear.label) shouldBe "Убрать недоступные"
        plain(clear.tooltip) shouldBe "Недоступных направлений   3"
        clear.closeDialogBeforeAction shouldBe false
        clear.onClick.handle(mockk<PaperDialogClickContext>())
        clears shouldBe 1
        open(8, null).buttons.none { it.id.value == "clear_unavailable" } shouldBe true
        open(8, emptySet()).buttons.none { it.id.value == "clear_unavailable" } shouldBe true
        open(8, emptySet(), 1).buttons.drop(2).map { it.id.value } shouldBe
            listOf("clear_unavailable", "fill_routes", "routes_previous", "fill_routes_next")
        open(7, emptySet()).buttons.last().id.value shouldBe "clear_unavailable"
    }

    test("export production dialog models with their resolved native components") {
        ArcMenus.configureDialogDecoration("arc:dialog_ui")
        try {
            val destinations = listOf(
                "Деревня", "Причал", "Зачарование", "Каменоломня", "Маяк", "Морской порт", "Обсерватория",
                "Склад", "Тайный сад", "Ферма", "Шахта", "Портал в Энд", "Храм", "Кузница", "Лесопилка", "Башня",
                "Загородная резиденция у заката",
            ).mapIndexed { i, name -> anchor.copy(name = name, x = i * 725, world = if (i == 4) "mining" else "world") }
            val chosen = setOf(destinations[1], destinations[4], destinations[6])
            fun routes(entries: List<TravelAnchorNetworkEntry>, selected: Set<TravelAnchorNetworkEntry>?, page: Int = 0) =
                dialogs.routes(anchor, entries, selected, page, {}, {}, {})
            val screens = linkedMapOf(
                "anchor" to settings(anchor),
                "autoanchor" to settings(anchor.copy(public = true)),
                "shared" to settings(anchor.copy(shared = true)),
                "disabled" to settings(anchor, null, 3),
                "lift" to settings(anchor, count = 0),
                "long" to settings(anchor.copy(name = "Ж".repeat(32), x = -29999999, y = -60, z = -29999999)),
                "routes" to routes(destinations, chosen),
                "all" to routes(destinations, null),
                "none" to routes(destinations, emptySet()),
                "empty" to routes(emptyList(), null),
                "single" to routes(destinations.take(1), destinations.take(1).toSet()),
                "missing" to dialogs.routes(anchor, emptyList(), emptySet(), 0, {}, {}, {}, unavailable = 3),
                "mixed" to dialogs.routes(anchor, destinations.take(7), chosen, 0, {}, {}, {}, unavailable = 2),
                "middle" to routes(destinations, chosen, 1),
                "last" to routes(destinations, chosen, 2),
                "name" to dialogs.name(anchor.name, false) {},
                "material" to dialogs.material(Material.CRYING_OBSIDIAN, materials, {}) {},
                "access" to dialogs.access(anchor.name, "RiverFox, Mila", "Alexey", false, false) { _, _ -> },
                "autoguests" to dialogs.access(anchor.name, "RiverFox, Mila", "Alexey", false, true) { _, _ -> },
                "invalid" to dialogs.access(anchor.name, "River-Fox", "Alexey", true, true) { _, _ -> },
                "locked" to dialogs.access(anchor.name, "RiverFox", "Alexey, ".repeat(150), false, true) { _, _ -> },
                "public" to dialogs.sharing(true) {},
                "private" to dialogs.sharing(false) {},
                "portals" to dialogs.portals(true) {},
                "network" to dialogs.network(anchor.owner, destinations.take(11), 0, true, {}, {}),
                "lastnet" to dialogs.network(anchor.owner, destinations.take(11), 1, true, {}, {}),
                "emptydest" to dialogs.network(null, emptyList(), 0, false, {}, {}),
            ).mapValues { (_, screen) -> MenuControls.decorate(ArcMenus.prepareDialog(screen, true, screen.exitButton!!)) }
            val serializer = GsonComponentSerializer.gson()
            for (screen in screens.values) {
                serializer.serialize(screen.exitButton!!.label) shouldContain "arc.ui.skills.atlas"
                val labels = screen.buttons
                if (screen.columns == 2) {
                    labels.size % 2 shouldBe 0
                    labels.all { it.width == 143 } shouldBe true
                }
                for (button in labels) {
                    val id = button.id.value
                    val art = serializer.serialize(button.label)
                    when {
                        id.startsWith("fill_") -> {
                            button.tooltip shouldBe Component.empty()
                            art shouldContain Character.toString(0xF9091)
                        }
                        id.endsWith("_next") || id.endsWith("_previous") -> art shouldContain "arc:fishing"
                        else -> art shouldContain "arc:dialog_button_icons"
                    }
                }
            }
            fun export(serialize: (Component) -> Any) = screens.mapValues { (_, screen) -> mapOf(
                "title" to serialize(screen.title), "columns" to screen.columns,
                "body" to screen.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
                "inputs" to screen.inputs.map { mapOf("id" to it.id.value, "label" to serialize(it.label),
                    "initial" to it.initial, "width" to it.width, "maxLength" to it.maxLength) },
                "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "text" to serialize(it.label),
                    "tooltip" to serialize(it.tooltip), "width" to it.width) },
                "exit" to screen.exitButton?.let { mapOf("id" to it.id.value, "text" to serialize(it.label), "width" to it.width) },
            ) }
            val folder = Files.createDirectories(Path.of("build/reports/travel-anchors"))
            val gson = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()
            val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
            Files.writeString(folder.resolve("content.json"), gson.toJson(export { legacy.serialize(it) }))
            Files.writeString(folder.resolve("components.json"), gson.toJson(export { GsonComponentSerializer.gson().serializeToTree(it) }))
        } finally {
            ArcMenus.configureDialogDecoration("")
        }
    }
})

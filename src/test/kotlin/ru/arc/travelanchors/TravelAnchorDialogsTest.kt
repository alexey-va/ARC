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
import java.nio.file.Files
import java.nio.file.Path

class TravelAnchorDialogsTest : FunSpec({
    val config = Config(Path.of("src/main/resources"), "modules/teleport-anchors.yml")
    val dialogs = TravelAnchorDialogs(config)
    val anchor = TravelAnchorNetworkEntry("survival", "world", -129, 70, 248, "GrocerMC", "Дом у водопада")
    val materials = config.stringList("visual.allowed-block-materials").map(Material::valueOf)
    fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)
    fun settings(entry: TravelAnchorNetworkEntry, portals: Boolean? = true) = dialogs.settings(
        entry, Material.CRYING_OBSIDIAN, 2, portals, {}, {}, {}, {}, {}, {},
    )

    test("shared anchors and unavailable portal effects expose no invalid destinations") {
        val root = settings(anchor.copy(name = "<red>%owner%"))
        plain(root.body.single().text) shouldContain "<red>%owner%"
        root.buttons.map { it.id.value } shouldBe listOf(
            "edit_name", "edit_material", "edit_access", "edit_public", "edit_portals", "view_network",
        )
        root.buttons.all { !it.closeDialogBeforeAction && plain(it.label).endsWith(" ›") } shouldBe true
        root.exitButton!!.closeDialogBeforeAction shouldBe true
        settings(anchor, null).buttons.none { it.id.value == "edit_portals" } shouldBe true
        val shared = settings(anchor.copy(shared = true))
        shared.buttons.map { it.id.value } shouldBe listOf("edit_name", "edit_material", "view_network")
        plain(shared.body.single().text) shouldContain "Для всех"
        plain(shared.body.single().text).contains(anchor.owner) shouldBe false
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

    test("invalid edits keep their drafts and malformed or missing submissions cannot erase access") {
        val unicode = "🌊".repeat(32)
        dialogs.name(unicode, false) {}.inputs.single().initial shouldBe unicode
        val draft = "GrocerMC, bad-name"
        var submitted: String? = "unexpected"
        val screen = dialogs.access(draft, true, true) { submitted = it }
        screen.inputs.single().initial shouldBe draft
        plain(screen.body.last().text) shouldContain "от 3 до 16"
        val click = mockk<PaperDialogClickContext>()
        every { click.text(any()) } returns null
        screen.buttons.single().onClick.handle(click)
        submitted shouldBe null
        normalizeTravelAnchorAccessNames(" , , ") shouldBe null
        normalizeTravelAnchorAccessNames("") shouldBe emptyList()
        val large = dialogs.access("Alexey, ".repeat(150), false, false) {}
        large.inputs.isEmpty() shouldBe true
        large.buttons.isEmpty() shouldBe true
        dialogs.saving(screen).buttons.isEmpty() shouldBe true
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
        second.buttons.map { it.id.value } shouldBe listOf("network_anchor_1_0", "network_anchor_1_1", "network_previous")
        second.exitButton!!.closeDialogBeforeAction shouldBe false
        plain(second.buttons.first().label) shouldContain "<red>%world%"
        plain(second.buttons.first().tooltip) shouldContain "10, 70, 248"
        second.buttons.first().closeDialogBeforeAction shouldBe true
        second.buttons.first().onClick.handle(click)
        target shouldBe entries[10]
        dialogs.network(anchor.owner, emptyList(), 0, false, {}, {}).exitButton!!.closeDialogBeforeAction shouldBe true
    }

    test("export production dialog models with their resolved native components") {
        ArcMenus.configureDialogDecoration("arc:dialog_ui")
        try {
            val destinations = listOf("Деревня", "Дом у водопада", "Зачарование", "Каменоломня",
                "Маяк", "Морской порт", "Обсерватория", "Склад", "Тайный сад", "Ферма", "Шахта")
                .mapIndexed { i, name -> anchor.copy(name = name, x = i * 725) }
            val screens = linkedMapOf(
                "anchor" to settings(anchor),
                "shared" to settings(anchor.copy(shared = true)),
                "name" to dialogs.name(anchor.name, false) {},
                "material" to dialogs.material(Material.CRYING_OBSIDIAN, materials, {}) {},
                "access" to dialogs.access("Alexey, RiverFox", false, false) {},
                "invalid" to dialogs.access("Alexey, River-Fox", true, true) {},
                "public" to dialogs.sharing(true) {},
                "private" to dialogs.sharing(false) {},
                "portals" to dialogs.portals(true) {},
                "network" to dialogs.network(anchor.owner, destinations, 0, true, {}, {}),
                "last" to dialogs.network(anchor.owner, destinations, 1, true, {}, {}),
            ).mapValues { (_, screen) -> ArcMenus.prepareDialog(screen, true, screen.exitButton!!) }
            val summary = plain(screens.getValue("anchor").body.single().text)
            summary.codePoints().anyMatch { it in 0x100000..0x101fff } shouldBe true
            summary.codePoints().anyMatch { it == 0x10a005 } shouldBe true
            fun export(serialize: (Component) -> Any) = screens.mapValues { (_, screen) -> mapOf(
                "title" to serialize(screen.title), "columns" to screen.columns,
                "body" to screen.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
                "inputs" to screen.inputs.map { mapOf("id" to it.id.value, "label" to serialize(it.label),
                    "initial" to it.initial, "width" to it.width) },
                "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "text" to serialize(it.label),
                    "tooltip" to serialize(it.tooltip), "width" to it.width) },
                "exit" to screen.exitButton?.let { mapOf("text" to serialize(it.label), "width" to it.width) },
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

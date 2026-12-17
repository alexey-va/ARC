package ru.arc.landsui

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.config.ConfigManager
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class LandsUiCommandMenusTest : StringSpec({
    "command entries reuse native screens and explicit area identity without selecting or mutating land" {
        MockBukkitTestRuntime.open().use {
            val data = Files.createTempDirectory("lands-command-menus")
            val player = mockk<Player>(relaxed = true)
            val owner = UUID.randomUUID()
            every { player.uniqueId } returns owner
            val land = LandsUiLand("selected-land", "Дом", owner, 3, 64, setOf(owner), 20, 0.0, true)
            val context = LandsUiContext(land.id, LandsUiAccess.MEMBER, "selected-area")
            val gateway = mockk<LandsUiGateway>(relaxed = true)
            every { gateway.commandContext(player, any()) } returns context
            every { gateway.managementView(player, context) } returns landsUiTestView(context, land,
                permissions = setOf(LandsUiPermission.TRUST, LandsUiPermission.RENAME, LandsUiPermission.DESCRIPTION,
                    LandsUiPermission.LEAVE, LandsUiPermission.DELETE))
            every { gateway.inspectedLand(player) } returns null
            val settings = try {
                ConfigManager.clear()
                LandsUiConfig.load(data).snapshot()
            } finally { ConfigManager.clear() }
            Tasks.install(mockk<TaskScheduler>(relaxed = true))
            var screen: PaperDialogScreen? = null
            mockkObject(ArcMenus)
            val controller = LandsUiController(settings, gateway)
            try {
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screen = secondArg() }
                mapOf(
                    LandsUiDestination.OVERVIEW to "lands.details",
                    LandsUiDestination.ADD_MEMBER to "lands.add",
                    LandsUiDestination.MEMBERS to "lands.members",
                    LandsUiDestination.RULES to "lands.rules",
                    LandsUiDestination.ROLES to "lands.roles",
                    LandsUiDestination.ENVIRONMENT to "lands.environment",
                    LandsUiDestination.TERRITORY to "lands.territory",
                    LandsUiDestination.SETTINGS to "lands.settings",
                    LandsUiDestination.RENAME to "lands.rename",
                    LandsUiDestination.DESCRIPTION to "lands.description",
                    LandsUiDestination.LEAVE to "lands.confirm-leave",
                    LandsUiDestination.DELETE to "lands.confirm-delete",
                    LandsUiDestination.AREAS to "lands.areas",
                    LandsUiDestination.ROOT to "lands.home",
                    LandsUiDestination.CREATE to "lands.create",
                    LandsUiDestination.GUIDE to "lands.guide",
                ).forEach { (destination, expectedId) ->
                    controller.openCommand(player, LandsUiCommandRoute(destination, "Green_House"))
                    checkNotNull(screen).id shouldBe expectedId
                }
                verify(exactly = 13) { gateway.commandContext(player, "Green_House") }
                every { gateway.currentLandId(player) } returns null
                controller.openCommand(player, LandsUiCommandRoute(LandsUiDestination.CURRENT))
                checkNotNull(screen).id shouldBe "lands.home"
                controller.openArea(player, land.id, context.areaId!!)
                checkNotNull(screen).id shouldBe "lands.details"
                controller.openCommand(player, LandsUiCommandRoute(LandsUiDestination.AREAS))
                val click = mockk<PaperDialogClickContext>(relaxed = true)
                val areaContext = context.copy(areaOnly = true)
                every { gateway.managementView(player, areaContext) } returns
                    landsUiTestView(areaContext, land, permissions = setOf(LandsUiPermission.TRUST))
                checkNotNull(screen).buttons.single { it.id.value == "area_0" }.onClick.handle(click)
                checkNotNull(screen).id shouldBe "lands.area-default"
                checkNotNull(screen).buttons.map { it.id.value } shouldBe
                    listOf("members", "add_member", "roles", "rules", "environment")
                checkNotNull(screen).buttons.single { it.id.value == "environment" }.onClick.handle(click)
                checkNotNull(screen).id shouldBe "lands.environment"
                val subarea = context.copy(areaId = "garden")
                every { gateway.managementView(player, subarea) } returns landsUiTestView(subarea, land).copy(
                    areas = listOf(LandsUiArea("garden", "Сад", false)),
                )
                controller.openArea(player, land.id, "garden")
                checkNotNull(screen).id shouldBe "lands.area-details"
                every { gateway.commandContext(player, "missing") } returns null
                controller.openCommand(player, LandsUiCommandRoute(LandsUiDestination.ADD_MEMBER, "missing"))
                checkNotNull(screen).id shouldBe "lands.home"
                verify(exactly = 1) { gateway.currentLandId(player) }
                verify(exactly = 0) { gateway.select(player, any()) }
                verify(exactly = 0) { gateway.change(player, any(), any()) }
            } finally {
                controller.close()
                Tasks.reset()
                unmockkObject(ArcMenus)
                ConfigManager.clear()
                data.toFile().deleteRecursively()
            }
        }
    }

    "root keeps literal names, separates sections and changes expansion only by explicit selection" {
        MockBukkitTestRuntime.open().use {
            val data = Files.createTempDirectory("lands-root-menu")
            val player = mockk<Player>(relaxed = true)
            val owner = UUID.randomUUID()
            every { player.uniqueId } returns owner
            every { player.hasPermission("lands.command.edit") } returns true
            every { player.hasPermission("lands.admin.command.edit") } returns false
            var land = LandsUiLand("owned", "<red>Долина</red>", owner, 3, 64, setOf(owner), 20, 0.0, false)
            val context = LandsUiContext(land.id, LandsUiAccess.MEMBER)
            val gateway = mockk<LandsUiGateway>(relaxed = true)
            every { gateway.lands(player) } answers { listOf(land) }
            every { gateway.inspectedLand(player) } answers { land }
            every { gateway.playerName(owner) } returns "<gold>Builder</gold>"
            every { gateway.managementView(player, context) } answers {
                landsUiTestView(context, land, permissions = setOf(LandsUiPermission.CLAIM))
            }
            every { gateway.select(player, land.id) } answers { land = land.copy(selected = true); true }
            val settings = try {
                ConfigManager.clear()
                LandsUiConfig.load(data).snapshot()
            } finally { ConfigManager.clear() }
            Tasks.install(mockk<TaskScheduler>(relaxed = true))
            var screen: PaperDialogScreen? = null
            val exports = linkedMapOf<String, Any>()
            mockkObject(ArcMenus)
            val controller = LandsUiController(settings, gateway)
            try {
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screen = secondArg() }
                controller.openRoot(player)
                val root = checkNotNull(screen)
                val firstRows = listOf("settlements", "settlements_right", "land_0", "fill_lands", "actions", "actions_right")
                root.buttons.map { it.id.value } shouldBe firstRows + listOf("create", "claim_get", "inspect", "guide")
                val first = root.buttons.single { it.id.value == "land_0" }
                plain(first.label) shouldBe "○ <red>Долина</red> (<gold>Builder</gold>) ›"
                plain(first.tooltip).contains("<gold>Builder</gold>") shouldBe true
                root.body.any { plain(it.text).contains("/lands ") } shouldBe false
                verify(exactly = 0) { gateway.select(player, any()) }
                verify(exactly = 0) { gateway.giveClaimBlock(player) }

                val click = mockk<PaperDialogClickContext>(relaxed = true)
                first.onClick.handle(click)
                val card = checkNotNull(screen)
                card.id shouldBe "lands.details"
                verify(exactly = 0) { gateway.select(player, any()) }
                card.buttons.single { it.id.value == "select" }.onClick.handle(click)
                verify(exactly = 1) { gateway.select(player, land.id) }
                checkNotNull(screen).buttons.any { it.id.value == "select" } shouldBe false
                checkNotNull(screen).body.any { plain(it.text).contains("✔ Выбран") } shouldBe true

                land = land.copy(name = "Северная долина")
                every { ArcMenus.dialogDecoration } returns DialogDecoration.library()
                every { gateway.playerName(owner) } returns "BuilderAlex"
                controller.openRoot(player)
                exports["root-nearby"] = exportLandsDialogScreen(checkNotNull(screen))
                every { player.hasPermission("lands.command.invites.menu") } returns true
                every { gateway.invitations(player) } returns listOf(
                    LandsUiInvitation("invited", "Лесная гавань", owner, 123L, LandsUiInviteIntent.TRUST),
                )
                controller.openRoot(player)
                checkNotNull(screen).buttons.map { it.id.value } shouldBe
                    firstRows + listOf("create", "claim_get", "inspect", "guide", "invites", "native")
                exports["root-inbox"] = exportLandsDialogScreen(checkNotNull(screen))
                checkNotNull(screen).buttons.single { it.id.value == "invites" }.onClick.handle(click)
                checkNotNull(screen).id shouldBe "lands.invites"
                every { player.hasPermission("lands.command.invites.menu") } returns false
                every { gateway.invitations(player) } returns emptyList()
                every { gateway.inspectedLand(player) } returns null
                controller.openRoot(player)
                checkNotNull(screen).buttons.map { it.id.value } shouldBe
                    firstRows + listOf("create", "claim_get", "guide", "fill_actions")
                exports["root-away"] = exportLandsDialogScreen(checkNotNull(screen))
                every { player.hasPermission("lands.command.menu") } returns true
                land = land.copy(name = "ДолинаСеверныхСтроителей")
                controller.openRoot(player)
                checkNotNull(screen).buttons.any { it.id.value == "native" } shouldBe true
                exports["root-away-long"] = exportLandsDialogScreen(checkNotNull(screen))
                val longEntry = checkNotNull(screen).buttons.single { it.id.value == "land_0" }
                plain(longEntry.label).contains(land.name) shouldBe true
                plain(longEntry.label).contains("BuilderAlex") shouldBe false
                plain(longEntry.tooltip).contains("BuilderAlex") shouldBe true
                land = land.copy(name = "Северная долина", selected = false)
                controller.openDetails(player, land.id)
                exports["selection-card"] = exportLandsDialogScreen(checkNotNull(screen))
                checkNotNull(screen).buttons.single { it.id.value == "territory" }.onClick.handle(click)
                checkNotNull(screen).buttons.single { it.id.value == "mainblock" }.onClick.handle(click)
                checkNotNull(screen).id shouldBe "lands.mainblock"
                checkNotNull(screen).buttons.map { it.id.value } shouldBe listOf("lands")
                exports["claim-block-guide"] = exportLandsDialogScreen(checkNotNull(screen))
                controller.openDetails(player, land.id)
                every { gateway.select(player, land.id) } returns false
                checkNotNull(screen).buttons.single { it.id.value == "select" }.onClick.handle(click)
                checkNotNull(screen).id shouldBe "lands.home"
                verify(exactly = 0) { gateway.change(player, any(), any()) }

                clearMocks(gateway, answers = false)
                val bay = UUID.randomUUID()
                val river = UUID.randomUUID()
                every { gateway.playerName(owner) } returns "Alexey23"
                every { gateway.playerName(bay) } returns "Mira"
                every { gateway.playerName(river) } returns "FoxCraft"
                every { player.hasPermission("lands.command.menu") } returns true
                every { player.hasPermission("lands.command.map") } returns true
                every { player.hasPermission("lands.command.list") } returns true
                every { gateway.supportsMap(player) } returns true
                every { gateway.inspectedLand(player) } returns land
                val sample = listOf(
                    land.copy(name = "Кедровый бор", selected = true, chunks = 18),
                    land.copy(id = "bay", name = "Северная бухта", ownerId = bay, chunks = 12),
                    land.copy(id = "river", name = "Заречье", ownerId = river, chunks = 6),
                )
                every { gateway.lands(player) } returns sample
                val presentation = ArcDialogPresentation("arc:dialog_ui")
                fun current() = checkNotNull(screen)
                fun ids() = current().buttons.map { it.id.value }
                fun press(id: String) = current().buttons.single { it.id.value == id }.onClick.handle(click)
                fun capture(name: String) {
                    exports[name] = exportLandsDialogScreen(presentation.screen(current(), false))
                }
                controller.openRoot(player)
                val headings = listOf("settlements", "settlements_right", "actions", "actions_right")
                val entries = listOf("land_0", "land_1", "land_2", "fill_lands")
                val actions = listOf("create", "claim_get", "inspect", "guide", "directory", "directory_top", "native", "fill_actions")
                fun siblingCount(node: Component): Int = maxOf(node.children().size, node.children().maxOfOrNull(::siblingCount) ?: 0)
                current().buttons.all { siblingCount(it.label) <= 64 } shouldBe true
                current().columns shouldBe 2
                current().buttons.all { it.width == 202 } shouldBe true
                ids() shouldBe headings.take(2) + entries + headings.drop(2) + actions
                val summary = plain(current().body.single().text)
                listOf("Поселения", "Под защитой", "36 чанков", "Выбран приват", "Кедровый бор").forEach {
                    summary.contains(it) shouldBe true
                }
                summary.contains("Для расширения") shouldBe false
                plain(current().buttons.single { it.id.value == "inspect" }.label).contains("Приват тут") shouldBe true
                val filler = current().buttons.single { it.id.value == "fill_lands" }
                plain(filler.label).codePoints().anyMatch { it == 0xF9090 } shouldBe true
                capture("root-three")
                val example = sample.zip(listOf("Judas" to 85, "Pacifist" to 20, "Тест" to 8)) { entry, (name, count) ->
                    entry.copy(name = name, chunks = count)
                }
                every { gateway.lands(player) } returns example
                every { gateway.inspectedLand(player) } returns example[1]
                controller.openRoot(player)
                plain(current().body.single().text).contains("113 чанков") shouldBe true
                plain(current().buttons.single { it.id.value == "inspect" }.label).contains("Pacifist") shouldBe true
                capture("root-example")
                every { gateway.lands(player) } returns sample
                every { gateway.inspectedLand(player) } returns land
                every { player.hasPermission("lands.admin.command.edit") } returns true
                controller.openRoot(player)
                ids().takeLast(2) shouldBe listOf("native", "admin_search")
                capture("root-admin")
                every { player.hasPermission("lands.admin.command.edit") } returns false
                controller.openRoot(player)
                press("guide")
                fun assertFrame(name: String) {
                    val body = current().body.single().text
                    (siblingCount(body) <= 64) shouldBe true
                    val lines = plain(body).lines()
                    lines.first().count { it == '\uE551' } shouldBe 39
                    lines.first().contains('\uE553') shouldBe true
                    lines.last().contains('\uE55E') shouldBe true
                    capture(name)
                }
                assertFrame("guide")
                for (topic in listOf("create", "expand", "members", "commands")) {
                    press("guide_$topic")
                    assertFrame("guide-$topic")
                    controller.openRoot(player)
                    press("guide")
                }
                controller.openRoot(player)
                repeat(3) {
                    press("settlements_right")
                    ids() shouldBe headings + actions
                    press("actions")
                    ids() shouldBe headings
                    capture("root-folded")
                    press("settlements")
                    ids() shouldBe headings.take(2) + entries + headings.drop(2)
                    press("actions_right")
                    ids() shouldBe headings.take(2) + entries + headings.drop(2) + actions
                }
                verify(exactly = 0) { gateway.select(player, any()) }
                verify(exactly = 0) { gateway.giveClaimBlock(player) }
                every { gateway.lands(player) } returns sample.take(2)
                controller.openRoot(player)
                ids().filter { it.startsWith("fill_") } shouldBe listOf("fill_actions")
                capture("root-two")
                every { gateway.lands(player) } returns emptyList()
                every { gateway.inspectedLand(player) } returns null
                every { gateway.supportsMap(player) } returns false
                controller.openRoot(player)
                ids() shouldBe listOf("create", "claim_get", "guide", "directory", "directory_top", "native")
                plain(current().body.first().text).contains("0 чанков") shouldBe true
                capture("root-first")
                press("create")
                capture("create")
                every { click.text(any()) } returns ""
                press("create_submit")
                current().id shouldBe "lands.create"
                plain(current().body.last().text).contains("5–24") shouldBe true
                capture("create-invalid")
                controller.openRoot(player)
                every { gateway.execute(player, "lands menu main") } returns true
                press("native")
                verify(exactly = 0) { gateway.execute(player, any()) }
                press("native_main")
                verify(exactly = 1) { gateway.execute(player, "lands menu main") }
                controller.openRoot(player)
                press("native")
                every { player.hasPermission("lands.command.menu") } returns false
                press("native_main")
                verify(exactly = 1) { gateway.execute(player, "lands menu main") }
                every { player.hasPermission(match<String> { it.startsWith("lands.command.") }) } returns true
                every { gateway.lands(player) } returns sample
                every { gateway.land(player, land.id) } returns sample.first()
                every { gateway.commandContext(player, null) } returns context
                every { gateway.toolRights(player, land.id) } returns LandsToolRights(true, true, true, null, null, null)
                every { gateway.toolPlace(player) } returns LandsToolPlace(UUID.randomUUID(), "survival", 3, 5, 6, "1", "Сад", null, null)
                every { gateway.supportsMap(player) } returns true
                controller.openRoot(player)
                press("native")
                capture("tools")
                ids().contains("plots") shouldBe true
                for (section in listOf("settlement", "people", "borders", "travel", "market", "diplomacy")) {
                    press(section)
                    capture("tools-$section")
                    controller.openRoot(player)
                    press("native")
                }
                press("people")
                press("trust")
                every { click.text(PaperDialogInputId.of("argument")) } returns "Mira"
                every { click.text(PaperDialogInputId.of("days")) } returns "4"
                press("next")
                capture("tools-review")
                every { gateway.land(player, land.id) } returns sample.first().copy(selected = false)
                press("confirm")
                verify(exactly = 0) { gateway.execute(player, "lands member trust Mira all 4d") }
                every { gateway.land(player, land.id) } returns sample.first()
                controller.openRoot(player)
                press("native")
                press("people")
                press("trust")
                press("next")
                press("confirm")
                verify(exactly = 1) { gateway.execute(player, "lands member trust Mira all 4d") }

                val output = Path.of("build/reports/lands-command-ui/screens.json")
                Files.createDirectories(output.parent)
                Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(exports))
            } finally {
                controller.close()
                Tasks.reset()
                unmockkObject(ArcMenus)
                ConfigManager.clear()
                data.toFile().deleteRecursively()
            }
        }
    }
})

private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)

internal fun exportLandsDialogScreen(screen: PaperDialogScreen): Map<String, Any> {
    val mini = MiniMessage.miniMessage()
    val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
    val exit = screen.exitButton
    return mapOf(
        "id" to screen.id, "title" to legacy.serialize(screen.title), "columns" to screen.columns,
        "body" to screen.body.map { mapOf("text" to legacy.serialize(it.text), "font-source" to mini.serialize(it.text), "width" to it.width) },
        "inputs" to screen.inputs.map { mapOf("id" to it.id.value, "label" to legacy.serialize(it.label), "width" to it.width) },
        "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "text" to legacy.serialize(it.label),
            "tooltip" to legacy.serialize(it.tooltip), "font-source" to mini.serialize(it.label), "width" to it.width) },
        "exit" to mapOf("text" to legacy.serialize(exit?.label ?: Component.text("Закрыть")),
            "tooltip" to legacy.serialize(exit?.tooltip ?: Component.empty()), "width" to (exit?.width ?: 200)),
    )
}

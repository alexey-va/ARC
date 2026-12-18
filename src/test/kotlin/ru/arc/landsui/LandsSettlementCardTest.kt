package ru.arc.landsui

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.levels.Level
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture

class LandsSettlementCardTest : StringSpec({
    "level order selects the same scene in both sizes and never changes the facts" {
        val panel = PaperDialogBody(Component.text("Чанки 15"))
        val motto = "За мостом всегда горит свет"
        val plain = PlainTextComponentSerializer.plainText()
        var level: Level? = null
        panoramaStage(null) shouldBe 0
        repeat(7) { i ->
            val previous = level
            level = mockk<Level>().also { every { it.previous } returns previous }
            val stage = panoramaStage(level)
            stage shouldBe i.coerceAtMost(4)
            for (large in listOf(false, true)) {
                val text = plain.serialize(settlementCard(panel, stage, motto, large, true).text)
                text.codePointAt(0) shouldBe (if (large) 0x10C010 else 0x10C000) + stage
                text.substringBefore('«').count { it == '\n' } shouldBe if (large) 12 else 6
                text.endsWith("«$motto»\n\nЧанки 15") shouldBe true
            }
        }
        settlementCard(panel, 0, null, false, false) shouldBe panel
        plain.serialize(settlementCard(panel, 2, motto, false, false).text) shouldBe "«$motto»\n\nЧанки 15"
        plain.serialize(settlementCard(panel, 2, null, true, true).text).contains("«") shouldBe false
    }

    "a public motto is a single line, with no markup, pack characters or layout controls" {
        validLandMotto("Ёлки, дома — 2026!") shouldBe true
        validLandMotto("Ж".repeat(36)) shouldBe true
        for (invalid in listOf(" ", "", " ещё", "Ж".repeat(37), "<red>Дом", "§cДом", "Две\nстроки",
            "Aa\u200B", "A\u202EB", "\uE537", Character.toString(0x10C000))) {
            validLandMotto(invalid) shouldBe false
        }
    }

    "saving resolves ownership and land identity again instead of trusting the open editor" {
        MockBukkitTestRuntime.open().use {
            val actor = UUID.randomUUID()
            val player = mockk<Player>()
            every { player.uniqueId } returns actor
            val land = LandsUiLand("demo", "Берег", actor, 8, 30, setOf(actor), 10, 0.0, true)
            val context = LandsUiContext(land.id, LandsUiAccess.MEMBER)
            val store = mockk<LandsMottos>()
            val gateway = spyk(BukkitLandsUiGateway(mockk<LandsIntegration>(), mottos = store))
            var current: LandsUiManagementView? = landsUiTestView(context, land)
            every { gateway.managementView(player, context) } answers { current }
            every { store.save("demo", null, "Девиз") } returns CompletableFuture.completedFuture(LandsUiChangeResult.APPLIED)
            fun save() = gateway.saveMotto(player, context, null, "Девиз").getNow(null)
            save() shouldBe LandsUiChangeResult.APPLIED
            current = landsUiTestView(context, land.copy(ownerId = UUID.randomUUID()))
            save() shouldBe LandsUiChangeResult.DENIED
            current = null
            save() shouldBe LandsUiChangeResult.NOT_FOUND
            verify(exactly = 1) { store.save(any(), any(), any()) }
        }
    }

    "the owner edits an independent public motto and stale completions do not steal the dialog" {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = UUID.randomUUID()
            val guest = UUID.randomUUID()
            val land = LandsUiLand("demo", "HouseofFallen", owner, 9663, 10000, setOf(owner, guest), 30, 0.0, true)
            val context = LandsUiContext(land.id, LandsUiAccess.MEMBER)
            val motto = "За мостом всегда горит свет"
            var view = landsUiTestView(context, land, LandsUiPermission.entries.toSet())
                .copy(description = "Добро пожаловать", panorama = 4, motto = motto, viewerRole = "Владелец", areaName = "Основной")
            view.canEditMotto(owner) shouldBe true
            view.canEditMotto(guest) shouldBe false
            view.copy(context = context.copy(access = LandsUiAccess.CURRENT)).canEditMotto(owner) shouldBe false
            view.copy(context = context.copy(areaOnly = true)).canEditMotto(owner) shouldBe false
            val admin = view.copy(context = context.copy(access = LandsUiAccess.ADMIN))
            admin.canEditMotto(guest) shouldBe true
            admin.copy(permissions = emptySet()).canEditMotto(guest) shouldBe false
            val player = mockk<Player>(relaxed = true)
            every { player.uniqueId } returns owner
            every { player.isOnline } returns true
            val gateway = mockk<LandsUiGateway>(relaxed = true)
            every { gateway.managementView(player, context) } answers { view }
            every { gateway.playerName(owner) } returns "IIILV"
            var response = CompletableFuture<LandsUiChangeResult>()
            every { gateway.saveMotto(player, context, any(), any()) } answers { response }
            Tasks.install(BukkitTaskScheduler(paper.createSimplePlugin("MottoTest")))
            val controller = LandsUiController(LandsUiConfig.defaults(), gateway)
            val theme = ArcDialogPresentation("arc:dialog_ui")
            mockkObject(ArcMenus)
            try {
                lateinit var screen: PaperDialogScreen
                var dismiss: () -> Unit = {}
                every { ArcMenus.dialogDecoration } returns theme.decoration
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers {
                    dismiss()
                    screen = secondArg()
                    dismiss = arg(4)
                }
                fun press(id: String, input: String? = null) {
                    val click = mockk<PaperDialogClickContext>(relaxed = true)
                    every { click.player } returns player
                    every { click.text(any()) } returns input
                    screen.buttons.single { it.id.value == id }.onClick.handle(click)
                }
                val exports = linkedMapOf<String, Any>()
                fun capture(name: String) {
                    exports[name] = exportLandsDialogScreen(theme.screen(screen, true))
                }
                controller.openDetails(player, land.id)
                capture("owner")
                val facts = PlainTextComponentSerializer.plainText().serialize(screen.body.first().text)
                facts.lines().size shouldBe 9
                facts.codePointAt(0) shouldBe 0x10C004
                facts.contains("«За мостом всегда") shouldBe true
                facts.contains("горит свет»") shouldBe true
                press("settings")
                capture("settings")
                press("motto")
                capture("motto")
                screen.id shouldBe "lands.motto"
                screen.inputs.single().initial shouldBe motto
                screen.inputs.single().maxLength shouldBe 36
                press("save", "<red>плохой")
                screen.id shouldBe "lands.motto"
                screen.inputs.single().initial shouldBe "<red>плохой"
                verify(exactly = 0) { gateway.saveMotto(any(), any(), any(), any()) }
                press("save", "  У реки  ")
                verify { gateway.saveMotto(player, context, motto, "У реки") }
                screen.id shouldBe "lands.motto"
                screen.inputs.isEmpty() shouldBe true
                view = view.copy(motto = "У реки")
                response.complete(LandsUiChangeResult.APPLIED)
                paper.performTicks(2)
                screen.id shouldBe "lands.details"
                val body = screen.body.joinToString { PlainTextComponentSerializer.plainText().serialize(it.text) }
                body.contains("«У реки»") shouldBe true
                body.contains("Добро пожаловать") shouldBe true
                response = CompletableFuture()
                press("settings")
                press("motto")
                press("clear_motto")
                verify { gateway.saveMotto(player, context, "У реки", null) }
                dismiss()
                response.complete(LandsUiChangeResult.APPLIED)
                paper.performTicks(2)
                screen.id shouldBe "lands.motto"
                screen.inputs.isEmpty() shouldBe true
                every { player.uniqueId } returns guest
                controller.openDetails(player, land.id)
                press("settings")
                screen.buttons.none { it.id.value == "motto" } shouldBe true
                verify(exactly = 0) { gateway.change(any(), any(), any()) }
                val output = Path.of("build/reports/lands-command-ui/mottos.json")
                Files.createDirectories(output.parent)
                Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(exports))
            } finally {
                controller.close()
                unmockkObject(ArcMenus)
                Tasks.reset()
            }
        }
    }
})

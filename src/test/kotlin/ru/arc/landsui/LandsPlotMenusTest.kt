package ru.arc.landsui

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class LandsPlotMenusTest : StringSpec({
    "unknown Lands bindings cannot enable a toggle" {
        for (version in listOf(null, "8.9.6", "8.9.7", "9.4.0", "9.4.1")) {
            plotAutoMode(version, Any()) shouldBe null
            plotFullHeight(version, Any()) shouldBe null
        }
    }

    "plot commands pin the land, position, selection, permissions and exact affected chunks" {
        MockBukkitTestRuntime.open().use {
            val player = mockk<Player>(relaxed = true)
            val actor = UUID.randomUUID()
            val world = UUID.randomUUID()
            val land = LandsPlotTarget("one", "Северный берег", actor, 23)
            val base = LandsPlotSnapshot(land, world, "survival", -2, 4, land.id, 0, 8, -64..319, null,
                mayClaim = true, auto = LandsPlotAuto.OFF, inherit = true)
            val first = LandsPlotSnapshot.Point(world, -18, 60, 64)
            val second = LandsPlotSnapshot.Point(world, -16, 75, 74)
            val selection = LandsPlotSnapshot.Selection(first, second, true, fullHeight = false)
            val gateway = mockk<LandsUiGateway>(relaxed = true)
            var current = base
            var permitted = true
            var neighbor: String? = null
            val queried = mutableSetOf<Pair<Int, Int>>()
            var target = land.copy(id = "two", name = "Южный берег")
            val commands = mutableListOf<String>()
            every { player.uniqueId } returns actor
            every { player.hasPermission(any<String>()) } answers { permitted }
            every { gateway.plotSnapshot(player) } answers { current }
            every { gateway.plotMergeTarget("Южный берег") } answers { target }
            every { gateway.plotOwner(player, any(), any()) } answers {
                queried += secondArg<Int>() to thirdArg<Int>()
                if (secondArg<Int>() == -2 && thirdArg<Int>() == 4) land.id else neighbor
            }
            every { gateway.execute(player, any()) } answers {
                commands += secondArg<String>()
                true
            }
            val menus = LandsPlotMenus(LandsUiConfig.defaults(), gateway)
            val click = mockk<PaperDialogClickContext>(relaxed = true)
            every { click.player } returns player
            var screen: PaperDialogScreen? = null
            fun active() = checkNotNull(screen)
            fun press(id: String, value: String = "", upper: String = "") {
                every { click.text(PaperDialogInputId.of("value")) } returns value
                every { click.text(PaperDialogInputId.of("upper")) } returns upper
                active().buttons.single { it.id.value == id }.onClick.handle(click)
            }
            mockkObject(ArcMenus)
            try {
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screen = secondArg() }
                menus.open(player)
                val exports = linkedMapOf("plots" to exportLandsDialogScreen(active()))
                active().buttons.none { it.id.value == "claim_selection" } shouldBe true
                press("claim_radius")
                for (bad in listOf("0", "-1", "9", "1 confirm", "1\n2", "99999999999")) {
                    press("review", bad)
                    active().id shouldBe "lands.plots-claim_radius"
                }
                press("review", "2")
                active().id shouldBe "lands.plots-confirm"
                exports["plots-radius-confirm"] = exportLandsDialogScreen(active())
                commands shouldBe emptyList()
                press("confirm")
                commands.single() shouldBe "lands claim radius 2"
                commands.clear()

                for ((id, command) in mapOf("on" to "selection", "claim_auto" to "claim auto",
                    "unclaim_auto" to "unclaim auto", "fill" to "claim fill", "expand" to "claim expand 2",
                    "unclaim_radius" to "unclaim radius 2")) {
                    menus.open(player)
                    press(id)
                    if (id == "expand" || id == "unclaim_radius") press("review", "2")
                    commands shouldBe emptyList()
                    press("confirm")
                    commands.single() shouldBe "lands $command"
                    commands.clear()
                }

                for (changed in listOf(base.copy(x = 4), base.copy(world = UUID.randomUUID()),
                    base.copy(land = land.copy(id = "other")), base.copy(land = land.copy(name = "Другое")),
                    base.copy(land = land.copy(chunks = 24)), base.copy(mayClaim = false),
                    base.copy(selection = selection))) {
                    current = base
                    menus.open(player)
                    press("all")
                    current = changed
                    press("confirm", land.name)
                    active().id shouldBe "lands.plots"
                }
                current = base
                menus.open(player)
                press("all")
                press("confirm", "other")
                active().id shouldBe "lands.plots-confirm"
                commands shouldBe emptyList()
                press("confirm", land.name)
                commands.single() shouldBe "lands unclaim all confirm"
                commands.clear()

                current = base.copy(auto = LandsPlotAuto.UNCLAIM)
                menus.open(player)
                active().buttons.none { it.id.value == "claim_auto" } shouldBe true
                press("unclaim_auto")
                current = base // Lands stopped the mode while the confirmation was visible.
                press("confirm")
                commands shouldBe emptyList()
                current = base.copy(auto = null, selection = selection.copy(fullHeight = null))
                menus.open(player)
                active().buttons.none { it.id.value in setOf("claim_auto", "unclaim_auto", "full", "height",
                    "claim_radius", "unclaim_radius") } shouldBe true
                current = base.copy(selection = selection.copy(second = second.copy(x = 32000)))
                menus.open(player)
                queried.clear()
                press("claim_selection")
                queried.isEmpty() shouldBe true
                active().id shouldBe "lands.plots"
                // In Lands the lower horizontal boundary is excluded, even at negative coordinates.
                current = base.copy(selection = selection.copy(first = first.copy(x = -17, z = 63)))
                menus.open(player)
                queried.clear()
                press("claim_selection")
                queried shouldBe setOf(-1 to 4)
                current = base.copy(selection = selection)
                menus.open(player)
                exports["plots-selection"] = exportLandsDialogScreen(active())
                active().buttons.none { it.id.value in setOf("claim_radius", "unclaim_radius", "expand", "fill",
                    "claim_auto") } shouldBe true
                for ((id, command) in mapOf("off" to "selection", "full" to "selection expand",
                    "claim_selection" to "claim", "unclaim_selection" to "unclaim")) {
                    press(id)
                    commands shouldBe emptyList()
                    press("confirm")
                    commands.single() shouldBe "lands $command"
                    commands.clear()
                    menus.open(player)
                }
                press("unclaim_selection")
                current = current.copy(selection = selection.copy(first = first.copy(y = 59)))
                press("confirm")
                press("unclaim_selection")
                neighbor = land.id
                press("confirm")
                neighbor = "foreign"
                press("unclaim_selection")
                active().id shouldBe "lands.plots"
                commands shouldBe emptyList()
                neighbor = null
                current = base.copy(selection = selection.copy(fullHeight = true))
                menus.open(player)
                active().buttons.none { it.id.value == "height" } shouldBe true
                current = base.copy(selection = selection.copy(first = second, second = first))
                menus.open(player)
                press("height")
                press("review", "-65", "120")
                active().id shouldBe "lands.plots-height"
                press("review", "100", "40")
                active().id shouldBe "lands.plots-height"
                press("review", "61", "120")
                active().id shouldBe "lands.plots-height"
                press("review", "60", "75")
                active().id shouldBe "lands.plots-height"
                press("review", "-50", "120")
                press("confirm")
                commands.single() shouldBe "lands selection expand 110 45"
                commands.clear()

                current = base
                menus.open(player)
                press("merge")
                press("review", "Чужой\nconfirm")
                active().id shouldBe "lands.plots-merge"
                press("review", target.name)
                target = target.copy(id = "replacement")
                press("confirm")
                press("merge")
                press("review", target.name)
                press("confirm")
                commands.single() shouldBe "lands claim merge Южный_берег"
                commands.clear()

                menus.open(player)
                press("fill")
                permitted = false
                press("confirm")
                commands shouldBe emptyList()
                active().buttons.isEmpty() shouldBe true
                verify(exactly = 0) { gateway.select(player, any()) }
                verify(exactly = 0) { gateway.selectAndExecute(player, any(), any()) }
                val output = Path.of("build/reports/lands-command-ui/plots.json")
                Files.createDirectories(output.parent)
                Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(exports))
            } finally {
                unmockkObject(ArcMenus)
            }
        }
    }
})

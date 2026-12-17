package ru.arc.landsui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.land.rental.offer.types.RentedState
import me.angeschossen.lands.api.land.rental.offer.types.SoldState
import org.bukkit.entity.Player
import ru.arc.PortalData
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class LandsToolsMenuTest : StringSpec({
    "creation waits within the active flow, ignores other memberships and does not steal focus after dismissal" {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.install(BukkitTaskScheduler(paper.createSimplePlugin("CreationDialogTest")))
            val player = paper.addPlayer("Mira")
            val actor = player.uniqueId
            val gateway = mockk<LandsUiGateway>(relaxed = true)
            val other = LandsUiLand("other", "Берег", UUID.randomUUID(), 1, 24, setOf(actor), 8, 0.0, false)
            val created = other.copy(id = "mine", ownerId = actor)
            val controller = LandsUiController(LandsUiConfig.defaults(), gateway)
            val click = mockk<PaperDialogClickContext>()
            every { click.text(PaperDialogInputId.of("land_name")) } returns "Берег"
            every { gateway.execute(player, "lands create Берег") } returns true
            every { gateway.land(player, created.id) } returns created
            every { gateway.select(player, created.id) } returns true
            var lands: List<LandsUiLand> = emptyList()
            every { gateway.lands(player) } answers { lands }
            mockkObject(ArcMenus)
            try {
                lateinit var screen: PaperDialogScreen
                lateinit var dismiss: () -> Unit
                every { ArcMenus.ownsCurrentDialog(player) } returns true
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers {
                    screen = secondArg()
                    dismiss = arg(4)
                }
                fun submit() {
                    controller.openCommand(player, LandsUiCommandRoute(LandsUiDestination.CREATE))
                    val submit = screen.buttons.single()
                    submit.closeDialogBeforeAction shouldBe false
                    submit.onClick.handle(click)
                    screen.id shouldBe "lands.create"
                    screen.buttons.isEmpty() shouldBe true
                }
                submit()
                dismiss()
                lands = listOf(created)
                paper.performTicks(8)
                verify(exactly = 0) { gateway.select(player, any()) }
                lands = emptyList()
                submit()
                lands = listOf(other)
                paper.performTicks(3)
                verify(exactly = 0) { gateway.select(player, any()) }
                lands = listOf(other, created)
                paper.performTicks(5)
                screen.id shouldBe "lands.created"
                verify(exactly = 1) { gateway.select(player, "mine") }
            } finally {
                unmockkObject(ArcMenus)
                controller.close()
                Tasks.reset()
            }
        }
    }

    "a sold plot or another tenant's contract cannot be cancelled as rent" {
        MockBukkitTestRuntime.open().use { paper ->
            val actor = paper.addPlayer("Mira")
            val integration = mockk<LandsIntegration>()
            val area = mockk<Area>(relaxed = true)
            val gateway = BukkitLandsUiGateway(integration)
            every { integration.getArea(any<org.bukkit.Location>()) } returns area
            every { area.tenant } returns actor.uniqueId
            every { area.rentalOffer } returns mockk<SoldState>()
            gateway.toolPlace(actor)!!.rental shouldBe null
            val lease = mockk<RentedState>()
            every { lease.rentedMinutes } returns 90
            every { area.rentalOffer } returns lease
            gateway.toolPlace(actor)!!.rental shouldBe lease
            every { area.tenant } returns UUID.randomUUID()
            gateway.toolPlace(actor)!!.rental shouldBe null
        }
    }

    "native shortcuts are fixed player commands with role checks, bounded inputs and fresh confirmation targets" {
        MockBukkitTestRuntime.open().use {
            val actor = UUID.randomUUID()
            val player = mockk<Player>(relaxed = true)
            val gateway = mockk<LandsUiGateway>(relaxed = true)
            val land = LandsUiLand("mine", "Берег", actor, 3, 10, setOf(actor), 3, 0.0, true)
            every { player.uniqueId } returns actor
            every { player.hasPermission(any<String>()) } returns true
            every { gateway.lands(player) } returns listOf(land)
            every { gateway.land(player, land.id) } returns land
            every { gateway.commandContext(player, null) } returns LandsUiContext(land.id, LandsUiAccess.MEMBER)
            var access = LandsToolRights(true, true, true, null, null, null)
            var place = LandsToolPlace(UUID.randomUUID(), "survival", 3, 64, 5, "a", "Сад", mockk<RentedState>(), 90)
            every { gateway.toolPlace(player) } answers { place }
            every { gateway.toolRights(player, land.id) } answers { access }
            val commands = mutableListOf<String>()
            every { gateway.execute(player, capture(commands)) } returns true
            val settings = LandsUiConfig.defaults()
            val portals = mutableListOf<PortalData>()
            every { player.isOnline } returns true
            every { player.world } returns mockk()
            val menus = LandsToolsMenu(settings, gateway, LandsDirectoryMenus(settings, gateway) {}) { owner, enter ->
                openLandsSpawnPortal(owner, settings, { true }, enter) { id, data ->
                    id shouldBe actor
                    portals.add(data)
                }
            }
            val click = mockk<PaperDialogClickContext>(relaxed = true)
            var name = "Mira"
            var days = "3"
            every { click.text(PaperDialogInputId.of("argument")) } answers { name }
            every { click.text(PaperDialogInputId.of("days")) } answers { days }
            mockkObject(ArcMenus)
            try {
                lateinit var screen: PaperDialogScreen
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screen = secondArg() }
                fun press(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(click)
                fun visit(vararg ids: String) {
                    menus.open(player)
                    for (id in ids) press(id)
                }
                fun ids() = screen.buttons.map { it.id.value }
                visit("people", "trust")
                for (value in listOf("Mira all", "Mira\nbad", "Mira;op", "Mira/abc", "<red>", "x".repeat(17))) {
                    name = value
                    press("next")
                    screen.id shouldBe "lands.tools-input-trust"
                }
                name = "Mira"
                days = "31"
                press("next")
                screen.id shouldBe "lands.tools-input-trust"
                days = "1"
                press("next")
                access = access.copy(canInvite = false, canBan = false)
                press("confirm")
                visit("people")
                ids().any { it in setOf("trust", "ban", "unban") } shouldBe false
                visit("market", "cancel")
                place = place.copy(rental = mockk<RentedState>())
                press("confirm")
                visit("market", "cancel")
                place = place.copy(z = 6)
                press("confirm")
                visit("diplomacy", "declare")
                name = "Белая долина"
                press("next")
                access = access.copy(nationId = "n", nationName = "Лес", warId = "w")
                press("confirm")
                visit("diplomacy")
                ids().containsAll(listOf("war", "war_info", "flag")) shouldBe true
                ids().any { it in setOf("declare", "join", "decline", "nation", "leave") } shouldBe false
                commands.isEmpty() shouldBe true
                visit("people", "find_land", "next")
                visit("market", "cancel", "confirm")
                visit("settlement", "claims")
                visit("borders", "here")
                visit("diplomacy", "flag")
                visit("travel", "destination")
                for (value in listOf("Белая\nдолина", "Берег;op", "Берег/abc", "<red>", "я".repeat(33))) {
                    name = value
                    press("next")
                    screen.id shouldBe "lands.tools-input-destination"
                }
                portals.isEmpty() shouldBe true
                name = "Белая долина"
                press("next")
                val beforeEntry = listOf("lands info land Белая_долина", "lands rental cancel", "lands menu land claims",
                    "lands view here", "lands war info captureflag")
                commands shouldBe beforeEntry
                portals.single().requireEntry shouldBe true
                every { player.hasPermission("lands.command.spawn") } returns false
                portals.single().executeOwnerAction(actor, player)
                commands shouldBe beforeEntry
                every { player.hasPermission("lands.command.spawn") } returns true
                visit("travel", "destination", "next")
                portals.size shouldBe 2
                commands shouldBe beforeEntry
                name = "Другая цель"
                portals.last().executeOwnerAction(actor, player)
                commands shouldBe beforeEntry + "lands spawn Белая_долина"
                verify(exactly = 0) { gateway.select(player, any()) }
                verify(exactly = 0) { gateway.selectAndExecute(player, any(), any()) }
            } finally {
                unmockkObject(ArcMenus)
            }
        }
    }
})

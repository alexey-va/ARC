package ru.arc.landsui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.framework.blockutil.UnloadedPosition
import me.angeschossen.lands.api.land.ChunkCoordinate
import me.angeschossen.lands.api.land.Container
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.LandWorld
import me.angeschossen.lands.api.player.LandPlayer
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class LandsTerritoryMapTest : StringSpec({
    "north is up, negative coordinates floor and viewport edges are not land borders" {
        val f = TerritoryFixture { x, z -> x <= -1 && z <= -2 }
        val grid = f.map().grid("Вы на границе")
        grid.first() shouldBe "▓".repeat(19) + "█" + "▒".repeat(19)
        grid[8] shouldBe "█".repeat(20) + "▒".repeat(19)
        grid[9] shouldBe "▒".repeat(39)
        verify(exactly = 779) { f.container.hasChunk(any(), any()) }
        verify(exactly = 0) {
            f.container.chunks
            f.integration.getLandByUnloadedChunk(any(), any(), any())
            f.world.getChunkAt(any<Int>(), any<Int>())
        }
    }

    "a player just outside sees the nearby claim and the marker never implies ownership" {
        val f = TerritoryFixture { x, z -> x == 0 && z == -2 }
        val grid = f.map().grid("Вы вне поселения")
        grid[8] shouldBe "▒".repeat(20) + "█" + "▒".repeat(18)
    }

    "a single claim stays under the marker until the player crosses the chunk boundary" {
        val f = TerritoryFixture { x, z -> x == -1 && z == -2 }
        for (x in listOf(-16.0, -8.0, -0.01)) for (z in listOf(-32.0, -24.0, -16.01)) {
            every { f.player.location } returns Location(f.world, x, 65.0, z)
            val grid = f.map().grid("Вы на границе")
            grid[8][19] shouldBe '█'
            grid.sumOf { it.count { c -> c == '█' } } shouldBe 1
        }
        every { f.player.location } returns Location(f.world, 0.0, 65.0, -16.01)
        f.map().grid("Вы вне поселения")[8] shouldBe "▒".repeat(18) + "█" + "▒".repeat(20)
    }

    "each visible corner holds one whole chunk at the same scale" {
        val f = TerritoryFixture { x, z -> (x == -20 && z == -10) || (x == 18 && z == 6) }
        val grid = f.map().grid("Вы вне поселения")
        grid.first().first() shouldBe '█'
        grid.last().last() shouldBe '█'
        grid.sumOf { it.count { c -> c == '█' } } shouldBe 2
    }

    "eight north-up headings use the same arrow on the map and in the legend, including yaw wrap" {
        val f = TerritoryFixture { x, z -> x == -1 && z == -2 }
        val cases = listOf(0f to "🡻", 45f to "🡿", 90f to "🡸", 135f to "🡼",
            180f to "🡹", -135f to "🡽", -90f to "🡺", -45f to "🡾",
            -22.51f to "🡾", -22.5f to "🡻", 22.49f to "🡻", 22.5f to "🡿", 765f to "🡿")
        for ((yaw, arrow) in cases) {
            every { f.player.location } returns Location(f.world, -0.5, 65.0, -16.5, yaw, 30f)
            f.map().grid("Вы на границе", arrow)[8][19] shouldBe '█'
        }
    }

    "distant players see the claimed home, without a fictitious player marker" {
        val f = TerritoryFixture { x, z -> x == -17 && z == -33 }
        val home = mockk<UnloadedPosition>()
        every { f.land.spawnPosition } returns home
        every { home.worldName } returns "survival"
        every { home.x } returns -256.25
        every { home.z } returns -512.25
        val grid = f.map().grid("Вы за краем карты", arrow = null)
        grid[8][19] shouldBe '█'
        verify(exactly = 0) { f.container.chunks }
    }

    "same coordinates in another world do not reveal or mark the player's world" {
        val f = TerritoryFixture { x, z -> x == -1 && z == -2 }
        val other = mockk<World>()
        val remote = mockk<LandWorld>()
        val anchor = mockk<ChunkCoordinate>()
        every { other.uid } returns UUID.randomUUID()
        every { remote.world } returns other
        every { f.container.world } returns remote
        every { f.land.getContainer(f.world) } returns null
        every { f.land.containers } returns listOf(f.container)
        every { f.land.spawnPosition } returns null
        every { f.container.chunks } returns listOf(anchor)
        every { anchor.x } returns -1
        every { anchor.z } returns -2
        val grid = f.map().grid("Вы в другом мире", arrow = null)
        grid[8][19] shouldBe '█'
        every { f.container.chunks } returns emptyList<ChunkCoordinate>()
        f.integration.territoryMap(f.player, f.context) shouldBe null
    }

    "inspection, stale membership and admin access without permission never read claims" {
        val f = TerritoryFixture { _, _ -> true }
        every { f.player.hasPermission("lands.admin.command.edit") } returns false
        every { f.land.isTrusted(f.playerId) } returns false
        for (access in LandsUiAccess.entries) {
            f.integration.territoryMap(f.player, f.context.copy(access = access)) shouldBe null
        }
        verify(exactly = 0) { f.land.getContainer(any()) }
    }

    "the territory screen embeds the map above its existing actions" {
        MockBukkitTestRuntime.open().use {
            val claims = buildSet {
                for (x in -5..1) for (z in -4..0) add(x to z)
                removeAll(listOf(-5 to -4, -4 to -4, -1 to -4, -5 to -3, 1 to 0, 0 to 0, -4 to 0, -5 to 0))
                addAll(listOf(2 to -2, 2 to -3, 3 to -3))
            }
            val f = TerritoryFixture { x, z -> (x to z) in claims }
            val land = LandsUiLand(f.context.landId, "Лесной край", f.playerId, claims.size, 80, setOf(f.playerId), 12, 0.0, true)
            val view = landsUiTestView(f.context, land, setOf(LandsUiPermission.CLAIM, LandsUiPermission.UNCLAIM,
                LandsUiPermission.SET_SPAWN)).copy(areaName = "Лесная площадь",
                currentClaim = LandsUiClaim(land.id, f.world.uid, -1, -2))
            val gateway = mockk<LandsUiGateway>()
            every { gateway.managementView(f.player, f.context) } returns view
            every { f.player.location } returns Location(f.world, -0.5, 65.0, -16.5, -135f, 0f)
            val map = f.map()
            map.grid("Вы в поселении", "🡽")[8][19] shouldBe '▓'
            every { gateway.territoryMap(f.player, f.context) } returns map
            mockkObject(ArcMenus)
            try {
                every { ArcMenus.dialogDecoration } returns ru.arc.paper.menu.DialogDecoration.library()
                lateinit var shown: PaperDialogScreen
                every { ArcMenus.openDialog(f.player, any(), any(), any(), any()) } answers { shown = secondArg() }
                val menus = LandsManagementMenus(LandsUiConfig.defaults(), gateway, mockk()) {}
                menus.openPanelAction(f.player, f.context, LandsUiPanelAction.TERRITORY)
                shown.id shouldBe "lands.territory"
                shown.buttons.map { it.id.value } shouldBe listOf("claim", "unclaim", "setspawn", "mainblock")
                shown.exitButton?.id?.value shouldBe "back"
                fun body() = PlainTextComponentSerializer.plainText().serialize(shown.body.single().text)
                body().contains("Лесная площадь") shouldBe true
                body().contains("30 / 80 чанков") shouldBe true
                body().contains("Вы в поселении") shouldBe true
                exportPlayerDialog("territory", shown)

                val wide = (claims - (3 to -3)) + (17 to 5)
                every { f.container.hasChunk(any(), any()) } answers { (firstArg<Int>() to secondArg<Int>()) in wide }
                every { f.player.location } returns Location(f.world, -0.5, 65.0, -16.5, 180f, 0f)
                val overview = f.map()
                overview.grid("Вы в поселении", "🡹")[8][19] shouldBe '▓'
                every { gateway.territoryMap(f.player, f.context) } returns overview
                menus.openPanelAction(f.player, f.context, LandsUiPanelAction.TERRITORY)
                body().contains("🡹") shouldBe true
                exportPlayerDialog("territory-wide", shown)

                every { f.container.hasChunk(any(), any()) } answers { firstArg<Int>() == -1 && secondArg<Int>() == -2 }
                every { gateway.managementView(f.player, f.context) } returns view.copy(land = land.copy(chunks = 1))
                every { gateway.territoryMap(f.player, f.context) } returns f.map()
                menus.openPanelAction(f.player, f.context, LandsUiPanelAction.TERRITORY)
                body().contains("1 / 80 чанков") shouldBe true
                body().contains("Вы на границе") shouldBe true
                body().contains("🡹") shouldBe true
                exportPlayerDialog("territory-single", shown)

                every { gateway.territoryMap(f.player, f.context) } returns null
                menus.openPanelAction(f.player, f.context, LandsUiPanelAction.TERRITORY)
                body().contains("Лесная площадь") shouldBe true
                body().contains("1 / 80 чанков") shouldBe true
                body().contains("1 клетка") shouldBe false
                shown.buttons.map { it.id.value } shouldBe listOf("claim", "unclaim", "setspawn", "mainblock")
                shown.exitButton?.id?.value shouldBe "back"
            } finally {
                unmockkObject(ArcMenus)
            }
        }
    }
})

private fun LandsTerritoryMap.grid(status: String, arrow: String? = "🡻"): List<String> {
    val panel = body(
        LandsUiConfig.defaults(),
        Component.text("Регион") to Component.text("Лесная площадь"),
        Component.text("Территория") to Component.text("30 / 80 чанков"),
    )
    panel.width shouldBe LandsHomeLayout.TOTAL_WIDTH
    val plain = PlainTextComponentSerializer.plainText().serialize(panel.text)
    plain.contains(status) shouldBe true
    plain.contains("1 клетка = 1 чанк") shouldBe true
    plain.contains("↑ Север") shouldBe true
    plain.contains("2×2") shouldBe false
    plain.contains("◎") shouldBe false
    val markers = plain.codePoints().filter { it in 0x1F878..0x1F87F }.toArray().toList()
    markers shouldBe if (arrow == null) emptyList() else List(2) { arrow.codePointAt(0) }
    val lines = plain.lines()
    lines.size shouldBe 24
    lines.first().codePoints().anyMatch { it == 0xFA300 } shouldBe true
    lines[22].filter { it in "█▓▒" } shouldBe "█▓▒"
    val grid = lines.subList(4, 21).map { line ->
        line.filter { it in "█▓▒" }.also { it.length shouldBe 39 }
    }
    if (arrow != null) {
        val rewind = Character.toString(0xF0F14) + Character.toString(0xF0F11) // −8 and −1
        val pixel = Character.toString(0xF0F01)
        val offset = if (arrow == "🡹" || arrow == "🡻") pixel else ""
        val overlay = grid[8][19] + rewind + offset + arrow + pixel
        lines[2].contains(overlay) shouldBe true
        lines[12].contains(overlay) shouldBe true
        lines[12].substringBefore(overlay).count { it in "█▓▒" } shouldBe 19
    }
    return grid
}

private class TerritoryFixture(owns: (Int, Int) -> Boolean) {
    val integration = mockk<LandsIntegration>()
    val player = mockk<Player>()
    val playerId = UUID.randomUUID()
    val context = LandsUiContext("01KLAND", LandsUiAccess.MEMBER)
    val land = mockk<Land>()
    val world = mockk<World>()
    val container = mockk<Container>()

    init {
        val member = mockk<LandPlayer>()
        val id = mockk<ULID>()
        every { world.uid } returns UUID.randomUUID()
        every { world.name } returns "survival"
        every { player.uniqueId } returns playerId
        every { player.location } returns Location(world, -0.5, 65.0, -16.5)
        every { integration.getLandPlayer(playerId) } returns member
        every { member.lands } returns setOf(land)
        every { id.toString() } returns context.landId
        every { land.ulid } returns id
        every { land.exists() } returns true
        every { land.isTrusted(playerId) } returns true
        every { land.getContainer(world) } returns container
        every { container.hasChunk(any(), any()) } answers { owns(firstArg(), secondArg()) }
    }

    fun map() = checkNotNull(integration.territoryMap(player, context))
}

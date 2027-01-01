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
        val grid = f.map().grid("Вы на границе", close = false)
        grid.first() shouldBe "▓".repeat(11) + "█" + "▒".repeat(11)
        grid[5] shouldBe "█".repeat(11) + "@" + "▒".repeat(11)
        grid[6] shouldBe "▒".repeat(23)
        verify(exactly = 325) { f.container.hasChunk(any(), any()) }
        verify(exactly = 0) {
            f.container.chunks
            f.integration.getLandByUnloadedChunk(any(), any(), any())
            f.world.getChunkAt(any<Int>(), any<Int>())
        }
    }

    "a player just outside sees the nearby claim and the marker never implies ownership" {
        val f = TerritoryFixture { x, z -> x == 0 && z == -2 }
        val grid = f.map().grid("Вы вне поселения")
        grid[6] shouldBe "▒".repeat(12) + "██" + "▒".repeat(8)
        grid[7] shouldBe "▒".repeat(11) + "@██" + "▒".repeat(8)
    }

    "close view places the arrow in the correct quarter of a negative chunk" {
        val f = TerritoryFixture { x, z -> x == -1 && z == -2 }
        for (x in listOf(-8.01, -8.0)) for (z in listOf(-24.01, -24.0)) {
            every { f.player.location } returns Location(f.world, x, 65.0, z)
            val grid = f.map().grid("Вы на границе")
            val col = if (x < -8.0) 10 else 11
            val row = if (z < -24.0) 6 else 7
            grid[row][col] shouldBe '@'
            grid.sumOf { it.count { c -> c == '█' } } shouldBe 3
        }
    }

    "zoom includes the last close chunk and steps back instead of hiding a distant claim" {
        val f = TerritoryFixture { x, z -> x == 4 && z == 1 }
        f.map().grid("Вы вне поселения").last().takeLast(2) shouldBe "██"
        val edge = TerritoryFixture { x, z -> (x == -1 && z == -2) || (x == 10 && z == 3) }
        val grid = edge.map().grid("Вы на границе", close = false)
        grid[5][11] shouldBe '@'
        grid.last().last() shouldBe '█'
    }

    "eight north-up headings use the same arrow on the map and in the legend, including yaw wrap" {
        val f = TerritoryFixture { x, z -> x == -1 && z == -2 }
        val cases = listOf(0f to "🡻", 45f to "🡿", 90f to "🡸", 135f to "🡼",
            180f to "🡹", -135f to "🡽", -90f to "🡺", -45f to "🡾",
            -22.51f to "🡾", -22.5f to "🡻", 22.49f to "🡻", 22.5f to "🡿", 765f to "🡿")
        for ((yaw, arrow) in cases) {
            every { f.player.location } returns Location(f.world, -0.5, 65.0, -16.5, yaw, 30f)
            f.map().grid("Вы на границе", arrow)[7][11] shouldBe '@'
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
        grid[7].substring(10, 12) shouldBe "██"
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
        grid[7].substring(10, 12) shouldBe "██"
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
            map.grid("Вы в поселении", "🡽")[7][11] shouldBe '@'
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
                shown.body.any { it.text == map.body(LandsUiConfig.defaults()).single().text } shouldBe true
                exportPlayerDialog("territory", shown)

                val wide = (claims - (3 to -3)) + (8 to -5)
                every { f.container.hasChunk(any(), any()) } answers { (firstArg<Int>() to secondArg<Int>()) in wide }
                every { f.player.location } returns Location(f.world, -0.5, 65.0, -16.5, 180f, 0f)
                val overview = f.map()
                overview.grid("Вы в поселении", "🡹", close = false)[5][11] shouldBe '@'
                every { gateway.territoryMap(f.player, f.context) } returns overview
                menus.openPanelAction(f.player, f.context, LandsUiPanelAction.TERRITORY)
                shown.body.last() shouldBe overview.body(LandsUiConfig.defaults()).single()
                exportPlayerDialog("territory-wide", shown)
            } finally {
                unmockkObject(ArcMenus)
            }
        }
    }
})

private fun LandsTerritoryMap.grid(status: String, arrow: String? = "🡻", close: Boolean = true): List<String> {
    val panel = body(LandsUiConfig.defaults()).single()
    panel.width shouldBe LandsHomeLayout.TOTAL_WIDTH
    val plain = PlainTextComponentSerializer.plainText().serialize(panel.text)
    plain.contains(status) shouldBe true
    plain.contains(if (close) "2×2 = 1 чанк" else "1 клетка = 1 чанк") shouldBe true
    plain.contains("◎") shouldBe false
    val markers = plain.codePoints().filter { it in 0x1F878..0x1F87F }.toArray().toList()
    markers shouldBe if (arrow == null) emptyList() else List(2) { arrow.codePointAt(0) }
    val lines = (if (arrow == null) plain else plain.replace(arrow, "@")).lines()
    lines.size shouldBe if (close) 16 else 13
    lines.first().codePoints().anyMatch { it == 0xFA300 } shouldBe true
    val columns = if (close) 22 else 23
    return lines.drop(1).dropLast(1).map { line ->
        line.filter { it in "█▓▒@" }.take(columns).also { it.length shouldBe columns }
    }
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

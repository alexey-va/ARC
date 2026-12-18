package ru.arc.landsui

import com.google.gson.GsonBuilder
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
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

@Suppress("DEPRECATION")
class LandsTerritoryMapTest : StringSpec({
    "north is up, negative coordinates floor and viewport edges are not land borders" {
        val f = TerritoryFixture { x, z -> x <= -1 && z <= -2 }
        val grid = f.map().grid("Вы на границе")
        grid.first() shouldBe "▓▓▓▓▓▓▓█▒▒▒▒▒▒▒"
        grid[3] shouldBe "███████◎▒▒▒▒▒▒▒"
        grid[4] shouldBe "▒".repeat(15)
        verify(exactly = 153) { f.container.hasChunk(any(), any()) }
        verify(exactly = 0) {
            f.land.getChunks(any())
            f.container.chunks
            f.integration.getLandByUnloadedChunk(any(), any(), any())
            f.world.getChunkAt(any<Int>(), any<Int>())
        }
    }

    "a player just outside sees the nearby claim and the marker never implies ownership" {
        val f = TerritoryFixture { x, z -> x == 0 && z == -2 }
        f.map().grid("Вы вне поселения")[3] shouldBe "▒▒▒▒▒▒▒◎█▒▒▒▒▒▒"
    }

    "distant players see the claimed home, without a fictitious player marker" {
        val f = TerritoryFixture { x, z -> x == -17 && z == -33 }
        val home = mockk<UnloadedPosition>()
        every { f.land.spawnPosition } returns home
        every { home.worldName } returns "survival"
        every { home.x } returns -256.25
        every { home.z } returns -512.25
        val grid = f.map().grid("Вы за краем карты")
        grid[3][7] shouldBe '█'
        grid.none { '◎' in it } shouldBe true
        verify(exactly = 0) { f.land.getChunks(any()) }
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
        every { f.land.getChunks(other) } returns listOf(anchor)
        every { anchor.x } returns -1
        every { anchor.z } returns -2
        val grid = f.map().grid("Вы в другом мире")
        grid[3][7] shouldBe '█'
        grid.none { '◎' in it } shouldBe true
        every { f.land.getChunks(other) } returns emptyList<ChunkCoordinate>()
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
            val map = f.map()
            map.grid("Вы в поселении")[3][7] shouldBe '◎'
            every { gateway.territoryMap(f.player, f.context) } returns map
            mockkObject(ArcMenus)
            try {
                every { ArcMenus.dialogDecoration } returns ru.arc.paper.menu.DialogDecoration.library()
                lateinit var shown: PaperDialogScreen
                every { ArcMenus.openDialog(f.player, any(), any(), any(), any()) } answers { shown = secondArg() }
                LandsManagementMenus(LandsUiConfig.defaults(), gateway, mockk()) {}
                    .openPanelAction(f.player, f.context, LandsUiPanelAction.TERRITORY)
                shown.id shouldBe "lands.territory"
                shown.buttons.none { it.id.value == "map" } shouldBe true
                shown.body.any { it.text == map.body(LandsUiConfig.defaults()).single().text } shouldBe true
                val output = Path.of("build/reports/lands-command-ui/territory.json")
                val screen = ArcDialogPresentation("arc:dialog_ui").screen(shown, true)
                Files.createDirectories(output.parent)
                Files.writeString(output, GsonBuilder().disableHtmlEscaping().create()
                    .toJson(mapOf("territory" to exportLandsDialogScreen(screen))))
            } finally {
                unmockkObject(ArcMenus)
            }
        }
    }
})

private fun LandsTerritoryMap.grid(status: String): List<String> {
    val panel = body(LandsUiConfig.defaults()).single()
    panel.width shouldBe LandsHomeLayout.TOTAL_WIDTH
    val plain = PlainTextComponentSerializer.plainText().serialize(panel.text)
    plain.contains(status) shouldBe true
    plain.contains("1 клетка = 1 чанк") shouldBe true
    val lines = plain.lines()
    lines.size shouldBe 9
    lines.first().codePoints().anyMatch { it == 0xFA300 } shouldBe true
    return lines.subList(1, 8).map { line -> line.filter { it in "█▓▒◎" }.take(15) }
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

package ru.arc.landsui

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.events.land.claiming.selection.LandClaimSelectionEvent
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.limits.Limit
import me.angeschossen.lands.api.land.enums.LandType
import me.angeschossen.lands.api.player.LandPlayer
import me.angeschossen.lands.api.player.Selection
import me.angeschossen.lands.api.player.claiming.ClaimResult
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.junit.jupiter.api.Test
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture

class ClaimRadiusTest {
    @Test
    fun `the panel previews only additions and confirms one native square underfoot`() = withRadius { f ->
        with(f) {
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                player.gameMode = mode
                occupied.clear()
                open()
                screen.id shouldBe "lands.claim-radius"
                label("radius_0") shouldBe "✔ Только этот чанк · 1×1"
                body().contains("Бесплатно") shouldBe true
                press("radius_0")
                press("radius_4")
                label("radius_4") shouldBe "✔ Радиус 4 · 9×9"
                preview(4).additional shouldBe 81
                press("radius_0")
                if (mode == GameMode.CREATIVE) exportPlayerDialog("claim-wilderness", screen)
                press("claim_confirm")
                paper.performTicks(4)
                occupied[-1 to -2] = land
                selected = null
                open()
                label("radius_1") shouldBe "✔ Радиус 1 · 3×3"
                preview(1).additional shouldBe 8
                body().contains("💰") shouldBe true
                press("radius_0")
                screen.buttons.none { it.id.value == "claim_confirm" } shouldBe true
                body().contains("уже") shouldBe true
                press("radius_1")
                if (mode == GameMode.CREATIVE) exportPlayerDialog("claim-expansion", screen)
                press("claim_confirm")
                paper.performTicks(4)
                selected = land
            }
            verify(exactly = 4) { selection.claim(land, false, true) }
            verify(exactly = 2) { selection.setPos1(match { it.blockX == -16 && it.blockZ == -32 }) }
            verify(exactly = 2) { selection.setPos2(match { it.blockX == -1 && it.blockZ == -17 }) }
            verify(exactly = 2) { selection.setPos1(match { it.blockX == -32 && it.blockZ == -48 }) }
            verify(exactly = 2) { selection.setPos2(match { it.blockX == 15 && it.blockZ == -1 }) }
            verify(exactly = 0) { lp.setEditLand(any()) }
            player.inventory.itemInMainHand shouldBe item
        }
    }

    @Test
    fun `native player land and border limits disable the same confirmation cell`() = withRadius { f ->
        with(f) {
            occupied[-1 to -2] = land
            every { lp.getLimit(Limit.PLAYER_CHUNKS) } returns 64
            open()
            press("radius_4")
            preview(4).problem shouldBe "claim-radius-player-limit"
            screen.buttons.last().id.value shouldBe "fill_claim"
            exportPlayerDialog("claim-limit", screen)
            every { lp.getLimit(Limit.PLAYER_CHUNKS) } returns 128
            every { land.getLimit(Limit.LAND_SIZE) } returns 8
            preview(1).problem shouldBe "claim-radius-land-limit"
            every { land.getLimit(Limit.LAND_SIZE) } returns 9
            val allowed = preview(1)
            allowed.additional shouldBe 8
            player.world.worldBorder.size = 40.0
            preview(1).problem shouldBe "claim-radius-border"
            tool.confirm(player, allowed)
            paper.performTicks(4)
            verify(exactly = 0) { selection.claim(any(), any(), any()) }
        }
    }

    @Test
    fun `a filtered native selection is cancelled only for this request and incomplete success is reported`() = withRadius { f ->
        with(f) {
            val result = CompletableFuture<ClaimResult>()
            every { selection.claim(land, false, true) } returns result
            tool.confirm(player, preview(1))
            paper.performTicks(3)
            verify(exactly = 1) { selection.claim(land, false, true) }
            tool.diagnostics() shouldBe "claimPanels=0 pendingClaims=1 panelRetries=0"
            val event = mockk<LandClaimSelectionEvent>(relaxed = true)
            every { event.land } returns land
            every { event.affectedChunks.size } returns 8
            every { event.selection } returns mockk()
            tool.checkClaimSquare(event)
            verify(exactly = 0) { event.isCancelled = true }
            every { event.selection } returns selection
            tool.checkClaimSquare(event)
            verify(exactly = 1) { event.isCancelled = true }
            every { event.affectedChunks.size } returns 9
            tool.checkClaimSquare(event)
            verify(exactly = 1) { event.isCancelled = true }
            result.complete(ClaimResult.SUCCESS)
            paper.performTicks(3)
            plain.serialize(requireNotNull(player.nextComponentMessage())) shouldBe "Защищён не весь квадрат. Проверь границы поселения."
            every { selection.claim(land, false, true) } answers {
                occupied[-1 to -2] = land
                CompletableFuture.completedFuture(ClaimResult.SUCCESS)
            }
            tool.confirm(player, preview(0))
            paper.performTicks(4)
            tool.diagnostics() shouldBe "claimPanels=0 pendingClaims=0 panelRetries=0"
            plain.serialize(requireNotNull(player.nextComponentMessage())) shouldBe "Готово. Блок остался в руке."
        }
    }

    @Test
    fun `overlap or stale item location membership role selection and fee cannot confirm`() = withRadius { f ->
        with(f) {
            val foreign = mockk<Land>(relaxed = true)
            occupied[0 to -1] = foreign
            open()
            press("radius_1")
            body().contains("чужой приват") shouldBe true
            screen.buttons.none { it.id.value == "claim_confirm" } shouldBe true
            screen.buttons.map { it.id.value } shouldBe listOf("radius_0", "radius_1", "radius_2", "radius_3", "radius_4", "fill_claim")
            exportPlayerDialog("claim-overlap", screen)
            occupied.clear()
            val original = preview(1)
            fun refused() {
                tool.confirm(player, original)
                paper.performTicks(4)
                verify(exactly = 0) { Selection.of(any(), any(), any(), any()) }
            }
            selected = null
            refused()
            selected = land
            player.inventory.setItemInMainHand(ClaimBlockItem.create(UUID.randomUUID(), settings))
            preview(1).problem shouldBe "claim-place-owner"
            refused()
            player.inventory.setItemInMainHand(item)
            player.teleport(at.clone().add(16.0, 0.0, 0.0))
            refused()
            player.teleport(at)
            trusted = false
            refused()
            trusted = true
            allowed = false
            refused()
            allowed = true
            every { lp.selection } returns mockk()
            refused()
            every { lp.selection } returns null
            occupied[-2 to -3] = foreign
            refused()
            occupied.clear()
            fee++
            refused()
            fee--
            tool.confirm(player, original)
            paper.performTicks(1)
            player.inventory.setItemInMainHand(null)
            paper.performTicks(4)
            verify(exactly = 0) { selection.claim(any(), any(), any()) }
            verify(exactly = 0) { Land.of(any(), any(), any(), any(), any(), any(), any()) }
        }
    }
}

private fun withRadius(run: (RadiusFixture) -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        Tasks.install(BukkitTaskScheduler(paper.createSimplePlugin("ClaimRadius")))
        mockkStatic(Selection::class, Land::class)
        mockkObject(ArcMenus, LandsUiModule)
        try {
            val f = RadiusFixture(paper)
            try { run(f) } finally { f.controller.close(); f.tool.close() }
        } finally {
            unmockkObject(ArcMenus, LandsUiModule)
            unmockkStatic(Selection::class, Land::class)
            Tasks.reset()
        }
    }
}

private class RadiusFixture(val paper: MockBukkitTestRuntime) {
    val player = paper.addPlayer("ClaimOwner")
    val at = Location(player.world, -0.5, 65.0, -16.5)
    val settings = LandsUiConfig.defaults()
    val item = ClaimBlockItem.create(player.uniqueId, settings)
    val integration = mockk<LandsIntegration>(relaxed = true)
    val lp = mockk<LandPlayer>(relaxed = true)
    val land = mockk<Land>(relaxed = true)
    val selection = mockk<Selection>(relaxed = true)
    var selected: Land? = land
    var trusted = true
    var allowed = true
    var fee = 1000
    val occupied = mutableMapOf<Pair<Int, Int>, Land>()
    val tool = ClaimBlockTool(settings, integration, LandsClaimExpansionQuote(integration, { _, _, count ->
        if (count == 1) 0.0 else fee * count.toDouble()
    }))
    val gateway = mockk<LandsUiGateway>(relaxed = true)
    val controller = LandsUiController(settings, gateway)
    lateinit var screen: PaperDialogScreen
    val plain = PlainTextComponentSerializer.plainText()

    init {
        player.teleport(at)
        player.inventory.setItemInMainHand(item.clone())
        val id = mockk<ULID>()
        every { id.toString() } returns "land"
        every { land.ulid } returns id
        every { land.name } returns "Берёзовый берег"
        every { land.exists() } returns true
        every { land.landType } returns LandType.LAND
        every { land.isTrusted(player.uniqueId) } answers { trusted }
        every { land.defaultArea.hasRoleFlag(lp, any(), Material.GRASS_BLOCK, false) } answers { allowed }
        every { lp.selection } returns null
        every { lp.getLimit(Limit.PLAYER_CHUNKS) } returns 128
        every { land.getLimit(Limit.LAND_SIZE) } returns 128
        every { land.chunksAmount } answers { occupied.size }
        every { lp.getEditLand(false) } answers { selected }
        every { integration.getWorld(player.world) } returns mockk(relaxed = true)
        every { integration.configuration.mainConfig.getBoolean("land.claimblock.only-owner") } returns true
        every { integration.getLandPlayer(player.uniqueId) } returns lp
        every { integration.getLandByUnloadedChunk(player.world, any(), any()) } answers { occupied[secondArg<Int>() to thirdArg<Int>()] }
        every { Selection.of(lp, false, false, true) } returns selection
        every { selection.claim(land, false, true) } returns CompletableFuture.completedFuture(ClaimResult.SUCCESS)
        every { gateway.currentLandId(player) } answers { occupied[-1 to -2]?.ulid?.toString() }
        every { gateway.land(player, "land") } answers {
            LandsUiLand("land", land.name, player.uniqueId, occupied.size, 128, emptySet(), 16, 0.0, selected == land)
        }
        every { LandsUiModule.claimTool } returns tool
        every { ArcMenus.dialogDecoration } returns DialogDecoration.library()
        every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screen = secondArg() }
    }

    fun open() = controller.openPanelAction(player, "land", LandsUiPanelAction.CLAIM)
    fun preview(radius: Int) = requireNotNull(tool.preview(player, "land", radius))
    fun press(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk(relaxed = true))
    fun label(id: String) = plain.serialize(screen.buttons.single { it.id.value == id }.label)
    fun body() = screen.body.joinToString { plain.serialize(it.text) }
}

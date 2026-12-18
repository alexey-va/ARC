package ru.arc.landsui

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import io.papermc.paper.event.player.PlayerArmSwingEvent
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.land.Land
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.onboarding.ClaimBlockGuide
import ru.arc.onboarding.ClaimBlockIdentity
import ru.arc.onboarding.OnboardingModule
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class ClaimBlockMenuInputTest : StringSpec({
    "main-hand menu click consumes off-hand duplicate and swing in the same tick" {
        withFixture { fixture ->
            fixture.player.inventory.itemInMainHand.type shouldBe Material.AIR
            ClaimBlockIdentity.heldRadius(fixture.player) shouldBe 0
            OnboardingModule.claimGuide shouldBe null

            mockkObject(LandsUiModule)
            try {
                every { LandsUiModule.openPanelAction(fixture.player, fixture.landId, LandsUiPanelAction.CLAIM) } just runs

                val mainHand = interact(fixture.player, EquipmentSlot.HAND, null)
                fixture.tool.interact(mainHand)
                mainHand.isCancelled shouldBe true

                val offHand = interact(fixture.player, EquipmentSlot.OFF_HAND, fixture.claimBlock)
                fixture.tool.interact(offHand)
                offHand.isCancelled shouldBe true

                val swing = mockk<PlayerArmSwingEvent>(relaxed = true)
                every { swing.player } returns fixture.player
                every { swing.hand } returns EquipmentSlot.HAND
                fixture.tool.swingMenu(swing)

                verify { swing.isCancelled = true }
                verify(exactly = 1) {
                    LandsUiModule.openPanelAction(fixture.player, fixture.landId, LandsUiPanelAction.CLAIM)
                }
                verify(exactly = 3) { fixture.lands.getWorld(fixture.player.world) }
                verify(exactly = 3) {
                    fixture.lands.getLandByUnloadedChunk(fixture.player.world, any(), any())
                }
                verify(exactly = 3) { fixture.land.exists() }
                verify(exactly = 3) { fixture.land.isTrusted(fixture.player.uniqueId) }
                verify(exactly = 0) { fixture.lands.getLandPlayer(fixture.player.uniqueId) }
                verify(exactly = 0) { fixture.scheduler.runSync(any()) }
            } finally {
                unmockkObject(LandsUiModule)
            }
        }
    }

    "off-hand event only cancels and main-hand event routes the action once" {
        withFixture { fixture ->
            mockkObject(LandsUiModule)
            try {
                every { LandsUiModule.openPanelAction(fixture.player, fixture.landId, LandsUiPanelAction.CLAIM) } just runs

                val offHand = interact(fixture.player, EquipmentSlot.OFF_HAND, fixture.claimBlock)
                fixture.tool.interact(offHand)
                offHand.isCancelled shouldBe true
                verify(exactly = 0) { LandsUiModule.openPanelAction(any(), any(), any()) }

                val mainHand = interact(fixture.player, EquipmentSlot.HAND, null)
                fixture.tool.interact(mainHand)
                mainHand.isCancelled shouldBe true
                verify(exactly = 1) {
                    LandsUiModule.openPanelAction(fixture.player, fixture.landId, LandsUiPanelAction.CLAIM)
                }
                verify(exactly = 0) { fixture.lands.getLandPlayer(fixture.player.uniqueId) }
                verify(exactly = 0) { fixture.scheduler.runSync(any()) }
            } finally {
                unmockkObject(LandsUiModule)
            }
        }
    }

    "selected trusted land keeps the panel over wilderness in Creative and Survival only while selected" {
        withFixture(action = LandsUiPanelAction.MEMBERS) { f ->
            val lp = mockk<me.angeschossen.lands.api.player.LandPlayer>()
            every { f.lands.getLandPlayer(f.player.uniqueId) } returns lp
            every { f.lands.getLandByUnloadedChunk(f.player.world, any(), any()) } returns null
            every { lp.getEditLand(false) } returns f.land
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                f.player.gameMode = mode
                f.tool.isMenuTarget(f.player) shouldBe true
            }
            every { lp.getEditLand(false) } returns null
            f.tool.isMenuTarget(f.player) shouldBe false
            every { lp.getEditLand(false) } returns f.land
            f.landState.ownerId = UUID.randomUUID()
            f.tool.isMenuTarget(f.player) shouldBe false
        }
    }

    "revoked membership or a different current land rejects a stale panel target" {
        withFixture { fixture ->
            val otherOwner = UUID.randomUUID()
            fixture.landState.ownerId = otherOwner

            mockkObject(LandsUiModule)
            try {
                every { LandsUiModule.openPanelAction(any(), any(), any()) } just runs

                val revoked = interact(fixture.player, EquipmentSlot.OFF_HAND, fixture.claimBlock)
                    .apply { setUseItemInHand(Event.Result.ALLOW) }
                fixture.tool.interact(revoked)
                revoked.isCancelled shouldBe true

                val movedLand = mockk<Land>(relaxed = true)
                val movedUlid = mockk<ULID>()
                every { movedLand.exists() } returns true
                every { movedLand.ownerUID } returns fixture.player.uniqueId
                every { movedLand.isTrusted(fixture.player.uniqueId) } returns true
                every { movedLand.ulid } returns movedUlid
                every { movedUlid.toString() } returns "01KMOVEDLAND0000000000000000"
                fixture.landState.ownerId = fixture.player.uniqueId
                fixture.landState.land = movedLand

                fixture.player.inventory.setItemInMainHand(fixture.claimBlock)
                val moved = interact(fixture.player, EquipmentSlot.HAND, fixture.claimBlock)
                    .apply { setUseItemInHand(Event.Result.ALLOW) }
                fixture.tool.interact(moved)
                moved.isCancelled shouldBe true
                fixture.player.inventory.setItemInMainHand(null)
                fixture.player.inventory.setItemInOffHand(null)
                val emptyHand = interact(fixture.player, EquipmentSlot.HAND, null)
                fixture.tool.interact(emptyHand)
                emptyHand.isCancelled shouldBe false

                verify(exactly = 0) { LandsUiModule.openPanelAction(any(), any(), any()) }
                verify(exactly = 0) { fixture.lands.getLandPlayer(fixture.player.uniqueId) }
                verify(exactly = 0) { fixture.scheduler.runSync(any()) }
            } finally {
                unmockkObject(LandsUiModule)
            }
        }
    }

    "trusted member is eligible and revoking native trust blocks the next click" {
        withFixture { fixture ->
            fixture.landState.ownerId = UUID.randomUUID()
            fixture.landState.trustedIds += fixture.player.uniqueId

            mockkObject(LandsUiModule)
            try {
                every { LandsUiModule.openPanelAction(any(), any(), any()) } just runs

                val memberClick = interact(fixture.player, EquipmentSlot.HAND, null)
                fixture.tool.interact(memberClick)
                memberClick.isCancelled shouldBe true
                verify(exactly = 1) {
                    LandsUiModule.openPanelAction(fixture.player, fixture.landId, LandsUiPanelAction.CLAIM)
                }

                fixture.landState.trustedIds.remove(fixture.player.uniqueId)
                val revokedClick = interact(fixture.player, EquipmentSlot.HAND, null)
                fixture.tool.interact(revokedClick)
                revokedClick.isCancelled shouldBe true

                verify(exactly = 1) { LandsUiModule.openPanelAction(any(), any(), any()) }
                verify(exactly = 2) { fixture.land.isTrusted(fixture.player.uniqueId) }
                verify(exactly = 0) { fixture.lands.getLandPlayer(fixture.player.uniqueId) }
                verify(exactly = 0) { fixture.scheduler.runSync(any()) }
            } finally {
                unmockkObject(LandsUiModule)
            }
        }
    }

    "a menu miss starts the reusable off-hand claim without changing the held stack" {
        withFixture(action = null) { fixture ->
            OnboardingModule.claimGuide shouldBe null
            val original = fixture.player.inventory.itemInOffHand.clone()
            val block = fixture.player.world.getBlockAt(
                fixture.player.location.blockX,
                fixture.player.location.blockY,
                fixture.player.location.blockZ,
            )
            val event = PlayerInteractEvent(
                fixture.player,
                Action.RIGHT_CLICK_BLOCK,
                fixture.claimBlock,
                block,
                BlockFace.UP,
                EquipmentSlot.OFF_HAND,
            ).apply { setUseItemInHand(Event.Result.ALLOW) }

            fixture.tool.interact(event)

            event.isCancelled shouldBe true
            event.useItemInHand() shouldBe Event.Result.DENY
            fixture.player.inventory.itemInOffHand shouldBe original
            verify(exactly = 1) { fixture.scheduler.runSync(any()) }
            verify(exactly = 0) { fixture.lands.getLandPlayer(fixture.player.uniqueId) }
        }
    }

    "native claim-block placement is denied before a broken HUD provider is called" {
        withFixture(action = null) { fixture ->
            val original = nativeClaimBlock().apply { amount = 5 }
            fixture.player.inventory.setItemInMainHand(original.clone())
            val event = interact(fixture.player, EquipmentSlot.HAND, fixture.player.inventory.itemInMainHand)
                .apply { setUseItemInHand(Event.Result.ALLOW) }
            val guide = mockk<ClaimBlockGuide>()
            mockkObject(OnboardingModule)
            try {
                every { OnboardingModule.claimGuide } returns guide
                every { guide.isMenuTarget(fixture.player) } answers {
                    event.useItemInHand() shouldBe Event.Result.DENY
                    event.useInteractedBlock() shouldBe Event.Result.DENY
                    throw AbstractMethodError("isClaimTarget")
                }

                shouldThrow<AbstractMethodError> { fixture.tool.interact(event) }

                event.useItemInHand() shouldBe Event.Result.DENY
                fixture.player.inventory.itemInMainHand shouldBe original
                verify(exactly = 1) { guide.isMenuTarget(fixture.player) }
                verify(exactly = 0) { fixture.scheduler.runSync(any()) }
            } finally {
                unmockkObject(OnboardingModule)
            }
        }
    }

    "an existing item-use denial skips the HUD and claim request" {
        withFixture(action = null) { fixture ->
            val original = fixture.player.inventory.itemInOffHand.clone()
            val event = interact(fixture.player, EquipmentSlot.OFF_HAND, original)
                .apply { setUseItemInHand(Event.Result.DENY) }
            val guide = mockk<ClaimBlockGuide>()
            mockkObject(OnboardingModule)
            try {
                every { OnboardingModule.claimGuide } returns guide

                fixture.tool.interact(event)

                event.useItemInHand() shouldBe Event.Result.DENY
                fixture.player.inventory.itemInOffHand shouldBe original
                verify(exactly = 0) { guide.isMenuTarget(any()) }
                verify(exactly = 0) { fixture.scheduler.runSync(any()) }
            } finally {
                unmockkObject(OnboardingModule)
            }
        }
    }
})

private data class LandLookupState(
    var land: Land,
    var ownerId: UUID,
    val trustedIds: MutableSet<UUID> = mutableSetOf(),
)

private data class ClaimBlockMenuFixture(
    val player: Player,
    val lands: LandsIntegration,
    val land: Land,
    val landId: String,
    val landState: LandLookupState,
    val claimBlock: ItemStack,
    val scheduler: TaskScheduler,
    val tool: ClaimBlockTool,
)

private fun withFixture(
    action: LandsUiPanelAction? = LandsUiPanelAction.CLAIM,
    run: (ClaimBlockMenuFixture) -> Unit,
) {
    MockBukkitTestRuntime.open().use { paper ->
        val scheduler = mockk<TaskScheduler>(relaxed = true)
        Tasks.install(scheduler)
        val player = paper.addPlayer("claim-menu")
        val lands = mockk<LandsIntegration>(relaxed = true)
        val landId = "01KTESTLAND0000000000000000"
        val ulid = mockk<ULID>()
        val land = mockk<Land>(relaxed = true)
        val landState = LandLookupState(land, player.uniqueId)
        val claimBlock = ClaimBlockItem.create(player.uniqueId, LandsUiConfig.defaults())
        val menu = mockk<ClaimLandMenu>(relaxed = true)

        every { ulid.toString() } returns landId
        every { land.exists() } returns true
        every { land.ownerUID } answers { landState.ownerId }
        every { land.isTrusted(any<UUID>()) } answers {
            val playerId = firstArg<UUID>()
            playerId == landState.ownerId || playerId in landState.trustedIds
        }
        every { land.ulid } returns ulid
        every { lands.getWorld(player.world) } returns mockk(relaxed = true)
        every { lands.getLandByUnloadedChunk(player.world, any(), any()) } answers { landState.land }
        every { lands.configuration.mainConfig.getBoolean("land.claimblock.only-owner") } returns false
        every { menu.target(player) } returns action
        every { menu.landId(player.uniqueId) } returns landId
        player.inventory.setItemInOffHand(claimBlock)

        val tool = ClaimBlockTool(
            LandsUiSettings(true, 12, emptyMap()),
            lands,
        )
        ClaimBlockTool::class.java.getDeclaredField("menu").apply { isAccessible = true }.set(tool, menu)
        val fixture = ClaimBlockMenuFixture(
            player = player,
            lands = lands,
            land = land,
            landId = landId,
            landState = landState,
            claimBlock = claimBlock,
            scheduler = scheduler,
            tool = tool,
        )
        try {
            run(fixture)
        } finally {
            tool.close()
            Tasks.reset()
        }
    }
}

private fun nativeClaimBlock() = ItemStack(Material.GOLD_BLOCK).apply {
    editMeta { meta ->
        meta.persistentDataContainer.set(NamespacedKey("lands", "type"), PersistentDataType.STRING, "CLAIM_BLOCK")
        meta.persistentDataContainer.set(NamespacedKey("lands", "radius"), PersistentDataType.INTEGER, 0)
    }
}

private fun interact(player: Player, hand: EquipmentSlot, item: ItemStack?) = PlayerInteractEvent(
    player,
    Action.RIGHT_CLICK_BLOCK,
    item,
    player.world.getBlockAt(player.location.blockX, player.location.blockY, player.location.blockZ),
    BlockFace.UP,
    hand,
)

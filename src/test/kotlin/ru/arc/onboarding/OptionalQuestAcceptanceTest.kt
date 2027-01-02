package ru.arc.onboarding

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import io.papermc.paper.event.player.PlayerTrackEntityEvent
import io.papermc.paper.event.player.PlayerUntrackEntityEvent
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.event.DespawnReason
import net.citizensnpcs.api.event.NPCDespawnEvent
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.event.NPCSpawnEvent
import net.citizensnpcs.api.event.SpawnReason
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.entity.LivingEntity
import org.bukkit.plugin.ServicePriority
import ru.arc.ARC
import ru.arc.commands.arc.subcommands.OnboardingSubCommand
import ru.arc.config.Config
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcMenus
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.packetevents.PacketEventsHook
import ru.arc.paper.api.ArcDisplayPassengerService
import ru.arc.paper.api.ArcNativeCleanupService
import ru.arc.paper.api.ArcVisualPacketBudget
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.redis.PaperRedisClient
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.redis.InMemoryRedis
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class OptionalQuestAcceptanceTest : FreeSpec({
    "only a guide can offer each new quest, a saved run stays accessible from the command and from its guide" {
        for (kind in OptionalQuestKind.entries) questAcceptance {
            every { StoryQuestJournal.ready(player.uniqueId) } returns true
            val guide = guides.getValue(kind).entity as LivingEntity
            verify(exactly = 1) { packets.setEntityGlowingFor(guide, player, true) }
            completions() shouldBe emptyList()
            StoryQuestJournal.quests(player.uniqueId) shouldBe emptyList()
            StoryQuestJournal.open(player.uniqueId, kind.id) shouldBe false
            OnboardingSubCommand.execute(player, arrayOf(kind.id))
            OptionalOnboardingService.open(player, kind, beginFlow = false)
            flush()
            screen shouldBe null
            visitGuide(kind)
            screen?.id shouldBe "onboarding.optional.${kind.id}"
            view(kind)?.accepted shouldBe false
            store.load(player.uniqueId, kind).join() shouldBe null
            holdAccept = CompletableFuture()
            click("accept")
            verify(exactly = 0) { packets.restoreEntityGlowingFor(guide, player) }
            holdAccept.complete(Unit)
            flush()
            verify(exactly = 1) { packets.restoreEntityGlowingFor(guide, player) }
            completions() shouldBe listOf(kind.id)
            StoryQuestJournal.quests(player.uniqueId).map { it.id() } shouldBe listOf(kind.id)
            dismiss()
            trackingSave.complete(null)
            flush()
            OnboardingSubCommand.execute(player, arrayOf(kind.id.uppercase()))
            flush()
            screen?.buttons?.any { it.id.value == "track" } shouldBe true
            StoryQuestJournal.open(player.uniqueId, kind.id) shouldBe true
            flush()
            screen?.buttons?.any { it.id.value == "track" } shouldBe true
            visitGuide(kind)
            screen?.buttons?.any { it.id.value == "accept" } shouldBe false
            verify(exactly = 1) { packets.setEntityGlowingFor(guide, player, true) }
            verify(exactly = 0) { guide.isGlowing = any() }
        }
    }

    "completed runs stay discoverable and only a confirmed reset restores the guide offer" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            val guide = guides.getValue(farm).entity as LivingEntity
            open(farm)
            click("accept")
            OptionalOnboardingService.recordFarmShift(player.uniqueId, "quest-test:done").toCompletableFuture().join()
            flush()
            view(farm)?.completed shouldBe true
            completions() shouldBe listOf(farm.id)
            OnboardingSubCommand.execute(player, arrayOf(farm.id))
            flush()
            screen?.buttons?.map { it.id.value } shouldBe listOf("farm")
            val reset = OptionalOnboardingService.reset(player)
            completions() shouldBe emptyList()
            verify(exactly = 1) { packets.setEntityGlowingFor(guide, player, true) }
            flush()
            reset.isDone shouldBe true
            reset.join()
            view(farm)?.accepted shouldBe false
            verify(exactly = 2) { packets.setEntityGlowingFor(guide, player, true) }
        }
    }

    "a past deadline hides legacy and journal entry points until the guide starts another run" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            val old = expiredRun(farm)
            OptionalOnboardingService.resume(player)
            flush()
            view(farm)?.expired shouldBe true
            completions() shouldBe emptyList()
            OnboardingSubCommand.execute(player, arrayOf(farm.id))
            flush()
            screen shouldBe null
            visitGuide(farm)
            click("accept")
            view(farm)?.accepted shouldBe true
            (store.load(player.uniqueId, farm).join()?.runId != old) shouldBe true
            completions() shouldBe listOf(farm.id)
        }
    }

    "the outline is sent once per visible encounter, returns after retracking and clears on departure" {
        questAcceptance {
            val guide = guides.getValue(OptionalQuestKind.FARM).entity as LivingEntity
            OptionalOnboardingService.resume(player)
            flush()
            advanceTicks(80)
            verify(exactly = 1) { packets.setEntityGlowingFor(guide, player, true) }
            paper.server.pluginManager.callEvent(PlayerUntrackEntityEvent(player, guide))
            paper.server.pluginManager.callEvent(PlayerTrackEntityEvent(player, guide))
            advanceTicks(1)
            verify(exactly = 2) { packets.setEntityGlowingFor(guide, player, true) }
            val field = paper.addSimpleWorld("sp11")
            player.teleport(Location(field, 200.0, 64.0, 450.0)) shouldBe true
            verify(exactly = 1) { packets.restoreEntityGlowingFor(guide, player) }
            moveToLobby(73.0, 71.0, 11.5)
            verify(exactly = 3) { packets.setEntityGlowingFor(guide, player, true) }
            val npc = guides.getValue(OptionalQuestKind.FARM)
            paper.server.pluginManager.callEvent(NPCDespawnEvent(npc, DespawnReason.CHUNK_UNLOAD))
            verify(exactly = 2) { packets.restoreEntityGlowingFor(guide, player) }
            paper.server.pluginManager.callEvent(NPCSpawnEvent(npc, guide.location, SpawnReason.CHUNK_LOAD))
            verify(exactly = 4) { packets.setEntityGlowingFor(guide, player, true) }
            OptionalOnboardingService.leave(player.uniqueId)
            completions() shouldBe emptyList()
            verify(exactly = 3) { packets.restoreEntityGlowingFor(guide, player) }
        }
    }

    "a lost acceptance receipt reconciles the saved run with no false highlight, tracking or travel" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            val guide = guides.getValue(farm).entity as LivingEntity
            loseReceipt = true
            visitGuide(farm)
            click("accept")
            view(farm)?.accepted shouldBe true
            completions() shouldBe listOf(farm.id)
            screen?.buttons?.any { it.id.value == "accept" } shouldBe false
            trackingRequests shouldBe emptyList()
            commands shouldBe emptyList()
            verify(exactly = 1) { packets.setEntityGlowingFor(guide, player, true) }
            verify(exactly = 1) { packets.restoreEntityGlowingFor(guide, player) }
        }
    }

    "an unavailable read withholds that guide until an authoritative answer returns" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            val guide = guides.getValue(farm).entity as LivingEntity
            failReads = true
            visitGuide(farm)
            view(farm) shouldBe null
            screen?.buttons shouldBe emptyList()
            verify(exactly = 1) { packets.restoreEntityGlowingFor(guide, player) }
            failReads = false
            visitGuide(farm)
            view(farm)?.accepted shouldBe false
            verify(exactly = 2) { packets.setEntityGlowingFor(guide, player, true) }
        }
    }

    "an outline transport error leaves the quest and other guides usable" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            val guide = guides.getValue(farm).entity as LivingEntity
            every { packets.restoreEntityGlowingFor(guide, player) } throws IllegalStateException("packet fixture")
            visitGuide(farm)
            click("accept")
            view(farm)?.accepted shouldBe true
            trackingRequests shouldBe listOf(farm.id)
            visitGuide(OptionalQuestKind.ADVENTURE)
            screen?.buttons?.any { it.id.value == "accept" } shouldBe true
        }
    }

    "confirmation rechecks the five block guide radius and rejects a vanished guide" {
        for (vanished in listOf(false, true)) questAcceptance {
            val kind = OptionalQuestKind.FARM
            val npc = guides.getValue(kind)
            moveToLobby(78.0, 71.0, 11.5)
            visitGuide(kind)
            if (vanished) every { npc.isSpawned } returns false else moveToLobby(78.01, 71.0, 11.5)
            click("accept")
            view(kind)?.accepted shouldBe false
            trackingRequests shouldBe emptyList()
            commands shouldBe emptyList()
            screen?.buttons shouldBe emptyList()
        }
    }

    "each new quest dispatches its ordinary destination only after both writes complete" {
        for ((kind, destination) in mapOf(
            OptionalQuestKind.ADVENTURE to "ag",
            OptionalQuestKind.CASINO to "rccasino",
            OptionalQuestKind.FARM to "arcfarms travel farm",
        )) questAcceptance {
            if (kind == OptionalQuestKind.CASINO) moveToLobby(-35.0, 68.0, 33.5)
            holdAccept = CompletableFuture()
            open(kind)
            click("accept")
            trackingRequests shouldBe emptyList()
            commands shouldBe emptyList()
            view(kind)?.accepted shouldBe false

            holdAccept.complete(Unit)
            flush()
            view(kind)?.accepted shouldBe true
            trackingRequests shouldBe listOf(kind.id)
            commands shouldBe emptyList()
            OptionalOnboardingService.activeView(player) shouldBe null
            player.activeBossBars().count() shouldBe 0

            trackingSave.complete(null)
            flush()
            commands shouldBe listOf(destination)
            screen shouldBe null
            OptionalOnboardingService.refreshTracking(player)
            OptionalOnboardingService.activeView(player)?.kind shouldBe kind
            player.activeBossBars().count() shouldBe 1

            trackedQuest = null
            OptionalOnboardingService.refreshTracking(player)
            OptionalOnboardingService.activeView(player) shouldBe null
            player.activeBossBars().count() shouldBe 0
        }
    }

    "a failed acceptance leaves the offer available and never starts tracking or travel" {
        questAcceptance {
            holdAccept = CompletableFuture()
            val farm = OptionalQuestKind.FARM
            open(farm)
            click("accept")
            holdAccept.completeExceptionally(IllegalStateException("accept fixture"))
            flush()
            view(farm)?.accepted shouldBe false
            trackingRequests shouldBe emptyList()
            commands shouldBe emptyList()
            notice() shouldBe text("save-failed")
        }
    }

    "a failed tracking write leaves the accepted quest available for manual travel" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            open(farm)
            click("accept")
            trackingSave.completeExceptionally(IllegalStateException("tracking fixture"))
            flush()
            view(farm)?.accepted shouldBe true
            notice() shouldBe text("tracking-failed")
            commands shouldBe emptyList()
            click("farm")
            commands shouldBe listOf("arcfarms travel farm")
        }
    }

    "closing before either receipt prevents deferred travel and leaves the saved quest in the journal" {
        for (dismissBeforeAccept in listOf(true, false)) questAcceptance {
            val farm = OptionalQuestKind.FARM
            holdAccept = CompletableFuture()
            open(farm)
            click("accept")
            if (dismissBeforeAccept) dismiss()
            holdAccept.complete(Unit)
            flush()
            trackingRequests shouldBe if (dismissBeforeAccept) emptyList() else listOf(farm.id)
            if (!dismissBeforeAccept) dismiss()
            trackingSave.complete(null)
            flush()
            view(farm)?.accepted shouldBe true
            screen shouldBe null
            commands shouldBe emptyList()
        }
    }

    "a late tracking receipt cannot travel for a player who left or died" {
        for (disconnected in listOf(true, false)) questAcceptance {
            open(OptionalQuestKind.ADVENTURE)
            click("accept")
            trackingRequests shouldBe listOf("adventure")
            if (disconnected) player.disconnect() else player.health = 0.0
            trackingSave.complete(null)
            flush()
            requireNotNull(screen)
            commands shouldBe emptyList()
        }
    }

    "a new visit remains open when an older quest's tracking receipt arrives" {
        questAcceptance {
            open(OptionalQuestKind.FARM)
            click("accept")
            open(OptionalQuestKind.ADVENTURE)
            val other = screen
            trackingSave.complete(null)
            flush()
            screen shouldBe other
            commands shouldBe emptyList()
        }
    }

    "a stale offer preserves the winner without triggering tracking or travel" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            open(farm)
            val winner = store.accept(player.uniqueId, farm, null).join()
            winner.accepted shouldBe true
            click("accept")
            view(farm)?.accepted shouldBe true
            trackingRequests shouldBe emptyList()
            commands shouldBe emptyList()
            store.load(player.uniqueId, farm).join() shouldBe winner.progress
        }
    }

    "reaching the farm or making progress during tracking prevents a second trip" {
        for (alreadyThere in listOf(true, false)) questAcceptance {
            val farm = OptionalQuestKind.FARM
            open(farm)
            click("accept")
            if (alreadyThere) {
                val field = paper.addSimpleWorld("sp11")
                player.teleport(Location(field, 200.0, 64.0, 450.0)) shouldBe true
                OptionalOnboardingService.resume(player)
            }
            if (!alreadyThere) OptionalOnboardingService.recordFarmShift(player.uniqueId, "quest-test:shift").toCompletableFuture().join()
            flush()
            view(farm)?.steps?.contains(OptionalQuestStep.FARM_VISITED) shouldBe true
            trackingSave.complete(null)
            flush()
            commands shouldBe emptyList()
            if (!alreadyThere) view(farm)?.completed shouldBe true
            click("farm")
            commands shouldBe listOf("arcfarms travel farm")
        }
    }

    "the palace foyer grants no visits and the three aisles advance the existing casino journey" {
        questAcceptance {
            val casino = OptionalQuestKind.CASINO
            open(casino)
            click("accept")
            val world = paper.addSimpleWorld("rc_atelier_palace")
            player.teleport(Location(world, 55.5, 6.0, 60.5, 180f, 0f)) shouldBe true
            open(casino)
            view(casino)?.casinoRoute shouldBe CasinoRoute.INSIDE
            trackingSave.complete(null)
            advanceTicks(20)
            view(casino)?.steps shouldBe emptySet()
            commands shouldBe emptyList()
            val visits = linkedMapOf(
                OptionalQuestStep.CASINO_GROUND_VISITED to Location(world, 16.5, 6.0, 56.5),
                OptionalQuestStep.CASINO_MIDDLE_VISITED to Location(world, 90.5, 6.0, 56.5),
                OptionalQuestStep.CASINO_UPPER_VISITED to Location(world, 16.5, 14.0, 24.5),
            )
            val seen = mutableSetOf<OptionalQuestStep>()
            for ((step, aisle) in visits) {
                OptionalOnboardingService.refreshTracking(player)
                waypoint shouldBe aisle.clone().add(0.0, 1.0, 0.0)
                player.teleport(aisle) shouldBe true
                advanceTicks(20)
                seen += step
                view(casino)?.steps shouldBe seen
                store.load(player.uniqueId, casino).join()?.steps shouldBe seen
            }
            view(casino)?.completed shouldBe false
            commands shouldBe emptyList()
        }
    }

    "casino admission uses the Denizen sphere and preserves a nearby offer's route on click" {
        questAcceptance {
            val casino = OptionalQuestKind.CASINO
            moveToLobby(-39.0, 68.0, 33.5)
            open(casino)
            view(casino)?.casinoRoute shouldBe CasinoRoute.ENTER
            moveToLobby(-30.0, 67.0, 31.75)
            view(casino)?.casinoRoute shouldBe CasinoRoute.LOCATE
            click("casino")
            commands shouldBe emptyList()
            click("accept")
            moveToLobby(-35.0, 68.0, 33.5)
            trackingSave.complete(null)
            flush()
            view(casino)?.accepted shouldBe true
            commands shouldBe emptyList()
            OptionalOnboardingService.refreshTracking(player)
            waypoint?.x shouldBe -33.15
            waypoint?.y shouldBe 67.0
            waypoint?.z shouldBe 31.75
        }
    }

    "a new offer cannot be accepted elsewhere, an existing casino quest keeps the explicit spawn trip" {
        questAcceptance {
            val casino = OptionalQuestKind.CASINO
            open(casino)
            val elsewhere = Location(paper.addSimpleWorld("other"), 0.0, 64.0, 0.0)
            player.teleport(elsewhere) shouldBe true
            view(casino)?.casinoRoute shouldBe CasinoRoute.RETURN_TO_SPAWN
            click("accept")
            view(casino)?.accepted shouldBe false
            screen?.buttons shouldBe emptyList()
            open(casino)
            click("accept")
            player.teleport(elsewhere) shouldBe true
            open(casino)
            trackingSave.complete(null)
            flush()
            commands shouldBe emptyList()
            click("casino_return_to_spawn")
            commands shouldBe listOf("spawn")
        }
    }

    "the casino locator preserves the current story and expires after 20 seconds" {
        questAcceptance {
            trackedQuest = "first_home"
            moveToLobby(-30.0, 67.0, 31.75)
            open(OptionalQuestKind.CASINO)
            click("casino_locate")
            waypoint?.x shouldBe -33.15
            advanceTicks(399)
            waypoint?.x shouldBe -33.15
            advanceTicks(1)
            waypoint shouldBe null
            trackedQuest shouldBe "first_home"
            trackingRequests shouldBe emptyList()
            store.load(player.uniqueId, OptionalQuestKind.CASINO).join() shouldBe null
            commands shouldBe emptyList()
        }
    }

    "switching stories or reaching the casino dismisses the temporary locator" {
        for (arrived in listOf(false, true)) questAcceptance {
            trackedQuest = "first_home"
            moveToLobby(-30.0, 67.0, 31.75)
            open(OptionalQuestKind.CASINO)
            click("casino_locate")
            waypoint?.x shouldBe -33.15
            if (arrived) {
                val casino = paper.addSimpleWorld("rc_atelier_palace")
                player.teleport(Location(casino, 55.5, 6.0, 60.5)) shouldBe true
                OptionalOnboardingService.resume(player)
            } else {
                trackedQuest = null
                OptionalOnboardingService.refreshTracking(player)
            }
            flush()
            waypoint shouldBe null
            trackingRequests shouldBe emptyList()
        }
    }

    "the hide button dismisses both manual and tracked casino guidance" {
        questAcceptance {
            moveToLobby(-30.0, 67.0, 31.75)
            open(OptionalQuestKind.CASINO)
            click("accept")
            trackingSave.complete(null)
            flush()
            click("casino_locate")
            waypoint?.x shouldBe -33.15
            open(OptionalQuestKind.CASINO)
            click("track")
            waypoint shouldBe null
            trackingRequests shouldBe listOf("casino", null)
            trackedQuest shouldBe null
        }
    }

    "the permanent destination remains usable without accepting" {
        questAcceptance {
            val farm = OptionalQuestKind.FARM
            open(farm)
            click("farm")
            commands shouldBe listOf("arcfarms travel farm")
            view(farm)?.accepted shouldBe false
            trackingRequests shouldBe emptyList()
        }
    }
})

private fun questAcceptance(action: OptionalAcceptanceFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        OptionalAcceptanceFixture(paper).use(action)
    }
}

private class OptionalAcceptanceFixture(val paper: MockBukkitTestRuntime) : AutoCloseable {
    val player = paper.addPlayer("OptionalQuest")
    val packets = mockk<PacketEventsHook>(relaxed = true)
    private val previousPackets = HookRegistry.packetEventsHook
    private val lobby = paper.addSimpleWorld("rc_origin_spawn")
    val guides = mapOf(
        OptionalQuestKind.ADVENTURE to npc(426, Location(lobby, 31.25, 66.0, 23.0)),
        OptionalQuestKind.CASINO to npc(452, Location(lobby, -34.5, 68.0, 32.5)),
        OptionalQuestKind.FARM to npc(464, Location(lobby, 73.0, 71.0, 11.5)),
    )
    val commands = mutableListOf<String>()
    val trackingRequests = mutableListOf<String?>()
    val trackingSave = CompletableFuture<Void>()
    var trackedQuest: String? = null
    var holdAccept: CompletableFuture<Unit> = CompletableFuture.completedFuture(Unit)
    var loseReceipt = false
    var failReads = false
    private val redis = InMemoryRedis()
    val store = OptionalQuestStore(redis)
    private val scheduler = TestTaskScheduler()
    private val previousScheduler = runCatching { Tasks.scheduler }.getOrNull()
    private val previousPlugin = ARC.plugin
    private val previousRedis = ARC.redisManager
    private val root = Files.createTempDirectory("optional-quest-accept")
    private val plain = PlainTextComponentSerializer.plainText()
    var screen: PaperDialogScreen? = null
        private set
    var waypoint: Location? = null
        private set
    private var onDismiss: (() -> Unit)? = null

    init {
        try {
            val host = paper.createSimplePlugin("QuestAcceptanceHost")
            paper.createSimplePlugin("Citizens")
            val registry = mockk<NPCRegistry>()
            for (npc in guides.values) {
                val id = npc.id
                every { registry.getById(id) } returns npc
            }
            mockkStatic(CitizensAPI::class)
            every { CitizensAPI.getNPCRegistry() } returns registry
            HookRegistry.packetEventsHook = packets
            moveToLobby(0.0, 67.0, 0.0)
            val services = paper.server.servicesManager
            services.register(ArcVisualPacketBudget::class.java, mockk(relaxed = true), host, ServicePriority.Normal)
            services.register(ArcDisplayPassengerService::class.java, mockk(relaxed = true), host, ServicePriority.Normal)
            services.register(ArcNativeCleanupService::class.java, mockk(relaxed = true), host, ServicePriority.Normal)
            Tasks.install(scheduler, cancelPrevious = false)
            ARC.plugin = mockk(relaxed = true) {
                every { dataPath } returns root
                every { server } returns paper.server
                // MockBukkit delegates listener discovery to the registering plugin's loader.
                @Suppress("DEPRECATION")
                every { pluginLoader } returns host.pluginLoader
                every { name } returns "OptionalAcceptance"
                every { isEnabled } returns true
                every { logger } returns host.logger
            }
            ARC.redisManager = mockk<PaperRedisClient> {
                every { saveMapEntries(any(), *anyVararg()) } answers {
                    val saved = redis.saveMapEntries(firstArg(), *secondArg<Array<String?>>()).get(5, TimeUnit.SECONDS)
                    CompletableFuture.completedFuture(saved)
                }
                every { loadMapEntries(any(), *anyVararg()) } answers {
                    if (failReads) return@answers CompletableFuture.failedFuture(IllegalStateException("read fixture"))
                    val fields = redis.getHash(firstArg())
                    CompletableFuture.completedFuture(secondArg<Array<String>>().map(fields::get))
                }
                every { compareAndSetMapEntry(any(), any(), any(), any()) } answers {
                    val hash = firstArg<String>()
                    val field = secondArg<String>()
                    val before = thirdArg<String?>()
                    val after = arg<String?>(3)
                    // This test controls completion explicitly, independent of the in-memory Redis worker.
                    holdAccept.thenApply {
                        val saved = redis.compareAndSetMapEntry(hash, field, before, after).get(5, TimeUnit.SECONDS)
                        if (loseReceipt) throw IllegalStateException("lost receipt fixture")
                        saved
                    }
                }
            }
            Config(root, "modules/onboarding.yml").apply {
                setBoolean("optional-quests.enabled", true)
                save()
            }
            Config(root, "modules/origin-spawn.yml").apply {
                setDouble("origin-portals.anchors.casino.x", -33.15)
                setDouble("origin-portals.anchors.casino.y", 67.0)
                setDouble("origin-portals.anchors.casino.z", 31.75)
                save()
            }
            mockkConstructor(StoryQuestWaypointHud::class)
            every { anyConstructed<StoryQuestWaypointHud>().refresh(player, any(), any(), any(), any()) } answers {
                waypoint = secondArg<Location?>()?.takeIf { it.world == player.world }
            }
            every { anyConstructed<StoryQuestWaypointHud>().clear(player) } answers { waypoint = null }
            every { anyConstructed<StoryQuestWaypointHud>().clear(player.uniqueId) } answers { waypoint = null }
            mockkObject(ArcMenus, StoryQuestJournal)
            every { ArcMenus.dialogDecoration } returns null
            every { ArcMenus.beginDialogFlow(player) } answers { dismiss() }
            every { ArcMenus.closeDialog(player) } answers { dismiss() }
            every { ArcMenus.ownsCurrentDialog(player) } answers { screen != null }
            every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers {
                screen = secondArg()
                onDismiss = arg(4)
            }
            every { StoryQuestJournal.isTracked(player, any()) } answers { trackedQuest == secondArg<String>() }
            every { StoryQuestJournal.track(player.uniqueId, any()) } answers {
                val questId = secondArg<String?>()
                trackingRequests += questId
                trackingSave.thenApply<Void> { trackedQuest = questId; null }
            }
            for (command in listOf("ag", "rccasino", "arcfarms", "spawn")) {
                paper.server.commandMap.register("optionaltest", object : Command(command) {
                    override fun execute(sender: CommandSender, label: String, args: Array<String>): Boolean {
                        sender shouldBe player
                        commands += (listOf(command) + args).joinToString(" ")
                        return true
                    }
                })
            }
            OptionalOnboardingService.init()
            flush()
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    private fun npc(npcId: Int, at: Location): NPC {
        val actor = mockk<LivingEntity> {
            every { uniqueId } returns UUID.randomUUID()
            every { world } returns lobby
            every { location } returns at
            every { isValid } returns true
            every { isTrackedBy(any()) } returns true
        }
        return mockk {
            every { id } returns npcId
            every { isSpawned } returns true
            every { entity } returns actor
        }
    }

    fun completions() = OnboardingSubCommand.tabComplete(player, arrayOf(""))

    fun expiredRun(kind: OptionalQuestKind): String {
        val past = System.currentTimeMillis() - 86_401_000L
        val previous = OptionalQuestStore(redis, clockMillis = { past }).accept(player.uniqueId, kind, null).join()
        return requireNotNull(previous.progress).runId
    }

    fun visitGuide(kind: OptionalQuestKind) {
        val npc = guides.getValue(kind)
        val at = requireNotNull(npc.entity).location
        if (player.world != lobby || player.location.distanceSquared(at) > 25.0) player.teleport(at) shouldBe true
        val click = NPCRightClickEvent(npc, player)
        paper.server.pluginManager.callEvent(click)
        click.isCancelled shouldBe true
        flush()
    }

    fun open(kind: OptionalQuestKind) {
        if (view(kind)?.accepted == true) OptionalOnboardingService.open(player, kind) else visitGuide(kind)
        flush()
    }

    fun view(kind: OptionalQuestKind) = OptionalOnboardingService.view(player, kind)

    fun moveToLobby(x: Double, y: Double, z: Double) {
        val lobby = paper.server.getWorld("rc_origin_spawn") ?: paper.addSimpleWorld("rc_origin_spawn")
        player.teleport(Location(lobby, x, y, z)) shouldBe true
    }

    fun advanceTicks(ticks: Long) {
        scheduler.tick(ticks)
        flush()
    }

    fun click(id: String) {
        val context = mockk<PaperDialogClickContext> { every { this@mockk.player } returns this@OptionalAcceptanceFixture.player }
        val buttons = requireNotNull(screen).buttons
        val button = checkNotNull(buttons.singleOrNull { it.id.value == id }) {
            "Expected action $id, available actions: ${buttons.map { it.id.value }}"
        }
        button.onClick.handle(context)
        flush()
    }

    fun dismiss() {
        val callback = onDismiss
        screen = null
        onDismiss = null
        callback?.invoke()
    }

    fun notice() = plain.serialize(requireNotNull(screen).body.first().text).trim()
    fun text(key: String) = plain.serialize(OptionalOnboardingService.text(key))

    fun flush() {
        repeat(8) { scheduler.executeImmediate() }
    }

    override fun close() {
        try {
            OptionalOnboardingService.shutdown()
            holdAccept.complete(Unit)
            trackingSave.complete(null)
        } finally {
            unmockkObject(ArcMenus, StoryQuestJournal)
            unmockkConstructor(StoryQuestWaypointHud::class)
            unmockkStatic(CitizensAPI::class)
            HookRegistry.packetEventsHook = previousPackets
            ARC.plugin = previousPlugin
            ARC.redisManager = previousRedis
            if (previousScheduler != null) Tasks.install(previousScheduler) else Tasks.reset()
            root.toFile().deleteRecursively()
        }
    }
}

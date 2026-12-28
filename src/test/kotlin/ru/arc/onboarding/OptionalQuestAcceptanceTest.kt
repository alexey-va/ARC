package ru.arc.onboarding

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.plugin.ServicePriority
import ru.arc.ARC
import ru.arc.config.Config
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcMenus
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class OptionalQuestAcceptanceTest : FreeSpec({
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

    "a player already at the farm or making progress gets no forced second trip" {
        for (alreadyThere in listOf(true, false)) questAcceptance {
            val farm = OptionalQuestKind.FARM
            if (alreadyThere) {
                val field = paper.addSimpleWorld("sp11")
                player.teleport(Location(field, 200.0, 64.0, 450.0)) shouldBe true
            }
            open(farm)
            click("accept")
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

    "a player already in the casino can start exploring from their current floor" {
        questAcceptance {
            val casino = OptionalQuestKind.CASINO
            val world = paper.addSimpleWorld("rc_atelier_casino")
            player.teleport(Location(world, 50.0, 60.0, 50.0)) shouldBe true
            open(casino)
            view(casino)?.casinoRoute shouldBe CasinoRoute.INSIDE
            click("accept")
            trackingSave.complete(null)
            flush()
            view(casino)?.steps shouldBe emptySet()
            commands shouldBe emptyList()
        }
    }

    "casino admission uses the Denizen sphere and preserves a nearby offer's route on click" {
        questAcceptance {
            val casino = OptionalQuestKind.CASINO
            moveToLobby(-40.0, 68.0, 33.5)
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

    "accepting casino elsewhere offers the explicit spawn trip" {
        questAcceptance {
            val casino = OptionalQuestKind.CASINO
            open(casino)
            view(casino)?.casinoRoute shouldBe CasinoRoute.RETURN_TO_SPAWN
            click("accept")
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
                val casino = paper.addSimpleWorld("rc_atelier_casino")
                player.teleport(Location(casino, 50.0, 60.0, 50.0)) shouldBe true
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
    val commands = mutableListOf<String>()
    val trackingRequests = mutableListOf<String?>()
    val trackingSave = CompletableFuture<Void>()
    var trackedQuest: String? = null
    var holdAccept: CompletableFuture<Unit> = CompletableFuture.completedFuture(Unit)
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
            val services = paper.server.servicesManager
            services.register(ArcVisualPacketBudget::class.java, mockk(relaxed = true), host, ServicePriority.Normal)
            services.register(ArcDisplayPassengerService::class.java, mockk(relaxed = true), host, ServicePriority.Normal)
            services.register(ArcNativeCleanupService::class.java, mockk(relaxed = true), host, ServicePriority.Normal)
            Tasks.install(scheduler, cancelPrevious = false)
            ARC.plugin = mockk(relaxed = true) {
                every { dataPath } returns root
                every { server } returns paper.server
                every { name } returns "OptionalAcceptance"
                every { isEnabled } returns true
                every { logger } returns host.logger
            }
            ARC.redisManager = mockk<PaperRedisClient> {
                every { loadMapEntries(any(), *anyVararg()) } answers {
                    val fields = redis.getHash(firstArg())
                    CompletableFuture.completedFuture(secondArg<Array<String>>().map(fields::get))
                }
                every { compareAndSetMapEntry(any(), any(), any(), any()) } answers {
                    val hash = firstArg<String>()
                    val field = secondArg<String>()
                    val before = thirdArg<String?>()
                    val after = arg<String?>(3)
                    // This test controls completion explicitly, independent of the in-memory Redis worker.
                    holdAccept.thenApply { redis.compareAndSetMapEntry(hash, field, before, after).get(5, TimeUnit.SECONDS) }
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

    fun open(kind: OptionalQuestKind) {
        OptionalOnboardingService.open(player, kind)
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
            ARC.plugin = previousPlugin
            ARC.redisManager = previousRedis
            if (previousScheduler != null) Tasks.install(previousScheduler) else Tasks.reset()
            root.toFile().deleteRecursively()
        }
    }
}

package ru.arc.onboarding

import com.google.gson.Gson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.plugin.ServicePriority
import ru.arc.config.Config
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.ARC
import ru.arc.commands.arc.ArcCommand
import ru.arc.commands.arc.subcommands.OnboardingSubCommand
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcMenus
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.lands.LandOwnership
import ru.arc.hooks.lands.LandsHook
import ru.ruscrafting.onboarding.api.OnboardingBuildProgressService
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.redis.InMemoryRedis
import ru.ruscrafting.onboarding.api.OnboardingBuildStatusService
import ru.ruscrafting.onboarding.api.OnboardingBuildStatusService.Snapshot
import ru.ruscrafting.onboarding.api.OnboardingBuildStatusService.State
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture

class OnboardingRestartTest : FunSpec({
    test("the private onboarding command stays out of player suggestions and is offered to administrators") {
        RestartFixture().use { f ->
            val arc = ArcCommand()
            val command = mockk<Command>(relaxed = true)
            fun suggestions() = arc.onTabComplete(f.player, command, "arc", arrayOf("onbo"))
            f.player.isOp = false
            suggestions() shouldBe emptyList()
            OnboardingSubCommand.execute(f.player, arrayOf("test"))
            f.store.load(f.player.uniqueId).join() shouldBe null
            f.allowGroupAdmin()
            suggestions() shouldBe listOf("onboarding")
        }
    }

    test("private mode keeps first visits and existing runs out of the journal without losing progress") {
        RestartFixture().use { f ->
            val id = f.player.uniqueId
            f.player.isOp = false
            OnboardingService.resume(f.player, firstJoin = true)
            OnboardingService.journalReady(id) shouldBe true
            OnboardingService.canAccess(f.player) shouldBe false
            OnboardingService.open(f.player)
            OnboardingService.enrollSelf(f.player)
            OnboardingService.restartSelf(f.player)
            f.store.load(id).join() shouldBe null
            val old = requireNotNull(f.store.accept(id, null, OnboardingPlace.fromChunk("survival", 2, 3)).join())
            f.seed(old)
            OnboardingService.canAccess(f.player) shouldBe false
            OnboardingService.guideView(f.player) shouldBe null
            OnboardingService.resume(f.player)
            OnboardingService.open(f.player)
            OnboardingService.stopSelf(f.player)
            OnboardingService.record(id, OnboardingBuildProgressService.Stage.BOOK_OPENED, "survival", 32, 48, null)
                .toCompletableFuture().join()
            f.scheduler.executeImmediate()
            OnboardingService.hasActiveQuest(id) shouldBe false
            OnboardingService.currentRunId(id) shouldBe null
            OnboardingService.questView(f.player) shouldBe null
            f.store.load(id).join() shouldBe old
            f.replacements shouldBe 0
            verify(exactly = 0) {
                f.hud.welcome(any())
                f.menu.beginPending(any())
                ArcMenus.beginDialogFlow(any())
                StoryQuestJournal.track(any(), any())
            }
        }
    }

    test("an admin can explicitly test and accept First Home in private mode without changing their inventory") {
        RestartFixture(testDialog = true).use { f ->
            f.player.isOp = false
            f.allowGroupAdmin()
            f.player.hasPermission("arc.admin") shouldBe false
            OnboardingService.canTestFirstHome(f.player) shouldBe true
            OnboardingService.restartSelf(f.player)
            verify(exactly = 0) { OptionalOnboardingService.reset(any()) }
            OnboardingService.resume(f.player, firstJoin = true)
            f.await { OnboardingService.journalReady(f.player.uniqueId) }
            OnboardingService.questView(f.player) shouldBe null
            verify(exactly = 0) { f.hud.welcome(any()) }
            OnboardingService.enrollSelf(f.player)
            f.await { f.screen?.buttons?.any { it.id.value == "accept" } == true }
            OnboardingService.questView(f.player)?.accepted shouldBe false
            f.openAndClick("accept")
            f.await { f.trackingRequested }
            f.trackingReset.complete(null)
            f.await { f.commands.isNotEmpty() }
            f.store.load(f.player.uniqueId).join()!!.status shouldBe OnboardingStatus.ACTIVE
            f.replacements shouldBe 0
        }
    }

    test("a private invitation cannot be used after administrator rights are removed") {
        RestartFixture(testDialog = true).use { f ->
            val offer = f.store.enroll(f.player.uniqueId).join()
            f.openAndClick("accept") { f.player.isOp = false }
            OnboardingService.questView(f.player) shouldBe null
            f.store.load(f.player.uniqueId).join() shouldBe offer
            f.trackingRequested shouldBe false
            f.commands shouldBe emptyList()
        }
    }

    test("a first Spawn visit is one twenty second cue, never a dialog, trip or enrolment") {
        RestartFixture(publicQuest = true).use { f ->
            val id = f.player.uniqueId
            OnboardingService.resume(f.player, firstJoin = true)
            f.await { OnboardingService.journalReady(id) }
            verify(exactly = 1) { f.hud.welcome(f.player) }
            f.scheduler.tick(399)
            OnboardingService.refreshTracking(f.player)
            verify(exactly = 2) { f.hud.welcome(f.player) }
            f.scheduler.tick()
            OnboardingService.refreshTracking(f.player)
            OnboardingService.leave(id)
            OnboardingService.resume(f.player)
            f.await { OnboardingService.journalReady(id) }
            verify(exactly = 2) { f.hud.welcome(f.player) }
            verify(exactly = 0) { StoryQuestJournal.track(any(), any()) }
            f.screen shouldBe null
            f.commands shouldBe emptyList()
            f.store.load(id).join() shouldBe null
        }
    }

    test("the single home route requires one click and never dispatches before the tracking receipt") {
        RestartFixture(publicQuest = true).use { f ->
            f.openAndClick("accept")
            f.await { f.trackingRequested }
            f.commands shouldBe emptyList()
            f.trackingReset.complete(null)
            f.await { f.commands.isNotEmpty() }
            f.screen shouldBe null
            f.commands shouldBe listOf("arc rtp vanilla --only-if-first")
            f.store.load(f.player.uniqueId).join()!!.status shouldBe OnboardingStatus.ACTIVE
        }
    }

    test("travel without a quest does not write progress or start guidance") {
        RestartFixture(publicQuest = true).use { f ->
            f.openAndClick("worlds")
            f.commands shouldBe listOf("arc rtp vanilla --only-if-first")
            f.store.load(f.player.uniqueId).join() shouldBe null
            verify(exactly = 0) { StoryQuestJournal.track(any(), any()) }
        }
    }

    test("a player who accepts at the destination can save a home without a second trip") {
        RestartFixture(publicQuest = true).use { f ->
            f.player.teleport(Location(f.homeWorld, 16.0, 60.0, 32.0)) shouldBe true
            f.openAndClick("accept")
            f.await { f.trackingRequested }
            f.trackingReset.complete(null)
            f.await { f.screen == null }
            OnboardingService.questView(f.player)?.goal shouldBe OnboardingQuestGoal.HOME
            f.store.load(f.player.uniqueId).join()!!.milestones shouldBe setOf(OnboardingMilestone.FIRST_RTP)
            f.commands shouldBe emptyList()
        }
    }

    test("dismissing the pending window cancels the trip even when tracking succeeds later") {
        RestartFixture(publicQuest = true).use { f ->
            f.openAndClick("accept")
            f.await { f.trackingRequested }
            f.dismiss()
            f.trackingReset.complete(null)
            f.scheduler.executeImmediate()
            f.commands shouldBe emptyList()
            f.screen shouldBe null
            f.store.load(f.player.uniqueId).join()!!.status shouldBe OnboardingStatus.ACTIVE
        }
    }

    test("failed tracking returns to the saved step and does not teleport the player") {
        RestartFixture(publicQuest = true).use { f ->
            f.openAndClick("accept")
            f.await { f.trackingRequested }
            f.trackingReset.completeExceptionally(IllegalStateException("tracking unavailable"))
            f.await { f.screen?.buttons?.any { it.id.value != "accept" } == true }
            f.commands shouldBe emptyList()
            f.store.load(f.player.uniqueId).join()!!.status shouldBe OnboardingStatus.ACTIVE
        }
    }

    test("a changed offer is reloaded and cannot authorize a different run") {
        RestartFixture(publicQuest = true).use { f ->
            val id = f.player.uniqueId
            f.openAndClick("accept") { f.store.enroll(id).join() }
            f.await { OnboardingService.questView(f.player)?.runId != "new" }
            verify(exactly = 0) { StoryQuestJournal.track(any(), any()) }
            f.commands shouldBe emptyList()
            f.store.load(id).join()!!.status shouldBe OnboardingStatus.OFFERED
        }
    }

    test("restart waits for optional reset and tracking before replacing the home run and opens no dialog") {
        RestartFixture().use { f ->
            val before = f.store.enroll(f.player.uniqueId).join()
            f.store.accept(f.player.uniqueId, before.runId).join()
            f.seed(f.store.load(f.player.uniqueId).join()!!)

            OnboardingService.restartSelf(f.player)
            f.scheduler.executeImmediate()
            f.store.load(f.player.uniqueId).join()!!.runId shouldBe before.runId
            verify(exactly = 0) { StoryQuestJournal.track(any(), any()) }

            f.optionalReset.complete(Unit)
            f.scheduler.executeImmediate()
            verify(exactly = 1) { StoryQuestJournal.track(f.player.uniqueId, null) }
            f.store.load(f.player.uniqueId).join()!!.runId shouldBe before.runId

            f.trackingReset.complete(null)
            f.await { f.replacements == 1 }
            val after = f.store.load(f.player.uniqueId).join()!!
            (after.runId == before.runId) shouldBe false
            after.status shouldBe OnboardingStatus.OFFERED
            after.milestones shouldBe emptySet()
            f.replacements shouldBe 1
            f.assertNoDialog()
        }
    }

    test("a confirmed move credits only its original run and the project is reconciled on rejoin") {
        RestartFixture().use { f ->
            val owner = f.player.uniqueId
            val run = f.store.enroll(owner).join().runId
            f.store.accept(owner, run).join()
            val home = OnboardingPlace.fromBlock("survival", 32, 48)
            f.store.observe(owner, run, OnboardingMilestone.FIRST_RTP).join()
            f.store.observe(owner, run, OnboardingMilestone.HOME_CREATED, OnboardingPlace.fromBlock("survival", 15, 48)).join()
            f.seed(f.store.observe(owner, run, OnboardingMilestone.LAND_CLAIMED, home).join()!!)
            fun relocate(capturedRun: String) {
                OnboardingService.recordHomeSaved(f.player, "survival", 32, 48, true, capturedRun, created = false)
                f.scheduler.executeImmediate()
            }
            relocate(UUID.randomUUID().toString())
            f.store.load(owner).join()!!.footholdPlaces shouldBe emptySet()
            relocate(run)
            f.await { OnboardingService.questView(f.player)?.goal == OnboardingQuestGoal.BUILD }
            f.store.load(owner).join()!!.footholdPlaces shouldBe setOf(home)

            val cancelled = UUID.randomUUID()
            val replacement = UUID.randomUUID()
            fun start(operation: UUID) = f.store.observe(owner, run, OnboardingMilestone.AUTOBUILD_STARTED,
                home, operationId = operation.toString()).join()!!
            fun rejoin(completed: Boolean = false) {
                OnboardingService.leave(owner)
                OnboardingService.resume(f.player)
                f.await { OnboardingService.journalReady(owner) && (!completed || OnboardingService.questView(f.player)?.completed == true) }
            }
            val first = start(cancelled)
            rejoin()
            f.store.load(owner).join() shouldBe first
            OnboardingService.questView(f.player)!!.buildState shouldBe null
            var latest = Snapshot(State.PAUSED, "survival", 32, 48)
            val requested = mutableListOf<Pair<UUID, UUID>>()
            f.builder { id, operation ->
                requested += id to operation
                latest
            }
            rejoin()
            OnboardingService.questView(f.player)!!.buildState shouldBe State.PAUSED
            requested.toSet() shouldBe setOf(owner to cancelled)
            latest = Snapshot(State.CANCELLED, "survival", 32, 48)
            rejoin()
            OnboardingService.questView(f.player)!!.buildState shouldBe State.CANCELLED
            f.store.load(owner).join()!!.status shouldBe OnboardingStatus.ACTIVE

            val started = start(replacement)
            latest = Snapshot(State.COMPLETED, "survival", 0, 0)
            rejoin()
            f.store.load(owner).join() shouldBe started
            requested.last() shouldBe (owner to replacement)
            latest = Snapshot(State.COMPLETED, "survival", 32, 48)
            // Building in a once-owned place may finish after a sale or a temporary Lands outage.
            for (ownership in listOf(LandOwnership.FOREIGN, LandOwnership.UNAVAILABLE, LandOwnership.UNCLAIMED)) {
                f.ownership = ownership
                rejoin()
                OnboardingService.record(owner, OnboardingBuildProgressService.Stage.BUILD_COMPLETED,
                    "survival", 32, 48, replacement.toString()).toCompletableFuture().join()
                f.scheduler.executeImmediate()
                f.store.load(owner).join() shouldBe started
            }
            f.ownership = LandOwnership.OWNED
            rejoin(completed = true)
            val done = f.store.load(owner).join()!!
            done.status shouldBe OnboardingStatus.COMPLETED
            done.buildOperationId shouldBe replacement.toString()
            requested.clear()
            rejoin()
            requested shouldBe emptyList()
            f.store.load(owner).join() shouldBe done
        }
    }

    test("a claim made on behalf of another owner does not credit the initial quest") {
        RestartFixture().use { f ->
            val owner = f.player.uniqueId
            val place = OnboardingPlace.fromChunk("survival", 2, 3)
            val state = requireNotNull(f.store.accept(owner, null, place).join())
            f.seed(state)
            for (ownership in listOf(LandOwnership.FOREIGN, LandOwnership.UNAVAILABLE, LandOwnership.UNCLAIMED)) {
                f.ownership = ownership
                OnboardingService.recordLandClaimed(f.player, "survival", 2, 3)
                f.scheduler.executeImmediate()
                f.store.load(owner).join() shouldBe state
            }
            f.ownership = LandOwnership.OWNED
            OnboardingService.recordLandClaimed(f.player, "survival", 2, 3)
            f.await { f.store.load(owner).join()?.landPlaces == setOf(place) }
        }
    }

    test("failed optional reset preserves the home run and inventory and reports failure without a dialog") {
        RestartFixture().use { f ->
            val before = f.store.enroll(f.player.uniqueId).join()
            f.seed(before)
            OnboardingService.restartSelf(f.player)
            f.optionalReset.completeExceptionally(IllegalStateException("storage unavailable"))
            f.scheduler.executeImmediate()
            f.store.load(f.player.uniqueId).join() shouldBe before
            f.replacements shouldBe 0
            verify(exactly = 0) { StoryQuestJournal.track(any(), any()) }
            f.assertNoDialog()
        }
    }
})

/** Installs the real command controller with its private runtime; persistence stays real in memory. */
private class RestartFixture(publicQuest: Boolean = false, testDialog: Boolean = publicQuest) : AutoCloseable {
    private val paper = MockBukkitTestRuntime.open()
    val player = paper.addPlayer("RestartAdmin").also { it.isOp = true }
    val homeWorld = paper.addSimpleWorld("survival")
    private val previousName = ARC.serverName
    val hud = mockk<OnboardingHud>(relaxed = true)
    var trackingRequested = false
    val commands = mutableListOf<String>()
    var screen: PaperDialogScreen? = null
        private set
    private var onDismiss: (() -> Unit)? = null
    val store = OnboardingStore(InMemoryRedis(), Gson())
    val scheduler = TestTaskScheduler()
    private val previousScheduler = runCatching { Tasks.scheduler }.getOrNull()
    private val previousPlugin = ARC.plugin
    private val previousLands = HookRegistry.landsHook
    var ownership = LandOwnership.OWNED
    private val root = Files.createTempDirectory("onboarding-restart-")
    private val worker = BoundedAsyncExecutor("onboarding-restart-test", 1, 4)
    val menu = mockk<OnboardingQuestDialog>(relaxed = true)
    private var dialog: OnboardingQuestDialog? = null
    private val inventory = mockk<OnboardingStarterInventory>()
    private val runtimeField = OnboardingService.javaClass.getDeclaredField("runtime").apply { isAccessible = true }
    private lateinit var runtime: Any
    val optionalReset = CompletableFuture<Unit>()
    val trackingReset = CompletableFuture<Void>()
    var replacements = 0

    init {
      try {
        check(runtimeField.get(OnboardingService) == null)
        Tasks.install(scheduler, cancelPrevious = false)
        val plugin = mockk<ARC>(relaxed = true)
        every { plugin.dataPath } returns root
        every { plugin.backgroundOwner() } returns worker
        ARC.plugin = plugin
        val world = homeWorld
        ARC.serverName = "spawn"
        HookRegistry.landsHook = mockk<LandsHook> {
            every { chunkOwnership(player.uniqueId, world, any(), any()) } answers { ownership }
        }
        val type = OnboardingService.javaClass.declaredClasses.single { it.simpleName == "Runtime" }
        val config = if (testDialog) {
            Files.createDirectories(root.resolve("modules"))
            Files.writeString(root.resolve("modules/onboarding.yml"), "worlds: [survival, mining, vanilla]\nquest:\n  public-enabled: $publicQuest\n")
            Files.writeString(root.resolve("modules/misc.yml"), "rtp-respawn:\n  allowed-worlds: [vanilla, mining]\n")
            OnboardingConfig.load(Config(root, "modules/onboarding.yml"))
        } else mockk<OnboardingConfig>(relaxed = true) {
            every { allowsQuestWorld("survival") } returns true
        }
        runtime = type.declaredConstructors.single().apply { isAccessible = true }.newInstance(config, store)
        fun field(name: String, value: Any) = type.getDeclaredField(name).apply { isAccessible = true }.set(runtime, value)
        field("menu", menu)
        field("starterInventory", inventory)
        field("hud", hud)
        runtimeField.set(OnboardingService, runtime)
        mockkObject(OptionalOnboardingService, StoryQuestJournal, ArcMenus)
        every { OptionalOnboardingService.reset(player) } returns optionalReset
        every { OptionalOnboardingService.dismissPending(player.uniqueId) } returns Unit
        every { StoryQuestJournal.track(player.uniqueId, null) } returns trackingReset
        every { StoryQuestJournal.isTracked(any(), any()) } returns false
        if (testDialog) {
            player.isOp = !publicQuest
            every { ArcMenus.dialogDecoration } returns null
            every { ArcMenus.beginDialogFlow(player) } answers { dismiss() }
            every { ArcMenus.closeDialog(player) } answers { dismiss() }
            every { ArcMenus.ownsCurrentDialog(player) } answers { screen != null }
            every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers {
                screen = secondArg()
                onDismiss = arg(4)
            }
            every { StoryQuestJournal.track(player.uniqueId, "first_home") } answers {
                trackingRequested = true
                trackingReset
            }
            dialog = OnboardingService.questDialog(config)
            field("menu", requireNotNull(dialog))
            paper.server.commandMap.register("hometest", object : Command("arc") {
                override fun execute(sender: CommandSender, label: String, args: Array<String>): Boolean {
                    sender shouldBe player
                    commands += (listOf(label) + args).joinToString(" ")
                    return true
                }
            })
        }
        every { inventory.isPending(any()) } returns false
        every { inventory.replace(player, any(), any()) } answers {
            thirdArg<() -> CompletableFuture<Unit>>().invoke().thenApply { replacements++; root.resolve("backup.json") }
        }
      } catch (failure: Throwable) {
        close()
        throw failure
      }
    }

    fun openAndClick(action: String, beforeClick: () -> Unit = {}) {
        OnboardingService.open(player)
        await { screen?.buttons?.any { it.id.value == action } == true }
        val button = requireNotNull(screen).buttons.single { it.id.value == action }
        beforeClick()
        button.onClick.handle(mockk<PaperDialogClickContext> { every { this@mockk.player } returns this@RestartFixture.player })
        scheduler.executeImmediate()
    }

    fun dismiss() {
        val callback = onDismiss
        screen = null
        onDismiss = null
        callback?.invoke()
    }

    fun allowGroupAdmin() {
        player.addAttachment(paper.createSimplePlugin("AdminGroup"), "group.admin", true)
    }

    fun builder(service: OnboardingBuildStatusService) {
        paper.server.servicesManager.register(OnboardingBuildStatusService::class.java, service,
            paper.createSimplePlugin("ArcBuilder"), ServicePriority.Normal)
    }

    fun seed(progress: OnboardingProgress) {
        @Suppress("UNCHECKED_CAST")
        val players = runtime.javaClass.getDeclaredField("players").apply { isAccessible = true }.get(runtime)
            as MutableMap<java.util.UUID, OnboardingProgress>
        players[player.uniqueId] = progress
    }

    fun assertNoDialog() {
        verify(exactly = 1) { OptionalOnboardingService.dismissPending(player.uniqueId) }
        verify(exactly = 0) { menu.beginPending(any()); menu.finish(any(), any(), any()) }
        verify(exactly = 0) { ArcMenus.beginDialogFlow(any()) }
    }

    fun await(ready: () -> Boolean) {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
        while (!ready() && System.nanoTime() < deadline) {
            scheduler.executeImmediate()
            Thread.sleep(1)
        }
        ready() shouldBe true
        scheduler.executeImmediate()
    }

    override fun close() {
        runtimeField.set(OnboardingService, null)
        if (this::runtime.isInitialized)
            (runtime.javaClass.getDeclaredField("tasks").apply { isAccessible = true }.get(runtime) as LifecycleTaskScope).close()
        dialog?.close()
        ARC.serverName = previousName
        unmockkObject(OptionalOnboardingService, StoryQuestJournal, ArcMenus)
        HookRegistry.landsHook = previousLands
        ARC.plugin = previousPlugin
        if (previousScheduler != null) Tasks.install(previousScheduler) else Tasks.reset()
        worker.closeAsync().join()
        paper.close()
        root.toFile().deleteRecursively()
    }
}

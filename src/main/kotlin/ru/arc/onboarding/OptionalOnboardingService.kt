package ru.arc.onboarding

import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.plugin.ServicePriority
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.ARC
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.core.whenCompleteSync
import ru.arc.gui.ArcMenus
import ru.arc.util.Logging.error
import ru.ruscrafting.onboarding.api.CasinoIntroService
import ru.ruscrafting.onboarding.api.OptionalOnboardingProgressService
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionException

/** Optional side quests own no rewards and never change the initial home quest. All Bukkit access is on Paper. */
object OptionalOnboardingService : OptionalOnboardingProgressService {
    private data class Key(val player: UUID, val kind: OptionalQuestKind)
    private data class CasinoEntranceHint(val trackedQuest: String?, val expiry: ScheduledTask)

    private class Runtime(val config: OptionalQuestConfig, val store: OptionalQuestStore) {
        val tasks = LifecycleTaskScope()
        val players = mutableMapOf<Key, OptionalQuestProgress>()
        val tails = mutableMapOf<Key, CompletableFuture<*>>()
        val pending = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()
        val trials = mutableMapOf<UUID, MutableMap<CasinoIntroService.Game, CasinoIntroService.State>>()
        val npcs = mutableMapOf<OptionalQuestKind, OnboardingQuestNpc>()
        val locationPending = mutableSetOf<Key>()
        val loaded = mutableSetOf<Key>()
        val resetGenerations = mutableMapOf<UUID, Long>()
        val resetting = mutableMapOf<UUID, CompletableFuture<Unit>>()
        val casinoEntranceHints = mutableMapOf<UUID, CasinoEntranceHint>()
        val hud = OptionalQuestHud(config::text, config.areas.getValue(OptionalQuestStep.FARM_VISITED))
        val guidance = OptionalQuestGuidance(config)
        lateinit var menu: OptionalQuestDialog
    }

    @Volatile private var runtime: Runtime? = null
    private var drained = CompletableFuture.completedFuture(Unit)

    internal fun init() {
        shutdown()
        // Startup/manual reload is a maintenance boundary; finish accepted Redis writes first.
        drained.handle { _, _ -> Unit }.join()
        val config = OptionalQuestConfig(Config(ARC.instance.dataPath,
            ConfigManager.moduleYamlRelative(ARC.instance.dataPath, "onboarding.yml")))
        config.validate()
        if (!config.enabled) return
        val store = ARC.redisManager?.let(::OptionalQuestStore) ?: return
        val current = Runtime(config, store)
        runtime = current
        current.menu = OptionalQuestDialog(::view, ::accept, ::action,
            nearGuide = { player, kind -> current.npcs[kind]?.nearby(player) == true },
            text = config::text, hideGuidance = ::dismissCasinoEntrance)
        Bukkit.getServicesManager().register(OptionalOnboardingProgressService::class.java, this, ARC.instance, ServicePriority.Normal)
        if (Bukkit.getPluginManager().isPluginEnabled("Citizens")) {
            config.npcIds.filterValues { it >= 0 }.forEach { (kind, npcId) ->
                current.npcs[kind] = OnboardingQuestNpc(ARC.instance, npcId,
                    visible = { player -> offered(current, Key(player.uniqueId, kind)) },
                    eligible = { player -> runtime === current && !player.isDead && player.gameMode != GameMode.SPECTATOR &&
                        player.world.name == "rc_origin_spawn" },
                    open = { player -> openQuest(player, kind, beginFlow = true, fromGuide = true) },
                    displays = null).also { it.start() }
            }
        }
        var lastTickMillis = System.currentTimeMillis()
        current.tasks.runTimer(20L, 20L) {
            val now = System.currentTimeMillis()
            Bukkit.getOnlinePlayers().forEach { player ->
                observeLocation(current, player, now, lastTickMillis)
                refreshHud(current, player)
            }
            lastTickMillis = now
        }
        Bukkit.getOnlinePlayers().forEach(::resume)
    }

    internal fun shutdown() {
        val previous = runtime ?: return
        runtime = null
        Bukkit.getServicesManager().unregister(OptionalOnboardingProgressService::class.java, this)
        previous.menu.close()
        previous.hud.close()
        previous.guidance.close()
        previous.npcs.values.forEach(OnboardingQuestNpc::close)
        previous.tasks.close()
        drained = CompletableFuture.allOf(*previous.pending.toTypedArray()).thenApply { Unit }
    }

    internal fun closeCompletion(): CompletableFuture<Unit> = CompletableFuture.allOf(drained, StoryQuestJournal.closeCompletion()).thenApply { Unit }

    /** Invalidates a prior visit immediately, before the administrator's asynchronous inventory backup. */
    internal fun dismissPending(playerId: UUID) {
        runtime?.menu?.forget(playerId)
        dismissCasinoEntrance(playerId)
    }

    internal fun dismissCasinoEntrance(playerId: UUID) {
        val current = runtime ?: return
        val hint = current.casinoEntranceHints.remove(playerId) ?: return
        hint.expiry.cancel()
        current.guidance.clear(playerId)
    }

    /** Paper-thread entry; succeeds after durable deletion and cache reconciliation, without opening a menu. */
    internal fun reset(player: Player): CompletableFuture<Unit> {
        check(Bukkit.isPrimaryThread()) { "Optional quest resets must start on Paper" }
        val current = runtime
        if (current == null) {
            val redis = ARC.redisManager
                ?: return CompletableFuture.failedFuture(IllegalStateException("Optional quest storage unavailable"))
            // Manual resets on a disabled node share the existing lifecycle drain before reinitialization.
            val pending = drained.handle { _, _ -> Unit }.thenCompose { OptionalQuestStore(redis).reset(player.uniqueId) }
            drained = pending
            return pending
        }
        val playerId = player.uniqueId
        current.resetting[playerId]?.let { return it }
        val result = CompletableFuture<Unit>()
        current.resetting[playerId] = result
        current.resetGenerations[playerId] = generation(current, playerId) + 1
        current.loaded.removeIf { it.player == playerId }
        try {
            current.npcs.values.forEach { it.clear(playerId) }
            current.menu.forget(playerId)
            dismissCasinoEntrance(playerId)
            current.hud.clear(playerId)
            current.guidance.clear(playerId)
        } catch (failure: Throwable) {
            current.resetting.remove(playerId, result)
            error("Could not prepare optional quest reset for {}", playerId, failure)
            resume(player)
            result.completeExceptionally(failure)
            return result
        }

        val keys = OptionalQuestKind.entries.map { Key(playerId, it) }
        val saved = CompletableFuture.allOf(*keys.mapNotNull(current.tails::get).toTypedArray())
            .handle { _, _ -> Unit }.thenCompose { current.store.reset(playerId) }
        keys.forEach { current.tails[it] = saved }
        current.pending += saved
        saved.whenComplete { _, failure ->
            current.pending.remove(saved)
            current.tasks.callSync {
                if (runtime !== current) throw CancellationException("Optional quest runtime changed during reset")
                current.resetting.remove(playerId, result)
                current.players.keys.removeIf { it.player == playerId }
                current.trials.remove(playerId)
                current.locationPending.removeAll(keys.toSet())
                current.menu.forget(playerId)
                current.hud.clear(playerId)
                current.guidance.clear(playerId)
                val viewer = Bukkit.getPlayer(playerId)?.takeIf(Player::isOnline)
                if (failure != null) {
                    error("Optional quest reset failed for {}", playerId, failure)
                    // A lost acknowledgement may follow a committed HDEL; reload the actual state before offering anything.
                    if (viewer != null) resume(viewer)
                    throw CompletionException(failure)
                }
                if (viewer != null) {
                    current.loaded.addAll(keys)
                    current.npcs.values.forEach { it.refresh(viewer) }
                }
                Unit
            }.whenComplete { _, callbackFailure ->
                if (callbackFailure == null) result.complete(Unit) else result.completeExceptionally(callbackFailure)
            }
        }
        return result
    }

    internal fun view(player: Player, kind: OptionalQuestKind): OptionalQuestView? {
        val current = runtime ?: return null
        if (player.uniqueId in current.resetting || Key(player.uniqueId, kind) !in current.loaded) return null
        val progress = current.players[Key(player.uniqueId, kind)]
        val view = OptionalQuestView.from(kind, progress, System.currentTimeMillis())
        return view.copy(trialStates = current.trials[player.uniqueId]?.toMap().orEmpty(),
            primisStage = if (kind == OptionalQuestKind.ADVENTURE && view.accepted && !view.completed)
                Bukkit.getServicesManager().load(ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService::class.java)?.stage(player.uniqueId)
                    ?: ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService.Stage.UNAVAILABLE
            else ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService.Stage.UNAVAILABLE,
            inPrimis = kind == OptionalQuestKind.ADVENTURE && player.world.name == "em_primis",
            casinoRoute = if (kind == OptionalQuestKind.CASINO) current.guidance.casinoRoute(player) else CasinoRoute.ENTER)
    }

    internal fun text(key: String): Component = runtime?.config?.text(key) ?: Component.empty()

    internal fun activeView(player: Player): OptionalQuestView? {
        val current = runtime ?: return null
        if (player.uniqueId in current.resetting) return null
        val now = System.currentTimeMillis()
        val active = OptionalQuestKind.entries.filter { kind ->
            current.players[Key(player.uniqueId, kind)]?.let { !it.completed && !it.expired(now) } == true
        }
        val kind = active.firstOrNull { StoryQuestJournal.isTracked(player, it.id) } ?: return null
        return view(player, kind)
    }

    private fun refreshHud(current: Runtime, player: Player) {
        if (valid(current, player)) {
            val view = activeView(player)
            val hint = current.casinoEntranceHints[player.uniqueId]
            val locateCasino = hint != null && !player.isDead && player.world.name == "rc_origin_spawn" &&
                hint.trackedQuest == trackedQuest(player, view)
            if (hint != null && !locateCasino) dismissCasinoEntrance(player.uniqueId)
            current.hud.refresh(player, view)
            current.guidance.refresh(player, view, locateCasino)
        }
    }

    private fun trackedQuest(player: Player, view: OptionalQuestView?): String? =
        view?.kind?.id ?: "first_home".takeIf { StoryQuestJournal.isTracked(player, it) }

    private fun locateCasinoEntrance(current: Runtime, player: Player) {
        val playerId = player.uniqueId
        dismissCasinoEntrance(playerId)
        val expiry = current.tasks.runLater(20L * 20L) {
            dismissCasinoEntrance(playerId)
            refreshHud(current, player)
        } ?: return
        current.casinoEntranceHints[playerId] = CasinoEntranceHint(trackedQuest(player, activeView(player)), expiry)
        ArcMenus.closeDialog(player)
        refreshHud(current, player)
    }

    internal fun journalReady(playerId: UUID): Boolean = runtime?.let { current ->
        playerId !in current.resetting && OptionalQuestKind.entries.all { Key(playerId, it) in current.loaded }
    } ?: true

    internal fun refreshTracking(player: Player) { runtime?.let { refreshHud(it, player) } }

    internal fun refreshAfterTeleport(player: Player) {
        val current = runtime ?: return
        current.tasks.runLater(1L) { refreshHud(current, player) }
    }

    internal fun resume(player: Player) {
        val current = runtime ?: return
        if (!valid(current, player)) return
        refreshHud(current, player)
        OptionalQuestKind.entries.forEach { kind ->
            request(current, player, kind, { current.store.load(player.uniqueId, kind) }) { progress ->
                if (progress != null) observeLocation(current, player)
                if (kind == OptionalQuestKind.CASINO && progress != null) reconcileTrials(current, player)
            }
        }
    }

    internal fun leave(playerId: UUID) {
        val current = runtime ?: return
        dismissCasinoEntrance(playerId)
        current.npcs.values.forEach { it.clear(playerId) }
        current.players.keys.removeIf { it.player == playerId }
        current.loaded.removeIf { it.player == playerId }
        current.trials.remove(playerId)
        current.hud.clear(playerId)
        current.guidance.clear(playerId)
        current.menu.forget(playerId)
        current.tails.entries.removeIf { it.key.player == playerId && it.value.isDone }
    }

    private fun offered(current: Runtime, key: Key): Boolean {
        if (key !in current.loaded || key.player in current.resetting) return false
        val run = current.players[key] ?: return true
        return run.expired(System.currentTimeMillis())
    }

    private fun withholdOffer(current: Runtime, key: Key) {
        if (!offered(current, key)) return
        current.loaded.remove(key)
        current.npcs[key.kind]?.clear(key.player)
    }

    /** Journal, command and TAB consume only known, unexpired runs. Never load storage for completion. */
    internal fun discovered(playerId: UUID, kind: OptionalQuestKind): Boolean {
        val current = runtime ?: return false
        val key = Key(playerId, kind)
        return key in current.loaded && playerId !in current.resetting && current.players[key]?.expired(System.currentTimeMillis()) == false
    }

    fun open(player: Player, questId: String) {
        val kind = OptionalQuestKind.entries.singleOrNull { it.id.equals(questId, true) } ?: return
        val current = runtime ?: return
        if (!discovered(player.uniqueId, kind)) {
            val known = Key(player.uniqueId, kind) in current.loaded
            player.sendMessage(current.config.text(if (known) "return-to-guide" else "unavailable"))
            return
        }
        openQuest(player, kind, beginFlow = true, fromGuide = false)
    }

    internal fun open(player: Player, kind: OptionalQuestKind, beginFlow: Boolean = true) {
        if (!discovered(player.uniqueId, kind)) return
        openQuest(player, kind, beginFlow, fromGuide = false)
    }

    private fun openQuest(player: Player, kind: OptionalQuestKind, beginFlow: Boolean, fromGuide: Boolean) {
        val current = runtime ?: return
        if (!valid(current, player) || fromGuide && current.npcs[kind]?.nearby(player) != true) return
        if (kind != OptionalQuestKind.CASINO) dismissCasinoEntrance(player.uniqueId)
        OnboardingService.dismissWelcome(player)
        if (beginFlow) ArcMenus.beginDialogFlow(player)
        val visit = current.menu.beginPending(player, kind)
        request(current, player, kind, { current.store.load(player.uniqueId, kind) }, visit) { progress ->
            if (kind == OptionalQuestKind.CASINO && progress != null) reconcileTrials(current, player)
            observeLocation(current, player)
            current.menu.finish(player, kind, visit, fromGuide = fromGuide)
        }
    }

    private fun accept(player: Player, kind: OptionalQuestKind) {
        val current = runtime ?: return
        val playerId = player.uniqueId
        val key = Key(playerId, kind)
        if (!valid(current, player) || !offered(current, key)) return
        if (current.npcs[kind]?.nearby(player) != true) {
            current.menu.open(player, kind)
            return
        }
        val previous = current.players[key]

        val expectedGeneration = generation(current, playerId)
        val startedAtDestination = atDestination(current, player, kind)
        val casinoEntryRequested = kind == OptionalQuestKind.CASINO && current.guidance.casinoRoute(player) == CasinoRoute.ENTER
        val visit = current.menu.beginPending(player, kind)
        val pending = enqueue(current, key) { current.store.accept(playerId, kind, previous?.runId) }
        pending.whenCompleteSync(current.tasks) accepted@{ acceptance, failure ->
            if (!valid(current, player, expectedGeneration)) return@accepted
            if (failure != null || acceptance == null) {
                // A failed receipt can follow a committed CAS. Re-read once without retrying enrollment or travel.
                withholdOffer(current, key)
                request(current, player, kind, { current.store.load(playerId, kind) }, visit) {
                    val notice = if (offered(current, key)) notice(current, "save-failed") else null
                    current.menu.finish(player, kind, visit, notice, fromGuide = true)
                }
                return@accepted
            }

            val progress = acceptance.progress
            if (progress == null && previous != null) current.players.remove(key, previous)
            publish(current, player, key, progress)
            observeLocation(current, player)
            if (kind == OptionalQuestKind.CASINO) reconcileTrials(current, player)
            if (!current.menu.isCurrent(player, kind, visit) || !ArcMenus.ownsCurrentDialog(player) || player.isDead) return@accepted
            if (!acceptance.accepted || progress == null) {
                current.menu.finish(player, kind, visit)
                return@accepted
            }

            val alreadyArrived = startedAtDestination || atDestination(current, player, kind)
            val tracking = try {
                StoryQuestJournal.track(playerId, kind.id)
            } catch (problem: Exception) {
                CompletableFuture.failedFuture<Void>(problem)
            }
            tracking.whenCompleteSync(current.tasks) tracked@{ _, trackingFailure ->
                if (trackingFailure != null && trackingFailure !is CancellationException)
                    error("Could not save optional quest tracking for {} ({})", playerId, kind.id, trackingFailure)
                if (!valid(current, player, expectedGeneration) || !current.menu.isCurrent(player, kind, visit) ||
                    !ArcMenus.ownsCurrentDialog(player) || player.isDead) return@tracked
                if (trackingFailure != null) {
                    current.menu.finish(player, kind, visit, notice(current, "tracking-failed"))
                    return@tracked
                }

                // A later quest operation may have observed progress whose Paper callback is still queued.
                val latest = current.players[key]
                if (latest == null || latest.runId != progress.runId || latest.steps.isNotEmpty() || latest.expired(System.currentTimeMillis()) ||
                    current.tails[key] !== pending || !StoryQuestJournal.isTracked(player, kind.id) ||
                    alreadyArrived || atDestination(current, player, kind) ||
                    kind == OptionalQuestKind.CASINO &&
                    (!casinoEntryRequested || current.guidance.casinoRoute(player) != CasinoRoute.ENTER)) {
                    current.menu.finish(player, kind, visit)
                    return@tracked
                }
                current.menu.forget(playerId)
                action(player, kind, when (kind) {
                    OptionalQuestKind.ADVENTURE -> OptionalQuestAction.GUILD
                    OptionalQuestKind.CASINO -> OptionalQuestAction.CASINO
                    OptionalQuestKind.FARM -> OptionalQuestAction.FARM
                })
            }
        }
    }

    private fun atDestination(current: Runtime, player: Player, kind: OptionalQuestKind): Boolean {
        val location = player.location
        return current.config.areas.any { (step, area) ->
            step.kind == kind && (area.contains(location) ||
                kind == OptionalQuestKind.CASINO && area.world.equals(location.world?.name, ignoreCase = true))
        }
    }

    private fun action(player: Player, kind: OptionalQuestKind, action: OptionalQuestAction) {
        val current = runtime ?: return
        if (!valid(current, player) || player.isDead) return
        val expectedGeneration = generation(current, player.uniqueId)
        val progress = current.players[Key(player.uniqueId, kind)]?.takeUnless { it.expired(System.currentTimeMillis()) }
        when (action) {
            OptionalQuestAction.GUILD -> if (kind == OptionalQuestKind.ADVENTURE) command(player, "ag")
            OptionalQuestAction.PRIMIS -> if (kind == OptionalQuestKind.ADVENTURE && progress != null && OptionalQuestStep.GUILD_VISITED in progress.steps)
                command(player, "em dungeontp primis_adventure.yml")
            OptionalQuestAction.CASINO -> if (kind == OptionalQuestKind.CASINO && current.guidance.casinoRoute(player) == CasinoRoute.ENTER) {
                dismissCasinoEntrance(player.uniqueId)
                command(player, "rccasino")
            }
            OptionalQuestAction.CASINO_LOCATE -> if (kind == OptionalQuestKind.CASINO && current.guidance.casinoRoute(player) == CasinoRoute.LOCATE)
                locateCasinoEntrance(current, player)
            OptionalQuestAction.CASINO_RETURN_TO_SPAWN ->
                if (kind == OptionalQuestKind.CASINO && current.guidance.casinoRoute(player) == CasinoRoute.RETURN_TO_SPAWN)
                    command(player, "spawn")
            OptionalQuestAction.FARM -> if (kind == OptionalQuestKind.FARM) command(player, "arcfarms travel farm")
            else -> if (kind == OptionalQuestKind.CASINO && progress != null && !progress.completed) {
                val game = when (action) {
                    OptionalQuestAction.TRIAL_SLOTS -> CasinoIntroService.Game.SLOTS
                    OptionalQuestAction.TRIAL_BLACKJACK -> CasinoIntroService.Game.BLACKJACK
                    OptionalQuestAction.TRIAL_PLINKO -> CasinoIntroService.Game.PLINKO
                    else -> return
                }
                val provider = Bukkit.getServicesManager().load(CasinoIntroService::class.java)
                if (provider == null) { current.menu.open(player, kind, notice(current, "trial-unavailable")); return }
                val visit = current.menu.beginPending(player, kind)
                val pending = provider.arm(player.uniqueId, game).toCompletableFuture()
                current.pending += pending
                pending.whenCompleteSync(current.tasks) { state, failure ->
                    current.pending.remove(pending)
                    if (!valid(current, player, expectedGeneration) || current.players[Key(player.uniqueId, kind)]?.runId != progress.runId) return@whenCompleteSync
                    if (failure == null && state != null) current.trials.getOrPut(player.uniqueId, ::mutableMapOf)[game] = state
                    if (failure == null && state == CasinoIntroService.State.COMPLETE)
                        recordCasinoTrial(player.uniqueId, game, "readback:${game.name.lowercase()}")
                    current.menu.finish(player, kind, visit, if (failure == null && state != null) null else notice(current, "trial-failed"))
                }
            }
        }
    }

    private fun command(player: Player, command: String) { ArcMenus.closeDialog(player); player.performCommand(command) }

    private fun observeLocation(current: Runtime, player: Player, now: Long = System.currentTimeMillis(), previousTick: Long = now) {
        if (!valid(current, player)) return
        val expectedGeneration = generation(current, player.uniqueId)
        val location = player.location
        OptionalQuestKind.entries.forEach { kind ->
            val key = Key(player.uniqueId, kind)
            val before = current.players[key] ?: return@forEach
            if (before.expired(now)) {
                if (requireNotNull(before.expiresAtMillis) > previousTick) {
                    current.npcs[kind]?.refresh(player)
                    current.menu.refreshExpired(player, kind)
                }
                return@forEach
            }
            if (before.completed || key in current.locationPending) return@forEach
            val steps = current.config.areas.filter { (step, area) -> step.kind == kind && step !in before.steps &&
                area.contains(location) }.keys
            if (steps.isEmpty()) return@forEach
            current.locationPending += key
            val pending = enqueue(current, key) {
                steps.fold(CompletableFuture.completedFuture<OptionalQuestProgress?>(before)) { future, step ->
                    future.thenCompose { current.store.observe(key.player, kind, step, before.runId) }
                }
            }
            pending.whenCompleteSync(current.tasks) { updated, failure ->
                if (generation(current, player.uniqueId) != expectedGeneration) return@whenCompleteSync
                current.locationPending.remove(key)
                if (failure == null && valid(current, player, expectedGeneration) && updated != null) publish(current, player, key, updated)
            }
        }
    }

    private fun reconcileTrials(current: Runtime, player: Player) {
        if (!valid(current, player)) return
        val key = Key(player.uniqueId, OptionalQuestKind.CASINO)
        val runId = current.players[key]?.takeUnless { it.completed || it.expired(System.currentTimeMillis()) }?.runId ?: return
        val expectedGeneration = generation(current, player.uniqueId)
        val provider = Bukkit.getServicesManager().load(CasinoIntroService::class.java) ?: return
        CasinoIntroService.Game.entries.forEach { game ->
            provider.state(player.uniqueId, game).whenCompleteSync(current.tasks) { state, failure ->
                if (failure != null || state == null || !valid(current, player, expectedGeneration) || current.players[key]?.runId != runId) return@whenCompleteSync
                current.trials.getOrPut(player.uniqueId, ::mutableMapOf)[game] = state
                if (state == CasinoIntroService.State.COMPLETE) recordCasinoTrial(player.uniqueId, game, "readback:${game.name.lowercase()}")
            }
        }
    }

    override fun recordCasinoTrial(playerId: UUID, game: CasinoIntroService.Game, receiptId: String): CompletionStage<Void> {
        require(receiptId.length in 1..160 && receiptId.none(Char::isISOControl))
        return record(playerId, game.questStep())
    }

    override fun recordFarmShift(playerId: UUID, eventId: String): CompletionStage<Void> {
        require(eventId.matches(Regex("[a-zA-Z0-9_.:-]{1,160}")))
        return record(playerId, OptionalQuestStep.FARM_SHIFT_COMPLETE)
    }

    override fun recordPrimisIntro(playerId: UUID, questId: String): CompletionStage<Void> {
        require(questId == "primis_main_quest_1.yml")
        return record(playerId, OptionalQuestStep.PRIMIS_INTRO_COMPLETE)
    }

    private fun record(playerId: UUID, step: OptionalQuestStep): CompletionStage<Void> {
        check(Bukkit.isPrimaryThread()) { "Optional quest observations must be captured on Paper" }
        val current = runtime ?: return CompletableFuture.completedFuture(null)
        if (playerId in current.resetting) return CompletableFuture.completedFuture(null)
        val key = Key(playerId, step.kind)
        val expectedGeneration = generation(current, playerId)
        val observedPlayer = Bukkit.getPlayer(playerId)
        val runId = current.players[key]?.runId
        val pending = enqueue(current, key) { current.store.observe(playerId, step.kind, step, runId) }
        pending.whenCompleteSync(current.tasks) { updated, failure ->
            val player = Bukkit.getPlayer(playerId)
            if (failure == null && player != null && player === observedPlayer && valid(current, player, expectedGeneration) && updated != null)
                publish(current, player, key, updated)
        }
        return pending.thenApply { null }
    }

    private fun request(current: Runtime, player: Player, kind: OptionalQuestKind,
        operation: () -> CompletableFuture<OptionalQuestProgress?>, visit: Long? = null, complete: (OptionalQuestProgress?) -> Unit) {
        if (!valid(current, player)) return
        val key = Key(player.uniqueId, kind)
        val expectedGeneration = generation(current, player.uniqueId)
        val read = enqueue(current, key, operation)
        read.whenCompleteSync(current.tasks) { updated, failure ->
            if (!valid(current, player, expectedGeneration)) return@whenCompleteSync
            if (failure != null) {
                if (current.tails[key] === read) withholdOffer(current, key)
                if (visit != null) current.menu.finish(player, kind, visit, notice(current, "save-failed"))
                return@whenCompleteSync
            }
            publish(current, player, key, updated)
            complete(updated)
        }
    }

    private fun publish(current: Runtime, player: Player, key: Key, updated: OptionalQuestProgress?) {
        current.loaded += key
        // Progress is append-only: an earlier read callback may never hide a later accepted step.
        if (updated != null) {
            val before = current.players[key]
            val now = System.currentTimeMillis()
            if (before?.runId == updated.runId) {
                current.players[key] = OptionalQuestProgress.create(updated.kind, updated.runId, before.steps + updated.steps,
                    updated.acceptedAtMillis ?: before.acceptedAtMillis)
            } else if (before == null || !updated.expired(now) || before.expired(now)) {
                current.players[key] = updated
            }
        }
        current.npcs[key.kind]?.refresh(player)
        refreshHud(current, player)
    }

    private fun <T> enqueue(current: Runtime, key: Key, operation: () -> CompletableFuture<T>): CompletableFuture<T> {
        val pending = (current.tails[key] ?: CompletableFuture.completedFuture(null)).handle { _, _ -> Unit }.thenCompose { operation() }
        current.tails[key] = pending
        current.pending += pending
        pending.whenComplete { _, failure ->
            current.pending.remove(pending)
            if (failure != null) error("Optional quest operation failed for {} ({})", key.player, key.kind.id, failure)
        }
        return pending
    }

    private fun generation(current: Runtime, playerId: UUID): Long = current.resetGenerations[playerId] ?: 0
    private fun valid(current: Runtime, player: Player, expectedGeneration: Long = generation(current, player.uniqueId)) =
        runtime === current && player.uniqueId !in current.resetting && generation(current, player.uniqueId) == expectedGeneration &&
            player.isOnline && Bukkit.getPlayer(player.uniqueId) === player
    private fun notice(current: Runtime, key: String) = PlainTextComponentSerializer.plainText().serialize(current.config.text(key))
}

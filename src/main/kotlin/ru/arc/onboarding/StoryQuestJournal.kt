package ru.arc.onboarding

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.ServicePriority
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.util.Logging.error
import ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService.Stage
import ru.ruscrafting.onboarding.api.StoryQuestService
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap

/** One durable story selection shared by NPC acceptance, journal, sidebar and world guidance. */
internal object StoryQuestJournal : StoryQuestService {
    private class Runtime(val store: StoryQuestTrackingStore) {
        val tasks = LifecycleTaskScope()
        val tracking = mutableMapOf<UUID, StoryTracking>()
        val tails = mutableMapOf<UUID, CompletableFuture<*>>()
        val pending = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()
        val receipts = ConcurrentHashMap<CompletableFuture<Void>, CompletableFuture<Void>>()
    }
    @Volatile private var runtime: Runtime? = null
    private var drained = CompletableFuture.completedFuture(Unit)
    private val plain = PlainTextComponentSerializer.plainText()

    fun init() {
        drained.handle { _, _ -> Unit }.join() // Maintenance boundary: old accepted writes finish before a new generation.
        val redis = ARC.redisManager ?: return
        val current = Runtime(StoryQuestTrackingStore(redis))
        runtime = current
        Bukkit.getServicesManager().register(StoryQuestService::class.java, this, ARC.instance, ServicePriority.Normal)
        Bukkit.getOnlinePlayers().forEach(::resume)
        current.tasks.runTimer(20L, 20L) {
            Bukkit.getOnlinePlayers().forEach { player -> updateGuidance(current, player, System.currentTimeMillis()) }
        }
    }

    fun resume(player: Player) {
        val current = runtime ?: return
        val id = player.uniqueId
        val pending = (current.tails[id] ?: CompletableFuture.completedFuture(null)).handle { _, _ -> Unit }
            .thenCompose { current.store.load(id) }
        current.tails[id] = pending
        current.pending += pending
        pending.whenCompleteSync(current.tasks) { selected, failure ->
            current.pending.remove(pending)
            if (runtime !== current || Bukkit.getPlayer(id) !== player || current.tails[id] !== pending) return@whenCompleteSync
            if (failure != null) { error("Story quest selection load failed for {}", id, failure); return@whenCompleteSync }
            current.tracking[id] = requireNotNull(selected)
            refresh(player)
        }
    }

    override fun ready(playerId: UUID): Boolean = runtime?.tracking?.containsKey(playerId) == true &&
        OptionalOnboardingService.journalReady(playerId) && OnboardingService.journalReady(playerId)

    override fun quests(playerId: UUID): List<StoryQuestService.Quest> {
        check(Bukkit.isPrimaryThread())
        val player = Bukkit.getPlayer(playerId) ?: return emptyList()
        if (!ready(playerId)) return emptyList()
        return buildList {
            OnboardingService.questView(player)?.let { home ->
                val lines = OnboardingService.guideView(player)?.let(::onboardingGuideLines).orEmpty()
                add(StoryQuestService.Quest("first_home", "Первый дом", "Найдите место, сохраните дом, защитите участок и постройте базу.",
                    lines.getOrNull(1)?.let(plain::serialize)?.removePrefix("★ ") ?: if (home.completed) "Дом готов" else "Перейдите в Выживание",
                    if (home.completed) 4 else when (home.goal) {
                        OnboardingQuestGoal.HOME -> 1
                        OnboardingQuestGoal.CLAIM -> 2
                        OnboardingQuestGoal.BUILD -> 3
                        else -> 0
                    }, 4, status(home.accepted, home.completed), home.accepted && !home.completed && isTracked(player, "first_home")))
            }
            OptionalQuestKind.entries.forEach { kind ->
                val view = OptionalOnboardingService.view(player, kind)?.takeIf { it.accepted } ?: return@forEach
                val instruction = optionalQuestInstruction(view)
                fun text(key: String) = plain.serialize(OptionalOnboardingService.text(key))
                add(StoryQuestService.Quest(kind.id, text("title-${kind.id}"), text("offer-${kind.id}"),
                    instruction?.let { text("goal-$it") } ?: if (view.completed) "Цепочка завершена" else "Поговорите с наставником",
                    view.steps.size, kind.steps.size, status(view.accepted, view.completed),
                    view.accepted && !view.completed && isTracked(player, kind.id)))
            }
        }.toList()
    }

    override fun open(playerId: UUID, questId: String): Boolean {
        check(Bukkit.isPrimaryThread())
        val player = Bukkit.getPlayer(playerId) ?: return false
        if (!ready(playerId) || quests(playerId).none { it.id() == questId }) return false
        if (questId == "first_home") OnboardingService.open(player, beginFlow = false)
        else OptionalOnboardingService.open(player, OptionalQuestKind.fromId(questId), beginFlow = false)
        return true
    }

    override fun track(playerId: UUID, questId: String?): CompletionStage<Void> {
        check(Bukkit.isPrimaryThread())
        val current = runtime ?: return CompletableFuture.failedFuture(IllegalStateException("Story journal unavailable"))
        val player = Bukkit.getPlayer(playerId) ?: return CompletableFuture.failedFuture(IllegalStateException("Player offline"))
        val active = questId == null || questId == "first_home" && OnboardingService.guideView(player) != null ||
            OptionalQuestKind.entries.firstOrNull { it.id == questId }?.let { OptionalOnboardingService.view(player, it) }
                ?.let { it.accepted && !it.completed } == true
        if (!active) return CompletableFuture.failedFuture(IllegalArgumentException("Only an active story can be tracked"))
        val guidance = questId?.let { StoryGuidance.start(it, progress(player, it), System.currentTimeMillis()) }
        val selection = StoryTracking(questId.orEmpty(), guidance)
        val result = CompletableFuture<Void>()
        val pending = (current.tails[playerId] ?: CompletableFuture.completedFuture(null)).handle { _, _ -> Unit }
            .thenCompose { current.store.save(playerId, selection) }
        current.tails[playerId] = result
        current.pending += pending
        current.receipts[result] = pending
        result.whenComplete { _, _ -> current.receipts.remove(result) }
        pending.whenComplete { _, failure ->
            current.pending.remove(pending)
            if (failure != null) result.completeExceptionally(failure)
            else if (runtime !== current) result.complete(null)
        }
        pending.whenCompleteSync(current.tasks) { _, failure ->
            if (failure != null) {
                error("Story quest selection save failed for {} ({})", playerId, questId, failure)
                result.completeExceptionally(failure)
            } else {
                if (runtime === current && Bukkit.getPlayer(playerId) === player) {
                    current.tracking[playerId] = selection
                    refresh(player)
                }
                result.complete(null)
            }
        }
        return result
    }

    fun isTracked(player: Player, questId: String): Boolean = selected(player) == questId

    private fun selected(player: Player): String? {
        val current = runtime ?: return null
        val tracking = current.tracking[player.uniqueId] ?: return null
        val saved = tracking.effective(System.currentTimeMillis())?.takeIf(String::isNotEmpty) ?: return null
        return if (saved == "first_home") saved.takeIf { OnboardingService.guideView(player) != null }
        else saved.takeIf {
            OptionalOnboardingService.view(player, OptionalQuestKind.fromId(saved))?.let { it.accepted && !it.completed } == true
        }
    }

    /** Count confirmed milestones only. A temporarily missing Primis provider cannot move progress backwards. */
    private fun progress(player: Player, questId: String): Int {
        if (questId == "first_home") return OnboardingService.questView(player)?.milestones?.size ?: 0
        val view = OptionalOnboardingService.view(player, OptionalQuestKind.fromId(questId)) ?: return 0
        val primis = when (view.primisStage) {
            Stage.UNAVAILABLE, Stage.NOT_ACCEPTED -> 0
            Stage.ACTIVE_OBJECTIVE -> 1
            Stage.READY_TO_TURN_IN -> 2
            Stage.COMPLETED -> 3
        }
        return view.steps.size * 10 + primis
    }

    private fun updateGuidance(current: Runtime, player: Player, now: Long) {
        val id = player.uniqueId
        val saved = current.tracking[id] ?: return
        if (saved.selection == "" || current.tails[id]?.isDone == false) return
        val previous = saved.guidance
        if (previous != null && !previous.active(now)) {
            // The stored deadline also hides guidance after a reconnect, without racing a newer manual action.
            current.tracking[id] = StoryTracking("", null)
            refresh(player)
            return
        }
        if (!ready(id)) return
        val quest = selected(player) ?: return
        val progress = progress(player, quest)
        val next = if (previous == null || previous.questId != quest) StoryGuidance.start(quest, progress, now)
            else previous.advance(progress, now)
        if (previous == next) return
        val pending = current.store.advance(id, previous, next)
        current.tails[id] = pending
        current.pending += pending
        pending.whenComplete { _, _ -> current.pending.remove(pending) }
        current.tracking[id] = saved.copy(guidance = next)
        pending.whenCompleteSync(current.tasks) { written, failure ->
            if (runtime !== current || current.tails[id] !== pending || Bukkit.getPlayer(id) !== player) return@whenCompleteSync
            if (failure != null) {
                error("Could not save story guidance deadline for {}", id, failure)
            } else if (written != true) {
                // A different server won the compare-and-set. Re-read its choice instead of overriding it.
                resume(player)
            }
        }
    }

    fun refresh(player: Player) {
        OnboardingService.refreshTracking(player)
        OptionalOnboardingService.refreshTracking(player)
    }

    fun leave(playerId: UUID) {
        val current = runtime ?: return
        current.tracking.remove(playerId)
        val tail = current.tails[playerId] ?: return
        tail.whenComplete { _, _ -> current.tasks.runSync {
            if (Bukkit.getPlayer(playerId) == null) current.tails.remove(playerId, tail)
        } }
    }
    fun shutdown() {
        val previous = runtime ?: return
        runtime = null
        Bukkit.getServicesManager().unregister(StoryQuestService::class.java, this)
        // Durable writes drain without depending on Paper callbacks after task retirement.
        previous.receipts.forEach { (receipt, operation) ->
            operation.whenComplete { _, failure ->
                if (failure == null) receipt.complete(null) else receipt.completeExceptionally(failure)
            }
        }
        drained = CompletableFuture.allOf(*previous.pending.toTypedArray()).handle { _, failure ->
            if (failure != null) error("Story quest selection drain failed", failure)
            previous.tasks.close()
            Unit
        }
    }
    fun closeCompletion(): CompletableFuture<Unit> = drained.copy()
    private fun status(accepted: Boolean, complete: Boolean) = when {
        complete -> StoryQuestService.Status.COMPLETED
        accepted -> StoryQuestService.Status.ACTIVE
        else -> StoryQuestService.Status.AVAILABLE
    }
}

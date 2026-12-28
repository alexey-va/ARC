package ru.arc.onboarding

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.ruscrafting.onboarding.api.OnboardingBuildStatusService.State
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

internal data class OnboardingQuestView(
    val runId: String,
    val accepted: Boolean,
    val milestones: Set<OnboardingMilestone>,
    val notice: String? = null,
    val buildState: State? = null,
    val inSurvival: Boolean = false,
    val hasBuildBook: Boolean = false,
) {
    val completed: Boolean get() = OnboardingMilestone.AUTOBUILD_COMPLETE in milestones

    val construction: ConstructionHint?
        get() = if (goal != OnboardingQuestGoal.BUILD || OnboardingMilestone.AUTOBUILD_STARTED !in milestones) null
        else when (buildState) {
            State.ACTIVE -> ConstructionHint("goal-building", "Дом строится", "прогресс в /builder projects")
            State.WAITING_MATERIALS -> ConstructionHint("goal-building-materials", "Добавьте материалы", "в сундук у стройки")
            State.WAITING_OUTPUT_SPACE -> ConstructionHint("goal-building-space", "Освободите место", "для снятых блоков")
            State.PAUSED -> ConstructionHint("goal-building-paused", "Возобновите стройку", "через /builder projects")
            State.RECOVERY_REQUIRED -> ConstructionHint("goal-building-recovery", "Нужна проверка", "позовите администратора")
            State.CANCELLED -> ConstructionHint("goal-building-cancelled", "Начните заново", "откройте новую книгу")
            State.COMPLETED -> ConstructionHint("goal-building-confirming", "Дом построен", "подтверждаем результат")
            null -> ConstructionHint("goal-building-unavailable", "Проверьте стройку", "в мире своего дома")
        }

    val goal: OnboardingQuestGoal?
        get() = when {
            !accepted || completed -> null
            OnboardingMilestone.FIRST_RTP !in milestones -> OnboardingQuestGoal.TRAVEL
            OnboardingMilestone.HOME_CREATED !in milestones -> OnboardingQuestGoal.HOME
            OnboardingMilestone.LAND_CLAIMED in milestones && OnboardingMilestone.FOOTHOLD_COMPLETE !in milestones -> OnboardingQuestGoal.HOME
            OnboardingMilestone.FOOTHOLD_COMPLETE !in milestones -> OnboardingQuestGoal.CLAIM
            else -> OnboardingQuestGoal.BUILD
        }
}

internal data class ConstructionHint(val key: String, val heading: String, val instruction: String)

internal enum class OnboardingQuestGoal { TRAVEL, HOME, CLAIM, BUILD }

/** Presentation only: cached progress and every domain action remain owned by OnboardingService. */
internal class OnboardingQuestDialog(
    private val view: (Player) -> OnboardingQuestView?,
    private val accept: (Player, String) -> Unit,
    private val openGoal: (Player, OnboardingQuestGoal) -> Unit,
    private val openProjects: (Player) -> Unit,
    private val openWorlds: (Player) -> Unit,
    private val text: (String) -> Component = { MiniMessage.miniMessage().deserialize(DEFAULT_TEXT.getValue(it)) },
    private val showDialog: (Player, PaperDialogScreen, () -> Unit, () -> Unit) -> Unit = { player, screen, reopen, dismiss ->
        ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = dismiss)
    },
    private val isTracked: (Player, String) -> Boolean = StoryQuestJournal::isTracked,
    private val track: (UUID, String?) -> CompletionStage<Void> = StoryQuestJournal::track,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
) : AutoCloseable {
    private val pending = mutableMapOf<UUID, Long>()
    private var sequence = 0L

    /** The command/NPC entry starts the flow; native child navigation keeps the shared history. */
    fun open(player: Player, notice: String? = null) {
        forget(player.uniqueId)
        showDialog(player, screen(view(player), notice, isTracked(player, "first_home")), { open(player) }, {})
    }

    /** Loading replaces this same visit synchronously; its footer can still dismiss the work. */
    fun beginPending(player: Player): Long {
        val token = ++sequence
        pending[player.uniqueId] = token
        showDialog(player, pendingScreen(), { open(player) }, {
            if (isCurrent(player, token)) forget(player.uniqueId)
        })
        return token
    }

    fun isCurrent(player: Player, token: Long): Boolean = pending[player.uniqueId] == token

    /** The durable operation can finish after dismissal, but it must not reopen the player's screen. */
    fun finish(player: Player, token: Long, notice: String? = null) {
        if (isCurrent(player, token)) open(player, notice)
    }

    fun forget(playerId: UUID) { pending.remove(playerId) }
    override fun close() { pending.clear(); tasks.close() }

    internal fun pendingScreen(): PaperDialogScreen = screen(null).copy(body = listOf(card(copy("pending"))))

    internal fun screen(snapshot: OnboardingQuestView?, notice: String? = null, tracked: Boolean = false): PaperDialogScreen = PaperDialogScreen(
        id = "onboarding.quest",
        title = copy("title"),
        body = listOfNotNull(
            notice?.takeIf(String::isNotBlank)?.let(::literal),
            if (snapshot != null) body(snapshot) else if (notice.isNullOrBlank()) card(copy("unavailable")) else null,
            snapshot?.notice?.takeIf(String::isNotBlank)?.let(::literal),
        ),
        buttons = if (snapshot == null) emptyList() else buttons(snapshot, tracked),
    )

    private fun body(snapshot: OnboardingQuestView) = card(when {
        snapshot.completed -> copy("complete")
        !snapshot.accepted -> copy("offer").appendNewline().appendNewline().append(copy("time-limit"))
        snapshot.arriving -> copy("pending")
        snapshot.needsReturn -> copy(instruction(snapshot)).appendNewline().appendNewline().append(copy("goal-return"))
        else -> copy(instruction(snapshot))
    })

    private val OnboardingQuestView.arriving: Boolean get() = inSurvival && goal == OnboardingQuestGoal.TRAVEL
    private val OnboardingQuestView.needsReturn: Boolean
        get() = !inSurvival && accepted && !completed && goal != OnboardingQuestGoal.TRAVEL
    private val OnboardingQuestView.hasHome: Boolean get() = OnboardingMilestone.HOME_CREATED in milestones

    private fun buttons(snapshot: OnboardingQuestView, tracked: Boolean): List<PaperDialogButton> = buildList {
        if (snapshot.completed) return@buildList
        if (!snapshot.accepted) {
            add(button("accept", if (snapshot.inSurvival) "accept-here" else "accept", snapshot, QuestButton.START) { player, current ->
                if (!current.accepted) accept(player, snapshot.runId) else open(player)
            }.copy(tooltip = copy("accept-tip")))
            if (!snapshot.inSurvival) add(button("worlds", "without-quest", snapshot, QuestButton.GO) { player, current ->
                if (!current.accepted) openWorlds(player) else open(player)
            })
            return@buildList
        }
        if (snapshot.needsReturn) {
            add(button("worlds", if (snapshot.hasHome) "action-homes" else "action-worlds", snapshot, QuestButton.GO) { player, current ->
                if (current.needsReturn && current.hasHome == snapshot.hasHome) openWorlds(player) else open(player)
            })
        } else if (snapshot.projectsAvailable) {
            add(button("projects", "action-projects", snapshot, QuestButton.GO, closes = true) { player, current ->
                if (current.projectsAvailable) openProjects(player) else open(player)
            })
        } else actionGoal(snapshot)?.let { goal ->
            val label = if (goal == OnboardingQuestGoal.HOME && snapshot.hasHome) "action-match" else "action-${goal.name.lowercase()}"
            add(button("goal", label, snapshot,
                style = if (goal == OnboardingQuestGoal.HOME && !snapshot.hasHome) QuestButton.SAVE else QuestButton.GO,
                closes = goal == OnboardingQuestGoal.BUILD,
            ) { player, current ->
                if (actionGoal(current) == goal && current.hasHome == snapshot.hasHome) openGoal(player, goal) else open(player)
            })
        }
        add(button("track", if (tracked) "tracked" else "track", snapshot, QuestButton.SETTINGS) { player, current ->
            if (current.accepted && !current.completed && isTracked(player, "first_home") == tracked) {
                toggleTracking(player, tracked)
            } else open(player)
        }.copy(tooltip = copy(if (tracked) "untrack-tip" else "track-tip")))
    }

    private fun toggleTracking(player: Player, tracked: Boolean) {
        val target = if (tracked) null else "first_home"
        val visit = beginPending(player)
        runCatching { track(player.uniqueId, target).toCompletableFuture() }
            .getOrElse { CompletableFuture.failedFuture(it) }.whenCompleteSync(tasks) { _, failure ->
                if (failure != null) ru.arc.util.Logging.error("Could not save first-home tracking for {}", player.uniqueId, failure)
                finish(player, visit, if (failure == null) null else
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(copy("tracking-failed")))
            }
    }

    private val OnboardingQuestView.projectsAvailable: Boolean
        get() = construction != null && buildState != null && buildState != State.CANCELLED && buildState != State.COMPLETED

    private fun actionGoal(snapshot: OnboardingQuestView): OnboardingQuestGoal? {
        if (snapshot.arriving || snapshot.needsReturn) return null
        if (snapshot.goal != OnboardingQuestGoal.BUILD) return snapshot.goal
        if (snapshot.hasBuildBook) return null
        if (snapshot.buildState == State.CANCELLED) return OnboardingQuestGoal.BUILD
        if (snapshot.construction != null || OnboardingMilestone.BUILD_BOOK_OPENED in snapshot.milestones) return null
        return OnboardingQuestGoal.BUILD
    }

    private fun button(
        id: String,
        label: String,
        snapshot: OnboardingQuestView,
        style: QuestButton,
        closes: Boolean = false,
        action: (Player, OnboardingQuestView) -> Unit,
    ) = PaperDialogButton(
        id = PaperDialogActionId.of(id),
        label = style.label(copy(label), WIDTH),
        width = WIDTH,
        closeDialogBeforeAction = closes,
        onClick = { context ->
            val current = view(context.player)
            if (current == null || current.runId != snapshot.runId || current.inSurvival != snapshot.inSurvival) open(context.player)
            else action(context.player, current)
        },
    )

    private fun instruction(snapshot: OnboardingQuestView): String = when (snapshot.goal) {
        OnboardingQuestGoal.TRAVEL -> "goal-travel"
        OnboardingQuestGoal.HOME -> if (OnboardingMilestone.HOME_CREATED in snapshot.milestones) "goal-match" else "goal-home"
        OnboardingQuestGoal.CLAIM -> "goal-claim"
        OnboardingQuestGoal.BUILD -> snapshot.construction?.key ?:
            if (OnboardingMilestone.BUILD_BOOK_OPENED in snapshot.milestones) "goal-build-start" else "goal-build-book"
        null -> "complete"
    }

    private fun copy(key: String) = text(key).colorIfAbsent(BODY).decoration(TextDecoration.ITALIC, false)
    private fun card(content: Component) = questCard(content, DialogTables.PanelSkin.PLUM)
    private fun literal(value: String) = card(Component.text(value, BODY).decoration(TextDecoration.ITALIC, false))

    companion object {
        private const val WIDTH = 270
        private val BODY = TextColor.color(0xE8DFD2)

        internal val DEFAULT_TEXT = linkedMapOf(
            "title" to "<#c4abff>Первый дом",
            "offer" to "<#c4abff>Постройте дом в Выживании<newline><#e8dfd2>Сохраните точку для возврата.<newline>Защитите участок и стройте по книге.",
            "time-limit" to "<#f4d87a>До 3 часов <#e8dfd2>игрового времени",
            "complete" to "<#9bd48d>Дом готов, участок защищён.<newline><#e8dfd2>Вернуться к дому можно через «Мои дома».",
            "unavailable" to "<#e8dfd2>Задание сейчас недоступно.",
            "pending" to "<#e8dfd2>Проверяем прогресс…",
            "track" to "<white>Показывать подсказки",
            "tracked" to "<white>Скрыть подсказки",
            "track-tip" to "<#e8dfd2>Показать текущую цель на экране.<newline>Через 3 минуты без прогресса она скроется.",
            "untrack-tip" to "<#e8dfd2>Задание останется в журнале.<newline>Подсказки можно включить вручную.",
            "tracking-failed" to "Не удалось сохранить отслеживание. Попробуйте ещё раз.",
            "goal-travel" to "<#c4abff>1 / 4 · Найдите место для дома<newline><#e8dfd2>Выберите свободный участок в Выживании.",
            "goal-return" to "<#f4d87a>Для этого вернитесь в Выживание.",
            "goal-home" to "<#c4abff>2 / 4 · Сохраните точку дома<newline><#e8dfd2>Встаньте там, где будет дом.<newline>Дайте точке имя, чтобы сюда вернуться.",
            "goal-match" to "<#c4abff>2 / 4 · Точка вне участка<newline><#e8dfd2>Встаньте на своём участке. В карточке дома выберите «Перенести сюда».",
            "goal-claim" to "<#c4abff>3 / 4 · Защитите участок<newline><#e8dfd2>Поставьте блок привата на землю там, где сохранили точку дома.",
            "goal-build-book" to "<#c4abff>4 / 4 · Постройте дом<newline><#e8dfd2>Возьмите строительную книгу из набора.<newline>Нажмите ПКМ по земле на своём участке.<newline><newline><#f4d87a>На запуск — до 15 минут игры <#e8dfd2>с момента,<newline>когда точка дома оказалась в привате.",
            "goal-build-start" to "<#c4abff>4 / 4 · Начните стройку<newline><#e8dfd2>Закройте это окно. Проверьте контур дома.<newline>На панели в мире нажмите «Начать стройку».<newline><newline><#f4d87a>На запуск — до 15 минут игры <#e8dfd2>с момента,<newline>когда точка дома оказалась в привате.",
            "goal-building" to "<#c4abff>4 / 4 · Дом строится<newline><#e8dfd2>Ход работ виден в разделе «Моя стройка».",
            "goal-building-materials" to "<#c4abff>4 / 4 · Нужны материалы<newline><#e8dfd2>Положите материалы из списка в инвентарь или сундук рядом со стройкой.",
            "goal-building-space" to "<#c4abff>4 / 4 · Некуда сложить блоки<newline><#e8dfd2>Освободите место в инвентаре или сундуке рядом со стройкой.",
            "goal-building-paused" to "<#c4abff>4 / 4 · Стройка на паузе<newline><#e8dfd2>Нажмите ПКМ по проекту.<newline>Выберите «Продолжить строительство».",
            "goal-building-recovery" to "<#c4abff>4 / 4 · Нужна проверка<newline><#e8dfd2>Попросите администратора проверить стройку.",
            "goal-building-cancelled" to "<#c4abff>4 / 4 · Стройка отменена<newline><#e8dfd2>Поставленные блоки остались на месте. Для новой стройки откройте новую книгу.",
            "goal-building-confirming" to "<#c4abff>4 / 4 · Дом построен<newline><#e8dfd2>Проверяем завершение стройки.",
            "goal-building-unavailable" to "<#c4abff>4 / 4 · Статус стройки неизвестен<newline><#e8dfd2>Проверьте проект в Выживании через <#c4abff>/builder projects<#e8dfd2>.",
            "action-projects" to "<#c4a7e7>Моя стройка ›",
            "action-worlds" to "<#92bed8>Перейти в Выживание",
            "action-homes" to "<#c4a7e7>Мои дома ›",
            "accept" to "<#9bd48d>Начать выживание",
            "accept-here" to "<#9bd48d>Начать здесь",
            "accept-tip" to "<#e8dfd2>Принять задание «Первый дом».<newline>Подсказки скроются через 3 минуты без прогресса.",
            "without-quest" to "<#92bed8>Перейти без задания",
            "action-travel" to "<#92bed8>Перейти в Выживание",
            "action-home" to "<#9bd48d>Сохранить точку здесь ›",
            "action-match" to "<#c4a7e7>Перенести точку ›",
            "action-claim" to "<#c4a7e7>Управление участком ›",
            "action-build" to "<#9bd48d>Стартовый набор",
        )
    }
}

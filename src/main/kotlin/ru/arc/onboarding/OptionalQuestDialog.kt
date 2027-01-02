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
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.ruscrafting.onboarding.api.CasinoIntroService
import ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/** The service owns acceptance, travel, trial admission and durable completion. */
internal class OptionalQuestDialog(
    private val view: (Player, OptionalQuestKind) -> OptionalQuestView?,
    private val accept: (Player, OptionalQuestKind) -> Unit,
    private val action: (Player, OptionalQuestKind, OptionalQuestAction) -> Unit,
    private val nearGuide: (Player, OptionalQuestKind) -> Boolean,
    private val text: (String) -> Component = { MiniMessage.miniMessage().deserialize(DEFAULT_TEXT.getValue(it)) },
    private val showDialog: (Player, PaperDialogScreen, () -> Unit, () -> Unit) -> Unit = { player, screen, reopen, dismiss ->
        ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = dismiss)
    },
    private val isTracked: (Player, String) -> Boolean = StoryQuestJournal::isTracked,
    private val track: (UUID, String?) -> CompletionStage<Void> = StoryQuestJournal::track,
    private val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    private val hideGuidance: (UUID) -> Unit = {},
) : AutoCloseable {
    private val pending = mutableMapOf<UUID, Pair<OptionalQuestKind, Long>>()
    private val activeScreens = mutableMapOf<UUID, Pair<OptionalQuestKind, Long>>()
    private var sequence = 0L

    fun open(player: Player, kind: OptionalQuestKind, notice: String? = null, fromGuide: Boolean = false) {
        forget(player.uniqueId)
        val snapshot = view(player, kind)
        val visit = kind to ++sequence
        if (snapshot?.accepted == true && !snapshot.completed) activeScreens[player.uniqueId] = visit
        // Expiry, Back and delayed callbacks must never turn a remote progress card into a new offer.
        val offer = snapshot?.accepted == false && fromGuide && nearGuide(player, kind)
        val card = if (snapshot?.accepted == false && !offer) {
            val hint = copy("return-to-guide")
            val body = if (snapshot.expired) copy("expired").appendNewline().append(hint) else hint
            screen(kind, null).copy(body = listOf(panel(kind, body)))
        } else screen(kind, snapshot, notice, isTracked(player, kind.id))
        showDialog(player, card, { open(player, kind, fromGuide = offer) },
            { activeScreens.remove(player.uniqueId, visit) })
    }

    fun refreshExpired(player: Player, kind: OptionalQuestKind) {
        if (activeScreens[player.uniqueId]?.first == kind) open(player, kind)
    }

    fun beginPending(player: Player, kind: OptionalQuestKind): Long {
        activeScreens.remove(player.uniqueId)
        val visit = ++sequence
        pending[player.uniqueId] = kind to visit
        showDialog(player, screen(kind, null).copy(body = listOf(panel(kind, copy("pending")))),
            { open(player, kind) }, { if (isCurrent(player, kind, visit)) forget(player.uniqueId) })
        return visit
    }

    fun isCurrent(player: Player, kind: OptionalQuestKind, visit: Long): Boolean =
        pending[player.uniqueId] == (kind to visit)

    /** A result may persist after Escape, but must not reopen a dismissed or different quest. */
    fun finish(player: Player, kind: OptionalQuestKind, visit: Long, notice: String? = null, fromGuide: Boolean = false) {
        if (isCurrent(player, kind, visit)) open(player, kind, notice, fromGuide)
    }

    fun forget(playerId: UUID) { pending.remove(playerId); activeScreens.remove(playerId) }
    override fun close() { pending.clear(); activeScreens.clear(); tasks.close() }

    internal fun screen(kind: OptionalQuestKind, snapshot: OptionalQuestView?, notice: String? = null, tracked: Boolean = false): PaperDialogScreen {
        val current = snapshot?.takeIf { it.kind == kind }
        val title = copy("title-${kind.id}")
        return PaperDialogScreen(
            id = "onboarding.optional.${kind.id}",
            title = questHeading(title),
            externalTitle = title,
            body = listOfNotNull(notice?.takeIf(String::isNotBlank)?.let {
                panel(kind, Component.text(it, BODY).decoration(TextDecoration.ITALIC, false))
            }) + body(kind, current),
            buttons = buttons(kind, current, tracked),
        )
    }

    private fun body(kind: OptionalQuestKind, snapshot: OptionalQuestView?): PaperDialogBody {
        val content = when {
            snapshot == null -> copy("unavailable")
            snapshot.completed -> copy("complete-${kind.id}")
            !snapshot.accepted -> {
                val offer = copy(when (snapshot.casinoPath) {
                    CasinoRoute.LOCATE, CasinoRoute.RETURN_TO_SPAWN -> "offer-casino-portal"
                    else -> "offer-${kind.id}"
                })
                if (snapshot.expired) copy("expired").appendNewline().append(offer) else offer
            }
            else -> progress(snapshot)
        }
        val rules = kind == OptionalQuestKind.CASINO && snapshot != null && !snapshot.completed &&
            (!snapshot.accepted || snapshot.casinoRoute == CasinoRoute.INSIDE && optionalQuestNextStep(snapshot)?.trialGame() != null)
        val details = if (rules) {
            val trial = content.appendNewline().append(copy("trial-rules"))
            if (snapshot.expired) trial.appendNewline().append(copy("trial-repeat")) else trial
        } else content
        val showLimit = snapshot != null && !snapshot.completed && !snapshot.accepted
        return panel(kind, if (showLimit) details.appendNewline().appendNewline().append(copy("time-limit")) else details)
    }

    private fun progress(snapshot: OptionalQuestView): Component {
        val instruction = optionalQuestInstruction(snapshot) ?: return copy("saving")
        val done = snapshot.steps.count { it.kind == snapshot.kind }
        var status = copy("progress").append(Component.text(" $done / ${snapshot.kind.steps.size}", BODY))
        snapshot.expiresAtMillis?.let {
            status = status.append(Component.text("  ·  ", BODY)).append(copy("deadline"))
                .append(Component.text(" ${DEADLINE_FORMAT.format(Instant.ofEpochMilli(it))} МСК", BODY))
        }
        val goal = status.appendNewline().appendNewline().append(copy("goal-$instruction"))
            .appendNewline().append(copy("hint-$instruction"))
        val detail = when (instruction) {
            "farm-shift-complete" -> "farm-start"
            "primis-intro-turn-in" -> "primis-marker"
            "casino-locate" -> "casino-portal"
            else -> return goal
        }
        return goal.appendNewline().append(copy(detail))
    }

    private fun acceptanceLabel(snapshot: OptionalQuestView): String = when {
        snapshot.casinoPath == null || snapshot.casinoPath == CasinoRoute.ENTER -> if (snapshot.expired) "retake" else "accept"
        snapshot.expired -> "retake-only"
        snapshot.casinoPath == CasinoRoute.LOCATE -> "accept-locate"
        snapshot.casinoPath == CasinoRoute.INSIDE -> "accept-here"
        else -> "accept-only"
    }

    // A movement between showing the screen and clicking must not silently change the promised trip.
    private fun OptionalQuestView.matchesOfferOrTrip(previous: OptionalQuestView): Boolean =
        kind == previous.kind && accepted == previous.accepted && completed == previous.completed &&
            expired == previous.expired && expiresAtMillis == previous.expiresAtMillis &&
            casinoPath == previous.casinoPath && (kind != OptionalQuestKind.ADVENTURE || inPrimis == previous.inPrimis)

    private fun buttons(kind: OptionalQuestKind, snapshot: OptionalQuestView?, tracked: Boolean): List<PaperDialogButton> = buildList {
        if (snapshot == null) return@buildList
        val offered = !snapshot.accepted && !snapshot.completed
        if (offered) add(PaperDialogButton(
            id = PaperDialogActionId.of("accept"),
            label = QuestButton.START.label(copy(acceptanceLabel(snapshot)), WIDTH),
            tooltip = copy(if (snapshot.casinoPath == null || snapshot.casinoPath == CasinoRoute.ENTER) "accept-tip" else "accept-only-tip"),
            width = WIDTH,
            onClick = { context ->
                val current = view(context.player, kind)
                if (current?.matchesOfferOrTrip(snapshot) == true) accept(context.player, kind)
                else open(context.player, kind, fromGuide = true)
            },
        ))
        availableActions(snapshot).forEach { destination ->
            val id = destination.name.lowercase(Locale.ROOT)
            val label = copy("action-${id.replace('_', '-')}")
            val caption = if (!offered) label else copy(when (destination) {
                OptionalQuestAction.CASINO_LOCATE -> "without-casino-locate"
                OptionalQuestAction.CASINO_RETURN_TO_SPAWN -> "without-casino-return"
                else -> "without-quest"
            })
            val style = when (destination) {
                OptionalQuestAction.TRIAL_SLOTS, OptionalQuestAction.TRIAL_BLACKJACK, OptionalQuestAction.TRIAL_PLINKO -> QuestButton.START
                else -> QuestButton.GO
            }
            add(PaperDialogButton(
                id = PaperDialogActionId.of(id),
                label = style.label(caption, WIDTH),
                tooltip = when {
                    destination == OptionalQuestAction.CASINO_LOCATE -> copy("casino-locate-tip")
                    offered -> label
                    else -> Component.empty()
                }, width = WIDTH,
                onClick = { context ->
                    val current = view(context.player, kind)
                    if (current?.matchesOfferOrTrip(snapshot) == true && destination in availableActions(current)) {
                        action(context.player, kind, destination)
                    } else open(context.player, kind, fromGuide = offered)
                },
            ))
        }
        if (snapshot.accepted && !snapshot.completed) add(PaperDialogButton(
            id = PaperDialogActionId.of("track"),
            label = QuestButton.SETTINGS.label(copy(if (tracked) "tracked" else "track"), WIDTH),
            tooltip = copy(if (tracked) "untrack-tip" else "track-tip"), width = WIDTH,
            onClick = { context ->
                val current = view(context.player, kind)
                if (current?.kind == kind && current.accepted && !current.completed &&
                    current.expiresAtMillis == snapshot.expiresAtMillis && isTracked(context.player, kind.id) == tracked) {
                    toggleTracking(context.player, kind, tracked)
                } else open(context.player, kind)
            },
        ))
    }

    private fun toggleTracking(player: Player, kind: OptionalQuestKind, tracked: Boolean) {
        val target = if (tracked) null else kind.id
        if (tracked) hideGuidance(player.uniqueId)
        val visit = beginPending(player, kind)
        runCatching { track(player.uniqueId, target).toCompletableFuture() }
            .getOrElse { CompletableFuture.failedFuture(it) }.whenCompleteSync(tasks) { _, failure ->
                if (failure != null) ru.arc.util.Logging.error("Could not save optional quest tracking for {}", player.uniqueId, failure)
                finish(player, kind, visit, if (failure == null) null else
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(copy("tracking-failed")))
            }
    }

    private fun copy(key: String) = text(key).colorIfAbsent(BODY).decoration(TextDecoration.ITALIC, false)
    private fun panel(kind: OptionalQuestKind, content: Component) = questCard(content, when (kind) {
        OptionalQuestKind.FARM -> DialogTables.PanelSkin.EVERGREEN
        OptionalQuestKind.ADVENTURE -> DialogTables.PanelSkin.PLUM
        OptionalQuestKind.CASINO -> DialogTables.PanelSkin.COCOA
    })

    companion object {
        private const val WIDTH = 270
        private val BODY = TextColor.color(0xE8DFD2)
        private val DEADLINE_FORMAT = DateTimeFormatter.ofPattern("dd.MM, HH:mm").withZone(ZoneId.of("Europe/Moscow"))

        internal val DEFAULT_TEXT = linkedMapOf(
            "title-adventure" to "<#c4abff>Первое приключение",
            "title-casino" to "<#ffb277>Знакомство с казино",
            "title-farm" to "<#9bd48d>Первая смена",
            "offer-adventure" to "<#e8dfd2>Из <#c4abff>гильдии<#e8dfd2> отправьтесь на остров Примис. Выполните первое задание капитана.",
            "offer-casino" to "<#e8dfd2>Осмотрите <#ffb277>два этажа казино<#e8dfd2>.<newline>Попробуйте слоты, блэкджек и плинко.",
            "offer-casino-portal" to "<#e8dfd2>Вход в <#ffb277>казино<#e8dfd2> — через портал на Спавне.<newline>Осмотрите оба этажа и попробуйте три игры.",
            "offer-farm" to "<#e8dfd2>Помогите выполнить заказ на <#9bd48d>общей ферме<#e8dfd2>.<newline>Для зачёта нужен ваш вклад.",
            "complete-adventure" to "<#9bd48d>Первое задание на Примисе выполнено.<newline><#e8dfd2>Можно вернуться на остров или в гильдию.",
            "complete-casino" to "<#9bd48d>Знакомство с казино завершено.<newline><#e8dfd2>Вы осмотрели оба этажа и попробовали все три игры.",
            "complete-farm" to "<#9bd48d>Первая смена завершена.<newline><#e8dfd2>Ваш вклад в заказ засчитан.",
            "unavailable" to "<#e8dfd2>Задание сейчас недоступно. Загляните позже.",
            "pending" to "<#e8dfd2>Проверяем прогресс…",
            "saving" to "<#e8dfd2>Сохраняем результат…",
            "progress" to "<#9bd48d>Выполнено",
            "track" to "<white>Показывать подсказки",
            "tracked" to "<white>Скрыть подсказки",
            "track-tip" to "<#e8dfd2>Показать текущую цель на экране.<newline>Через 3 минуты без прогресса она скроется.",
            "untrack-tip" to "<#e8dfd2>Задание останется в журнале.<newline>Подсказки можно включить вручную.",
            "tracking-failed" to "Не удалось сохранить отслеживание. Попробуйте ещё раз.",
            "accept" to "<#9bd48d>Начать и перейти",
            "accept-tip" to "<#e8dfd2>Принять задание и перейти к месту старта.<newline>Подсказки скроются через 3 минуты без прогресса.",
            "accept-only" to "<#9bd48d>Начать задание",
            "accept-here" to "<#9bd48d>Начать здесь",
            "accept-locate" to "<#9bd48d>Начать и показать вход",
            "accept-only-tip" to "<#e8dfd2>Принять задание без перехода.<newline>Подсказки скроются через 3 минуты без прогресса.",
            "without-quest" to "<#92bed8>Перейти без задания",
            "without-casino-locate" to "<#92bed8>Показать вход без задания",
            "without-casino-return" to "<#92bed8>На спавн без задания",
            "retake" to "<#9bd48d>Начать заново и перейти",
            "retake-only" to "<#9bd48d>Начать заново",
            "time-limit" to "<#f4d87a>24 часа <#e8dfd2>с начала задания",
            "deadline" to "<#f4d87a>до",
            "expired" to "<#ffb277>Срок предыдущей попытки истёк.",
            "return-to-guide" to "<#e8dfd2>Возьмите задание у наставника на Спавне.",
            "action-guild" to "<#92bed8>В гильдию",
            "action-primis" to "<#92bed8>На остров Примис",
            "action-farm" to "<#92bed8>На ферму",
            "action-casino" to "<#92bed8>В казино",
            "action-casino-locate" to "<#92bed8>Показать вход",
            "action-casino-return-to-spawn" to "<#92bed8>На спавн",
            "casino-locate-tip" to "<#e8dfd2>Подсветить портал на Спавне на 20 секунд.",
            "action-trial-slots" to "<#9bd48d>Проба слотов",
            "action-trial-blackjack" to "<#9bd48d>Проба блэкджека",
            "action-trial-plinko" to "<#9bd48d>Проба плинко",
            "trial-rules" to "<#9bd48d>По одной бесплатной пробе каждой игры.<newline><#e8dfd2>Ваши фишки не тратятся.<newline>Номинал — 5 фишек. Выигрыш — до 25 фишек.",
            "trial-repeat" to "<#ffb277>Использованные пробы не возобновятся.",
            "trial-unavailable" to "<#e8dfd2>Бесплатная проба сейчас недоступна. Попробуйте позже.",
            "trial-failed" to "<#e8dfd2>Не удалось подготовить бесплатную пробу. Попробуйте ещё раз.",
            "save-failed" to "<#e8dfd2>Не удалось сохранить задание. Попробуйте ещё раз.",
            "goal-guild-visited" to "<#77ee94>Посетите гильдию",
            "hint-guild-visited" to "<#e8dfd2>В журнале выберите «В гильдию»",
            "goal-primis-visited" to "<#77ee94>Доберитесь до Примиса",
            "hint-primis-visited" to "<#e8dfd2>В гильдии войдите в подсвеченный портал",
            "goal-primis-intro-complete" to "<#77ee94>Первое задание Примиса",
            "hint-primis-intro-complete" to "<#e8dfd2>Поговорите с капитаном, главой деревни и первым помощником",
            "goal-primis-intro-accept" to "<#77ee94>Поговорите с капитаном",
            "hint-primis-intro-accept" to "<#e8dfd2>Примите первое задание у Сквалуса",
            "goal-primis-intro-objective" to "<#77ee94>Найдите главу деревни",
            "hint-primis-intro-objective" to "<#e8dfd2>Поговорите с Писцисом в деревне",
            "goal-primis-intro-turn-in" to "<#77ee94>Сдайте задание Иракунди",
            "hint-primis-intro-turn-in" to "<#e8dfd2>Первый помощник рядом с главой деревни.",
            "primis-marker" to "<#e8dfd2>Метка видна с включёнными подсказками.",
            "goal-primis-intro-saving" to "<#77ee94>Первое задание выполнено",
            "hint-primis-intro-saving" to "<#e8dfd2>Сохраняем результат",
            "goal-casino-enter" to "<#77ee94>Войдите в казино",
            "hint-casino-enter" to "<#e8dfd2>У портала нажмите «В казино».",
            "goal-casino-locate" to "<#77ee94>Найдите вход в казино",
            "hint-casino-locate" to "<#e8dfd2>В журнале нажмите «Показать вход».",
            "casino-portal" to "<#e8dfd2>На Спавне войдите в подсвеченный портал.",
            "goal-casino-return" to "<#77ee94>Вернитесь на Спавн",
            "hint-casino-return" to "<#e8dfd2>В журнале нажмите «На спавн».",
            "goal-casino-ground-visited" to "<#77ee94>Первый этаж · слоты",
            "hint-casino-ground-visited" to "<#e8dfd2>Подойдите к автоматам слева от входа",
            "goal-casino-middle-visited" to "<#77ee94>Первый этаж · бильярд",
            "hint-casino-middle-visited" to "<#e8dfd2>Найдите бильярдный стол справа от входа",
            "goal-casino-upper-visited" to "<#77ee94>Второй этаж · покер",
            "hint-casino-upper-visited" to "<#e8dfd2>Поднимитесь к покерным столам в левом крыле",
            "goal-casino-slots-complete" to "<#77ee94>Подготовьте пробу слотов",
            "hint-casino-slots-complete" to "<#e8dfd2>Выберите «Проба слотов» в задании",
            "goal-casino-blackjack-complete" to "<#77ee94>Подготовьте пробу блэкджека",
            "hint-casino-blackjack-complete" to "<#e8dfd2>Выберите «Проба блэкджека» в задании",
            "goal-casino-plinko-complete" to "<#77ee94>Подготовьте пробу плинко",
            "hint-casino-plinko-complete" to "<#e8dfd2>Выберите «Проба плинко» в задании",
            "goal-casino-slots-complete-armed" to "<#77ee94>Сыграйте в слоты",
            "hint-casino-slots-complete-armed" to "<#e8dfd2>Начните бесплатный раунд у автомата",
            "goal-casino-blackjack-complete-armed" to "<#77ee94>Сыграйте в блэкджек",
            "hint-casino-blackjack-complete-armed" to "<#e8dfd2>Начните бесплатный раунд за столом",
            "goal-casino-plinko-complete-armed" to "<#77ee94>Сыграйте в плинко",
            "hint-casino-plinko-complete-armed" to "<#e8dfd2>Начните бесплатный раунд в плинко",
            "goal-trial-playing" to "<#77ee94>Раунд ещё идёт",
            "hint-trial-playing" to "<#e8dfd2>Дождитесь его завершения",
            "goal-trial-settling" to "<#77ee94>Игра завершена",
            "hint-trial-settling" to "<#e8dfd2>Сохраняем результат",
            "goal-trial-unavailable" to "<#ffb277>Проба пока недоступна",
            "hint-trial-unavailable" to "<#e8dfd2>Вернитесь чуть позже",
            "goal-farm-visited" to "<#77ee94>Побывайте на ферме",
            "hint-farm-visited" to "<#e8dfd2>В журнале выберите «На ферму»",
            "goal-farm-shift-complete" to "<#77ee94>Завершите первую смену",
            "hint-farm-shift-complete" to "<#e8dfd2>Задание смены — вверху экрана.",
            "farm-start" to "<#e8dfd2>Если смена ещё не началась, соберите созревший урожай.",
        )
    }
}

internal fun optionalQuestNextStep(view: OptionalQuestView): OptionalQuestStep? =
    if (!view.accepted || view.completed) null else view.kind.steps.firstOrNull { it !in view.steps }

private val OptionalQuestView.casinoPath: CasinoRoute? get() = casinoRoute.takeIf { kind == OptionalQuestKind.CASINO }

internal fun OptionalQuestStep.trialGame(): CasinoIntroService.Game? = when (this) {
    OptionalQuestStep.CASINO_SLOTS_COMPLETE -> CasinoIntroService.Game.SLOTS
    OptionalQuestStep.CASINO_BLACKJACK_COMPLETE -> CasinoIntroService.Game.BLACKJACK
    OptionalQuestStep.CASINO_PLINKO_COMPLETE -> CasinoIntroService.Game.PLINKO
    else -> null
}

/** Read the admission state without treating an armed or running round as a completed quest step. */
internal fun optionalQuestInstruction(view: OptionalQuestView): String? {
    val step = optionalQuestNextStep(view) ?: return null
    when (view.casinoPath) {
        CasinoRoute.ENTER -> return "casino-enter"
        CasinoRoute.LOCATE -> return "casino-locate"
        CasinoRoute.RETURN_TO_SPAWN -> return "casino-return"
        CasinoRoute.INSIDE, null -> Unit
    }
    val key = step.name.lowercase(Locale.ROOT).replace('_', '-')
    if (step == OptionalQuestStep.PRIMIS_INTRO_COMPLETE) return when (view.primisStage) {
        PrimisQuestGuidanceService.Stage.NOT_ACCEPTED -> "primis-intro-accept"
        PrimisQuestGuidanceService.Stage.ACTIVE_OBJECTIVE -> "primis-intro-objective"
        PrimisQuestGuidanceService.Stage.READY_TO_TURN_IN -> "primis-intro-turn-in"
        PrimisQuestGuidanceService.Stage.COMPLETED -> "primis-intro-saving"
        PrimisQuestGuidanceService.Stage.UNAVAILABLE -> key
    }
    return when (step.trialGame()?.let(view.trialStates::get)) {
        CasinoIntroService.State.ARMED -> "$key-armed"
        CasinoIntroService.State.PLAYING -> "trial-playing"
        CasinoIntroService.State.COMPLETE -> "trial-settling"
        CasinoIntroService.State.UNAVAILABLE -> "trial-unavailable"
        else -> key
    }
}

private fun trialAction(view: OptionalQuestView): OptionalQuestAction? {
    val game = optionalQuestNextStep(view)?.trialGame() ?: return null
    if (view.trialStates[game]?.let { it != CasinoIntroService.State.AVAILABLE } == true) return null
    return when (game) {
        CasinoIntroService.Game.SLOTS -> OptionalQuestAction.TRIAL_SLOTS
        CasinoIntroService.Game.BLACKJACK -> OptionalQuestAction.TRIAL_BLACKJACK
        CasinoIntroService.Game.PLINKO -> OptionalQuestAction.TRIAL_PLINKO
    }
}

/** Permanent NPC destinations remain useful without accepting, or after finishing, the side quest. */
private fun availableActions(view: OptionalQuestView): List<OptionalQuestAction> = when (view.kind) {
    OptionalQuestKind.ADVENTURE -> when {
        view.completed -> listOf(OptionalQuestAction.GUILD, OptionalQuestAction.PRIMIS)
        view.accepted && view.inPrimis -> emptyList()
        view.accepted && OptionalQuestStep.GUILD_VISITED in view.steps -> listOf(OptionalQuestAction.PRIMIS, OptionalQuestAction.GUILD)
        else -> listOf(OptionalQuestAction.GUILD)
    }
    OptionalQuestKind.FARM -> listOf(OptionalQuestAction.FARM)
    OptionalQuestKind.CASINO -> when (view.casinoRoute) {
        CasinoRoute.ENTER -> listOf(OptionalQuestAction.CASINO)
        CasinoRoute.LOCATE -> listOf(OptionalQuestAction.CASINO_LOCATE)
        CasinoRoute.RETURN_TO_SPAWN -> listOf(OptionalQuestAction.CASINO_RETURN_TO_SPAWN)
        CasinoRoute.INSIDE -> listOfNotNull(trialAction(view))
    }
}

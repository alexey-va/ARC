package ru.arc.onboarding

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.gui.ArcMenus
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.ruscrafting.onboarding.api.CasinoIntroService
import ru.ruscrafting.onboarding.api.PrimisQuestGuidanceService
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture

class OptionalQuestDialogTest : FreeSpec({
    val player = mockk<Player>(relaxed = true)
    every { player.uniqueId } returns UUID.randomUUID()
    every { player.isOnline } returns true
    every { player.isDead } returns false
    val context = mockk<PaperDialogClickContext>()
    every { context.player } returns player
    var current: OptionalQuestView? = null
    var shown: PaperDialogScreen? = null
    var dismiss: (() -> Unit)? = null
    val actions = mutableListOf<String>()
    val hiddenGuidance = mutableListOf<UUID>()
    var scheduler = TestTaskScheduler()
    var tracked = false
    var trackingSave = CompletableFuture.completedFuture<Void>(null)
    fun newDialog() = OptionalQuestDialog(
        view = { _, _ -> current },
        accept = { _, kind -> actions += "accept:${kind.id}" },
        action = { _, _, action -> actions += action.name },
        nearGuide = { _, _ -> true },
        showDialog = { _, screen, _, onDismiss -> shown = screen; dismiss = onDismiss },
        isTracked = { _, _ -> tracked },
        track = { _, id -> trackingSave.thenApply { tracked = id != null; null } },
        tasks = LifecycleTaskScope(scheduler),
        hideGuidance = { hiddenGuidance += it },
    )
    var dialog = newDialog()
    fun text(key: String) = MiniMessage.miniMessage().deserialize(OptionalQuestDialog.DEFAULT_TEXT.getValue(key))
    fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
    fun view(kind: OptionalQuestKind, steps: Set<OptionalQuestStep> = emptySet()) =
        OptionalQuestView(kind, true, false, steps)
    fun click(screen: PaperDialogScreen, id: String = screen.buttons.first().id.value) =
        screen.buttons.single { it.id.value == id }.onClick.handle(context)
    val floors = setOf(OptionalQuestStep.CASINO_GROUND_VISITED, OptionalQuestStep.CASINO_MIDDLE_VISITED,
        OptionalQuestStep.CASINO_UPPER_VISITED)

    beforeEach {
        dialog.close()
        scheduler = TestTaskScheduler()
        tracked = false
        trackingSave = CompletableFuture.completedFuture(null)
        dialog = newDialog()
        current = null
        shown = null
        dismiss = null
        actions.clear()
        hiddenGuidance.clear()
    }

    "acceptance and travel callbacks revalidate their kind and current step" {
        current = view(OptionalQuestKind.ADVENTURE).copy(accepted = false)
        val offer = dialog.screen(OptionalQuestKind.ADVENTURE, current)
        offer.buttons.map { it.id.value } shouldContainExactly listOf("accept", "guild")
        click(offer)
        actions shouldContainExactly listOf("accept:adventure")
        actions.clear()
        current = view(OptionalQuestKind.ADVENTURE)
        click(offer)
        click(offer, "guild")
        actions shouldBe emptyList()
        val guild = dialog.screen(OptionalQuestKind.ADVENTURE, current)
        click(guild)
        actions shouldContainExactly listOf("GUILD")
        actions.clear()
        current = view(OptionalQuestKind.ADVENTURE, setOf(OptionalQuestStep.GUILD_VISITED))
        click(guild)
        actions shouldContainExactly listOf("GUILD")
        actions.clear()
        val primis = dialog.screen(OptionalQuestKind.ADVENTURE, current)
        click(primis)
        actions shouldContainExactly listOf("PRIMIS")
        current = view(OptionalQuestKind.FARM)
        actions.clear()
        click(primis)
        actions shouldBe emptyList()
        shown!!.buttons shouldBe emptyList()
    }

    "starting over does not promise another free casino round" {
        val casino = OptionalQuestKind.CASINO
        val initial = view(casino).copy(accepted = false)
        val repeat = dialog.screen(casino, initial.copy(expired = true))
        val terms = plain(repeat.body.single().text)
        terms shouldContain "Использованные пробы не возобновятся."
        terms shouldContain "Ваши фишки не тратятся."
        terms shouldContain "Номинал — 5 фишек. Выигрыш — до 25 фишек."
        plain(dialog.screen(casino, initial).body.single().text) shouldNotContain "Использованные пробы"
        plain(repeat.buttons.last().label) shouldBe "Перейти без задания"
    }

    "casino actions match the actual portal route with or without a quest" {
        val casino = OptionalQuestKind.CASINO
        for ((route, action, noQuestLabel) in listOf(
            Triple(CasinoRoute.ENTER, "casino", "Перейти без задания"),
            Triple(CasinoRoute.LOCATE, "casino_locate", "Показать вход без задания"),
            Triple(CasinoRoute.RETURN_TO_SPAWN, "casino_return_to_spawn", "На спавн без задания"),
        )) {
            current = view(casino).copy(accepted = false, casinoRoute = route)
            val offer = dialog.screen(casino, current)
            offer.buttons.map { it.id.value } shouldBe listOf("accept", action)
            plain(offer.buttons.last().label) shouldBe noQuestLabel
            if (route != CasinoRoute.ENTER) {
                plain(offer.body.single().text) shouldContain "портал на Спавне"
                plain(offer.buttons.first().tooltip) shouldContain "без перехода"
                plain(offer.buttons.first().label) shouldNotContain "перейти"
            }
            click(offer, action)
            actions.single() shouldBe action.uppercase()
            actions.clear()
            current = current!!.copy(accepted = true)
            val active = dialog.screen(casino, current)
            active.buttons.map { it.id.value } shouldBe listOf(action, "track")
            val content = plain(active.body.single().text)
            content shouldNotContain "Первый этаж"
            if (route == CasinoRoute.LOCATE) {
                plain(active.buttons.first().label) shouldBe "Показать вход"
                plain(active.buttons.first().tooltip) shouldContain "20 секунд"
                content shouldContain "В журнале нажмите «Показать вход»"
                content shouldContain "На Спавне войдите в подсвеченный портал"
            }
            if (route == CasinoRoute.RETURN_TO_SPAWN) plain(active.buttons.first().label) shouldBe "На спавн"
            click(active)
            actions.single() shouldBe action.uppercase()
            actions.clear()
        }
        current = view(casino).copy(accepted = false, casinoRoute = CasinoRoute.INSIDE)
        plain(dialog.screen(casino, current).buttons.single().label) shouldBe "Начать здесь"
        current = current!!.copy(accepted = true)
        val inside = dialog.screen(casino, current)
        plain(inside.body.single().text) shouldContain "Первый этаж · слоты"
        inside.buttons.map { it.id.value } shouldBe listOf("track")
    }

    "each saved casino visit advances to the next hall across two floors" {
        val casino = OptionalQuestKind.CASINO
        val offer = view(casino).copy(accepted = false)
        plain(dialog.screen(casino, offer).body.single().text) shouldContain "два этажа казино"
        plain(dialog.screen(casino, offer.copy(casinoRoute = CasinoRoute.LOCATE)).body.single().text) shouldContain "оба этажа"
        val progress = view(casino, setOf(OptionalQuestStep.CASINO_GROUND_VISITED)).copy(casinoRoute = CasinoRoute.INSIDE)
        plain(dialog.screen(casino, progress).body.single().text) shouldContain "Первый этаж · бильярд"
        val upstairs = progress.copy(steps = progress.steps + OptionalQuestStep.CASINO_MIDDLE_VISITED)
        plain(dialog.screen(casino, upstairs).body.single().text) shouldContain "Второй этаж · покер"
        plain(dialog.screen(casino, view(casino, casino.steps).copy(completed = true)).body.single().text) shouldContain "оба этажа"
    }

    "moving between casino routes invalidates both old acceptance and old travel" {
        val casino = OptionalQuestKind.CASINO
        val offer = view(casino).copy(accepted = false, casinoRoute = CasinoRoute.LOCATE)
        val marked = dialog.screen(casino, offer)
        current = offer.copy(casinoRoute = CasinoRoute.ENTER)
        click(marked, "accept")
        click(marked, "casino_locate")
        actions shouldBe emptyList()
        shown!!.buttons.map { it.id.value } shouldBe listOf("accept", "casino")
        current = view(casino, floors).copy(casinoRoute = CasinoRoute.INSIDE)
        val trial = dialog.screen(casino, current)
        current = current!!.copy(casinoRoute = CasinoRoute.RETURN_TO_SPAWN)
        click(trial, "trial_slots")
        actions shouldBe emptyList()
        shown!!.buttons.map { it.id.value } shouldBe listOf("casino_return_to_spawn", "track")
    }

    "casino admission only arms the next real round and does not pretend it is complete" {
        for ((game, action) in listOf(
            CasinoIntroService.Game.SLOTS to "TRIAL_SLOTS",
            CasinoIntroService.Game.BLACKJACK to "TRIAL_BLACKJACK",
            CasinoIntroService.Game.PLINKO to "TRIAL_PLINKO",
        )) {
            val earlierGames = CasinoIntroService.Game.entries.takeWhile { it != game }.map { it.questStep() }
            current = view(OptionalQuestKind.CASINO, floors + earlierGames).copy(casinoRoute = CasinoRoute.INSIDE)
            val ready = dialog.screen(OptionalQuestKind.CASINO, current)
            ready.buttons.first().id.value shouldBe action.lowercase()
            click(ready)
            actions.last() shouldBe action
            for (state in CasinoIntroService.State.entries.filter { it != CasinoIntroService.State.AVAILABLE }) {
                current = current!!.copy(trialStates = mapOf(game to state))
                dialog.screen(OptionalQuestKind.CASINO, current).buttons.map { it.id.value } shouldBe listOf("track")
                val oldActionCount = actions.size
                click(ready)
                actions.size shouldBe oldActionCount
                current!!.completed shouldBe false
            }
            current = current!!.copy(trialStates = mapOf(game to CasinoIntroService.State.ARMED))
            plain(dialog.screen(OptionalQuestKind.CASINO, current).body.first().text) shouldContain "Сыграйте"
            current = current!!.copy(trialStates = mapOf(game to CasinoIntroService.State.COMPLETE))
            plain(dialog.screen(OptionalQuestKind.CASINO, current).body.first().text) shouldContain "Сохраняем результат"
        }
    }

    "turning in on Primis identifies the nearby officer and invalidates unneeded trips" {
        val kind = OptionalQuestKind.ADVENTURE
        val arrived = view(kind, setOf(OptionalQuestStep.GUILD_VISITED, OptionalQuestStep.PRIMIS_VISITED))
            .copy(primisStage = PrimisQuestGuidanceService.Stage.READY_TO_TURN_IN)
        val old = dialog.screen(kind, arrived)
        current = arrived.copy(inPrimis = true)
        click(old, "primis")
        click(old, "guild")
        actions shouldBe emptyList()
        shown!!.buttons.map { it.id.value } shouldBe listOf("track")
        val goal = plain(shown!!.body.single().text)
        goal shouldContain "Сдайте задание Иракунди"
        goal shouldContain "Первый помощник рядом с главой деревни"
        goal shouldContain "Метка видна с включёнными подсказками"
        val complete = current!!.copy(completed = true, steps = kind.steps)
        dialog.screen(kind, complete).buttons.map { it.id.value } shouldBe listOf("guild", "primis")
    }

    "Primis guidance follows native acceptance objective and turn-in without inventing completion" {
        val arrived = view(OptionalQuestKind.ADVENTURE,
            setOf(OptionalQuestStep.GUILD_VISITED, OptionalQuestStep.PRIMIS_VISITED))
        for ((stage, instruction) in listOf(
            PrimisQuestGuidanceService.Stage.NOT_ACCEPTED to "primis-intro-accept",
            PrimisQuestGuidanceService.Stage.ACTIVE_OBJECTIVE to "primis-intro-objective",
            PrimisQuestGuidanceService.Stage.READY_TO_TURN_IN to "primis-intro-turn-in",
            PrimisQuestGuidanceService.Stage.COMPLETED to "primis-intro-saving",
            PrimisQuestGuidanceService.Stage.UNAVAILABLE to "primis-intro-complete",
        )) {
            val projected = arrived.copy(primisStage = stage)
            optionalQuestInstruction(projected) shouldBe instruction
            projected.completed shouldBe false
            projected.steps shouldBe arrived.steps
            val combined = plain(text("goal-$instruction")) + " · " + plain(text("hint-$instruction"))
            (combined.length <= 100) shouldBe true
        }
    }

    "expiry sends a remote player back to the farm guide before starting another attempt" {
        val farm = OptionalQuestKind.FARM
        val start = java.time.Instant.parse("2026-11-22T09:30:00Z").toEpochMilli()
        val progress = OptionalQuestProgress.accepted(farm, start).observe(OptionalQuestStep.FARM_VISITED)
        val deadline = progress.expiresAtMillis!!
        current = OptionalQuestView.from(farm, null, start)
        val description = plain(dialog.screen(farm, current).body.single().text)
        description shouldContain "24 часа с начала задания"
        description shouldNotContain "лесопил"
        description shouldNotContain "шахт"
        current = OptionalQuestView.from(farm, progress, deadline - 1)
        dialog.open(player, farm)
        val active = shown!!
        val closeActive = dismiss!!
        plain(active.body.first().text) shouldContain "Завершите первую смену"
        val card = plain(active.body.single().text)
        card shouldContain "Задание смены — вверху экрана."
        card shouldContain "созревший урожай"
        card shouldContain "Выполнено 1 / 2"
        card shouldContain "23.11, 12:30 МСК"
        card shouldNotContain "портал"
        optionalQuestGuideLines(current!!, ::text).joinToString(" ") { plain(it) } shouldNotContain "портал"
        current = OptionalQuestView.from(farm, progress, deadline)
        optionalQuestGuideLines(current!!, ::text) shouldBe emptyList()
        dialog.refreshExpired(player, farm)
        plain(shown!!.body.single().text) shouldContain "Возьмите задание у наставника на Спавне"
        shown!!.buttons shouldBe emptyList()
        click(active, "track")
        shown!!.buttons shouldBe emptyList()
        dialog.open(player, farm, fromGuide = true)
        val offer = shown!!
        plain(offer.body.first().text) shouldContain "Срок предыдущей попытки истёк."
        offer.buttons.map { it.id.value } shouldContainExactly listOf("accept", "farm")
        plain(offer.buttons.first().label) shouldBe "Начать заново и перейти"
        click(offer)
        actions shouldContainExactly listOf("accept:farm")
        click(active, "track")
        actions shouldContainExactly listOf("accept:farm")
        current = OptionalQuestView.from(farm, progress, deadline - 1)
        dialog.open(player, farm)
        closeActive()
        dismiss!!.invoke()
        val dismissed = shown
        current = OptionalQuestView.from(farm, progress, deadline)
        dialog.refreshExpired(player, farm)
        (shown === dismissed) shouldBe true
    }

    "safe NPC destinations remain available before acceptance and after completion" {
        for ((kind, destinations) in listOf(
            OptionalQuestKind.ADVENTURE to listOf("guild", "primis"),
            OptionalQuestKind.FARM to listOf("farm"),
            OptionalQuestKind.CASINO to listOf("casino"),
        )) {
            current = view(kind).copy(accepted = false)
            val offer = dialog.screen(kind, current)
            offer.buttons.map { it.id.value } shouldContainExactly listOf("accept", destinations.first())
            offer.buttons.map { plain(it.label) } shouldContainExactly listOf("Начать и перейти", "Перейти без задания")
            offer.exitButton shouldBe null
            plain(offer.buttons.first().tooltip) shouldContain "3 минуты без прогресса"
            plain(offer.buttons.last().tooltip) shouldBe plain(text("action-${destinations.first()}"))
            plain(offer.body.single().text) shouldNotContain "Впереди"
            click(offer, destinations.first())
            current = view(kind, kind.steps).copy(completed = true)
            val completed = dialog.screen(kind, current)
            completed.buttons.map { it.id.value } shouldContainExactly destinations
            click(completed, destinations.first())
            actions.takeLast(2) shouldContainExactly listOf(destinations.first().uppercase(), destinations.first().uppercase())
        }
    }

    "a dismissed or different quest visit never reopens on a late durable result" {
        current = view(OptionalQuestKind.ADVENTURE)
        val first = dialog.beginPending(player, OptionalQuestKind.ADVENTURE)
        val dismissFirst = dismiss!!
        val second = dialog.beginPending(player, OptionalQuestKind.FARM)
        dismissFirst()
        dialog.isCurrent(player, OptionalQuestKind.FARM, second) shouldBe true
        dialog.finish(player, OptionalQuestKind.ADVENTURE, first)
        shown!!.id shouldBe "onboarding.optional.farm"
        dismiss!!.invoke()
        val dismissed = shown
        dialog.finish(player, OptionalQuestKind.FARM, second)
        shown shouldBe dismissed
        dialog.isCurrent(player, OptionalQuestKind.FARM, second) shouldBe false
    }

    "tracking save failure retains the selected story and dismissal fences its late result" {
        current = view(OptionalQuestKind.ADVENTURE)
        tracked = true
        dialog.open(player, OptionalQuestKind.ADVENTURE)
        plain(shown!!.buttons.single { it.id.value == "track" }.label) shouldBe "Скрыть подсказки"
        trackingSave = CompletableFuture()
        click(shown!!, "track")
        trackingSave.completeExceptionally(IllegalStateException("fixture tracking save failure"))
        scheduler.executeImmediate()
        tracked shouldBe true
        plain(shown!!.body.first().text) shouldContain "Не удалось сохранить отслеживание"
        trackingSave = CompletableFuture()
        click(shown!!, "track")
        dismiss!!.invoke()
        val dismissed = shown
        trackingSave.complete(null)
        scheduler.executeImmediate()
        tracked shouldBe false
        shown shouldBe dismissed
    }

    "an explicit hide clears the temporary marker before the write and a stale hide does nothing" {
        val casino = OptionalQuestKind.CASINO
        current = view(casino).copy(casinoRoute = CasinoRoute.LOCATE)
        tracked = true
        trackingSave = CompletableFuture()
        val screen = dialog.screen(casino, current, tracked = true)
        click(screen, "track")
        hiddenGuidance shouldBe listOf(player.uniqueId)
        tracked shouldBe true
        trackingSave.complete(null)
        scheduler.executeImmediate()
        tracked shouldBe false
        click(screen, "track")
        hiddenGuidance shouldBe listOf(player.uniqueId)
    }

    "a stale tracking action cannot undo the player's last choice or operate on a newer attempt" {
        val kind = OptionalQuestKind.FARM
        current = view(kind).copy(expiresAtMillis = 1000)
        val old = dialog.screen(kind, current, tracked = true)
        click(old, "track")
        scheduler.executeImmediate()
        tracked shouldBe false
        plain(shown!!.buttons.last().label) shouldBe "Показывать подсказки"
        val previous = shown!!
        current = current!!.copy(expiresAtMillis = 2000)
        click(previous, "track")
        scheduler.executeImmediate()
        tracked shouldBe false
        click(shown!!, "track")
        scheduler.executeImmediate()
        tracked shouldBe true
    }

    "the installed pack supplies a compact card and one start accent with a readable native fallback" {
        try {
            ArcMenus.configureDialogDecoration("arc:dialog_ui")
            for (kind in OptionalQuestKind.entries) {
                val offer = dialog.screen(kind, view(kind).copy(accepted = false))
                val card = plain(offer.body.single().text)
                card.codePoints().anyMatch { it in 0x100000..0x109fff } shouldBe true
                card shouldNotContain "Впереди"
                (card.lines().size <= 10) shouldBe true
                plain(offer.buttons.first().label).codePoints().anyMatch { it == 0xF9073 } shouldBe true
                val travel = plain(offer.buttons.last().label)
                travel shouldContain "Перейти без задания"
                travel.codePoints().anyMatch { it == 0xF9064 } shouldBe true
            }
        } finally {
            ArcMenus.configureDialogDecoration("")
        }
        val offer = dialog.screen(OptionalQuestKind.FARM, view(OptionalQuestKind.FARM).copy(accepted = false))
        plain(offer.body.single().text).codePoints().anyMatch { it >= 0xF0000 } shouldBe false
        plain(offer.buttons.first().label) shouldBe "Начать и перейти"
    }

    "every offered progress and trial state resolves readable short hints and exportable panels" {
        val samples = linkedMapOf<String, OptionalQuestView>()
        for (route in CasinoRoute.entries) {
            samples["casino-${route.name.lowercase()}"] = view(OptionalQuestKind.CASINO).copy(casinoRoute = route)
        }
        for (kind in OptionalQuestKind.entries) {
            samples["${kind.id}-offer"] = view(kind).copy(accepted = false)
            var steps = emptySet<OptionalQuestStep>()
            for (step in kind.steps) {
                val snapshot = view(kind, steps).copy(
                    expiresAtMillis = java.time.Instant.parse("2026-11-23T09:30:00Z").toEpochMilli(),
                    casinoRoute = if (kind == OptionalQuestKind.CASINO) CasinoRoute.INSIDE else CasinoRoute.ENTER,
                )
                samples[step.name.lowercase()] = snapshot
                step.trialGame()?.let { game ->
                    for (state in CasinoIntroService.State.entries) {
                        samples["${step.name.lowercase()}-${state.name.lowercase()}"] = snapshot.copy(trialStates = mapOf(game to state))
                    }
                }
                steps = steps + step
            }
            samples["${kind.id}-complete"] = view(kind, steps).copy(completed = true)
            samples["${kind.id}-expired"] = view(kind).copy(accepted = false, expired = true)
        }
        val serializer = LegacyComponentSerializer.builder().character('&').hexColors().build()
        val export = samples.mapValues { (_, snapshot) ->
            val screen = dialog.screen(snapshot.kind, snapshot).questPreview()
            val content = plain(screen.body.single().text)
            content shouldNotContain "Впереди"
            if (snapshot.accepted && !snapshot.completed) {
                content shouldContain "Выполнено ${snapshot.steps.size} / ${snapshot.kind.steps.size}"
            }
            val lines = optionalQuestGuideLines(snapshot, ::text)
            (lines.size <= 4) shouldBe true
            if (!snapshot.accepted || snapshot.completed) lines shouldBe emptyList()
            lines.forEach { line ->
                (plain(line).sumOf(DialogTextLayout::glyphWidth) <= 250) shouldBe true
            }
            mapOf(
                "title" to serializer.serialize(screen.title), "columns" to screen.columns,
                "body" to screen.body.map { mapOf("text" to serializer.serialize(it.text), "width" to it.width) },
                "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "text" to serializer.serialize(it.label), "width" to it.width) },
                "exit" to mapOf("text" to serializer.serialize(screen.exitButton!!.label), "width" to screen.exitButton!!.width),
                "sidebar" to lines.map(serializer::serialize),
            )
        }
        OptionalQuestDialog.DEFAULT_TEXT.values.forEach { source ->
            source.contains("<gray>") shouldBe false
            source.contains("<dark_gray>") shouldBe false
        }
        val output = Path.of("build/reports/optional-quests/content.json")
        Files.createDirectories(output.parent)
        Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(export))
    }

    "the HUD reuses its bar and cleans it up when the quest ends or the player dies" {
        val farm = OptionalQuestArea("sp11", 109.0, -64.0, 363.0, 298.0, 139.0, 575.0)
        val world = mockk<World> { every { name } returns farm.world }
        every { player.location } returns Location(world, 200.0, 70.0, 400.0)
        val shownBars = mutableListOf<BossBar>()
        every { player.showBossBar(capture(shownBars)) } returns Unit
        OptionalQuestHud(::text, farm).use { hud ->
            hud.refresh(player, view(OptionalQuestKind.FARM).copy(accepted = false))
            shownBars.size shouldBe 0
            hud.refresh(player, view(OptionalQuestKind.FARM))
            hud.refresh(player, view(OptionalQuestKind.FARM, setOf(OptionalQuestStep.FARM_VISITED)))
            shownBars.size shouldBe 1
            plain(shownBars.single().name()) shouldBe "Завершите первую смену"
            every { player.isDead } returns true
            hud.refresh(player, view(OptionalQuestKind.FARM))
            verify(exactly = 1) { player.hideBossBar(shownBars.single()) }
            every { player.isDead } returns false
            hud.refresh(player, view(OptionalQuestKind.FARM))
            hud.refresh(player, view(OptionalQuestKind.FARM, OptionalQuestKind.FARM.steps).copy(completed = true))
            verify(exactly = 1) { player.hideBossBar(shownBars.last()) }
        }
    }
})

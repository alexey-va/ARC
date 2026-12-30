package ru.arc.blokbank.ui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.blokbank.BANK_CALL_ANSWERS
import ru.arc.blokbank.BANK_CALL_SCENES
import ru.arc.blokbank.BANK_CALL_STEPS
import ru.arc.blokbank.BANK_CALL_WRONG_ANSWER
import ru.arc.blokbank.BankCall
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankReply
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen

class BankCallDialogsTest : FreeSpec({
    val plain = BankLayout(null)
    val decorated = BankLayout(DialogDecoration.library())
    val context = mockk<PaperDialogClickContext>()
    val account = BankView(72L, emptyList(), "", 0, 0, 0L, emptyList())
    fun string(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)
    fun body(screen: PaperDialogScreen) = screen.body.joinToString("\n") { string(it.text) }
    fun width(line: String) = requireNotNull(DialogTextLayout.naturalWidth(text(line))) { line }
    fun click(screen: PaperDialogScreen, index: Int) = screen.buttons[index].onClick.handle(context)
    fun labels(screen: PaperDialogScreen) = screen.buttons.map { string(it.label) }
    fun assertWrong(screen: PaperDialogScreen, before: PaperDialogScreen, question: BankCallQuestion, step: Int) {
        val reaction = question.replies[BANK_CALL_WRONG_ANSWER].second
        screen.id shouldBe before.id
        labels(screen) shouldBe labels(before)
        body(screen) shouldContain "${step + 1} из $BANK_CALL_STEPS"
        body(screen) shouldContain question.line
        body(screen).contains("Счёт доступен") shouldBe false
        body(screen).contains("Репетиция окончена") shouldBe false
        screen.body.single().text.iterable(ComponentIteratorType.DEPTH_FIRST).any {
            it.color()?.value() == WARN && string(it) == reaction
        } shouldBe true
    }

    "four stories each have five distinct questions and four distinct replies per question" {
        BANK_CALL_ANSWERS shouldBe 4
        BANK_CALL_WRONG_ANSWER shouldBe 3
        bankCallScripts.size shouldBe BANK_CALL_SCENES
        bankCallScripts.map { it.size } shouldBe List(4) { BANK_CALL_STEPS }
        val questions = bankCallScripts.flatten()
        questions.map { it.line }.distinct().size shouldBe 20
        questions.all { it.line.endsWith('?') && it.replies.size == BANK_CALL_ANSWERS } shouldBe true
        val choices = questions.flatMap { it.replies }
        choices.map { it.first }.distinct().size shouldBe 80
        choices.map { it.second }.distinct().size shouldBe 80
        choices.all { (caption, line) -> caption.isNotBlank() && line.isNotBlank() } shouldBe true
    }

    "the call title stays readable and a full blank row separates each part of the question" {
        val story = bankCallScripts.first()
        val title = "ЗВОНОК ИЗ БЛОКБАНКА"
        val blank = listOf(16, BankLayout.WIDTH - 42, 16).joinToString("") {
            string(DialogTextLayout.spacing.padding(it))
        }
        for (ui in listOf(plain, decorated)) {
            fun checkQuestion(status: BankStatus, step: Int, feedback: String?) {
                val view = account.copy(call = BankCall(42L, 0, step))
                val screen = ui.callReply(BankReply(status, view), feedback, {}) { _, _ -> }
                string(requireNotNull(screen.externalTitle)) shouldBe title
                string(screen.title) shouldContain title
                val panel = screen.body.single().text
                val rows = string(panel).lines()
                val inset = if (ui == plain) 0 else 1
                if (ui == decorated) panel.children().first().font()?.asString() shouldBe "arc:dialog_panel_evergreen"
                rows.size shouldBe 2 * inset + if (feedback == null) 3 else 5
                rows[inset] shouldContain "Проверка по 115-ФЗ  ·  ${step + 1} из 5"
                rows[inset + 1] shouldBe if (ui == plain) "" else blank
                if (feedback != null) {
                    rows[inset + 2] shouldContain feedback
                    rows[inset + 3] shouldBe rows[inset + 1]
                }
                rows[rows.lastIndex - inset] shouldContain "— ${story[step].line}"
            }
            checkQuestion(BankStatus.READY, 0, null)
            checkQuestion(BankStatus.WRONG_ANSWER, 0, story[0].replies[BANK_CALL_WRONG_ANSWER].second)
            checkQuestion(BankStatus.ANSWERED, 1, story[0].replies.first().second)
            lateinit var demo: PaperDialogScreen
            ui.demoCall(0, seed = 42L) { demo = it }
            string(requireNotNull(demo.externalTitle)) shouldBe "ЗВОНОК · РЕПЕТИЦИЯ"
            string(demo.title) shouldContain "ЗВОНОК · РЕПЕТИЦИЯ"
            val first = ui.callReply(BankReply(BankStatus.READY, account.copy(call = BankCall(42L, 0, 0))), null, {}) { _, _ -> }
            demo.body shouldBe first.body
        }
    }

    "the wrong reply can occupy any slot and a reopened question keeps the same order" {
        val question = bankCallScripts.first().first()
        val wrong = question.replies[BANK_CALL_WRONG_ANSWER].first
        val positions = (1L..64L).map { seed ->
            val view = account.copy(call = BankCall(seed, 0, 0))
            val current = plain.callReply(BankReply(BankStatus.READY, view), null, {}) { _, _ -> }
            val reopened = plain.callReply(BankReply(BankStatus.READY, view.copy(revision = 92L)), null, {}) { _, _ -> }
            labels(reopened) shouldBe labels(current)
            labels(current).indexOf(wrong)
        }
        positions.toSet() shouldBe (0 until BANK_CALL_ANSWERS).toSet()
    }

    "each stored step resumes directly and each selected reply waits for the server acknowledgement" {
        for ((scene, story) in bankCallScripts.withIndex()) for ((step, question) in story.withIndex()) {
            val call = BankCall(42L, scene, step)
            val view = account.copy(revision = account.revision + step, call = call)
            val sent = mutableListOf<Pair<BankCommand.Answer, String>>()
            val current = plain.callReply(BankReply(BankStatus.READY, view), "Старая реплика", {}) {
                answer, line -> sent += answer to line
            }
            current.id shouldBe "blokbank.call"
            body(current) shouldContain "Проверка по 115-ФЗ"
            body(current) shouldContain "${step + 1} из 5"
            body(current) shouldContain question.line
            body(current).contains("Старая реплика") shouldBe false
            labels(current).sorted() shouldBe question.replies.map { it.first }.sorted()
            current.buttons.map { it.id.value } shouldBe List(BANK_CALL_ANSWERS) { "call_answer_$it" }
            current.inputs.isEmpty() shouldBe true
            current.numberInputs.isEmpty() shouldBe true
            for ((slot, label) in labels(current).withIndex()) {
                val index = question.replies.indexOfFirst { it.first == label }
                val choice = question.replies[index]
                click(current, slot)
                sent.last() shouldBe (BankCommand.Answer(view.revision, step, index) to choice.second)
                if (index == BANK_CALL_WRONG_ANSWER) {
                    val again = plain.callReply(BankReply(BankStatus.WRONG_ANSWER, view), choice.second, {}) { answer, line ->
                        sent += answer to line
                    }
                    assertWrong(again, current, question, step)
                    click(again, labels(again).indexOf(question.replies.first().first))
                    sent.last() shouldBe (BankCommand.Answer(view.revision, step, 0) to question.replies.first().second)
                    continue
                }
                val next = if (step < story.lastIndex) call.copy(step = step + 1) else null
                val fresh = view.copy(revision = view.revision + 1, call = next)
                val shown = plain.callReply(BankReply(BankStatus.ANSWERED, fresh), choice.second, {}) { _, _ -> }
                shown.id shouldBe current.id
                body(shown) shouldContain choice.second
                if (next != null) {
                    body(shown) shouldContain story[next.step].line
                    body(shown).contains("Счёт доступен") shouldBe false
                } else {
                    body(shown) shouldContain "Проверка пройдена. Счёт доступен."
                    shown.buttons.isEmpty() shouldBe true
                }
            }
            sent.size shouldBe BANK_CALL_ANSWERS + 1
        }
    }

    "an old link or a failed answer cannot advance, claim success or resubmit a previous choice" {
        val stale = account.copy(call = BankCall(42L, 3, 4))
        val replies = listOf(BankReply(BankStatus.STALE, stale), BankReply(BankStatus.BUSY),
            BankReply(BankStatus.PENDING), BankReply(BankStatus.UNAVAILABLE), BankReply(BankStatus.ANSWERED),
            BankReply(BankStatus.WRONG_ANSWER))
        val reaction = bankCallScripts.last().last().replies.first().second
        for (reply in replies) {
            var reads = 0
            val problem = plain.callReply(reply, reaction, { reads++ }) { _, _ -> error("Replayed an answer") }
            body(problem).contains(reaction) shouldBe false
            body(problem).contains("Счёт доступен") shouldBe false
            problem.buttons.single().id.value shouldBe "call_retry"
            click(problem, 0)
            reads shouldBe 1
        }
        val idle = plain.callReply(BankReply(BankStatus.READY, account), reaction, {}) { _, _ -> }
        body(idle) shouldBe "Сейчас вам никто не звонит."
        idle.buttons.isEmpty() shouldBe true
    }

    "the rehearsal repeats each rejected question and finishes after five correct replies" {
        for ((scene, story) in bankCallScripts.withIndex()) for (choice in 0 until BANK_CALL_WRONG_ANSWER) {
            lateinit var shown: PaperDialogScreen
            plain.demoCall(scene, seed = 42L) { shown = it }
            for ((step, question) in story.withIndex()) {
                shown.id shouldBe "blokbank.call"
                string(shown.title) shouldBe "ЗВОНОК · РЕПЕТИЦИЯ"
                body(shown) shouldContain question.line
                val live = plain.callReply(BankReply(BankStatus.READY,
                    account.copy(call = BankCall(42L, scene, step))), null, {}) { _, _ -> }
                labels(shown) shouldBe labels(live)
                val before = shown
                val wrong = labels(shown).indexOf(question.replies[BANK_CALL_WRONG_ANSWER].first)
                repeat(2) {
                    click(shown, wrong)
                    assertWrong(shown, before, question, step)
                }
                click(shown, labels(shown).indexOf(question.replies[choice].first))
                body(shown) shouldContain question.replies[choice].second
                body(shown).contains("Счёт доступен") shouldBe false
            }
            body(shown) shouldContain "Репетиция окончена. Счёт не изменился."
            shown.buttons.isEmpty() shouldBe true
        }
    }

    "the pack keeps a chat icon and a single line for every answer, question and reaction" {
        val panelRoom = BankLayout.WIDTH - 42
        for ((scene, story) in bankCallScripts.withIndex()) for ((step, question) in story.withIndex()) {
            val reply = BankReply(BankStatus.READY, account.copy(call = BankCall(42L, scene, step)))
            val screen = decorated.callReply(reply, null, {}) { _, _ -> }
            (width("— ${question.line}") <= panelRoom) shouldBe true
            question.replies.forEach { (label, reaction) ->
                (width("— $reaction") <= panelRoom) shouldBe true
                (width(label) <= screen.buttons.first().width - 4 - DialogDecoration.BUTTON_TEXT_X) shouldBe true
            }
            screen.buttons.forEach { button ->
                button.closeDialogBeforeAction shouldBe false
                button.label.iterable(ComponentIteratorType.DEPTH_FIRST).count {
                    it.font()?.asString() == "arc:dialog_button_icons"
                } shouldBe 1
            }
        }
    }
})

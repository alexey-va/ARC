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

    "four stories each have five distinct questions and three distinct replies per question" {
        bankCallScripts.size shouldBe BANK_CALL_SCENES
        bankCallScripts.map { it.size } shouldBe List(4) { BANK_CALL_STEPS }
        val questions = bankCallScripts.flatten()
        questions.map { it.line }.distinct().size shouldBe 20
        questions.all { it.line.endsWith('?') && it.replies.size == BANK_CALL_ANSWERS } shouldBe true
        val choices = questions.flatMap { it.replies }
        choices.map { it.first }.distinct().size shouldBe 60
        choices.map { it.second }.distinct().size shouldBe 60
        choices.all { (caption, line) -> caption.isNotBlank() && line.isNotBlank() } shouldBe true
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
            current.buttons.map { string(it.label) } shouldBe question.replies.map { it.first }
            current.inputs.isEmpty() shouldBe true
            current.numberInputs.isEmpty() shouldBe true
            for ((index, choice) in question.replies.withIndex()) {
                click(current, index)
                sent.last() shouldBe (BankCommand.Answer(view.revision, step, index) to choice.second)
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
            sent.size shouldBe BANK_CALL_ANSWERS
        }
    }

    "an old link or a failed answer cannot advance, claim success or resubmit a previous choice" {
        val stale = account.copy(call = BankCall(42L, 3, 4))
        val replies = listOf(BankReply(BankStatus.STALE, stale), BankReply(BankStatus.BUSY),
            BankReply(BankStatus.PENDING), BankReply(BankStatus.UNAVAILABLE), BankReply(BankStatus.ANSWERED))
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

    "the rehearsal plays through locally with each response and only the native footer at the end" {
        for ((scene, story) in bankCallScripts.withIndex()) for (choice in 0 until BANK_CALL_ANSWERS) {
            lateinit var shown: PaperDialogScreen
            plain.demoCall(scene) { shown = it }
            for (question in story) {
                shown.id shouldBe "blokbank.call"
                string(shown.title) shouldContain "репетиция"
                body(shown) shouldContain question.line
                click(shown, choice)
                body(shown) shouldContain question.replies[choice].second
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
            screen.buttons.forEachIndexed { index, button ->
                val (label, reaction) = question.replies[index]
                (width("— $reaction") <= panelRoom) shouldBe true
                (width(label) <= button.width - 4 - DialogDecoration.BUTTON_TEXT_X) shouldBe true
                button.closeDialogBeforeAction shouldBe false
                button.label.iterable(ComponentIteratorType.DEPTH_FIRST).count {
                    it.font()?.asString() == "arc:dialog_button_icons"
                } shouldBe 1
            }
        }
    }
})

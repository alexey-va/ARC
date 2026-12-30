package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.arc.blokbank.BANK_CALL_SCENES
import ru.arc.blokbank.BANK_CALL_STEPS
import ru.arc.blokbank.BANK_CALL_WRONG_ANSWER
import ru.arc.blokbank.BankActions
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankReply
import ru.arc.blokbank.BankStatus
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogScreen
import kotlin.random.Random

// Loading, questions and the result replace the same visit. Back never replays an answer.
private const val CALL = "call"
private const val TITLE = "ЗВОНОК ИЗ БЛОКБАНКА"
private const val DEMO_TITLE = "ЗВОНОК · РЕПЕТИЦИЯ"

internal object BankCallDialogs {
    fun open(player: Player, demo: Boolean = false) {
        ArcMenus.beginDialogFlow(player)
        if (demo) {
            BankLayout(ArcMenus.dialogDecoration).demoCall(Random.nextInt(BANK_CALL_SCENES)) {
                ArcMenus.openDialog(player, it)
            }
        } else request(player, BankCommand.Read)
    }

    private fun request(player: Player, command: BankCommand, reaction: String? = null) {
        val ui = BankLayout(ArcMenus.dialogDecoration)
        val pending = ui.screen(CALL, TITLE, listOf(ui.prose(text("На линии БлокБанк…"))))
        var waiting = true
        ArcMenus.openDialog(player, pending, onDismiss = { waiting = false })
        val current = ArcMenus.dialogGuard(player)
        val valid = { waiting && current() }
        BankActions.phone(player, command, valid) { reply ->
            if (valid()) {
                waiting = false
                ArcMenus.openDialog(player, ui.callReply(reply, reaction, retry = { request(player, BankCommand.Read) }) {
                    answer, line -> request(player, answer, line)
                })
            }
        }
    }
}

/** Only an acknowledged answer earns its reaction. A retry always reads the stored visit. */
internal fun BankLayout.callReply(
    reply: BankReply, reaction: String?, retry: () -> Unit, send: (BankCommand.Answer, String) -> Unit,
): PaperDialogScreen {
    val view = when (reply.status) {
        BankStatus.READY, BankStatus.ANSWERED, BankStatus.WRONG_ANSWER -> reply.view
        else -> null
    }
    if (view == null) {
        val message = when (reply.status) {
            BankStatus.STALE -> "Уточним, на чём мы остановились."
            BankStatus.BUSY, BankStatus.PENDING -> "Линия занята. Перезвоните чуть позже."
            else -> "Нет связи с БлокБанком."
        }
        return screen(CALL, TITLE, listOf(prose(text(message, WARN))), listOf(
            button("call_retry", text("Перезвонить", WHITE), 0x10A006) { retry() },
        ))
    }
    val call = view.call
    val accepted = reaction.takeIf { reply.status == BankStatus.ANSWERED }
    if (call == null) {
        if (reply.status == BankStatus.ANSWERED) return callEnd(accepted, demo = false)
        return screen(CALL, TITLE, listOf(prose(text("Сейчас вам никто не звонит."))))
    }
    val wrong = reply.status == BankStatus.WRONG_ANSWER
    return question(call.scene, call.step, call.startedAt, accepted, demo = false, wrong = wrong) { index, line ->
        send(BankCommand.Answer(view.revision, call.step, index), line)
    }
}

internal fun BankLayout.demoCall(scene: Int, seed: Long = Random.nextLong(), show: (PaperDialogScreen) -> Unit) {
    fun ask(step: Int, reaction: String?, wrong: Boolean = false) {
        if (step == BANK_CALL_STEPS) return show(callEnd(reaction, demo = true))
        show(question(scene, step, seed, reaction, demo = true, wrong = wrong) { index, line ->
            if (index == BANK_CALL_WRONG_ANSWER) ask(step, null, wrong = true) else ask(step + 1, line)
        })
    }
    ask(0, null)
}

private fun BankLayout.question(
    scene: Int, step: Int, seed: Long, reaction: String?, demo: Boolean, wrong: Boolean, choose: (Int, String) -> Unit,
): PaperDialogScreen {
    val question = bankCallScripts[scene][step]
    val feedback = if (wrong) text(question.replies[BANK_CALL_WRONG_ANSWER].second, WARN) else reaction?.let { text(it) }
    val lines = buildList {
        add(text("Проверка по 115-ФЗ", GOLD).append(text("  ·  ${step + 1} из $BANK_CALL_STEPS", TIME)))
        add(Component.empty())
        if (feedback != null) {
            add(feedback)
            add(Component.empty())
        }
        add(text("— ${question.line}", WHITE))
    }
    // A resumed question keeps its visible slots. Only the script index goes to the server.
    val order = question.replies.indices.shuffled(Random(seed + step))
    return screen(CALL, if (demo) DEMO_TITLE else TITLE, listOf(panel(*lines.toTypedArray())),
        order.mapIndexed { slot, index ->
            val (caption, line) = question.replies[index]
            button("call_answer_$slot", text(caption, WHITE), 0x10A006, 218) { choose(index, line) }
        })
}

private fun BankLayout.callEnd(reaction: String?, demo: Boolean): PaperDialogScreen {
    val result = if (demo) "Репетиция окончена. Счёт не изменился." else "Проверка пройдена. Счёт доступен."
    val lines = listOfNotNull(reaction?.let { text("— $it", WHITE) }, text(result, GOOD))
    return screen(CALL, if (demo) DEMO_TITLE else TITLE, listOf(panel(*lines.toTypedArray())))
}

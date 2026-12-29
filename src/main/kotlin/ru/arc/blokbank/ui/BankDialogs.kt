package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import org.bukkit.Sound
import org.bukkit.entity.Player
import ru.arc.blokbank.BankActions
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankReply
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogScreen

internal object BankDialogs {
    fun open(player: Player, demo: Boolean = false) {
        ArcMenus.beginDialogFlow(player)
        val visit = BankVisit(player)
        if (demo) visit.demo() else visit.read()
    }
}

/** Core owns visit history, nonce checks and Escape. No account or callback is kept between flows. */
private class BankVisit(private val player: Player) {
    private val ui get() = BankLayout(ArcMenus.dialogDecoration)

    private fun show(screen: PaperDialogScreen, reopen: (() -> Unit)? = null) =
        ArcMenus.openDialog(player, screen, reopen = reopen)

    fun read() = request("home", BankCommand.Read)

    private fun request(key: String, command: BankCommand, answer: String? = null) {
        var waiting = true
        val pending = ui.screen(key, "БлокБанк", listOf(ui.prose(text("Проверяем выписку…"))))
        ArcMenus.openDialog(player, pending, onDismiss = { waiting = false })
        val current = ArcMenus.dialogGuard(player)
        val valid = { waiting && current() }
        BankActions.request(player, command, valid) { reply ->
            if (valid()) {
                waiting = false
                receive(command, reply, answer)
            }
        }
    }

    private fun receive(command: BankCommand, reply: BankReply, answer: String?) {
        val view = reply.view
        if (view != null) {
            when (reply.status) {
                BankStatus.READY -> return home(view, answer?.let { text(it) })
                BankStatus.OPENED -> return home(view, text("Вклад открыт.", GOOD))
                BankStatus.CLOSED -> if (command is BankCommand.Close) {
                    return home(view, text("В кошелёк вернулось ", GOOD).append(coins(command.payoutMinor)))
                }
                BankStatus.CHECK -> return check(view)
                BankStatus.CLEARED -> return close(view, answer)
                else -> Unit
            }
        }
        // Discard the spent confirmation even when the outcome is uncertain. Only a read may be retried.
        show(ui.problem(reply.status, ::read))
    }

    private fun home(view: BankView, notice: Component? = null) {
        show(ui.home(view, notice,
            deposit = {
                when {
                    view.deposit == null -> plans(view)
                    view.checkUntil > System.currentTimeMillis() -> check(view)
                    else -> close(view)
                }
            },
            statement = { show(ui.statement(view)) },
            news = { show(ui.news(view)) },
            event = { story(it, view) },
        ), ::read)
    }

    private fun plans(view: BankView) = show(ui.plans { plan -> amounts(view, plan) })

    private fun amounts(view: BankView, plan: BankPlan) = show(ui.amounts(plan) { amount ->
        show(ui.opening(view, plan, amount) { request("open", it) })
    })

    private fun close(view: BankView, answer: String? = null) {
        if (view.deposit == null) return read()
        show(ui.closing(view, answer) { request("close", it) })
    }

    private fun check(view: BankView) {
        show(ui.story(BankStory.CHECK, waitUntil(view.checkUntil)) { index ->
            request("close", BankCommand.Explain(view.revision, index), BankStory.CHECK.replies[index].second)
        })
    }

    fun demo(result: String? = null) = show(ui.demo(result) { story(it, null) })

    /** Demo has no account snapshot. Even its inspection scene always returns locally. */
    private fun story(scene: BankStory, account: BankView?) {
        if (scene == BankStory.CALL) player.playSound(player.location, Sound.BLOCK_NOTE_BLOCK_BELL, 0.4f, 1.45f)
        val hint = if (account == null) "Репетиция. Монеты не тратятся." else "Операций с монетами не будет."
        show(ui.story(scene, hint) { index ->
            val next = scene.next(index)
            val result = scene.replies[index].second
            when {
                next != null -> story(next, account)
                account == null -> demo(result)
                else -> request("story", BankCommand.Resolve(account.revision), result)
            }
        })
    }
}

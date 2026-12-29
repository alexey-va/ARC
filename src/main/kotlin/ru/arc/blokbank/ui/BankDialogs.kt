package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.arc.blokbank.BankActions
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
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

    private fun request(key: String, command: BankCommand) {
        var waiting = true
        val pending = ui.screen(key, "БлокБанк", listOf(ui.prose(text("Проверяем выписку…"))))
        ArcMenus.openDialog(player, pending, onDismiss = { waiting = false })
        val current = ArcMenus.dialogGuard(player)
        val valid = { waiting && current() }
        BankActions.request(player, command, valid) { reply ->
            if (valid()) {
                waiting = false
                receive(command, reply)
            }
        }
    }

    private fun receive(command: BankCommand, reply: BankReply) {
        val view = reply.view
        if (view != null) {
            when (reply.status) {
                BankStatus.READY -> return home(view)
                BankStatus.OPENED -> return home(view, text("Вклад открыт.", GOOD))
                BankStatus.CLOSED -> if (command is BankCommand.Close) {
                    return home(view, text("В кошелёк вернулось ", GOOD).append(coins(command.payoutMinor)))
                }
                BankStatus.CHECK -> if (command is BankCommand.Close) {
                    view.deposits.singleOrNull { it.id == command.id }?.let { return check(view, it) }
                }
                BankStatus.CLEARED -> if (command is BankCommand.Explain) {
                    view.deposits.singleOrNull { it.id == command.id }?.let {
                        return close(view, it, BankStory.CHECK.replies[command.answer].second)
                    }
                }
                else -> Unit
            }
        }
        // Discard the spent confirmation even when the outcome is uncertain. Only a read may be retried.
        show(ui.problem(reply.status, ::read))
    }

    private fun home(view: BankView, notice: Component? = null) {
        show(ui.home(view, notice,
            open = { show(ui.plans { plan -> amounts(view, plan) }) },
            select = { term ->
                if (term.checkUntil > System.currentTimeMillis()) check(view, term) else close(view, term)
            },
            statement = { show(ui.statement(view)) },
            news = { show(ui.news(view)) },
        ), ::read)
    }

    private fun amounts(view: BankView, plan: BankPlan) = show(ui.amounts(view, plan) { amount ->
        show(ui.opening(view, plan, amount) { request("open", it) })
    })

    private fun close(view: BankView, term: BankDepositView, answer: String? = null) =
        show(ui.closing(view, term, answer) { request("close", it) })

    private fun check(view: BankView, term: BankDepositView) =
        show(ui.inspection(view, term) { request("close", it) })

    /** Demo has no account snapshot. Even the inspection scene always returns locally. */
    fun demo(result: String? = null) {
        show(ui.demo(result) { scene ->
            show(ui.story(scene) { index -> demo(scene.replies[index].second) })
        })
    }
}

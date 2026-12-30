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
                BankStatus.READY, BankStatus.BLOCKED, BankStatus.OVERDUE -> return home(view)
                BankStatus.OPENED -> return home(view, text("Вклад открыт.", GOOD))
                BankStatus.RESIZED -> return home(view, text("Сумма вклада изменена.", GOOD))
                BankStatus.BORROWED -> return home(view, text("Кредит получен.", GOOD))
                BankStatus.REPAID -> return home(view, text("Кредит погашен.", GOOD))
                BankStatus.CLOSED -> if (command is BankCommand.Close) {
                    return home(view, text("В кошелёк вернулось ", GOOD).append(coins(command.payoutMinor)))
                }
                BankStatus.CHECK -> {
                    val id = when (command) {
                        is BankCommand.Close -> command.id
                        is BankCommand.Resize -> command.id
                        else -> null
                    }
                    view.deposits.singleOrNull { it.id == id }?.let { return check(view, it) }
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
            credit = { credit(view) },
            answer = { BankCallDialogs.open(player) },
        ), ::read)
    }

    private fun credit(view: BankView) {
        if (view.loan != null) show(ui.repayment(view) { request("repay", it) })
        else show(ui.loans { amount -> show(ui.borrowing(view, amount) { request("borrow", it) }) })
    }

    private fun amounts(view: BankView, plan: BankPlan) {
        fun confirm(amount: Int) = show(ui.opening(view, plan, amount) { request("open", it) })
        show(ui.amounts(view, plan, custom = {
            show(ui.amountForm(view, plan, null, ::retryAmount, ::confirm))
        }, choose = ::confirm))
    }

    private fun retryAmount(screen: PaperDialogScreen, corrected: () -> PaperDialogScreen) =
        show(screen) { show(corrected()) }

    private fun close(view: BankView, term: BankDepositView, answer: String? = null) =
        show(ui.closing(view, term, answer, resize = {
            show(ui.amountForm(view, term.plan, term, ::retryAmount) { amount ->
                show(ui.resizing(view, term, amount) { request("resize", it) })
            })
        }) { request("close", it) })

    private fun check(view: BankView, term: BankDepositView) =
        show(ui.inspection(view, term) { request("close", it) })

    /** Demo has no account snapshot. Even the inspection scene always returns locally. */
    fun demo(result: String? = null) {
        show(ui.demo(result, call = { BankCallDialogs.open(player, demo = true) }) { scene ->
            show(ui.story(scene) { index -> demo(scene.replies[index].second) })
        })
    }
}

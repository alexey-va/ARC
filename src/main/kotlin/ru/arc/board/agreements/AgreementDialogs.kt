package ru.arc.board.agreements

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.arc.board.agreements.AgreementAction.*
import ru.arc.board.agreements.AgreementResult.*
import ru.arc.board.agreements.agreementText as text
import ru.arc.board.boardText
import ru.arc.gui.ArcMenus
import ru.arc.network.NetworkPlayerName
import java.util.UUID

/** Native visits own navigation. Only AgreementActions can resolve a player, sign or change a contract. */
internal object AgreementDialogs {
    private val ui get() = AgreementDialogLayout(ArcMenus.dialogDecoration)

    fun open(player: Player) {
        ArcMenus.beginDialogFlow(player)
        list(player, null)
    }

    fun openDisputes(player: Player) {
        ArcMenus.beginDialogFlow(player)
        list(player, AgreementFolder.DISPUTES)
    }

    fun openDetail(player: Player, id: UUID) {
        ArcMenus.beginDialogFlow(player)
        detail(player, id)
    }

    fun create(player: Player, contractor: String? = null, terms: String = "", contractorId: UUID? = null) {
        ArcMenus.beginDialogFlow(player)
        val draft = AgreementDraft(contractor.orEmpty(), terms.take(AgreementLimits.MAX_TERMS), contractorId = contractorId)
        val notice = if (terms != draft.terms) text("Текст сокращён. Проверьте условия.", WARN) else null
        when {
            contractor.isNullOrBlank() -> recipient(player, draft, notice = notice)
            NetworkPlayerName.parseOrNull(contractor) == null ->
                recipient(player, draft.copy(contractor = ""), notice = text("Введите ник или выберите игрока.", RED))
            else -> form(player, draft, notice)
        }
    }

    /** A loading visit has just the native footer. Back, Escape, another entry and quit invalidate it. */
    private fun <T> waitFor(
        player: Player, key: String, title: String, message: String,
        request: ((T) -> Unit) -> Unit, finish: (T) -> Unit,
    ) {
        var waiting = true
        val layout = ui
        val loading = layout.screen(key, title, listOf(layout.panel(text(message))))
        ArcMenus.openDialog(player, loading, onDismiss = { waiting = false })
        val isCurrent = ArcMenus.dialogGuard(player)
        request { value ->
            if (waiting && player.isOnline && isCurrent()) {
                waiting = false
                finish(value)
            }
        }
    }

    private fun unavailable(player: Player, key: String, message: Component, retry: (() -> Unit)? = null) {
        val layout = ui
        val buttons = if (retry == null) emptyList() else listOf(
            layout.button("reload", text("Обновить", WHITE), 0xF9072) { retry() },
        )
        ArcMenus.openDialog(player, layout.screen(key, "Мои договоры", listOf(layout.panel(message)), buttons))
    }

    private fun list(player: Player, folder: AgreementFolder?, page: Int = 0) {
        val disputes = folder == AgreementFolder.DISPUTES
        val key = when {
            disputes -> "disputes"
            folder == null -> "home"
            else -> "list"
        }
        if (disputes && !AgreementActions.canArbitrate(player)) return unavailable(player, key, failure(DENIED))
        val reload = { list(player, folder, page) }
        waitFor<List<Agreement>?>(player, key, folder?.title ?: "Мои договоры", "Загружаем договоры…",
            { done -> AgreementActions.list(player, disputes, done) }) { records ->
            val staff = AgreementActions.canArbitrate(player)
            if (disputes && !staff) return@waitFor unavailable(player, key, failure(DENIED))
            if (records == null) return@waitFor unavailable(player, key, failure(UNAVAILABLE), reload)
            val layout = ui
            val screen = if (folder == null) layout.home(player.uniqueId, records, staff,
                choose = { actor, target -> list(actor, target) }, create = { create(it) })
            else layout.catalog(player.uniqueId, records, folder, staff, page, System.currentTimeMillis(),
                choose = ::openDetail, turn = { list(player, folder, it) })
            ArcMenus.openDialog(player, screen, reopen = reload)
        }
    }

    private fun recipient(player: Player, draft: AgreementDraft, page: Int = 0, notice: Component? = null) {
        var saved = draft
        val screen = ui.recipient(draft, AgreementActions.names(player), page, notice, select = { actor, choice ->
            saved = choice
            when {
                NetworkPlayerName.parseOrNull(choice.contractor) == null ->
                    recipient(actor, choice, page, text("Введите ник или выберите игрока.", RED))
                actor.name.equals(choice.contractor, true) -> recipient(actor, choice, page, failure(SELF))
                else -> form(actor, choice)
            }
        }, turn = { actor, typed, target -> recipient(actor, typed, target) })
        ArcMenus.openDialog(player, screen, reopen = { recipient(player, saved, page) })
    }

    private fun form(player: Player, draft: AgreementDraft, notice: Component? = null) {
        // Core restores the visit on Back. Minecraft only supplies the edited fields when an action is pressed.
        var saved = draft
        val screen = ui.form(draft, notice, review = { actor, state ->
            saved = state
            prepare(actor, state)
        }, change = { actor, state ->
            saved = state
            recipient(actor, state.copy(contractorId = null))
        })
        ArcMenus.openDialog(player, screen, reopen = { form(player, saved) })
    }

    private fun prepare(player: Player, draft: AgreementDraft) {
        draft.problem()?.let { return form(player, draft, it) }
        waitFor<AgreementOutcome>(player, "preview", "Проверка договора", "Проверяем условия…", { done ->
            AgreementActions.prepare(player, draft.contractor, draft.terms, checkNotNull(draft.amount),
                checkNotNull(draft.reduction), draft.days, draft.contractorId, done)
        }) { outcome ->
            val a = outcome.agreement
            when {
                outcome.result == SUCCESS && a != null && a.customer.id == player.uniqueId ->
                    card(player, a, draft = draft)
                outcome.result == PLAYER_NOT_FOUND || outcome.result == SELF ->
                    recipient(player, draft, notice = failure(outcome.result))
                else -> form(player, draft, failure(outcome.result))
            }
        }
    }

    private fun detail(player: Player, id: UUID, notice: Component? = null) {
        waitFor<Agreement?>(player, "detail", "Личный договор", "Загружаем договор…",
            { done -> AgreementActions.detail(player, id, done) }) { a ->
            if (a == null || a.id != id) unavailable(player, "detail", failure(DENIED)) { detail(player, id) }
            else card(player, a, notice = notice)
        }
    }

    private fun card(player: Player, a: Agreement, draft: AgreementDraft? = null, notice: Component? = null) {
        val staff = AgreementActions.canArbitrate(player)
        if (!a.visibleTo(player.uniqueId, staff)) return unavailable(player, "detail", failure(DENIED))
        val screen = ui.card(a, player.uniqueId, staff, System.currentTimeMillis(), draft != null, notice,
            parchment = { actor -> parchment(actor, a, draft) },
            choose = { actor, action ->
                when (action) {
                    AWARD, RETURN, SPLIT -> judgment(actor, a, JudgmentDraft.start(a, action))
                    else -> confirm(actor, a, action, draft)
                }
            },
            refresh = { detail(it, a.id) })
        val reopen = if (draft != null) null else ({ detail(player, a.id) })
        ArcMenus.openDialog(player, screen, reopen = reopen)
    }

    private fun parchment(player: Player, a: Agreement, draft: AgreementDraft?) {
        AgreementActions.sign(player, a) { outcome ->
            // The scene owns success feedback. Never cover another menu opened while the sheet was in the world.
            if (outcome.result == SUCCESS || !player.isOnline || ArcMenus.hasCurrentDialog(player)) return@sign
            ArcMenus.beginDialogFlow(player)
            if (outcome.result == UNAVAILABLE || outcome.result == CANCELLED) {
                val hint = if (outcome.result == CANCELLED) text("Вы вернулись к условиям без подписи.", WARN)
                else text("Подписание прервано. Положите договор снова или подпишите в меню.", WARN)
                if (draft == null) detail(player, a.id, hint) else card(player, a, draft, hint)
            } else after(player, a, draft, outcome)
        }
    }

    private fun confirm(
        player: Player, a: Agreement, action: AgreementAction, draft: AgreementDraft?,
        reason: String = "", notice: Component? = null,
    ) {
        val viewer = player.uniqueId
        val staff = AgreementActions.canArbitrate(player)
        if (!a.visibleTo(viewer, staff) || (draft == null && action !in a.actions(viewer, staff))) {
            return unavailable(player, "detail", failure(DENIED))
        }
        val screen = ui.confirmation(a, viewer, action, reason, notice) { actor, explanation ->
            if (action == DISPUTE && boardText(explanation, AgreementLimits.MAX_TERMS) == null) {
                confirm(actor, a, action, draft, explanation, text("Опишите причину спора одной строкой.", RED))
                return@confirmation
            }
            waitFor<AgreementOutcome>(actor, "confirm", "Личный договор", "Проверяем договор…", { done ->
                if (action == SIGN) AgreementActions.signInMenu(actor, a, done)
                else AgreementActions.act(actor, a, action, explanation, done)
            }) { outcome ->
                if (action == DISPUTE && outcome.result in listOf(INVALID, MODERATION_REJECTED)) {
                    confirm(actor, a, action, draft, explanation, failure(outcome.result))
                } else after(actor, a, draft, outcome)
            }
        }
        ArcMenus.openDialog(player, screen)
    }

    private fun mayJudge(player: Player, a: Agreement, action: AgreementAction) =
        !a.involves(player.uniqueId) && action in a.actions(player.uniqueId, AgreementActions.canArbitrate(player))

    private fun judgment(player: Player, a: Agreement, draft: JudgmentDraft, notice: Component? = null) {
        if (!mayJudge(player, a, draft.action)) return unavailable(player, "detail", failure(DENIED))
        var saved = draft
        val screen = ui.judgment(a, draft, notice) review@{ actor, typed ->
            if (!mayJudge(actor, a, typed.action)) return@review unavailable(actor, "detail", failure(DENIED))
            saved = typed
            typed.problem(a)?.let { return@review judgment(actor, a, typed, it) }
            val amount = checkNotNull(typed.workerAmount(a))
            val reason = checkNotNull(boardText(typed.reason, AgreementLimits.MAX_TERMS))
            val check = ui.confirmJudgment(a, amount, reason) { judge ->
                if (!mayJudge(judge, a, typed.action)) return@confirmJudgment unavailable(judge, "detail", failure(DENIED))
                waitFor<AgreementOutcome>(judge, "verdict", "Решение судьи", "Сохраняем решение…", { done ->
                    AgreementActions.judge(judge, a, typed.action, amount, reason, done)
                }) { outcome ->
                    when (outcome.result) {
                        SUCCESS -> list(judge, AgreementFolder.DISPUTES)
                        INVALID, MODERATION_REJECTED, BUSY, UNAVAILABLE -> judgment(judge, a, typed, failure(outcome.result))
                        else -> detail(judge, a.id, failure(outcome.result))
                    }
                }
            }
            ArcMenus.openDialog(actor, check)
        }
        ArcMenus.openDialog(player, screen, reopen = { judgment(player, a, saved) })
    }

    private fun after(
        player: Player, shown: Agreement, draft: AgreementDraft?, outcome: AgreementOutcome,
    ) {
        val current = outcome.agreement
        val notice = if (outcome.result == SUCCESS) null else failure(outcome.result)
        when {
            outcome.result == REVIEW -> {
                // A lost receipt can mean money already moved. Do not retain a reusable signing confirmation.
                ArcMenus.beginDialogFlow(player)
                unavailable(player, "detail", failure(REVIEW)) { detail(player, shown.id) }
            }
            draft != null && (outcome.result == PLAYER_NOT_FOUND || outcome.result == SELF) ->
                recipient(player, draft, notice = notice)
            draft != null && outcome.result != SUCCESS -> form(player, draft, notice)
            else -> {
                // Successful first signature consumes the editor, including its preview and confirmation.
                if (draft != null) ArcMenus.beginDialogFlow(player)
                if (current != null && current.id == shown.id) card(player, current, notice = notice)
                else detail(player, shown.id, notice)
            }
        }
    }

    private fun failure(result: AgreementResult): Component = text(when (result) {
        INVALID -> "Проверьте условия, сумму и срок."
        PLAYER_NOT_FOUND -> "Игрок недоступен. Проверьте точный ник."
        SELF -> "Выберите другого игрока."
        STALE -> "Договор изменился. Проверьте условия ещё раз."
        DENIED -> "Договор недоступен."
        INSUFFICIENT_FUNDS -> "В кошельке недостаточно монет для резерва."
        BUSY -> "Другая операция ещё идёт. Обновите договор позже."
        REVIEW -> "Перевод на сверке. Не повторяйте операцию."
        SUCCESS, UNAVAILABLE -> "Сейчас договоры недоступны. Попробуйте позже."
        CANCELLED -> "Подписание отменено."
        LIMIT -> "Проверьте активные договоры. Можно открыть до ${AgreementLimits.MAX_OPEN} и отправить по одному предложению каждому игроку."
        MODERATION_REJECTED -> "Модерация отклонила текст. Измените формулировку."
    }, if (result == CANCELLED || result == REVIEW) WARN else RED)
}

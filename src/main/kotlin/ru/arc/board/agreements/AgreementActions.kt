package ru.arc.board.agreements

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.board.BoardManager
import ru.arc.board.agreements.AgreementResult.*
import ru.arc.board.boardText
import ru.arc.board.signing.ParchmentPlacement
import ru.arc.board.signing.SigningSheet
import ru.arc.board.signing.offerAnnouncement
import ru.arc.gui.ArcMenus
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.cmi.effective
import ru.arc.network.NetworkPlayerName
import ru.arc.util.Logging
import ru.arc.xserver.CmiLauncherPrivateMessagePolicy
import ru.arc.xserver.announcements.AnnounceManager
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Player, visibility and permission checks always run on Paper. The book receives detached values. */
internal object AgreementActions {
    private val unavailable = AgreementOutcome(UNAVAILABLE)
    private val busy = AgreementOutcome(BUSY)

    fun canArbitrate(player: Player) = player.hasPermission("arc.admin") && player.hasPermission("arc.board")

    fun list(player: Player, disputes: Boolean = false, done: (List<Agreement>?) -> Unit) {
        val runtime = BoardManager.runtime ?: return done(null)
        val actor = player.uniqueId
        if (disputes && !canArbitrate(player)) return done(null)
        runtime.request(player, null, null, { rows: List<Agreement>? ->
            done(if (disputes && !canArbitrate(player)) null else rows)
        }, readOnly = true) { agreements.list(actor, disputes) }
    }

    fun detail(player: Player, id: UUID, done: (Agreement?) -> Unit) {
        val runtime = BoardManager.runtime ?: return done(null)
        val actor = player.uniqueId
        val staff = canArbitrate(player)
        runtime.request(player, null, null, { row: Agreement? ->
            done(row?.takeIf { it.visibleTo(actor, canArbitrate(player)) })
        }, readOnly = true) { agreements.detail(id, actor, staff) }
    }

    fun names(player: Player): List<String> = Bukkit.getOnlinePlayers().asSequence()
        .filter { localContact(player, it) }.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER).toList()

    private fun ignores(first: UUID, second: UUID) =
        HookRegistry.ignoreVisibility?.ignoresChat(first, second) == true ||
            ARC.instance.ignoreMirror?.current(first)?.effective(second)?.chat == true

    private fun localContact(player: Player, target: Player): Boolean {
        if (target.uniqueId == player.uniqueId || !target.isOnline || !player.canSee(target) ||
            !target.canSee(player) || target.hasMetadata("NPC") || !target.hasPermission("arc.board") ||
            ignores(player.uniqueId, target.uniqueId) || ignores(target.uniqueId, player.uniqueId)) return false
        val cmi = Bukkit.getPluginManager().getPlugin("CMI") ?: return true
        return runCatching { CmiLauncherPrivateMessagePolicy.permits(cmi, target.uniqueId, player.uniqueId) }
            .getOrDefault(false)
    }

    /** Do not expose the unfiltered proxy roster. A public advertisement can also be answered across backends. */
    private fun recipient(player: Player, name: String): Party? {
        val exact = NetworkPlayerName.parseOrNull(name.trim())?.value ?: return null
        val local = Bukkit.getPlayerExact(exact)
        if (local != null) return if (localContact(player, local)) Party(local.uniqueId, local.name) else null
        val author = BoardManager.entries().asSequence().filter { it.playerName.equals(exact, true) }
            .map { Party(it.playerUuid, it.playerName) }.distinctBy { it.id }.singleOrNull() ?: return null
        if (author.id == player.uniqueId || ignores(player.uniqueId, author.id) || ignores(author.id, player.uniqueId)) return null
        return author
    }

    fun prepare(
        player: Player, contractor: String, terms: String, payment: Int, penalty: Int, days: Int,
        expectedContractor: UUID?,
        done: (AgreementOutcome) -> Unit,
    ) {
        if (BoardManager.runtime?.current(player) != true) return done(unavailable)
        if (player.name.equals(contractor.trim(), ignoreCase = true)) return done(AgreementOutcome(SELF))
        val clean = boardText(terms, AgreementLimits.MAX_TERMS) ?: return done(AgreementOutcome(INVALID))
        if (!AgreementLimits.valid(payment, penalty, days)) return done(AgreementOutcome(INVALID))
        val other = recipient(player, contractor) ?: return done(AgreementOutcome(PLAYER_NOT_FOUND))
        if (expectedContractor != null && other.id != expectedContractor) return done(AgreementOutcome(PLAYER_NOT_FOUND))
        val proposal = Agreement(UUID.randomUUID(), 0, Party(player.uniqueId, player.name), other, clean,
            payment, penalty, days, System.currentTimeMillis())
        done(AgreementOutcome(SUCCESS, proposal))
    }

    fun sign(player: Player, agreement: Agreement, done: (AgreementOutcome) -> Unit) {
        ArcMenus.closeDialog(player)
        val runtime = BoardManager.runtime ?: return done(unavailable)
        val actor = player.uniqueId
        if (!runtime.current(player) || !agreement.maySign(actor)) return done(AgreementOutcome(DENIED))
        var result = unavailable
        val opened = runtime.signing.value.open(player, agreement.sheet(),
            onCancel = { done(AgreementOutcome(CANCELLED)) },
            onUnavailable = { done(unavailable) },
            onFinish = { done(result) },
        ) { placement ->
            val submitted = CompletableFuture<Boolean>()
            submit(player, agreement, placement) { outcome ->
                result = outcome
                submitted.complete(outcome.result == SUCCESS)
            }
            submitted
        }
        if (!opened) done(unavailable)
    }

    private fun Agreement.maySign(actor: UUID) =
        (revision == 0L && phase == AgreementPhase.FUNDING && actor == customer.id) ||
            (actor == contractor.id && AgreementAction.SIGN in actions(actor))

    fun signInMenu(player: Player, agreement: Agreement, done: (AgreementOutcome) -> Unit) =
        submit(player, agreement, null, done)

    private fun submit(player: Player, agreement: Agreement, placement: ParchmentPlacement?, done: (AgreementOutcome) -> Unit) {
        val runtime = BoardManager.runtime ?: return done(unavailable)
        val actor = player.uniqueId
        if (!agreement.maySign(actor)) return done(AgreementOutcome(DENIED))
        if (agreement.phase == AgreementPhase.OFFER) return perform(player, agreement, AgreementAction.SIGN, "", done)
        fun valid() = runtime.current(player) && recipient(player, agreement.contractor.name) == agreement.contractor
        if (!valid()) return done(AgreementOutcome(PLAYER_NOT_FOUND))
        val world = player.world
        val notify = notifyAfter(actor)
        runtime.request(player, busy, unavailable, done, afterCommit = { outcome ->
            notify(outcome)
            if (placement != null && outcome.result == SUCCESS && outcome.agreement != null) {
                try {
                    runtime.signing.value.invitations.offer(outcome.agreement, world, placement)
                } catch (failure: Exception) {
                    Logging.warn("Agreement invitation unavailable cause={}", failure.javaClass.simpleName)
                }
            }
        }) {
            agreements.fund(agreement, actor, ::valid)
        }
    }

    fun act(
        player: Player, agreement: Agreement, action: AgreementAction, reason: String = "",
        done: (AgreementOutcome) -> Unit,
    ) {
        if (action == AgreementAction.SIGN || action !in agreement.actions(player.uniqueId))
            return done(AgreementOutcome(DENIED))
        perform(player, agreement, action, reason, done)
    }

    private fun perform(
        player: Player, agreement: Agreement, action: AgreementAction, reason: String, done: (AgreementOutcome) -> Unit,
    ) {
        val runtime = BoardManager.runtime ?: return done(unavailable)
        val actor = player.uniqueId
        val notify = if (action == AgreementAction.CLAIM) ({ _: AgreementOutcome -> Unit }) else notifyAfter(actor)
        runtime.request(player, busy, unavailable, done, afterCommit = notify) {
            agreements.act(agreement, actor, false, action, reason,
                stillPresent = { main { current(player) } }, valid = { current(player) })
        }
    }

    fun judge(
        player: Player, agreement: Agreement, action: AgreementAction, amountForWorker: Int, reason: String,
        done: (AgreementOutcome) -> Unit,
    ) {
        val runtime = BoardManager.runtime ?: return done(unavailable)
        val judge = Party(player.uniqueId, player.name)
        if (!canArbitrate(player) || agreement.involves(judge.id)) return done(AgreementOutcome(DENIED))
        runtime.request(player, busy, unavailable, done, afterCommit = notifyAfter(judge.id)) {
            agreements.judge(agreement, judge, action, amountForWorker, reason) {
                main { current(player) && canArbitrate(player) }
            }
        }
    }

    /** Never send terms, disputes or verdicts to the broadcast channel. */
    private fun notifyAfter(actor: UUID): (AgreementOutcome) -> Unit = { outcome ->
        val a = outcome.agreement
        if (outcome.result == SUCCESS && a != null) {
            if (a.phase != AgreementPhase.OFFER) {
                BoardManager.runtime?.signing?.takeIf { it.isInitialized() }?.value?.invitations?.remove(a.contractor.id, a.id)
            }
            val message = when {
                a.judgedPayment != null -> "Судья вынес решение по договору."
                a.phase == AgreementPhase.OFFER -> null
                a.phase == AgreementPhase.ACTIVE -> "Договор подписан. Срок начался."
                a.phase == AgreementPhase.SUBMITTED -> "Работа сдана. Проверьте результат."
                a.phase == AgreementPhase.DISPUTED -> "Открыт спор. Сумма заморожена до решения судьи."
                a.phase == AgreementPhase.SETTLED -> "Работа принята. Доступна выплата."
                else -> "Договор отменён."
            }
            for (id in listOf(a.customer.id, a.contractor.id)) {
                if (id == actor) continue
                if (a.phase == AgreementPhase.OFFER && (id != a.contractor.id || !a.visibleTo(id, false))) continue
                try {
                    val notice = if (message == null) offerAnnouncement(a.id) else
                        "<gold>Договоры <dark_gray>· <white>$message <click:run_command:'/arc board deal ${a.id}'><aqua>[Открыть]</aqua></click>"
                    AnnounceManager.sendMessageGlobally(id, notice)
                } catch (failure: Exception) {
                    Logging.warn("Agreement notification failed agreement={} cause={}", a.id, failure.javaClass.simpleName)
                }
            }
        }
    }
}

internal fun Agreement.sheet(): SigningSheet {
    val unit = when {
        days in 11..14 -> "дней"
        days % 10 == 1 -> "день"
        days % 10 in 2..4 -> "дня"
        else -> "дней"
    }
    fun coins(number: Int) = number.toString().reversed().chunked(3).joinToString(" ").reversed()
    return SigningSheet(customer.name, contractor.name, terms, coins(payment), coins(penalty), "$days $unit с подписания",
        signerIsCustomer = phase == AgreementPhase.FUNDING, otherSigned = phase == AgreementPhase.OFFER)
}

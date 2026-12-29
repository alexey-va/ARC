package ru.arc.board

import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import ru.arc.blokbank.BankBook
import ru.arc.board.agreements.AgreementBook
import ru.arc.commands.arc.isLocalConsole
import ru.arc.util.Logging
import java.util.UUID
import java.util.concurrent.TimeUnit

/** An operator attests a provider result from independent evidence. These paths never call the wallet. */
internal class BoardReconciliation(
    private val notices: BoardNotices,
    private val agreements: AgreementBook,
    private val bank: BankBook? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    internal data class Resolution(
        val subject: String, val id: UUID, val operation: UUID, val applied: Boolean, val reference: String,
    )
    private data class Case(val subject: String, val id: UUID, val attempt: BoardReceipt)

    suspend fun report(page: Int = 1): List<String> {
        val now = clock()
        val ads = notices.records.rows().values
        val deals = agreements.records.rows().values
        val bankCases = bank?.records?.rows()?.values.orEmpty().mapNotNull { account ->
            account.pending?.let { Case("blokbank", account.id, it) }
        }
        val pending = (bankCases + ads.mapNotNull { n -> n.pending?.let { Case("notice", n.id, it.receipt) } } +
            deals.mapNotNull { d -> d.pending?.let { Case("agreement", d.id, it) } }).sortedBy { it.attempt.startedAt }
        return buildList {
            add("board notices=${ads.count { it.entry?.isExpired(now) == false }} agreements=${deals.size} " +
                "pending=${pending.size} page=$page pages=${((pending.size + PAGE - 1) / PAGE).coerceAtLeast(1)}")
            for ((subject, id, a) in pending.drop((page - 1) * PAGE).take(PAGE)) {
                add("subject=$subject id=$id operation=${a.operation} kind=${a.kind} account=${a.account} " +
                    "amountMinor=${a.amountMinor} opening=${a.openingBalance ?: "unknown"} afterMinor=${a.afterMinor ?: "unknown"} " +
                    "started=${a.startedAt} state=${a.state} review=${a.needsReview(now)}")
            }
            if (pending.isNotEmpty()) add("Сверьте операцию с независимым журналом. Текущий баланс не доказывает результат.")
        }
    }

    suspend fun apply(resolution: Resolution): Boolean {
        val now = clock()
        val (subject, id, operation, applied, reference) = resolution
        if (!proof.matches(reference)) return false
        fun allowed(a: BoardReceipt) = a.operation == operation && a.needsReview(now) &&
            now - a.startedAt >= TimeUnit.MINUTES.toMillis(2) && (!applied || a.openingBalance != null)
        fun attested(a: BoardReceipt) = if (applied) a.copy(state = ReceiptState.CONFIRMED, code = "manual:$reference") else null
        val changed = when (subject) {
            "notice" -> {
                val n = notices.records.read(id) ?: return false
                val attempt = n.pending?.receipt?.takeIf(::allowed) ?: return false
                notices.records.change(n, n.finish(attested(attempt), now))
            }
            "agreement" -> {
                val a = agreements.records.read(id) ?: return false
                val attempt = a.pending?.takeIf(::allowed) ?: return false
                agreements.records.change(a, a.finishTransfer(attempt, attested(attempt), now))
            }
            "blokbank" -> {
                val store = bank?.records ?: return false
                val account = store.read(id) ?: return false
                val attempt = account.pending?.takeIf(::allowed) ?: return false
                store.change(account, account.settled(attested(attempt)))
            }
            else -> false
        }
        if (changed) {
            Logging.info("Local console attested board transfer subject={} id={} operation={} applied={} proof={}",
                subject, id, operation, applied, reference)
            if (subject == "notice") runCatching { notices.refresh() }
        }
        return changed
    }

    companion object {
        private const val PAGE = 10
        private val proof = Regex("[A-Za-z0-9][A-Za-z0-9._-]{2,63}")

        fun inspect(sender: CommandSender, args: List<String>): Boolean {
            if (!sender.isLocalConsole()) return false
            val page = if (args.isEmpty()) 1 else args.singleOrNull()?.toIntOrNull()?.takeIf { it in 1..100_000 }
            if (page == null) sender.sendMessage(Component.text("/arc debug board [страница]"))
            else run(sender) { report(page) }
            return true
        }

        fun resolve(sender: CommandSender, args: List<String>): Boolean {
            if (!sender.isLocalConsole()) return false
            val r = parse(args)
            if (r == null) {
                sender.sendMessage(Component.text("/arc admin board-payment <notice|agreement|blokbank> <id> <operation> <applied|not-applied> <proof-id>"))
                return true
            }
            run(sender) {
                listOf(if (apply(r)) "Результат сверки записан. Повторного перевода нет."
                    else "Запись не изменена. Проверьте номер операции и её состояние через /arc debug board.")
            }
            return true
        }

        internal fun parse(args: List<String>): Resolution? {
            if (args.size != 5 || args[0] !in setOf("notice", "agreement", "blokbank") || !proof.matches(args[4])) return null
            val applied = when (args[3]) {
                "applied" -> true
                "not-applied" -> false
                else -> return null
            }
            fun id(value: String) = runCatching { UUID.fromString(value) }.getOrNull()?.takeIf { it.toString() == value }
            return Resolution(args[0], id(args[1]) ?: return null, id(args[2]) ?: return null, applied, args[4])
        }

        private fun run(sender: CommandSender, work: suspend BoardReconciliation.() -> List<String>) {
            val runtime = BoardManager.runtime
            if (runtime == null) sender.sendMessage(Component.text("board=unavailable"))
            else runtime.console({ lines -> lines.forEach { sender.sendMessage(Component.text(it)) } }, work)
        }
    }
}

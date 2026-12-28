package ru.arc.board

import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.bukkit.boss.BarColor
import ru.arc.board.money.BoardTransfer
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferStatus
import ru.arc.config.BoardConfig
import ru.arc.redis.RedisOperations
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import ru.arc.util.Common
import ru.arc.util.Logging
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class BoardResult {
    SUCCESS, STALE, DENIED, INVALID, MODERATION_REJECTED, MODERATION_UNAVAILABLE, UNAVAILABLE, INSUFFICIENT_FUNDS,
    BUSY, REVIEW, ALREADY_APPLIED, UNCHANGED,
}

internal data class BoardDraft(
    val title: String, val text: String, val type: BoardEntryType, val color: BarColor, val icon: ItemIcon,
) {
    fun matches(entry: BoardEntryData): Boolean = entry.title == title && entry.text == text &&
        entry.color == color && entry.type == type && entry.icon == icon

    fun validated(titleLimit: Int): BoardDraft? {
        val headline = boardText(title, titleLimit.coerceIn(1, 80)) ?: return null
        val body = boardText(text, 200, optional = true) ?: return null
        return copy(title = headline, text = body)
    }
}

internal data class BoardQuote(
    val costMinor: Long,
    val lifetimeSeconds: Int,
    val allowed: Boolean,
    val unlockRank: String,
    val original: BoardEntryData? = null,
    val operation: UUID = UUID.randomUUID(),
    val issuedAt: Long = System.currentTimeMillis(),
)

internal data class PendingNotice(val proposed: BoardEntryData, val receipt: BoardReceipt)

/**
 * The old entry remains public until the edit and the receipt can be committed
 * together. An unsigned, new advertisement is never displayed or announced.
 */
internal data class Notice(
    val id: UUID,
    val entry: BoardEntryData? = null,
    val pending: PendingNotice? = null,
    val lastPayment: BoardReceipt? = null,
    val removedAt: Long = 0,
) {
    fun validate() {
        requireNotNull(id)
        require(removedAt >= 0)
        require(if (removedAt > 0) entry == null && pending == null else entry != null || pending != null)
        entry?.validateEntry(id)
        pending?.let {
            it.proposed.validateEntry(id)
            require(it.proposed.revision == (entry?.revision ?: 0L) + 1L)
            require(entry == null || entry.playerUuid == it.proposed.playerUuid && entry.timestamp == it.proposed.timestamp)
            require(!it.receipt.confirmed && it.receipt.amountMinor < 0)
            it.receipt.validate(BoardTransfer.AD, it.receipt.account, it.receipt.amountMinor)
        }
        lastPayment?.let {
            require(it.confirmed && it.amountMinor < 0)
            it.validate(BoardTransfer.AD, it.account, it.amountMinor)
        }
    }

    fun finish(receipt: BoardReceipt?, now: Long): Notice? {
        val order = checkNotNull(pending)
        return when {
            receipt == null -> if (entry == null) null else copy(pending = null)
            !receipt.confirmed -> copy(pending = order.copy(receipt = receipt))
            else -> {
                val published = if (entry == null) order.proposed.copy(timestamp = now) else order.proposed
                copy(entry = published, pending = null, lastPayment = receipt)
            }
        }
    }
}

private fun BoardEntryData.validateEntry(id: UUID) {
    require(entryUuid == id && timestamp > 0 && lastShown >= 0 && revision >= 0 && playerName.length in 1..32)
    requireNotNull(playerUuid)
    requireNotNull(type)
    requireNotNull(color)
    requireNotNull(icon.material)
    require(title.length <= 256 && text.length <= 4096)
    require(reviewedReports in 0..reports.size)
    require(listOf(positiveRatings, negativeRatings, reports).all { set -> set.all { it.length in 1..64 } })
}

private val entryFields = setOf("entryUuid", "playerUuid", "playerName", "type", "text", "title", "icon", "color",
    "timestamp", "lastShown", "positiveRatings", "negativeRatings", "reports")
private val entryShape = JsonObjectContract(entryFields + setOf("revision", "reviewedReports"), entryFields)
private val entryBounds = JsonResourceBounds(maxCharacters = 262144, maxDepth = 6, maxStringCharacters = 4096)
private val legacyCodec = BoundedJsonCodec(Common.gson, BoardEntryData::class.java, entryShape, entryBounds) {
    it.validateEntry(it.entryUuid)
}
private val noticeCodec = BoundedJsonCodec(
    Common.gson,
    Notice::class.java,
    JsonObjectContract(
        allowedFields = setOf("id", "entry", "pending", "lastPayment", "removedAt"),
        requiredFields = setOf("id", "removedAt"),
        fieldContracts = mapOf(
            "entry" to entryShape,
            "pending" to JsonObjectContract(setOf("proposed", "receipt"), fieldContracts = mapOf("proposed" to entryShape, "receipt" to receiptFields)),
            "lastPayment" to receiptFields,
        ),
    ),
    entryBounds,
    Notice::validate,
)

internal const val NOTICES_KEY = "arc.board.notices.v2"

/** Legacy arc.board is read-only here: an older backend's delayed batch cannot erase a paid revision. */
internal class BoardNotices(
    private val redis: RedisOperations,
    private val wallet: BoardWallet,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    internal val records = BoardRecords(redis, NOTICES_KEY, noticeCodec, Notice::id)
    private val refreshLock = Mutex()
    @Volatile private var view = emptyMap<UUID, Notice>()
    @Volatile private var legacyInvalid = 0

    fun entries(): List<BoardEntryData> = view.values.mapNotNull { it.entry?.takeUnless { row -> row.isExpired(clock()) }?.snapshot() }
    fun get(id: UUID): BoardEntryData? = view[id]?.entry?.takeUnless { it.isExpired(clock()) }?.snapshot()
    fun pending() = view.values.mapNotNull { it.pending?.receipt }
    fun nextForRotation(): BoardEntryData? =
        selectNextAnnounceEntry(view.values.mapNotNull { row -> row.entry?.takeIf { row.pending == null } })?.snapshot()

    /** Serialize local snapshot installation with refresh, never with a payment or a native callback. */
    suspend fun refresh() = refreshLock.withLock {
        val occupied = mutableSetOf<String>()
        val now = clock()
        val all = records.rows(occupied).filterValues { it.pending != null || it.entry?.isExpired(now) == false }.toMutableMap()
        val legacy = redis.loadMap("arc.board").orTimeout(6, TimeUnit.SECONDS).await()
        var invalid = 0
        for ((key, raw) in legacy) {
            if (raw.isBlank() || key in occupied) continue
            try {
                val entry = legacyCodec.decode(raw)
                require(entry.id() == key)
                if (!entry.isExpired(now)) all[entry.entryUuid] = Notice(entry.entryUuid, entry)
            } catch (_: RuntimeException) {
                invalid++
            }
        }
        if (invalid > 0 && invalid != legacyInvalid) Logging.warn("Board isolated {} invalid legacy entries", invalid)
        legacyInvalid = invalid
        view = all
    }

    private suspend fun refreshOne(id: UUID) = refreshLock.withLock {
        val current = records.read(id)
        view = if (current == null || current.pending == null && current.entry?.isExpired(clock()) != false) view - id
            else view + (id to current)
    }

    /** A legacy snapshot is adopted only while the field is still absent. */
    private suspend fun current(id: UUID): Notice? {
        records.read(id)?.let { return it }
        val raw = redis.loadMapEntries("arc.board", id.toString()).orTimeout(5, TimeUnit.SECONDS).await().single()
        if (raw.isNullOrBlank()) return null
        val entry = legacyCodec.decode(raw)
        require(id == entry.entryUuid)
        if (entry.isExpired(clock())) return null
        val adopted = Notice(id, entry)
        return if (records.change(null, adopted)) adopted else records.read(id)
    }

    private fun matches(shown: BoardEntryData, current: BoardEntryData?): Boolean =
        current != null && !current.isExpired(clock()) && current.revision == shown.revision &&
            current.playerUuid == shown.playerUuid && current.timestamp == shown.timestamp &&
            shown.title == current.title && shown.text == current.text && shown.type == current.type &&
            shown.color == current.color && shown.icon == current.icon

    suspend fun buy(actor: UUID, name: String, draft: BoardDraft, quote: BoardQuote, valid: () -> Boolean): BoardResult {
        val original = quote.original
        val id = original?.entryUuid ?: quote.operation
        val now = clock()
        if (quote.costMinor <= 0 || !quote.allowed || now < quote.issuedAt || now - quote.issuedAt > 600_000) return BoardResult.STALE
        val before = current(id)
        if (before?.pending != null) return BoardResult.REVIEW
        if (original == null && before != null || original != null && !matches(original, before?.entry)) return BoardResult.STALE
        if (original != null && draft.matches(original)) return BoardResult.UNCHANGED
        if (records.rows().values.any { it.pending?.receipt?.account == actor }) return BoardResult.REVIEW
        val entry = before?.entry
        val proposed = entry?.copy(
            title = draft.title, text = draft.text, type = draft.type, color = draft.color, icon = draft.icon, revision = entry.revision + 1,
        ) ?: BoardEntryData(id, actor, name, draft.type, draft.text, draft.title, draft.icon, draft.color, now, revision = 1)
        val attempt = BoardReceipt(quote.operation, actor, BoardTransfer.AD, -quote.costMinor, now)
        val intent = (before ?: Notice(id)).copy(pending = PendingNotice(proposed, attempt))
        try {
            if (!records.begin(before, intent)) return BoardResult.STALE
            var calling = intent
            val evidence = wallet.executeOnce(attempt, valid) { receipt ->
                val saved = intent.copy(pending = PendingNotice(proposed, receipt))
                records.begin(intent, saved).also { if (it) calling = saved }
            }
            val final = calling.finish(checkNotNull(calling.pending).receipt.finish(evidence), clock())
            if (records.finish(calling, final)) {
                refreshAfterCommit(id, final)
                return when (evidence.status) {
                    TransferStatus.CONFIRMED -> BoardResult.SUCCESS
                    TransferStatus.REJECTED -> BoardResult.UNAVAILABLE
                    TransferStatus.INSUFFICIENT -> BoardResult.INSUFFICIENT_FUNDS
                    TransferStatus.UNKNOWN -> BoardResult.REVIEW
                }
            }
        } catch (_: Exception) {
            // Recover from the saved intent instead of repeating an uncertain debit.
        }
        Logging.warn("Board payment requires reconciliation notice={} operation={}", id, attempt.operation)
        return BoardResult.REVIEW
    }

    suspend fun remove(shown: BoardEntryData): BoardResult = update(shown) {
        it.copy(entry = null, removedAt = clock())
    }

    /** A cache refresh failure cannot undo an already confirmed charge. Keep newer local revisions if present. */
    private suspend fun refreshAfterCommit(id: UUID, committed: Notice?) {
        try {
            refreshOne(id)
        } catch (failure: Exception) {
            Logging.warn("Board cache refresh deferred after commit notice={} cause={}", id, failure.javaClass.simpleName)
            refreshLock.withLock {
                val previous = view[id]
                if (committed != null && committed.removedAt > 0) view = view - id
                else if (committed != null && (previous?.removedAt ?: 0L) == 0L &&
                    (previous?.entry?.revision ?: -1L) <= (committed.entry?.revision ?: -1L)
                ) view = view + (id to committed)
            }
        }
    }

    suspend fun rate(shown: BoardEntryData, name: String, rating: Int): BoardResult = update(shown) {
        val copy = checkNotNull(it.entry).snapshot()
        val changed = if (rating == 0) copy.tryReport(name) else copy.tryRate(name, rating)
        if (changed == BoardActionResult.APPLIED) it.copy(entry = copy) else null
    }

    /** Reports are append-only. Close just the ones on screen, even if a new report raced the click. */
    suspend fun dismissReports(shown: BoardEntryData, moderator: String): BoardResult = update(shown) { notice ->
        val current = checkNotNull(notice.entry)
        if (moderator in current.reports || shown.reports.size <= current.reviewedReports ||
            !current.reports.containsAll(shown.reports)) null
        else notice.copy(entry = current.copy(reviewedReports = shown.reports.size))
    }

    suspend fun markShown(shown: BoardEntryData, now: Long): Boolean =
        update(shown) { notice ->
            val entry = checkNotNull(notice.entry)
            if (entry.lastShown == shown.lastShown) notice.copy(entry = entry.copy(lastShown = now)) else null
        } == BoardResult.SUCCESS

    private suspend fun update(shown: BoardEntryData, change: (Notice) -> Notice?): BoardResult {
        val id = shown.entryUuid
        repeat(3) {
            val current = current(id) ?: return BoardResult.STALE
            if (current.pending != null) return BoardResult.BUSY
            if (!matches(shown, current.entry)) return BoardResult.STALE
            val next = change(current) ?: return BoardResult.ALREADY_APPLIED
            if (records.change(current, next)) {
                refreshAfterCommit(id, next)
                return BoardResult.SUCCESS
            }
        }
        return BoardResult.STALE
    }

    suspend fun clean(now: Long) {
        for (notice in records.rows().values) {
            if (notice.pending != null) continue
            // A tombstone shadows an older still-live row throughout a rolling update.
            if (now - maxOf(notice.removedAt, notice.entry?.timestamp ?: 0L) >
                maxOf(TimeUnit.DAYS.toMillis(30), BoardConfig.secondsLifetime * 1000L)
            ) records.change(notice, null)
        }
    }
}

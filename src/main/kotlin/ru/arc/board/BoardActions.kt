package ru.arc.board

import kotlinx.coroutines.future.await
import org.bukkit.entity.Player
import ru.arc.redis.network.RedisRequestResult
import ru.arc.board.guis.BoardModerationDecision
import ru.arc.board.guis.boardModerationDecision
import ru.arc.config.BoardConfig
import ru.arc.economy.toProviderMinorOrNull
import ru.arc.util.Logging
import java.util.UUID

// LuckPerms administrators inherit the default group, not the paid rank ladder.
internal val boardPublicationPermissions = setOf("arc.board.publish", "arc.admin", "group.admin")

/** The button and the last pre-debit check use the same permission and price rules. */
internal object BoardActions {
    fun quote(player: Player, entry: BoardEntryData? = null): BoardQuote {
        val raw = if (entry == null) BoardConfig.publishCost else BoardConfig.editCost
        val cost = raw.toProviderMinorOrNull()?.takeIf { it > 0 } ?: 0L
        val allowed = cost > 0 && player.hasPermission("arc.board") && if (entry == null)
            boardPublicationPermissions.any(player::hasPermission) else entry.canEdit(player) && !entry.isExpired()
        return BoardQuote(cost, BoardConfig.secondsLifetime, allowed, BoardConfig.unlockRank, entry?.snapshot())
    }

    fun submit(
        player: Player, draft: BoardDraft, quote: BoardQuote, stillCurrent: () -> Boolean, done: (BoardResult) -> Unit,
    ) {
        val runtime = BoardManager.runtime ?: return done(BoardResult.UNAVAILABLE)
        val actor = player.uniqueId
        val name = player.name
        val checked = draft.validated(BoardConfig.shortNameLength) ?: return done(BoardResult.INVALID)
        val original = quote.original
        fun valid(): Boolean {
            if (!runtime.current(player) || !stillCurrent() || !quote.allowed) return false
            val latest = BoardActions.quote(player, original)
            return latest.allowed && latest.costMinor == quote.costMinor && latest.lifetimeSeconds == quote.lifetimeSeconds &&
                checked.validated(BoardConfig.shortNameLength) == checked
        }
        if (!valid()) return done(if (!quote.allowed) BoardResult.DENIED else BoardResult.STALE)
        if (original != null && checked.matches(original)) return done(BoardResult.UNCHANGED)
        runtime.request(player, BoardResult.BUSY, BoardResult.UNAVAILABLE, done) {
            val check = BoardCheck(UUID.randomUUID().toString(), checked.title + "\n" + checked.text)
            val result = runtime.moderation.request(check).await()
            val answer = (result as? RedisRequestResult.Reply)?.message?.verdict
            when (boardModerationDecision(answer)) {
                BoardModerationDecision.ALLOW -> {
                    if (!main(::valid)) BoardResult.STALE
                    else notices.buy(actor, name, checked, quote, ::valid)
                }
                BoardModerationDecision.REJECT -> BoardResult.MODERATION_REJECTED
                BoardModerationDecision.UNAVAILABLE -> BoardResult.MODERATION_UNAVAILABLE
            }
        }
    }

    fun remove(player: Player, entry: BoardEntryData, done: (BoardResult) -> Unit) {
        val runtime = BoardManager.runtime ?: return done(BoardResult.UNAVAILABLE)
        if (!entry.canEdit(player)) return done(BoardResult.DENIED)
        runtime.request(player, BoardResult.BUSY, BoardResult.UNAVAILABLE, done) {
            if (main { current(player) && entry.canEdit(player) }) notices.remove(entry) else BoardResult.DENIED
        }
    }

    fun dismissReports(player: Player, entry: BoardEntryData, done: (BoardResult) -> Unit) {
        val runtime = BoardManager.runtime ?: return done(BoardResult.UNAVAILABLE)
        if (!entry.canModerate(player) || entry.pendingReports == 0) return done(BoardResult.DENIED)
        val name = player.name
        val actor = player.uniqueId
        runtime.request(player, BoardResult.BUSY, BoardResult.UNAVAILABLE, done) {
            if (!main { current(player) && entry.canModerate(player) }) return@request BoardResult.DENIED
            notices.dismissReports(entry, name).also {
                if (it == BoardResult.SUCCESS) Logging.info("Board reports reviewed notice={} actor={} through={}",
                    entry.entryUuid, actor, entry.reports.size)
            }
        }
    }

    fun rate(player: Player, entry: BoardEntryData, rating: Int, done: (BoardResult) -> Unit) {
        val runtime = BoardManager.runtime ?: return done(BoardResult.UNAVAILABLE)
        if (rating !in -1..1 || !entry.canRate(player)) return done(BoardResult.DENIED)
        val name = player.name
        runtime.request(player, BoardResult.BUSY, BoardResult.UNAVAILABLE, done) {
            if (main { current(player) && entry.canRate(player) }) notices.rate(entry, name, rating) else BoardResult.DENIED
        }
    }
}

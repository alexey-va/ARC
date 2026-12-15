package ru.arc.itemcatalog

import ru.arc.sql.SqlConnectionConfig
import java.nio.file.Path
import java.sql.Connection
import java.sql.ResultSet
import java.text.Normalizer
import java.util.UUID
import java.util.concurrent.CompletableFuture

internal data class FurniturePost(
    val id: UUID,
    val author: UUID,
    val name: String,
    val text: String,
    val rating: Int?,
    val itemId: String?,
    val parentId: UUID?,
    val version: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val replyCount: Int,
    val latestReplyId: UUID? = null,
)

internal data class FurniturePage(val items: List<FurniturePost>, val page: Int, val pages: Int, val total: Int)
internal data class FurnitureReviews(
    val reviews: FurniturePage,
    val own: FurniturePost?,
    val average: Double?,
    val ratings: Int,
)
internal data class FurnitureThread(val idea: FurniturePost, val replies: FurniturePage)
internal enum class FurnitureWrite { OK, INVALID, STALE, FORBIDDEN, TOO_FAST }

/**
 * Detached snapshots for the recipe book. Every page and its counters share a transaction.
 * Author UUIDs, names and the moderation grant must come from the server at the time of the
 * action. Successful writes complete after commit. Storage errors complete exceptionally.
 */
internal class FurnitureForumStore private constructor(
    private val db: FurnitureForumSql,
    private val clock: () -> Long,
) : AutoCloseable {
    fun reviews(itemId: String, viewer: UUID, page: Int): CompletableFuture<FurnitureReviews> = db.transaction {
        val (total, ratings, stars) = forumQuery(
            "SELECT COUNT(*), COUNT(rating), SUM(rating) FROM $FURNITURE_POSTS WHERE item_id = ?", itemId,
        ) { rows ->
            check(rows.next())
            Triple(rows.getInt(1), rows.getInt(2), rows.getLong(3))
        }
        FurnitureReviews(
            selectPage(page, total, 3, "item_id = ? AND parent_id IS NULL", itemId),
            findPost("item_id = ? AND author_id = ?", itemId, viewer),
            if (ratings == 0) null else stars.toDouble() / ratings,
            ratings,
        )
    }

    fun ideas(page: Int): CompletableFuture<FurniturePage> = db.transaction {
        val total = forumQuery("SELECT COUNT(*) FROM $FURNITURE_POSTS WHERE $IDEA") { rows ->
            check(rows.next())
            rows.getInt(1)
        }
        selectPage(page, total, 4, IDEA)
    }

    fun thread(ideaId: UUID, page: Int): CompletableFuture<FurnitureThread?> = db.transaction {
        val idea = findPost("id = ? AND $IDEA", ideaId) ?: return@transaction null
        FurnitureThread(idea, selectPage(page, idea.replyCount, 3, "parent_id = ?", ideaId))
    }

    fun review(
        itemId: String, author: UUID, name: String, rating: Int?, text: String, expected: FurniturePost? = null,
    ): CompletableFuture<FurnitureWrite> = save(author, name, text, itemId, rating, null, expected)

    fun post(
        author: UUID, name: String, text: String, parentId: UUID? = null, expected: FurniturePost? = null,
    ): CompletableFuture<FurnitureWrite> = save(author, name, text, null, null, parentId, expected)

    private fun save(
        author: UUID, name: String, text: String, itemId: String?, rating: Int?, parentId: UUID?, expected: FurniturePost?,
    ): CompletableFuture<FurnitureWrite> {
        val body = normalize(text)
        if (body == null || (body.isEmpty() && rating == null) || (rating != null && rating !in 1..5) ||
            !NAME.matches(name) || (itemId != null && (itemId.length > 191 || !ITEM_ID.matches(itemId)))
        ) return CompletableFuture.completedFuture(FurnitureWrite.INVALID)

        return db.transaction {
            // Serialize one player's submissions across nodes, including the first one.
            forumUpdate(db.writerLock, author)
            if (parentId != null && !lockIdea(parentId)) return@transaction FurnitureWrite.STALE
            if (expected != null) {
                val stored = findPost("id = ?${db.lock}", expected.id) ?: return@transaction FurnitureWrite.STALE
                if (stored.author != author || expected.author != author) return@transaction FurnitureWrite.FORBIDDEN
                if (stored.version != expected.version || stored.itemId != itemId || stored.parentId != parentId) {
                    return@transaction FurnitureWrite.STALE
                }
            } else if (itemId != null && findPost("item_id = ? AND author_id = ?", itemId, author) != null) {
                return@transaction FurnitureWrite.STALE
            }

            val now = clock()
            val allowed = forumUpdate(
                "UPDATE $FURNITURE_WRITERS SET last_write = ? WHERE author_id = ? AND (last_write IS NULL OR last_write <= ?)",
                now, author, now - 3_000L,
            )
            if (allowed == 0) return@transaction FurnitureWrite.TOO_FAST

            val written = if (expected == null) {
                forumUpdate(
                    "INSERT INTO $FURNITURE_POSTS (id, author_id, author_name, item_id, parent_id, rating, body, " +
                        "revision, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?)",
                    UUID.randomUUID(), author, name, itemId, parentId, rating, body, now, now,
                )
            } else {
                forumUpdate(
                    "UPDATE $FURNITURE_POSTS SET author_name = ?, body = ?, rating = ?, updated_at = ?, revision = revision + 1 " +
                        "WHERE id = ? AND author_id = ? AND revision = ?",
                    name, body, rating, now, expected.id, author, expected.version,
                )
            }
            check(written == 1) { "Furniture post changed while locked" }
            FurnitureWrite.OK
        }
    }

    /** Moderators can remove the version they saw, never rewrite another player's words. */
    fun delete(actor: UUID, expected: FurniturePost, moderator: Boolean = false): CompletableFuture<FurnitureWrite> =
        db.transaction {
            if (actor != expected.author && !moderator) return@transaction FurnitureWrite.FORBIDDEN
            val idea = expected.itemId == null && expected.parentId == null
            val root = if (idea) expected.id else expected.parentId
            if (root != null && !lockIdea(root)) return@transaction FurnitureWrite.STALE
            // Take the snapshot only after acquiring the lock shared by all reply mutations.
            // Comparing the last reply UUID catches replacements even if the count is unchanged.
            if (idea && findPost("id = ?", expected.id) != expected) return@transaction FurnitureWrite.STALE
            val scope = if (idea) IDEA else "NOT ($IDEA)"
            val deleted = forumUpdate(
                "DELETE FROM $FURNITURE_POSTS WHERE id = ? AND author_id = ? AND revision = ? AND $scope",
                expected.id, expected.author, expected.version,
            )
            if (deleted != 1) return@transaction FurnitureWrite.STALE
            // All reply writers take the same parent lock. Keep cleanup in this transaction
            // even on MySQL installations without a cascading foreign key.
            if (idea) forumUpdate("DELETE FROM $FURNITURE_POSTS WHERE parent_id = ?", expected.id)
            FurnitureWrite.OK
        }

    private fun Connection.lockIdea(id: UUID): Boolean =
        forumQuery("SELECT 1 FROM $FURNITURE_POSTS WHERE id = ? AND $IDEA${db.lock}", id) { it.next() }

    private fun Connection.findPost(where: String, vararg args: Any?): FurniturePost? =
        forumQuery("$SELECT_POST WHERE $where", *args) { rows -> if (rows.next()) rows.post() else null }

    private fun Connection.selectPage(
        requested: Int, total: Int, size: Int, where: String, vararg args: Any?,
    ): FurniturePage {
        val pages = 1 + (total - 1).coerceAtLeast(0) / size
        val page = requested.coerceIn(0, pages - 1)
        val items = forumQuery(
            "$SELECT_POST WHERE $where ORDER BY entry_no DESC LIMIT ? OFFSET ?", *args, size, page * size,
        ) { rows -> buildList { while (rows.next()) add(rows.post()) } }
        return FurniturePage(items, page, pages, total)
    }

    private fun ResultSet.post() = FurniturePost(
        UUID.fromString(getString("id")), UUID.fromString(getString("author_id")),
        getString("author_name"), getString("body"), getInt("rating").takeUnless { wasNull() },
        getString("item_id"), getString("parent_id")?.let(UUID::fromString), getInt("revision"),
        getLong("created_at"), getLong("updated_at"), getInt("reply_count"),
        getString("latest_reply_id")?.let(UUID::fromString),
    )

    /** Seal now, then let ARC retain its shared SQL lease until the accepted work has drained. */
    fun closeAsync(): CompletableFuture<Unit> = db.closeAsync()

    override fun close() { closeAsync() }

    companion object {
        const val MAX_TEXT_LENGTH = 240
        private const val IDEA = "item_id IS NULL AND parent_id IS NULL"
        private const val SELECT_POST = "SELECT p.*, (SELECT COUNT(*) FROM $FURNITURE_POSTS r WHERE r.parent_id = p.id) " +
            "AS reply_count, (SELECT r.id FROM $FURNITURE_POSTS r WHERE r.parent_id = p.id " +
            "ORDER BY r.entry_no DESC LIMIT 1) AS latest_reply_id FROM $FURNITURE_POSTS p"
        private val NAME = Regex("[\\p{L}\\p{N}_.+-]{1,32}")
        private val ITEM_ID = Regex("[a-z0-9._-]+:[a-z0-9._/-]+")
        private val SPACES = Regex("\\p{Zs}+")
        private val UNSAFE = Regex(
            "[\\p{C}\\p{M}\\p{Zl}\\p{Zp}§<>\\u115f\\u1160\\u2800\\u3164\\uffa0]|&[0-9a-fk-orx#]",
            RegexOption.IGNORE_CASE,
        )

        private fun normalize(text: String): String? {
            if (text.length > MAX_TEXT_LENGTH) return null
            val value = SPACES.replace(Normalizer.normalize(text, Normalizer.Form.NFC), " ").trim(' ')
            if (value.length > MAX_TEXT_LENGTH || UNSAFE.containsMatchIn(value)) return null
            return value
        }

        fun open(root: Path, sql: SqlConnectionConfig?, clock: () -> Long = System::currentTimeMillis) =
            FurnitureForumStore(FurnitureForumSql(root, sql), clock)
    }
}

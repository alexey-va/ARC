package ru.arc.itemcatalog

import ru.arc.core.BoundedAsyncExecutor
import ru.arc.sql.MySqlMigrator
import ru.arc.sql.SqlConnectionConfig
import ru.arc.sql.SqlMigration
import ru.arc.sql.SqlMigrationCompatibility
import ru.arc.sql.SqlRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.Properties
import java.util.UUID
import java.util.concurrent.CompletableFuture

internal const val FURNITURE_POSTS = "arc_furniture_posts"
internal const val FURNITURE_WRITERS = "arc_furniture_writers"

// Published 1.4.609 schema v1 with ON DELETE CASCADE. Already initialized databases
// keep their constraint. New installations do not require the MySQL REFERENCES grant.
private const val FORUM_V1_WITH_CASCADE = "1fc603f7006e6aebcad090c42ad8b9c1cdacb9d120d82e5002164059b4516e9c"

/**
 * One bounded worker owns cold acquisition, migration, transactions and final release.
 * A configured network store never falls back to a local copy. SQLite uses Paper's
 * driver only for standalone installations and reserves the writer at BEGIN.
 */
internal class FurnitureForumSql(private val root: Path, config: SqlConnectionConfig?) {
    private val worker = BoundedAsyncExecutor("ARC-furniture-forum", capacity = 64)
    private val shared = lazy(LazyThreadSafetyMode.NONE) {
        config?.let { SqlRuntime.create(it.copy(failFast = false), "ARC-furniture-forum") }
    }
    private var migrated = false
    val lock = if (config == null) "" else " FOR UPDATE"
    val writerLock = if (config == null) {
        "INSERT OR IGNORE INTO $FURNITURE_WRITERS (author_id) VALUES (?)"
    } else {
        "INSERT INTO $FURNITURE_WRITERS (author_id) VALUES (?) ON DUPLICATE KEY UPDATE author_id = author_id"
    }

    fun <T> transaction(action: Connection.() -> T): CompletableFuture<T> = worker.submit {
        val runtime = shared.value
        if (!migrated && runtime != null) {
            MySqlMigrator(runtime.dataSource, "arc_furniture_forum").migrate(
                listOf(SqlMigration(1, "create furniture discussion and review tables", schema(mysql = true))),
                SqlMigrationCompatibility(mapOf(1 to setOf(FORUM_V1_WITH_CASCADE))),
            )
            migrated = true
        }
        (if (runtime == null) localConnection() else runtime.dataSource.connection).use { db ->
            db.autoCommit = false
            try {
                if (!migrated) db.createStatement().use { statement ->
                    for (sql in schema(mysql = false)) statement.execute(sql)
                }
                val result = db.action()
                db.commit()
                migrated = true
                result
            } catch (failure: Throwable) {
                runCatching { db.rollback() }.onFailure(failure::addSuppressed)
                throw failure
            }
        }
    }

    private fun localConnection(): Connection {
        if (!migrated) {
            Class.forName("org.sqlite.JDBC")
            Files.createDirectories(root.resolve("data"))
        }
        val file = root.resolve("data/furniture-forum.sqlite")
        return DriverManager.getConnection("jdbc:sqlite:${file.toUri()}", Properties().apply {
            setProperty("foreign_keys", "true")
            setProperty("transaction_mode", "IMMEDIATE")
            setProperty("busy_timeout", "5000")
        })
    }

    private val drain by lazy { worker.closeAsync { if (shared.isInitialized()) shared.value?.close() } }

    fun closeAsync(): CompletableFuture<Unit> = drain.copy()

    private fun schema(mysql: Boolean): List<String> {
        val options = if (mysql) " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin" else ""
        val sequence = if (mysql) "BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY" else "INTEGER PRIMARY KEY"
        val indexes = mapOf(
            "furniture_recent" to "(item_id, parent_id, entry_no)",
            "furniture_replies" to "(parent_id, entry_no)",
        )
        val inline = if (mysql) {
            indexes.entries.joinToString("") { (name, keys) -> ", INDEX $name $keys" }
        } else {
            ", FOREIGN KEY (parent_id) REFERENCES $FURNITURE_POSTS(id) ON DELETE CASCADE"
        }
        return buildList {
            add("CREATE TABLE IF NOT EXISTS $FURNITURE_WRITERS (author_id CHAR(36) NOT NULL PRIMARY KEY, last_write BIGINT)$options")
            // NULL item IDs deliberately permit any number of ideas and replies by the same author.
            add(
                """
                CREATE TABLE IF NOT EXISTS $FURNITURE_POSTS (
                    entry_no $sequence,
                    id CHAR(36) NOT NULL UNIQUE,
                    author_id CHAR(36) NOT NULL,
                    author_name VARCHAR(32) NOT NULL,
                    item_id VARCHAR(191),
                    parent_id CHAR(36),
                    rating INT,
                    body VARCHAR(240) NOT NULL,
                    revision INT NOT NULL,
                    created_at BIGINT NOT NULL,
                    updated_at BIGINT NOT NULL,
                    UNIQUE (item_id, author_id)$inline
                )$options
                """.trimIndent(),
            )
            if (!mysql) for ((name, keys) in indexes) add("CREATE INDEX IF NOT EXISTS $name ON $FURNITURE_POSTS $keys")
        }
    }
}

private fun PreparedStatement.bind(args: Array<out Any?>) {
    args.forEachIndexed { index, value -> setObject(index + 1, if (value is UUID) value.toString() else value) }
}

internal fun Connection.forumUpdate(sql: String, vararg args: Any?): Int = prepareStatement(sql).use {
    it.bind(args)
    it.executeUpdate()
}

internal fun <T> Connection.forumQuery(sql: String, vararg args: Any?, read: (ResultSet) -> T): T =
    prepareStatement(sql).use {
        it.bind(args)
        it.executeQuery().use(read)
    }

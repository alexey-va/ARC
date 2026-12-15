package ru.arc.itemcatalog

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.itemcatalog.FurnitureWrite.OK
import ru.arc.itemcatalog.FurnitureWrite.STALE
import ru.arc.itemcatalog.FurnitureWrite.TOO_FAST
import ru.arc.sql.SqlConnectionConfig
import ru.arc.sql.SqlSslMode
import ru.arc.testing.containers.MySqlInitScript
import ru.arc.testing.containers.MySqlTestService
import ru.arc.testing.containers.MySqlTestSettings
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletionException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class FurnitureForumStoreIntegrationTest : FreeSpec({
    "Spawn and Survival share atomic reviews, replies and cooldowns, never falling back on a migration error" {
        val settings = MySqlTestSettings(
            database = "arcfurnituretest",
            initScripts = listOf(MySqlInitScript("furniture/forum-role.sql")),
        )
        MySqlTestService.start(settings).use { server ->
            val endpoint = server.endpoint
            val sql = SqlConnectionConfig(
                host = endpoint.host, port = endpoint.port, database = endpoint.database,
                username = endpoint.username, password = endpoint.password, sslMode = SqlSslMode.DISABLED,
                minimumIdle = 0, maximumPoolSize = 2,
            )
            val now = AtomicLong(100_000L)
            val root = Files.createTempDirectory("arc-forum-network")
            val author = UUID.randomUUID()
            val reader = UUID.randomUUID()
            val item = "arc:oak_cabinet"
            val holdReply = AtomicBoolean()
            val locked = CountDownLatch(1)
            val publish = CountDownLatch(1)
            fun node(name: String) = FurnitureForumStore.open(root.resolve(name), sql) {
                if (name == "spawn" && holdReply.compareAndSet(true, false)) {
                    // The reply holds the parent row while Survival submits its old confirmation.
                    locked.countDown()
                    check(publish.await(10, TimeUnit.SECONDS))
                }
                now.get()
            }

            try {
                node("spawn").use { spawn ->
                    node("survival").use { survival ->
                        val a = spawn.review(item, author, "Alice", 5, "Кресло 🪑")
                        val b = survival.review(item, author, "Alice", 5, "Кресло 🪑")
                        setOf(a.join(), b.join()) shouldBe setOf(OK, STALE)
                        val review = checkNotNull(spawn.reviews(item, author, 0).join().own)
                        review.text shouldBe "Кресло 🪑"
                        survival.post(author, "Alice", "Столик").join() shouldBe TOO_FAST

                        now.addAndGet(3_000)
                        val c = spawn.review(item, author, "Alice", 1, "", review)
                        val d = survival.review(item, author, "Alice", null, "Удобно", review)
                        setOf(c.join(), d.join()) shouldBe setOf(OK, STALE)
                        val edited = survival.reviews(item, author, 0).join()
                        edited.own?.version shouldBe 2
                        spawn.reviews(item, author, 0).join() shouldBe edited

                        survival.post(reader, "Bob", "Люстра").join() shouldBe OK
                        val idea = spawn.ideas(0).join().items.single()
                        now.addAndGet(3_000)
                        holdReply.set(true)
                        val reply = spawn.post(author, "Alice", "С цепями", idea.id)
                        check(locked.await(10, TimeUnit.SECONDS))
                        val deletion = survival.delete(reader, idea)
                        publish.countDown()
                        reply.join() shouldBe OK
                        deletion.join() shouldBe STALE

                        val first = checkNotNull(survival.thread(idea.id, 0).join())
                        spawn.delete(author, first.replies.items.single()).join() shouldBe OK
                        survival.post(UUID.randomUUID(), "Carol", "Со свечами", idea.id).join() shouldBe OK
                        spawn.delete(reader, first.idea).join() shouldBe STALE
                        val current = checkNotNull(spawn.thread(idea.id, 0).join())
                        current.idea.replyCount shouldBe first.idea.replyCount
                        survival.delete(reader, current.idea).join() shouldBe OK
                        spawn.thread(idea.id, 0).join() shouldBe null
                        spawn.post(author, "Alice", "Ещё ответ", idea.id).join() shouldBe STALE
                        spawn.delete(reader, current.replies.items.single(), moderator = true).join() shouldBe STALE
                    }
                }

                endpoint.connect().use { db ->
                    db.createStatement().use { statement ->
                        statement.executeQuery("SELECT COUNT(*) FROM arc_furniture_posts WHERE parent_id IS NOT NULL").use {
                            it.next() shouldBe true
                            it.getInt(1) shouldBe 0
                        }
                        // A server upgraded after v1 succeeded with the original foreign key keeps its posts.
                        val original = "1fc603f7006e6aebcad090c42ad8b9c1cdacb9d120d82e5002164059b4516e9c"
                        statement.executeUpdate("UPDATE arc_furniture_forum_schema_history SET checksum = '$original'") shouldBe 1
                    }
                }
                node("upgraded").use { upgraded ->
                    upgraded.reviews(item, author, 0).join().own?.version shouldBe 2
                }
                endpoint.connect().use { db ->
                    db.createStatement().use { statement ->
                        statement.executeUpdate("UPDATE arc_furniture_forum_schema_history SET checksum = REPEAT('0', 64)") shouldBe 1
                    }
                }
                node("broken").use { broken ->
                    shouldThrow<CompletionException> { broken.ideas(0).join() }
                }
                Files.list(root).use { it.count() } shouldBe 0L
            } finally {
                root.toFile().deleteRecursively()
            }
        }
    }
})

package ru.arc.itemcatalog

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.itemcatalog.FurnitureWrite.FORBIDDEN
import ru.arc.itemcatalog.FurnitureWrite.INVALID
import ru.arc.itemcatalog.FurnitureWrite.OK
import ru.arc.itemcatalog.FurnitureWrite.STALE
import ru.arc.itemcatalog.FurnitureWrite.TOO_FAST
import java.nio.file.Files
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CompletionException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class FurnitureForumStoreTest : FreeSpec({
    val item = "arc:oak_cabinet"
    val player = UUID.randomUUID()
    val other = UUID.randomUUID()
    val now = AtomicLong(100_000L)
    val root = Files.createTempDirectory("arc furniture forum ")
    fun open() = FurnitureForumStore.open(root, null, now::get)

    afterTest {
        root.resolve("data").toFile().deleteRecursively()
        now.set(100_000L)
    }
    afterSpec { root.toFile().deleteRecursively() }

    "the book shows the viewer outside the current page and averages only the scores" {
        open().use { store ->
            store.review(item, player, "Alice", null, "Хороший шкаф").join() shouldBe OK
            val first = store.reviews(item, player, 0).join()
            first.average shouldBe null
            first.ratings shouldBe 0
            val own = checkNotNull(first.own)
            for (score in 1..4) store.review(item, UUID.randomUUID(), "Player$score", score, "").join() shouldBe OK

            val recent = store.reviews(item, player, -1).join()
            recent.own shouldBe own
            recent.reviews.items.map { it.rating } shouldBe listOf(4, 3, 2)
            recent.reviews.page shouldBe 0
            recent.reviews.pages shouldBe 2
            recent.reviews.total shouldBe 5
            recent.average shouldBe 2.5
            recent.ratings shouldBe 4
            store.reviews(item, player, Int.MAX_VALUE).join().reviews.items.last() shouldBe own
            store.reviews("arc:desk", player, 0).join().reviews.total shouldBe 0

            store.review(item, player, "Alice", 5, "").join() shouldBe STALE
            store.review(item, other, "Bob", 5, "", own.copy(author = other)).join() shouldBe FORBIDDEN
            store.review("arc:desk", player, "Alice", 3, "", own).join() shouldBe STALE
            store.post(player, "Alice", "Идея", expected = own).join() shouldBe STALE
            store.delete(other, own).join() shouldBe FORBIDDEN
            store.delete(other, own.copy(author = other)).join() shouldBe STALE
            store.review(item, player, "Alice", 5, "", own).join() shouldBe TOO_FAST
            now.addAndGet(3_000)
            store.review(item, player, "Alice2", 5, "", own).join() shouldBe OK
            store.review(item, player, "Alice", 4, "", own).join() shouldBe STALE
            store.delete(other, own, moderator = true).join() shouldBe STALE
            val edited = store.reviews(item, player, 0).join()
            edited.average shouldBe 3.0
            edited.own shouldBe own.copy(name = "Alice2", text = "", rating = 5, version = 2, updatedAt = now.get())
            store.delete(player, checkNotNull(edited.own)).join() shouldBe OK
            now.addAndGet(3_000)
            store.review(item, player, "Alice", 2, "").join() shouldBe OK
            store.delete(player, own).join() shouldBe STALE
            store.reviews(item, player, 0).join().own?.rating shouldBe 2
        }
    }

    "ideas and replies use separate page sizes, enforce one level and disappear together" {
        open().use { store ->
            for (n in 1..5) store.post(UUID.randomUUID(), "Author$n", "Идея $n").join() shouldBe OK
            val ideas = store.ideas(0).join()
            ideas.items.map { it.text } shouldBe (5 downTo 2).map { "Идея $it" }
            store.ideas(99).join().items.single().text shouldBe "Идея 1"
            val idea = ideas.items.first()
            for (n in 1..4) store.post(UUID.randomUUID(), "Reader$n", "Ответ $n", idea.id).join() shouldBe OK
            val thread = checkNotNull(store.thread(idea.id, -1).join())
            thread.replies.items.map { it.text } shouldBe listOf("Ответ 4", "Ответ 3", "Ответ 2")
            thread.idea.replyCount shouldBe 4
            store.ideas(0).join().items.first() shouldBe thread.idea
            val reply = checkNotNull(store.thread(idea.id, 1).join()).replies.items.single()
            store.thread(reply.id, 0).join() shouldBe null
            store.post(other, "Bob", "Вложенный ответ", reply.id).join() shouldBe STALE
            store.post(other, "Bob", "Чужая правка", idea.id, reply).join() shouldBe FORBIDDEN
            now.addAndGet(3_000)
            store.post(reply.author, reply.name, "Перенос", ideas.items[1].id, reply).join() shouldBe STALE
            store.post(reply.author, reply.name, "Дополнение", idea.id, reply).join() shouldBe OK
            store.post(reply.author, reply.name, "Вторая правка", idea.id, reply).join() shouldBe STALE
            store.post(idea.author, idea.name, "Обновление", expected = idea).join() shouldBe OK
            val edited = checkNotNull(store.thread(idea.id, 1).join())
            edited.replies.items.single().text shouldBe "Дополнение"
            edited.idea.text shouldBe "Обновление"
            store.delete(other, edited.idea, moderator = true).join() shouldBe OK
            store.thread(idea.id, 0).join() shouldBe null
            store.delete(other, edited.replies.items.single(), moderator = true).join() shouldBe STALE
            store.post(other, "Bob", "Поздний ответ", idea.id).join() shouldBe STALE
            store.ideas(0).join().total shouldBe 4
        }
    }

    "an old delete confirmation cannot remove an unseen reply or a same-count replacement" {
        open().use { store ->
            store.post(player, "Alice", "Люстра").join() shouldBe OK
            val blank = store.ideas(0).join().items.single()
            store.post(other, "Bob", "С цепями", blank.id).join() shouldBe OK
            store.delete(player, blank).join() shouldBe STALE
            val first = checkNotNull(store.thread(blank.id, 0).join())
            val reply = first.replies.items.single()
            store.delete(other, reply).join() shouldBe OK
            store.post(UUID.randomUUID(), "Carol", "Со свечами", blank.id).join() shouldBe OK
            store.delete(other, first.idea, moderator = true).join() shouldBe STALE
            val current = checkNotNull(store.thread(blank.id, 0).join())
            current.idea.replyCount shouldBe first.idea.replyCount
            current.replies.items.single().text shouldBe "Со свечами"
            store.delete(player, current.idea).join() shouldBe OK
            store.thread(blank.id, 0).join() shouldBe null
        }
    }

    "the same Unicode and plain-text limits apply to reviews, ideas and replies" {
        open().use { store ->
            val bad = listOf("§e", "&bкод", "<red>", "x\u0000", "x\n", "\u200B", "a\u202Eb", "\uE000",
                "\uD800", "\u2800", "\u3164", "\u034F", "x\u2028", "я".repeat(241), "🪑".repeat(120) + "я")
            for (text in bad) {
                store.review(item, player, "Alice", 1, text).join() shouldBe INVALID
                store.post(player, "Alice", text).join() shouldBe INVALID
                store.post(player, "Alice", text, other).join() shouldBe INVALID
            }
            store.post(player, "Alice", "\u00A0  ").join() shouldBe INVALID
            store.review(item, player, "Alice", null, "").join() shouldBe INVALID
            for (rating in listOf(0, 6)) store.review(item, player, "Alice", rating, "").join() shouldBe INVALID
            store.review(item, player, "Alice", null, "  Е\u0308лка\u00A0  и стол  ").join() shouldBe OK
            store.reviews(item, player, 0).join().own?.text shouldBe "Ёлка и стол"
            store.post(other, "Bob", "🪑".repeat(120)).join() shouldBe OK
            store.ideas(0).join().items.single().text shouldBe "🪑".repeat(120)
        }
    }

    "concurrent handles serialize first writes and preserve the cooldown and data after reopening" {
        open().use { first ->
            open().use { second ->
                val a = first.review(item, player, "Alice", 3, "")
                val b = second.review(item, player, "Alice", 3, "")
                setOf(a.join(), b.join()) shouldBe setOf(OK, STALE)
                second.post(player, "Alice", "Проверка").join() shouldBe TOO_FAST
            }
        }
        open().use { reopened ->
            reopened.reviews(item, player, 0).join().own?.rating shouldBe 3
            reopened.post(player, "Alice", "Проверка").join() shouldBe TOO_FAST
        }
    }

    "a failed insert rolls back both the post and the player's write permit" {
        open().use { store ->
            store.ideas(0).join().total shouldBe 0
            DriverManager.getConnection("jdbc:sqlite:${root.resolve("data/furniture-forum.sqlite").toUri()}").use { db ->
                db.createStatement().use { statement ->
                    statement.execute("CREATE TRIGGER reject_post BEFORE INSERT ON arc_furniture_posts BEGIN SELECT RAISE(FAIL,'blocked'); END")
                    shouldThrow<CompletionException> { store.post(player, "Alice", "Столик").join() }
                    statement.execute("DROP TRIGGER reject_post")
                }
            }
            store.ideas(0).join().total shouldBe 0
            store.post(player, "Alice", "Столик").join() shouldBe OK
        }
    }

    "close is nonblocking, drains the accepted write and refuses further admission" {
        val gate = CountDownLatch(1)
        val store = FurnitureForumStore.open(root, null) {
            check(gate.await(5, TimeUnit.SECONDS))
            now.get()
        }
        val write = store.post(player, "Alice", "Кресло")
        val drain = store.closeAsync()
        drain.isDone shouldBe false
        store.close()
        gate.countDown()
        drain.join()
        write.join() shouldBe OK
        shouldThrow<CompletionException> { store.ideas(0).join() }
        open().use { it.ideas(0).join().items.single().text shouldBe "Кресло" }
    }
})

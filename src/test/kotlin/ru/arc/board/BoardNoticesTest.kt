package ru.arc.board

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import net.kyori.adventure.text.TextComponent
import org.bukkit.Material
import org.bukkit.boss.BarColor
import ru.arc.board.money.BoardTransfer
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferEvidence
import ru.arc.board.money.TransferStatus
import ru.arc.config.BoardConfig
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.RedisOperations
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class BoardNoticesTest : StringSpec({
    beforeSpec {
        mockkObject(BoardConfig)
        every { BoardConfig.secondsLifetime } returns NOTICE_LIFETIME_SECONDS
    }

    afterSpec { unmockkObject(BoardConfig) }

    "loads a legacy JSON row without a revision and preserves the paid edit across an old backend write" {
        val fixture = NoticeFixture()
        val id = fixture.seedLegacy()
        fixture.notices.refresh()

        val original = checkNotNull(fixture.notices.get(id))
        original.revision shouldBe 0L
        original.title shouldBe "Original notice"
        original.positiveRatings shouldBe setOf("Reader")
        original.reports shouldBe setOf("Reporter")
        fixture.redis.getHash(NOTICES_KEY) shouldBe emptyMap()

        val quote = fixture.quote(original)
        fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft("Paid edit"), quote) { true } shouldBe BoardResult.SUCCESS
        val lastPayment = checkNotNull(fixture.notices.records.read(id)?.lastPayment)
        lastPayment.operation shouldBe quote.operation
        lastPayment.account shouldBe fixture.author
        lastPayment.amountMinor shouldBe -EDIT_MINOR
        lastPayment.state shouldBe ReceiptState.CONFIRMED

        fixture.seedLegacy(id, "Delayed old write")
        val restarted = fixture.backend()
        restarted.refresh()
        val persisted = checkNotNull(restarted.get(id))
        persisted.revision shouldBe 1L
        persisted.title shouldBe "Paid edit"
        persisted.timestamp shouldBe original.timestamp
        persisted.positiveRatings shouldBe original.positiveRatings
        persisted.reports shouldBe original.reports
        fixture.wallet.calls.size shouldBe 1
    }

    "isolates malformed records and keeps a corrupt newer row from resurrecting its legacy entry" {
        val fixture = NoticeFixture()
        val healthy = fixture.seedLegacy(title = "Healthy notice")
        val malformedLegacy = fixture.seedLegacy()
        val shadowed = fixture.seedLegacy(title = "Superseded notice")
        val badLegacy = fixture.redis.getHash("arc.board").getValue(malformedLegacy.toString())
            .replace("\"title\":\"Original notice\"", "\"title\":null")
        fixture.redis.saveMap("arc.board", mapOf(malformedLegacy.toString() to badLegacy))
        val badNotice = """{"id":"$shadowed","removedAt":0}"""
        fixture.redis.setHash(NOTICES_KEY, mapOf(shadowed.toString() to badNotice))

        fixture.notices.refresh()

        fixture.notices.entries().single().entryUuid shouldBe healthy
        fixture.redis.getHash("arc.board")[malformedLegacy.toString()] shouldBe badLegacy
        fixture.redis.getHash(NOTICES_KEY)[shadowed.toString()] shouldBe badNotice
        fixture.redis.loadOperations.count { it.key == NOTICES_KEY } shouldBe 1
    }

    "validates the draft and keeps markup in a notice headline as literal text" {
        val draft = noticeDraft("  Cafe\u0301\u00a0  du moulin  ", "   ")
        val normalized = checkNotNull(draft.validated(40))
        normalized.title shouldBe "Café du moulin"
        normalized.text shouldBe ""
        draft.copy(title = " ").validated(40) shouldBe null
        draft.copy(title = "x".repeat(41)).validated(40) shouldBe null
        draft.copy(text = "x".repeat(201)).validated(40) shouldBe null
        for (invalid in listOf("§a color", "a\u202Eb", "a\uE000b", "two\nlines", "a\uD83D\uDE00b")) {
            draft.copy(title = invalid).validated(40) shouldBe null
            draft.copy(text = invalid).validated(40) shouldBe null
        }

        val markup = "<click:run_command:'/op x'>"
        val title = checkNotNull(draft.copy(title = markup).validated(40)).title
        val rendered = boardHeadline(AUTHOR_NAME, title)
        val renderedTitle = rendered.children().filterIsInstance<TextComponent>().single { it.content() == markup }
        renderedTitle.clickEvent() shouldBe null
        renderedTitle.hoverEvent() shouldBe null
    }

    "publishes only after a confirmed debit and dates the notice from publication" {
        val fixture = NoticeFixture()
        val quote = fixture.quote()
        val atWallet = CompletableDeferred<NoticeDebit>()
        val confirmation = CompletableFuture<TransferEvidence>()
        fixture.wallet.reply = { debit ->
            atWallet.complete(debit)
            confirmation
        }

        withTimeout(NOTICE_TEST_TIMEOUT_MILLIS) {
            val publication = async {
                fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft("New notice"), quote) { true }
            }
            val debit = atWallet.await()
            debit shouldBe NoticeDebit(fixture.author, -PUBLISH_MINOR, BoardTransfer.AD, quote.operation)
            val peer = fixture.backend()
            peer.refresh()
            peer.get(quote.operation) shouldBe null
            peer.pending().single().state shouldBe ReceiptState.CALLING

            fixture.now += 500L
            confirmation.complete(debit.confirmed())
            publication.await() shouldBe BoardResult.SUCCESS
            peer.refresh()
            val visible = checkNotNull(peer.get(quote.operation))
            visible.title shouldBe "New notice"
            visible.timestamp shouldBe fixture.now
            visible.revision shouldBe 1L
            peer.pending() shouldBe emptyList()
            checkNotNull(peer.records.read(visible.entryUuid)?.lastPayment).state shouldBe ReceiptState.CONFIRMED
        }
    }

    "cancels a stale payment check and discards an insufficient or rejected debit" {
        val fixture = NoticeFixture()
        val quote = fixture.quote()
        var checked = false
        fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft(), quote) {
            checked = true
            false
        } shouldBe BoardResult.UNAVAILABLE
        checked shouldBe true
        fixture.wallet.calls shouldBe emptyList()
        fixture.notices.records.read(quote.operation) shouldBe null

        fixture.wallet.reply = { CompletableFuture.completedFuture(TransferEvidence(TransferStatus.INSUFFICIENT)) }
        val secondQuote = fixture.quote()
        fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft(), secondQuote) { true } shouldBe BoardResult.INSUFFICIENT_FUNDS
        fixture.notices.records.read(secondQuote.operation) shouldBe null

        val id = fixture.seedLegacy()
        fixture.notices.refresh()
        val original = checkNotNull(fixture.notices.get(id))
        fixture.wallet.reply = { CompletableFuture.completedFuture(TransferEvidence(TransferStatus.REJECTED)) }
        fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft("Rejected edit"), fixture.quote(original)) { true } shouldBe
            BoardResult.UNAVAILABLE
        fixture.notices.get(id) shouldBe original
        fixture.notices.pending() shouldBe emptyList()
        fixture.wallet.calls.size shouldBe 2
    }

    "keeps the previous revision public while a debit is unknown and holds it across reload" {
        val fixture = NoticeFixture()
        val id = fixture.seedLegacy()
        fixture.notices.refresh()
        val original = checkNotNull(fixture.notices.get(id))
        val quote = fixture.quote(original)
        fixture.wallet.reply = {
            CompletableFuture.failedFuture(IllegalStateException("Provider response lost"))
        }

        fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft("Unconfirmed revision"), quote) { true } shouldBe BoardResult.REVIEW
        val relaunched = fixture.backend()
        relaunched.buy(fixture.author, AUTHOR_NAME, noticeDraft("Another ad"), fixture.quote()) { true } shouldBe BoardResult.REVIEW
        relaunched.refresh()
        relaunched.get(id) shouldBe original
        val held = relaunched.pending().single()
        held.operation shouldBe quote.operation
        held.openingBalance shouldBe 100_000.0
        relaunched.nextForRotation() shouldBe null
        held.state shouldBe ReceiptState.UNKNOWN
        relaunched.buy(fixture.author, AUTHOR_NAME, noticeDraft("Try again"), fixture.quote(original)) { true } shouldBe BoardResult.REVIEW
        relaunched.remove(original) shouldBe BoardResult.BUSY
        fixture.wallet.calls.size shouldBe 1
    }

    "reconciles a lost final Redis reply without paying twice" {
        val fixture = NoticeFixture()
        val loseReply = AtomicBoolean(true)
        val client = object : RedisOperations by fixture.redis {
            override fun compareAndSetMapEntry(
                key: String, mapKey: String, expectedValue: String?, replacementValue: String?,
            ): CompletableFuture<Boolean> {
                val write = fixture.redis.compareAndSetMapEntry(key, mapKey, expectedValue, replacementValue)
                return write.thenCompose { changed ->
                    if (changed && replacementValue?.contains("\"state\":\"CONFIRMED\"") == true && loseReply.compareAndSet(true, false)) {
                        CompletableFuture.failedFuture(IllegalStateException("Write applied before reply was lost"))
                    } else CompletableFuture.completedFuture(changed)
                }
            }
        }
        val notices = fixture.backend(client)
        val quote = fixture.quote()

        notices.buy(fixture.author, AUTHOR_NAME, noticeDraft(), quote) { true } shouldBe BoardResult.SUCCESS
        loseReply.get() shouldBe false
        fixture.wallet.calls.single().operation shouldBe quote.operation
        val restarted = fixture.backend()
        restarted.refresh()
        restarted.entries().single().entryUuid shouldBe quote.operation
        restarted.pending() shouldBe emptyList()
    }

    "failed cache read after a completed purchase or removal does not change the result" {
        val fixture = NoticeFixture()
        val failNext = AtomicBoolean()
        var lostReads = 0
        val client = object : RedisOperations by fixture.redis {
            override fun compareAndSetMapEntry(
                key: String, mapKey: String, expectedValue: String?, replacementValue: String?,
            ) = fixture.redis.compareAndSetMapEntry(key, mapKey, expectedValue, replacementValue).thenApply { changed ->
                if (changed && replacementValue?.contains("\"lastPayment\"") == true) failNext.set(true)
                changed
            }

            override fun loadMapEntries(key: String, vararg mapKeys: String): CompletableFuture<List<String?>> {
                if (!failNext.compareAndSet(true, false)) return fixture.redis.loadMapEntries(key, *mapKeys)
                lostReads++
                return CompletableFuture.failedFuture(IllegalStateException("Refresh unavailable"))
            }
        }
        val notices = fixture.backend(client)
        val quote = fixture.quote()
        notices.buy(fixture.author, AUTHOR_NAME, noticeDraft(), quote) { true } shouldBe BoardResult.SUCCESS
        val published = notices.entries().single()
        notices.buy(fixture.author, AUTHOR_NAME, noticeDraft(), quote) { true } shouldBe BoardResult.STALE
        notices.remove(published) shouldBe BoardResult.SUCCESS
        notices.entries() shouldBe emptyList()
        lostReads shouldBe 2
        fixture.wallet.calls.single().operation shouldBe quote.operation
        fixture.notices.refresh()
        fixture.notices.entries() shouldBe emptyList()
    }

    "allows only one debit when two backends race to edit the same revision" {
        val fixture = NoticeFixture()
        val original = fixture.publish("Before the race")
        val race = NoticeCasRace(fixture.redis)
        val left = fixture.backend(race.client())
        val right = fixture.backend(race.client())
        val leftQuote = fixture.quote(original)
        val rightQuote = fixture.quote(original)

        withTimeout(NOTICE_TEST_TIMEOUT_MILLIS) {
            val first = async { left.buy(fixture.author, AUTHOR_NAME, noticeDraft("Left edit"), leftQuote) { true } }
            val second = async { right.buy(fixture.author, AUTHOR_NAME, noticeDraft("Right edit"), rightQuote) { true } }
            val results = listOf(first.await(), second.await())
            results.toSet() shouldBe setOf(BoardResult.SUCCESS, BoardResult.STALE)
            race.arrivals.get() shouldBe 2
            val winningQuote = if (results.first() == BoardResult.SUCCESS) leftQuote else rightQuote
            fixture.wallet.calls.map { it.operation }.last() shouldBe winningQuote.operation
            fixture.wallet.calls.size shouldBe 2
            fixture.notices.refresh()
            val edited = fixture.notices.entries().single()
            edited.revision shouldBe original.revision + 1
            edited.title shouldBe if (winningQuote == leftQuote) "Left edit" else "Right edit"
        }
    }

    "rejects a stale legacy quote and an expired quote before reaching the wallet" {
        val fixture = NoticeFixture()
        val id = fixture.seedLegacy()
        fixture.notices.refresh()
        val quote = fixture.quote(checkNotNull(fixture.notices.get(id)))
        fixture.seedLegacy(id, "Concurrent legacy edit")

        fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft(), quote) { true } shouldBe BoardResult.STALE
        val expiredQuote = fixture.quote()
        fixture.now += TimeUnit.MINUTES.toMillis(10) + 1
        fixture.notices.buy(fixture.author, AUTHOR_NAME, noticeDraft(), expiredQuote) { true } shouldBe BoardResult.STALE
        fixture.wallet.calls shouldBe emptyList()
    }

    "advances rotation once across two backends and filters entries at the expiry deadline" {
        val fixture = NoticeFixture()
        val first = fixture.publish("First rotation entry")
        fixture.now += 1
        val next = fixture.publish("Second rotation entry")
        selectNextAnnounceEntry(fixture.notices.entries())?.entryUuid shouldBe first.entryUuid
        val race = NoticeCasRace(fixture.redis)
        val left = fixture.backend(race.client())
        val right = fixture.backend(race.client())

        withTimeout(NOTICE_TEST_TIMEOUT_MILLIS) {
            val a = async { left.markShown(first, fixture.now) }
            val b = async { right.markShown(first, fixture.now + 1) }
            listOf(a.await(), b.await()).toSet() shouldBe setOf(true, false)
            race.arrivals.get() shouldBe 2
        }

        fixture.notices.refresh()
        selectNextAnnounceEntry(fixture.notices.entries())?.entryUuid shouldBe next.entryUuid
        fixture.now = first.timestamp + TimeUnit.SECONDS.toMillis(NOTICE_LIFETIME_SECONDS.toLong())
        fixture.notices.get(first.entryUuid) shouldBe null
        fixture.notices.entries().single().entryUuid shouldBe next.entryUuid
        fixture.notices.markShown(first, fixture.now) shouldBe false
    }

    "staff review closes only reports seen on screen and cannot reset the reporters" {
        val fixture = NoticeFixture()
        val original = fixture.publish("Community notice")
        val id = original.entryUuid
        val notices = fixture.notices
        notices.rate(original, "ReaderOne", 0) shouldBe BoardResult.SUCCESS
        val shown = checkNotNull(notices.get(id))
        shown.pendingReports shouldBe 1
        val other = fixture.backend()
        other.rate(original, "ReaderTwo", 0) shouldBe BoardResult.SUCCESS
        notices.dismissReports(shown, "ReaderTwo") shouldBe BoardResult.ALREADY_APPLIED
        notices.dismissReports(shown, "Judge") shouldBe BoardResult.SUCCESS
        notices.dismissReports(shown, "Judge") shouldBe BoardResult.ALREADY_APPLIED
        val next = checkNotNull(notices.get(id))
        next.pendingReports shouldBe 1
        notices.dismissReports(next, "Judge") shouldBe BoardResult.SUCCESS
        other.rate(original, "ReaderOne", 0) shouldBe BoardResult.ALREADY_APPLIED
        other.refresh()
        val reviewed = checkNotNull(other.get(id))
        reviewed.pendingReports shouldBe 0
        reviewed.reports shouldBe setOf("ReaderOne", "ReaderTwo")
    }

    "retains a removal tombstone until old backends can no longer show the legacy row" {
        val fixture = NoticeFixture()
        val id = fixture.seedLegacy()
        fixture.notices.refresh()
        val original = checkNotNull(fixture.notices.get(id))
        fixture.notices.remove(original) shouldBe BoardResult.SUCCESS
        fixture.seedLegacy(id, "Late old writer")

        val freshBackend = fixture.backend()
        freshBackend.refresh()
        freshBackend.get(id) shouldBe null
        freshBackend.clean(fixture.now)
        checkNotNull(freshBackend.records.read(id)).removedAt shouldBe fixture.now
        fixture.now += TimeUnit.DAYS.toMillis(30) + 1
        freshBackend.clean(fixture.now)
        freshBackend.refresh()
        freshBackend.records.read(id) shouldBe null
        freshBackend.get(id) shouldBe null
    }
})

private const val NOTICE_LIFETIME_SECONDS = 259_200
private const val NOTICE_TEST_TIMEOUT_MILLIS = 5_000L
private const val AUTHOR_NAME = "NoticeAuthor"
private const val PUBLISH_MINOR = 500L
private const val EDIT_MINOR = 100L

private fun noticeDraft(title: String = "Offer", text: String = "Message"): BoardDraft =
    BoardDraft(title, text, BoardEntryType.INFO, BarColor.BLUE, ItemIcon.of(Material.PAPER, 0))

private data class NoticeDebit(val player: UUID, val amount: Long, val kind: BoardTransfer, val operation: UUID) {
    fun confirmed() = TransferEvidence(TransferStatus.CONFIRMED, 100_000, 100_000 + amount)
}

private class NoticeTestWallet : BoardWallet {
    val calls = CopyOnWriteArrayList<NoticeDebit>()
    var reply: (NoticeDebit) -> CompletionStage<TransferEvidence> = { CompletableFuture.completedFuture(it.confirmed()) }

    override fun transfer(
        playerId: UUID, amountMinor: Long, kind: BoardTransfer, operationId: UUID, valid: () -> Boolean,
        saveOpening: (Double) -> CompletionStage<Boolean>,
    ): CompletionStage<TransferEvidence> {
        return saveOpening(100_000.0).thenCompose {
            if (!it || !valid()) return@thenCompose CompletableFuture.completedFuture(TransferEvidence(TransferStatus.REJECTED, code = "stale"))
            val debit = NoticeDebit(playerId, amountMinor, kind, operationId)
            calls += debit
            reply(debit)
        }
    }
}

private class NoticeFixture {
    val redis = InMemoryRedis()
    val wallet = NoticeTestWallet()
    val author: UUID = UUID.randomUUID()
    var now: Long = System.currentTimeMillis()
    val notices = backend()

    fun backend(client: RedisOperations = redis) = BoardNotices(client, wallet) { now }

    fun quote(original: BoardEntryData? = null) = BoardQuote(
        costMinor = if (original == null) PUBLISH_MINOR else EDIT_MINOR,
        lifetimeSeconds = NOTICE_LIFETIME_SECONDS,
        allowed = true,
        unlockRank = "Rank",
        original = original,
        issuedAt = now,
    )

    suspend fun publish(title: String): BoardEntryData {
        val quote = quote()
        notices.buy(author, AUTHOR_NAME, noticeDraft(title), quote) { true } shouldBe BoardResult.SUCCESS
        return checkNotNull(notices.get(quote.operation))
    }

    fun seedLegacy(id: UUID = UUID.randomUUID(), title: String = "Original notice"): UUID {
        // The serialized fields on old backends predate BoardEntryData.revision.
        val json = """
            {"entryUuid":"$id","playerUuid":"$author","playerName":"$AUTHOR_NAME","type":"INFO",
            "text":"Old body","title":"$title","icon":{"material":"PAPER","modelData":0},"color":"YELLOW",
            "timestamp":$now,"lastShown":0,"positiveRatings":["Reader"],"negativeRatings":[],"reports":["Reporter"]}
        """.trimIndent()
        redis.saveMap("arc.board", mapOf(id.toString() to json))
        return id
    }
}

/** Separate server-side clients submit their first compare-and-set against the same backing hash. */
private class NoticeCasRace(private val shared: InMemoryRedis) {
    val arrivals = AtomicInteger()
    private val ready = CompletableFuture<Unit>()

    fun client(): RedisOperations = object : RedisOperations by shared {
        private val firstWrite = AtomicBoolean(true)

        override fun compareAndSetMapEntry(
            key: String, mapKey: String, expectedValue: String?, replacementValue: String?,
        ): CompletableFuture<Boolean> {
            if (!firstWrite.compareAndSet(true, false)) {
                return shared.compareAndSetMapEntry(key, mapKey, expectedValue, replacementValue)
            }
            if (arrivals.incrementAndGet() == 2) ready.complete(Unit)
            return ready.thenCompose { shared.compareAndSetMapEntry(key, mapKey, expectedValue, replacementValue) }
        }
    }
}

package ru.arc.radio

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.UUID

class RadioInboxTest : FunSpec({
    val id = UUID.randomUUID()
    val successor = UUID.randomUUID()

    test("reorders fresh batches within the live buffer and ignores duplicate or expired frames") {
        val inbox = RadioInbox()
        inbox.offer("spawn", batch(id, 2, 1100, 2, 3), 0, 1100)
        inbox.offer("spawn", batch(id, 0, 1050, 0, 1, 9), 20_000_000, 1100)
        inbox.poll(140_000_000) shouldBe emptyList()
        inbox.sample(160_000_000) shouldBe 0
        inbox.sample(180_000_000) shouldBe 1
        inbox.sample(200_000_000) shouldBe 2
        inbox.sample(220_000_000) shouldBe 3
        inbox.offer("spawn", batch(id, 4, 1000, 4), 230_000_000, 3200)
        inbox.poll(240_000_000) shouldBe emptyList()
    }

    test("a delayed stop for an old broadcast cannot stop its successor") {
        val inbox = RadioInbox()
        inbox.offer("spawn", batch(id, 0, 1000, 1), 0, 1000)
        inbox.offer("spawn", batch(id, 1, 1010), 20_000_000, 1010)
        inbox.stations(20_000_000) shouldBe emptyList()
        inbox.offer("spawn", batch(id, 0, 1000, 1), 30_000_000, 1010)
        inbox.stations(30_000_000) shouldBe emptyList()
        inbox.offer("spawn", batch(successor, 0, 1100, 8), 100_000_000, 1100)
        inbox.offer("spawn", batch(id, 1, 1010), 110_000_000, 1110)
        inbox.stations(110_000_000).single().id shouldBe successor
        inbox.sample(260_000_000) shouldBe 8
    }

    test("a paused source resumes on the first new frame even when the audio worker kept polling") {
        val inbox = RadioInbox()
        for (ms in 0L..1_580L step 20) {
            if (ms <= 400 && ms % 100 == 0L) {
                val first = ms / 20
                inbox.offer("spawn", batch(id, first, ms, 0, 1, 2, 3, 4), ms * 1_000_000, ms)
            }
            inbox.poll(ms * 1_000_000)
        }
        inbox.offer("spawn", batch(id, 20, 400, 0, 1, 2, 3, 4), 1_590_000_000, 1590)
        inbox.stations(1_590_000_000) shouldBe emptyList()
        inbox.offer("spawn", batch(id, 25, 1600, 25, 26, 27, 28, 29), 1_600_000_000, 1600)
        inbox.stations(1_600_000_000).single().id shouldBe id
        inbox.sample(1_760_000_000) shouldBe 25
        inbox.sample(1_780_000_000) shouldBe 26
    }

    test("late listeners join the current position and resume after a temporary Redis gap") {
        val inbox = RadioInbox()
        inbox.offer("survival", batch(id, 500, 1000, 5), 0, 1000)
        inbox.sample(160_000_000) shouldBe 5
        inbox.stations(850_000_000) shouldBe emptyList()
        inbox.offer("survival", batch(id, 541, 1900, 9), 900_000_000, 1900)
        inbox.offer("survival", batch(id, 540, 1850, 8), 920_000_000, 1900)
        inbox.sample(1_060_000_000) shouldBe 8
        inbox.sample(1_080_000_000) shouldBe 9
    }
})

private fun batch(id: UUID, first: Long, sentAt: Long, vararg frames: Int) =
    RadioBatch(id, null, "track", first, sentAt, frames.map { byteArrayOf(it.toByte()) })

private fun RadioInbox.sample(at: Long) = poll(at).single().opus.single().toInt()

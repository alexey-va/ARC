package ru.arc.radio

import java.util.TreeMap
import java.util.UUID

private const val BUFFER_NANOS = 160_000_000L
private const val IDLE_NANOS = 800_000_000L
private const val MESSAGE_AGE_MS = 2_000L
private const val BUFFER_FRAMES = 24L

internal data class IncomingRadio(val origin: String, val id: UUID, val track: String)
internal data class IncomingRadioFrame(val id: UUID, val opus: ByteArray)

/** One bounded live buffer per validated Redis origin. All inputs are detached from Paper. */
internal class RadioInbox {
    private val sources = mutableMapOf<String, Feed>()

    @Synchronized
    fun offer(origin: String, batch: RadioBatch, now: Long, wallTime: Long) {
        if (batch.sentAt !in (wallTime - MESSAGE_AGE_MS)..(wallTime + MESSAGE_AGE_MS)) return
        val previous = sources[origin]
        if (previous == null || previous.radio.id != batch.id) {
            if (previous != null && batch.sentAt <= previous.latestSentAt) return
            val incoming = IncomingRadio(origin, batch.id, batch.track)
            sources[origin] = Feed(incoming, batch.firstFrame, now + BUFFER_NANOS, now, batch.sentAt)
        }
        val feed = sources.getValue(origin)
        feed.latestSentAt = maxOf(feed.latestSentAt, batch.sentAt)
        if (batch.frames.isEmpty()) {
            feed.stop()
            return
        }
        if (feed.stopped || feed.radio.track != batch.track) return
        if (feed.expired) {
            if (batch.firstFrame + batch.frames.size <= feed.next) return
            feed.expired = false
            feed.playing = false
            feed.next = maxOf(feed.next, batch.firstFrame)
            feed.readyAt = now + BUFFER_NANOS
        } else if (!feed.playing && feed.next - batch.firstFrame in 1 until BUFFER_FRAMES) {
            feed.next = maxOf(feed.floor, batch.firstFrame)
            while (feed.frames.isNotEmpty() && feed.frames.lastKey() - feed.next >= BUFFER_FRAMES) {
                feed.frames.pollLastEntry()
            }
        }
        batch.frames.forEachIndexed { index, opus ->
            val position = batch.firstFrame + index
            if (position - feed.next in 0 until BUFFER_FRAMES && feed.frames.putIfAbsent(position, opus) == null) {
                feed.receivedEnd = maxOf(feed.receivedEnd, position + 1)
                feed.lastReceivedAt = now
            }
        }
    }

    @Synchronized
    fun stations(now: Long): List<IncomingRadio> = liveFeeds(now).map(Feed::radio)

    @Synchronized
    fun poll(now: Long): List<IncomingRadioFrame> = liveFeeds(now).mapNotNull { feed ->
        if (now < feed.readyAt || feed.next == Long.MAX_VALUE) return@mapNotNull null
        feed.playing = true
        val frame = feed.frames.remove(feed.next++)
        feed.floor = feed.next
        frame?.let { IncomingRadioFrame(feed.radio.id, it) }
    }

    private fun liveFeeds(now: Long): List<Feed> = sources.values.filter { feed ->
        if (!feed.stopped && !feed.expired && now - feed.lastReceivedAt > IDLE_NANOS) {
            // Polling runs through short gaps, but a disconnected source publishes no frames.
            // Resume after the last real packet and ignore old batches that arrive late.
            feed.next = feed.receivedEnd
            feed.floor = feed.receivedEnd
            feed.frames.clear()
            feed.expired = true
        }
        !feed.stopped && !feed.expired
    }

    @Synchronized
    fun fail(id: UUID): Boolean {
        val feed = sources.values.firstOrNull { it.radio.id == id && !it.stopped } ?: return false
        feed.stop()
        return true
    }

    private class Feed(
        val radio: IncomingRadio,
        var next: Long,
        var readyAt: Long,
        var lastReceivedAt: Long,
        var latestSentAt: Long,
    ) {
        val frames = TreeMap<Long, ByteArray>()
        var receivedEnd = next
        var floor = 0L
        var stopped = false
        var expired = false
        var playing = false

        fun stop() {
            stopped = true
            frames.clear()
        }
    }
}

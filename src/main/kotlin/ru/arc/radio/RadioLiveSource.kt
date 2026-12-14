package ru.arc.radio

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

/** One broadcast keeps its channel and sequence numbers across separate HTTP connections. */
internal class RadioLiveSource(private val open: () -> RadioStream) : AutoCloseable {
    enum class State { CONNECTING, PLAYING, RECONNECTING }

    @Volatile var state = State.CONNECTING
        private set
    @Volatile private var connection: RadioStream? = null
    private val stopped = CountDownLatch(1)

    fun read(consume: (ShortArray) -> Unit) {
        var delay = 1L
        while (stopped.count != 0L) {
            var frames = 0
            val stream = open()
            connection = stream
            try {
                stream.use {
                    if (stopped.count == 0L) return
                    it.read { samples ->
                        if (stopped.count != 0L) {
                            if (++frames == 1) state = State.PLAYING
                            consume(samples)
                        }
                    }
                }
            } catch (failure: RadioImportException) {
                throw failure
            } catch (_: IOException) {
                // Initial failures return control to the presenter. An established station may come back.
                if (state == State.CONNECTING) throw RadioImportException("Не удалось подключиться к станции.")
            } finally {
                connection = null
            }
            if (stopped.count == 0L) return
            if (state == State.CONNECTING) throw RadioImportException("Станция не передала звук.")
            state = State.RECONNECTING
            // A station dropping after just a few packets must not cause a tight reconnect loop.
            if (frames >= 500) delay = 1L
            if (stopped.await(delay, SECONDS)) return
            delay = minOf(30L, delay * 2)
        }
    }

    override fun close() {
        stopped.countDown()
        connection?.close()
    }
}

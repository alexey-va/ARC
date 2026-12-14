package ru.arc.radio

import javazoom.jl.decoder.JavaLayerException
import okhttp3.Call
import okhttp3.Response
import okio.AsyncTimeout
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.util.concurrent.TimeUnit.SECONDS

private const val FRAME_SAMPLES = 960
private const val MAX_ID3_BYTES = 2L * 1024 * 1024
private const val MAX_BYTES_WITHOUT_PCM = 64L * 1024
private const val UNSUPPORTED = "Нужна прямая ссылка на MP3-поток радиостанции."

/** One connection on the audio worker. The caller owns pacing, mutable frames and any reconnects. */
internal class RadioStream(private val url: String, private val calls: Call.Factory = RadioDownload.client) : AutoCloseable {
    @Volatile private var closed = false
    @Volatile private var active: Call? = null

    fun read(consume: (ShortArray) -> Unit) {
        if (closed) return
        // A trickle of bytes can evade socket timeouts. Bound time to actual PCM, including redirects.
        val watchdog = object : AsyncTimeout() {
            override fun timedOut() = close()
        }
        watchdog.timeout(15, SECONDS)
        watchdog.enter()
        try {
            RadioDownload.receive(url, calls, ::track) { response ->
                val source = audioSource(response)
                val mp3 = source.skipInitialTag()
                seekFrame(mp3)
                decode { RadioAudioImport.openMp3(mp3.inputStream()) }.use { pcm ->
                    val bytes = ByteArray(FRAME_SAMPLES * Short.SIZE_BYTES)
                    val samples = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN).asShortBuffer()
                    while (!closed && decode { pcm.readNBytes(bytes, 0, bytes.size) } == bytes.size) {
                        if (watchdog.exit() || closed) return@use
                        source.resetBudget()
                        consume(ShortArray(FRAME_SAMPLES).also { samples.get(0, it) })
                        watchdog.enter()
                    }
                }
            }
        } catch (failure: IOException) {
            if (closed) return
            // Network errors may include a URL with signed query parameters, even in a nested cause.
            if (failure is RadioImportException) throw RadioImportException(failure.message ?: UNSUPPORTED)
            throw IOException("Соединение с радиостанцией прервалось.")
        } finally {
            watchdog.exit()
            active = null
        }
    }

    private fun track(call: Call) {
        active = call
        if (closed) {
            call.cancel()
            throw IOException()
        }
    }

    override fun close() {
        closed = true
        active?.cancel()
    }
}

private fun audioSource(response: Response): RadioAudioSource {
    val type = response.header("Content-Type") ?: response.body.contentType()?.toString()
    when (type?.substringBefore(';')?.trim()?.lowercase()) {
        null, "audio/mpeg", "audio/mp3", "audio/x-mpeg", "audio/x-mp3", "audio/mpeg3", "application/octet-stream" -> Unit
        else -> throw RadioImportException(UNSUPPORTED)
    }
    val intervals = response.headers("icy-metaint")
    val interval = if (intervals.isEmpty()) Long.MAX_VALUE else {
        intervals.singleOrNull()?.toIntOrNull()?.takeIf { it > 0 }?.toLong()
            ?: throw RadioImportException("Станция передала некорректный интервал ICY.")
    }
    return RadioAudioSource(response.body.source(), interval)
}

// A live stream may start mid-frame. Never let JLayer allocate a tag from an untrusted ID3 length.
private fun seekFrame(source: BufferedSource) {
    val probe = source.peek()
    if (probe.exhausted()) throw EOFException()
    if (!probe.request(4)) throw RadioImportException(UNSUPPORTED)
    var header = probe.readInt()
    var skipped = 0L
    while (!RadioAudioImport.isMp3Frame(header)) {
        if (probe.exhausted()) throw RadioImportException(UNSUPPORTED)
        header = (header shl 8) or (probe.readByte().toInt() and 0xff)
        skipped++
    }
    source.skip(skipped)
}

private inline fun <T> decode(read: () -> T): T = try {
    read()
} catch (failure: JavaLayerException) {
    // JLayer 1.0.1 wraps source failures in getException(), sometimes twice, rather than getCause().
    var error: Throwable? = failure
    while (error is JavaLayerException) error = error.exception
    if (error is IOException) throw error
    throw RadioImportException(UNSUPPORTED)
} catch (_: RuntimeException) {
    throw RadioImportException(UNSUPPORTED)
}

/** The scan limit includes skipped ICY metadata and also applies when JLayer loses sync mid-broadcast. */
private class RadioAudioSource(private val input: BufferedSource, private val interval: Long) : ForwardingSource(input) {
    private var remaining = interval
    private var budget = MAX_BYTES_WITHOUT_PCM

    fun skipInitialTag(): BufferedSource {
        val audio = buffer()
        if (audio.request(4)) {
            val length = RadioAudioImport.id3Length(DataInputStream(audio.peek().inputStream()))
            if (length > MAX_ID3_BYTES) throw RadioImportException("Тег ID3 в потоке больше 2 МиБ.")
            // Credit only the declared tag. ICY and any bytes read ahead still count against the scan limit.
            budget += length
            audio.skip(length)
        }
        return audio
    }

    fun resetBudget() {
        budget = MAX_BYTES_WITHOUT_PCM
    }

    override fun read(sink: Buffer, byteCount: Long): Long {
        if (budget <= 0) throw RadioImportException(UNSUPPORTED)
        if (remaining == 0L) {
            val size = (input.readByte().toInt() and 0xff) * 16L
            budget -= size + 1
            if (budget <= 0) throw RadioImportException(UNSUPPORTED)
            input.skip(size)
            remaining = interval
        }
        val count = input.read(sink, minOf(byteCount, remaining, budget))
        if (count > 0) {
            remaining -= count
            budget -= count
        }
        return count
    }
}

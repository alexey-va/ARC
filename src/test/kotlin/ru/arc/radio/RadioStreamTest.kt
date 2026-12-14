package ru.arc.radio

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import okhttp3.Call
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

private const val STATION = "https://station.example.com/live?token=private"

class RadioStreamTest : FreeSpec({
    "converts mono and stereo MP3 to independent mutable 20 ms frames at 48 kHz" {
        for (rate in listOf(44_100, 48_000)) for (stereo in listOf(false, true)) {
            val audio = radioMp3(rate = rate, stereo = stereo)
            val client = fixtureClient { reply(it, 200).body(audio.toResponseBody()).build() }
            var frames = 0
            RadioStream(STATION, client).use { stream ->
                stream.read { samples ->
                    samples.size shouldBe 960
                    samples.all { it == 0.toShort() } shouldBe true
                    samples.fill(1)
                    frames++
                }
            }
            frames shouldBe (if (rate == 44_100) 15 else 14)
        }
    }

    "follows an HTTPS redirect, joins mid-frame and strips interleaved ICY blocks including empty ones" {
        // One nonzero spectral coefficient on the left, right channel silent. A mono mix halves the peak.
        val tone = "0000000702e40020018000000000000000001c0b900080060000000000000000f5e8".hexToByteArray()
        val mp3 = radioMp3()
        repeat(12) { tone.copyInto(mp3, it * 417 + 4) }
        val audio = ByteArray(97) + mp3
        val wire = Buffer()
        for (start in audio.indices step 113) {
            val length = minOf(113, audio.size - start)
            wire.write(audio, start, length)
            if (length == 113) {
                val blocks = start / 113 % 3
                wire.writeByte(blocks).write(ByteArray(blocks * 16) { 0x7f })
            }
        }
        val hosts = mutableListOf<String>()
        val client = fixtureClient { request ->
            hosts += request.url.host
            request.header("Connection") shouldBe "close"
            request.header("Icy-MetaData") shouldBe "1"
            request.header("Accept-Encoding") shouldBe "identity"
            if (hosts.size == 1) reply(request, 302).header("Location", "https://edge.example.com/live").build()
            else reply(request, 200).header("Content-Type", "Audio/MPEG; charset=utf-8")
                .header("Icy-MetaInt", "113").body(wire.asResponseBody()).build()
        }
        var frames = 0
        var peak = 0
        RadioStream(STATION, client).read { samples ->
            peak = maxOf(peak, samples.max().toInt())
            frames++
        }
        hosts shouldBe listOf("station.example.com", "edge.example.com")
        frames shouldBe 15
        (peak in 2_800..3_000) shouldBe true
    }

    "skips a 233 KiB leading ID3 tag independently of the MP3 sync limit" {
        // The synchsafe length 00 0e 48 00 excludes the 10-byte header and the optional v2.4 footer.
        val header = "494433040010000e4800".hexToByteArray()
        val footer = "334449040010000e4800".hexToByteArray()
        val wire = Buffer().write(header).write(ByteArray(233 * 1024)).write(footer)
            .write(ByteArray(60 * 1024)).write(radioMp3())
        val client = fixtureClient {
            reply(it, 200).body(liveBody { sink, count -> wire.read(sink, minOf(count, 997L)) }).build()
        }
        var frames = 0
        RadioStream(STATION, client).read { frames++ }
        frames shouldBe 15
    }

    "rejects oversized or malformed initial ID3 instead of scanning it for embedded audio" {
        for (header in listOf(
            "49443304000001000000", // 2 MiB of payload, plus the header.
            "49443303000000008000", // A size byte uses the reserved high bit.
            "49443305000000000000", // Unsupported ID3 version.
        )) {
            val payload = header.hexToByteArray() + radioMp3()
            val client = fixtureClient { reply(it, 200).body(payload.toResponseBody()).build() }
            shouldThrow<RadioImportException> { RadioStream(STATION, client).read { error("unexpected PCM") } }
        }
    }

    "rejects unsafe redirects, unsupported formats and malformed ICY without exposing the station URL" {
        val clients = listOf(
            fixtureClient { reply(it, 302).header("Location", "https://127.0.0.1/secret").build() },
            fixtureClient { reply(it, 404).build() },
            fixtureClient { reply(it, 200).header("Content-Type", "audio/aac").build() },
            fixtureClient { reply(it, 200).header("Content-Encoding", "gzip").build() },
            fixtureClient { reply(it, 200).header("icy-metaint", "0").build() },
            fixtureClient { reply(it, 200).header("icy-metaint", "1").addHeader("icy-metaint", "2").build() },
            fixtureClient { reply(it, 200).body("#EXTM3U\n$STATION".toResponseBody()).build() },
            fixtureClient { reply(it, 200).body(byteArrayOf(73, 68, 51, 4, 0, 0, 127, 127, 127, 127).toResponseBody()).build() },
        )
        for (client in clients) {
            val failure = shouldThrow<RadioImportException> { RadioStream(STATION, client).read { error("unexpected PCM") } }
            failure.message.orEmpty().contains("private") shouldBe false
            failure.cause shouldBe null
        }
    }

    "keeps transient upstream and decoder I/O errors retryable and sanitized" {
        var frames = 0
        val prefix = Buffer().write(radioMp3())
        val clients = listOf(
            fixtureClient { reply(it, 503).build() },
            fixtureClient { throw IOException(STATION) },
            fixtureClient {
                reply(it, 200).body(liveBody { sink, count ->
                    if (prefix.exhausted()) throw IOException(STATION)
                    prefix.read(sink, count)
                }).build()
            },
        )
        for (client in clients) {
            val failure = shouldThrow<IOException> { RadioStream(STATION, client).read { frames++ } }
            (failure is RadioImportException) shouldBe false
            failure.message.orEmpty().contains("private") shouldBe false
            failure.cause shouldBe null
        }
        (frames > 0) shouldBe true
    }

    "caps unsynchronized input before the first frame and after audio has started" {
        for (started in listOf(false, true)) {
            val prefix = if (started) Buffer().write(radioMp3()) else Buffer()
            var garbage = 0L
            val client = fixtureClient {
                reply(it, 200).body(liveBody { sink, count ->
                    if (!prefix.exhausted()) return@liveBody prefix.read(sink, count)
                    garbage += count
                    check(garbage <= 96L * 1024)
                    sink.write(ByteArray(count.toInt()))
                    count
                }).build()
            }
            var frames = 0
            shouldThrow<RadioImportException> { RadioStream(STATION, client).read { frames++ } }
            (frames > 0) shouldBe started
        }
    }

    "delivers from a never-ending station without buffering it and stops even with more PCM available" {
        var reads = 0
        val client = fixtureClient {
            reply(it, 200).body(liveBody { sink, count ->
                check(++reads <= 3)
                val packet = radioMp3()
                check(packet.size <= count)
                sink.write(packet)
                packet.size.toLong()
            }).build()
        }
        val stream = RadioStream(STATION, client)
        var frames = 0
        stream.read {
            frames++
            stream.close()
        }
        frames shouldBe 1
    }

    "close prevents a queued request and cancels the active call during a blocked read" {
        val queued = RadioStream(STATION, Call.Factory { error("request after close") })
        queued.close()
        queued.read { error("unexpected PCM") }

        val reading = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val client = fixtureClient {
            reply(it, 200).body(liveBody { _, _ ->
                reading.countDown()
                check(cancelled.await(3, SECONDS))
                throw IOException("cancelled")
            }).build()
        }
        val stream = RadioStream(STATION, Call.Factory { request ->
            val call = client.newCall(request)
            object : Call by call {
                override fun cancel() {
                    call.cancel()
                    cancelled.countDown()
                }
            }
        })
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val worker = executor.submit { stream.read { error("unexpected PCM") } }
            reading.await(3, SECONDS) shouldBe true
            stream.close()
            worker.get(3, SECONDS)
        }
    }
})

// 128 kbps MPEG-1 Layer III frames with silent side information and no bit reservoir.
internal fun radioMp3(frames: Int = 12, rate: Int = 44_100, stereo: Boolean = true): ByteArray {
    val size = 144 * 128_000 / rate
    val header = 0xfffb9000.toInt() or (if (rate == 48_000) 0x400 else 0) or (if (stereo) 0 else 0xc0)
    return ByteBuffer.allocate(size * frames).apply {
        repeat(frames) { putInt(it * size, header) }
    }.array()
}

private fun liveBody(readBytes: (Buffer, Long) -> Long) = object : Source {
    override fun timeout() = Timeout.NONE
    override fun close() = Unit
    override fun read(sink: Buffer, byteCount: Long) = readBytes(sink, byteCount)
}.buffer().asResponseBody()

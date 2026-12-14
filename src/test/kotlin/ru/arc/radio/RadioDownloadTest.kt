package ru.arc.radio

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import okhttp3.Dns
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.file.Files
import java.nio.file.Path

class RadioDownloadTest : FreeSpec({
    "validates a saved station syntactically without resolving its hostname" {
        RadioDownload.validateUrl("https://station.example.invalid/live?token=private")
        for (link in listOf(
            "http://station.example.invalid", "https://127.0.0.1", "https://dj:private@example.invalid",
            "https://example.invalid:8000", "https://example.invalid/invalid path?token=private",
        )) {
            val failure = shouldThrow<RadioImportException> { RadioDownload.validateUrl(link) }
            failure.message.orEmpty().contains("private") shouldBe false
            failure.cause shouldBe null
        }
    }

    "follows bounded HTTPS redirects and streams a file into the existing temp path" {
        withTarget { target ->
            val requests = mutableListOf<Request>()
            val client = fixtureClient { request ->
                requests += request
                when (requests.size) {
                    1 -> reply(request, 302).header("Location", "../next.wav").build()
                    2 -> reply(request, 307).header("Location", "//cdn.example.com/track.wav").build()
                    else -> reply(request, 200).body(byteArrayOf(1, 2, 3).toResponseBody()).build()
                }
            }
            RadioDownload.download("https://media.example.com:443/library/start.wav?part=1", target, client)

            Files.readAllBytes(target).toList() shouldBe listOf<Byte>(1, 2, 3)
            requests.map { it.url.host + it.url.encodedPath } shouldBe listOf(
                "media.example.com/library/start.wav", "media.example.com/next.wav", "cdn.example.com/track.wav",
            )
            requests.map { it.header("Accept-Encoding") } shouldBe List(3) { "identity" }
            requests.map { it.header("Connection") } shouldBe List(3) { "close" }
            requests.map { it.header("Authorization") } shouldBe List(3) { null }
        }
    }

    "rejects ambiguous links and unsafe redirect destinations before a further request" {
        val badLinks = listOf(
            "http://media.example.com/track.wav", "https://media.example.com:444/track.wav",
            "https://user@media.example.com/track.wav", "https://@media.example.com/track.wav",
            "https://192.0.2.1/track.wav", "https://0300.0.2.1/track.wav", "https://0xc0.0.2.0x01/track.wav",
            "https://[2001:db8::1]/track.wav", "https://example/track.wav", "https:////media.example.com/track.wav",
        )
        withTarget { target ->
            var requests = 0
            var location = ""
            val client = fixtureClient { request ->
                requests++
                reply(request, 302).header("Location", location).build()
            }
            for (link in badLinks) {
                shouldThrow<RadioImportException> { RadioDownload.download(link, target, client) }
            }
            shouldThrow<RadioImportException> { RadioDownload.download("https://media.example.com/" + "a".repeat(8_192), target, client) }
            requests shouldBe 0

            for (link in badLinks + listOf("///cdn.example.com/track.wav", "//:@cdn.example.com/track.wav")) {
                location = link
                val before = requests
                shouldThrow<RadioImportException> { RadioDownload.download("https://media.example.com/track.wav", target, client) }
                requests shouldBe before + 1
            }

            requests = 0
            location = "/loop.wav"
            val failure = shouldThrow<RadioImportException> { RadioDownload.download("https://media.example.com/track.wav", target, client) }
            failure.message shouldBe "Слишком много перенаправлений."
            requests shouldBe 4
        }
    }

    "pins one public DNS answer and rejects mixed and special-purpose addresses" {
        val v4 = InetAddress.ofLiteral("93.184.215.14")
        val v6 = InetAddress.ofLiteral("2606:4700::1")
        val dns = RadioDownload.publicDns(Dns { name ->
            name shouldBe "media.example.com."
            listOf(v4, v6)
        })
        dns.lookup("media.example.com") shouldBe listOf(v4)
        RadioDownload.publicDns(Dns { listOf(v6) }).lookup("cdn.example.com") shouldBe listOf(v6)
        val blocked = listOf(
            "0.1.1.1", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.0.1", "172.31.0.1", "192.168.0.1",
            "198.18.0.1", "198.51.100.1", "224.0.0.1", "240.0.0.1", "::", "::1", "::ffff:192.168.0.1",
            "64:ff9b::1", "2001:0::1", "2001:db8::1", "2002::1", "3fff::1", "fc00::1", "fe80::1", "ff00::1",
        )
        for (literal in blocked) {
            val mixed = RadioDownload.publicDns(Dns { listOf(v4, InetAddress.ofLiteral(literal)) })
            shouldThrow<RadioImportException> { mixed.lookup("media.example.com") }
        }
        val missing = RadioDownload.publicDns(Dns { throw UnknownHostException("internal resolver detail") })
        val failure = shouldThrow<UnknownHostException> { missing.lookup("media.example.com") }
        failure.message shouldBe "Не удалось найти домен из ссылки."
        failure.cause shouldBe null
    }

    "caps declared and streamed size and returns sanitized HTTP and I/O errors" {
        val limit = 32L * 1024 * 1024
        val url = "https://media.example.com/track.wav?part=1"
        withTarget { target ->
            val tooLarge = fixtureClient { reply(it, 200).body(streamingBody(1, limit + 1)).build() }
            shouldThrow<RadioImportException> { RadioDownload.download(url, target, tooLarge) }
            Files.size(target) shouldBe 0L

            val unknownLength = fixtureClient { reply(it, 200).body(streamingBody(limit + 1)).build() }
            shouldThrow<RadioImportException> { RadioDownload.download(url, target, unknownLength) }
            Files.size(target) shouldBe limit

            val exact = fixtureClient { reply(it, 200).body(streamingBody(limit)).build() }
            RadioDownload.download(url, target, exact)
            Files.size(target) shouldBe limit

            val httpError = fixtureClient { reply(it, 403).build() }
            shouldThrow<RadioImportException> { RadioDownload.download(url, target, httpError) }.message shouldBe
                "Удалённый сервер вернул HTTP 403."

            val ioError = fixtureClient { throw IOException("unsanitized URL: ${it.url}") }
            val failure = shouldThrow<RadioImportException> { RadioDownload.download(url, target, ioError) }
            failure.message shouldBe "Не удалось скачать файл по ссылке."
            failure.cause shouldBe null
        }
    }
})

internal fun fixtureClient(respond: (Request) -> Response): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor { chain -> respond(chain.request()) }
    .build()

internal fun reply(request: Request, code: Int): Response.Builder = Response.Builder()
    .request(request)
    .protocol(Protocol.HTTP_1_1)
    .code(code)
    .message("upstream detail")
    .body(ByteArray(0).toResponseBody())

private fun streamingBody(size: Long, declared: Long = -1): ResponseBody = object : ResponseBody() {
    private val stream = object : Source {
        private val zeroes = ByteArray(8_192)
        private var remaining = size

        override fun timeout() = Timeout.NONE
        override fun close() = Unit
        override fun read(sink: Buffer, byteCount: Long): Long {
            if (remaining == 0L) return -1
            val count = minOf(remaining, byteCount, zeroes.size.toLong()).toInt()
            sink.write(zeroes, 0, count)
            remaining -= count
            return count.toLong()
        }
    }.buffer()

    override fun contentType(): MediaType? = null
    override fun contentLength() = declared
    override fun source() = stream
}

private inline fun withTarget(test: (Path) -> Unit) {
    val path = Files.createTempFile("arc-radio-download-test-", ".tmp")
    try {
        test(path)
    } finally {
        Files.deleteIfExists(path)
    }
}

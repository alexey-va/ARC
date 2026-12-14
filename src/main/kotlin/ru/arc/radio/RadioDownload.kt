package ru.arc.radio

import okhttp3.Call
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.util.concurrent.TimeUnit.SECONDS
import javax.net.SocketFactory

internal class RadioImportException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Shared HTTPS policy for downloaded tracks and live radio. Only URL syntax is checked on Paper. */
internal object RadioDownload {
    private const val MAX_URL_LENGTH = 8_192
    private const val MAX_BYTES = 32L * 1024 * 1024
    private const val MAX_REDIRECTS = 3
    private const val TIMEOUT_MESSAGE = "Истекло время загрузки файла."
    private const val SIZE_MESSAGE = "Файл по ссылке превышает лимит 32 МиБ."
    private val domain = Regex("(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?\\.?")
    internal val client: Call.Factory by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(DirectSockets)
            .dns(publicDns(Dns.SYSTEM))
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, SECONDS)
            .readTimeout(5, SECONDS)
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // OkHttp 5.4 may still retry a 503 with Retry-After: 0.
                if (response.code == 503) response.newBuilder().removeHeader("Retry-After").build() else response
            }
            .build()
    }

    fun validateUrl(value: String) {
        resolveUrl(value)
    }

    fun download(url: String, target: Path) = download(url, target, client)

    internal fun download(url: String, target: Path, calls: Call.Factory) {
        try {
            receive(url, calls) { save(it.body, target) }
        } catch (failure: RadioImportException) {
            throw failure
        } catch (_: UnknownHostException) {
            throw RadioImportException("Не удалось найти домен из ссылки.")
        } catch (_: InterruptedIOException) {
            throw RadioImportException(TIMEOUT_MESSAGE)
        } catch (_: IOException) {
            throw RadioImportException("Не удалось скачать файл по ссылке.")
        }
    }

    /** Live calls have a progress watchdog instead of a wall-clock limit on the whole song. */
    internal fun receive(
        url: String,
        calls: Call.Factory,
        onLiveCall: ((Call) -> Unit)? = null,
        consume: (Response) -> Unit,
    ) {
        val deadline = System.nanoTime() + SECONDS.toNanos(30)
        var current = resolveUrl(url)
        repeat(MAX_REDIRECTS + 1) { redirects ->
            if (onLiveCall == null && deadline - System.nanoTime() <= 0) throw RadioImportException(TIMEOUT_MESSAGE)
            val request = Request.Builder().url(current)
                .header("Connection", "close") // Ensure the next hop goes through DNS validation again.
                .header("Accept-Encoding", "identity")
            if (onLiveCall != null) request.header("Icy-MetaData", "1")
            val call = calls.newCall(request.build())
            if (onLiveCall == null) call.timeout().deadlineNanoTime(deadline) else onLiveCall(call)
            call.execute().use { response ->
                when (response.code) {
                    300, 301, 302, 303, 307, 308 -> {
                        if (redirects == MAX_REDIRECTS) throw RadioImportException("Слишком много перенаправлений.")
                        val location = response.headers("Location").singleOrNull()
                            ?: throw RadioImportException("Сервер вернул некорректное перенаправление.")
                        current = resolveUrl(location, current)
                    }
                    200 -> {
                        if (response.headers("Content-Encoding").any { !it.equals("identity", ignoreCase = true) }) {
                            throw RadioImportException("Сервер использует неподдерживаемое HTTP-сжатие.")
                        }
                        consume(response)
                        return
                    }
                    else -> {
                        val code = response.code
                        val message = "Удалённый сервер вернул HTTP $code."
                        if (onLiveCall != null && (code == 408 || code == 429 || code in 500..599)) throw IOException(message)
                        throw RadioImportException(message)
                    }
                }
            }
        }
    }

    private fun resolveUrl(value: String, base: HttpUrl? = null): HttpUrl {
        if (value.length !in 1..MAX_URL_LENGTH || value.isBlank()) throw invalidLink()
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            throw invalidLink()
        }
        if ((base == null || uri.isAbsolute || value.startsWith("//")) && uri.rawAuthority == null) {
            throw invalidLink()
        }
        val url = (if (base == null) value.toHttpUrlOrNull() else base.resolve(value)) ?: throw invalidLink()
        if (!url.isHttps || url.port != 443) {
            throw RadioImportException("Ссылка должна использовать HTTPS на порту 443.")
        }
        if (uri.rawAuthority?.contains('@') == true || url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty()) {
            throw RadioImportException("Уберите логин и пароль из ссылки.")
        }
        // Require a fully qualified name. The final label starts with a letter, excluding IPv4 literal variants.
        if (url.host.removeSuffix(".").length > 253 || !domain.matches(url.host)) {
            throw RadioImportException("В ссылке нужно указать публичное доменное имя.")
        }
        return url
    }

    internal fun publicDns(resolver: Dns): Dns = Dns { host ->
        val addresses = try {
            resolver.lookup(host.removeSuffix(".") + ".") // Absolute name, with no system search suffixes.
        } catch (_: UnknownHostException) {
            // The same domain can resolve again during a station outage.
            throw UnknownHostException("Не удалось найти домен из ссылки.")
        }
        if (addresses.isEmpty()) throw UnknownHostException("Не удалось найти домен из ссылки.")
        if (addresses.any { !isPublicAddress(it) }) {
            throw RadioImportException("Нужен публичный адрес станции или файла.")
        }
        // OkHttp uses the resolved address directly for the socket, and the original host for TLS.
        listOf(addresses.first())
    }

    private fun isPublicAddress(address: InetAddress): Boolean {
        val bytes = address.address
        val first = bytes[0].toUByte().toInt()
        val second = bytes[1].toUByte().toInt()
        val third = bytes[2].toUByte().toInt()
        // Exclude special-use ranges listed by IANA, including transition and documentation prefixes.
        return when (address) {
            is Inet4Address -> when (first) {
                0, 10, 127, in 224..255 -> false
                100 -> second !in 64..127
                169 -> second != 254
                172 -> second !in 16..31
                192 -> when (second) {
                    0 -> third != 0 && third != 2
                    31 -> third != 196
                    52 -> third != 193
                    88 -> third != 99
                    168 -> false
                    175 -> third != 48
                    else -> true
                }
                198 -> second !in 18..19 && (second != 51 || third != 100)
                203 -> second != 0 || third != 113
                else -> true
            }
            is Inet6Address -> {
                val prefix = (first shl 8) or second
                val fourth = bytes[3].toUByte().toInt()
                address.scopeId == 0 && when (prefix) {
                    0x2001 -> third >= 2 && !(third == 0x0d && fourth == 0xb8)
                    0x2002 -> false
                    0x2620 -> !(third == 0 && fourth == 0x4f && bytes[4] == 0x80.toByte() && bytes[5] == 0.toByte())
                    0x3fff -> third >= 0x10
                    in 0x2000..0x3ffe -> true
                    else -> false
                }
            }
            else -> false
        }
    }

    private fun save(body: ResponseBody, target: Path) {
        if (body.contentLength() > MAX_BYTES) throw RadioImportException(SIZE_MESSAGE)
        Files.newOutputStream(target, WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS).use { output ->
            val input = body.byteStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_BYTES) throw RadioImportException(SIZE_MESSAGE)
                output.write(buffer, 0, count)
            }
            if (total == 0L) throw RadioImportException("Сервер вернул пустой файл.")
        }
    }

    private fun invalidLink() = RadioImportException("Укажите прямую HTTPS-ссылку.")

    private object DirectSockets : SocketFactory() {
        // The JDK default Socket() can still consult the JVM SOCKS proxy selector.
        override fun createSocket(): Socket = Socket(Proxy.NO_PROXY)

        override fun createSocket(host: String, port: Int): Socket = unsupported()
        override fun createSocket(host: InetAddress, port: Int): Socket = unsupported()
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = unsupported()
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = unsupported()

        private fun unsupported(): Nothing = throw SocketException("Expected an unconnected radio socket")
    }
}

package ru.arc.radio

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import okhttp3.Dns
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

private const val TEST_URL = "https://radio.example.org/live"

class RadioLiveSourceTest : FreeSpec({
    "an established stream resumes after EOF and a temporary station outage" {
        var requests = 0
        val client = fixtureClient {
            if (++requests == 2) reply(it, 503).build()
            else reply(it, 200).body(radioMp3().toResponseBody()).build()
        }
        val source = RadioLiveSource { RadioStream(TEST_URL, client) }
        val frames = mutableListOf<Int>()
        source.use {
            source.state shouldBe RadioLiveSource.State.CONNECTING
            source.read {
                source.state shouldBe RadioLiveSource.State.PLAYING
                frames += requests
                if (requests == 3) source.close()
            }
        }
        frames shouldBe List(15) { 1 } + 3
        requests shouldBe 3
    }

    "a resolver outage after the first connection is recoverable" {
        var requests = 0
        val resolver = RadioDownload.publicDns(Dns { throw UnknownHostException(TEST_URL) })
        val client = fixtureClient {
            if (++requests == 2) resolver.lookup(it.url.host)
            reply(it, 200).body(radioMp3().toResponseBody()).build()
        }
        RadioLiveSource { RadioStream(TEST_URL, client) }.use { source ->
            source.read { if (requests == 3) source.close() }
        }
        requests shouldBe 3
    }

    "stop cancels the cooldown before it can open another connection" {
        var requests = 0
        val client = fixtureClient {
            requests++
            reply(it, 200).body(radioMp3().toResponseBody()).build()
        }
        RadioLiveSource { RadioStream(TEST_URL, client) }.use { source ->
            val playback = CompletableFuture.runAsync { source.read {} }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (source.state != RadioLiveSource.State.RECONNECTING && System.nanoTime() < deadline) Thread.sleep(5)
            source.state shouldBe RadioLiveSource.State.RECONNECTING
            source.close()
            playback.get(750, TimeUnit.MILLISECONDS)
            source.read { error("Stopped source must remain closed") }
            requests shouldBe 1
        }
    }

    "an initial connection error is actionable immediately and never leaks the URL" {
        var requests = 0
        val client = fixtureClient { requests++; throw IOException(TEST_URL) }
        RadioLiveSource { RadioStream(TEST_URL, client) }.use { source ->
            val failure = shouldThrow<RadioImportException> { source.read {} }
            failure.message shouldBe "Не удалось подключиться к станции."
            failure.cause shouldBe null
            requests shouldBe 1
        }
    }

    "permanent HTTP errors stop an established stream" {
        var requests = 0
        val client = fixtureClient {
            if (++requests == 1) reply(it, 200).body(radioMp3().toResponseBody()).build()
            else reply(it, 404).build()
        }
        RadioLiveSource { RadioStream(TEST_URL, client) }.use { source ->
            shouldThrow<RadioImportException> { source.read {} }.message shouldBe "Удалённый сервер вернул HTTP 404."
            requests shouldBe 2
        }
    }
})

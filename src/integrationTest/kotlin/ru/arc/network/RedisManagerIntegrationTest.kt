
package ru.arc.network

import com.google.gson.Gson
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.testcontainers.containers.GenericContainer
import org.junit.jupiter.api.Tag
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import ru.arc.ARC
import ru.arc.board.agreements.Agreement
import ru.arc.board.agreements.AgreementAction
import ru.arc.board.agreements.AgreementBook
import ru.arc.board.agreements.AgreementResult
import ru.arc.board.agreements.Party
import ru.arc.board.money.BoardWallet
import ru.arc.board.money.TransferEvidence
import ru.arc.board.money.TransferStatus
import ru.arc.hooks.cmi.IgnoreMirror
import ru.arc.hooks.cmi.IgnoreOptions
import ru.arc.redis.ChannelListener
import ru.arc.redis.RedisManager
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Integration tests for RedisManager using Testcontainers.
 *
 * Run this command from the repository root with JDK 25 and Docker running.
 *
 * ```
 * ./gradlew integrationTest --tests 'ru.arc.network.RedisManagerIntegrationTest'
 * ```
 *
 * On macOS, start the default Colima profile. The Gradle task uses its
 * socket at `~/.colima/default/docker.sock`.
 *
 * On Windows, start Docker Desktop and run
 * `gradlew.bat integrationTest --tests "ru.arc.network.RedisManagerIntegrationTest"`.
 */
@Tag("integration")
@Testcontainers
class RedisManagerIntegrationTest {
    companion object {
        init {
            // Auto-detect Docker environment (Colima for macOS/Linux, Docker Desktop for Windows)
            val os = System.getProperty("os.name").lowercase()
            val isWindows = os.contains("windows")
            val isMacOrLinux = os.contains("mac") || os.contains("linux")

            if (isMacOrLinux) {
                // Colima detection for macOS/Linux
                val home = System.getProperty("user.home")
                val colimaSocket = File(home, ".colima/docker.sock")
                val colimaSocketAlt = File(home, ".colima/default/docker.sock")

                val socket =
                    when {
                        colimaSocket.exists() -> colimaSocket
                        colimaSocketAlt.exists() -> colimaSocketAlt
                        else -> null
                    }

                if (socket != null) {
                    val socketPath = socket.absolutePath
                    if (System.getenv("DOCKER_HOST") == null) {
                        System.setProperty("DOCKER_HOST", "unix://$socketPath")
                    }
                    if (System.getenv("TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE") == null) {
                        System.setProperty("TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE", socketPath)
                    }
                    if (System.getenv("TESTCONTAINERS_RYUK_DISABLED") == null) {
                        System.setProperty("TESTCONTAINERS_RYUK_DISABLED", "true")
                    }
                    println("Testcontainers: Auto-configured for Colima at $socketPath")
                } else {
                    println("Testcontainers: Using default Docker configuration (Docker Desktop or system Docker)")
                }
            } else if (isWindows) {
                // Docker Desktop on Windows uses named pipe: \\.\pipe\docker_engine
                // Testcontainers should auto-detect this, but we can explicitly set it
                val dockerHost = System.getenv("DOCKER_HOST")
                if (dockerHost == null) {
                    // Docker Desktop on Windows typically uses tcp://localhost:2375 or named pipe
                    // Testcontainers will auto-detect, but we can help with Ryuk
                    if (System.getenv("TESTCONTAINERS_RYUK_DISABLED") == null) {
                        // Ryuk usually works fine on Windows, but can be disabled if needed
                        // System.setProperty("TESTCONTAINERS_RYUK_DISABLED", "true")
                    }
                    println("Testcontainers: Using Docker Desktop on Windows (auto-detected)")
                } else {
                    println("Testcontainers: Using custom DOCKER_HOST: $dockerHost")
                }
            } else {
                println("Testcontainers: Using default Docker configuration")
            }
        }

        @Container
        @JvmStatic
        val redisContainer: GenericContainer<*> =
            GenericContainer(
                DockerImageName.parse("redis:7-alpine"),
            ).apply {
                withExposedPorts(6379)
                withReuse(true) // Reuse container across test runs
            }
    }

    private lateinit var redisManager: RedisManager
    private val testServerName = "test-server"

    @BeforeEach
    fun setup() {
        ARC.serverName = testServerName
        val host = redisContainer.host
        val port = redisContainer.getMappedPort(6379)

        redisManager = RedisManager(host, port, null, null)

        // Wait longer for connection and any background initialization to complete
        // The constructor calls connect() which calls init(), we need to ensure
        // that init() completes (or returns early due to empty channels) before proceeding
        Thread.sleep(1500)
    }

    @AfterEach
    fun teardown() {
        redisManager.close()
    }

    @Test
    fun `two independent Redis clients commit one agreement and pay its reserve only once`() {
        val peer = RedisManager(redisContainer.host, redisContainer.getMappedPort(6379), null, null)
        try {
            runBlocking {
                val transfers = CopyOnWriteArrayList<Long>()
                val wallet = BoardWallet { _, amount, _, _, valid, save ->
                    save(20_000.0).thenApply { saved ->
                        check(saved && valid())
                        transfers.add(amount)
                        TransferEvidence(TransferStatus.CONFIRMED)
                    }
                }
                val spawn = AgreementBook(redisManager, wallet)
                val survival = AgreementBook(peer, wallet)
                val customer = Party(UUID.randomUUID(), "Buyer")
                val contractor = Party(UUID.randomUUID(), "Builder")
                val draft = Agreement(UUID.randomUUID(), 0, customer, contractor, "Построить мост", 4500, 300, 3,
                    System.currentTimeMillis())
                val offers = listOf(spawn, survival).map { book ->
                    async { book.fund(draft, customer.id) { true } }
                }.awaitAll()
                val offered = checkNotNull(offers.single { it.result == AgreementResult.SUCCESS }.agreement)
                suspend fun act(book: AgreementBook, a: Agreement, party: Party, action: AgreementAction) =
                    book.act(a, party.id, false, action, "") { true }
                val signed = checkNotNull(act(survival, offered, contractor, AgreementAction.SIGN).agreement)
                val submitted = checkNotNull(act(spawn, signed, contractor, AgreementAction.SUBMIT).agreement)
                val approved = checkNotNull(act(survival, submitted, customer, AgreementAction.APPROVE).agreement)
                val claims = listOf(spawn, survival).map { book ->
                    async { act(book, approved, contractor, AgreementAction.CLAIM) }
                }.awaitAll()
                assertEquals(1, claims.count { it.result == AgreementResult.SUCCESS })
                assertEquals(listOf(-450_000L, 450_000L), transfers.toList())
                val receipt = checkNotNull(spawn.detail(draft.id, customer.id, false))
                assertTrue(receipt.completed)
                assertEquals(receipt, survival.detail(draft.id, contractor.id, false))
                assertNull(survival.detail(draft.id, UUID.randomUUID(), false))
            }
        } finally {
            peer.close()
        }
    }

    @Test
    fun `a different backend restores the exact ignore options including an explicit reset`() {
        val owner = UUID.randomUUID()
        val personal = mapOf(UUID.randomUUID() to IgnoreOptions(chat = false, tab = true, world = true))
        val first = IgnoreMirror(redisManager, Gson())
        first.changed(owner, personal)
        first.closeOnWorker()
        val second = IgnoreMirror(redisManager, Gson())
        try {
            assertEquals(personal, second.current(owner))
            second.changed(owner, emptyMap())
        } finally {
            second.closeOnWorker()
        }
        val third = IgnoreMirror(redisManager, Gson())
        try {
            assertEquals(emptyMap<UUID, IgnoreOptions>(), third.current(owner))
        } finally {
            third.closeOnWorker()
        }
    }

    @Test
    fun `saveMap and loadMap work correctly`() {
        val map =
            mapOf(
                "field1" to "value1",
                "field2" to "value2",
                "field3" to "value3",
            )

        // saveMap is now async but doesn't return a future, so we wait a bit
        redisManager.saveMap("test:map", map)
        Thread.sleep(200) // Give async operation time to complete

        val loaded = redisManager.loadMap("test:map").get(2, TimeUnit.SECONDS)

        assertEquals(map, loaded)
    }

    @Test
    fun `saveMapEntries saves and deletes correctly`() {
        redisManager
            .saveMapEntries(
                "test:entries",
                "key1",
                "value1",
                "key2",
                "value2",
            ).get(2, TimeUnit.SECONDS)

        var loaded = redisManager.loadMap("test:entries").get(2, TimeUnit.SECONDS)
        assertEquals("value1", loaded["key1"])
        assertEquals("value2", loaded["key2"])

        // Delete key2
        redisManager.saveMapEntries("test:entries", "key2", null).get(2, TimeUnit.SECONDS)

        loaded = redisManager.loadMap("test:entries").get(2, TimeUnit.SECONDS)
        assertEquals("value1", loaded["key1"])
        assertNull(loaded["key2"])
    }

    @Test
    fun `pub sub works correctly`() {
        val received = AtomicReference<String>()
        val receivedOrigin = AtomicReference<String>()
        val latch = CountDownLatch(1)
        CountDownLatch(1)

        // Register a channel listener
        val listener =
            ChannelListener { channel, message, originServer ->
                received.set(message)
                receivedOrigin.set(originServer)
                latch.countDown()
            }

        redisManager.registerChannelUnique("test:pubsub", listener)

        // Start subscription
        redisManager.init()

        // Wait for subscription to be fully active (onSubscribe callback has been called)
        // Check every 100ms for up to 10 seconds
        var waitTime = 0
        val maxWait = 10000 // 10 seconds
        println("Waiting for subscription to become active...")
        while (!redisManager.isSubscriptionActive() && waitTime < maxWait) {
            Thread.sleep(100)
            waitTime += 100
            if (waitTime % 1000 == 0) {
                println("Still waiting... ${waitTime}ms elapsed")
            }
        }

        if (!redisManager.isSubscriptionActive()) {
            org.junit.jupiter.api.Assertions
                .fail<Unit>("Subscription did not become active after ${waitTime}ms")
        }

        println("Subscription is active! Took ${waitTime}ms")

        // Give a bit more time for subscription to be fully ready
        Thread.sleep(500)

        // Publish message
        println("Publishing message...")
        redisManager.publish("test:pubsub", "test message")

        // Give time for publish to complete and message to propagate
        Thread.sleep(500)

        // Wait for message to be received
        val receivedMessage = latch.await(5, TimeUnit.SECONDS)

        assertTrue(receivedMessage, "Message not received within timeout")
        assertEquals("test message", received.get(), "Received message doesn't match")
        assertEquals(testServerName, receivedOrigin.get(), "Origin server doesn't match")
    }

    @Test
    fun `concurrent operations are safe`() {
        val futures =
            (1..50).map { i ->
                redisManager.saveMapEntries(
                    "test:concurrent",
                    "key$i",
                    "value$i",
                )
            }

        CompletableFuture.allOf(*futures.toTypedArray()).get(5, TimeUnit.SECONDS)

        val loaded = redisManager.loadMap("test:concurrent").get(2, TimeUnit.SECONDS)
        assertEquals(50, loaded.size)
    }
}

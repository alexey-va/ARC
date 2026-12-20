package ru.arc

import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import ru.arc.logging.LokiLogging
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ArcShutdownLoggingTest : KotestTestBase({
    describe("Paper classloader retirement") {
        fun checkShutdown(fullShutdown: Boolean) {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            mockkStatic(LokiLogging::class)
            try {
                every { LokiLogging.close() } just Runs
                plugin.submitBackground {
                    entered.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                }
                entered.await(5, TimeUnit.SECONDS) shouldBe true
                (server as ArcTestServerMock).fullShutdown = fullShutdown
                server.pluginManager.disablePlugin(plugin)
                plugin.closeCompletion().isDone shouldBe false
                verify(exactly = if (fullShutdown) 1 else 0) { LokiLogging.close() }
            } finally {
                release.countDown()
                try {
                    awaitMainThreadFuture(server, plugin.closeCompletion())
                    if (!fullShutdown) verify(exactly = 1) { LokiLogging.close() }
                } finally {
                    unmockkStatic(LokiLogging::class)
                }
            }
        }

        it("drains storage before detaching Loki on reload but closes it before returning on full shutdown") {
            checkShutdown(fullShutdown = false)
            server.pluginManager.enablePlugin(plugin)
            awaitMainThreadFuture(server, plugin.readiness())
            checkShutdown(fullShutdown = true)
        }
    }
})

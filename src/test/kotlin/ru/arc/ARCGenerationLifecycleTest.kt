package ru.arc

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.Bukkit
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import ru.arc.audit.AuditManager
import ru.arc.core.Tasks
import ru.arc.core.modules.LocationPoolModule
import ru.arc.core.modules.RedisModule
import ru.arc.dungeons.api.ArcDungeonConfiguration
import ru.arc.mounts.api.ArcMountConfiguration
import ru.arc.origin.api.ArcOriginConfiguration
import ru.arc.contracts.api.ArcContractsHostConfiguration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ARCGenerationLifecycleTest : TestBase() {
    @Test
    fun `sequential startup publishes ready providers before dependent enable`() {
        server.pluginManager.disablePlugin(plugin)
        awaitMainThreadFuture(server, plugin.closeCompletion())
        assertNull(server.servicesManager.load(ArcDungeonConfiguration::class.java))

        server.pluginManager.enablePlugin(plugin)

        val dungeons = requireNotNull(server.servicesManager.load(ArcDungeonConfiguration::class.java))
        val mounts = requireNotNull(server.servicesManager.load(ArcMountConfiguration::class.java))
        val origin = requireNotNull(server.servicesManager.load(ArcOriginConfiguration::class.java))
        val contracts = requireNotNull(server.servicesManager.load(ArcContractsHostConfiguration::class.java))
        assertTrue(plugin.readiness().isDone)
        assertTrue(dungeons.ready().isDone)
        assertTrue(mounts.ready().isDone)
        assertTrue(origin.ready().isDone)
        assertTrue(contracts.ready().isDone)
        awaitMainThreadFuture(server, plugin.readiness())
    }

    @Test
    fun `prepare reports pending accepted storage without blocking Main`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        plugin.submitBackground { entered.countDown(); check(release.await(15, TimeUnit.SECONDS)) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        try {
            assertTrue(server.dispatchCommand(server.consoleSender, "arc:hotload prepare"))
            assertTrue(plugin.isEnabled)
            assertFalse(plugin.closeCompletion().isDone)
            assertTrue(plugin.readiness().isCompletedExceptionally)
            assertNotNull(server.commandMap.getCommand("arc:hotload"))
            assertTrue(server.dispatchCommand(server.consoleSender, "arc:hotload status"))
            server.pluginManager.disablePlugin(plugin)
            assertFalse(plugin.closeCompletion().isDone)
            assertNull(server.commandMap.getCommand("arc:hotload"))
            release.countDown()
            awaitMainThreadFuture(server, plugin.closeCompletion())
            assertNull(server.servicesManager.load(ArcDungeonConfiguration::class.java))
            server.pluginManager.enablePlugin(plugin)
            assertTrue(plugin.readiness().isDone)
            plugin.readiness().join()
            assertTrue(plugin.isEnabled)
        } finally { release.countDown() }
    }

    @Test
    fun `partial bootstrap discards attempted candidates in reverse order on the worker`() {
        server.pluginManager.disablePlugin(plugin)
        awaitMainThreadFuture(server, plugin.closeCompletion())
        val closed = mutableListOf<String>()
        mockkObject(RedisModule, LocationPoolModule, AuditManager) {
            every { RedisModule.prepareOnWorker(any(), any(), any()) } returns Unit
            every { RedisModule.preparedClient() } returns null
            every { LocationPoolModule.prepareOnWorker(any()) } throws IllegalStateException("partial location pool")
            every { LocationPoolModule.discardPreparedOnWorker() } answers {
                check(!Bukkit.isPrimaryThread())
                closed += "location"
            }
            every { RedisModule.discardPreparedOnWorker() } answers {
                check(!Bukkit.isPrimaryThread())
                closed += "redis"
            }

            server.pluginManager.enablePlugin(plugin)
            awaitMainThreadFuture(server, plugin.closeCompletion())

            assertFalse(plugin.isEnabled)
            assertEquals(listOf("location", "redis"), closed)
            verify(exactly = 0) { AuditManager.discardPreparedOnWorker() }
        }
    }

    @Test
    fun `failed predecessor cannot publish replacement bindings`() {
        plugin.retireInBackground { error("injected terminal cleanup failure") }
        server.pluginManager.disablePlugin(plugin)
        val retired = plugin.closeCompletion()
        awaitMainThreadFuture(server, retired.handle { _, _ -> Unit })
        assertTrue(retired.isCompletedExceptionally)
        val scheduler = runCatching { Tasks.scheduler }.getOrNull()
        server.pluginManager.enablePlugin(plugin)
        val result = plugin.readiness()
        awaitMainThreadFuture(server, result.handle { _, _ -> Unit })
        assertTrue(result.isCompletedExceptionally)
        assertFalse(plugin.isEnabled)
        assertSame(scheduler, runCatching { Tasks.scheduler }.getOrNull())
        assertNull(server.servicesManager.load(ArcDungeonConfiguration::class.java))
    }
}

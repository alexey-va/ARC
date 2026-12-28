package ru.arc.helpcenter

import io.kotest.matchers.shouldBe
import org.bukkit.Server
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.logging.Level
import java.util.logging.Logger

class PylonSharingTest {
    private val manager = mock<PluginManager>()
    private val server = mock<Server> { on { pluginManager } doReturn manager }
    private val log = mock<Logger>()
    private val plugin = mock<Plugin> {
        on { server } doReturn this@PylonSharingTest.server
        on { logger } doReturn log
    }

    @AfterEach
    fun close() = PylonSharing.close()

    @Test
    fun `a compatible fork attaches once without HuskSync and detaches on close`() {
        val fork = mock<Plugin>()
        val metadata = mock<io.papermc.paper.plugin.configuration.PluginMeta>()
        whenever(metadata.version).thenReturn("custom-fork+builder.42-nightly")
        whenever(fork.pluginMeta).thenReturn(metadata)
        whenever(manager.getPlugin("Pylon")).thenReturn(fork)
        whenever(manager.isPluginEnabled("Pylon")).thenReturn(true)
        whenever(manager.isPluginEnabled("Rebar")).thenReturn(true)
        var attached = 0
        var closed = 0
        repeat(2) {
            PylonSharing.install(plugin, "survival") {
                attached++
                AutoCloseable { closed++ }
            }
        }
        attached shouldBe 1
        PylonSharing.close()
        closed shouldBe 1
    }

    @Test
    fun `a missing hook is diagnosed and a failed attachment does not hold a listener`() {
        whenever(manager.isPluginEnabled("Pylon")).thenReturn(true)
        whenever(manager.isPluginEnabled("Rebar")).thenReturn(true)
        val missing = NoSuchMethodError("Loupe.addEntry")
        PylonSharing.install(plugin, "survival") { throw missing }
        verify(log).log(Level.WARNING, "Pylon loupe feedback and crop handling unavailable, incompatible API", missing)
        var retried = false
        PylonSharing.install(plugin, "survival") { retried = true; AutoCloseable {} }
        retried shouldBe true
    }

    @Test
    fun `spawn and missing providers never load the native adapter`() {
        whenever(manager.isPluginEnabled("Pylon")).thenReturn(true)
        PylonSharing.install(plugin, "spawn") { error("loaded Pylon on Spawn") }
        PylonSharing.install(plugin, "survival") { error("loaded Pylon without Rebar") }
        verify(log).warning("Pylon loupe and native research unavailable, missing or disabled: Rebar")
    }
}

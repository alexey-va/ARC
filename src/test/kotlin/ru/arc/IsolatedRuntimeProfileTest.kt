package ru.arc

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import ru.arc.audit.AuditManager
import ru.arc.commands.arc.ArcCommand
import ru.arc.config.ArcRuntimeProfile
import ru.arc.config.ConfigManager
import ru.arc.core.ModuleRegistry
import ru.arc.core.modules.RedisModule
import ru.arc.paper.api.ArcSidebarService
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.util.Logging
import ru.arc.paper.redis.PaperRedisClient
import java.io.File
import java.util.concurrent.CompletableFuture

class IsolatedRuntimeProfileTest : FreeSpec({
    beforeEach { ModuleRegistry.resetForTests() }

    "isolated glyph protection adds only its Redis connection and guard" {
        Logging.disableLokiAppender = true
        Logging.quietMode = true
        Logging.bootstrapForTests()
        ConfigManager.clear()
        val closedOnMain = CompletableFuture<Boolean>()
        val redis = mockk<PaperRedisClient>(relaxed = true) {
            every { loadMap(any()) } returns CompletableFuture.completedFuture(emptyMap())
            every { close() } answers {
                closedOnMain.complete(Bukkit.isPrimaryThread())
                Unit
            }
        }
        mockkObject(RedisModule)
        every { RedisModule.prepareOnWorker(any(), any(), any()) } returns Unit
        every { RedisModule.requireReloadCompatible(any()) } returns Unit
        every { RedisModule.preparedClient() } returns redis
        every { RedisModule.preparedOrigin() } returns "test-node"
        every { RedisModule.discardPreparedOnWorker() } returns Unit
        every { RedisModule.init() } answers { ARC.redisManager = redis }
        every { RedisModule.reload() } answers { ARC.redisManager = redis }
        try {
            MockBukkitTestRuntime.open().use { runtime ->
                loadArcCoreHostForTest()
                val plugin = loadArcProfileForTest(IsolatedGlyphProfilePlugin::class.java)
                try {
                    awaitMainThreadFuture(runtime.server, plugin.readiness())
                    plugin.runtimeProfile shouldBe ArcRuntimeProfile.ISOLATED
                    ModuleRegistry.getRuntimeStatuses().map { it.name }.toSet() shouldBe
                        setOf("Redis", "ChatGlyphProtection", "Config", "OpsHttp", "Restart", "ItemInfo")
                    ModuleRegistry.getRuntimeStatuses().all { it.ready && it.failures == 0L } shouldBe true
                    ARC.networkRegistry shouldBe null
                    ARC.hookRegistry shouldBe null
                    runtime.server.servicesManager.getRegistration(ArcSidebarService::class.java) shouldBe null
                    ArcCommand.INSTANCE.availableSubcommands(runtime.server.consoleSender)
                        .map { it.configKey }.toSet() shouldBe setOf("help", "admin", "debug", "reload", "restart")
                    awaitMainThreadFuture(runtime.server, plugin.reload())
                    ModuleRegistry.getRuntimeStatuses().all { it.ready && it.failures == 0L } shouldBe true
                } finally {
                    runtime.server.pluginManager.disablePlugin(plugin)
                    awaitMainThreadFuture(runtime.server, plugin.closeCompletion())
                }
                closedOnMain.getNow(true) shouldBe false
                verify(exactly = 1) { RedisModule.discardPreparedOnWorker() }
            }
        } finally {
            try {
                ARC.plugin?.closeCompletion()?.get(10, java.util.concurrent.TimeUnit.SECONDS)
            } finally {
                unmockkObject(RedisModule)
                ARC.plugin = null
                ARC.redisManager = null
                ConfigManager.clear()
            }
        }
    }

    "isolated startup and reload register only local operations and preserve unrelated commands" {
        Logging.disableLokiAppender = true
        Logging.quietMode = true
        Logging.bootstrapForTests()
        ConfigManager.clear()
        MockBukkitTestRuntime.open().use { runtime ->
            loadArcCoreHostForTest()
            val otherBuy = object : Command("buy") {
                override fun execute(sender: CommandSender, label: String, args: Array<String>) = true
            }
            runtime.server.commandMap.register("other", otherBuy)
            val plugin = loadArcProfileForTest(IsolatedProfilePlugin::class.java)
            awaitMainThreadFuture(runtime.server, plugin.readiness())
            plugin.runtimeProfile shouldBe ArcRuntimeProfile.ISOLATED
            ModuleRegistry.getRuntimeStatuses().map { it.name }.toSet() shouldBe setOf("Config", "OpsHttp", "Restart", "ItemInfo")
            ModuleRegistry.getRuntimeStatuses().all { it.ready && it.failures == 0L } shouldBe true
            ARC.redisManager shouldBe null
            ARC.networkRegistry shouldBe null
            ARC.hookRegistry shouldBe null
            runtime.server.servicesManager.getRegistration(ArcSidebarService::class.java) shouldBe null
            runtime.server.commandMap.getCommand("buy") shouldBe otherBuy
            runtime.server.commandMap.getCommand("arc:buy") shouldBe null
            runtime.server.commandMap.getCommand("arc:menu") shouldBe null
            runtime.server.commandMap.getCommand("справка") shouldBe null
            runtime.server.commandMap.getCommand("завод") shouldBe null
            runtime.server.commandMap.getCommand("arc:завод") shouldBe null
            val console = runtime.server.consoleSender
            while (console.nextMessage() != null) { /* discard startup output */ }
            val command = requireNotNull(plugin.getCommand("arc"))
            command.execute(console, "arc", arrayOf("debug", "world")) shouldBe true
            console.nextMessage()!!.contains("profile=ISOLATED state=ready") shouldBe true
            console.nextMessage() shouldBe "world=unavailable"
            command.execute(console, "arc", arrayOf("admin")) shouldBe true
            val summary = generateSequence { console.nextMessage() }.toList()
            summary.first().contains("ARC ") shouldBe true
            summary.none { "audit" in it || "invlist" in it || "schedules" in it } shouldBe true
            ArcCommand.INSTANCE.availableSubcommands(runtime.server.consoleSender)
                .map { it.configKey }.toSet() shouldBe setOf("help", "admin", "debug", "reload", "restart")
            awaitMainThreadFuture(runtime.server, plugin.reload())
            ModuleRegistry.getRuntimeStatuses().map { it.name }.toSet() shouldBe setOf("Config", "OpsHttp", "Restart", "ItemInfo")
            ModuleRegistry.getRuntimeStatuses().all { it.ready && it.failures == 0L } shouldBe true
            ARC.redisManager shouldBe null
            ARC.hookRegistry shouldBe null
            mockkObject(AuditManager, RedisModule) {
                runtime.server.pluginManager.disablePlugin(plugin)
                awaitMainThreadFuture(runtime.server, plugin.closeCompletion())
                verify(exactly = 0) { AuditManager.discardPreparedOnWorker() }
                verify(exactly = 0) { RedisModule.discardPreparedOnWorker() }
            }
        }
        ARC.plugin = null
        ConfigManager.clear()
    }
})

open class IsolatedProfilePlugin : ARC() {
    override fun onLoad() {
        File(dataFolder, "modules/runtime.yml").apply {
            parentFile.mkdirs()
            writeText("profile: isolated\n")
        }
        super.onLoad()
    }
}

open class IsolatedGlyphProfilePlugin : IsolatedProfilePlugin() {
    override fun onLoad() {
        File(dataFolder, "modules/chat-mode.yml").apply {
            parentFile.mkdirs()
            writeText("glyph-protection:\n  isolated-enabled: true\n")
        }
        File(dataFolder, "modules/redis.yml").writeText("enabled: true\nserver-name: test-node\nmain-server: false\n")
        super.onLoad()
    }
}

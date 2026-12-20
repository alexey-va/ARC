package ru.arc.xserver.announcements

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import ru.arc.ARC
import ru.arc.loadArcCoreHostForTest
import ru.arc.awaitMainThreadFuture
import ru.arc.config.ConfigManager
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.util.Logging
import ru.arc.xserver.XMessage
import java.nio.file.Path

class AnnounceManagerReloadTest : FreeSpec({

    beforeSpec { Logging.quietMode = true }
    afterSpec { Logging.quietMode = false }

    "each weighted ticket selects exactly one eligible announcement without replaying recent topics" {
        fun topic(weight: Int) = XMessage(announceData = XMessage.AnnounceData(weight))
        val first = topic(1)
        val second = topic(2)
        val third = topic(1)
        val pool = listOf(first, topic(0), second, third)
        (0L..3L).map { ticket ->
            AnnounceManager.pickAnnouncement(pool, emptyList()) { total -> total shouldBe 4L; ticket }
        } shouldBe listOf(first, second, second, third)
        AnnounceManager.pickAnnouncement(pool, listOf(first, second)) { total -> total shouldBe 1L; 0L } shouldBe third
        AnnounceManager.pickAnnouncement(emptyList(), emptyList()) shouldBe null
    }

    "AnnounceManager" - {
        "should replace rotation timer when delay-seconds changes on reload" {
            withAnnouncementServer("test-server", main = true) { dataPath ->
                fun writeAnnounce(delaySeconds: Int) {
                    val announceFile = ConfigManager.moduleYamlPath(dataPath, "announce.yml").toFile()
                    announceFile.parentFile.mkdirs()
                    announceFile.writeText(
                        """
                        config:
                          delay-seconds: $delaySeconds
                        messages:
                          '1':
                            message: '<gray>test'
                            servers: all
                            type: chat
                            serialization-type: mini_message
                            weight: 1
                        """.trimIndent(),
                    )
                }

                writeAnnounce(100)
                ConfigManager.reloadAll()

                val scheduler = TestTaskScheduler()
                Tasks.withScheduler(scheduler) {
                    AnnounceManager.reload()
                    scheduler.timerCount() shouldBe 2

                    writeAnnounce(5)
                    ConfigManager.reloadAll()
                    AnnounceManager.reload()
                    scheduler.timerCount() shouldBe 2
                }
            }
        }

        "should not load rotation messages when main-server is false" {
            withAnnouncementServer("parkour", main = false) { dataPath ->
                val announceFile = ConfigManager.moduleYamlPath(dataPath, "announce.yml").toFile()
                announceFile.parentFile.mkdirs()
                announceFile.writeText(
                    """
                    config:
                      delay-seconds: 60
                    messages:
                      '1':
                        message: '<gray>should-not-rotate'
                        servers: all
                        type: chat
                        serialization-type: mini_message
                        weight: 1
                    """.trimIndent(),
                )
                ConfigManager.reloadAll()

                val scheduler = TestTaskScheduler()
                Tasks.withScheduler(scheduler) {
                    AnnounceManager.reload()
                    scheduler.timerCount() shouldBe 1
                }
            }
        }
    }
})

private fun withAnnouncementServer(name: String, main: Boolean, verify: (Path) -> Unit) {
    ConfigManager.clear()
    try {
        MockBukkitTestRuntime.open().use { runtime ->
            loadArcCoreHostForTest()
            ARC.serverName = name
            val plugin = runtime.loadPlugin(ARC::class.java)
            try {
                awaitMainThreadFuture(runtime.server, plugin.readiness())
                ARC.plugin = plugin
                val dataPath = plugin.dataFolder.toPath()
                val redisFile = ConfigManager.moduleYamlPath(dataPath, "redis.yml").toFile()
                redisFile.parentFile.mkdirs()
                redisFile.writeText(
                    """
                    enabled: false
                    server-name: $name
                    main-server: $main
                    """.trimIndent(),
                )
                verify(dataPath)
            } finally {
                // Release ARC's Redis registration while the ArcCore provider is still alive.
                AnnounceManager.cancel()
                runtime.server.pluginManager.disablePlugin(plugin)
                awaitMainThreadFuture(runtime.server, plugin.closeCompletion())
            }
        }
    } finally {
        ARC.plugin = null
        ARC.serverName = null
        ConfigManager.clear()
    }
}

package ru.arc.dungeons

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.entity.Player
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.arc.config.ConfigManager
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.hooks.elitemobs.DungeonSharedSkillXp
import ru.arc.hooks.elitemobs.EMHook
import ru.arc.hooks.elitemobs.EMListener
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.staffspells.BladeCombat
import java.nio.file.Files
import java.nio.file.Path

/** Exercise the real listener installation without starting the host, storage, Redis or EliteMobs. */
open class PortableDungeonTestPlugin : ArcDungeonsPlugin() {
    override fun onEnable() = Unit
    override fun onDisable() = Unit
}

class ArcDungeonsPortableProfileTest {
    @Test
    fun `only the configured Survival role suppresses local dungeon hosting`() {
        runsLocalDungeons("survival") shouldBe false
        listOf("spawn", "", "parkour", "world_survival", "classic_survival", "survival_preview", "unknown").forEach {
            runsLocalDungeons(it) shouldBe true
        }
    }

    @Test
    fun `portable combat and menus install without sidebar, local listeners or background timers`(@TempDir root: Path) {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(PortableDungeonTestPlugin::class.java)
            val scheduler = TestTaskScheduler()
            val type = ArcDungeonsPlugin::class.java
            fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }
            fun invoke(name: String) = type.getDeclaredMethod(name).apply { isAccessible = true }.invoke(plugin)
            field("localDungeons").set(plugin, false)
            field("legacyDataPath").set(plugin, root)
            Files.createDirectories(root.resolve("modules"))
            Files.writeString(root.resolve("modules/elitemobs.yml"), "dungeon-qol:\n  enabled: true\n")
            Tasks.install(scheduler)
            try {
                invoke("initializeDungeonQol")
                val qol = requireNotNull(plugin.dungeonQol)
                val listeners = field("nativeListeners").get(plugin) as List<*>
                listeners.any { it is EMListener } shouldBe true
                listeners.any { it is BladeCombat } shouldBe true
                listeners.any { it is DungeonSharedSkillXp } shouldBe true
                listeners.any { it === qol || it === qol.teleporter || it === plugin.progression } shouldBe false
                field("mastery").get(plugin) shouldBe null
                scheduler.tick(450)
                scheduler.timerCount() shouldBe 0
            } finally {
                try { invoke("closeNative") } finally {
                    Tasks.reset()
                    ConfigManager.clear()
                }
            }
        }
    }

    @Test
    fun `an available native item integration does not authorize hosting an instance on Survival`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = mockk<ArcDungeonsPlugin>()
            val hook = mockk<EMHook>(relaxed = true)
            val player = mockk<Player>()
            val elite = paper.createSimplePlugin("EliteMobs")
            if (!elite.isEnabled) paper.server.pluginManager.enablePlugin(elite)
            every { plugin.isEnabled } returns true
            every { plugin.server } returns paper.server
            every { plugin.emHook } returns hook
            every { plugin.localDungeons } returns false
            every { hook.canLaunchSeasonDungeon(player, "ruins") } returns true
            val service = DungeonsServiceProvider(plugin)
            service.nativeReady() shouldBe true
            service.usesMenuShortcut(player) shouldBe false
            service.canLaunchSeasonDungeon(player, "ruins") shouldBe false
            shouldThrow<IllegalStateException> { service.launchSeasonDungeon(player, "ruins") }
            verify(exactly = 0) {
                hook.canLaunchSeasonDungeon(any(), any())
                hook.launchSeasonDungeon(any(), any())
                plugin.dungeonQol
            }

            every { plugin.localDungeons } returns true
            service.canLaunchSeasonDungeon(player, "ruins") shouldBe true
            service.launchSeasonDungeon(player, "ruins")
            verify(exactly = 1) { hook.launchSeasonDungeon(player, "ruins") }
        }
    }
}

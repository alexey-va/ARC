package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.api.EliteMobDeathEvent
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields.ContentType
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfigFields
import com.magmaguy.elitemobs.dungeons.EMPackage
import com.magmaguy.elitemobs.mobconstructor.custombosses.CustomBossEntity
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.arc.config.Config
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime

class DungeonSecondaryWorldTest : FreeSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach {
        paper = MockBukkitTestRuntime.open()
        mockkStatic(EMPackage::class)
        val primis = storyPackage("primis")
        val oasis = storyPackage("oasis")
        every { EMPackage.getEmPackages() } returns mapOf("primis_adventure.yml" to primis, "oasis_adventure.yml" to oasis)
    }
    afterEach {
        unmockkStatic(EMPackage::class)
        paper.close()
    }

    "both installed story worlds retain the parent UI without granting saves, travel or a shop run" {
        Tasks.withScheduler(TestTaskScheduler()) {
            val player = paper.addPlayer("story")
            EMDungeonQol(storyConfig(), resolve = { null }, inMatch = { false }).use { qol ->
                val board = DungeonScoreboard(qol, party = { null }, combatClass = { null }, quest = { null }, crystals = { null })
                for ((id, title) in listOf("primis" to "Примис", "oasis" to "Оазис")) {
                    val world = paper.addSimpleWorld("em_${id}_wormhole")
                    player.teleport(world.spawnLocation)
                    val panel = requireNotNull(qol.panelView(player))
                    panel.worldId shouldBe world.uid
                    panel.visit.contentId shouldBe "${id}_adventure"
                    panel.visit.name shouldBe title
                    panel.visit.secondaryWorld shouldBe true
                    panel.visit.canResume shouldBe false
                    panel.visit.entry shouldBe null
                    panel.saves shouldBe null
                    qol.usesMenuShortcut(player) shouldBe true
                    board.refresh(listOf(player))
                    board.value(player.uniqueId, "line_3") shouldContain "Прохождение идёт"
                    qol.view(player) shouldBe null
                    qol.continuation(player) shouldBe null
                    qol.supplyView(player) shouldBe null
                    openDungeonPackage(EMPackage.getEmPackages().values.map { it.contentPackagesConfigFields }, world.name) shouldBe null
                }
                player.teleport(paper.addSimpleWorld("ordinary_wormhole").spawnLocation)
                qol.usesMenuShortcut(player) shouldBe false
                qol.panelView(player) shouldBe null
                qol.scoreboardView(player) shouldBe null
            }
        }
    }

    "a secondary world never overrides a match, spectator, native roster or portable mode" {
        Tasks.withScheduler(TestTaskScheduler()) {
            val player = paper.addPlayer("visitor")
            player.teleport(paper.addSimpleWorld("em_primis_wormhole").spawnLocation)
            var match = true
            var native: DungeonVisit? = null
            EMDungeonQol(storyConfig(), resolve = { native }, inMatch = { match }).use { qol ->
                qol.panelView(player) shouldBe null
                qol.usesMenuShortcut(player) shouldBe false
                qol.scoreboardView(player) shouldBe null
                match = false
                player.gameMode = GameMode.SPECTATOR
                qol.panelView(player) shouldBe null
                qol.usesMenuShortcut(player) shouldBe false
                qol.scoreboardView(player) shouldBe null
                player.gameMode = GameMode.SURVIVAL
                val instance = DungeonVisit("clone", instanced = true, members = emptySet())
                native = instance
                qol.panelView(player) shouldBe null
                qol.usesMenuShortcut(player) shouldBe false
                qol.scoreboardView(player) shouldBe DungeonScoreboardView(instance, false)
                native = instance.copy(members = setOf(player.uniqueId))
                qol.panelView(player)?.visit shouldBe native
                qol.supplyView(player)?.visit shouldBe native
                native = DungeonVisit("open", entry = player.location)
                qol.panelView(player)?.saves?.entry shouldBe player.location
                qol.supplyView(player)?.visit shouldBe native
            }
            EMDungeonQol(storyConfig(), resolve = { null }, inMatch = { false }, portable = true).use { qol ->
                qol.panelView(player) shouldBe null
                qol.usesMenuShortcut(player) shouldBe false
                qol.scoreboardView(player) shouldBe null
            }
        }
    }

    "only a unique configured secondary world of an installed open adventure qualifies" {
        val world = paper.addSimpleWorld("em_primis_wormhole")
        val packages = EMPackage.getEmPackages()
        val primis = packages.getValue("primis_adventure.yml")
        val oasis = packages.getValue("oasis_adventure.yml")
        every { primis.isInstalled() } returns false
        nativeSecondaryDungeonVisit(world) shouldBe null
        every { primis.isInstalled() } returns true
        val primisFields = primis.contentPackagesConfigFields
        val oasisFields = oasis.contentPackagesConfigFields
        every { primisFields.contentType } returns ContentType.INSTANCED_DUNGEON
        nativeSecondaryDungeonVisit(world) shouldBe null
        every { primisFields.contentType } returns ContentType.OPEN_DUNGEON
        every { oasisFields.wormholeWorldName } returns world.name
        nativeSecondaryDungeonVisit(world) shouldBe null
    }

    "a story kill reaches the parent bestiary only for eligible contributors outside the arena" {
        Tasks.withScheduler(TestTaskScheduler()) {
            val world = paper.addSimpleWorld("em_primis_wormhole")
            val explorer = paper.addPlayer("explorer")
            val spectator = paper.addPlayer("spectator")
            val fighter = paper.addPlayer("fighter")
            for (player in listOf(explorer, spectator, fighter)) player.teleport(world.spawnLocation)
            spectator.gameMode = GameMode.SPECTATOR
            val filename = "primis_pontis_mille_rat.yml"
            val fields = mockk<CustomBossesConfigFields> { every { this@mockk.filename } returns filename }
            val boss = mockk<CustomBossEntity> {
                every { location } returns world.spawnLocation
                every { damagers } returns mapOf<Player, Double>(explorer to 2.0, spectator to 2.0, fighter to 2.0)
                every { isTriggeredAntiExploit } returns false
                every { customBossesConfigFields } returns fields
            }
            val event = mockk<EliteMobDeathEvent> { every { eliteEntity } returns boss }
            EMDungeonQol(storyConfig(), resolve = { null }, inMatch = { it == fighter }).use { qol ->
                val bestiary = qol.bestiary
                val entry = BestiaryMob(filename, "Крыса", "Обычный", "1", emptyList(), emptyList(), emptyList())
                mockkObject(NativeDungeonBestiaryCatalog, bestiary)
                try {
                    every { NativeDungeonBestiaryCatalog.discoveryId(filename) } returns entry.id
                    every { NativeDungeonBestiaryCatalog.entries("primis_adventure", refresh = false) } returns listOf(entry)
                    every { bestiary.discover(any(), any()) } returns Unit
                    qol.recordBestiaryVictory(event)
                    verify(exactly = 1) { bestiary.discover(explorer, entry) }
                    verify(exactly = 0) { bestiary.discover(spectator, any()) }
                    verify(exactly = 0) { bestiary.discover(fighter, any()) }
                } finally {
                    unmockkObject(NativeDungeonBestiaryCatalog, bestiary)
                }
            }
        }
    }
})

private fun storyPackage(id: String): EMPackage {
    val fields = mockk<ContentPackagesConfigFields>(relaxed = true) {
        every { filename } returns "${id}_adventure.yml"
        every { contentType } returns ContentType.OPEN_DUNGEON
        every { worldName } returns "em_$id"
        every { wormholeWorldName } returns "em_${id}_wormhole"
    }
    return mockk {
        every { isInstalled() } returns true
        every { contentPackagesConfigFields } returns fields
    }
}

private fun storyConfig(): Config = mockk<Config>(relaxed = true).also { config ->
    every { config.bool("dungeon-qol.enabled", true) } returns true
    every { config.bool("dungeon-qol.resume-enabled", true) } returns true
    every { config.component(any(), any<String>(), any()) } answers { Component.text(secondArg<String>()) }
}

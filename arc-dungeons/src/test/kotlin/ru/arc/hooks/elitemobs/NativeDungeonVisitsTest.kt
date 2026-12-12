package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.doubles.shouldBeExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields.ContentType
import com.magmaguy.elitemobs.instanced.dungeons.DungeonInstance
import com.magmaguy.elitemobs.instanced.dungeons.DungeonKillTargetObjective
import com.magmaguy.elitemobs.instanced.dungeons.DynamicDungeonInstance
import org.bukkit.Location
import ru.arc.paper.testing.MockBukkitTestRuntime

class NativeDungeonVisitsTest : FreeSpec({
    "native difficulty ids resolve by configured id and dynamic level excludes the gear sync offset" {
        val fields = mockk<ContentPackagesConfigFields>()
        every { fields.filename } returns "example.yml"
        every { fields.difficulties } returns listOf(mapOf("id" to 7, "name" to "hard"), mapOf("id" to 0, "name" to "normal"))
        val dynamic = mockk<DynamicDungeonInstance>()
        every { dynamic.contentPackagesConfigFields } returns fields
        every { dynamic.difficultyID } returns "0"
        every { dynamic.selectedLevel } returns 5
        every { dynamic.levelSync } returns 10
        every { dynamic.players } returns hashSetOf()
        nativeDungeonStats(dynamic) shouldBe DungeonVisitStats(0, "Обычная", 5)

        val fixed = mockk<DungeonInstance>()
        every { fixed.contentPackagesConfigFields } returns fields
        every { fixed.difficultyID } returns "7"
        every { fields.contentLevel } returns 50
        every { fixed.levelSync } returns 55
        every { fixed.players } returns hashSetOf()
        nativeDungeonStats(fixed) shouldBe DungeonVisitStats(0, "Сложная", 50)
        every { fixed.difficultyID } returns "99"
        every { fields.contentLevel } returns 0
        nativeDungeonStats(fixed) shouldBe DungeonVisitStats(0, null, null)
    }

    "the selected native id and combat level agree across lobby, panel and scoreboard" {
        val fields = mockk<ContentPackagesConfigFields>()
        val instance = mockk<DungeonInstance>()
        every { instance.contentPackagesConfigFields } returns fields
        every { instance.players } returns hashSetOf()
        every { instance.difficultyID } returns "0"
        every { fields.filename } returns "goblin_kingdom.yml"
        every { fields.difficulties } returns listOf(mapOf("id" to 0, "name" to "обычный"))
        every { fields.contentLevel } returns 1
        nativeDungeonStats(instance) shouldBe DungeonVisitStats(0, "Лёгкая", 1)
        every { instance.difficultyID } returns "medium"
        nativeDungeonStats(instance).difficulty shouldBe "Средняя"
        every { fields.filename } returns "binder_of_worlds_sanctum.yml"
        every { fields.contentLevel } returns 50
        every { instance.difficultyID } returns "0"
        every { instance.levelSync } returns 205
        nativeDungeonStats(instance) shouldBe DungeonVisitStats(0, "Обычная", 100)
        every { instance.difficultyID } returns null
        nativeDungeonStats(instance).difficulty shouldBe null
        DungeonVisitStats(level = 0, levelRange = 20..55).levelLabel shouldBe "20–55"
        DungeonVisitStats(level = 0).levelLabel shouldBe null
    }

    "a dynamic blueprint cannot mask the matching open world" {
        val dynamic = mockk<ContentPackagesConfigFields>()
        val open = mockk<ContentPackagesConfigFields>()
        every { dynamic.worldName } returns "em_the_colosseum"
        every { dynamic.contentType } returns ContentType.DYNAMIC_DUNGEON
        every { open.worldName } returns "em_the_colosseum"
        every { open.contentType } returns ContentType.OPEN_DUNGEON
        openDungeonPackage(listOf(dynamic, open), "em_the_colosseum") shouldBe open
        openDungeonPackage(listOf(open, dynamic), "em_the_colosseum") shouldBe open
        openDungeonPackage(listOf(dynamic), "em_the_colosseum") shouldBe null
        openDungeonPackage(listOf(open), "em_other") shouldBe null
    }

    "live objectives use unfinished targets and disappear on completion" {
        val active = mockk<DungeonKillTargetObjective>()
        val complete = mockk<DungeonKillTargetObjective>()
        every { active.isCompleted } returns false
        every { complete.isCompleted } returns true
        dungeonObjectiveText("vampire_manor_lair.yml", listOf(active)) shouldBe "Победите Короля вампиров."
        dungeonObjectiveText("goblin_kingdom.yml", listOf(complete, active, active)) shouldBe
            "Победите трёх вожаков гоблинов · 1 / 3"
        dungeonObjectiveText("vampire_manor_lair.yml", listOf(complete)) shouldBe null
        dungeonObjectiveText("vampire_manor_lair.yml", emptyList()) shouldBe null
    }

    "an unavailable native objective snapshot only falls back to the authored goal" {
        val fields = mockk<ContentPackagesConfigFields>()
        val instance = mockk<DungeonInstance>()
        every { instance.contentPackagesConfigFields } returns fields
        every { fields.filename } returns "vampire_manor_lair.yml"
        // No live objective list in this instance. Its native snapshot cannot be read.
        NativeDungeonObjectives.current(instance) shouldBe "Победите Короля вампиров."
        every { fields.filename } returns "unknown.yml"
        NativeDungeonObjectives.current(instance) shouldBe null
    }

    "keeps metadata optional for existing visit consumers" {
        DungeonVisit("run").name shouldBe null
        DungeonVisit("run").stats shouldBe null
        DungeonVisitStats(playerCount = 2, difficulty = "hard", level = 15) shouldBe
            DungeonVisitStats(2, "hard", 15)
    }

    "matches EliteMobs native wormhole trigger and relocates open entry" {
        val paper = MockBukkitTestRuntime.open()
        try {
            val world = paper.addSimpleWorld("dungeon")
            val authored = Location(world, -7.5, 145.0, -11.5)
            val volume = NativeWormholeVolume(Location(world, -7.5, 145.0, -11.5), wormholeTriggerRadiusSquared(1.0))
            val destination = normalizeDungeonEntry(authored, world, listOf(volume)) {
                it.x == -5.5 && it.y == 145.0 && it.z == -11.5
            }
            isNativeWormholeTrigger(authored, listOf(volume)) shouldBe true
            destination shouldBe Location(world, -5.5, 145.0, -11.5)
        } finally { paper.close() }
    }

    "normalizes fractional native start to an existing floor candidate" {
        val paper = MockBukkitTestRuntime.open()
        try {
            val world = paper.addSimpleWorld("dungeon")
            val authored = Location(world, -9.5, -38.8, 35.5)
            val destination = normalizeDungeonEntry(authored, world, emptyList()) { it.x == -9.5 && it.y == -40.0 && it.z == 35.5 }
            destination shouldBe Location(world, -9.5, -40.0, 35.5)
        } finally { paper.close() }
    }

    "returns no entry when no bounded safe candidate exists" {
        val paper = MockBukkitTestRuntime.open()
        try {
            val world = paper.addSimpleWorld("dungeon")
            normalizeDungeonEntry(Location(world, 0.0, 70.0, 0.0), world, emptyList()) { false }.shouldBeNull()
        } finally { paper.close() }
    }

    "uses EliteMobs native wormhole trigger radius" {
        wormholeTriggerRadiusSquared(1.0) shouldBeExactly 2.25
        wormholeTriggerRadiusSquared(2.0) shouldBeExactly 9.0
    }
})

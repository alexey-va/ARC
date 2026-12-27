package ru.arc.adapt

import art.arcane.adapt.AdaptConfig
import art.arcane.adapt.api.world.PlayerData
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Statistic
import org.bukkit.entity.Enemy
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerStatisticIncrementEvent
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.math.sqrt

class AdaptDailyQuestTest : StringSpec({
    "only a free or fully cooled down profile can take another route" {
        val now = 1_798_100_000_000L
        trainingAvailable(0, now) shouldBe true
        trainingAvailable(now, now) shouldBe false
        trainingAvailable(now, now + TRAINING_DAY - 1) shouldBe false
        trainingAvailable(now, now + TRAINING_DAY) shouldBe true
        activeTraining(now) shouldBe null
        for (route in Training.entries) {
            val accepted = -route.code.toLong()
            trainingAvailable(accepted, now + TRAINING_DAY) shouldBe false
            activeTraining(accepted) shouldBe route
            for (done in 0 until route.goal) {
                val state = route.state(done)
                activeTraining(state) shouldBe route
                trainingCount(state) shouldBe done
            }
            activeTraining(route.state(route.goal)) shouldBe null
            val place = route.place ?: continue
            place.reached(43.65, 71.0, -29.5) shouldBe false
            place.reached(place.x + 15.0, place.y + 10.0, place.z.toDouble()) shouldBe true
            place.reached(place.x + 15.01, place.y.toDouble(), place.z.toDouble()) shouldBe false
            place.reached(place.x.toDouble(), place.y + 10.1, place.z.toDouble()) shouldBe false
        }
    }

    "only known unseen destinations are offered, and an old offer cannot reopen a visited destination" {
        for (history in listOf(0, 2, 15)) {
            (0L..11L).map { dailyTraining(it, history) }.toSet() shouldBe
                setOf(Training.CRAFT, Training.MINE, Training.KILL)
        }
        dailyTraining(4, 1) shouldBe Training.WORKSHOP
        dailyTraining(4, 3) shouldBe Training.FARM
        dailyTraining(4, 7) shouldBe Training.GUILD
        val seen = TrainingProfile(visits = 3)
        acceptTraining(seen.data, 0, Training.WORKSHOP, 1000) shouldBe false
        acceptTraining(seen.data, 0, Training.FARM, 1000) shouldBe true
        // Previously accepted routes use exactly the same negative IDs, including with no history.
        for (code in 1..3) {
            val old = TrainingProfile(-code.toLong())
            val route = requireNotNull(activeTraining(old.state))
            advanceTraining(old.data, route, 1, 2000) { 50.0 } shouldBe true
            old.state shouldBe 2000L
            old.xp shouldBe 51.0
        }
    }

    "one profile survives a backend handoff, duplicate acceptance, partial progress and a repeated final event" {
        val now = 1_798_100_000_000L
        for (route in listOf(Training.CRAFT, Training.MINE, Training.KILL)) {
            val spawn = TrainingProfile(now - TRAINING_DAY)
            val previous = spawn.state
            acceptTraining(spawn.data, previous, route, now) shouldBe true
            acceptTraining(spawn.data, previous, route, now) shouldBe false
            advanceTraining(spawn.data, Training.GUILD, 5, now) { error("wrong event") } shouldBe false
            advanceTraining(spawn.data, route, 0, now) { error("no increase") } shouldBe false
            advanceTraining(spawn.data, route, route.goal - 1, now) { error("early reward") } shouldBe false
            val survival = TrainingProfile(spawn.state, xp = spawn.xp)
            trainingCount(survival.state) shouldBe route.goal - 1
            advanceTraining(survival.data, route, 1, now) { null } shouldBe false
            advanceTraining(survival.data, route, 64, now) { 2082.0 } shouldBe true
            advanceTraining(survival.data, route, 64, now) { error("duplicate reward") } shouldBe false
            val returned = TrainingProfile(survival.state, xp = survival.xp)
            returned.xp shouldBe 2083.0
            acceptTraining(returned.data, now, route, now + TRAINING_DAY - 1) shouldBe false
            acceptTraining(returned.data, now, route, now + TRAINING_DAY) shouldBe true
        }
    }

    "only real increments count, including batch crafting, suspended worlds and the Creative fallback" {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.createSimplePlugin("Training")
            val player = paper.addPlayer("Rookie")
            val profile = TrainingProfile(Training.CRAFT.state())
            var blocked = false
            val config = mockk<AdaptConfig>()
            every { config.isWorldBlacklisted(any()) } answers { blocked }
            every { config.experienceMaxLevel } returns 1000
            every { config.powerPerLevel } returns 0.65
            val quest = AdaptDailyQuest(owner, mockk(), { profile.data }, {}, { config })
            fun change(stat: Statistic, material: Material, amount: Int = 1, cancelled: Boolean = false) {
                val event = PlayerStatisticIncrementEvent(player, stat, 30, 30 + amount, material)
                event.isCancelled = cancelled
                paper.callEvent(event)
            }
            quest.use {
                player.gameMode = GameMode.SURVIVAL
                change(Statistic.CRAFT_ITEM, Material.SOUL_TORCH)
                change(Statistic.CRAFT_ITEM, Material.TORCH, 4, cancelled = true)
                blocked = true
                change(Statistic.CRAFT_ITEM, Material.TORCH, 4)
                blocked = false
                profile.state shouldBe Training.CRAFT.state()
                change(Statistic.CRAFT_ITEM, Material.TORCH, 4)
                profile.state shouldBe Training.CRAFT.state(4)
                profile.state = Training.MINE.state()
                change(Statistic.MINE_BLOCK, Material.COBBLESTONE)
                change(Statistic.MINE_BLOCK, Material.STONE)
                change(Statistic.MINE_BLOCK, Material.DEEPSLATE)
                profile.state shouldBe Training.MINE.state(2)
                player.gameMode = GameMode.CREATIVE
                val stone = player.world.getBlockAt(0, 60, 0)
                stone.type = Material.STONE
                paper.callEvent(BlockBreakEvent(stone, player).also { it.isCancelled = true })
                paper.callEvent(BlockBreakEvent(stone, player))
                change(Statistic.MINE_BLOCK, Material.STONE)
                profile.state shouldBe Training.MINE.state(3)
            }
            player.gameMode = GameMode.SURVIVAL
            change(Statistic.MINE_BLOCK, Material.STONE)
            profile.state shouldBe Training.MINE.state(3)
        }
    }

    "only player kills of natural enemies count, and only an active visit exposes a compass in its world" {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.createSimplePlugin("QuestTargets")
            val player = mockk<Player>()
            val world = paper.addSimpleWorld("rc_origin_spawn")
            every { player.world } returns world
            every { player.gameMode } returns GameMode.SURVIVAL
            val config = mockk<AdaptConfig>()
            every { config.isWorldBlacklisted(any()) } returns false
            every { config.experienceMaxLevel } returns 1000
            every { config.powerPerLevel } returns 0.65
            val profile = TrainingProfile(Training.KILL.state())
            AdaptDailyQuest(owner, mockk(), { profile.data }, {}, { config }).use { quest ->
                val mob = mockk<Enemy>()
                val death = mockk<EntityDeathEvent>()
                every { death.entity } returns mob
                every { mob.world } returns world
                every { mob.killer } returns player
                every { mob.entitySpawnReason } returns CreatureSpawnEvent.SpawnReason.SPAWNER
                quest.onDeath(death)
                every { mob.entitySpawnReason } returns CreatureSpawnEvent.SpawnReason.NATURAL
                every { death.damageSource.causingEntity } returns null
                quest.onDeath(death)
                profile.state shouldBe Training.KILL.state()
                every { death.damageSource.causingEntity } returns player
                quest.onDeath(death)
                profile.state shouldBe Training.KILL.state(1)
                quest.activeVisitTarget(player) shouldBe null
                profile.state = -1
                quest.activeVisitTarget(player)?.blockX shouldBe -35
                every { player.world } returns paper.addSimpleWorld("survival")
                quest.activeVisitTarget(player) shouldBe null
            }
        }
    }

    "the nonlinear master curve advances exactly one permanent point and stops at cap" {
        val curve = { l: Double -> l * l * 100.0 }
        val inverse = { xp: Double -> sqrt(xp / 100.0) }
        for (earned in 0 until 650) {
            val xp = curve((earned + 0.9) / 0.65)
            val delta = requireNotNull(trainingXp(xp, earned, 0.65, 1000, curve, inverse))
            (inverse(xp + delta) * 0.65).toInt() shouldBe earned + 1
        }
        trainingXp(curve(1000.0), 650, 0.65, 1000, curve, inverse) shouldBe null
        trainingXp(1.0, 0, 0.65, 1000, curve) { 4.0 } shouldBe null
    }

    "skills remain accessible without accepting and all destinations have an explicit action" {
        for (theme in listOf(null, DialogDecoration.library())) for (route in Training.entries) {
            var accepted = 0
            var opened = 0
            val screen = AdaptDialogLayout(theme).training(route, { opened++ }) { accepted++ }
            val body = screen.body.joinToString { PlainTextComponentSerializer.plainText().serialize(skillText(it.text)) }
            body shouldContain route.objective
            body shouldContain route.hint
            body shouldContain "+1 очко навыков"
            Regex("""-?\d+ -?\d+ -?\d+""").containsMatchIn(body) shouldBe false
            screen.buttons.map { PlainTextComponentSerializer.plainText().serialize(skillText(it.label)) } shouldBe
                listOf("Взять задание", "Навыки")
            screen.buttons.last().onClick.handle(mockk())
            opened shouldBe 1
            accepted shouldBe 0
            screen.buttons.first().onClick.handle(mockk())
            accepted shouldBe 1
        }
    }
})

private class TrainingProfile(var state: Long = 0, visits: Int = 0, var xp: Double = 1.0) {
    val data = mockk<PlayerData>()
    init {
        every { data.getStat(TRAINING_STAT) } answers { state.toDouble() }
        every { data.getStat(VISITS_STAT) } returns visits.toDouble()
        every { data.addStat(TRAINING_STAT, any()) } answers { state += secondArg<Double>().toLong() }
        every { data.giveMasterXp(any()) } answers { xp += firstArg<Double>() }
        every { data.maxPower } returns 0
        every { data.regionPowerBonus } returns 0
    }
}

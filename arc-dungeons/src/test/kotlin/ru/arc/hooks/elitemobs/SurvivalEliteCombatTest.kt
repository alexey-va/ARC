package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.api.EliteMobDamagedByPlayerEvent
import com.magmaguy.elitemobs.api.EliteMobDeathEvent
import com.magmaguy.elitemobs.api.EliteMobRemoveEvent
import com.magmaguy.elitemobs.api.EliteMobSpawnEvent
import com.magmaguy.elitemobs.api.PlayerDamagedByEliteMobEvent
import com.magmaguy.elitemobs.api.internal.RemovalReason
import com.magmaguy.elitemobs.config.MobCombatSettingsConfig
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfigFields
import com.magmaguy.elitemobs.mobconstructor.EliteEntity
import com.magmaguy.elitemobs.mobconstructor.custombosses.CustomBossEntity
import com.magmaguy.elitemobs.skills.SkillXPCalculator
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.Zombie
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import ru.arc.paper.testing.MockBukkitTestRuntime

class SurvivalEliteCombatTest : FreeSpec({
    lateinit var paper: MockBukkitTestRuntime
    lateinit var player: Player
    lateinit var body: Zombie

    beforeEach {
        paper = MockBukkitTestRuntime.open()
        val plugin = paper.createSimplePlugin("SurvivalCombat")
        paper.server.pluginManager.registerEvents(SurvivalEliteCombat(plugin), plugin)
        val world = paper.addSimpleWorld("survival")
        player = paper.addPlayer("traveller")
        body = world.spawn(Location(world, 0.0, 64.0, 0.0), Zombie::class.java)
        mockkStatic(MobCombatSettingsConfig::class)
        every { MobCombatSettingsConfig.isUseRecommendedHealthScaling() } returns true
        every { MobCombatSettingsConfig.isUseScaledCombatForNaturalElites() } returns true
    }

    afterEach {
        unmockkStatic(MobCombatSettingsConfig::class)
        paper.close()
    }

    fun incoming(elite: EliteEntity, amount: Double = 10.0): PlayerDamagedByEliteMobEvent {
        val source = mockk<EntityDamageByEntityEvent>(relaxed = true)
        every { source.entity } returns player
        return PlayerDamagedByEliteMobEvent(elite, player, source, null, amount)
    }

    "native HP, scaled combat and incoming damage change once, while the reward uses the original multiplier" {
        val elite: EliteEntity = TestElite(body)
        elite.maxHealth shouldBe 70.0
        paper.callEvent(EliteMobSpawnEvent(elite))
        // The native natural spawn constructor calculates the maximum again after firing the event.
        elite.setMaxHealth()
        paper.callEvent(EliteMobSpawnEvent(elite))
        elite.maxHealth shouldBe 56.0
        body.getAttribute(Attribute.MAX_HEALTH)!!.baseValue shouldBe 56.0
        body.health shouldBe 56.0
        elite.healthMultiplier shouldBe 0.8
        elite.level shouldBe 25
        val hit = incoming(elite)
        paper.callEvent(hit)
        hit.damage shouldBe 8.0
        elite.damageMultiplier shouldBe 1.0
        var reward = 0.0
        paper.server.pluginManager.registerEvents(object : Listener {
            @EventHandler
            fun atNativePriority(event: EliteMobDeathEvent) {
                val mob = event.eliteEntity
                reward = SkillXPCalculator.calculateMobXP(mob.level) *
                    SkillXPCalculator.calculateBossXPMultiplier(mob.healthMultiplier, mob.damageMultiplier)
            }
        }, paper.createSimplePlugin("RewardObserver"))
        paper.callEvent(EliteMobDeathEvent(elite))
        reward shouldBe 625.0
    }

    "first contact keeps a normalized boss wounded and removal allows a fresh phase" {
        val elite: EliteEntity = TestBoss(body)
        elite.maxHealth shouldBe 175.0
        elite.health = elite.maxHealth / 2
        val hit = EliteMobDamagedByPlayerEvent(elite, player, 7.0, false)
        paper.callEvent(hit)
        hit.damage shouldBe 7.0
        elite.maxHealth shouldBe 140.0
        elite.health shouldBe 70.0
        paper.callEvent(EliteMobRemoveEvent(elite, RemovalReason.PHASE_BOSS_PHASE_END))
        elite.healthMultiplier shouldBe 2.5
        elite.healthMultiplier = 2.0
        elite.setMaxHealth()
        elite.resetMaxHealth()
        paper.callEvent(EliteMobSpawnEvent(elite))
        elite.maxHealth shouldBe 112.0
        elite.health shouldBe 112.0
    }

    "returning to a wounded boss after unload keeps the same remaining HP" {
        val elite: EliteEntity = TestBoss(body, normalized = false)
        paper.callEvent(EliteMobSpawnEvent(elite))
        elite.health = 70.0
        for (reason in listOf(RemovalReason.CHUNK_UNLOAD, RemovalReason.WORLD_UNLOAD)) {
            paper.callEvent(EliteMobRemoveEvent(elite, reason))
            elite.setMaxHealth()
            paper.callEvent(EliteMobSpawnEvent(elite))
            elite.maxHealth shouldBe 140.0
            elite.health shouldBe 70.0
        }
        paper.callEvent(EliteMobDeathEvent(elite))
        elite.healthMultiplier shouldBe 2.5
    }

    "cancelled actions and player class minions keep their native values" {
        val elite: EliteEntity = TestElite(body)
        paper.callEvent(EliteMobSpawnEvent(elite).also { it.isCancelled = true })
        val cancelled = incoming(elite).also { it.isCancelled = true }
        paper.callEvent(cancelled)
        cancelled.damage shouldBe 10.0
        elite.maxHealth shouldBe 70.0
        elite.setNaturalEntity(false)
        elite.setEliteLoot(false)
        paper.callEvent(EliteMobSpawnEvent(elite))
        val hit = incoming(elite)
        paper.callEvent(hit)
        hit.damage shouldBe 10.0
        elite.maxHealth shouldBe 70.0
    }
})

/** Skip native AI construction while exercising EliteMobs' own HP, attribute and event implementations. */
private class TestElite(body: LivingEntity) : EliteEntity() {
    init {
        livingEntity = body
        unsyncedLivingEntity = body
        entityType = body.type
        setLevel(25)
        setNaturalEntity(true)
        setMaxHealth()
    }
}

private class TestBoss(body: LivingEntity, normalized: Boolean = true) : CustomBossEntity(
    CustomBossesConfigFields("survival_test.yml", body.type, true, "Guard", "25").apply {
        setHealthMultiplier(2.5)
        setNormalizedCombat(normalized)
        setDropsEliteMobsLoot(false)
    },
) {
    init {
        livingEntity = body
        unsyncedLivingEntity = body
        entityType = body.type
        if (normalized) setNormalizedMaxHealth() else setMaxHealth()
    }
}

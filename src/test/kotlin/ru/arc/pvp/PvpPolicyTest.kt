package ru.arc.pvp

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.damage.DamageSource
import org.bukkit.entity.Firework
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.AreaEffectCloud
import org.bukkit.entity.ThrownPotion
import org.bukkit.event.entity.AreaEffectCloudApplyEvent
import org.bukkit.event.entity.EntityCombustByEntityEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.PotionSplashEvent
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import org.bukkit.potion.PotionEffectTypeCategory
import ru.arc.dungeons.api.ArcPvpService.Result
import ru.arc.paper.testing.MockBukkitTestRuntime

class PvpPolicyTest : StringSpec({
    "world ignore blocks melee before weapon effects and rechecks the owner at impact" {
        MockBukkitTestRuntime.open().use { paper ->
            val attacker = paper.server.addPlayer()
            val victim = paper.server.addPlayer()
            val other = paper.server.addPlayer()
            val arrow = mockk<Projectile>()
            every { arrow.shooter } returns attacker
            val melee = mockk<PrePlayerAttackEntityEvent>(relaxed = true)
            every { melee.player } returns attacker
            every { melee.attacked } returns victim
            every { melee.willAttack() } returns true
            val hit = mockk<EntityDamageByEntityEvent>(relaxed = true)
            every { hit.entity } returns victim
            every { hit.damageSource.causingEntity } returns null
            every { hit.damager } returns arrow
            val burn = mockk<EntityCombustByEntityEvent>(relaxed = true)
            every { burn.entity } returns victim
            every { burn.combuster } returns arrow
            val pair = setOf(attacker.uniqueId, victim.uniqueId)
            var hidden = false
            PvpPolicy({ false }, { _, _, _ -> Result.ALLOWED }, { Component.text(it.name) },
                blocksPvp = { a, b -> hidden && setOf(a, b) == pair }).use { policy ->
                policy.check(attacker, victim, arrow) shouldBe Result.ALLOWED
                hidden = true
                policy.check(attacker, victim, arrow) shouldBe Result.IGNORED
                policy.check(victim, attacker, victim) shouldBe Result.IGNORED
                policy.check(other, victim, other) shouldBe Result.ALLOWED
                policy.check(attacker, attacker, arrow) shouldBe Result.ALLOWED
                attacker.nextMessage() shouldBe null
                policy.onPreAttack(melee)
                policy.onDamage(hit)
                policy.onCombust(burn)
                verify(exactly = 1) { melee.isCancelled = true }
                verify(exactly = 1) { hit.isCancelled = true }
                verify(exactly = 1) { burn.isCancelled = true }
                attacker.nextMessage() shouldBe "IGNORED"
                victim.nextMessage() shouldBe null
                hidden = false
                policy.onPreAttack(melee)
                policy.onDamage(hit)
                policy.onCombust(burn)
                verify(exactly = 1) { melee.isCancelled = any() }
                verify(exactly = 1) { hit.isCancelled = any() }
                verify(exactly = 1) { burn.isCancelled = any() }
                policy.check(victim, attacker, victim) shouldBe Result.ALLOWED
            }
        }
    }

    "either settlement blocks the same attack for every identity and a query stays silent" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.server.addSimpleWorld("pvp")
            val attacker = paper.server.addPlayer()
            val victim = paper.server.addPlayer()
            attacker.teleport(Location(world, 0.0, 64.0, 0.0))
            victim.teleport(Location(world, 20.0, 64.0, 0.0))
            var protectedX: Double? = null
            var teamChecks = 0
            PvpPolicy({ it.x == protectedX }, { _, _, _ -> teamChecks++; Result.ALLOWED }, { Component.text(it.name) }).use { policy ->
                policy.check(attacker, victim, attacker) shouldBe Result.ALLOWED
                protectedX = 0.0
                policy.check(attacker, victim, attacker) shouldBe Result.SETTLEMENT
                protectedX = 20.0
                policy.check(attacker, victim, attacker) shouldBe Result.SETTLEMENT
                teamChecks shouldBe 1
                attacker.nextMessage() shouldBe null
            }
        }
    }

    "native damage uses the indirect owner and never uncancels another plugin's veto" {
        MockBukkitTestRuntime.open().use { paper ->
            val attacker = paper.server.addPlayer()
            val victim = paper.server.addPlayer()
            val projectile = mockk<Projectile>()
            val source = mockk<DamageSource>()
            val event = mockk<EntityDamageByEntityEvent>(relaxed = true)
            every { event.entity } returns victim
            every { event.damager } returns projectile
            every { event.damageSource } returns source
            every { source.causingEntity } returns attacker
            every { event.isCancelled } returns true
            var result = Result.ALLOWED
            PvpPolicy({ false }, { owner, target, direct ->
                owner shouldBe attacker
                target shouldBe victim
                direct shouldBe projectile
                result
            }, { Component.text(it.name) }).use { policy ->
                policy.onDamage(event)
                verify(exactly = 0) { event.isCancelled = any() }
                result = Result.TEAM
                policy.onDamage(event)
                verify(exactly = 1) { event.isCancelled = true }
                verify(exactly = 0) { event.isCancelled = false }
                attacker.nextMessage() shouldBe "TEAM"
            }
        }
    }

    "only the pilot is protected from their own attached firework and nearby players keep normal PvP rules" {
        MockBukkitTestRuntime.open().use { paper ->
            val pilot = paper.server.addPlayer()
            val other = paper.server.addPlayer()
            var teamResult = Result.ALLOWED
            PvpPolicy({ false }, { _, _, _ -> teamResult }, { Component.text(it.name) }).use { policy ->
                fun damageCancelled(owner: Player, boosted: Player?, victim: Player): Boolean {
                    val rocket = mockk<Firework>()
                    every { rocket.shooter } returns owner
                    every { rocket.attachedTo } returns boosted
                    val event = mockk<EntityDamageByEntityEvent>(relaxed = true)
                    every { event.entity } returns victim
                    every { event.damager } returns rocket
                    every { event.damageSource.causingEntity } returns owner
                    var cancelled = false
                    every { event.isCancelled = any() } answers { cancelled = firstArg() }
                    policy.onDamage(event)
                    return cancelled
                }

                damageCancelled(pilot, pilot, pilot) shouldBe true
                damageCancelled(pilot, null, pilot) shouldBe false
                damageCancelled(other, pilot, pilot) shouldBe false
                damageCancelled(pilot, pilot, other) shouldBe false
                pilot.nextMessage() shouldBe null
                teamResult = Result.TEAM_PROJECTILE
                damageCancelled(pilot, pilot, other) shouldBe true
                pilot.nextMessage() shouldBe "TEAM_PROJECTILE"
            }
        }
    }

    "feedback is shared across reasons and bounded to one message every two seconds" {
        MockBukkitTestRuntime.open().use { paper ->
            val attacker = paper.server.addPlayer()
            var now = 0L
            PvpPolicy({ false }, { _, _, _ -> Result.ALLOWED }, { Component.text(it.name) }, { now }).use { policy ->
                policy.notifyDenied(attacker, Result.ALLOWED)
                policy.notifyDenied(attacker, Result.SETTLEMENT)
                now = 1_999
                policy.notifyDenied(attacker, Result.TEAM)
                now = 2_000
                policy.notifyDenied(attacker, Result.ALLY)
                attacker.nextMessage() shouldBe "SETTLEMENT"
                attacker.nextMessage() shouldBe "ALLY"
                attacker.nextMessage() shouldBe null
            }
        }
    }

    "harmful splash and remaining cloud targets share the policy without inventing native removed targets" {
        MockBukkitTestRuntime.open().use { paper ->
            val attacker = paper.server.addPlayer()
            val victim = paper.server.addPlayer()
            val other = paper.server.addPlayer()
            val effectType = mockk<PotionEffectType>()
            every { effectType.category } returns PotionEffectTypeCategory.HARMFUL
            val effect = PotionEffect(effectType, 40, 0)
            val potion = mockk<ThrownPotion>()
            every { potion.shooter } returns attacker
            every { potion.effects } returns listOf(effect)
            val splash = mockk<PotionSplashEvent>(relaxed = true)
            every { splash.potion } returns potion
            every { splash.affectedEntities } returns listOf(victim, other)
            val cloud = mockk<AreaEffectCloud>()
            every { cloud.source } returns attacker
            every { cloud.customEffects } returns listOf(effect)
            val remaining = mutableListOf<org.bukkit.entity.LivingEntity>(victim, other)
            val apply = mockk<AreaEffectCloudApplyEvent>()
            every { apply.entity } returns cloud
            every { apply.affectedEntities } returns remaining
            var teamProtection = false
            PvpPolicy({ false }, { _, _, _ -> if (teamProtection) Result.TEAM else Result.ALLOWED }, { Component.text(it.name) },
                blocksPvp = { a, b -> a == attacker.uniqueId && b == victim.uniqueId }).use { policy ->
                policy.onSplash(splash)
                verify(exactly = 1) { splash.setIntensity(victim, 0.0) }
                verify(exactly = 0) { splash.setIntensity(other, any()) }
                policy.onCloud(apply)
                remaining shouldBe listOf(other)
                attacker.nextMessage() shouldBe "IGNORED"
                attacker.nextMessage() shouldBe null
                teamProtection = true
                policy.onSplash(splash)
                verify(exactly = 1) { splash.setIntensity(other, 0.0) }
                policy.onCloud(apply)
                remaining shouldBe emptyList()
                attacker.nextMessage() shouldBe null
            }
        }
    }
})

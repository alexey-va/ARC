package ru.arc.staffspells

import com.magmaguy.elitemobs.api.EliteMobDamagedByPlayerEvent
import com.magmaguy.elitemobs.mobconstructor.EliteEntity
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.EnderDragon
import org.bukkit.entity.EnderDragonPart
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.bukkit.event.player.PlayerItemHeldEvent
import ru.arc.eliteloot.BladeStyle
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class BladeCombatTest : FreeSpec({
    "the HUD reads only accepted hits for the exact sword and the same three-second window as combat" {
        bladeBattle { h ->
            val id = h.player.uniqueId
            val grip = requireNotNull(h.blade)
            fun hits(held: BladeGrip = grip) = h.listener.hudState(id, held)?.hits
            hits() shouldBe 0
            h.hit(cancelLate = true)
            hits() shouldBe 0
            h.hit()
            h.hit()
            hits() shouldBe 2
            hits(grip.copy(serial = "another")) shouldBe 0
            hits(grip.copy(slot = 1)) shouldBe 0
            h.hit(gap = 60, cancelSwing = true)
            hits() shouldBe 2
            h.hit(gap = 1, cancelSwing = true)
            hits() shouldBe 0
            h.hit()
            hits() shouldBe 1
            h.listener.held(PlayerItemHeldEvent(h.player, 0, 1))
            hits() shouldBe 0
        }
    }

    "counter and third-hit bonuses add once, with consumption deferred until an accepted direct hit" {
        bladeBattle { h ->
            h.hit()
            h.hit()
            h.reply = true
            h.hit(sweeping = true) shouldBe 100.0
            h.hit(cancelLate = true) shouldBe (157.0 plusOrMinus .00001)
            h.hit(zero = true) shouldBe (157.0 plusOrMinus .00001)
            h.reply shouldBe true
            h.hit(duplicate = true) shouldBe (157.0 plusOrMinus .00001)
            h.reply shouldBe false
            h.responses shouldBe 1
            h.impacts shouldBe emptyList()
            h.hit() shouldBe 100.0
        }
    }

    "only the third accepted hit is boosted once, even across a pack, and every style has the same budget" {
        bladeBattle { h ->
            for (style in BladeStyle.entries) {
                h.blade = BladeGrip(style, style.id, 0)
                h.hit() shouldBe 100.0
                h.hit(otherMob = true) shouldBe 100.0
                h.hit(duplicate = true) shouldBe (112.0 plusOrMinus .00001)
                h.impacts.last() shouldBe style
            }
            h.impacts shouldBe BladeStyle.entries.toList()
        }
    }

    "misses, fast swings, secondary damage, mismatched origins and blocked hits are free of combo credit" {
        bladeBattle { h ->
            h.hit(charge = .89f)
            h.hit(sweeping = true)
            h.hit(playerTarget = true)
            h.hit(cancelSwing = true)
            h.hit(allowed = false)
            h.hit(redirected = true)
            h.hit(unbound = true)
            h.hit(custom = true)
            h.hit(ranged = true)
            h.hit(cancelElite = true)
            h.hit(cancelRaw = true)
            h.hit(zero = true)
            h.impacts shouldBe emptyList()
            h.hit() shouldBe 100.0
            h.hit(charge = .90f) shouldBe 100.0
            h.hit(cancelLate = true) shouldBe (112.0 plusOrMinus .00001)
            h.hit(zero = true) shouldBe (112.0 plusOrMinus .00001)
            h.impacts shouldBe emptyList()
            h.hit() shouldBe (112.0 plusOrMinus .00001)
            h.impacts shouldBe listOf(BladeStyle.RIFT)
            h.hit() shouldBe 100.0
        }
    }

    "a gap of exactly 60 ticks works, 61 ticks, a swap and a different sword of the same style reset" {
        bladeBattle { h ->
            h.hit()
            h.hit()
            h.hit(gap = 61) shouldBe 100.0
            h.hit(gap = 60) shouldBe 100.0
            h.hit(gap = 60) shouldBe (112.0 plusOrMinus .00001)
            h.hit()
            h.hit()
            h.blade = h.blade!!.copy(serial = "different")
            h.hit() shouldBe 100.0
            h.hit() shouldBe 100.0
            h.listener.held(PlayerItemHeldEvent(h.player, 0, 1))
            h.hit() shouldBe 100.0
            h.blade = null
            repeat(3) { h.hit() shouldBe 100.0 }
            h.impacts.size shouldBe 1
        }
    }

    "a wing swing and damage to its owning dragon represent a single direct contact" {
        bladeBattle { h ->
            h.hit()
            h.hit()
            h.hit(dragon = true) shouldBe (112.0 plusOrMinus .00001)
            h.impacts shouldBe listOf(BladeStyle.RIFT)
        }
    }

    "the five contact scenes have distinct, finite, stable handles and a bounded lifetime" {
        BladeStyle.entries.map { style ->
            val start = bladeParts(style, 0)
            val identities = start.map { it.identity }
            (start.size in 1..36 && identities.filterNotNull().distinct().size == start.size) shouldBe true
            for (age in 0..15) {
                val frame = bladeParts(style, age)
                frame.map { it.identity } shouldBe identities
                frame.all { it.center.isFinite && it.scale.isFinite && it.rotation.isFinite &&
                    minOf(it.scale.x, it.scale.y, it.scale.z) > 0f } shouldBe true
            }
            bladeParts(style, -1) shouldBe emptyList()
            bladeParts(style, 16) shouldBe emptyList()
            bladeParts(style, 4).map { it.material }
        }.distinct().size shouldBe 5
    }
})

private fun bladeBattle(test: (BladeBattle) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { test(BladeBattle()) }
}

private class BladeBattle {
    var blade: BladeGrip? = BladeGrip(BladeStyle.RIFT, "first", 0)
    private var now = 0
    private var charge = 1f
    private var permitted = true
    val impacts = mutableListOf<BladeStyle>()
    val player = mockk<Player> {
        every { uniqueId } returns UUID.randomUUID()
        every { attackCooldown } answers { charge }
    }
    private fun mob() = mockk<LivingEntity> {
        every { uniqueId } returns UUID.randomUUID()
        every { isDead } returns false
        every { isValid } returns true
        every { isInvulnerable } returns false
    }
    private val first = mob()
    private val second = mob()
    private val source = mockk<DamageSource> {
        every { damageType } returns DamageType.PLAYER_ATTACK
        every { directEntity } returns player
        every { causingEntity } returns player
    }
    var reply = false
    var responses = 0
    private val arts = mockk<BladeArts>(relaxed = true) {
        every { hudState(any(), any(), any()) } answers { BladeHudState(secondArg(), hits = thirdArg()) }
        every { canCounter(any(), any(), any()) } answers { reply }
        every { confirmed(any(), any(), any(), any(), true) } answers { reply = false; responses++ }
    }
    val listener = BladeCombat({ now }, { blade }, { permitted }, arts) { _, _, style -> impacts += style }

    fun hit(gap: Int = 12, charge: Float = 1f, otherMob: Boolean = false, duplicate: Boolean = false,
        sweeping: Boolean = false, cancelSwing: Boolean = false, playerTarget: Boolean = false,
        allowed: Boolean = true, redirected: Boolean = false, unbound: Boolean = false, custom: Boolean = false,
        ranged: Boolean = false, cancelElite: Boolean = false, cancelRaw: Boolean = false, cancelLate: Boolean = false,
        zero: Boolean = false, dragon: Boolean = false): Double {
        now += gap
        this.charge = charge
        permitted = allowed
        val victim = when {
            playerTarget -> player
            dragon -> mockk<EnderDragon> {
                every { uniqueId } returns UUID.randomUUID()
                every { isDead } returns false
                every { isValid } returns true
                every { isInvulnerable } returns false
            }
            otherMob -> second
            else -> first
        }
        val struck = if (victim is EnderDragon) mockk<EnderDragonPart> { every { parent } returns victim } else victim
        listener.swing(PrePlayerAttackEntityEvent(player, struck, true).apply { isCancelled = cancelSwing })
        val raw = mockk<EntityDamageByEntityEvent>()
        every { raw.damager } returns player
        every { raw.entity } returns if (redirected) second else victim
        every { raw.damageSource } returns source
        every { raw.cause } returns if (sweeping) DamageCause.ENTITY_SWEEP_ATTACK else DamageCause.ENTITY_ATTACK
        every { raw.isCancelled } returns cancelRaw
        every { raw.finalDamage } returns if (zero) 0.0 else 100.0
        val elite = mockk<EliteEntity>()
        every { elite.livingEntity } returns victim
        val em = mockk<EliteMobDamagedByPlayerEvent>()
        every { em.player } returns player
        every { em.eliteMobEntity } returns elite
        every { em.entityDamageByEntityEvent } returns raw
        every { em.isCustomDamage } returns custom
        every { em.isRangedAttack } returns ranged
        every { em.magicHit } returns null
        every { em.isCancelled } returns cancelElite
        var result = 100.0
        every { em.damage } answers { result }
        every { em.damage = any() } answers { result = firstArg() }
        if (!unbound) listener.bind(raw)
        listener.modify(em)
        if (duplicate) listener.modify(em)
        if (cancelLate) every { raw.isCancelled } returns true
        listener.finish(raw)
        if (duplicate) listener.finish(raw)
        return result
    }
}

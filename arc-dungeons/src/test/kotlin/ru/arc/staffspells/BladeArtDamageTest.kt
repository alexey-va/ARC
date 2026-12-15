package ru.arc.staffspells

import com.magmaguy.elitemobs.api.EliteMobDamagedByPlayerEvent
import com.magmaguy.elitemobs.combatsystem.LevelScaling
import com.magmaguy.elitemobs.combatsystem.WeaponOffenseCalculator
import com.magmaguy.elitemobs.mobconstructor.EliteEntity
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class BladeArtDamageTest : FreeSpec({
    "the art substitutes only the sweep coefficient for a charged sword at several levels" {
        bladeArtBattle {
            for ((mob, skill, sword) in listOf(Triple(5, 5, 5), Triple(20, 15, 10), Triple(40, 45, 50))) {
                val direct = LevelScaling.calculateBaseDamageToElite(mob) *
                    WeaponOffenseCalculator.getAttackSpeedFactor("DIAMOND_SWORD", 1.6) *
                    LevelScaling.calculateOffensiveSkillAdjustment(skill, mob) *
                    WeaponOffenseCalculator.getWeaponAdjustment(sword.toDouble(), mob)
                for (power in listOf(.35, .9, 1.2)) {
                    val raw = raw()
                    val fraction = WeaponOffenseCalculator.getSweepMultiplier(raw)
                    fraction shouldBe .25
                    // Compare the same 50% resistance and crit roll, including EM's cent rounding.
                    val sweep = Math.round(direct * .5 * fraction * 100) / 100.0 * 1.5
                    val event = elite(raw, sweep)
                    val contact = contact(power)
                    contact.scale(event)
                    contact.scale(event)
                    event.damage shouldBe (direct * .5 * 1.5 * power plusOrMinus .031 * power)
                    raw.damage = event.damage
                    contact.guard(raw)
                    contact.accepted() shouldBe true
                    raw.isCancelled = true
                    contact.accepted() shouldBe false
                }
            }
        }
    }

    "a recursive hit by the same sword on the same mob cannot consume the art or its cancellation" {
        bladeArtBattle {
            val contact = contact(.5)
            val nested = raw(origin = source())
            val foreignEvent = elite(nested, 4.0)
            contact.scale(foreignEvent)
            contact.guard(nested)
            foreignEvent.damage shouldBe 4.0
            nested.isCancelled shouldBe false
            val owned = elite(raw(), 4.0)
            contact.scale(owned)
            owned.damage shouldBe 8.0
            val duplicate = raw()
            contact.guard(duplicate)
            duplicate.isCancelled shouldBe true
            owned.isCancelled shouldBe false
        }
    }

    "a declined, redirected or unrelated damage path never leaks the native seed or credits a hit" {
        bladeArtBattle {
            val missing = raw()
            contact(.6).guard(missing)
            missing.isCancelled shouldBe true
            for (event in listOf(
                elite(raw(), 0.0), elite(raw(), Double.NaN), elite(raw(), 1.0, custom = true),
                elite(raw(cause = DamageCause.ENTITY_ATTACK), 1.0), elite(raw(victim = player), 1.0),
                elite(raw(), 1.0).apply { isCancelled = true },
            )) {
                val contact = contact(.6)
                contact.scale(event)
                event.isCancelled shouldBe true
                event.entityDamageByEntityEvent.isCancelled shouldBe true
                contact.accepted() shouldBe false
            }
            BladeArtDamage.target(player, player) shouldBe false
            BladeArtDamage.target(player, mockk<ArmorStand>()) shouldBe false
            every { mob.isValid } returns false
            BladeArtDamage.target(player, mob) shouldBe false
            every { mob.isValid } returns true
            every { mob.isDead } returns true
            BladeArtDamage.target(player, mob) shouldBe false
            every { mob.isDead } returns false
            every { mob.isInvulnerable } returns true
            BladeArtDamage.target(player, mob) shouldBe false
            for (power in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
                BladeArtDamage.hit(player, mob, power) shouldBe false
            }
        }
    }

    "Paper returns a copy and rewraps it before listeners run" {
        val base = ArtSource(ArtHandle(DamageCause.ENTITY_ATTACK))
        val adapter = PaperSweepSource(base.javaClass)
        val sweep = adapter.copy(base) as ArtSource
        base.getHandle().cause shouldBe DamageCause.ENTITY_ATTACK
        sweep.getHandle().cause shouldBe DamageCause.ENTITY_SWEEP_ATTACK
        val owns = adapter.identity(sweep)
        owns(ArtSource(sweep.getHandle())) shouldBe true
        owns(base) shouldBe false
        owns(adapter.copy(base)) shouldBe false
    }
})

private fun bladeArtBattle(test: ArtBattle.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { ArtBattle().test() }
}

private class ArtBattle {
    val player = mockk<Player>()
    val mob = mockk<LivingEntity>()
    private val boss = mockk<EliteEntity> { every { livingEntity } returns mob }
    private val origin = source()

    fun source() = mockk<DamageSource> {
        every { damageType } returns DamageType.PLAYER_ATTACK
        every { directEntity } returns player
        every { causingEntity } returns player
    }

    fun raw(
        origin: DamageSource = this.origin,
        cause: DamageCause = DamageCause.ENTITY_SWEEP_ATTACK,
        victim: LivingEntity = mob,
    ) = EntityDamageByEntityEvent(player, victim, cause, origin, 1.0)

    fun elite(raw: EntityDamageByEntityEvent, damage: Double, custom: Boolean = false) =
        EliteMobDamagedByPlayerEvent(boss, player, raw, damage, false, custom, 1.0)

    fun contact(power: Double) = BladeArtContact(player, mob, power) { it === origin }
}

private class ArtSource(private val native: ArtHandle) : DamageSource by mockk<DamageSource>() {
    fun getHandle() = native
}

private class ArtHandle(val cause: DamageCause) {
    fun knownCause(cause: DamageCause) = ArtHandle(cause)
}

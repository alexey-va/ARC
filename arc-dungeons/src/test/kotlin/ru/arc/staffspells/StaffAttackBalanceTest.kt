package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import java.util.UUID
import kotlin.math.abs

class StaffAttackBalanceTest : FreeSpec({
    "taps, intermediate casts and full charges pay for the time spent holding" {
        for ((spell, hp, cd) in listOf(Triple(StaffSpell.EMBER, 10.0, 24L), Triple(StaffSpell.ICICLE, 7.0, 28L))) {
            val base = StaffSpellTuning(1.0, hp, cd)
            val first = 0
            val full = if (spell == StaffSpell.ICICLE) ICICLE_FULL_CHARGE_TICKS else 36
            val tap = base.playerAttack(spell, false, staffChargeProgress(spell, first), false)
            val tapRate = tap.vanillaDamage / (first + tap.cooldownTicks)
            for (ticks in first..full) {
                val attack = base.playerAttack(spell, false, staffChargeProgress(spell, ticks), false)
                val ratio = attack.vanillaDamage / (ticks + attack.cooldownTicks) / tapRate
                (ratio in .84..1.24) shouldBe true
                (attack.vanillaDamage < 15.1 && attack.cooldownTicks >= 8) shouldBe true
                (abs(attack.vanillaDamage - hp * attack.power) < 1e-8) shouldBe true
            }
            base.playerAttack(spell, false, 1.0, false).cooldownTicks shouldBe cd - if (spell == StaffSpell.EMBER) 16 else 0
            base.playerAttack(spell, false, 1.0, true).cooldownTicks shouldBe cd - if (spell == StaffSpell.EMBER) 8 else 0
            base.playerAttack(spell, false, 1.0, true).vanillaDamage shouldBe hp * 1.75
            base.playerAttack(spell, true, 0.0, false).cooldownTicks shouldBe if (spell == StaffSpell.EMBER) 48L else 42L
        }
    }

    "burst, splash, sustained waves and single-opponent budgets stay separate" {
        val base = StaffSpellTuning(1.0, 8.0, 24L)
        StaffSpell.available.forEach { spell ->
            base.playerAttack(spell, false, 0.0, true) shouldBe base
            val p = base.playerAttack(spell, false, 0.0, false)
            val s = base.playerAttack(spell, true, 0.0, false)
            (p.cooldownTicks == base.cooldownTicks && s.cooldownTicks > p.cooldownTicks) shouldBe true
            (p.power in .65..1.30 && s.power in .55..1.30) shouldBe true
        }
        listOf(1, 3, 8).map { n -> (0 until n).sumOf { staffSplashScale(it, false) } }
            .zip(listOf(1.0, 3.0, 5.75)).all { (a, b) -> abs(a - b) < 1e-8 } shouldBe true
        (0..7).all { staffSplashScale(it, true) == 1.0 } shouldBe true
        for (secondary in listOf(false, true)) {
            val starts = if (secondary) STAFF_REQUIEM_SECONDARY_CLANG_TICKS else STAFF_REQUIEM_PRIMARY_CLANG_TICKS
            val hits = starts.indices.map { staffRequiemWeight(secondary, it) }
            (abs(hits.sum() - (if (secondary) 1.35 else 1.0)) < 1e-8) shouldBe true
            hits.zipWithNext().all { (a, b) -> a > b && b > 0.0 } shouldBe true
        }
    }

    "starting a zero charge leaves hail intact and releasing between displays launches just the formed crystals" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("balance-tap")
            val player = h.player("ice", world, StaffSpell.ICICLE)
            h.zombie(world, .5, 10.0)
            h.controller.start()
            every { h.effects.releaseCharge(any(), any(), any()) } answers { firstArg<UUID?>() }
            for (tick in listOf(0, 1, 5, 7, 11, 12)) {
                h.controller.resetPlayer(player.uniqueId)
                h.visualPlays.clear()
                h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
                val hail = h.visualPlays.size
                hail shouldBe 7
                h.scheduler.tick(4)
                h.controller.charge(player, StaffSpell.ICICLE, 0.0)
                h.visualPlays.size shouldBe hail
                val lastFrame = staffChargeProgress(StaffSpell.ICICLE, tick / 2 * 2)
                h.controller.charge(player, StaffSpell.ICICLE, lastFrame)
                h.visualPlays.size shouldBe hail + staffIcicleCount(lastFrame)
                val actual = staffChargeProgress(StaffSpell.ICICLE, tick)
                h.controller.cast(player, StaffCastInput.PRIMARY, actual)
                h.visualPlays.size shouldBe hail + staffIcicleCount(actual)
                repeat(staffIcicleCount(actual)) { slot ->
                    staffIcicleChargeParts(actual, slot).isNotEmpty() shouldBe true
                }
            }
        }
    }

    "a primary mark and a black hole can finish independently on the same visible mob" {
        withStaffHarness(settings = staffSettings(markTicks = 18)) { h ->
            val world = h.solidCollisionWorld("balance-mark")
            val player = h.player("mark", world, StaffSpell.MARK)
            val target = h.zombie(world, .5, 6.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.PRIMARY, 0.0)
            h.scheduler.tick(4)
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(48)
            h.hits.count { it === target } shouldBe 6
            h.damageScales.count { it.first == .70 } shouldBe 1
            h.damageScales.count { it.first == .68 * .65 } shouldBe 1
        }
    }
})

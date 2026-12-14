package ru.arc.staffspells

import kotlin.math.roundToLong

/**
 * Relative to each server's base attack. Keep cooldowns, cast time and the shapes of the two
 * attacks independent. No multiplier here applies to movement, Q, mob spells or duel damage.
 */
private enum class StaffAttackProfile(val primary: Double, val secondary: Double) {
    CHAIN(.90, 1.20), MARK(.70, .68), FROST(1.12, .94), ICICLE(1.23, 1.06),
    LANCE(.76, .85), EMBER(.79, 1.08), NOVA(.91, .92), FAULT(1.06, .96),
    LUNAR(1.09, .95), GALE(1.28, 1.20), TIDE(.96, .86), REQUIEM(1.25, 1.30),
    PRISM(.68, .58), OSSUARY(1.04, .95), GRAVITY(1.0, .74), UNCHANGED(1.0, 1.0),
}

private fun attackProfile(spell: StaffSpell) = when (spell) {
    StaffSpell.CHAIN -> StaffAttackProfile.CHAIN
    StaffSpell.MARK -> StaffAttackProfile.MARK
    StaffSpell.FROST -> StaffAttackProfile.FROST
    StaffSpell.ICICLE -> StaffAttackProfile.ICICLE
    StaffSpell.LANCE -> StaffAttackProfile.LANCE
    StaffSpell.EMBER -> StaffAttackProfile.EMBER
    StaffSpell.NOVA -> StaffAttackProfile.NOVA
    StaffSpell.FAULT -> StaffAttackProfile.FAULT
    StaffSpell.LUNAR -> StaffAttackProfile.LUNAR
    StaffSpell.GALE -> StaffAttackProfile.GALE
    StaffSpell.TIDE -> StaffAttackProfile.TIDE
    StaffSpell.REQUIEM -> StaffAttackProfile.REQUIEM
    StaffSpell.PRISM -> StaffAttackProfile.PRISM
    StaffSpell.OSSUARY -> StaffAttackProfile.OSSUARY
    StaffSpell.GRAVITY -> StaffAttackProfile.GRAVITY
    StaffSpell.NECROMANCER, StaffSpell.INFERNO -> StaffAttackProfile.UNCHANGED
}

/** Recovery is measured from release. Only Ember and Icicle spend the extra 32 ticks charging. */
internal fun StaffSpellTuning.playerAttack(spell: StaffSpell, secondary: Boolean,
    charge: Double, duel: Boolean): StaffSpellTuning {
    val profile = attackProfile(spell)
    val weight = if (duel) 1.0 else if (secondary) profile.secondary else profile.primary
    val scaled = weight * (1.0 + .75 * charge)
    val credit = when {
        secondary || spell != StaffSpell.EMBER && spell != StaffSpell.ICICLE -> 0
        !duel -> 16
        spell == StaffSpell.ICICLE -> 10
        else -> 8
    }
    val recovery = when {
        !secondary -> (cooldownTicks - (charge * credit).roundToLong()).coerceAtLeast(minOf(8L, cooldownTicks))
        spell == StaffSpell.CHAIN -> maxOf(80L, cooldownTicks * 2)
        spell == StaffSpell.REQUIEM -> maxOf(100L, cooldownTicks * 2)
        spell == StaffSpell.MARK || spell == StaffSpell.EMBER -> cooldownTicks * 2
        else -> cooldownTicks * 3 / 2
    }
    return copy(power = power * scaled, vanillaDamage = vanillaDamage * scaled, cooldownTicks = recovery)
}

/** The first three contacts retain full force. Shared projectile sets continue the same budget. */
internal fun staffSplashScale(index: Int, duel: Boolean): Double = if (duel || index < 3) 1.0 else .55

/** The first wave carries most of the damage even when recasting replaces the oldest bell. */
internal fun staffRequiemWeight(secondary: Boolean, pulse: Int): Double =
    if (secondary) organWeights[pulse] else bellWeights[pulse]

private val bellWeights = doubleArrayOf(.78, .14, .08)
private val organWeights = doubleArrayOf(.75, .24, .17, .12, .07)

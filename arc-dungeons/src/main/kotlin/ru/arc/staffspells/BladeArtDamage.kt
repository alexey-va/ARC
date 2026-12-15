package ru.arc.staffspells

import com.magmaguy.elitemobs.advancedcombat.AdvancedCombatEnemyAuthorization
import com.magmaguy.elitemobs.api.EliteMobDamagedByPlayerEvent
import com.magmaguy.elitemobs.combatsystem.WeaponOffenseCalculator
import com.magmaguy.elitemobs.entitytracker.EntityTracker
import org.bukkit.Bukkit
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause

/** One synchronous art contact. Paper owns the ordinary attack and hurt cooldowns. */
internal object BladeArtDamage : Listener {
    private var current: BladeArtContact? = null
    private var paper: PaperSweepSource? = null

    fun target(player: Player, target: LivingEntity): Boolean = staffDungeonBoundary(false) {
        target !is Player && target !is ArmorStand && target.isValid && !target.isDead && !target.isInvulnerable &&
            !target.hasMetadata("Elitemobs_NPC") && player.world == target.world &&
            Bukkit.getPluginManager().isPluginEnabled("EliteMobs") &&
            EntityTracker.getEliteMobEntity(target)?.livingEntity == target &&
            AdvancedCombatEnemyAuthorization.canTarget(player, target) && visible(player.eyeLocation, target)
    }

    fun hit(player: Player, target: LivingEntity, power: Double): Boolean {
        if (!power.isFinite() || power <= 0.0 || !Bukkit.isPrimaryThread() || current != null) return false
        return staffDungeonBoundary(false) {
            if (!this.target(player, target) || !eligibleBlade(player)) return@staffDungeonBoundary false
            val base = DamageSource.builder(DamageType.PLAYER_ATTACK)
                .withDirectEntity(player).withCausingEntity(player).build()
            val adapter = paper ?: PaperSweepSource(base.javaClass).also { paper = it }
            val sweep = adapter.copy(base)
            val contact = BladeArtContact(player, target, power, adapter.identity(sweep))
            val before = target.health + target.absorptionAmount
            current = contact
            try {
                // A native sweep starts at one HP. EM replaces it with the equipped sword's
                // formula, including SWORDS, combat mode, boss modifiers and anti-exploit.
                target.damage(1.0, sweep)
            } finally {
                current = null
            }
            contact.accepted() && before - (target.health + target.absorptionAmount) > 1e-6
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun scale(event: EliteMobDamagedByPlayerEvent) {
        current?.scale(event)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun guard(event: EntityDamageByEntityEvent) {
        current?.guard(event)
    }
}

/** Only the exact source created for this invocation can consume the multiplier. */
internal class BladeArtContact(
    private val player: Player,
    private val target: LivingEntity,
    private val power: Double,
    private val owns: (DamageSource) -> Boolean,
) {
    private var applied: EntityDamageByEntityEvent? = null

    fun scale(event: EliteMobDamagedByPlayerEvent) {
        val raw = event.entityDamageByEntityEvent ?: return
        if (applied === raw || !owns(raw.damageSource)) return
        if (applied != null || raw.isCancelled || event.isCancelled || event.isCustomDamage ||
            event.isRangedAttack || event.magicHit != null || event.player != player ||
            event.eliteMobEntity?.livingEntity != target || raw.entity != target || raw.damager != player ||
            raw.cause != DamageCause.ENTITY_SWEEP_ATTACK || raw.damageSource.damageType != DamageType.PLAYER_ATTACK ||
            raw.damageSource.directEntity != player || raw.damageSource.causingEntity != player
        ) {
            event.isCancelled = true
            return
        }
        // EM charges a sweep fully and multiplies by its secondary-hit fraction. Substitute
        // the art's coefficient before downstream skills, caps and shields see the damage.
        val fraction = WeaponOffenseCalculator.getSweepMultiplier(raw)
        val amount = event.damage * (power / fraction)
        if (!amount.isFinite() || amount <= 0.0 || !fraction.isFinite() || fraction <= 0.0) {
            event.isCancelled = true
            return
        }
        event.damage = amount
        applied = raw
    }

    fun guard(raw: EntityDamageByEntityEvent) {
        // If EM declined the hit, never let the unscaled vanilla seed through.
        if (raw !== applied && owns(raw.damageSource)) raw.isCancelled = true
    }

    fun accepted(): Boolean = applied?.let { !it.isCancelled && it.finalDamage.isFinite() && it.finalDamage > 0.0 } == true
}

/**
 * Bukkit's builder cannot mark a sweep. Paper 1.21.11 Player.doSweepAttack calls
 * knownCause on a fresh damage source, returning a copy. CraftEventFactory wraps that
 * handle again, so compare the handles by identity. No shared source or field is mutated.
 */
internal class PaperSweepSource(private val wrapper: Class<out DamageSource>) {
    private val handle = wrapper.getMethod("getHandle")
    private val mark = handle.returnType.getMethod("knownCause", DamageCause::class.java)
    private val wrap = wrapper.getConstructor(handle.returnType)

    fun copy(base: DamageSource): DamageSource {
        val original = handle.invoke(base)
        val sweep = mark.invoke(original, DamageCause.ENTITY_SWEEP_ATTACK)
        check(sweep != null && sweep !== original)
        return wrap.newInstance(sweep)
    }

    fun identity(source: DamageSource): (DamageSource) -> Boolean {
        val expected = handle.invoke(source)
        return { wrapper.isInstance(it) && handle.invoke(it) === expected }
    }
}

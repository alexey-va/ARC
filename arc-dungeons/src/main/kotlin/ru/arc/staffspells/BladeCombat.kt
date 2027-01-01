package ru.arc.staffspells

import com.magmaguy.elitemobs.api.EliteMobDamagedByPlayerEvent
import com.magmaguy.elitemobs.api.utils.EliteItemManager
import com.magmaguy.elitemobs.combatsystem.CombatDamageContext
import com.magmaguy.elitemobs.instanced.dungeons.DungeonInstance
import com.magmaguy.elitemobs.items.GearRestrictionHandler
import com.magmaguy.elitemobs.items.customenchantments.SoulbindEnchantment
import com.magmaguy.elitemobs.playerdata.ElitePlayerInventory
import com.magmaguy.elitemobs.playerdata.database.PlayerData
import com.magmaguy.elitemobs.skills.SkillType
import com.magmaguy.elitemobs.skills.WeaponIdentityResolver
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Bukkit
import org.bukkit.damage.DamageType
import org.bukkit.entity.EnderDragonPart
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import ru.arc.eliteloot.BladeStyle
import ru.arc.eliteloot.bladeSerial
import ru.arc.eliteloot.bladeStyle
import java.util.UUID

internal data class BladeGrip(val style: BladeStyle, val serial: String, val slot: Int)

internal fun bladeParts(style: BladeStyle, age: Int): List<StaffDisplayPart> = when (style) {
    BladeStyle.RIFT -> bladeRiftParts(age)
    BladeStyle.PHOENIX -> bladePhoenixParts(age)
    BladeStyle.LOTUS -> bladeLotusParts(age)
    BladeStyle.WOLF -> bladeWolfParts(age)
    BladeStyle.DRAGON -> bladeDragonParts(age)
}

internal fun bladeGrip(player: Player): BladeGrip? {
    val inventory = player.inventory
    val item = inventory.itemInMainHand
    if (item.type.isAir) return null
    return BladeGrip(bladeStyle(item) ?: return null, bladeSerial(item) ?: return null, inventory.heldItemSlot)
}

// A passive HUD check must not create EliteMobs' inventory snapshot or touch a pending combat context.
internal fun bladeEquipmentAllowed(player: Player): Boolean {
    if (!player.isOnline || !player.isValid || player.isDead || player.hasMetadata("NPC") ||
        StaffSpellsModule.mobTargetProtected(player) || player.itemInUse?.type?.name?.endsWith("_SPEAR") == true
    ) return false
    val match = PlayerData.getMatchInstance(player)
    if (match != null && match !is DungeonInstance) return false
    val item = player.inventory.itemInMainHand
    return EliteItemManager.isEliteMobsItem(item) && WeaponIdentityResolver.progressionSkill(item) == SkillType.SWORDS &&
        !EliteItemManager.isOnLastDamage(item) && GearRestrictionHandler.canEquip(player, item) &&
        SoulbindEnchantment.isValidSoulbindUser(item.itemMeta, player)
}

internal fun eligibleBlade(player: Player): Boolean =
    bladeEquipmentAllowed(player) && ElitePlayerInventory.getPlayer(player) != null &&
        !CombatDamageContext.isPlayerToEliteBypassActive() && !CombatDamageContext.isDamageTransferActive() &&
        !CombatDamageContext.isClassAbilityDamageActive() && CombatDamageContext.currentPlayerToEliteSource().isEmpty

/** A Paper swing can cause several events. Only its direct, accepted EliteMobs hit advances the series. */
internal class BladeCombat(
    private val tick: () -> Int = Bukkit::getCurrentTick,
    private val grip: (Player) -> BladeGrip? = ::bladeGrip,
    private val allowed: (Player) -> Boolean = ::eligibleBlade,
    private val arts: BladeArts? = null,
    private val impact: (Player, LivingEntity, BladeStyle) -> Unit = { player, target, style ->
        StaffSpellsModule.activeController()?.bladeImpact(player, target, style)
    },
) : Listener {
    private data class Series(val blade: BladeGrip, val tick: Int, val hits: Int)
    private class Swing(val blade: BladeGrip, val tick: Int, val target: UUID) {
        var attack: EntityDamageByEntityEvent? = null
        var next: Series? = null
        var counter = false
    }

    private val series = mutableMapOf<UUID, Series>()
    private val swings = mutableMapOf<UUID, Swing>()

    fun hudGrip(player: Player) = grip(player)?.takeIf { bladeEquipmentAllowed(player) }

    fun hudState(id: UUID, blade: BladeGrip) = arts?.hudState(id, blade, hits(id, blade, tick()))

    private fun hits(id: UUID, blade: BladeGrip, at: Int) =
        series[id]?.takeIf { it.blade == blade && at - it.tick in 0..60 }?.hits ?: 0

    // Sample before Paper resets the attack strength. Never retain a player or entity between swings.
    @EventHandler(priority = EventPriority.MONITOR)
    fun swing(event: PrePlayerAttackEntityEvent) {
        val player = event.player
        val id = player.uniqueId
        swings.remove(id)
        if (event.isCancelled || !event.willAttack()) return
        // Paper reports the struck wing/head before the attack and its parent on the damage event.
        val target = when (val attacked = event.attacked) {
            is EnderDragonPart -> attacked.parent
            is LivingEntity -> attacked
            else -> return
        }
        if (target is Player) return
        val blade = grip(player)
        if (series[id]?.blade != blade) series.remove(id)
        if (blade == null || player.attackCooldown !in .9f..1f) return
        swings[id] = Swing(blade, tick(), target.uniqueId)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun bind(event: EntityDamageByEntityEvent) {
        val player = event.damager as? Player ?: return
        val swing = swings[player.uniqueId] ?: return
        if (swing.attack != null || swing.tick != tick() || swing.target != event.entity.uniqueId ||
            event.cause != DamageCause.ENTITY_ATTACK) return
        val source = event.damageSource
        if (source.damageType != DamageType.PLAYER_ATTACK || source.directEntity != player || source.causingEntity != player) return
        swing.attack = event
    }

    // EliteMobs computes the native damage in the middle of the Bukkit event. Use its own damage
    // and attribution pipeline, without a second attack, a delayed health edit or an extra kill.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun modify(event: EliteMobDamagedByPlayerEvent) {
        val player = event.player ?: return
        val id = player.uniqueId
        val swing = swings[id] ?: return
        val raw = swing.attack ?: return
        if (swing.next != null || raw !== event.entityDamageByEntityEvent || raw.isCancelled || event.isCancelled ||
            swing.tick != tick() || event.isRangedAttack || event.isCustomDamage || event.magicHit != null ||
            !event.damage.isFinite() || event.damage <= 0.0) return
        val target = raw.entity as? LivingEntity ?: return
        if (target is Player || target.isDead || !target.isValid || target.isInvulnerable ||
            event.eliteMobEntity?.livingEntity != target || grip(player) != swing.blade || !allowed(player)) return
        val count = hits(id, swing.blade, swing.tick) + 1
        swing.counter = arts?.canCounter(id, swing.blade, swing.target) == true
        if (count == 3 || swing.counter) {
            val damage = event.damage * (1.0 + (if (count == 3) .12 else .0) + (if (swing.counter) .45 else .0))
            if (!damage.isFinite()) return
            event.damage = damage
        }
        swing.next = Series(swing.blade, swing.tick, count)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finish(event: EntityDamageByEntityEvent) {
        val player = event.damager as? Player ?: return
        val id = player.uniqueId
        val swing = swings[id] ?: return
        if (swing.attack !== event) return
        swings.remove(id)
        val next = swing.next ?: return
        if (event.isCancelled || !event.finalDamage.isFinite() || event.finalDamage <= 0.0) return
        if (next.hits < 3) series[id] = next else {
            series.remove(id)
            if (!swing.counter) impact(player, event.entity as LivingEntity, next.blade.style)
        }
        arts?.confirmed(player, event.entity as LivingEntity, next.blade, next.hits, swing.counter)
    }

    private fun reset(player: Player) {
        swings.remove(player.uniqueId)
        series.remove(player.uniqueId)
        arts?.reset(player.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun held(event: PlayerItemHeldEvent) = reset(event.player)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun swapped(event: PlayerSwapHandItemsEvent) = reset(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun world(event: PlayerChangedWorldEvent) = reset(event.player)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun death(event: PlayerDeathEvent) = reset(event.entity)

    @EventHandler(priority = EventPriority.MONITOR)
    fun quit(event: PlayerQuitEvent) = reset(event.player)
}

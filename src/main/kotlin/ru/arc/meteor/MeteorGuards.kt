package ru.arc.meteor

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.attribute.Attribute
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.AbstractArrow
import org.bukkit.entity.Entity
import org.bukkit.entity.Parched
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockDispenseArmorEvent
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityCombustEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityInteractEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.entity.EntityPortalEvent
import org.bukkit.event.entity.EntityPotionEffectEvent
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.EntityTargetEvent
import org.bukkit.event.entity.EntityTransformEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.Vector
import ru.arc.util.Logging
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.abs

/** One main-thread encounter. Only a successful tick can confirm kills and unlock the meteor. */
internal class MeteorGuards(
    private val base: Location,
    private val clear: (Location) -> Boolean,
) : Listener, AutoCloseable {
    private class Guard(val mob: Parched, val post: Location, val role: Role, var kill: EntityDeathEvent? = null)

    private val guards = mutableMapOf<UUID, Guard>()
    private var type = MeteorType.EMBER
    private var started = false
    private var stopped = false
    val remaining: Int get() = guards.size

    fun spawn(positions: List<Location>, type: MeteorType = MeteorType.EMBER): Boolean {
        if (started || stopped) return false
        started = true
        this.type = type
        val success = checked {
            if (positions.size != Role.entries.size || !positions.all(::inside)) return@checked false
            for ((index, post) in positions.withIndex()) {
                val role = Role.entries[index]
                // CUSTOM excludes natural-hunt rewards. PARCHED is also outside the EcoJobs slayer list.
                val mob = base.world.spawn(post, Parched::class.java, SpawnReason.CUSTOM, false) {
                    guards[it.uniqueId] = Guard(it, post.clone(), role)
                    role.equip(it, type)
                }
                if (stopped || !mob.isValid || !mob.isInWorld || !inside(mob.location)) return@checked false
            }
            guards.size == Role.entries.size
        }
        if (!success) close()
        return success
    }

    fun tick(): Boolean {
        if (!started || stopped) return false
        val valid = checked {
            val before = remaining
            var chiefFell = false
            val entries = guards.values.iterator()
            while (entries.hasNext()) {
                val guard = entries.next()
                val mob = guard.mob
                // Paper can revive a mob after our death handler. Read the final cancellation state here.
                if (guard.kill?.isCancelled == false && mob.isDead && mob.health <= 0.0) {
                    if (guard.role == Role.CHIEF) chiefFell = true
                    entries.remove()
                    continue
                }
                guard.kill = null
                if (!mob.isValid || !mob.isInWorld || mob.isDead || mob.world != base.world) return@checked false
                if (!inside(mob.location)) {
                    mob.target = null
                    if (!inside(guard.post) || !mob.teleport(guard.post) || !inside(mob.location)) return@checked false
                    mob.velocity = Vector()
                } else if (mob.target?.let { !participant(it) } == true) {
                    mob.target = null
                }
            }
            // Apply one change to each survivor even if several guards fell in the same tick.
            if (!stopped && remaining < before) {
                when (type) {
                    MeteorType.EMBER -> Unit
                    MeteorType.FROST -> if (chiefFell) for (guard in guards.values) {
                        guard.mob.equipment.setItem(EquipmentSlot.LEGS, null, true)
                        guard.mob.attribute(Attribute.KNOCKBACK_RESISTANCE, 0.0)
                    }
                    MeteorType.VOID -> for (guard in guards.values) {
                        guard.role.combat(guard.mob, type, Role.entries.size - remaining)
                    }
                }
            }
            !stopped
        }
        if (!valid) stopped = true
        return valid
    }

    private fun inside(at: Location): Boolean {
        val dx = at.x - base.x
        val dz = at.z - base.z
        return at.world == base.world && abs(at.y - base.y) <= 6.0 && dx * dx + dz * dz <= 16.0 * 16.0 &&
            at.isChunkLoaded && checked { clear(at) }
    }

    private inline fun checked(action: () -> Boolean): Boolean {
        if (stopped) return false
        return try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: RuntimeException) {
            stopped = true
            Logging.warn("Meteor guard check failed, aborting the encounter", failure)
            false
        }
    }

    private fun participant(entity: Entity): Boolean =
        entity is Player && entity.isOnline && !entity.isDead && entity.gameMode == GameMode.SURVIVAL && inside(entity.location)

    private fun attacker(source: DamageSource): Player? {
        val player = source.causingEntity as? Player ?: return null
        if (!participant(player)) return null
        val accepted = when (val hit = source.directEntity) {
            is Player -> hit.uniqueId == player.uniqueId && when (source.damageType) {
                DamageType.PLAYER_ATTACK, DamageType.MACE_SMASH, DamageType.SPEAR -> true
                else -> false
            }
            is AbstractArrow -> (hit.shooter as? Player)?.uniqueId == player.uniqueId && hit.origin?.let(::inside) == true
            else -> false
        }
        return player.takeIf { accepted }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDamage(event: EntityDamageEvent) {
        val victim = event.entity
        val source = (event as? EntityDamageByEntityEvent)?.damager
        if (victim.uniqueId in guards) {
            if (source == null || !inside(victim.location) || attacker(event.damageSource) == null) event.isCancelled = true
        } else if (source != null && source.uniqueId in guards) {
            if (!inside(source.location) || !participant(victim)) event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onTarget(event: EntityTargetEvent) {
        val target = event.target ?: return
        if (event.entity.uniqueId in guards && (!inside(event.entity.location) || !participant(target))) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDeath(event: EntityDeathEvent) {
        val guard = guards[event.entity.uniqueId] ?: return
        event.drops.clear()
        event.droppedExp = 0
        val player = attacker(event.damageSource)
        guard.kill = event.takeIf {
            player != null && event.entity.killer?.uniqueId == player.uniqueId && inside(event.entity.location)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onRemove(event: EntityRemoveEvent) {
        if (event.entity.uniqueId in guards && event.cause != EntityRemoveEvent.Cause.DEATH) stopped = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onTransform(event: EntityTransformEvent) {
        if (event.entity.uniqueId in guards) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onCombust(event: EntityCombustEvent) {
        if (event.entity.uniqueId in guards) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onBlockChange(event: EntityChangeBlockEvent) {
        if (event.entity.uniqueId in guards) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onInteract(event: EntityInteractEvent) {
        if (event.entity.uniqueId in guards) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onEquip(event: BlockDispenseArmorEvent) {
        if (event.targetEntity.uniqueId in guards) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onMount(event: EntityMountEvent) {
        if (event.entity.uniqueId in guards || event.mount.uniqueId in guards) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onPortal(event: EntityPortalEvent) {
        if (event.entity.uniqueId in guards) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onEffect(event: EntityPotionEffectEvent) {
        if (event.entity.uniqueId !in guards) return
        when (event.newEffect?.type) {
            PotionEffectType.OOZING, PotionEffectType.INFESTED,
            PotionEffectType.WEAVING, PotionEffectType.WIND_CHARGED -> event.isCancelled = true
        }
    }

    override fun close() {
        stopped = true
        HandlerList.unregisterAll(this)
        for (guard in guards.values) {
            try {
                if (guard.mob.isInWorld) guard.mob.remove()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RuntimeException) {
                Logging.warn("Could not remove meteor guard ${guard.mob.uniqueId}", failure)
            }
        }
        guards.clear()
    }

    private enum class Role(
        val title: String, val hp: Double, val speed: Double, val weapon: Material, val chest: Material,
    ) {
        SCOUT("Ловчий", 24.0, 0.32, Material.COPPER_SWORD, Material.CHAINMAIL_CHESTPLATE),
        SENTRY("Страж", 32.0, 0.26, Material.IRON_SWORD, Material.COPPER_CHESTPLATE),
        AXEMAN("Рубака", 28.0, 0.24, Material.IRON_AXE, Material.IRON_CHESTPLATE),
        CHIEF("Владыка", 64.0, 0.27, Material.MACE, Material.NETHERITE_CHESTPLATE),
        ;

        fun combat(mob: Parched, type: MeteorType, fallen: Int) {
            val name = when (type) {
                MeteorType.EMBER -> "$title метеора"
                MeteorType.FROST -> "Ледяной ${title.lowercase()}"
                MeteorType.VOID -> if (fallen == 0) "$title Бездны" else "$title Бездны · Ярость $fallen"
            }
            mob.customName(Component.text(name, TextColor.color(type.color)))
            mob.isCustomNameVisible = this == CHIEF || fallen == entries.size - 1
            val power = if (type == MeteorType.VOID) 1 + fallen else 0
            mob.attribute(Attribute.MOVEMENT_SPEED, speed + 0.015 * power)
            mob.attribute(Attribute.ATTACK_DAMAGE, (if (this == CHIEF) 6.0 else 3.0) + 0.5 * power)
        }

        fun equip(mob: Parched, type: MeteorType) {
            mob.removeWhenFarAway = false
            mob.isPersistent = false
            mob.canPickupItems = false
            mob.setShouldBurnInDay(false)
            val health = if (type == MeteorType.VOID) hp * 1.25 else hp
            mob.attribute(Attribute.MAX_HEALTH, health)
            mob.health = health
            mob.attribute(Attribute.FOLLOW_RANGE, 16.0)
            if (this == CHIEF) mob.attribute(Attribute.SCALE, 1.2)
            combat(mob, type, 0)

            val gear = mob.equipment
            gear.clear()
            fun wear(slot: EquipmentSlot, material: Material) {
                gear.setItem(slot, ItemStack.of(material), true)
                gear.setDropChance(slot, 0f)
            }
            wear(EquipmentSlot.HAND, weapon)
            wear(EquipmentSlot.CHEST, chest)
            if (type == MeteorType.FROST) {
                wear(EquipmentSlot.LEGS, Material.DIAMOND_LEGGINGS)
                mob.attribute(Attribute.KNOCKBACK_RESISTANCE, 0.65)
            }
            if (this == CHIEF) {
                val crown = when (type) {
                    MeteorType.EMBER -> Material.MAGMA_BLOCK
                    MeteorType.FROST -> Material.BLUE_ICE
                    MeteorType.VOID -> Material.CRYING_OBSIDIAN
                }
                wear(EquipmentSlot.HEAD, crown)
            }
        }
    }
}

private fun Parched.attribute(type: Attribute, value: Double) {
    checkNotNull(getAttribute(type)).baseValue = value
}

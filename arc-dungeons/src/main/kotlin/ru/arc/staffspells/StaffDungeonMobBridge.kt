package ru.arc.staffspells

import com.magmaguy.elitemobs.api.EliteMobRemoveEvent
import com.magmaguy.elitemobs.api.EliteMobSpawnEvent
import com.magmaguy.elitemobs.combatsystem.CombatDamageContext
import com.magmaguy.elitemobs.dungeons.EMPackage
import com.magmaguy.elitemobs.dungeons.WorldDungeonPackage
import com.magmaguy.elitemobs.easyminecraftgoals.events.WanderBackToPointEndEvent
import com.magmaguy.elitemobs.easyminecraftgoals.events.WanderBackToPointStartEvent
import com.magmaguy.elitemobs.easyminecraftgoals.internal.AbstractWanderBackToPoint
import com.magmaguy.elitemobs.entitytracker.EntityTracker
import com.magmaguy.elitemobs.instanced.dungeons.DungeonInstance
import com.magmaguy.elitemobs.mobconstructor.EliteEntity
import com.magmaguy.elitemobs.mobconstructor.BossType
import com.magmaguy.elitemobs.mobconstructor.custombosses.CustomBossEntity
import com.magmaguy.elitemobs.mobconstructor.custombosses.InstancedBossEntity
import com.magmaguy.elitemobs.mobconstructor.custombosses.RegionalBossEntity
import com.magmaguy.elitemobs.powers.scripts.EliteScript
import org.bukkit.Bukkit
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.world.EntitiesUnloadEvent
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.dungeons.ArcDungeonsPlugin
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.WeakHashMap

/** Loaded only after the optional EliteMobs API has been resolved. */
internal class StaffDungeonMobBridge(private val accept: (StaffDungeonMob) -> Unit) : Listener, AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val pending = mutableSetOf<UUID>()
    private val considered = WeakHashMap<EliteEntity, UUID>()
    private val returning = mutableMapOf<UUID, MutableSet<AbstractWanderBackToPoint>>()
    private var closed = false

    fun start(plugin: Plugin = ArcDungeonsPlugin.instance) {
        Bukkit.getPluginManager().registerEvents(this, plugin)
        // Older native returns expire within 100 ticks. Observe new returns throughout that warmup,
        // including those that start immediately before adoption; never scan Bukkit worlds.
        tasks.runLater(100) {
            if (!closed) staffDungeonBoundary(Unit) { adoptExisting() }
        }
    }

    private fun adoptExisting() {
        // The native registry is mutable: retain IDs, never its iterator, between ticks.
        val ids = EntityTracker.getEliteMobEntities().keys.toList()
        var next = 0
        var candidates = 0
        fun batch() {
            if (closed) return
            staffDungeonBoundary(Unit) {
                val current = EntityTracker.getEliteMobEntities()
                val end = minOf(next + 32, ids.size)
                while (!closed && next < end && candidates < 512) {
                    val elite = current[ids[next++]] ?: continue
                    val actor = resolveStaffDungeonMob(elite, ::isReturning) ?: continue
                    candidates++
                    acceptOnce(elite, actor)
                }
                if (!closed && next < ids.size && candidates < 512) tasks.runLater(1) { batch() }
            }
        }
        batch()
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onSpawn(event: EliteMobSpawnEvent) = queue(event.eliteMobEntity) { !event.isCancelled }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onLeashStart(event: WanderBackToPointStartEvent) {
        if (closed) return
        val id = event.livingEntity?.uniqueId ?: return
        returning.getOrPut(id) { Collections.newSetFromMap(IdentityHashMap<AbstractWanderBackToPoint, Boolean>()) }
            .add(event.abstractWanderBackToPoint)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onLeashEnd(event: WanderBackToPointEndEvent) {
        val id = event.livingEntity?.uniqueId ?: return
        val leases = returning[id] ?: return
        leases.remove(event.abstractWanderBackToPoint)
        if (leases.isEmpty()) returning.remove(id)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onDeath(event: EntityDeathEvent) { returning.remove(event.entity.uniqueId) }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onRemove(event: EliteMobRemoveEvent) { event.entity?.uniqueId?.let(returning::remove) }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onUnload(event: EntitiesUnloadEvent) { event.entities.forEach { returning.remove(it.uniqueId) } }

    private fun isReturning(bodyId: UUID) = returning.containsKey(bodyId)

    private fun queue(elite: EliteEntity, outcome: () -> Boolean = { true }) {
        if (closed || pending.size >= 512) return
        val body = elite.livingEntity as? Mob ?: return
        val id = body.uniqueId
        if (!pending.add(id)) return
        tasks.runLater(2) {
            pending.remove(id)
            if (closed || !outcome()) return@runLater
            staffDungeonBoundary(Unit) {
                if (elite.livingEntity !== body || EntityTracker.getEliteMobEntity(body) !== elite) return@staffDungeonBoundary
                resolveStaffDungeonMob(elite, ::isReturning)?.let { acceptOnce(elite, it) }
            }
        }
    }

    private fun acceptOnce(elite: EliteEntity, actor: StaffDungeonMob) {
        // Native regional actors survive respawns; deduplicate only the current body generation.
        val bodyId = actor.body.uniqueId
        if (considered.put(elite, bodyId) != bodyId) accept(actor)
    }

    override fun close() {
        if (closed) return
        closed = true
        HandlerList.unregisterAll(this)
        tasks.close()
        pending.clear()
        considered.clear()
        returning.clear()
    }
}

internal fun resolveStaffDungeonMob(elite: EliteEntity, returning: (UUID) -> Boolean = { false }): StaffDungeonMob? {
    val boss = elite as? CustomBossEntity ?: return null
    val body = boss.livingEntity as? Mob ?: return null
    val bodyId = body.uniqueId
    if (!staffDungeonTrashAllowed(boss)) return null
    val currentScope: () -> Boolean
    val permits: (Player) -> Boolean
    if (boss is InstancedBossEntity) {
        val instance = boss.dungeonInstance ?: return null
        currentScope = {
            !instance.isCancelled && instance.world == body.world &&
                instance in DungeonInstance.getDungeonInstances() && instance.state.name in setOf("WAITING", "ONGOING")
        }
        permits = { player -> instance.state.name == "ONGOING" && player in instance.players && player !in boss.lockoutPlayers }
    } else {
        if (boss !is RegionalBossEntity) return null
        // EliteMobs indexes open packages by world; regional bosses may have no package back-reference.
        val content = EMPackage.getContent(body.world.name) as? WorldDungeonPackage ?: return null
        currentScope = {
            content.isInstalled && content.contentPackagesConfigFields.isEnabled &&
                content.contentPackagesConfigFields.contentType.name == "OPEN_DUNGEON" &&
                EMPackage.getEmPackages().values.any { it === content } &&
                content.customBossEntityList.any { it === boss } &&
                content.world == body.world
        }
        permits = { true }
    }
    val actor = object : StaffDungeonMob {
        override val body = body
        private var mageBehavior: StaffDungeonMageBehavior? = null
        override fun isCurrent() = Bukkit.getPluginManager().isPluginEnabled("EliteMobs") &&
            boss.livingEntity === body && EntityTracker.getEliteMobEntity(body) === boss &&
            !boss.isDying && staffDungeonTrashAllowed(boss) && currentScope()

        override fun currentTarget(): Player? = if (!returning(bodyId) && mageBehavior?.isReturning != true &&
            boss.isAIActive && !boss.isTriggeredAntiExploit &&
            !boss.isInAntiExploitCooldown && !boss.isInCombatGracePeriod) body.target as? Player else null

        override fun permitsTarget(player: Player) = isCurrent() && permits(player)

        override fun claimMageBehavior(preferredDistance: Double, distanceTolerance: Double): StaffMobMageBehavior? {
            mageBehavior?.close()
            return StaffDungeonMageBehavior.claim(this, preferredDistance, distanceTolerance).also { mageBehavior = it }
        }

        override fun damage(player: Player, multiplier: Double): Boolean {
            if (!permitsTarget(player) || currentTarget()?.uniqueId != player.uniqueId) return false
            val before = player.health + player.absorptionAmount
            CombatDamageContext.runEliteToPlayerMultiplier(multiplier) {
                player.damage(1.0, DamageSource.builder(DamageType.MAGIC)
                    .withDirectEntity(body).withCausingEntity(body).build())
            }
            return before - player.health - player.absorptionAmount > 1.0e-6
        }
    }
    return actor.takeIf { it.isCurrent() }
}

/** Native roles distinguish authored trash from bosses; scripts keep exclusive control of their actor. */
internal fun staffDungeonTrashAllowed(boss: CustomBossEntity): Boolean {
    val fields = boss.customBossesConfigFields
    return fields.bossType == BossType.NORMAL && !boss.isReinforcementOrMount && !fields.isReinforcement &&
        fields.eliteScript.isNullOrEmpty() && fields.rawEliteScripts?.getKeys(false).isNullOrEmpty() &&
        boss.elitePowers.none { it is EliteScript }
}

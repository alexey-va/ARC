package ru.arc.staffspells

import com.magmaguy.elitemobs.combatsystem.CombatDamageContext
import com.magmaguy.elitemobs.entitytracker.EntityTracker
import com.magmaguy.elitemobs.mobconstructor.custombosses.CustomBossEntity
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Sound
import org.bukkit.entity.Boss
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Warden
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import org.joml.Vector3f
import ru.arc.core.LifecycleTaskScope
import ru.arc.eliteloot.BladeStyle
import java.util.Deque
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

/** Recovery belongs to the player. A primed art and a riposte belong to one physical blade. */
internal class BladeRhythm {
    private data class Window(val grip: BladeGrip, val start: Int, val attacker: UUID? = null)
    private var ready: BladeGrip? = null
    private var guard: Window? = null
    private var reply: Window? = null
    private var q: Int? = null
    private var f: Int? = null

    fun awaken(grip: BladeGrip) { ready = grip }
    fun mode(grip: BladeGrip) = if (ready == grip) BladeMove.AWAKENED else BladeMove.NORMAL
    fun remaining(now: Int, parry: Boolean) = ((if (parry) f else q)?.minus(now) ?: 0).coerceAtLeast(0)
    fun startArt(grip: BladeGrip, now: Int) {
        ready = null
        q = now + grip.style.cooldownSeconds * 20
    }
    fun startGuard(grip: BladeGrip, now: Int) {
        f = now + 160
        guard = Window(grip, now)
    }
    fun guarding(grip: BladeGrip, now: Int) = guard?.let { it.grip == grip && now - it.start in 0..6 } == true
    fun block(grip: BladeGrip, attacker: UUID, now: Int): Boolean {
        if (!guarding(grip, now)) return false
        guard = null
        reply = Window(grip, now, attacker)
        return true
    }
    fun counterTicks(grip: BladeGrip, now: Int): Int {
        val window = reply?.takeIf { it.grip == grip } ?: return 0
        val age = now - window.start
        return if (age in 0..39) 40 - age else 0
    }
    fun canCounter(grip: BladeGrip, attacker: UUID, now: Int) =
        reply?.attacker == attacker && counterTicks(grip, now) > 0
    fun consumeCounter() { reply = null }
    fun reset() {
        guard = null
        reply = null
        ready = null
    }
}

/** At most one active Q per player. All delayed contacts recheck the owner, item, world and native target. */
internal class BladeArts(
    val tasks: LifecycleTaskScope = LifecycleTaskScope(),
    private val now: () -> Int = Bukkit::getCurrentTick,
) : Listener, AutoCloseable {
    private val rhythms = mutableMapOf<UUID, BladeRhythm>()
    private class Cast(val plan: BladeArtPlan, var scene: UUID? = null)
    private val running = mutableMapOf<UUID, Cast>()
    private val melee = IdentityHashMap<EntityDamageByEntityEvent, BladeGrip>()

    fun hudState(id: UUID, grip: BladeGrip, hits: Int): BladeHudState {
        val rhythm = rhythms[id] ?: return BladeHudState(grip, hits = hits)
        val tick = now()
        return BladeHudState(grip, rhythm.remaining(tick, false), rhythm.remaining(tick, true),
            rhythm.mode(grip) == BladeMove.AWAKENED, rhythm.guarding(grip, tick), rhythm.counterTicks(grip, tick), hits)
    }

    private fun current(player: Player, grip: BladeGrip) = player.gameMode != GameMode.SPECTATOR &&
        bladeGrip(player) == grip && eligibleBlade(player)

    private fun message(player: Player, grip: BladeGrip, text: String, control: WeaponControl? = null) {
        val accent = TextColor.color(grip.style.color)
        val icon = control?.icon ?: Component.text(grip.style.glyph, accent)
        player.sendActionBar(icon.append(Component.text("  $text", accent)))
    }

    private fun available(player: Player, grip: BladeGrip, parry: Boolean): BladeRhythm? {
        if (!current(player, grip)) return null
        val rhythm = rhythms.getOrPut(player.uniqueId, ::BladeRhythm)
        val left = rhythm.remaining(now(), parry)
        if (left == 0) return rhythm
        message(player, grip, "Ещё ${(left + 19) / 20} с", if (parry) WeaponControl.F else WeaponControl.Q)
        return null
    }

    fun cast(player: Player, grip: BladeGrip) {
        val rhythm = available(player, grip, false) ?: return
        val id = player.uniqueId
        val move = rhythm.mode(grip)
        val plan = planBladeArt(player, grip, move)
        if (plan == null) {
            message(player, grip, "Нужна элита рядом и свободный путь")
            return
        }
        val moved = when (grip.style) {
            BladeStyle.RIFT -> BladeTravel.dash(player, plan.end)
            BladeStyle.PHOENIX -> BladeTravel.leap(player, plan.end)
            else -> true
        }
        if (!moved || !current(player, grip) || player.world !== plan.frame.origin.world) {
            message(player, grip, "Нет места для приёма")
            return
        }
        rhythm.startArt(grip, now())
        val cast = Cast(plan)
        running[id] = cast
        val title = if (move == BladeMove.AWAKENED) "Пробуждение · " else ""
        message(player, grip, "$title${grip.style.art}  ·  ${grip.style.cooldownSeconds} с", WeaponControl.Q)
        // A wolf can reach the same target only four ticks after the third LMB. Let the original
        // hurt window end before starting the rig and its contacts, never clear native invulnerability.
        val lead = if (plan.style == BladeStyle.WOLF) {
            val first = plan.contacts.first()
            val mob = player.world.getEntity(first.id) as? LivingEntity
            if (mob == null) 0 else bladeWindup(mob.noDamageTicks, mob.maximumNoDamageTicks, first.tick)
        } else 0
        fun launch(owner: Player) {
            cast.scene = show(id, plan)
            owner.playSound(owner.location, Sound.ENTITY_PLAYER_ATTACK_SWEEP, .58f, if (move == BladeMove.AWAKENED) .72f else 1.15f)
        }
        if (lead == 0) launch(player) else tasks.runLater(lead.toLong()) {
            if (running[id] !== cast) return@runLater
            val owner = Bukkit.getPlayer(id)
            if (owner == null || owner.world !== plan.frame.origin.world ||
                owner.location.distanceSquared(plan.frame.origin) > 2.25 || !current(owner, grip)) stop(id)
            else launch(owner)
        }
        val times = plan.contacts.mapTo(sortedSetOf()) { it.tick }
        if (grip.style == BladeStyle.DRAGON) times.addAll(8..(if (move == BladeMove.AWAKENED) 16 else 10) step 2)
        for (tick in times) tasks.runLater((lead + tick).toLong()) { advance(id, cast, tick) }
        tasks.runLater((lead + move.duration).toLong()) { running.remove(id, cast) }
        tasks.runLater(grip.style.cooldownSeconds * 20L) {
            val owner = Bukkit.getPlayer(id) ?: return@runLater
            val held = bladeGrip(owner) ?: return@runLater
            if (rhythms[id] === rhythm && rhythm.remaining(now(), false) == 0 && !StaffSpellsModule.mobTargetProtected(owner) &&
                StaffSpellsModule.activeController()?.isBladeHudVisible(id) != true) {
                val status = if (rhythm.mode(held) == BladeMove.AWAKENED) "Пробуждение" else held.style.art
                message(owner, held, "$status  ·  готово", WeaponControl.Q)
            }
        }
    }

    private fun show(id: UUID, plan: BladeArtPlan): UUID? {
        val controller = StaffSpellsModule.activeController() ?: return null
        val origin = plan.frame.origin
        return controller.bladeArt(id, origin, plan.frame.facing, plan.move.duration) { age ->
            val trail = bladeArtTrail(plan, age)
            if (trail.isNotEmpty()) Bukkit.getPlayer(id)?.eyeLocation?.let { eye ->
                // Use the display rig's line of sight, including its loaded-chunk and magic-barrier checks.
                controller.bladeParticles(id, origin, trail.filter { visible(eye, origin.clone().add(it.offset)) })
            }
            bladeArtParts(plan.style, bladeArtPacketAge(age, plan.move), plan.move, plan.points, plan.finish)
        }
    }

    private fun advance(id: UUID, cast: Cast, tick: Int) {
        if (running[id] !== cast) return
        val plan = cast.plan
        val player = Bukkit.getPlayer(id)
        if (player == null || player.world !== plan.frame.origin.world || !current(player, plan.grip)) {
            reset(id)
            return
        }
        val wolf = plan.style == BladeStyle.WOLF
        if (!wolf && player.location.distanceSquared(plan.end) > 3.5 * 3.5) {
            stop(id)
            return
        }
        var sounded = false
        for ((i, contact) in plan.contacts.withIndex()) {
            if (running[id] !== cast || player.world !== plan.frame.origin.world) return
            val pull = plan.style == BladeStyle.DRAGON && tick <= 16
            if (contact.tick != tick && !pull) continue
            val mob = player.world.getEntity(contact.id) as? LivingEntity
            if (mob == null || !BladeArtDamage.target(player, mob)) {
                if (wolf) { stop(id); return }
                continue
            }
            val at = mob.location
            val point = plan.frame.local(at)
            if (wolf) {
                val landing = checkNotNull(contact.landing)
                if (landing.distanceSquared(at) > 2.4 * 2.4 || player.location.distanceSquared(at) > 5.0 * 5.0 ||
                    player.location.distanceSquared(landing) > .04 && !BladeTravel.dash(player, landing)) {
                    stop(id)
                    return
                }
            } else if (!bladeInArea(plan.style, point, plan.finish.z) || player.location.distanceSquared(at) > 6.25 * 6.25) continue
            if (pull && controllable(mob)) gather(plan.frame, mob, i)
            if (contact.tick != tick) continue
            if (!current(player, plan.grip) || !BladeArtDamage.hit(player, mob, plan.power(i))) continue
            StaffSpellsModule.activeController()?.bladeParticles(id, at, bladeContactSparks(plan.style, plan.move))
            if (plan.style == BladeStyle.LOTUS && mob.isValid && !mob.isDead && controllable(mob)) {
                val duration = if (plan.move == BladeMove.AWAKENED) 44 else 28
                mob.addPotionEffect(PotionEffect(PotionEffectType.SLOWNESS, duration, 1, true, false))
            }
            if (!sounded) {
                impact(player, at, plan.style, plan.move)
                sounded = true
            }
        }
    }

    private fun controllable(mob: LivingEntity): Boolean {
        if (mob !is Mob || mob is Boss || mob is Warden || !mob.hasAI() ||
            mob.isInsideVehicle || mob.passengers.isNotEmpty()) return false
        val elite = EntityTracker.getEliteMobEntity(mob) ?: return false
        return elite !is CustomBossEntity || staffDungeonTrashAllowed(elite)
    }

    private fun gather(frame: BladeFrame, mob: LivingEntity, index: Int) {
        val spot = when (index) {
            0 -> frame.at(.0, 2.45)
            1 -> frame.at(-.58, 1.95)
            2 -> frame.at(.58, 1.95)
            else -> frame.at(.0, 1.5)
        }
        val at = mob.location
        val offset = spot.toVector().subtract(at.toVector()).setY(.0)
        val length = offset.length()
        if (length <= .12 || !visible(at.add(.0, .45, .0), spot.add(.0, .45, .0))) return
        // Let normal entity collision resolve the pull. Never teleport a mob or lift it off the ground.
        mob.velocity = offset.multiply(minOf(.45, .82 / length)).setY(mob.velocity.y)
    }

    fun parry(player: Player, grip: BladeGrip) {
        val rhythm = available(player, grip, true) ?: return
        if (player.isBlocking) return
        rhythm.startGuard(grip, now())
        message(player, grip, "Парирование", WeaponControl.F)
        player.playSound(player.location, Sound.ITEM_ARMOR_EQUIP_IRON, .47f, 1.5f)
    }

    // EM's special projectiles can be reported by Bukkit as a direct MOB_ATTACK. The native
    // filter consumes that distinction at NORMAL. Never consume or modify its pending override.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun observeIncoming(event: EntityDamageByEntityEvent) {
        val player = event.entity as? Player ?: return
        val rhythm = rhythms[player.uniqueId] ?: return
        if (event.isCancelled || event.cause != DamageCause.ENTITY_ATTACK) return
        val grip = bladeGrip(player) ?: return
        if (rhythm.guarding(grip, now()) && bladeNativeMelee()) melee[event] = grip
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun incoming(event: EntityDamageByEntityEvent) {
        val grip = melee.remove(event) ?: return
        val player = event.entity as? Player ?: return
        val id = player.uniqueId
        val rhythm = rhythms[id] ?: return
        if (event.isCancelled || event.cause != DamageCause.ENTITY_ATTACK || player.isBlocking ||
            !event.finalDamage.isFinite() || event.finalDamage <= 0.0) return
        val enemy = event.damager as? LivingEntity ?: return
        if (enemy is Player || enemy.world !== player.world || event.damageSource.directEntity != enemy ||
            event.damageSource.causingEntity != enemy) return
        val tick = now()
        if (!rhythm.guarding(grip, tick) || !current(player, grip)) return
        val frame = BladeFrame(player.location)
        val point = frame.local(enemy.location)
        if (!bladeGuardFaces(point) || !BladeArtDamage.target(player, enemy) || !rhythm.block(grip, enemy.uniqueId, tick)) return
        event.isCancelled = true
        StaffSpellsModule.activeController()?.bladeArt(id, frame.origin, frame.facing, 8, ::bladeGuardParts)
        player.playSound(player.location, Sound.BLOCK_ANVIL_LAND, .35f, 1.85f)
        message(player, grip, "Ударьте в ответ за 2 с  ·  +45%", WeaponControl.LMB)
    }

    fun canCounter(id: UUID, grip: BladeGrip, target: UUID) = rhythms[id]?.canCounter(grip, target, now()) == true

    fun confirmed(player: Player, target: LivingEntity, grip: BladeGrip, hits: Int, counter: Boolean) {
        val id = player.uniqueId
        val rhythm = rhythms.getOrPut(id, ::BladeRhythm)
        if (hits == 3) rhythm.awaken(grip)
        if (counter) {
            rhythm.consumeCounter()
            val frame = BladeFrame(player.location)
            val at = target.location
            if (frame.origin.world === at.world) {
                val contact = BladeContact(target.uniqueId, frame.local(at), 0)
                show(id, BladeArtPlan(frame, grip, BladeMove.COUNTER, listOf(contact), frame.origin))
                StaffSpellsModule.activeController()?.bladeParticles(id, at, bladeContactSparks(grip.style, BladeMove.COUNTER))
                impact(player, at, grip.style, BladeMove.COUNTER)
            }
        }
        if (counter) {
            message(player, grip, "Контрудар +45%", WeaponControl.LMB)
        } else if (StaffSpellsModule.activeController()?.isBladeHudVisible(id) != true) {
            val awake = rhythm.mode(grip) == BladeMove.AWAKENED
            val left = rhythm.remaining(now(), false)
            val charge = if (awake) "Приём усилен" else "$hits/3"
            val wait = if (left > 0) "  ·  ${(left + 19) / 20} с" else ""
            message(player, grip, "$charge$wait", WeaponControl.Q)
        }
        if (hits == 3) player.playSound(player.location, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .47f, 1.64f)
    }

    private fun impact(player: Player, at: Location, style: BladeStyle, move: BladeMove) {
        val sound = when (style) {
            BladeStyle.RIFT -> Sound.BLOCK_GLASS_BREAK
            BladeStyle.PHOENIX -> Sound.ENTITY_BLAZE_SHOOT
            BladeStyle.LOTUS -> Sound.BLOCK_AMETHYST_CLUSTER_BREAK
            BladeStyle.WOLF -> Sound.ENTITY_WOLF_GROWL
            BladeStyle.DRAGON -> Sound.ENTITY_ENDER_DRAGON_FLAP
        }
        player.playSound(at, sound, .72f, if (move == BladeMove.AWAKENED) .85f else 1.2f)
    }

    private fun stop(id: UUID) {
        val cast = running.remove(id) ?: return
        StaffSpellsModule.activeController()?.removeBladeArt(cast.scene)
    }

    fun reset(id: UUID) {
        stop(id)
        val rhythm = rhythms[id] ?: return
        rhythm.reset()
        val tick = now()
        val delay = maxOf(rhythm.remaining(tick, true), rhythm.remaining(tick, false))
        if (delay == 0) rhythms.remove(id)
        else tasks.runLater(delay.toLong()) {
            val at = now()
            if (Bukkit.getPlayer(id) == null && rhythm.remaining(at, true) == 0 && rhythm.remaining(at, false) == 0) {
                rhythms.remove(id, rhythm)
            }
        }
    }

    override fun close() {
        tasks.close()
        melee.clear()
        running.keys.toList().forEach(::stop)
        rhythms.clear()
    }
}

internal fun bladeGuardFaces(p: Vector3f): Boolean = p.isFinite && abs(p.y) <= 2.25f && p.lengthSquared() <= 4.5f * 4.5f &&
    p.z > .0f && p.z >= .35f * hypot(p.x, p.z)

// Bukkit's scheduler runs before the next entity tick. Leave one tick for that ordering.
internal fun bladeWindup(remaining: Int, maximum: Int, hit: Int): Int =
    (remaining - maximum / 2 - hit + 1).coerceIn(0, 7)

// EM 10.9 has consumeEliteToPlayer but no public peek. Decline parries on an unknown contract.
private val bladeIncomingContext: ThreadLocal<*>? by lazy {
    runCatching {
        CombatDamageContext::class.java.getDeclaredField("ELITE_TO_PLAYER").let { field ->
            if (field.trySetAccessible()) field.get(null) as? ThreadLocal<*> else null
        }
    }.getOrNull()
}

internal fun bladeNativeMelee(): Boolean {
    val context = bladeIncomingContext ?: return false
    val pending = context.get() ?: return true
    return pending is Deque<*> && pending.isEmpty()
}

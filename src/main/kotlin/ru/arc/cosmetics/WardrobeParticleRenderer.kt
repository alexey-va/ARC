package ru.arc.cosmetics

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.attribute.Attribute
import org.bukkit.entity.AbstractArrow
import org.bukkit.entity.Arrow
import org.bukkit.entity.Entity
import org.bukkit.entity.FishHook
import org.bukkit.entity.Player
import org.bukkit.entity.SpectralArrow
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.entity.ProjectileLaunchEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.origin.api.ArcOriginPillory
import ru.arc.paper.api.ArcAfkProvider
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.pillory.visible as publiclyVisible
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.logging.Level

/** Reuse ARC's public-player check, including the CMI cache and Bukkit vanish metadata. */
internal fun wardrobeSourceVisible(owner: Player, death: Boolean = false) =
    (death || !owner.isDead) && !owner.isInvisible && owner.gameMode != GameMode.SPECTATOR &&
        publiclyVisible(owner, null) &&
        owner.server.servicesManager.load(ArcOriginPillory::class.java)?.active(owner.uniqueId) != true

/** World-only ignore cancels tracking while keeping the TAB profile and canSee intact. */
internal fun wardrobeObserverEligible(owner: Player, viewer: Player, death: Boolean = false) =
    viewer.isOnline && (!viewer.isDead || death && viewer === owner) && viewer.world === owner.world &&
        (viewer === owner || viewer.canSee(owner) && owner.isTrackedBy(viewer))

/**
 * Main-thread cosmetic projection. The gateway supplies the current world/permission-filtered
 * selection and each recipient's own switch. Turning off one's view never undresses other players.
 */
internal class WardrobeParticleRenderer(
    plugin: Plugin,
    private val equipped: (Player) -> List<String>,
    private val visible: (Player) -> Boolean,
    private val scenes: () -> List<WardrobeSceneEffect> = { emptyList() },
) : Listener, AutoCloseable {
    private val server = plugin.server
    private val logger = plugin.logger
    private val tasks = LifecycleTaskScope()
    private val particles = lazy(LazyThreadSafetyMode.NONE) { PaperViewerParticles(plugin, "wardrobe") }
    private val roster = ArrayDeque<UUID>()
    private val active = mutableMapOf<UUID, List<Wearer>>()
    private val viewers = mutableMapOf<UUID, Boolean>()
    private val sceneOffsets = IntArray(64)
    private var frame = 0
    private var lastWarning: Int? = null
    private var lastTick: Int? = null
    private var remaining = 0
    private var checks = 0

    private class Wearer(val effect: String) {
        val audience = PaperVisualAudience(10.0, 20.0, 20.0, reducedPeriodTicks = 2)
        var viewerOffset = 0
        var slotOffset = 0
        var feet: Location? = null
        var flight: Flight? = null
        val arrows = ArrayDeque<Flight>()
        var arrival: Location? = null
    }

    private class Flight(val id: UUID, var previous: Location, val start: Int)

    init {
        server.onlinePlayers.mapTo(roster) { it.uniqueId }
        try {
            server.pluginManager.registerEvents(this, plugin)
            tasks.runTimer(1L, 3L, ::tick)
        } catch (failure: RuntimeException) {
            close()
            throw failure
        }
    }

    @EventHandler
    fun join(event: PlayerJoinEvent) {
        roster.addLast(event.player.uniqueId)
    }

    @EventHandler
    fun quit(event: PlayerQuitEvent) {
        val id = event.player.uniqueId
        roster.remove(id)
        active.remove(id)
        viewers.remove(id)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun death(event: PlayerDeathEvent) = isolated {
        val owner = event.entity
        val previous = active.remove(owner.uniqueId)
        if (equipped(owner).singleOrNull() != "legacy_rain" || !wardrobeSourceVisible(owner, death = true) ||
            owner.lastDamageCause?.cause == EntityDamageEvent.DamageCause.DROWNING) return@isolated
        beginPass()
        show(owner, previous?.singleOrNull { it.effect == "legacy_rain" } ?: Wearer("legacy_rain"), owner.location, WardrobeParticleGeometry.deathCloud(), death = true)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun launch(event: ProjectileLaunchEvent) = isolated {
        val arrow = event.entity
        if (arrow !is Arrow && arrow !is SpectralArrow) return@isolated
        val owner = arrow.shooter as? Player ?: return@isolated
        val state = current(owner).firstOrNull {
            it.effect == "legacy_dolphin" || it.effect == "legacy_dragon_breath"
        } ?: return@isolated
        // A live multishot volley fits. Never retain the Bukkit projectile or chase unloaded chunks.
        if (state.arrows.size >= 3) state.arrows.removeFirst()
        state.arrows.addLast(Flight(arrow.uniqueId, arrow.location, server.currentTick))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun fish(event: PlayerFishEvent) = isolated {
        if (event.state != PlayerFishEvent.State.FISHING) return@isolated
        val owner = event.player
        val state = current(owner).firstOrNull { it.effect == "arc_angler" } ?: return@isolated
        state.flight = Flight(event.hook.uniqueId, event.hook.location, server.currentTick)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleport(event: PlayerTeleportEvent) = isolated {
        val owner = event.player
        active.remove(owner.uniqueId) // Never draw a trail between unrelated positions.
        val from = event.from
        val to = event.to
        if (from.world === to.world && from.distanceSquared(to) < .25) return@isolated
        val state = current(owner).firstOrNull { it.effect == "arc_wayfarer" } ?: return@isolated
        // At MONITOR only the original tracking audience is valid. Resolve the destination
        // from the actual player next pass, after Paper has changed worlds and tracking.
        state.arrival = to.clone()
        beginPass()
        show(owner, state, from, WardrobeParticleGeometry.portal(from.yaw, false))
    }

    private fun current(owner: Player): List<Wearer> {
        val effects = equipped(owner)
        if (effects.isEmpty() || !wardrobeSourceVisible(owner)) {
            active.remove(owner.uniqueId)
            return emptyList()
        }
        // Keep the cast and movement history of surviving effects when another slot changes.
        val before = active[owner.uniqueId].orEmpty()
        if (before.size == effects.size && effects.indices.all { before[it].effect == effects[it] }) return before
        val next = effects.map { id -> before.firstOrNull { it.effect == id } ?: Wearer(id) }
        active[owner.uniqueId] = next
        return next
    }

    private fun beginPass() {
        viewers.clear()
        val tick = server.currentTick
        if (tick != lastTick) {
            lastTick = tick
            // Bound native sampling across all owners, including simultaneous teleport bursts.
            // Core separately admits the actual bytes per connection. Never queue obsolete frames.
            remaining = 512
            checks = 160
        }
    }

    private fun tick() {
        beginPass()
        frame = (frame + 1) and 0x3fffffff
        if (roster.isNotEmpty()) isolated { drawScenes() }
        repeat(minOf(64, roster.size)) {
            // Leave the next wearer at the head of the queue if a complete frame may not fit.
            if (remaining < WardrobeParticleGeometry.MAX_FRAME_PACKETS || checks <= 0) return
            val id = roster.removeFirst()
            roster.addLast(id)
            isolated {
                val owner = server.getPlayer(id) ?: return@isolated
                val selection = current(owner)
                // Rotate rank slots within the same global packet budget, including in crowded areas.
                val cursor = selection.firstOrNull() ?: return@isolated
                val start = cursor.slotOffset % selection.size
                cursor.slotOffset = (start + 1) % selection.size
                for (i in selection.indices) {
                    if (remaining < WardrobeParticleGeometry.MAX_FRAME_PACKETS || checks <= 0) break
                    val state = selection[(start + i) % selection.size]
                    isolated { draw(owner, state, frame + (id.hashCode() and 63)) }
                }
            }
        }
    }

    private fun drawScenes() {
        val fixed = scenes()
        val count = minOf(fixed.size, 64)
        // Share the existing pass and rotate the first scene. Reserve most of it for wearers.
        val keepChecks = checks * 3 / 4
        val keepPackets = remaining * 3 / 4
        repeat(count) { index ->
            if (checks <= keepChecks || remaining <= keepPackets) return
            val slot = (frame + index) % count
            val scene = fixed[slot]
            isolated {
                val world = server.getWorld(scene.world) ?: return@isolated
                val at = Location(world, scene.x, scene.y, scene.z)
                val cx = at.blockX shr 4
                val cz = at.blockZ shr 4
                if (!world.isChunkLoaded(cx, cz)) return@isolated
                val audience = world.getPlayersSeeingChunk(cx, cz)
                if (audience.isEmpty()) return@isolated
                val points = WardrobeParticleGeometry.scene(scene.effect, scene.style, scene.note, frame)
                if (points.isEmpty()) return@isolated
                val position = at.clone()
                sceneOffsets[slot] = visitAudience(audience, sceneOffsets[slot], {
                    checks > keepChecks && remaining - points.size >= keepPackets
                }) { viewer ->
                    checks--
                    isolated {
                        if (viewer.isOnline && !viewer.isDead && viewer.world === world &&
                            viewer.location.distanceSquared(at) <= 32.0 * 32.0 && watching(viewer)) {
                            emit(viewer, at, position, points)
                        }
                    }
                }
            }
        }
    }

    private fun draw(owner: Player, state: Wearer, phase: Int) {
        val effect = state.effect
        if (effect == "legacy_dolphin" || effect == "legacy_dragon_breath") {
            val type = if (effect == "legacy_dolphin") Particle.DOLPHIN else Particle.DRAGON_BREATH
            state.arrows.removeAll { flight ->
                val arrow = server.getEntity(flight.id) as? AbstractArrow
                if (arrow == null || !arrow.isValid || arrow.isInBlock || arrow.isOnGround || arrow.shooter !== owner ||
                    arrow.world !== owner.world || arrow.world !== flight.previous.world ||
                    server.currentTick - flight.start !in 0..60) return@removeAll true
                val at = arrow.location
                if (at.distanceSquared(owner.location) > 32.0 * 32.0) return@removeAll true
                val p = flight.previous
                flight.previous = at
                show(owner, state, at, WardrobeParticleGeometry.trail(type, at.x - p.x, at.y - p.y, at.z - p.z),
                    projectile = arrow)
                false
            }
            return
        }
        if (effect == "arc_angler") {
            val cast = state.flight ?: return
            val hook = owner.fishHook
            if (hook == null || !hook.isValid || hook.uniqueId != cast.id || hook.world !== owner.world ||
                hook.world !== cast.previous.world || hook.isOnGround || hook.state == FishHook.HookState.HOOKED_ENTITY ||
                server.currentTick - cast.start !in 0..40) {
                state.flight = null
                return
            }
            val at = hook.location
            val p = cast.previous
            val landed = hook.isInWater || hook.state == FishHook.HookState.BOBBING
            if (landed) state.flight = null else cast.previous = at
            show(owner, state, at, WardrobeParticleGeometry.cast(at.x - p.x, at.y - p.y, at.z - p.z, landed),
                projectile = hook)
            return
        }
        if (effect == "arc_wayfarer") {
            val to = state.arrival ?: return
            state.arrival = null
            val at = owner.location
            if (at.world === to.world && at.distanceSquared(to) <= 6.25) {
                show(owner, state, at, WardrobeParticleGeometry.portal(at.yaw, true))
            }
            return
        }

        val feet = owner.location
        val steps = if (effect == "arc_frost" || effect == "arc_ember" || effect == "arc_rainbow") {
            val previous = state.feet
            state.feet = feet.takeIf { owner.isOnGround && !owner.isInsideVehicle && !owner.isFlying }
            if (previous != null && previous.world === feet.world && state.feet != null) {
                WardrobeParticleGeometry.steps(effect, phase, feet.x - previous.x, feet.y - previous.y, feet.z - previous.z)
            } else emptyList()
        } else emptyList()
        val pose = if (effect == "arc_frost" || effect == "arc_ember") emptyList() else {
            val scale = owner.getAttribute(Attribute.SCALE)?.value ?: 1.0
            WardrobeParticleGeometry.ambient(effect, phase, owner.bodyYaw, owner.height, scale)
        }
        when {
            steps.isEmpty() -> show(owner, state, feet, pose)
            pose.isEmpty() -> show(owner, state, feet, steps)
            else -> show(owner, state, feet, pose + steps)
        }
    }

    private fun watching(viewer: Player) = viewers.getOrPut(viewer.uniqueId) {
        var enabled = false
        isolated {
            enabled = visible(viewer) && server.servicesManager.load(ArcAfkProvider::class.java)?.isAfk(viewer.uniqueId) != true
        }
        enabled
    }

    private fun show(
        owner: Player, state: Wearer, at: Location, points: List<WardrobeEmission>,
        death: Boolean = false, projectile: Entity? = null,
    ) {
        if (points.isEmpty() || owner.world !== at.world || remaining < points.size) return
        val center = at.clone().add(0.0, if (projectile != null) 0.0 else owner.height / 2, 0.0)
        val position = at.clone()
        fun send(viewer: Player) = isolated {
            if (!wardrobeObserverEligible(owner, viewer, death)) return@isolated
            if (projectile != null && (!viewer.canSee(projectile) || !projectile.isTrackedBy(viewer))) return@isolated
            if (viewer !== owner) {
                val tier = state.audience.atOffset(center.x - viewer.x, center.y - viewer.y, center.z - viewer.z)
                if (tier == VisualDetail.HIDDEN || (state.effect == "arc_angel" &&
                        !state.audience.updateDue(tier, frame.toLong()))) return@isolated
            }
            if (!watching(viewer)) return@isolated
            if (viewer !== owner && state.audience.detail(viewer, center) == VisualDetail.HIDDEN) return@isolated
            emit(viewer, at, position, points)
        }

        send(owner)
        state.viewerOffset = visitAudience(owner.trackedBy, state.viewerOffset, {
            remaining >= points.size && checks > 0
        }) { viewer ->
            if (viewer !== owner) {
                checks--
                send(viewer)
            }
        }
    }

    private fun emit(viewer: Player, at: Location, position: Location, points: List<WardrobeEmission>) {
        remaining -= points.size
        for (p in points) {
            position.x = at.x + p.x
            position.y = at.y + p.y
            position.z = at.z + p.z
            if (p.type == Particle.DRAGON_BREATH) {
                // This legacy effect requires Float data, unsupported by Core's typed payloads.
                viewer.spawnParticle(p.type, position, p.count, p.offsetX, p.spread, p.spread, p.speed, 1.0f)
            } else {
                particles.value.emit(viewer, position, p.type, p.count, p.offsetX, p.spread, p.spread, p.speed, p.dust)
            }
        }
    }

    private inline fun isolated(action: () -> Unit) {
        try {
            action()
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            val now = server.currentTick
            if (lastWarning?.let { now - it in 0..599 } == true) return
            lastWarning = now
            logger.log(Level.WARNING, "Skipped wardrobe particle update", failure)
        }
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        tasks.close()
        if (particles.isInitialized()) particles.value.close()
        roster.clear()
        active.clear()
        viewers.clear()
    }
}

/** Resume a budget-limited audience at the next viewer. Do not retain Bukkit players between frames. */
internal inline fun <T> visitAudience(
    audience: Collection<T>, offset: Int, available: () -> Boolean, visit: (T) -> Unit,
): Int {
    val size = audience.size
    if (size == 0) return 0
    if (!available()) return offset
    var next = offset % size
    var iterator = audience.iterator()
    repeat(next) { iterator.next() }
    repeat(size) {
        if (!available()) return next
        if (!iterator.hasNext()) iterator = audience.iterator()
        visit(iterator.next())
        if (++next == size) next = 0
    }
    return next
}

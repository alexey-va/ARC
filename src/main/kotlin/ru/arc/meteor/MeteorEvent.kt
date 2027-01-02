package ru.arc.meteor

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.core.TaskScheduler
import ru.arc.paper.chunk.PaperChunkKey
import ru.arc.paper.chunk.PaperChunkTicketAcquireResult
import ru.arc.paper.chunk.PaperChunkTicketLease
import ru.arc.paper.chunk.PaperChunkTicketRegistry
import java.util.concurrent.CompletableFuture
import java.util.logging.Level

/** A public Survival encounter. Only the single main-thread round owns its site, mobs and loot. */
internal class MeteorEvent(
    private val plugin: Plugin,
    private val tickets: PaperChunkTicketRegistry,
    scheduler: TaskScheduler,
    private val sites: MeteorSites = MeteorSites(plugin),
    private val sceneAt: (Plugin, Location) -> MeteorScene = ::MeteorScene,
    private val guardsAt: (Location, (Location) -> Boolean) -> MeteorGuards = ::MeteorGuards,
    private val resolve: (MeteorType) -> MeteorLoot = { MeteorLoot.roll(it) },
    private val spawnTarget: (Location) -> Interaction = { base ->
        base.world.spawn(base, Interaction::class.java) {
            it.isPersistent = false
            it.interactionWidth = 1.8f
            it.interactionHeight = 2f
            it.isResponsive = true
        }
    },
    private val now: () -> Long = System::currentTimeMillis,
) : Listener {
    private class Round(val site: MeteorSite, val type: MeteorType, val loot: MeteorLoot) {
        val leases = mutableListOf<PaperChunkTicketLease>()
        var scene: MeteorScene? = null
        var guards: MeteorGuards? = null
        var target: Interaction? = null
        var timer: ScheduledTask? = null
        var elapsed = 0
        var remaining = 4
        var expires = IMPACT + 12 * MINUTE
        var claiming = false
        var showImpact = true
        val coords: String = with(site.base) { "${world.name}   X $blockX   Y $blockY   Z $blockZ" }
    }

    private val tasks = LifecycleTaskScope(scheduler)
    private var next: ScheduledTask? = null
    private var nextAt = 0L
    private var lastMiss: String? = null
    private var round: Round? = null
    private var closed = false
    private var drain = CompletableFuture.completedFuture<Void>(null)

    fun enable() {
        plugin.server.pluginManager.registerEvents(this, plugin)
        // The primary world's own save carries the next attempt across ordinary restarts.
        // An overdue round gets one attempt, never a backlog of rewards.
        val due = scheduleData()?.get(NEXT_ATTEMPT, PersistentDataType.LONG)
        val at = now()
        val delay = due?.let { ((it.coerceIn(at, at + INTERVAL * 50) - at + 49) / 50).coerceAtLeast(1) }
        schedule(delay ?: INTERVAL)
    }

    private fun scheduleData() = plugin.server.worlds.firstOrNull()?.persistentDataContainer

    private fun schedule(delay: Long) {
        next?.cancel()
        if (closed) return
        nextAt = now() + delay * 50
        next = tasks.runLater(delay) {
            if (round == null && !closed) {
                val result = start()
                if (round == null && !closed) {
                    if (result != lastMiss) plugin.logger.info("Meteor postponed: $result")
                    lastMiss = result
                    schedule(RETRY)
                }
            }
        }
        scheduleData()?.set(NEXT_ATTEMPT, PersistentDataType.LONG, nextAt)
    }

    fun status(): String {
        val live = round ?: run {
            val minutes = ((nextAt - now()).coerceAtLeast(0) + 59_999) / 60_000
            val whenNext = if (minutes > 0) "через $minutes мин." else "меньше чем через минуту."
            return "Следующая попытка $whenNext" + (lastMiss?.let { " $it" } ?: "")
        }
        val state = when {
            live.target != null -> "Добыча доступна ещё ${(live.expires - live.elapsed + 19) / 20} с."
            live.guards != null -> "Осталось стражей — ${live.remaining}. До конца ${(live.expires - live.elapsed + 19) / 20} с."
            else -> "До падения ${(IMPACT - live.elapsed + 19) / 20} с."
        }
        return "${live.type.title} · $state\n  ${live.coords}"
    }

    fun start(admin: Player? = null, requested: MeteorType? = null): String {
        if (closed) return "Ивент выключен."
        if (round != null) return status()
        return guarded("start", "Не удалось запустить метеор.") {
            val candidates = (if (admin == null) plugin.server.onlinePlayers else listOf(admin)).filter {
                it.isOnline && !it.isDead && it.world.name in WORLDS &&
                    (it.gameMode == GameMode.SURVIVAL || it === admin && it.gameMode == GameMode.CREATIVE)
            }
            if (candidates.isEmpty()) return@guarded "Нужен игрок в мире с биомами или в ванильном мире."
            val site = sites.choose(candidates) ?: return@guarded "Рядом нет безопасной поляны вне приватов."
            val type = requested ?: MeteorType.random()
            val live = Round(site, type, resolve(type))
            round = live
            if (!pin(live) || !sites.safe(site)) {
                retire(live)
                return@guarded "Место падения стало недоступно."
            }
            val scene = sceneAt(plugin, site.base.clone())
            live.scene = scene
            scene.warning(type)
            live.timer = checkNotNull(tasks.runTimer(2, 2) {
                if (round === live) guarded("update", Unit) { advance(live) }
            })
            lastMiss = null
            schedule(INTERVAL)
            announce("До падения 45 секунд! ${type.tactic}", live)
            plugin.logger.info("Meteor ${type.id} announced at ${live.coords}")
            status()
        }
    }

    /** Lease only the nine chunks already inspected. Never generate a new area to run a round. */
    private fun pin(live: Round): Boolean {
        val base = live.site.base
        val centerX = base.blockX shr 4
        val centerZ = base.blockZ shr 4
        for (x in centerX - 1..centerX + 1) for (z in centerZ - 1..centerZ + 1) {
            if (!base.world.isChunkLoaded(x, z)) return false
            when (val result = tickets.acquire(PaperChunkKey(base.world.uid, x, z))) {
                is PaperChunkTicketAcquireResult.Acquired -> live.leases.add(result.lease)
                is PaperChunkTicketAcquireResult.Failed -> throw result.failure
                else -> return false
            }
        }
        return true
    }

    private fun advance(live: Round) {
        live.elapsed += 2
        val t = live.elapsed
        if (t >= live.expires) return finish(live, "Осколок погас.")
        if (t % 20 == 0 && !sites.safe(live.site)) return interrupted(live)
        val scene = checkNotNull(live.scene)
        val sinceImpact = t - IMPACT
        if (sinceImpact in 2..30 && (live.showImpact || sinceImpact == 30)) {
            // A failed frame stops animation, but the terminal frame still removes all pieces.
            try {
                scene.afterImpact(sinceImpact)
            } catch (failure: RuntimeException) {
                live.showImpact = false
                plugin.logger.log(Level.WARNING, "Meteor aftershock stopped", failure)
            } catch (failure: LinkageError) {
                live.showImpact = false
                plugin.logger.log(Level.WARNING, "Meteor aftershock unavailable", failure)
            }
        }
        when {
            t <= IMPACT -> {
                if (t >= IMPACT - FLIGHT) scene.fall((t - IMPACT + FLIGHT).toDouble() / FLIGHT)
                if (t == IMPACT) {
                    scene.impact()
                    if (!sites.safe(live.site) || round !== live) return interrupted(live)
                    val guards = guardsAt(live.site.base.clone(), sites::clear)
                    live.guards = guards
                    plugin.server.pluginManager.registerEvents(guards, plugin)
                    if (!guards.spawn(live.site.spawns, live.type) || round !== live) return interrupted(live)
                    scene.guarding(live.remaining)
                    announce("Победите четырёх стражей за 12 минут. ${live.type.tactic}", live)
                }
            }
            live.target != null -> if (live.target?.isValid != true) interrupted(live)
            t % 10 == 0 -> {
                val guards = checkNotNull(live.guards)
                if (!guards.tick()) return interrupted(live)
                if (guards.remaining == live.remaining) return
                live.remaining = guards.remaining
                if (live.remaining > 0) {
                    scene.guarding(live.remaining)
                    return
                }
                guards.close()
                live.guards = null
                if (!sites.safe(live.site)) return interrupted(live)
                val target = spawnTarget(live.site.base.clone())
                if (round !== live || !target.isValid || !sites.safe(live.site)) {
                    target.remove()
                    return interrupted(live)
                }
                live.target = target
                live.expires = t + 3 * MINUTE
                scene.unlock(live.loot.items.map { it.clone() })
                announce("Стражи пали! Заберите общий набор за 3 минуты.", live)
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onUseAt(event: PlayerInteractAtEntityEvent) = onUse(event)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onUse(event: PlayerInteractEntityEvent) {
        val live = round ?: return
        val target = live.target ?: return
        if (event.isCancelled || event.rightClicked !== target) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND || live.claiming) return
        val player = event.player
        live.claiming = true
        try {
            guarded("collect", Unit) {
                val base = live.site.base
                if (!player.isOnline || player.isDead || player.gameMode != GameMode.SURVIVAL ||
                    player.world.uid != base.world.uid || player.location.distanceSquared(base) > 25 ||
                    !player.hasLineOfSight(target)) return@guarded
                if (!target.isValid || !sites.safe(live.site) || round !== live) return@guarded interrupted(live)
                if (!live.loot.giveTo(player.inventory)) {
                    player.sendActionBar(Component.text("Не хватает места для всего набора. Освободите ячейки и нажмите ещё раз."))
                    return@guarded
                }
                finish(live, "${player.name} забрал добычу.")
                plugin.logger.info("Meteor ${live.type.id} collected at ${live.coords}: " +
                    live.loot.items.joinToString { "${it.type} x${it.amount}" })
                player.sendMessage(live.loot.receipt())
                player.playSound(player.location, "entity.player.levelup", .75f, 1.2f)
            }
        } finally { live.claiming = false }
    }

    fun stop(): String {
        val live = round ?: return status()
        finish(live, "Ивент отменён.")
        return "Ивент остановлен."
    }

    private fun interrupted(live: Round) = finish(live, "Осколок погас.")

    private fun finish(live: Round, message: String) {
        if (round !== live) return
        retire(live)
        announce(message, live, coordinates = false)
    }

    private fun announce(message: String, live: Round, coordinates: Boolean = true) {
        val line = Component.text(live.type.title, TextColor.color(live.type.color))
            .append(Component.text(" · ", TextColor.color(0x887f80)))
            .append(Component.text(message, TextColor.color(0xffe6ce)))
        val text = if (!coordinates) line else line.append(Component.newline())
            .append(Component.text("  ${live.coords}", TextColor.color(0xffcb82)))
        plugin.server.onlinePlayers.forEach { it.sendMessage(text) }
    }

    private fun retire(live: Round) {
        if (round !== live) return
        round = null
        cleanup { live.timer?.cancel() }
        cleanup { live.target?.remove() }
        cleanup { live.guards?.close() }
        cleanup { live.scene?.let { drain = CompletableFuture.allOf(drain, it.closeAsync()) } }
        live.leases.forEach { lease -> cleanup { lease.close() } }
    }

    private inline fun <T> guarded(operation: String, fallback: T, action: () -> T): T {
        try { return action() }
        catch (failure: Exception) { abort(operation, failure) }
        catch (failure: LinkageError) { abort(operation, failure) }
        return fallback
    }

    private fun abort(operation: String, failure: Throwable) {
        plugin.logger.log(Level.WARNING, "Meteor $operation failed", failure)
        round?.let { live ->
            val visible = live.timer != null
            retire(live)
            if (visible) cleanup { announce("Осколок погас.", live, coordinates = false) }
        }
    }

    private inline fun cleanup(action: () -> Unit) {
        try { action() }
        catch (failure: Exception) { plugin.logger.log(Level.WARNING, "Meteor cleanup failed", failure) }
        catch (failure: LinkageError) { plugin.logger.log(Level.WARNING, "Meteor cleanup failed", failure) }
    }

    fun closeAsync(): CompletableFuture<Void> {
        closed = true
        tasks.close()
        HandlerList.unregisterAll(this)
        round?.let(::retire)
        return drain
    }

    private companion object {
        const val MINUTE = 1_200
        const val IMPACT = 45 * 20
        const val FLIGHT = 6 * 20
        const val INTERVAL = 100L * MINUTE
        const val RETRY = 5L * MINUTE
        val NEXT_ATTEMPT = NamespacedKey("arc", "meteor_next_attempt_ms")
        val WORLDS = setOf("world_iris_survival", "vanilla")
    }
}

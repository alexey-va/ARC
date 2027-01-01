package ru.arc.meteor

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.core.TaskScheduler
import ru.arc.enchanting.readEnchantmentLootboxTreasureKey
import ru.arc.ops.ItemPresets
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
    private val resolve: () -> ItemStack? = {
        val stacks = ItemPresets.resolveStacks("ae_lootbox_enchanted", 1).getOrThrow()
        stacks.singleOrNull()?.takeIf { readEnchantmentLootboxTreasureKey(it) == "ae_enchanted" }
    },
    private val spawnTarget: (Location) -> Interaction = { base ->
        base.world.spawn(base, Interaction::class.java) {
            it.isPersistent = false
            it.interactionWidth = 1.8f
            it.interactionHeight = 2f
            it.isResponsive = true
        }
    },
) : Listener {
    private class Round(val site: MeteorSite, val reward: ItemStack) {
        val leases = mutableListOf<PaperChunkTicketLease>()
        var scene: MeteorScene? = null
        var guards: MeteorGuards? = null
        var target: Interaction? = null
        var timer: ScheduledTask? = null
        var elapsed = 0
        var remaining = 4
        var expires = IMPACT + 12 * MINUTE
        var claiming = false
        val coords: String = with(site.base) { "${world.name}   X $blockX   Y $blockY   Z $blockZ" }
    }

    private val tasks = LifecycleTaskScope(scheduler)
    private var next: ScheduledTask? = null
    private var round: Round? = null
    private var closed = false
    private var drain = CompletableFuture.completedFuture<Void>(null)

    fun enable() {
        plugin.server.pluginManager.registerEvents(this, plugin)
        schedule(INTERVAL)
    }

    private fun schedule(delay: Long) {
        next?.cancel()
        if (!closed) next = tasks.runLater(delay) {
            if (round == null) start()
            if (round == null && !closed) schedule(RETRY)
        }
    }

    fun status(): String {
        val live = round ?: return "Метеора сейчас нет."
        val state = when {
            live.target != null -> "Шкатулка открыта для сбора."
            live.guards != null -> "Осталось стражей — ${live.remaining}."
            else -> "До падения ${(IMPACT - live.elapsed + 19) / 20} с."
        }
        return "$state\n  ${live.coords}"
    }

    fun start(admin: Player? = null): String {
        if (closed) return "Ивент выключен."
        if (round != null) return status()
        return guarded("start", "Не удалось запустить метеор.") {
            val candidates = (if (admin == null) plugin.server.onlinePlayers else listOf(admin)).filter {
                it.isOnline && !it.isDead && it.world.name in WORLDS &&
                    (it.gameMode == GameMode.SURVIVAL || it === admin && it.gameMode == GameMode.CREATIVE)
            }
            if (candidates.isEmpty()) return@guarded "Нужен игрок в мире с биомами или в ванильном мире."
            val site = sites.choose(candidates) ?: return@guarded "Рядом нет безопасной поляны вне приватов."
            val reward = checkNotNull(resolve()?.takeIf { it.amount == 1 && !it.type.isAir }) {
                "Meteor requires one valid ae_lootbox_enchanted"
            }
            val live = Round(site, reward.clone())
            round = live
            if (!pin(live) || !sites.safe(site)) {
                retire(live)
                return@guarded "Место падения стало недоступно."
            }
            val scene = sceneAt(plugin, site.base.clone())
            live.scene = scene
            scene.warning()
            live.timer = checkNotNull(tasks.runTimer(2, 2) {
                if (round === live) guarded("update", Unit) { advance(live) }
            })
            schedule(INTERVAL)
            announce("До падения 45 секунд!", live)
            plugin.logger.info("Meteor announced at ${live.coords}")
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
        when {
            t <= IMPACT -> {
                if (t >= IMPACT - FLIGHT) scene.fall((t - IMPACT + FLIGHT).toDouble() / FLIGHT)
                if (t == IMPACT) {
                    scene.impact()
                    if (!sites.safe(live.site) || round !== live) return interrupted(live)
                    val guards = guardsAt(live.site.base.clone(), sites::clear)
                    live.guards = guards
                    plugin.server.pluginManager.registerEvents(guards, plugin)
                    if (!guards.spawn(live.site.spawns) || round !== live) return interrupted(live)
                    scene.guarding(live.remaining)
                    announce("Удар! Победите четырёх стражей.", live)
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
                scene.unlock(live.reward.clone())
                announce("Стражи пали! На сбор шкатулки 3 минуты.", live)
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
                // A one-item stack is indivisible. A remainder means that no item moved.
                if (player.inventory.addItem(live.reward.clone()).isNotEmpty()) {
                    player.sendActionBar(Component.text("Освободите место в инвентаре"))
                    return@guarded
                }
                finish(live, "${player.name} забрал шкатулку.")
                player.playSound(player.location, "entity.player.levelup", .75f, 1.2f)
                plugin.logger.info("Meteor collected by ${player.uniqueId} at ${live.coords}")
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
        announce(message)
    }

    private fun announce(message: String, live: Round? = null) {
        val line = Component.text("Метеор", TextColor.color(0xffaf63))
            .append(Component.text(" · ", TextColor.color(0x887f80)))
            .append(Component.text(message, TextColor.color(0xffe6ce)))
        val text = if (live == null) line else line.append(Component.newline())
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
            if (visible) cleanup { announce("Осколок погас.") }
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
        val WORLDS = setOf("world_iris_survival", "vanilla")
    }
}

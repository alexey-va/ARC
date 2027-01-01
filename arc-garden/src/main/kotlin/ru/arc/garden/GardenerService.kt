package ru.arc.garden

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.abs

private const val RADIUS = 5
private const val FRESH = 30 * 20
private const val TIRED = 90 * 20
private const val SHIFT = 30 * 60 * 20
private val HOME = NamespacedKey("arcgarden", "gardener_home")
private val CLOCK = NamespacedKey("arcgarden", "gardener_clock")

/** Two ticks of actual work per call. Moving, pausing and reconnecting never grant a new turn. */
private class GardenerClock(var age: Int = 0, var remaining: Int = FRESH) {
    val energy get() = 100 - age * 100 / SHIFT

    fun step(): Boolean {
        age = (age + 2).coerceAtMost(SHIFT)
        remaining -= 2
        if (remaining > 0) return false
        remaining += FRESH + (TIRED - FRESH) * age / SHIFT
        return true
    }

    fun encourage() {
        age = 0
        remaining = minOf(remaining, FRESH)
    }

    fun save(player: Player) {
        player.persistentDataContainer.set(CLOCK, PersistentDataType.INTEGER_ARRAY, intArrayOf(age, remaining))
    }

    companion object {
        fun read(player: Player): GardenerClock {
            val pdc = player.persistentDataContainer
            if (!pdc.has(CLOCK)) return GardenerClock()
            val pair = if (pdc.has(CLOCK, PersistentDataType.INTEGER_ARRAY)) pdc.get(CLOCK, PersistentDataType.INTEGER_ARRAY) else null
            return if (pair != null && pair.size == 2 && pair[0] in 0..SHIFT && pair[1] in 1..TIRED) {
                GardenerClock(pair[0], pair[1])
            } else GardenerClock(SHIFT, TIRED)
        }
    }
}

internal class GardenerService(
    private val store: GardenStore,
    private val waterBed: (Player?, Location, Int) -> Boolean,
    private val hired: (Player) -> Boolean,
) : Listener, AutoCloseable {
    private class Worker(
        val owner: Player, val world: UUID, val home: GardenPos, val demo: Boolean, val clock: GardenerClock,
    ) {
        var walk: GardenerWalk? = null
        var hintAt = 0L
        var encourageAt = 0L
        var retryAt = 0L
        var visualAt = 0L

        fun hide() {
            walk?.close()
            walk = null
        }
    }

    private val workers = mutableMapOf<UUID, Worker>()
    private val refusals = GardenClicks(guardTicks = 4)
    private var now = 0L

    @EventHandler fun joined(event: PlayerJoinEvent) = join(event.player)
    @EventHandler(priority = EventPriority.LOWEST)
    fun quit(event: PlayerQuitEvent) {
        refusals.forget(event.player.uniqueId)
        leave(event.player)
    }
    @EventHandler fun change(event: PlayerChangedWorldEvent) { workers[event.player.uniqueId]?.hide() }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun gameMode(event: PlayerGameModeChangeEvent) {
        if (event.newGameMode != GameMode.CREATIVE && workers[event.player.uniqueId]?.demo == true) dismiss(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun worldUnload(event: WorldUnloadEvent) {
        for (worker in workers.values) if (worker.world == event.world.uid) worker.hide()
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun unload(event: ChunkUnloadEvent) {
        val chunk = event.chunk
        for (worker in workers.values) {
            if (worker.world != chunk.world.uid || worker.walk == null) continue
            val feet = worker.walk?.location
            if (worker.home.x shr 4 == chunk.x && worker.home.z shr 4 == chunk.z ||
                feet != null && feet.blockX shr 4 == chunk.x && feet.blockZ shr 4 == chunk.z) worker.hide()
        }
    }

    fun join(player: Player) {
        if (!hired(player) || player.uniqueId in workers) return
        val pdc = player.persistentDataContainer
        if (!pdc.has(HOME, PersistentDataType.LONG_ARRAY)) return
        val data = pdc.get(HOME, PersistentDataType.LONG_ARRAY) ?: return
        if (data.size != 5 || data.drop(2).any { it !in Int.MIN_VALUE..Int.MAX_VALUE }) return
        workers[player.uniqueId] = Worker(
            player, UUID(data[0], data[1]), GardenPos(data[2].toInt(), data[3].toInt(), data[4].toInt()),
            false, GardenerClock.read(player),
        )
    }

    private fun leave(player: Player) {
        val worker = workers.remove(player.uniqueId) ?: return
        if (!worker.demo) worker.clock.save(player)
        worker.hide()
    }

    fun dismiss(player: Player) {
        val worker = workers[player.uniqueId] ?: return
        leave(player)
        if (!worker.demo) player.persistentDataContainer.remove(HOME)
    }

    override fun close() {
        workers.values.toList().forEach { leave(it.owner) }
    }

    fun place(player: Player): Boolean {
        val demo = !hired(player)
        if (demo && player.gameMode != GameMode.CREATIVE) return reject(player, "Сначала наймите садовника.")
        val pos = GardenPos(player.location)
        val home = pos.at(player.world).add(.5, 0.0, .5)
        problem(player, home)?.let { return reject(player, it) }
        if (!GardenerWalk.canStand(player, home)) return reject(player, "Нужны твёрдая опора и два свободных блока над ней.")
        val previous = workers[player.uniqueId]
        val clock = if (previous != null && previous.demo == demo) previous.clock
            else if (demo) GardenerClock() else GardenerClock.read(player)
        val worker = Worker(player, player.world.uid, pos, demo, clock)
        previous?.hide()
        workers[player.uniqueId] = worker
        if (!demo) {
            player.persistentDataContainer.set(HOME, PersistentDataType.LONG_ARRAY, longArrayOf(
                worker.world.mostSignificantBits, worker.world.leastSignificantBits,
                pos.x.toLong(), pos.y.toLong(), pos.z.toLong(),
            ))
            clock.save(player)
        }
        animate(worker) { walk ->
            walk.update()
            walk.wave(player.eyeLocation)
        }
        return true
    }

    private fun reject(player: Player, reason: String): Boolean {
        player.sendActionBar(Component.text(reason, NamedTextColor.GOLD))
        return false
    }

    fun status(player: Player): String? {
        val worker = workers[player.uniqueId] ?: return null
        if (worker.demo && (hired(player) || player.gameMode != GameMode.CREATIVE)) {
            dismiss(player)
            return null
        }
        val (x, y, z) = worker.home
        val area = if (player.world.uid == worker.world) player.world else player.server.getWorld(worker.world)
        val name = when (area?.name) {
            "vanilla" -> "Ваниль"
            null -> "Мир выгружен"
            else -> "Выживание"
        }
        val state = when {
            !worker.demo && !hired(player) -> "Не найдено подтверждение найма."
            player.world.uid != worker.world -> "Вернитесь в мир садовника."
            else -> problem(player, worker.home.at(player.world).add(.5, 0.0, .5))
        }
        val label = "$name · $x, $y, $z · Бодрость ${worker.clock.energy}%"
        return if (state == null) label else "$label\nПауза · $state"
    }

    private fun problem(player: Player, feet: Location): String? {
        val world = player.world
        if (!gardenWorld(world)) return "Поставьте садовника в мире с огородами."
        if (!world.isChunkLoaded(feet.blockX shr 4, feet.blockZ shr 4)) return "Участок сейчас выгружен."
        if (feet.blockY <= world.minHeight || feet.blockY >= world.maxHeight - 1 || !world.worldBorder.isInside(feet)) {
            return "Выберите место внутри границ мира."
        }
        if (!GardenAccess.allowed(player, feet) || !GardenAccess.allowed(player, feet.clone().subtract(0.0, 1.0, 0.0)) ||
            !GardenAccess.allowed(player, feet.clone().add(0.0, 1.0, 0.0))) return "Здесь нет прав на строительство."
        return null
    }

    /** Called every other server tick. Work pauses in another world, in an unloaded chunk or on a revoked claim. */
    fun tick() {
        now += 2
        for (worker in workers.values.toList()) {
            val owner = worker.owner
            if (!owner.isOnline) {
                leave(owner)
                continue
            }
            if (worker.demo && (owner.gameMode != GameMode.CREATIVE || hired(owner))) {
                dismiss(owner)
                continue
            }
            try {
                update(worker)
            } catch (e: Exception) {
                if (e is CancellationException || e is InterruptedException) throw e
                worker.retryAt = now + 100
                owner.server.logger.warning("Garden worker paused for five seconds (${e.javaClass.simpleName}).")
            }
        }
    }

    private fun update(worker: Worker) {
        val owner = worker.owner
        val world = owner.world
        val pos = worker.home
        if (world.uid != worker.world || !world.isChunkLoaded(pos.x shr 4, pos.z shr 4) || !worker.demo && !hired(owner)) {
            worker.hide()
            return
        }
        if (now < worker.retryAt) return
        if (worker.walk == null || now % 20L == 0L || worker.clock.remaining <= 2) {
            if (problem(owner, pos.at(world).add(.5, 0.0, .5)) != null) {
                worker.hide()
                worker.retryAt = now + 20
                return
            }
        }
        // Consume and persist exactly one turn before the watering callback. The model is optional.
        val due = worker.clock.step()
        if (!worker.demo && (due || now % 200L == 0L)) worker.clock.save(owner)
        val target = if (due) driest(owner, pos) else null
        val watered = target != null && (worker.demo || waterBed(owner, target, 1))
        if (now % 4L != 0L && !watered) return
        animate(worker) { walk ->
            if (now % 4L == 0L) walk.update()
            val feet = walk.location ?: return@animate
            if (watered) shower(walk, feet, checkNotNull(target))
            else if (now % 20L == 0L) hint(worker, feet)
        }
    }

    private inline fun animate(worker: Worker, render: (GardenerWalk) -> Unit) {
        if (now < worker.visualAt) return
        try {
            val walk = worker.walk ?: GardenerWalk(worker.owner, worker.home.at(worker.owner.world).add(.5, 0.0, .5))
                .also { worker.walk = it }
            render(walk)
            worker.visualAt = 0L
        } catch (e: Exception) {
            if (e is CancellationException || e is InterruptedException) throw e
            visualFailure(worker, e)
        } catch (e: LinkageError) {
            visualFailure(worker, e)
        }
    }

    private fun visualFailure(worker: Worker, cause: Throwable) {
        if (worker.visualAt == 0L) {
            worker.owner.server.logger.warning("Garden worker display unavailable (${cause.javaClass.simpleName}).")
        }
        worker.visualAt = now + 100
    }

    private fun hint(worker: Worker, feet: Location) {
        val owner = worker.owner
        if (now >= worker.hintAt && owner.location.distanceSquared(feet) <= 16.0) {
            val eye = owner.eyeLocation
            val toward = feet.toVector().add(org.bukkit.util.Vector(0.0, 1.1, 0.0)).subtract(eye.toVector())
            if (eye.direction.dot(toward.normalize()) >= .93) {
                worker.hintAt = now + 100
                owner.sendActionBar(LEFT.append(Component.text(" / ")).append(GardenWaterCan.RMB)
                    .append(Component.text("  Подбодрить · Бодрость ${worker.clock.energy}%", NamedTextColor.GREEN)))
            }
        }
    }

    /** Read no more than four already loaded garden records. The radius is anchored to the assigned site. */
    private fun driest(owner: Player, home: GardenPos): Location? {
        val world = owner.world
        var best: Location? = null
        var water = GardenRules.MAX_WATER
        var distance = Int.MAX_VALUE
        for (x in ((home.x - RADIUS) shr 4)..((home.x + RADIUS) shr 4)) {
            for (z in ((home.z - RADIUS) shr 4)..((home.z + RADIUS) shr 4)) {
                if (!world.isChunkLoaded(x, z)) continue
                val chunk = store.get(Location(world, (x * 16).toDouble(), home.y.toDouble(), (z * 16).toDouble())) ?: continue
                for ((pos, bed) in chunk.beds) {
                    if (bed.plant == null || bed.water >= GardenRules.MAX_WATER || bed.water > water || abs(pos.y - home.y) > 2) continue
                    val dx = pos.x - home.x
                    val dz = pos.z - home.z
                    val squared = dx * dx + dz * dz
                    if (squared > RADIUS * RADIUS || bed.water == water && squared >= distance) continue
                    val at = pos.at(world)
                    if (pos.y !in world.minHeight until world.maxHeight - 1 || !world.worldBorder.isInside(at) ||
                        !GardenAccess.allowed(owner, at) || !GardenAccess.allowed(owner, at.clone().add(0.0, 1.0, 0.0))) continue
                    best = at
                    water = bed.water
                    distance = squared
                }
            }
        }
        return best
    }

    @EventHandler fun interact(event: PlayerInteractEntityEvent) = interactWorker(event)
    @EventHandler fun interactAt(event: PlayerInteractAtEntityEvent) = interactWorker(event)

    private fun interactWorker(event: PlayerInteractEntityEvent) {
        if (!GardenerWalk.isWorker(event.rightClicked)) return
        event.isCancelled = true
        if (event.hand == EquipmentSlot.HAND) encourage(event.player, event.rightClicked)
    }

    @EventHandler fun attack(event: PrePlayerAttackEntityEvent) {
        if (!GardenerWalk.isWorker(event.attacked)) return
        event.isCancelled = true
        encourage(event.player, event.attacked)
    }

    private fun encourage(player: Player, target: Entity) {
        val worker = workers[player.uniqueId]
        val walk = worker?.walk
        if (worker == null || walk == null || walk.entityId != target.uniqueId) {
            if (refusals.begin(player.uniqueId, now.toInt())) {
                reject(player, "Подбодрить садовника может только хозяин.")
            }
            return
        }
        if (now < worker.encourageAt || !player.isOnline || player.world !== target.world ||
            player.location.distanceSquared(target.location) > 16.0 || !GardenAccess.allowed(player, target.location)) return
        worker.encourageAt = now + 8
        worker.hintAt = now + 100
        worker.clock.encourage()
        if (!worker.demo) worker.clock.save(player)
        animate(worker) { it.wave(player.eyeLocation) }
        val at = target.location.add(.0, 2.1, .0)
        at.world.spawnParticle(Particle.HAPPY_VILLAGER, at, 5, .2, .15, .2, .0)
        at.world.playSound(at, Sound.ENTITY_VILLAGER_YES, .55f, 1.18f)
        player.sendActionBar(Component.text("Садовник воодушевился · Бодрость 100%", NamedTextColor.GREEN))
    }

    private fun shower(walk: GardenerWalk, feet: Location, soil: Location) {
        val target = soil.clone().add(.5, 1.08, .5)
        walk.wave(target)
        val from = feet.clone().add(.0, 1.1, .0)
        val delta = target.toVector().subtract(from.toVector())
        for (step in 1..9) {
            val t = step / 10.0
            val drop = from.clone().add(delta.clone().multiply(t)).add(.0, 2.8 * t * (1 - t), .0)
            target.world.spawnParticle(Particle.FALLING_WATER, drop, 1, .02, .02, .02, .0)
        }
        target.world.spawnParticle(Particle.SPLASH, target, 7, .24, .08, .24, .04)
        target.world.playSound(target, Sound.ITEM_BUCKET_EMPTY, .35f, 1.4f)
    }

    private companion object {
        val LEFT = Component.translatable("arc.ui.control.lmb", "ЛКМ", Component.text('\uE53B', NamedTextColor.WHITE))
    }
}

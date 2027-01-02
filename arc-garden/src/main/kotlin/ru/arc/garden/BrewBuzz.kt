package ru.arc.garden

import com.destroystokyo.paper.event.player.PlayerJumpEvent
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.bukkit.potion.PotionType
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import java.util.logging.Level

private const val POINT_MS = 6_000L
private const val UNAVAILABLE = "Данные напитков пока недоступны"
private val DOSE = NamespacedKey("arcgarden", "brew_buzz")
private val QUIET = NamespacedKey("arcgarden", "brew_quiet")

internal enum class BrewBuzzStage(val title: String, val dye: BossBar.Color, val interval: Long) {
    CLEAR("Ясная голова", BossBar.Color.WHITE, 0),
    WARM("Тепло", BossBar.Color.YELLOW, 14_000),
    MERRY("Лёгкий хмель", BossBar.Color.GREEN, 10_000),
    DREAM("Миражи", BossBar.Color.PINK, 7_500),
    STARS("Звёздный хмель", BossBar.Color.PURPLE, 5_500);

    companion object {
        fun at(level: Int) = when {
            level >= 65 -> STARS
            level >= 35 -> DREAM
            level >= 15 -> MERRY
            level > 0 -> WARM
            else -> CLEAR
        }
    }
}

/** A deadline preserves partial points across sips, server restarts and time spent offline. */
internal data class BrewBuzzDose(val until: Long, val drink: BrewDrink) {
    fun level(now: Long) = ((until - now + POINT_MS - 1) / POINT_MS).coerceIn(0, 100).toInt()
    fun encode() = "1|$until|${drink.recipe.id}|${drink.quality}"

    companion object {
        fun decode(raw: String, now: Long, allowExpired: Boolean = false): BrewBuzzDose? {
            val parts = raw.split('|', limit = 5)
            if (parts.size != 4 || parts[0] != "1") return null
            val until = parts[1].toLongOrNull() ?: return null
            if (until <= 0 || !allowExpired && until <= now || until > now + 100 * POINT_MS) return null
            val recipe = BrewRecipe.find(parts[2])?.takeIf { it.alcohol > 0 } ?: return null
            val quality = parts[3].toIntOrNull()?.takeIf { it in 1..10 } ?: return null
            return BrewBuzzDose(until, BrewDrink(recipe, quality))
        }

        fun change(old: BrewBuzzDose?, now: Long, points: Int, sip: BrewDrink?): BrewBuzzDose? {
            val start = maxOf(old?.until ?: now, now)
            val end = minOf(start + points * POINT_MS, now + 100 * POINT_MS)
            if (end <= now) return null
            val flavor = if (points > 0) checkNotNull(sip) else checkNotNull(old).drink
            return BrewBuzzDose(end, flavor)
        }
    }
}

internal data class BrewBuzzState(val dose: BrewBuzzDose? = null, val quiet: Boolean = false)

/** A null read means the session is unavailable. An empty state means it is ready and sober. */
internal interface BrewBuzzStore : AutoCloseable {
    fun inventoryReady(player: Player): Boolean = true
    fun read(player: Player, now: Long): BrewBuzzState?
    fun save(player: Player, state: BrewBuzzState): Boolean
    fun restorePending(restore: (Player) -> Unit) {}
    override fun close() {}
}

private object LocalBrewBuzz : BrewBuzzStore {
    override fun read(player: Player, now: Long): BrewBuzzState {
        val pdc = player.persistentDataContainer
        val dose = if (pdc.has(DOSE, PersistentDataType.STRING)) {
            pdc.get(DOSE, PersistentDataType.STRING)?.let { BrewBuzzDose.decode(it, now) }
        } else null
        if (dose == null && pdc.has(DOSE)) pdc.remove(DOSE)
        return BrewBuzzState(dose, pdc.has(QUIET, PersistentDataType.BYTE))
    }

    override fun save(player: Player, state: BrewBuzzState): Boolean {
        val pdc = player.persistentDataContainer
        if (state.dose == null) pdc.remove(DOSE) else pdc.set(DOSE, PersistentDataType.STRING, state.dose.encode())
        if (state.quiet) pdc.set(QUIET, PersistentDataType.BYTE, 1.toByte()) else pdc.remove(QUIET)
        return true
    }
}

/** Owns only the drinker's presentation. The cellar calls sip after accepting a bottle and tick every five ticks. */
internal class BrewBuzz(
    private val displays: PaperPacketDisplays? = null,
    private val millis: () -> Long = System::currentTimeMillis,
) : Listener, AutoCloseable {
    private class View(val player: Player, var dose: BrewBuzzDose?, var quiet: Boolean) : AutoCloseable {
        var bar: BossBar? = null
        var mirage: BrewBuzzMirage? = null
        var level = -1
        var lastSip: Long? = null
        var nextEcho = Long.MAX_VALUE
        var nextReaction = 0L
        var left = false

        fun finishMirage() {
            mirage?.close()
            mirage = null
        }

        override fun close() {
            finishMirage()
            bar?.let(player::hideBossBar)
            bar = null
        }
    }

    private val active = mutableMapOf<UUID, View>()
    private var store: BrewBuzzStore? = LocalBrewBuzz
    private var started = false
    private var closed = false

    fun inventoryReady(player: Player) = store?.inventoryReady(player) == true

    fun connect(plugin: Plugin) {
        val sync = plugin.server.pluginManager.getPlugin("HuskSync") ?: return
        // A broken network hook must not fork a player's state into two independent local PDCs.
        store = null
        try {
            check(sync.isEnabled) { "HuskSync is disabled" }
            Class.forName("net.william278.husksync.api.BukkitHuskSyncAPI", false, javaClass.classLoader)
            store = BrewBuzzSync(plugin, sync)
        } catch (failure: LinkageError) {
            plugin.logger.log(Level.SEVERE, "Brew effects unavailable, incompatible HuskSync API", failure)
        } catch (failure: Exception) {
            plugin.logger.log(Level.SEVERE, "Could not connect brew effects to HuskSync", failure)
        }
    }

    fun sip(player: Player, drink: BrewDrink) {
        consume(player, drink.recipe.alcohol, drink.recipe.title, drink)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun refreshment(event: PlayerItemConsumeEvent) {
        val item = event.item
        if (item.type != Material.POTION && item.type != Material.MILK_BUCKET && item.type != Material.BREAD) return
        val meta = item.itemMeta
        // The cellar owns all tagged potions, including migrated brewery[x]:brewdata bottles.
        if (meta.persistentDataContainer.keys.isNotEmpty()) return
        when (item.type) {
            Material.MILK_BUCKET -> consume(event.player, -6, "Молоко")
            Material.BREAD -> consume(event.player, -12, "Хлеб")
            Material.POTION -> if (meta is PotionMeta && meta.basePotionType == PotionType.WATER && !meta.hasCustomEffects()) {
                consume(event.player, -4, "Вода")
            }
            else -> Unit
        }
    }

    private fun consume(player: Player, points: Int, title: String, drink: BrewDrink? = null) {
        if (closed || !player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return
        val now = millis()
        val id = player.uniqueId
        val previous = active[id]?.takeIf { it.player === player }
        if (previous?.lastSip?.let { now - it in 0 until 600L } == true) return
        val state = store?.read(player, now) ?: return
        val demo = player.gameMode == GameMode.CREATIVE
        val old = if (demo) null else state.dose
        if (old == null && drink == null) return
        val dose = if (demo) null else BrewBuzzDose.change(old, now, points, drink)
        if (!demo && points != 0 && store?.save(player, state.copy(dose = dose)) != true) return
        val view = previous ?: View(player, dose, state.quiet).also { active[id] = it }
        view.lastSip = now
        view.dose = dose
        val level = dose?.level(now) ?: 0
        val stage = BrewBuzzStage.at(if (demo) points else level)
        val relieved = (old?.level(now) ?: 0) - level
        val note = when {
            demo -> "Проба · $title · Без накопления"
            relieved > 0 -> "$title · −$relieved · ${stage.title} $level/100"
            points <= 0 -> "$title · Без алкоголя"
            view.quiet || relieved == 0 -> "$title · ${stage.title} $level/100"
            else -> "$title · +${-relieved}"
        }
        player.sendActionBar(Component.text(note, TextColor.color(if (points > 0) 0xffdb87 else 0x9fe5dc)))
        view.finishMirage()
        showLevel(view, level)
        if (!view.quiet) {
            if (points > 0) echo(view, checkNotNull(drink), stage, BrewBuzzCue.SIP, now)
            else {
                if (level > 0) view.nextEcho = now + stage.interval
                BrewBuzzMirage.clearHead(player)
            }
        }
    }

    fun status(player: Player): String {
        val now = millis()
        val state = store?.read(player, now) ?: return UNAVAILABLE
        val dose = state.dose
        val level = dose?.level(now) ?: 0
        val remaining = if (dose == null) "" else {
            val seconds = (dose.until - now + 999) / 1000
            " · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        }
        val quiet = if (state.quiet) " · Тихо" else ""
        return "${BrewBuzzStage.at(level).title} $level/100$remaining$quiet"
    }

    fun toggle(player: Player): String {
        val state = store?.read(player, millis()) ?: return UNAVAILABLE
        val quiet = !state.quiet
        if (store?.save(player, state.copy(quiet = quiet)) != true) return UNAVAILABLE
        active[player.uniqueId]?.let { view ->
            view.quiet = quiet
            if (quiet) view.close() else {
                val now = millis()
                val level = view.dose?.level(now) ?: 0
                showLevel(view, level)
                view.nextEcho = now + BrewBuzzStage.at(level).interval
            }
        }
        return if (quiet) "Тихий режим включён · Только короткие подсказки" else "Тихий режим выключен · Миражи и звук включены"
    }

    fun tick() {
        if (closed) return
        if (!started) {
            started = true
            if (store === LocalBrewBuzz) Bukkit.getOnlinePlayers().forEach { if (it.uniqueId !in active) restore(it) }
        }
        store?.restorePending { if (active[it.uniqueId]?.player !== it) restore(it) }
        if (active.isEmpty()) return
        val now = millis()
        val iterator = active.values.iterator()
        while (iterator.hasNext()) {
            val view = iterator.next()
            val player = view.player
            if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) {
                view.close()
                iterator.remove()
                continue
            }
            val dose = view.dose
            if (dose != null) {
                val level = dose.level(now)
                if (level != view.level) showLevel(view, level)
                if (level == 0) {
                    val current = store?.read(player, now)
                    if (current != null && current.dose == null) store?.save(player, current)
                    view.dose = null
                    if (!view.quiet) player.sendActionBar(Component.text("Ясная голова", TextColor.color(0x9fe5dc)))
                } else if (!view.quiet && now >= view.nextEcho) {
                    echo(view, dose.drink, BrewBuzzStage.at(level), BrewBuzzCue.DRIFT, now)
                }
            }
            if (view.mirage?.advance(now) == false) view.finishMirage()
            if (view.dose == null && view.mirage == null && now - (view.lastSip ?: 0L) >= 600L) {
                view.close()
                iterator.remove()
            }
        }
    }

    private fun showLevel(view: View, level: Int) {
        val stage = BrewBuzzStage.at(level)
        view.level = level
        if (level == 0 || view.quiet) {
            view.close()
            return
        }
        val label = Component.text("${stage.title} · $level/100")
        val progress = level / 100f
        val bar = view.bar
        if (bar == null) {
            view.bar = BossBar.bossBar(label, progress, stage.dye, BossBar.Overlay.NOTCHED_10).also(view.player::showBossBar)
        } else {
            bar.name(label).progress(progress).color(stage.dye)
        }
    }

    private fun echo(view: View, drink: BrewDrink, stage: BrewBuzzStage, cue: BrewBuzzCue, now: Long) {
        view.finishMirage()
        view.left = !view.left
        view.nextReaction = now + 2_500
        view.nextEcho = now + stage.interval
        view.mirage = BrewBuzzMirage(displays, view.player, drink, stage, cue, now, view.left)
    }

    private fun react(player: Player, cue: BrewBuzzCue) {
        val view = active[player.uniqueId] ?: return
        val dose = view.dose ?: return
        val now = millis()
        if (view.quiet || now < view.nextReaction || now >= dose.until) return
        echo(view, dose.drink, BrewBuzzStage.at(dose.level(now)), cue, now)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun jump(event: PlayerJumpEvent) = react(event.player, BrewBuzzCue.JUMP)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun crouch(event: PlayerToggleSneakEvent) {
        if (event.isSneaking) react(event.player, BrewBuzzCue.BOW)
    }

    private fun restore(player: Player, mode: GameMode = player.gameMode) {
        if (closed) return
        forget(player)
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) return
        val now = millis()
        val state = store?.read(player, now) ?: return
        val dose = state.dose ?: return
        active[player.uniqueId] = View(player, dose, state.quiet).apply {
            nextEcho = now + BrewBuzzStage.at(dose.level(now)).interval
        }
    }

    private fun forget(player: Player) {
        if (active[player.uniqueId]?.player === player) active.remove(player.uniqueId)?.close()
    }
    @EventHandler fun join(event: PlayerJoinEvent) {
        active.remove(event.player.uniqueId)?.close()
        if (store === LocalBrewBuzz) restore(event.player)
    }
    @EventHandler fun quit(event: PlayerQuitEvent) = forget(event.player)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun death(event: PlayerDeathEvent) = forget(event.entity)
    @EventHandler fun respawn(event: PlayerRespawnEvent) = restore(event.player)
    @EventHandler fun world(event: PlayerChangedWorldEvent) { active[event.player.uniqueId]?.finishMirage() }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun mode(event: PlayerGameModeChangeEvent) = restore(event.player, event.newGameMode)

    override fun close() {
        closed = true
        store?.close()
        store = null
        active.values.forEach(View::close)
        active.clear()
    }
}

package ru.arc.adapt

import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.dungeons.api.CompassStrip
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/** One local compass while an accepted visit has a destination in this world. */
internal class VisitCompass(
    owner: Plugin,
    private val target: (Player) -> Location? = AdaptSkills::activeVisitTarget,
) : AutoCloseable {
    private class View(val destination: Location) {
        val bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS)
        var last: Location? = null
    }

    private val views = java.util.IdentityHashMap<Player, View>()
    private var tick = 0
    private val task = owner.server.scheduler.runTaskTimer(owner, Runnable {
        // Only active routes need per-tick yaw. Profile lookups use the settled in-memory snapshot.
        if (tick++ % 5 == 0) {
            for (player in owner.server.onlinePlayers) {
                val goal = if (player.isDead || player.gameMode == GameMode.SPECTATOR) null else target(player)
                val view = views[player]
                if (goal == null || goal.world != player.world || hasOtherCompass(player, view?.bar)) {
                    if (view != null) clear(player)
                } else if (view?.destination != goal) {
                    if (view != null) clear(player)
                    views[player] = View(goal.clone())
                }
            }
        }
        views.entries.removeIf { (player, view) ->
            if (!player.isOnline || player.isDead || player.world != view.destination.world) {
                player.hideBossBar(view.bar)
                true
            } else {
                val at = player.location
                if (at != view.last) {
                    view.bar.name(render(at, view.destination))
                    if (view.last == null) player.showBossBar(view.bar)
                    view.last = at
                }
                false
            }
        }
    }, 1L, 1L)

    private fun hasOtherCompass(player: Player, own: BossBar?) = player.activeBossBars().any { other ->
        other !== own && other.name().iterable(ComponentIteratorType.DEPTH_FIRST).any {
            it is TranslatableComponent && it.key() == "arc.ui.compass.strip"
        }
    }

    private fun clear(player: Player) {
        views.remove(player)?.let { player.hideBossBar(it.bar) }
    }

    override fun close() {
        task.cancel()
        views.forEach { (player, view) -> player.hideBossBar(view.bar) }
        views.clear()
    }

    companion object {
        fun render(at: Location, goal: Location): Component {
            val dx = goal.x - at.x
            val dz = goal.z - at.z
            val dy = goal.y - at.y
            val horizontal = dx * dx + dz * dz
            val vertical = horizontal <= TrainingPlace.HORIZONTAL_RADIUS * TrainingPlace.HORIZONTAL_RADIUS &&
                abs(dy) > TrainingPlace.VERTICAL_RADIUS
            val bearing = if (vertical || horizontal < 0.000001) at.yaw.toDouble() else Math.toDegrees(atan2(-dx, dz))
            val glyph = if (!vertical) "◇" else if (dy > 0) "↑" else "↓"
            return CompassStrip.render(at.yaw, bearing, glyph, 0x9bd48d, at.distance(goal).roundToInt())
        }
    }
}

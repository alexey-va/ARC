package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.util.UUID
import java.util.concurrent.CancellationException

/** Repeated clicks refresh the same private readout. The plugin owns the shared display runtime. */
internal class GardenWaterEffects(
    private val tasks: LifecycleTaskScope,
    private val displays: PaperPacketDisplays?,
) {
    private data class Target(val viewer: UUID?, val at: Location)
    private class View(val scene: PacketDisplayScene<String>, var expiry: ScheduledTask? = null)
    private val showing = mutableMapOf<Target, View>()

    fun wetBed(at: Location) = splash(at.clone().add(.5, 1.3, .5), .3)

    fun splash(at: Location, spread: Double = 0.0) {
        at.world.spawnParticle(Particle.SPLASH, at, 5, spread, 0.0, spread, 0.0)
    }

    fun inspect(player: Player, at: Location, bed: GardenBed) {
        val fertilizer = GardenRules.fertilizers[bed.fertilizer]?.takeIf { bed.uses > 0 }
        val extra = fertilizer?.let {
            Component.text().append(GardenWaterCan.glyph(it.icon))
                .append(Component.text(" ${bed.uses}/${it.times}", NamedTextColor.WHITE)).build()
        }
        readout(player, at, 1.85, GardenWaterCan.bar(bed.water, GardenRules.MAX_WATER), extra)
    }

    fun tank(player: Player, at: Location, water: Int, capacity: Int) =
        readout(player, at, .95, GardenWaterCan.bar(water, capacity))

    private fun readout(player: Player, at: Location, height: Double, bar: Component, extra: Component? = null) {
        val playerId = player.uniqueId
        val shown = show(Target(playerId, at.clone()), 45) {
            fun label(key: String, y: Double, text: Component) = ScenePart.Text(
                key, ScenePose(at.clone().add(.5, y, .5)), LABEL, text, TEXT,
            )
            SceneFrame(buildList {
                add(label("water", height, bar))
                if (extra != null) add(label("fertilizer", height + .23, extra))
            }, SceneAudience.Private(playerId))
        }
        if (!shown) player.sendActionBar(if (extra == null) bar else Component.empty()
            .append(bar).append(Component.space()).append(extra))
    }

    fun work(at: Location) {
        val shown = show(Target(null, at.clone()), 25) {
            val water = CustomStack.getInstance("customcrops:water_effect")?.itemStack ?: return@show null
            // The authored model spans three blocks. Its HEAD offset compensates for an armour stand only.
            val spray = ScenePart.Item("spray", ScenePose(at.clone().add(.5, .4, .5)),
                SPRAY, water, ItemDisplay.ItemDisplayTransform.NONE)
            SceneFrame(listOf(spray), SceneAudience.Public())
        }
        if (!shown) splash(at.clone().add(.5, .7, .5), .5)
    }

    private inline fun show(target: Target, duration: Long, frame: () -> SceneFrame<String>?): Boolean {
        val owner = displays ?: return false
        return try {
            val visual = frame() ?: return false
            val view = showing.getOrPut(target) { View(PacketDisplayScene(owner)) }
            view.scene.apply(visual)
            view.expiry?.cancel()
            view.expiry = tasks.runLater(duration) { hide(target) }
            if (view.expiry == null) hide(target)
            view.expiry != null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            // A disabled item provider or a closing renderer must not replay or undo a watering action.
            hide(target)
            false
        }
    }

    private fun hide(target: Target) {
        val view = showing.remove(target) ?: return
        view.expiry?.cancel()
        view.scene.close()
    }

    private companion object {
        val LABEL = SceneDisplayStyle(billboard = Display.Billboard.CENTER, brightness = Display.Brightness(15, 15))
        val TEXT = SceneTextStyle(background = Color.fromARGB(0))
        val SPRAY = SceneDisplayStyle(viewRange = .5f)
    }
}

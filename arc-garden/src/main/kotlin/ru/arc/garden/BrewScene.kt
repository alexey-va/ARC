package ru.arc.garden

import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.block.BlockFace
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene

/** The public kitchen is packet-only. The service owns visibility and the four-tick clock. */
internal class BrewScene(
    displays: PaperPacketDisplays,
    base: Location,
    private val station: BrewStation,
) : AutoCloseable {
    private val base = base.clone()
    private val scene = PacketDisplayScene<String>(displays)
    private var layout: BrewSceneLayout? = null
    private var lastHit: Long? = null
    private var lastSteam: Long? = null
    private var tapOpen = false
    private var closed = false

    fun update(
        neighbors: Set<BlockFace>, recipe: BrewRecipe?, progress: Double, cue: Boolean, dish: BrewDishView? = null,
        fittings: KitchenFittings = KitchenFittings(), flowing: Boolean = false, turn: WallReturn? = null,
    ) {
        if (closed) return
        val old = layout
        val fraction = dish?.progress ?: progress
        val ready = (recipe != null || dish != null) && fraction >= 1.0
        // The moving kitchen target is a private overlay. It never invalidates public furniture or its models.
        val same = old != null && old.fittings == fittings && old.turn == turn &&
            old.recipe == recipe && old.ready == ready && old.neighbors == neighbors &&
            old.dish?.products == dish?.products && old.dish?.recipe == dish?.recipe &&
            old.dish?.let { it.progress < 0 } == dish?.let { it.progress < 0 }
        // Idle equipment and an uncollected bottle cost no recurring geometry or item lookups.
        if (same && !old.running && tapOpen == flowing && scene.isValid()) {
            if (flowing) splash(old)
            return
        }
        val next = if (same) old else BrewSceneLayout(base, station, neighbors, recipe, ready, dish, fittings, turn)
        if (old?.recipe != recipe || old?.dish?.recipe != dish?.recipe) lastHit = null
        val tick = base.world.gameTime
        scene.apply(next.frame(fraction, tick, cue, lastHit?.let { tick - it }, flowing))
        layout = next
        tapOpen = flowing
        if (flowing) splash(next)
        if (ready && old?.running == true && old.recipe == recipe && old.dish?.recipe == dish?.recipe) {
            val at = next.outlet()
            at.world.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.BLOCKS, .55f, 1.45f)
            at.world.spawnParticle(Particle.WAX_ON, at, 5, .08, .08, .08, .015)
        }
        if (!next.running || lastSteam?.let { tick - it < 16 } == true) return
        lastSteam = tick
        val vent = next.vent()
        when (station) {
            BrewStation.KETTLE, BrewStation.STILL, BrewStation.HOB ->
                vent.world.spawnParticle(Particle.WHITE_SMOKE, vent, 1, .035, .02, .035, .009)
            BrewStation.GRILL -> vent.world.spawnParticle(Particle.SMOKE, vent, 1, .085, .015, .07, .008)
            BrewStation.PREP, BrewStation.COUNTER -> Unit
            BrewStation.VAT -> vent.world.spawnParticle(Particle.BUBBLE_POP, vent, 2, .035, .02, .035, .01)
            BrewStation.CASK -> vent.world.spawnParticle(Particle.FALLING_NECTAR, vent, 1, .0, .0, .0, .0)
        }
    }

    private fun splash(sink: BrewSceneLayout) {
        val at = sink.basin()
        at.world.spawnParticle(Particle.SPLASH, at, 3, .035, .012, .035, .018)
    }

    /** Called only for an accepted action. The service remains the sole owner of recipe progress. */
    fun accent() {
        if (closed) return
        val machine = layout ?: return
        lastHit = base.world.gameTime
        val at = machine.accentPoint()
        at.world.spawnParticle(Particle.WAX_ON, at, 5, .055, .055, .055, .025)
        val sound = when (station) {
            BrewStation.KETTLE, BrewStation.HOB -> Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP
            BrewStation.GRILL -> Sound.BLOCK_FIRE_EXTINGUISH
            BrewStation.PREP, BrewStation.COUNTER -> Sound.BLOCK_WOOD_HIT
            BrewStation.VAT -> Sound.BLOCK_BREWING_STAND_BREW
            BrewStation.STILL -> Sound.BLOCK_COPPER_BULB_TURN_ON
            BrewStation.CASK -> Sound.BLOCK_BARREL_CLOSE
        }
        at.world.playSound(at, sound, SoundCategory.BLOCKS, .55f, 1.35f)
    }

    override fun close() {
        if (closed) return
        closed = true
        layout = null
        scene.close()
    }
}

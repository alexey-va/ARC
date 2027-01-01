package ru.arc.garden

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Display
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.PotionMeta
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import kotlin.math.PI
import kotlin.math.sin

/** The joinery, fittings and item templates survive between animation frames. */
internal class BrewSceneLayout(
    base: Location,
    private val station: BrewStation,
    neighbors: Set<BlockFace>,
    val recipe: BrewRecipe?,
    val ready: Boolean,
    val dish: BrewDishView? = null,
    val fittings: KitchenFittings = KitchenFittings(),
    val turn: WallReturn? = null,
    produce: (String) -> ItemStack? = KitchenFood::example,
    model: (String) -> ItemStack? = ::kitchenModel,
) {
    val neighbors = neighbors.toSet()
    private val painter = BrewSceneBuilder(base, station, this.neighbors, recipe, ready, dish, produce, model)
    val running = painter.running
    private val worktop = station.kitchen != null || station == BrewStation.COUNTER
    private val fixed = buildList<ScenePart<String>> {
        painter.draw(this) {
            cabinet()
            when {
                fittings.sink -> sink()
                worktop -> worktop()
                else -> equipment()
            }
            if (fittings.wall != KitchenWall.NONE) {
                wallUnit(fittings.wall)
                if (turn != null) wallReturn(turn.side, turn.board)
            }
            if (ready && recipe != null && recipe.stages.last() == station) {
                val drink = ItemStack(Material.POTION)
                drink.editMeta(PotionMeta::class.java) { it.color = Color.fromRGB(recipe.color) }
                block("saucer", Material.CUT_COPPER, .285f, 1.098f, .412f, .261f, .036f, .158f, style = LIT)
                item("bottle", drink, .285f, 1.315f, .412f, .413f, .413f, .413f,
                    style = HOT.copy(billboard = Display.Billboard.VERTICAL))
            }
        }
    }

    fun frame(progress: Double, tick: Long, cue: Boolean, sinceHit: Long?, flowing: Boolean = false): SceneFrame<String> {
        val fraction = progress.coerceIn(0.0, 1.0).toFloat()
        val impulse = if (sinceHit != null && sinceHit in 0..15L) sin(PI * sinceHit / 16).toFloat() else 0f
        val parts = buildList {
            addAll(fixed)
            painter.draw(this, tick, fraction, impulse) {
                if (fittings.sink) {
                    if (flowing) sinkFlow()
                } else if (worktop) {
                    worktopFrame()
                } else {
                    process()
                    if (running && cue) text("cue", GardenWaterCan.RMB, 0f, 1.72f, .465f, .47f)
                }
            }
        }
        return SceneFrame(parts, PUBLIC, teleportTicks = 4)
    }

    fun accentPoint(): Location = with(painter) {
        when (station) {
            BrewStation.KETTLE -> at(0f, 1.61f, .1f)
            BrewStation.VAT -> at(0f, 1.65f, .02f)
            BrewStation.STILL -> at(-.155f, 1.405f, .289f)
            BrewStation.CASK -> at(0f, 1.531f, .365f)
            BrewStation.HOB -> at(0f, 1.675f, .285f)
            BrewStation.GRILL -> at(0f, 1.395f, .32f)
            BrewStation.PREP -> at(0f, 1.29f, .30f)
            BrewStation.COUNTER -> at(0f, 1.18f, .1f)
        }
    }

    fun outlet() = if (dish == null) painter.at(.285f, 1.315f, .412f) else accentPoint()

    fun basin() = painter.at(.105f, 1.23f, .09f)

    fun vent(): Location = with(painter) {
        when (station) {
            BrewStation.KETTLE -> at(-.06f, 1.63f, .09f)
            BrewStation.VAT -> at(0f, 1.685f, 0f)
            BrewStation.STILL -> at(-.165f, 1.89f, -.06f)
            BrewStation.CASK -> at(0f, 1.326f, .405f)
            BrewStation.HOB -> at(0f, 1.64f, -.07f)
            BrewStation.GRILL -> at(0f, 1.275f, -.05f)
            BrewStation.PREP, BrewStation.COUNTER -> at(0f, 1.142f, .05f)
        }
    }

    private companion object {
        val PUBLIC = SceneAudience.Public()
    }
}

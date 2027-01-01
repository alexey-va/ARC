package ru.arc.garden

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class BrewBuzzCue { SIP, DRIFT, JUMP, BOW }

/** A two-second apparition stays where the viewer saw it. Turning away always leaves the view clear. */
internal class BrewBuzzMirage(
    displays: PaperPacketDisplays?,
    private val player: Player,
    private val drink: BrewDrink,
    private val stage: BrewBuzzStage,
    private val cue: BrewBuzzCue,
    private val born: Long,
    left: Boolean,
) : AutoCloseable {
    private var scene = displays?.let { PacketDisplayScene<Int>(it) }
    private val eye = player.eyeLocation
    private val forward = eye.direction
    private val yaw = Math.toRadians(eye.yaw.toDouble())
    private val across = Vector(cos(yaw), .0, sin(yaw))
    private val up = forward.clone().crossProduct(across)
    private val side = if (left) 1.0 else -1.0
    private val anchors = List(if (stage >= BrewBuzzStage.DREAM) 2 else 1) { index ->
        eye.clone().add(forward.clone().multiply(2.15))
            .add(across.clone().multiply(if (index == 0) side * .98 else -side * 1.07))
    }
    private val tint = Color.fromRGB(drink.recipe.color)
    private val accent = if (drink.quality >= 8) Color.fromRGB(0xffdf8b) else tint.mixColors(Color.WHITE)
    private val item = if (scene == null) null else ItemStack(symbol(drink.recipe))
    private var lastFrame = -1

    init {
        if (cue != BrewBuzzCue.DRIFT) {
            val sound = when (cue) {
                BrewBuzzCue.BOW -> Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP
                BrewBuzzCue.JUMP -> Sound.BLOCK_AMETHYST_CLUSTER_HIT
                else -> when (drink.recipe) {
                    BrewRecipe.WHEATBEER, BrewRecipe.BEER, BrewRecipe.DARKBEER,
                    BrewRecipe.MEAD, BrewRecipe.AP_MEAD -> Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP
                    BrewRecipe.RUM, BrewRecipe.ISLAND -> Sound.ITEM_BOTTLE_FILL
                    else -> Sound.BLOCK_AMETHYST_BLOCK_CHIME
                }
            }
            player.playSound(eye, sound, SoundCategory.PLAYERS, if (cue == BrewBuzzCue.SIP) .38f else .19f,
                .94f + drink.quality * .035f)
        }
        advance(born)
    }

    fun advance(now: Long): Boolean {
        val age = now - born
        if (age !in 0L until 2_250L || player.world !== eye.world || player.eyeLocation.distanceSquared(eye) > 16.0) return false
        val frame = (age / 250).toInt()
        if (frame == lastFrame) return true
        lastFrame = frame
        val t = frame / 8.0
        scene?.let { renderer ->
            try {
                renderer.apply(frame(t))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                // A renderer closing during the toast must not abort the drink or its expiry.
                close()
            }
        }
        if (frame < 8) {
            for (index in anchors.indices) {
                val count = if (stage == BrewBuzzStage.STARS || scene == null) 4 else if (stage >= BrewBuzzStage.MERRY) 3 else 2
                repeat(count) { spoke ->
                    val phase = 2 * PI * spoke / count
                    val from = spark(index, t, phase)
                    val to = spark(index, t + .125, phase)
                    val color = if (spoke % 2 == 0) tint else accent
                    player.spawnParticle(Particle.TRAIL, from, 1, .0, .0, .0, .0, Particle.Trail(to, color, 7))
                }
            }
        }
        return true
    }

    private fun lift(index: Int, t: Double): Double {
        val arc = sin(PI * t)
        val rise = when (cue) {
            BrewBuzzCue.JUMP -> .53 * arc - .08
            BrewBuzzCue.BOW -> .06 - .48 * arc
            else -> .56 * (t - .5)
        }
        return if (index == 0) rise else .12 - .65 * rise
    }

    private fun spark(index: Int, t: Double, phase: Double): Location {
        val angle = phase + 2 * PI * t * if (index == 0) side else -side
        val radius = (.14 + .22 * sin(PI * t)) * (1.0 + .14 * cos(5 * angle))
        return anchors[index].clone().add(across.clone().multiply(radius * cos(angle)))
            .add(up.clone().multiply(lift(index, t) + radius * sin(angle)))
    }

    private fun frame(t: Double): SceneFrame<Int> {
        val parts = anchors.mapIndexed { index, anchor ->
            val bloom = sin(PI * t)
            val size = (.04 + bloom * (if (index == 0) .45 else .28)).toFloat()
            val tilt = (side * (if (index == 0) 1 else -1) * .32 * cos(PI * t)).toFloat()
            val pose = ScenePose(anchor, Transformation(Vector3f(.0f, lift(index, t).toFloat(), .0f),
                Quaternionf().rotateZ(tilt), Vector3f(size), Quaternionf()))
            ScenePart.Item(index, pose, STYLE, checkNotNull(item), ItemDisplay.ItemDisplayTransform.NONE)
        }
        return SceneFrame(parts, SceneAudience.Private(player.uniqueId))
    }

    override fun close() {
        scene?.close()
        scene = null
    }

    companion object {
        private val STYLE = SceneDisplayStyle(billboard = Display.Billboard.CENTER,
            brightness = Display.Brightness(15, 15), interpolationDuration = 5, viewRange = .2f)

        fun clearHead(player: Player) {
            val at = player.eyeLocation
            player.playSound(at, Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP, SoundCategory.PLAYERS, .25f, 1.48f)
            val yaw = Math.toRadians(at.yaw.toDouble())
            val start = at.clone().add(at.direction.multiply(1.7)).subtract(.0, .42, .0)
            for (sign in listOf(-1.0, 1.0)) {
                val from = start.clone().add(.58 * sign * cos(yaw), .0, .58 * sign * sin(yaw))
                val to = from.clone().add(.32 * sign * cos(yaw), .45, .32 * sign * sin(yaw))
                player.spawnParticle(Particle.TRAIL, from, 1, .0, .0, .0, .0, Particle.Trail(to, Color.AQUA, 10))
            }
        }

        fun symbol(recipe: BrewRecipe): Material = when (recipe) {
            BrewRecipe.WHEATBEER, BrewRecipe.BEER, BrewRecipe.WHISKEY -> Material.WHEAT
            BrewRecipe.DARKBEER, BrewRecipe.COFFEE, BrewRecipe.HOT_CHOC -> Material.COCOA_BEANS
            BrewRecipe.MEAD -> Material.HONEYCOMB
            BrewRecipe.AP_MEAD -> Material.GOLDEN_APPLE
            BrewRecipe.CIDRE, BrewRecipe.APPLE_LIQUOR -> Material.APPLE
            BrewRecipe.WINE, BrewRecipe.BRAMBLE -> Material.SWEET_BERRIES
            BrewRecipe.CHERRY -> Material.PINK_PETALS
            BrewRecipe.RUM -> Material.OAK_BOAT
            BrewRecipe.ISLAND -> Material.PUFFERFISH
            BrewRecipe.VODKA, BrewRecipe.ICED_COFFEE -> Material.SNOWBALL
            BrewRecipe.G_VODKA -> Material.GOLD_NUGGET
            BrewRecipe.SHROOM_VODKA -> Material.RED_MUSHROOM
            BrewRecipe.GIN -> Material.CORNFLOWER
            BrewRecipe.TEQUILA -> Material.CACTUS_FLOWER
            BrewRecipe.ABSINTHE -> Material.FERN
            BrewRecipe.GR_ABSINTHE -> Material.EMERALD
            BrewRecipe.EGGNOG -> Material.BLUE_EGG
            BrewRecipe.FIRE_WHISKEY -> Material.BLAZE_POWDER
            BrewRecipe.POTATO_SOUP -> Material.POTATO
        }
    }
}

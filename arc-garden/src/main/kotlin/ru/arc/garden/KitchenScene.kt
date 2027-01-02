package ru.arc.garden

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.util.UUID
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/** Public food and a cook-only cue share the kitchen's five-tick clock. */
internal class KitchenScene(
    private val displays: PaperPacketDisplays,
    private val root: KitchenRoot,
    private val station: KitchenStation,
) : AutoCloseable {
    constructor(displays: PaperPacketDisplays, entity: Entity, station: KitchenStation) :
        this(displays, KitchenFurniture(entity), station)

    private val scene = PacketDisplayScene<String>(displays)
    private var cue: PacketDisplayScene<String>? = null
    private var marked: KitchenBeat? = null
    private var cooking: KitchenRecipe? = null
    private var served: KitchenRecipe? = null
    private var servedAt: Location? = null
    private var lastAccent: Long? = null
    private var lastSteam: Long? = null
    private var closed = false

    fun mark(player: Player, beat: KitchenBeat) {
        if (closed || !root.isValid) return
        val origin = root.location
        val layout = KitchenLayout(origin, station, root is KitchenWorktop)
        if (marked != beat) {
            val point = layout.target(beat)
            if (!GardenAccess.allowed(player, point) || !kitchenClear(player.eyeLocation, point)) return clearMark()
            player.playSound(origin, Sound.BLOCK_NOTE_BLOCK_HAT, .45f, if (beat == KitchenBeat.FIRST) 1.1f else 1.5f)
            player.sendActionBar(GardenWaterCan.RMB.append(Component.text(
                " Пустой рукой по ромбу · ${station.action}", TextColor.color(0xffdb87),
            )))
        }
        val layer = cue ?: PacketDisplayScene<String>(displays).also { cue = it }
        layer.apply(layout.cue(player.uniqueId, beat, origin.world.gameTime))
        marked = beat
    }

    fun target(beat: KitchenBeat) = if (marked == beat && cue?.isValid() == true)
        KitchenLayout(root.location, station, root is KitchenWorktop).target(beat) else null

    fun clearMark() {
        cue?.close()
        cue = null
        marked = null
    }

    fun update(ingredients: List<ItemStack>, recipe: KitchenRecipe?, progress: Double, stirred: Boolean) {
        if (closed) return
        if (!root.isValid) return close()
        val origin = root.location
        val ready = recipe?.takeIf { progress >= 1.0 }
        // A ready tray or meal can stay on a loaded station for hours. Don't keep rebuilding its displays.
        if (ready != null && ready == served && origin == servedAt && scene.isValid()) return
        val layout = KitchenLayout(origin, station)
        val tick = origin.world.gameTime
        val since = lastAccent?.let { tick - it }
        scene.apply(layout.frame(ingredients, recipe, progress, stirred, tick, since))
        val active = recipe != null && progress >= 0.0 && ready == null
        if (ready != null && cooking == ready) {
            val at = layout.contact()
            at.world.playSound(at, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.BLOCKS, .48f, 1.58f)
            at.world.spawnParticle(Particle.HAPPY_VILLAGER, at, 5, .15, .10, .15, .0)
        }
        cooking = if (active) recipe else null
        served = ready
        servedAt = if (ready != null) origin else null
        if (!active || station == KitchenStation.TABLE) return
        if (lastSteam?.let { tick - it < 10 } == true) return
        lastSteam = tick
        val at = layout.contact()
        at.world.spawnParticle(if (station == KitchenStation.POT) Particle.WHITE_SMOKE else Particle.SMOKE,
            at, 1, .10, .025, .06, .012)
        if (station == KitchenStation.POT) {
            at.world.spawnParticle(Particle.SMALL_FLAME, origin.clone().add(.0, .22, .0), 1, .11, .03, .10, .003)
        }
    }

    fun accent() {
        if (closed || !root.isValid) return
        val layout = KitchenLayout(root.location, station)
        val at = layout.contact()
        val world = at.world
        lastAccent = world.gameTime
        val sound = when (station) {
            KitchenStation.POT -> {
                world.spawnParticle(Particle.SPLASH, at, 7, .12, .02, .12, .02)
                Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP
            }
            KitchenStation.GRILL -> {
                world.spawnParticle(Particle.SMALL_FLAME, at, 5, .24, .025, .04, .015)
                Sound.BLOCK_FIRE_EXTINGUISH
            }
            KitchenStation.TABLE -> {
                world.spawnParticle(Particle.COMPOSTER, at, 4, .18, .04, .10, .0)
                Sound.BLOCK_WOOD_HIT
            }
        }
        world.playSound(at, sound, SoundCategory.BLOCKS, .42f, 1.3f)
    }

    override fun close() {
        if (closed) return
        closed = true
        clearMark()
        scene.close()
    }
}

/** Coordinates are measured above the centred furniture entity, including its legacy HEAD transform. */
internal class KitchenLayout(
    private val origin: Location, private val station: KitchenStation, private val builtIn: Boolean = false,
) {
    private val yaw = Math.toRadians(origin.yaw.toDouble())
    private val right = cos(yaw)
    private val forward = sin(yaw)

    private fun at(x: Double, y: Double, z: Double) = Location(
        origin.world, origin.x + right * x - forward * z, origin.y + y, origin.z + forward * x + right * z,
    )

    fun contact() = when (station) {
        KitchenStation.POT -> at(0.0, 1.48, .0)
        KitchenStation.GRILL -> at(.0, 1.06, -.48)
        KitchenStation.TABLE -> at(.0, 1.09, .0)
    }

    // Keep both centres inside the temporary interaction box at every placement yaw.
    fun target(beat: KitchenBeat) = if (builtIn) when (station) {
        KitchenStation.POT -> at(.195 * beat.side, 1.675, .285)
        KitchenStation.GRILL -> at(.245 * beat.side, 1.395, .32)
        KitchenStation.TABLE -> at(.26 * beat.side, 1.29, .30)
    } else when (station) {
        KitchenStation.POT -> at(.205 * beat.side, 1.54, -.27)
        KitchenStation.GRILL -> at(.26 * beat.side, 1.255, -.49)
        KitchenStation.TABLE -> at(.30 * beat.side, 1.15, -.24)
    }

    fun cue(chef: UUID, beat: KitchenBeat, tick: Long): SceneFrame<String> {
        val point = target(beat)
        val pulse = 1f + .10f * sin(tick * PI / 10).toFloat()
        // Nested face-on diamonds share one centre. Depth, rather than glow, keeps the cue behind walls.
        fun diamond(key: String, material: Material, size: Float, depth: Float): ScenePart.Block<String> {
            val rotation = Quaternionf().rotateZ((PI / 4).toFloat())
            val scale = Vector3f(size * pulse, size * pulse, depth)
            val shift = rotation.transform(Vector3f(scale).mul(-.5f))
            val pose = ScenePose(point, Transformation(shift, rotation, scale, Quaternionf()))
            return ScenePart.Block(key, pose, LABEL, material.createBlockData())
        }
        return SceneFrame(listOf(
            diamond("edge", Material.BROWN_TERRACOTTA, .182f, .012f),
            diamond("gold", Material.GOLD_BLOCK, .151f, .024f),
            diamond("light", Material.OCHRE_FROGLIGHT, .082f, .036f),
        ), SceneAudience.Private(chef))
    }

    fun frame(
        ingredients: List<ItemStack>, recipe: KitchenRecipe?, progress: Double, stirred: Boolean,
        tick: Long, sinceAccent: Long?,
    ): SceneFrame<String> {
        val active = recipe != null && progress >= 0.0
        val ready = active && progress >= 1.0
        val transfer = ready && station != recipe.stages.last()
        val parts = mutableListOf<ScenePart<String>>()
        if (ingredients.isEmpty() && !active) return SceneFrame(parts, PUBLIC)
        val time = if (active && !ready) tick else 0L
        val turn = if (sinceAccent != null && sinceAccent in 0L..19L) sinceAccent / 20.0 else .0
        val toss = sin(PI * turn)
        fun item(key: String, stack: ItemStack, x: Double, y: Double, z: Double, size: Float, pitch: Double = .0) {
            val rotation = Quaternionf().rotateX(pitch.toFloat())
            val style = if (station == KitchenStation.TABLE && !ready) {
                rotation.premul(Quaternionf().rotateY(-yaw.toFloat()))
                FIXED
            } else UPRIGHT
            val pose = ScenePose(at(x, y, z), Transformation(Vector3f(), rotation, Vector3f(size), Quaternionf()))
            parts += ScenePart.Item(key, pose, style, stack, ItemDisplay.ItemDisplayTransform.NONE)
        }
        fun block(key: String, material: Material, x: Double, y: Double, z: Double, w: Float, h: Float, d: Float,
                  style: SceneDisplayStyle = FIXED) {
            // A block display starts at its lower corner. Keep its centre on the same local axes as the food.
            val rotation = Quaternionf().rotateY(-yaw.toFloat())
            val scale = Vector3f(w, h, d)
            val offset = rotation.transform(Vector3f(scale).mul(-.5f))
            val pose = ScenePose(at(x, y, z), Transformation(offset, rotation, scale, Quaternionf()))
            parts += ScenePart.Block(key, pose, style, material.createBlockData())
        }

        val food = if (ready) emptyList() else ingredients
        val middle = (food.size - 1) / 2.0
        when (station) {
            KitchenStation.POT -> {
                // A virtual lit campfire fits between the stones and the pot bottom at .37.
                // The client animates its coals and flames without fire, damage or block changes.
                if (active && !ready) block("hearth", Material.CAMPFIRE, -.01, .18, .0, .61f, .35f, .61f, HOT)
                // Inner rim ±.244 at 1.426, underside of the suspension bar at 1.751.
                block("broth", recipe.broth, -.01, 1.36, .0, .47f, .06f, .47f)
                food.forEachIndexed { i, stack ->
                    val angle = 2 * PI * i / food.size + time * .055 + toss * .7
                    val radius = if (food.size == 1) .0 else .14
                    val lift = if (food.size == 4) .015 - .036 * sin(angle) else .0
                    item("food-$i", stack, -.01 + radius * cos(angle),
                        1.49 + lift + .019 * sin(2 * angle) + .08 * toss, radius * sin(angle),
                        if (food.size == 4) .185f else .225f)
                }
                // Offset the bowl from the vertical hanger when viewed straight on.
                if (ready && !transfer) item("dish", KitchenFood.serve(recipe), .09, 1.575, .0, .36f)
            }
            KitchenStation.GRILL -> {
                // The permanent spit fills the middle. IA yaw faces away from the placing player. Use the near rail.
                food.forEachIndexed { i, stack ->
                    val spacing = if (food.size == 4) .35 else .44
                    item("food-$i", stack, (i - middle) * spacing, 1.13 + .28 * toss, -.48 - .13 * toss,
                        .33f, .22 + 2 * PI * turn)
                }
                if (ready && !transfer) item("dish", KitchenFood.serve(recipe), .0, 1.27, -.49, .56f)
            }
            KitchenStation.TABLE -> {
                // The table ends at .959. Food lies on a raised cutting board up to the final plating.
                if (ready && !transfer) {
                    block("plate", Material.SMOOTH_QUARTZ, .0, .983, .0, .77f, .048f, .61f)
                    item("dish", KitchenFood.serve(recipe), .0, 1.26, .0, .52f)
                } else if (!ready) {
                    block("board", Material.BIRCH_PLANKS, .0, .991, .0, 1.30f, .064f, .73f)
                    val spacing = if (food.size == 4) .315 else .4
                    food.forEachIndexed { i, stack ->
                        item("food-$i", stack, (i - middle) * spacing, 1.04 + .055 * toss, .0,
                            if (food.size == 4) .31f else .39f, -PI / 2)
                    }
                    val lift = if (active) .08 * (1 - cos(time * PI / 7.5)) else .0
                    val cut = if (active) spacing * middle * sin(time * .08) else .58
                    block("blade", Material.IRON_BLOCK, cut, 1.083 + lift, .0, .035f, .12f, .38f)
                    block("grip", Material.DARK_OAK_PLANKS, cut, 1.11 + lift, .31, .06f, .065f, .25f)
                }
            }
        }
        if (transfer) {
            val anchor = when (station) {
                KitchenStation.POT -> at(-.01, 1.426, .0)
                KitchenStation.GRILL -> at(.0, .987, -.49)
                KitchenStation.TABLE -> at(.0, .959, .0)
            }
            parts.kitchenTray(anchor, (PI - yaw).toFloat(), ingredients, FIXED)
        }
        if (active) {
            val y = when (station) {
                KitchenStation.POT -> 2.22
                KitchenStation.GRILL -> 2.38
                KitchenStation.TABLE -> 1.67
            }
            val seconds = ceil((1.0 - progress) * station.seconds - 1e-8).toInt().coerceAtLeast(1)
            val state = when {
                transfer -> "${recipe.stages.indexOf(station) + 1}/${recipe.stages.size}"
                ready -> "Готово"
                else -> "$seconds с"
            }
            val action = when {
                transfer -> "На поднос"
                ready -> if (station == KitchenStation.POT) "Миска" else "Забрать"
                !stirred && progress in 0.30..0.80 -> station.action
                else -> null
            }
            var label = Component.text(recipe.title, TextColor.color(0xffefd2))
                .append(Component.text("  $state", TextColor.color(if (ready || stirred) 0x9dea93 else 0xffc15a)))
            if (action != null) label = label.append(Component.text("  ")).append(GardenWaterCan.RMB)
                .append(Component.text(" $action", TextColor.color(0xffdb87)))
            val pose = ScenePose(at(.0, y, .0), Transformation(Vector3f(), Quaternionf(), Vector3f(.56f), Quaternionf()))
            parts += ScenePart.Text("status", pose, LABEL, label, TEXT)
        }
        return SceneFrame(parts, PUBLIC, teleportTicks = 5)
    }

    private companion object {
        val PUBLIC = SceneAudience.Public()
        val FIXED = SceneDisplayStyle(viewRange = .36f, interpolationDuration = 5)
        val HOT = FIXED.copy(brightness = Display.Brightness(15, 15))
        val UPRIGHT = FIXED.copy(billboard = Display.Billboard.VERTICAL, brightness = Display.Brightness(13, 13))
        val LABEL = FIXED.copy(billboard = Display.Billboard.CENTER, brightness = Display.Brightness(15, 15))
        val TEXT = SceneTextStyle(lineWidth = 320, background = Color.fromARGB(120, 27, 21, 17), shadowed = true)
    }
}

/** Match the fixed centre of the pulsing diamond, with a small allowance for the crosshair. */
internal fun kitchenOnTarget(eye: Location, centre: Location, reach: Double): Boolean {
    if (eye.world !== centre.world || !reach.isFinite() || reach <= .0) return false
    val offset = centre.toVector().subtract(eye.toVector())
    val depth = eye.direction.dot(offset)
    return depth > .0 && depth <= reach && offset.lengthSquared() - depth * depth <= .155 * .155
}

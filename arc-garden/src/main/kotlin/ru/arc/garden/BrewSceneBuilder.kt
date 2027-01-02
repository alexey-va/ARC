package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.DyeColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

internal fun kitchenModel(id: String): ItemStack? = CustomStack.getInstance(id)?.itemStack

/** Coordinates are centred on the floor, with +Z towards the cook and the work surface at 1.08. */
internal class BrewSceneBuilder(
    base: Location,
    val station: BrewStation,
    private val neighbors: Set<BlockFace>,
    val recipe: BrewRecipe?,
    val ready: Boolean,
    val dish: BrewDishView? = null,
    private val produce: (String) -> ItemStack? = KitchenFood::example,
    private val model: (String) -> ItemStack? = ::kitchenModel,
) {
    val running = !ready && (recipe != null || (dish != null && dish.progress >= 0.0))
    val colorMaterial = recipe?.let { liquidMaterial(Color.fromRGB(it.color)) }
    val FIXED = SceneDisplayStyle(viewRange = .36f, interpolationDuration = 4)
    private val cabinetLight = FIXED.copy(brightness = Display.Brightness(10, 10))
    val LIT = FIXED.copy(brightness = Display.Brightness(12, 12))
    val HOT = FIXED.copy(brightness = Display.Brightness(15, 15))
    var tick = 0L
        private set
    var fraction = 0f
        private set
    var impulse = 0f
        private set

    private val front = cardinal[Math.floorMod((base.yaw / 90f).roundToInt(), cardinal.size)]
    private val origin = base.clone().apply { yaw = 0f; pitch = 0f }
    private val yaw = atan2(front.modX.toDouble(), front.modZ.toDouble()).toFloat()
    private val blocks = EnumMap<Material, BlockData>(Material::class.java)
    private val ingredients = mutableMapOf<String, ItemStack?>()
    private val models = mutableMapOf<String, ItemStack?>()
    private lateinit var parts: MutableList<ScenePart<String>>

    fun draw(
        output: MutableList<ScenePart<String>>, tick: Long = 0, fraction: Float = 0f, impulse: Float = 0f,
        paint: BrewSceneBuilder.() -> Unit,
    ) {
        this.tick = tick
        this.fraction = fraction
        this.impulse = impulse
        parts = output
        paint()
    }

    /** Neighbours arrive in world coordinates. Rotate only the local test, never the supplied face set. */
    fun linked(side: BlockFace): Boolean {
        val x = front.modZ * side.modX + front.modX * side.modZ
        val z = front.modZ * side.modZ - front.modX * side.modX
        return neighbors.any { it.modX == x && it.modZ == z }
    }

    fun at(x: Float, y: Float, z: Float): Location = origin.clone().add(
        (front.modZ * x + front.modX * z).toDouble(), y.toDouble(), (front.modZ * z - front.modX * x).toDouble(),
    )

    fun custom(id: String): ItemStack? {
        if (id !in models) models[id] = model(id)
        return models[id]
    }

    fun ingredient(id: String): ItemStack? {
        if (id !in ingredients) ingredients[id] = produce(id)
        return ingredients[id]
    }

    fun serving(recipe: KitchenRecipe): ItemStack = KitchenFood.serve(recipe)

    fun tray(products: List<String>, y: Float, z: Float) =
        parts.kitchenTray(at(0f, y, z), yaw, products.mapNotNull(::ingredient), LIT)

    fun block(
        key: String, material: Material, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float,
        rotation: Quaternionf = Quaternionf(), style: SceneDisplayStyle = FIXED,
    ) {
        val q = Quaternionf().rotateY(yaw).mul(rotation)
        val scale = Vector3f(w, h, d)
        val offset = q.transform(Vector3f(scale).mul(-.5f))
        val pose = ScenePose(at(x, y, z), Transformation(offset, q, scale, Quaternionf()))
        // The client samples light at the display centre. Inside the opaque support it always reads zero.
        val embedded = y < 1f && abs(x) < .5f && abs(z) < .5f
        val lighting = if (embedded && style == FIXED) cabinetLight else style
        parts.add(ScenePart.Block(key, pose, lighting, blocks.getOrPut(material) { material.createBlockData() }))
    }

    fun item(
        key: String, stack: ItemStack, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float,
        rotation: Quaternionf = Quaternionf(), style: SceneDisplayStyle = FIXED,
    ) {
        val q = if (style.billboard == Display.Billboard.FIXED) Quaternionf().rotateY(yaw).mul(rotation) else rotation
        val pose = ScenePose(at(x, y, z), Transformation(Vector3f(), q, Vector3f(w, h, d), Quaternionf()))
        parts.add(ScenePart.Item(key, pose, style, stack, ItemDisplay.ItemDisplayTransform.NONE))
    }

    fun text(key: String, text: Component, x: Float, y: Float, z: Float, scale: Float) {
        val pose = ScenePose(at(x, y, z), Transformation(Vector3f(), Quaternionf(), Vector3f(scale), Quaternionf()))
        parts.add(ScenePart.Text(key, pose, HOT.copy(billboard = Display.Billboard.CENTER), text, label))
    }

    private companion object {
        val cardinal = listOf(BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH, BlockFace.EAST)
        fun liquidMaterial(target: Color): Material {
            fun square(n: Int) = n * n
            val closest = DyeColor.entries.minBy {
                val color = it.color
                square(target.red - color.red) + square(target.green - color.green) + square(target.blue - color.blue)
            }
            return Material.valueOf("${closest.name}_CONCRETE")
        }

        val label = SceneTextStyle(background = Color.fromARGB(0))
    }
}

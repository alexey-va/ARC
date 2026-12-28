package ru.arc.board.signing

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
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
import ru.arc.paper.menu.DialogHeading

/** No server entities, hitboxes, maps, inventory writes or public scene observation. */
internal class ParchmentDisplay(
    displays: PaperPacketDisplays,
    player: Player,
    private val page: ContractParchment,
    val placement: ParchmentPlacement,
    invitation: Boolean = false,
) : AutoCloseable {
    private val scene = PacketDisplayScene<String>(displays)
    private val audience = SceneAudience.Private(player.uniqueId)
    val anchor = placement.anchor(player.world)
    private val layout = ParchmentLayout(anchor, placement.pixel.toFloat(), invitation)
    private val staticParts = page.body.map(layout::part)
    private var lastPhase: SigningPhase? = null
    private var lastTick = -1

    fun valid() = scene.isValid() && scene.entityId("target") != null

    fun showInvitation() = scene.apply(SceneFrame(staticParts + page.invitation().map(layout::part), audience))

    fun render(phase: SigningPhase, ticks: Int = 0) {
        if (lastPhase == phase && lastTick == ticks) return
        val moving = page.controls(phase, ticks).map(layout::part)
        scene.apply(SceneFrame(staticParts + moving, audience))
        lastPhase = phase
        lastTick = ticks
    }

    override fun close() = scene.close()
}

/** Build the same poses and styled components for the private scene and the client preview. */
internal class ParchmentLayout(private val at: Location, private val pixel: Float, invitation: Boolean = false) {
    private val light = SceneDisplayStyle(brightness = Display.Brightness(15, 15),
        viewRange = if (invitation) INVITATION_RANGE / 64f else 0.1f)
    // The backing and both rolls form one continuous outline. The printed terms never glow.
    private val edge = if (invitation) light.copy(glowing = true, glowColor = Color.fromRGB(0xFFD66E)) else light
    private val transparent = SceneTextStyle(lineWidth = 1024, background = Color.fromARGB(0))

    fun part(part: ParchmentPart): ScenePart<String> {
        fun pose(size: Vector3f, offset: Vector3f = Vector3f(), spin: Quaternionf = Quaternionf()): ScenePose {
            val pos = Vector3f(part.x.toFloat(), -part.y.toFloat(), part.z.toFloat()).mul(pixel)
            pos.add(spin.transform(offset))
            return ScenePose(at, Transformation(pos, spin, size, Quaternionf()))
        }
        return when (part) {
            is ParchmentPart.Roller -> {
                val size = Vector3f(part.w.toFloat(), part.h.toFloat(), part.d.toFloat()).mul(pixel)
                ScenePart.Block(part.key, pose(size, Vector3f(size).mul(-.5f)), edge, Material.valueOf(part.material).createBlockData())
            }
            is ParchmentPart.Strip -> {
                // In the native renderer a single space has a 5 by 10 background offset by half a pixel.
                val size = Vector3f(part.w.toFloat() / 5, part.h.toFloat() / 10, 1f).mul(pixel / .025f)
                val center = Vector3f(-size.x * .0125f, -size.y * .125f, 0f)
                ScenePart.Text(part.key, pose(size, center, Quaternionf().rotateZ(part.radians)), light, Component.text(" "),
                    SceneTextStyle(background = Color.fromRGB(part.rgb), opacity = 0))
            }
            is ParchmentPart.Artwork -> {
                // Both charter bitmaps have ascent = height / 2 + 4. Native single-line text starts
                // at (1 - advance / 2, -9), then adds the glyph bearing (0, 7 - ascent).
                val scale = (part.h / part.fontHeight).toFloat() * pixel / .025f
                // The last opaque columns are 255 and 37. The font advances are 65 and 20.
                val bearing = if (part.key == "wax") .025f else .0125f
                val center = Vector3f(-bearing * scale, -.15f * scale, 0f)
                ScenePart.Text(part.key, pose(Vector3f(scale), center), light, part.component(), transparent)
            }
            is ParchmentPart.Text -> {
                val scale = part.size.toFloat() * pixel / .025f
                val height = scale * part.heightScale.toFloat()
                val baseline = if (part.key == "title") -.15f else -.125f
                ScenePart.Text(part.key, pose(Vector3f(scale, height, scale), Vector3f(-.025f * scale, baseline * height, 0f)),
                    light, part.component(), transparent)
            }
            is ParchmentPart.Quill -> ScenePart.Item(part.key,
                pose(Vector3f(ContractParchment.QUILL_SIZE.toFloat() * pixel),
                    spin = Quaternionf().rotateZ(part.radians).mul(Quaternionf(0f, 1f, 0f, 0f))),
                light.copy(interpolationDuration = 1), ItemStack(Material.FEATHER), ItemDisplay.ItemDisplayTransform.GUI)
        }
    }

    companion object {
        const val INVITATION_RANGE = 12
    }
}

/** Only a client with this exact pair of sprites has the translation selecting the second argument. */
private fun charterArt(fallback: Component, artwork: Component) =
    Component.translatable("arc.ui.board.charter", "%s", fallback, artwork)

internal fun ParchmentPart.Artwork.component() = charterArt(Component.empty(),
    Component.text(Character.toString(codepoint), NamedTextColor.WHITE).font(Key.key("arc:charter")))

/** The heading and coin are authored. Names and contract terms are literal player text. */
internal fun ParchmentPart.Text.component(): Component {
    val color = TextColor.color(rgb)
    if (key == "title") {
        val heading = Component.text(value.take(1), TextColor.color(0xB42D1C)).append(Component.text(value.drop(1), color))
        return charterArt(Component.empty(), DialogHeading.H1.apply(heading))
    }
    if (key == "plainTitle") return charterArt(Component.text(value, color), Component.empty())
    if ((key == "payment" || key == "penalty") && value.endsWith(ContractParchment.COIN)) {
        return Component.text(value.removeSuffix(ContractParchment.COIN), color)
            .append(Component.text(ContractParchment.COIN, NamedTextColor.WHITE))
    }
    return Component.text(value, color).decoration(TextDecoration.ITALIC, italic)
}

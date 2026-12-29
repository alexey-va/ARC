package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import ru.arc.ui.ControlIcons
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Render only public pack assets, never a copy of an inventory item or a real ArcGarden seed. */
internal class MuseumGardenArt {
    private val models = GardenModel.entries.associateWith { model ->
        ItemStack(Material.PAPER).apply {
            editMeta { meta ->
                val data = meta.customModelDataComponent
                data.floats = listOf(model.cmd.toFloat())
                meta.setCustomModelDataComponent(data)
            }
        }
    }
    private val light = SceneDisplayStyle(viewRange = 18f / 64f, brightness = Display.Brightness(15, 15))
    private val guide = ControlIcons.render("ЛКМ или ПКМ")
    private val captions = GardenBeat.entries.associateWith { beat ->
        val title = Component.text(beat.title, TextColor.color(0xFFFFFF))
        when {
            beat.targetX != null -> title.appendNewline().append(guide)
            beat == GardenBeat.RESULT -> Component.text("Семена клубники", TextColor.color(0xFFFFFF))
                .appendNewline().append(Component.text("★ «Лазурная искра»", TextColor.color(AZURE)))
            else -> title
        }
    }

    fun frame(world: World, audience: SceneAudience.Private, beat: GardenBeat, glow: Color?): SceneFrame<String> {
        fun plant(x: Int, model: GardenModel): ScenePart.Item<String> {
            val style = if (beat.targetX == x && glow != null) light.copy(glowing = true, glowColor = glow) else light
            // Both stems start at model Y=0. FIXED is the old furniture mount with a -90° tilt
            // and double scale. NONE puts all five stems exactly on the top of the carpet.
            val pose = ScenePose(MuseumGardenBed.foot(world, x).add(.0, .5, .0))
            return ScenePart.Item("bush$x", pose, style, models.getValue(model), ItemDisplay.ItemDisplayTransform.NONE)
        }
        val tool = beat.tool
        val motion = when (beat) {
            GardenBeat.LOAD, GardenBeat.CARRY, GardenBeat.TOUCH, GardenBeat.RIPEN, GardenBeat.SNIP, GardenBeat.LIFT ->
                beat.ticks - 1
            else -> 0
        }
        val hand = ScenePose(MuseumGardenBed.foot(world, -13).add(.0, .0, -.39), Transformation(
            Vector3f(tool.x.toFloat(), tool.height.toFloat(), 0f), Quaternionf().rotationZ(tool.roll),
            Vector3f(.72f), Quaternionf()))
        // TextDisplay grows upwards. Keep the action on the same line when its buttons disappear,
        // above the brush handle at the highest point of the transfer.
        val labelY = if (beat.targetX == null && beat != GardenBeat.RESULT) 73.87 else 73.68
        val label = ScenePose(Location(world, -12.5, labelY, -44.08, 180f, 0f),
            Transformation(Vector3f(), Quaternionf(), Vector3f(.76f), Quaternionf()))
        return SceneFrame(listOf(
            plant(-12, beat.blueberry), plant(-14, beat.strawberry),
            ScenePart.Item("tool", hand, light.copy(interpolationDuration = motion), models.getValue(tool.model),
                ItemDisplay.ItemDisplayTransform.NONE),
            ScenePart.Text("hint", label, light, captions.getValue(beat),
                SceneTextStyle(lineWidth = 256, background = null, shadowed = true)),
        ), audience)
    }

    /** Contact sounds belong to the gardener. The blue five-point star is ArcGarden's cross for this pair. */
    fun contact(player: Player, beat: GardenBeat) {
        val world = player.world
        val fruit = MuseumGardenBed.foot(world, -14).add(.0, .52, -.24)
        when (beat) {
            GardenBeat.FLOWER, GardenBeat.RIPEN -> {
                player.spawnParticle(Particle.HAPPY_VILLAGER, fruit, 5, .22, .09, .12, .0)
                player.playSound(fruit, Sound.ITEM_BONE_MEAL_USE, .45f, 1.25f)
            }
            GardenBeat.POLLINATE -> {
                val from = MuseumGardenBed.foot(world, -12).add(-.18, .79, -.35)
                player.spawnParticle(Particle.FALLING_NECTAR, from, 5, .08, .05, .06, .0)
                player.playSound(from, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .32f, 1.5f)
            }
            GardenBeat.CARRY -> {
                val from = MuseumGardenBed.foot(world, -12).add(-.18, .79, -.35)
                player.spawnParticle(Particle.TRAIL, from, 3, .08, .06, .08, .0,
                    Particle.Trail(fruit, Color.fromRGB(AZURE), 10))
            }
            GardenBeat.REGROW -> player.playSound(fruit, Sound.ENTITY_SHEEP_SHEAR, .45f, 1.3f)
            GardenBeat.RESULT -> {
                val center = MuseumGardenBed.foot(world, -13).add(.0, .61, -.49)
                val blue = Particle.DustOptions(Color.fromRGB(AZURE), .72f)
                repeat(10) { point ->
                    val angle = point * PI / 5
                    val radius = if (point % 2 == 0) .43 else .24
                    player.spawnParticle(Particle.DUST, center.clone().add(radius * sin(angle), radius * cos(angle), .0),
                        1, .0, .0, .0, .0, blue)
                }
                player.playSound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .45f, 1.15f)
            }
            else -> Unit
        }
    }

    private companion object {
        const val AZURE = 0x65BFFF
    }
}

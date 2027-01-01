package ru.arc.meteor

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.ui.ControlIcons
import java.util.concurrent.CompletableFuture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Main-thread visual owner. All timing, encounters and claims belong to the event controller. */
internal class MeteorScene(
    base: Location,
    private val particles: PaperViewerParticles,
    private val displays: PaperPacketDisplays,
) : AutoCloseable {
    constructor(plugin: Plugin, base: Location) :
        this(base, PaperViewerParticles(plugin, "meteor"), PaperPacketDisplays(plugin, "meteor"))

    private val anchor = base.clone().apply { yaw = 0f; pitch = 0f }
    private val world = requireNotNull(anchor.world)
    private val shape = MeteorSceneGeometry
    private val body = mutableListOf<PacketBlockDisplay>()
    private var caption: PacketTextDisplay? = null
    private var lastProgress = -1.0
    private var guards: Int? = null
    private var landed = false
    private var open = false
    private var drain: CompletableFuture<Void>? = null

    fun warning() {
        if (drain != null || lastProgress >= 0 || landed || caption != null) return
        label(Component.text("Здесь упадёт метеор", TextColor.color(0xFFBD69)))
        world.playSound(anchor, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.4f, .65f)
        world.spawnParticle(Particle.FLAME, anchor.clone().add(0.0, .24, 0.0), 16, .45, .09, .45, .025)
    }

    fun fall(progress: Double) {
        if (drain != null || landed || !progress.isFinite()) return
        val now = progress.coerceIn(0.0, 1.0)
        if (now <= lastProgress) return
        // Send the destination one sample early. The wake follows the current segment, never the next one.
        val target = if (body.isEmpty()) now else now + MeteorSceneGeometry.FALL_STEP
        pose(shape.falling(target), 2)
        if (now >= .90) {
            caption?.remove()
            caption = null
        }
        if (lastProgress < .57 && now >= .57) world.playSound(at(shape.center(now)), Sound.ENTITY_BREEZE_WHIRL, 2.8f, .62f)
        if (lastProgress < .88 && now >= .88) world.playSound(at(shape.center(now)), Sound.ENTITY_BLAZE_SHOOT, 1.7f, .66f)
        lastProgress = now
        if (now < 1.0) trail(now)
    }

    fun impact() {
        if (drain != null || landed) return
        pose(shape.fragments.map { it.sealed }, 0)
        landed = true
        world.playSound(anchor, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 2.3f, .61f)
        world.playSound(anchor, Sound.BLOCK_BASALT_BREAK, 1.6f, .68f)
        val contact = anchor.clone().add(0.0, .18, 0.0)
        world.spawnParticle(Particle.BLOCK, contact, 28, .58, .12, .58, .19, Material.BLACKSTONE.createBlockData())
        world.spawnParticle(Particle.LAVA, contact, 12, .72, .08, .72, .04)
        // Count zero sends one moving particle. Break the dust front into low jets, leaving the fight visible.
        repeat(12) { index ->
            val theta = index * PI / 6
            val x = cos(theta)
            val z = sin(theta)
            val origin = contact.clone().add(x * .75, 0.0, z * .75)
            world.spawnParticle(Particle.CLOUD, origin, 0, x, .13, z, .24 + (index % 3) * .045)
        }
    }

    fun guarding(remaining: Int) {
        if (drain != null || !landed || open || remaining <= 0 || remaining == guards) return
        val message = if (remaining == 1) "Остался 1 страж" else "Осталось $remaining стража"
        label(Component.text(message, TextColor.color(0xFFBD69)))
        val previous = guards
        guards = remaining
        if (previous != null && previous > remaining) {
            world.spawnParticle(Particle.ELECTRIC_SPARK, anchor.clone().add(0.0, .91, 0.0), 11, .38, .36, .38, .07)
            world.playSound(anchor, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, .9f, 1.5f - .2f * remaining)
        }
    }

    fun unlock(item: ItemStack) {
        if (drain != null || !landed || open) return
        pose(shape.fragments.map { it.released }, MeteorSceneGeometry.OPEN_TICKS)
        val prize = anchor.clone().add(0.0, MeteorSceneGeometry.PRIZE_Y, 0.0)
        displays.spawnItem(prize, item).apply {
            itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
            billboard = Display.Billboard.CENTER
            brightness = Display.Brightness(15, 15)
            transformation = shape.prizePose()
            glowColorOverride = Color.fromRGB(0x76E7FF)
            isGlowing = true
            pauseWhenNotObserved = false
        }
        open = true
        label(ControlIcons.render(Component.text("ПКМ Забрать шкатулку", TextColor.color(0xA8F5FF))))
        world.playSound(prize, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.15f, 1.35f)
        world.spawnParticle(Particle.END_ROD, prize, 18, .46, .28, .46, .07)
    }

    private fun pose(frame: List<Transformation>, ticks: Int) {
        if (body.isEmpty()) {
            // Fixed anchor in the event chunk keeps every plate visible to exactly the same audience.
            val group = displays.createPoseGroup()
            for (fragment in shape.fragments) {
                val part = displays.spawnBlock(anchor, fragment.material.createBlockData())
                body += part
                part.poseGroup = group
                part.viewRange = 1.5f
                part.pauseWhenNotObserved = false
                if (fragment.material == Material.SHROOMLIGHT) part.brightness = Display.Brightness(15, 15)
            }
        }
        body.forEachIndexed { index, part ->
            part.interpolationDuration = ticks
            part.transformation = frame[index]
        }
    }

    private fun trail(progress: Double) {
        val viewers = world.getNearbyPlayers(anchor, 56.0)
        if (viewers.isEmpty()) return
        val fire = at(shape.fire(progress))
        val ash = at(shape.smoke(progress))
        for (viewer in viewers) {
            // The start of the arc is above the normal particle range even for a player at the landing site.
            particles.emit(viewer, fire, Particle.FLAME, 6, .32, .38, .32, .028, null, true)
            particles.emit(viewer, ash, Particle.LARGE_SMOKE, 3, .26, .36, .26, .012, null, true)
        }
    }

    private fun at(offset: Vector3f) = anchor.clone().add(offset.x.toDouble(), offset.y.toDouble(), offset.z.toDouble())

    private fun label(message: Component) {
        val current = caption
        if (current != null) {
            current.text(message)
            return
        }
        // Billboard translation is camera-local. A second world-height anchor covers the prize from above.
        val origin = anchor.clone().add(0.0, MeteorSceneGeometry.PRIZE_Y, 0.0)
        caption = displays.spawnText(origin, message).apply {
            billboard = Display.Billboard.CENTER
            isShadowed = true
            backgroundColor = Color.fromARGB(0x72100911)
            viewRange = .38f
            pauseWhenNotObserved = false
            transformation = Transformation(Vector3f(0f, .72f, 0f), Quaternionf(), Vector3f(.83f), Quaternionf())
        }
    }

    fun closeAsync(): CompletableFuture<Void> {
        drain?.let { return it }
        particles.close()
        body.clear()
        caption = null
        return displays.closeAsync().also { drain = it }
    }

    override fun close() {
        closeAsync()
    }
}

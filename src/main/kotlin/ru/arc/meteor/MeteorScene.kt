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
    private var type = MeteorType.EMBER
    private var style = styleFor(type)
    private val body = mutableListOf<PacketBlockDisplay>()
    private val shock = mutableListOf<Pair<MeteorImpact.Piece, PacketBlockDisplay>>()
    private var impactTick = 0
    private var caption: PacketTextDisplay? = null
    private var lastProgress = -1.0
    private var guards: Int? = null
    private var landed = false
    private var open = false
    private var drain: CompletableFuture<Void>? = null

    fun warning(type: MeteorType = MeteorType.EMBER) {
        if (drain != null || lastProgress >= 0 || landed || caption != null) return
        this.type = type
        style = styleFor(type)
        val name = type.title.replaceFirstChar { it.lowercase() }
        label(Component.text("Здесь упадёт $name", TextColor.color(type.color)))
        world.playSound(anchor, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.4f, .65f)
        world.spawnParticle(style.trail, anchor.clone().add(0.0, .24, 0.0), 16, .45, .09, .45, .025)
    }

    fun fall(progress: Double) {
        if (drain != null || landed || !progress.isFinite()) return
        val now = progress.coerceIn(0.0, 1.0)
        if (now <= lastProgress) return
        // Send the destination one sample early. The wake follows the current segment, never the next one.
        val target = if (body.isEmpty()) now else now + MeteorSceneGeometry.FALL_STEP
        pose(shape.falling(type, target), 2)
        if (now >= .90) {
            caption?.remove()
            caption = null
        }
        if (lastProgress < .57 && now >= .57) world.playSound(at(shape.center(now)), Sound.ENTITY_BREEZE_WHIRL, 2.8f, .62f)
        if (lastProgress < .88 && now >= .88) world.playSound(at(shape.center(now)), style.flyby, 1.7f, .66f)
        lastProgress = now
        if (now < 1.0) trail(now)
    }

    fun impact() {
        if (drain != null || landed) return
        pose(shape.fragments(type).map { it.sealed }, 0)
        landed = true
        val viewers = world.getNearbyPlayers(anchor, MeteorImpact.RANGE).filter {
            it.location.distanceSquared(anchor) <= MeteorImpact.RANGE * MeteorImpact.RANGE
        }
        if (viewers.isEmpty()) return
        val contact = anchor.clone().add(0.0, .18, 0.0)
        val debris = style.debris.createBlockData()
        for (viewer in viewers) {
            viewer.playSound(anchor, Sound.ENTITY_GENERIC_EXPLODE, 3f, .58f)
            viewer.playSound(anchor, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 2.3f, .65f)
            viewer.playSound(anchor, style.crack, 1.6f, .80f)
            particles.emit(viewer, contact, Particle.BLOCK, 28, .58, .12, .58, .19, debris, true)
            particles.emit(viewer, contact, style.burst, 12, .72, .08, .72, .09, null, true)
        }
        // Count zero sends one moving particle. The jets follow the gaps in the broken front.
        repeat(MeteorImpact.SECTORS) { index ->
            val theta = (index + .81) * 2 * PI / MeteorImpact.SECTORS
            val x = cos(theta)
            val z = sin(theta)
            val origin = contact.clone().add(x * .86, 0.0, z * .86)
            for (viewer in viewers) {
                particles.emit(viewer, origin, Particle.CLOUD, 0, x, .14, z, .29 + (index % 3) * .045, null, true)
            }
        }
        for (pieces in listOf(MeteorImpact.front(type), MeteorImpact.shards(type))) {
            val group = displays.createPoseGroup()
            for (piece in pieces) {
                val part = displays.spawnBlock(anchor, piece.block.createBlockData())
                shock += piece to part
                part.isVisibleByDefault = false
                part.viewRange = (MeteorImpact.RANGE / 64).toFloat()
                part.poseGroup = group
                part.brightness = Display.Brightness(15, 15)
                part.transformation = piece.pose(0)
                for (viewer in viewers) part.showTo(viewer)
            }
        }
    }

    /** Called by the round clock every two ticks. No timer or viewer references survive the burst. */
    fun afterImpact(ticksSinceLanding: Int) {
        if (drain != null || shock.isEmpty() || ticksSinceLanding <= impactTick) return
        impactTick = ticksSinceLanding
        val iterator = shock.iterator()
        while (iterator.hasNext()) {
            val (piece, part) = iterator.next()
            if (impactTick >= piece.lifetime) {
                part.remove()
                iterator.remove()
            } else {
                part.interpolationDuration = 2
                part.transformation = piece.pose(minOf(impactTick + 2, piece.lifetime))
            }
        }
    }

    private fun clearImpact() {
        for ((_, part) in shock) part.remove()
        shock.clear()
    }

    fun guarding(remaining: Int) {
        if (drain != null || !landed || open || remaining <= 0 || remaining == guards) return
        val message = if (remaining == 1) "Остался 1 страж" else "Осталось $remaining стража"
        label(Component.text(message, TextColor.color(type.color)))
        val previous = guards
        guards = remaining
        if (previous != null && previous > remaining) {
            world.spawnParticle(Particle.ELECTRIC_SPARK, anchor.clone().add(0.0, .91, 0.0), 11, .38, .36, .38, .07)
            world.playSound(anchor, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, .9f, 1.5f - .2f * remaining)
        }
    }

    fun unlock(items: List<ItemStack>) {
        if (drain != null || !landed || open || items.isEmpty()) return
        clearImpact()
        pose(shape.fragments(type).map { it.released }, MeteorSceneGeometry.OPEN_TICKS)
        val prize = anchor.clone().add(0.0, MeteorSceneGeometry.PRIZE_Y, 0.0)
        items.take(shape.prizePoses.size).forEachIndexed { index, item ->
            displays.spawnItem(prize, item).apply {
                // In NONE the vanilla trident uses its long in-hand model instead of the inventory sprite.
                itemDisplayTransform = ItemDisplay.ItemDisplayTransform.GUI
                billboard = Display.Billboard.CENTER
                brightness = Display.Brightness(15, 15)
                transformation = shape.prizePoses[index]
                if (index == 0) {
                    glowColorOverride = Color.fromRGB(type.color)
                    isGlowing = true
                }
                pauseWhenNotObserved = false
            }
        }
        open = true
        label(ControlIcons.render(Component.text("ПКМ Забрать добычу", TextColor.color(0xA8F5FF))))
        world.playSound(prize, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.15f, 1.35f)
        world.spawnParticle(Particle.END_ROD, prize, 18, .46, .28, .46, .07)
    }

    private fun pose(frame: List<Transformation>, ticks: Int) {
        if (body.isEmpty()) {
            // Fixed anchor in the event chunk keeps every plate visible to exactly the same audience.
            val group = displays.createPoseGroup()
            for ((index, fragment) in shape.fragments(type).withIndex()) {
                val part = displays.spawnBlock(anchor, fragment.material.createBlockData())
                body += part
                part.poseGroup = group
                part.viewRange = 1.5f
                part.pauseWhenNotObserved = false
                if (index == 0) part.brightness = Display.Brightness(15, 15)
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
        val head = at(shape.fire(progress))
        val wake = at(shape.smoke(progress))
        for (viewer in viewers) {
            // The start of the arc is above the normal particle range even for a player at the landing site.
            particles.emit(viewer, head, style.trail, 6, .32, .38, .32, .028, null, true)
            particles.emit(viewer, wake, style.plume, 3, .26, .36, .26, .012, null, true)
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
        // The owner retires every handle together. A failed chip removal cannot block the scene drain.
        shock.clear()
        body.clear()
        caption = null
        val retirement = displays.closeAsync()
        val completion = try {
            particles.close()
            retirement
        } catch (failure: RuntimeException) {
            retirement.thenRun { throw failure }
        }
        return completion.also { drain = it }
    }

    override fun close() {
        closeAsync()
    }
}

private class MeteorSceneStyle(
    val trail: Particle,
    val plume: Particle,
    val burst: Particle,
    val debris: Material,
    val flyby: Sound,
    val crack: Sound,
)

private fun styleFor(type: MeteorType) = when (type) {
    MeteorType.EMBER -> MeteorSceneStyle(
        Particle.FLAME, Particle.LARGE_SMOKE, Particle.LAVA,
        Material.BLACKSTONE, Sound.ENTITY_BLAZE_SHOOT, Sound.BLOCK_BASALT_BREAK,
    )
    MeteorType.FROST -> MeteorSceneStyle(
        Particle.SNOWFLAKE, Particle.END_ROD, Particle.SNOWFLAKE,
        Material.BLUE_ICE, Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.BLOCK_GLASS_BREAK,
    )
    MeteorType.VOID -> MeteorSceneStyle(
        Particle.REVERSE_PORTAL, Particle.PORTAL, Particle.REVERSE_PORTAL,
        Material.CRYING_OBSIDIAN, Sound.BLOCK_BEACON_DEACTIVATE, Sound.ENTITY_ENDERMAN_TELEPORT,
    )
}

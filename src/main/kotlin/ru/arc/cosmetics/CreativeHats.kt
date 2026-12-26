package ru.arc.cosmetics

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.logging.Level
import kotlin.math.abs

/**
 * CosmeticsCore deliberately leaves the Creative client's equipment alone. Mirror only that
 * client's own hat as a visual passenger. Never send a helmet slot or a fake inventory item.
 */
internal class CreativeHats(
    private val plugin: Plugin,
    private val selected: (Player) -> String?,
    private val resolve: (String) -> ItemStack?,
    factory: () -> PaperPacketDisplays,
) {
    constructor(plugin: ARC, selected: (Player) -> String?) : this(plugin, selected, WardrobeCollection::icon,
        { PaperPacketDisplays(plugin, "wardrobe-hats", plugin.nativeWork) })

    private val tasks = LifecycleTaskScope()
    private val displays = lazy(LazyThreadSafetyMode.NONE, factory)
    private val worn = mutableMapOf<UUID, Hat>()
    private var tick = 0
    private var lastWarning: Int? = null

    private class Hat(val player: Player, val display: PacketItemDisplay, var model: String) {
        var pose: HatPose? = null
    }

    init {
        tasks.runTimer(1L, 1L) {
            // External CosmeticsCore commands and persisted hats can change without a menu click.
            val refresh = tick++ % 5 == 0
            if (refresh) for (player in plugin.server.onlinePlayers) {
                if (player.gameMode == GameMode.CREATIVE && !isolated { reconcile(player) })
                    worn.remove(player.uniqueId)?.display?.remove()
            }
            val iterator = worn.values.iterator()
            while (iterator.hasNext()) {
                val hat = iterator.next()
                val player = hat.player
                if (!eligible(player) || !isolated {
                    val location = player.location
                    val scale = (player.getAttribute(Attribute.SCALE)?.value ?: 1.0).toFloat()
                    val pose = HatPose(location.yaw, location.pitch, scale, player.height.toFloat(), player.isSneaking)
                    val before = hat.pose
                    if (before != pose) {
                        hat.display.interpolationDuration = pose.duration(before)
                        hat.display.transformation = pose.transform()
                        hat.pose = pose
                    }
                }) {
                    iterator.remove()
                    hat.display.remove()
                }
            }
        }
    }

    private fun eligible(player: Player) = player.isOnline && !player.isDead && player.gameMode == GameMode.CREATIVE &&
        !player.isInvisible && (player.pose == Pose.STANDING || player.pose == Pose.SNEAKING)

    private fun reconcile(player: Player) {
        val id = player.uniqueId
        val model = if (eligible(player)) selected(player) else null
        val old = worn[id]
        if (old?.player === player && old.model == model) return
        val item = model?.let(resolve)
        if (model == null || item == null || old != null && old.player !== player) worn.remove(id)?.display?.remove()
        if (model == null || item == null) return
        if (old?.player === player) {
            old.display.itemStack = item
            old.model = model
            return
        }
        val display = displays.value.spawnItem(player.location.apply { yaw = 0f; pitch = 0f }, item)
        try {
            display.isVisibleByDefault = false
            display.pauseWhenNotObserved = false
            display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.HEAD
            display.attachTo(player)
            display.showTo(player)
            worn[id] = Hat(player, display, model)
        } catch (failure: RuntimeException) {
            display.remove()
            throw failure
        }
    }

    private inline fun isolated(block: () -> Unit): Boolean {
        try {
            block()
            return true
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            if (lastWarning?.let { tick - it in 0..599 } == true) return false
            lastWarning = tick
            plugin.logger.log(Level.WARNING, "Could not refresh a private Creative hat", failure)
            return false
        }
    }

    fun closeAsync(): CompletableFuture<Void> {
        tasks.close()
        worn.clear()
        return if (displays.isInitialized()) displays.value.closeAsync() else CompletableFuture.completedFuture(null)
    }
}

internal data class HatPose(val yaw: Float, val pitch: Float, val scale: Float, val height: Float, val sneaking: Boolean) {
    fun duration(previous: HatPose?): Int =
        if (previous == null || abs(Location.normalizeYaw(yaw - previous.yaw)) > 50f ||
            abs(pitch - previous.pitch) > 50f || height != previous.height || previous.scale != scale) 0 else 1

    fun transform(): Transformation {
        // Vanilla player root scale, crouched head pivot and CustomHeadLayer HEAD transform.
        // The ItemDisplay renderer already applies the same 180-degree model turn.
        val head = if (sneaking) 1.03609375f else 1.4071875f
        val rotation = Quaternionf().rotateY(Math.toRadians(-yaw.toDouble()).toFloat())
            .rotateX(Math.toRadians(pitch.toDouble()).toFloat())
        val offset = Vector3f(0f, .25f * .9375f, 0f).rotate(rotation)
            .add(0f, head, 0f).mul(scale).sub(0f, height, 0f)
        return Transformation(offset, rotation, Vector3f(.625f * .9375f * scale), Quaternionf())
    }
}
